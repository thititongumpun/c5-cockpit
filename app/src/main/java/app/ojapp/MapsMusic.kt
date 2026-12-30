package app.ojapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadata
import android.media.ThumbnailUtils
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.service.media.MediaBrowserService
import android.view.KeyEvent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The song for the music card on Maps Automotive ([MapsMusicProvider]): of any music app ([isMusicApp], no video), the
 * one that plays, else the paused one that can go on. Read again on every request through the notification access C5 App
 * already has, so nothing runs while Maps is not asking, and it does not depend on the cluster music switch. Titles are never logged.
 */
object MapsMusic {
    enum class Cmd(val id: String, val bits: Long) {
        PLAY("play", PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE),
        PAUSE("pause", PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE),
        PREVIOUS("previous", PlaybackState.ACTION_SKIP_TO_PREVIOUS),
        NEXT("next", PlaybackState.ACTION_SKIP_TO_NEXT),
    }

    /** What the choice needs from one session; [controller] only for the real ones. */
    class Player(
        val pkg: String,
        val token: Any,
        val state: Int?,
        val titled: Boolean,
        val actions: Long,
        val controller: MediaController? = null,
        /** Read once with the session: each read copies the cover across processes. */
        val metadata: MediaMetadata? = null,
        val send: (Cmd) -> Unit,
    ) {
        fun supports(cmd: Cmd) = actions and cmd.bits != 0L
    }

    /** Music only, the owner wants no video apps on the card: so not simply every media session. YouTube is the one he does want (2026-12-30), for its sound. */
    fun isMusicApp(pkg: String, audioCategory: Boolean, hasMediaBrowser: Boolean): Boolean = when {
        pkg == "app.ojapp" || ".apps.maps" in pkg -> false
        pkg.endsWith(".android.youtube") -> true
        else -> pkg in OwnDock.MUSIC || audioCategory || hasMediaBrowser
    }

    /**
     * Playing first, then loading, then paused with a song loaded; the system's order inside each. Stopped never.
     * Of several paused apps the one shown last ([last]) keeps the card: another app's old paused song does not take it.
     */
    fun pick(players: List<Player>, last: String? = null): Player? {
        val ours = players.filter { !ClusterMusic.isStoppedState(it.state) }
        return ours.firstOrNull { it.state == PlaybackState.STATE_PLAYING } ?: ours.firstOrNull { ClusterMusic.isPlayingState(it.state) } ?: ours.firstOrNull { it.titled && it.pkg == last } ?: ours.firstOrNull { it.titled }
    }

    /** The shown session under a random id, in memory only: an id from another session or before a restart does nothing. */
    class Board {
        private var token: Any? = null
        private var id = ""

        @Synchronized fun show(player: Player?): String? {
            if (player?.token != token) { token = player?.token; id = UUID.randomUUID().toString() }
            return if (player == null) null else id
        }

        /** Chooses again from [players] now ([otherwise] without one), and sends only when that is still the session behind [shown]. */
        @Synchronized fun control(shown: String?, action: String?, players: List<Player>, otherwise: Player? = null, last: String? = null): Boolean {
            val now = pick(players, last) ?: otherwise
            val current = show(now) // another player or none ends the session shown before
            val cmd = Cmd.values().firstOrNull { it.id == action }
            if (now == null || cmd == null || shown != current || !now.supports(cmd)) return false
            now.send(cmd)
            return true
        }
    }

    /** Where the song is at [now] (elapsedRealtime), -1 when the player does not say. Moves only while it really plays. */
    fun positionMs(state: Int?, position: Long, readAt: Long, speed: Float, now: Long, duration: Long): Long {
        if (position < 0) return -1
        val moved = if (state == PlaybackState.STATE_PLAYING && readAt in 1 until now) ((now - readAt) * speed).toLong() else 0
        return (position + moved).coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
    }

    /** The music apps' active sessions, none without notification access. */
    fun players(c: Context): List<Player> = try {
        c.getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(c, NotifProbeService::class.java))
            .filter { music(c, it.packageName) }.map(::player) // before reading: other apps' songs stay unread
    } catch (_: SecurityException) { emptyList() }

    private val musicApps = ConcurrentHashMap<String, Boolean>()

    private fun music(c: Context, pkg: String): Boolean = musicApps[pkg] ?: try {
        val pm = c.packageManager
        val audio = pm.getApplicationInfo(pkg, 0).category == ApplicationInfo.CATEGORY_AUDIO
        val browser = pm.queryIntentServices(Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(pkg), 0).isNotEmpty()
        isMusicApp(pkg, audio, browser).also { musicApps[pkg] = it }
    } catch (_: PackageManager.NameNotFoundException) { false }

    /** [pkg]'s name, null when it is not an installed, enabled music app. */
    fun label(c: Context, pkg: String): String? = try {
        val pm = c.packageManager
        val info = pm.getApplicationInfo(pkg, 0) // asked each time: the app may be gone since [musicApps] was filled
        if (info.enabled && music(c, pkg)) pm.getApplicationLabel(info).toString() else null
    } catch (_: PackageManager.NameNotFoundException) { null }

    /** [pkg]'s launcher icon at 96 px for the card's source line, or null. */
    fun icon(c: Context, pkg: String): Bitmap? = try {
        val d = c.packageManager.getApplicationIcon(pkg)
        Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, 96, 96); d.draw(android.graphics.Canvas(it)) }
    } catch (_: Throwable) { null }

    /** After the media button: [pkg] neither plays nor loads, so the key went nowhere. */
    fun silent(players: List<Player>, pkg: String) = players.none { it.pkg == pkg && ClusterMusic.isPlayingState(it.state) }

    private const val START_WAIT_MS = 8000L // a cold start on the head unit takes several seconds

    /** Starts [pkg] without a session: its media button, and its window when that is missing or brought no sound. */
    fun start(c: Context, pkg: String) {
        // shortcut: opening the window does not play; connect to its MediaBrowserService if the car shows that
        val button = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES) // a force-stopped app hears it too
        val to = c.packageManager.queryBroadcastReceivers(button, 0).firstOrNull { it.activityInfo.exported }?.activityInfo
        if (to == null) { Freeform.full(c, pkg); return }
        val app = c.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ if (silent(players(app), pkg)) Freeform.full(app, pkg) }, START_WAIT_MS)
        button.component = ComponentName(to.packageName, to.name)
        for (press in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            c.sendOrderedBroadcast(Intent(button).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(press, KeyEvent.KEYCODE_MEDIA_PLAY)), null)
    }

    private fun player(m: MediaController): Player {
        val state = m.playbackState
        val md = m.metadata
        return Player(m.packageName, m.sessionToken, state?.state, ClusterMusic.extractTitle(md).isNotEmpty(), state?.actions ?: 0, m, md) {
            val to = m.transportControls
            when (it) { Cmd.PLAY -> to.play(); Cmd.PAUSE -> to.pause(); Cmd.PREVIOUS -> to.skipToPrevious(); Cmd.NEXT -> to.skipToNext() }
        }
    }

    private const val ART = 192

    private fun bitmap(md: MediaMetadata): Bitmap? = ClusterMusic.BITMAP_KEYS.firstNotNullOfOrNull { md.getBitmap(it) }
    // content only: C5 App must not open its own files for another app's metadata
    private fun uri(md: MediaMetadata): Uri? = ClusterMusic.URI_KEYS.firstNotNullOfOrNull { md.getString(it)?.let(Uri::parse)?.takeIf { u -> u.scheme == "content" } }

    /** Changes with the song and with its cover (players often send the song first and the cover later); "" without one. */
    fun artKey(md: MediaMetadata?): String {
        if (md == null) return ""
        val bmp = bitmap(md)
        val uri = uri(md)
        if (bmp == null && uri == null) return ""
        val look = IntArray(64)
        try { bmp?.let { Bitmap.createScaledBitmap(it, 8, 8, true).getPixels(look, 0, 8, 0, 0, 8, 8) } } catch (_: Throwable) { return "" }
        return Integer.toHexString(listOf(ClusterMusic.extractTitle(md), ClusterMusic.extractArtist(md), uri, look.contentHashCode()).hashCode())
    }

    /** Every how many pixels a cover is read: [ART] or a little more on its short side, never a long strip in full. */
    fun sample(width: Int, height: Int): Int = maxOf(minOf(width, height) / ART, maxOf(width, height) / 2000, 1)

    /** The cover as a square of at most [ART] px, or null. */
    fun art(c: Context, md: MediaMetadata): Bitmap? = try {
        val full = bitmap(md) ?: uri(md)?.let { u ->
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { to, info, _ ->
                to.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                to.setTargetSampleSize(sample(info.size.width, info.size.height))
            }
        }
        full?.let { val side = minOf(it.width, it.height, ART); ThumbnailUtils.extractThumbnail(it, side, side) }
    } catch (_: Throwable) { null }
}
