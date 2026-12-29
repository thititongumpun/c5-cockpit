package app.ojapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.util.Base64
import com.desaysv.ivi.vdb.event.id.carlan.bean.VDMusicID3Info
import com.desaysv.ivi.vdb.event.id.carlan.bean.VDMusicPlayStatus
import com.desaysv.ivi.vdb.event.id.carlan.bean.VDMusicPlayTime
import java.io.ByteArrayOutputStream

/**
 * #28 Cluster music: mirrors the active MediaSession (title/artist, play state, cover art, progress)
 * to the cluster over CarLanService (721397 MUSIC_ID3_INFO, 721398 MUSIC_PLAY_STATUS, 721403 MUSIC_PLAY_TIME).
 * JaecooApp does not suppress music while navigation is active (separate CarLan ids from 721697..721708).
 */
object ClusterMusic {
    const val CARLAN_ACTION = "action.desaysv.ivi.vds.carlan.SERVICE"
    const val CARLAN_PKG = "com.desaysv.ivi.vds.carlan"
    const val MUSIC_ID3_INFO = 721397
    const val MUSIC_PLAY_STATUS = 721398
    const val MUSIC_PLAY_TIME = 721403
    private const val VDBUS_TOKEN = "com.desaysv.ivi.vdb.IVDBus"
    private const val TX_SET = 2
    private const val MAX_COVER_BYTES = 368_640
    private const val CLEAR_DEBOUNCE_MS = 2_000L

    private val TITLE_KEYS = listOf(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
    private val ARTIST_KEYS = listOf(
        MediaMetadata.METADATA_KEY_ARTIST,
        MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
        "android.media.metadata.DISPLAY_SUBTITLE",
        MediaMetadata.METADATA_KEY_AUTHOR,
        MediaMetadata.METADATA_KEY_WRITER,
    )
    internal val BITMAP_KEYS = listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART,
        MediaMetadata.METADATA_KEY_ART,
        MediaMetadata.METADATA_KEY_DISPLAY_ICON,
    )
    internal val URI_KEYS = listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
        MediaMetadata.METADATA_KEY_ART_URI,
        MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
    )
    private val PLAYING_STATES = setOf(
        PlaybackState.STATE_PLAYING,
        PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_FAST_FORWARDING,
        PlaybackState.STATE_REWINDING,
        PlaybackState.STATE_SKIPPING_TO_NEXT,
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
        PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM,
    )
    private val STOPPED_STATES = setOf(
        PlaybackState.STATE_NONE,
        PlaybackState.STATE_STOPPED,
        PlaybackState.STATE_ERROR,
    )

    data class Track(
        val pkg: String,
        val title: String,
        val artist: String,
        val coverBase64: String,
        val playing: Boolean,
        val stopped: Boolean,
        val positionSec: Int,
        val durationSec: Int,
        val readAtMs: Long,
    )

    /** Formats SongName the same way JaecooApp's ClusterMediaTracker does ("Artist - Title"). Pure. */
    fun formatSongName(title: String, artist: String): String = when {
        title.isNotEmpty() && artist.isNotEmpty() -> "$artist - $title"
        title.isNotEmpty() -> title
        artist.isNotEmpty() -> artist
        else -> ""
    }

    /** States considered actively playing on the cluster (matches JaecooApp). Pure. */
    fun isPlayingState(state: Int?): Boolean = state != null && state in PLAYING_STATES

    /** States that mean playback stopped rather than paused. Pure. */
    fun isStoppedState(state: Int?): Boolean = state == null || state in STOPPED_STATES

    /** Computes `(currentMs, totalMs)` for MUSIC_PLAY_TIME, or null when duration is unknown. Pure. */
    fun calcPlayTimeMs(posSec: Int, durSec: Int, playing: Boolean, readAtMs: Long, nowMs: Long): Pair<Int, Int>? {
        if (durSec <= 0) return null
        val elapsed = if (playing && readAtMs > 0L && nowMs > readAtMs) ((nowMs - readAtMs) / 1000L).toInt() else 0
        val cur = (posSec + elapsed).coerceIn(0, durSec)
        return (cur * 1000) to (durSec * 1000)
    }

    private var app: Context? = null
    private var thread: HandlerThread? = null
    private var h: Handler? = null
    private var started = false
    private var sessionMgr: MediaSessionManager? = null
    private var activeCtrl: MediaController? = null
    @Volatile private var bus: IBinder? = null
    private var bound = false
    private var lastBindAt = 0L

    private var sentTrackKey: String? = null
    private var sentPlaying: Boolean? = null
    private var hasShown = false
    private var pendingClearOnBind = false
    private var currentTrack: Track? = null
    private var lastLoggedErr: String? = null
    private var coverCacheKey: String? = null
    private var coverCacheVal: String = " "

    private val pendingClear = Runnable { app?.let { clearNow(it, "session gone") } }
    private val timeTicker = object : Runnable {
        override fun run() {
            val c = app ?: return
            val t = currentTrack ?: return
            if (!started || !Prefs.clusterMusic(c) || !t.playing || t.durationSec <= 0) return
            sendTime(c, t)
            h?.postDelayed(this, 1_000L)
        }
    }
    private val resendTask = Runnable {
        val c = app ?: return@Runnable
        val t = currentTrack ?: return@Runnable
        if (!started || !Prefs.clusterMusic(c) || !t.playing) return@Runnable
        sentTrackKey = null
        sentPlaying = null
        pushTrack(c, t, logSend = false)
    }

    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        h?.post { onSessionsChanged(list.orEmpty()) }
    }

    private val ctrlCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { h?.post { syncActive() } }
        override fun onPlaybackStateChanged(state: PlaybackState?) { h?.post { syncActive() } }
        override fun onSessionDestroyed() { h?.post { refreshSessions() } }
    }

    private val carLanConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            h?.post {
                bus = service
                val c = app ?: return@post
                if (!started) return@post
                // Flush current state once CarLan connects so the first track/clear is not lost.
                val t = currentTrack
                if (Prefs.clusterMusic(c) && t != null) {
                    sentTrackKey = null
                    sentPlaying = null
                    pushTrack(c, t, logSend = true)
                } else if (pendingClearOnBind || hasShown) {
                    clearNow(c, "sync")
                }
            }
        }
        override fun onServiceDisconnected(name: ComponentName) {
            h?.post { bus = null; sentTrackKey = null; sentPlaying = null }
        }
    }

    @Synchronized fun start(ctx: Context) {
        if (started) return
        val c = ctx.applicationContext
        app = c
        val ht = HandlerThread("ClusterMusic").also { it.start() }
        thread = ht
        val handler = Handler(ht.looper)
        h = handler
        started = true
        handler.post {
            ensureCarLan(c)
            val mgr = c.getSystemService(MediaSessionManager::class.java)
            sessionMgr = mgr
            val comp = ComponentName(c, NotifProbeService::class.java)
            try {
                mgr?.addOnActiveSessionsChangedListener(sessionListener, comp, handler)
                refreshSessions()
            } catch (t: Throwable) {
                logErr(c, "media session listen failed: $t")
            }
        }
    }

    @Synchronized fun stop() {
        if (!started) return
        started = false
        val handler = h
        val c = app
        handler?.removeCallbacksAndMessages(null)
        try { sessionMgr?.removeOnActiveSessionsChangedListener(sessionListener) } catch (_: Throwable) {}
        sessionMgr = null
        try { activeCtrl?.unregisterCallback(ctrlCallback) } catch (_: Throwable) {}
        activeCtrl = null
        currentTrack = null
        if (c != null && bound) {
            try { c.unbindService(carLanConn) } catch (_: Throwable) {}
        }
        bound = false
        bus = null
        sentTrackKey = null
        sentPlaying = null
        hasShown = false
        h = null
        thread?.quitSafely()
        thread = null
    }

    /** Called when the user toggles the cluster music switch in Tools. */
    fun setEnabled(ctx: Context, on: Boolean) {
        val c = ctx.applicationContext
        Prefs.setClusterMusic(c, on)
        logRow(c, linkedMapOf("what" to "switch", "on" to on))
        val handler = h ?: return
        handler.post {
            if (!started) return@post
            if (!on) {
                clearNow(c, "disabled")
            } else {
                refreshSessions()
            }
        }
    }

    private fun refreshSessions() {
        val c = app ?: return
        val mgr = sessionMgr ?: return
        val list = try {
            mgr.getActiveSessions(ComponentName(c, NotifProbeService::class.java))
        } catch (t: Throwable) {
            logErr(c, "getActiveSessions failed: $t")
            emptyList()
        }
        onSessionsChanged(list)
    }

    private fun onSessionsChanged(list: List<MediaController>) {
        val best = pickBestController(list)
        if (best != activeCtrl) {
            try { activeCtrl?.unregisterCallback(ctrlCallback) } catch (_: Throwable) {}
            activeCtrl = best
            if (best != null) {
                try { best.registerCallback(ctrlCallback, h) } catch (_: Throwable) {}
            }
        }
        syncActive()
    }

    private fun syncActive() {
        val c = app ?: return
        if (!started) return
        if (!Prefs.clusterMusic(c)) return
        val ctrl = activeCtrl
        if (ctrl == null) {
            currentTrack = null
            if (hasShown) clearNow(c, "session gone")
            return
        }
        val track = extractTrack(c, ctrl)
        val hasTitle = track.title.isNotEmpty() || track.artist.isNotEmpty()
        if (track.stopped || !hasTitle) {
            currentTrack = null
            if (!hasShown) return
            if (track.stopped) {
                clearNow(c, "stopped")
            } else if (h?.hasCallbacks(pendingClear) != true) {
                // Brief empty metadata between tracks: debounce before clearing.
                h?.removeCallbacks(timeTicker)
                h?.removeCallbacks(resendTask)
                h?.postDelayed(pendingClear, CLEAR_DEBOUNCE_MS)
            }
            return
        }
        h?.removeCallbacks(pendingClear)
        currentTrack = track
        pushTrack(c, track, logSend = true)
    }

    private fun pushTrack(c: Context, t: Track, logSend: Boolean) {
        ensureCarLan(c)
        val songName = formatSongName(t.title, t.artist)
        val trackKey = "$songName\u0000${t.coverBase64.length}:${t.coverBase64.hashCode()}"
        val needStatus = sentPlaying != t.playing
        val needId3 = sentTrackKey != trackKey
        if (!needStatus && !needId3) return

        var okAny = false
        if (needStatus) {
            val st = VDMusicPlayStatus(if (t.playing) "Play" else "Pause")
            if (sendCarLan(c, MUSIC_PLAY_STATUS, st.toPayload())) {
                sentPlaying = t.playing
                okAny = true
            }
        }
        if (needId3) {
            val id3 = VDMusicID3Info(
                Origin = 5,
                SongIndex = 1,
                SongName = songName.ifEmpty { " " },
                SongArtist = " ",
                SongAlbum = " ",
                SongSchools = " ",
                SongAges = " ",
                IsChangeAlbumPic = "true",
                SongAlbumPicture = t.coverBase64,
            )
            if (sendCarLan(c, MUSIC_ID3_INFO, id3.toPayload())) {
                sentTrackKey = trackKey
                okAny = true
            }
        }
        if (okAny) {
            hasShown = true
            pendingClearOnBind = false
            sendTime(c, t)
            if (logSend) {
                logRow(c, linkedMapOf(
                    "what" to "sent",
                    "title" to songName,
                    "playing" to t.playing,
                    "pkg" to t.pkg,
                    "cover" to (t.coverBase64 != " "),
                ))
            }
            h?.removeCallbacks(resendTask)
            if (t.playing && logSend) h?.postDelayed(resendTask, 2_000L)
        }
        h?.removeCallbacks(timeTicker)
        if (t.playing && t.durationSec > 0) h?.postDelayed(timeTicker, 1_000L)
    }

    private fun clearNow(c: Context, reason: String) {
        h?.removeCallbacks(pendingClear)
        h?.removeCallbacks(timeTicker)
        h?.removeCallbacks(resendTask)
        sentTrackKey = null
        sentPlaying = null
        if (!hasShown && reason == "session gone") return
        hasShown = false
        ensureCarLan(c)
        val clearId3 = VDMusicID3Info(
            Origin = 0,
            SongIndex = 0,
            SongName = " ",
            SongArtist = " ",
            SongAlbum = " ",
            SongSchools = " ",
            SongAges = " ",
            IsChangeAlbumPic = "true",
            SongAlbumPicture = " ",
        )
        val okId3 = sendCarLan(c, MUSIC_ID3_INFO, clearId3.toPayload())
        val okStatus = sendCarLan(c, MUSIC_PLAY_STATUS, VDMusicPlayStatus("Pause").toPayload())
        if (okId3 || okStatus) {
            pendingClearOnBind = false
            logRow(c, linkedMapOf("what" to "cleared", "reason" to reason))
        } else {
            pendingClearOnBind = true
        }
    }

    private fun sendTime(c: Context, t: Track) {
        val (curMs, totalMs) = calcPlayTimeMs(t.positionSec, t.durationSec, t.playing, t.readAtMs, SystemClock.elapsedRealtime()) ?: return
        sendCarLan(c, MUSIC_PLAY_TIME, VDMusicPlayTime(curMs, totalMs).toPayload())
    }

    private fun ensureCarLan(c: Context) {
        if (bus != null) return
        val now = SystemClock.elapsedRealtime()
        if (bound && now - lastBindAt < 5_000L) return
        lastBindAt = now
        if (bound) {
            try { c.unbindService(carLanConn) } catch (_: Throwable) {}
            bound = false
        }
        val i = Intent(CARLAN_ACTION).setPackage(CARLAN_PKG)
        bound = try {
            c.bindService(i, carLanConn, Context.BIND_AUTO_CREATE)
        } catch (t: Throwable) {
            logErr(c, "carlan bind failed: $t")
            false
        }
        if (!bound) logErr(c, "carlan bind refused")
    }

    private fun sendCarLan(c: Context, eventId: Int, payload: Bundle): Boolean {
        val b = bus ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(VDBUS_TOKEN)
            CarInfoBus.writeSet(data, eventId, payload)
            b.transact(TX_SET, data, reply, 0)
            reply.readException()
            lastLoggedErr = null
            true
        } catch (t: Throwable) {
            bus = null
            logErr(c, "carlan set($eventId) failed: $t")
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun pickBestController(list: List<MediaController>): MediaController? {
        if (list.isEmpty()) return null
        val seen = HashSet<String>()
        val unique = list.filter { seen.add("${it.packageName}:${it.sessionToken.hashCode()}") }
        fun hasMeta(mc: MediaController): Boolean {
            val md = try { mc.metadata } catch (_: Throwable) { null }
            return extractTitle(md).isNotEmpty() || extractArtist(md).isNotEmpty()
        }
        fun isPlay(mc: MediaController): Boolean {
            val st = try { mc.playbackState?.state } catch (_: Throwable) { null }
            return isPlayingState(st)
        }
        return unique.firstOrNull { isPlay(it) && hasMeta(it) }
            ?: unique.firstOrNull { hasMeta(it) }
            ?: unique.firstOrNull { isPlay(it) }
            ?: unique.firstOrNull()
    }

    private fun extractTrack(c: Context, mc: MediaController): Track {
        val md = try { mc.metadata } catch (_: Throwable) { null }
        val ps = try { mc.playbackState } catch (_: Throwable) { null }
        val title = extractTitle(md)
        val artist = extractArtist(md)
        val cover = extractCoverBase64(c, md, title, artist)
        val state = ps?.state
        val playing = isPlayingState(state)
        val stopped = isStoppedState(state)
        val posSec = ((ps?.position ?: 0L).coerceAtLeast(0L) / 1000L).toInt()
        val durSec = ((md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L) / 1000L).toInt()
        val readAt = (ps?.lastPositionUpdateTime ?: 0L).takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        return Track(mc.packageName ?: "", title, artist, cover, playing, stopped, posSec, durSec, readAt)
    }

    internal fun extractTitle(md: MediaMetadata?): String {
        if (md == null) return ""
        for (k in TITLE_KEYS) {
            val s = md.getString(k)?.trim()
            if (!s.isNullOrEmpty()) return s
        }
        return md.description.title?.toString()?.trim().orEmpty()
    }

    internal fun extractArtist(md: MediaMetadata?): String {
        if (md == null) return ""
        for (k in ARTIST_KEYS) {
            val s = md.getString(k)?.trim()
            if (!s.isNullOrEmpty()) return s
        }
        return md.description.subtitle?.toString()?.trim().orEmpty()
    }

    private fun extractCoverBase64(c: Context, md: MediaMetadata?, title: String, artist: String): String {
        if (md == null) return " "
        var bmp: Bitmap? = BITMAP_KEYS.firstNotNullOfOrNull { md.getBitmap(it) } ?: md.description.iconBitmap
        val uris = URI_KEYS.mapNotNull { md.getString(it)?.trim()?.takeIf(String::isNotEmpty) } +
            listOfNotNull(md.description.iconUri?.toString()?.trim()?.takeIf(String::isNotEmpty))
        val artId = if (bmp != null) "bmp:${bmp.width}x${bmp.height}" else uris.joinToString("|")
        val album = md.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val cacheKey = "$title\u0000$artist\u0000$album\u0000$artId"
        if (cacheKey == coverCacheKey) return coverCacheVal
        if (bmp == null) {
            for (u in uris) {
                bmp = try {
                    c.contentResolver.openInputStream(Uri.parse(u))?.use { BitmapFactory.decodeStream(it) }
                } catch (_: Throwable) { null }
                if (bmp != null) break
            }
        }
        val encoded = encodeCover(bmp)
        coverCacheKey = cacheKey
        coverCacheVal = encoded
        return encoded
    }

    private fun encodeCover(src: Bitmap?): String {
        if (src == null || src.width <= 0 || src.height <= 0) return " "
        val side = minOf(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val square = if (side == src.width && side == src.height) src else Bitmap.createBitmap(src, x, y, side, side)
        val scaled = if (side > 256) Bitmap.createScaledBitmap(square, 256, 256, true) else square
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 30, out)
        if (scaled !== src) scaled.recycle()
        if (square !== src && square !== scaled) square.recycle()
        val bytes = out.toByteArray()
        if (bytes.isEmpty() || bytes.size > MAX_COVER_BYTES) return " "
        return Base64.encodeToString(bytes, Base64.DEFAULT)
    }

    private fun logErr(c: Context, msg: String) {
        if (msg == lastLoggedErr) return
        lastLoggedErr = msg
        logRow(c, linkedMapOf("what" to "error", "msg" to msg))
    }

    private fun logRow(c: Context, fields: Map<String, Any?>) {
        val appCtx = c.applicationContext
        ProbeLog.post(appCtx, "music", fields)
    }
}
