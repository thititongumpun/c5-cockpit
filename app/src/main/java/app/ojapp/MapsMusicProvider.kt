package app.ojapp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.SystemClock
import androidx.core.os.bundleOf

/**
 * The music card of the Maps Automotive build: `ContentResolver.call` on `content://app.ojapp.music`. Only for that Maps
 * package signed with the store's certificate; anyone else gets an empty Bundle and reaches no player.
 * - `snapshot`: the song of [MapsMusic.pick], empty without one: sessionId, source, title, artist, playing, positionMs
 *   (-1 unknown), durationMs (0 unknown), actions (of play, pause, previous, next), artKey ("" without a cover).
 *   With no song, the music app heard last offers play alone, under its name; control then starts it.
 * - `art`, arg = artKey, extras sessionId: `art`, a Bitmap of at most 192x192, while both are still current.
 * - `icon`, extras sessionId: `icon`, the shown app's own icon as a Bitmap of 96x96.
 * - `control`, arg = the action, extras sessionId: `accepted`; false when another session took over since that snapshot.
 */
class MapsMusicProvider : ContentProvider() {
    companion object {
        /** The certificate (SHA-256) of the Maps Automotive builds in our store. Not C5 App's own. */
        private const val STORE = "b925295945a8b10a3aed796775ce359d99fcc3a6cbf1c1829ec7e9088f152684"

        fun trusted(caller: String?, signedWith: (String) -> Boolean): Boolean = BatteryProvider.allowed(caller) && signedWith(STORE)
    }

    /** The answers without Android's Bundle and sessions. */
    class Desk(
        private val players: () -> List<MapsMusic.Player>,
        private val song: (MapsMusic.Player) -> Map<String, Any?>,
        private val art: (MapsMusic.Player, String) -> Any?,
        private val label: (String) -> String? = { null },
        private val last: () -> String? = { null },
        private val remember: (String) -> Unit = {},
        private val start: (String) -> Unit = {},
        private val icon: (String) -> Any? = { null },
        private val hint: () -> String = { "" },
    ) {
        private val board = MapsMusic.Board()

        private fun name(pkg: String) = when {
            pkg == "com.spotify.music" -> "Spotify"
            "youtube.music" in pkg -> "YouTube Music"
            else -> label(pkg) ?: pkg
        }

        /** The app shown last as a paused session that can only play, while it is still an installed music app. */
        private fun resume(): MapsMusic.Player? {
            val pkg = last()?.takeIf { label(it) != null } ?: return null
            return MapsMusic.Player(pkg, "resume:$pkg", PlaybackState.STATE_PAUSED, true, PlaybackState.ACTION_PLAY) { start(pkg) }
        }

        fun answer(trusted: Boolean, method: String, arg: String?, sessionId: String?): Map<String, Any?> {
            if (!trusted) return emptyMap()
            return when (method) {
                "snapshot" -> {
                    val real = MapsMusic.pick(players(), last())
                    val now = real ?: resume()
                    val id = board.show(now)
                    // only what is heard: an old paused song of another app must not become the app to start
                    if (real != null && real.state == PlaybackState.STATE_PLAYING && real.pkg != last()) remember(real.pkg)
                    if (now == null) return emptyMap()
                    val source = name(now.pkg)
                    val shown = if (real != null) song(real) else
                        mapOf("title" to hint().ifEmpty { source }, "artist" to "", "positionMs" to -1L, "durationMs" to 0L, "artKey" to "")
                    shown + mapOf(
                        "sessionId" to id,
                        "source" to source,
                        "playing" to ClusterMusic.isPlayingState(now.state),
                        "actions" to MapsMusic.Cmd.values().filter(now::supports).map { it.id },
                    )
                }
                "art" -> {
                    val real = MapsMusic.pick(players(), last())
                    val id = board.show(real ?: resume()) // also without a player: that ends the session shown before
                    val cover = if (real == null || arg == null || id != sessionId) null else art(real, arg)
                    if (cover == null) emptyMap() else mapOf("art" to cover)
                }
                "icon" -> {
                    val now = MapsMusic.pick(players(), last()) ?: resume()
                    val picture = if (now == null || board.show(now) != sessionId) null else icon(now.pkg)
                    if (picture == null) emptyMap() else mapOf("icon" to picture)
                }
                "control" -> {
                    val now = players()
                    mapOf("accepted" to board.control(sessionId, arg, now, if (MapsMusic.pick(now) == null) resume() else null, last()))
                }
                else -> emptyMap()
            }
        }
    }

    private val desk = Desk({ context?.let(MapsMusic::players).orEmpty() }, ::song, { player, key ->
        val md = player.metadata
        context?.let { c -> md?.takeIf { MapsMusic.artKey(it) == key }?.let { MapsMusic.art(c, it) } }
    },
        label = { pkg -> context?.let { MapsMusic.label(it, pkg) } },
        last = { context?.let(Prefs::mapsMusicLast) },
        remember = { pkg -> context?.let { Prefs.setMapsMusicLast(it, pkg) } },
        start = { pkg -> context?.let { MapsMusic.start(it, pkg) } },
        icon = { pkg -> context?.let { MapsMusic.icon(it, pkg) } },
        hint = { if (java.util.Locale.getDefault().language == "th") "แตะเพื่อเล่น" else "Tap to play" },
    )

    private fun song(player: MapsMusic.Player): Map<String, Any?> {
        val md = player.metadata
        val state = player.controller?.playbackState
        val duration = (md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0).coerceAtLeast(0)
        return mapOf(
            "title" to ClusterMusic.extractTitle(md),
            "artist" to ClusterMusic.extractArtist(md),
            "positionMs" to if (state == null) -1L else
                MapsMusic.positionMs(state.state, state.position, state.lastPositionUpdateTime, state.playbackSpeed, SystemClock.elapsedRealtime(), duration),
            "durationMs" to duration,
            "artKey" to MapsMusic.artKey(md),
        )
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val uid = Binder.getCallingUid()
        val pm = context?.packageManager
        // callingPackage is checked against the uid by ContentProvider itself; the certificate is read for that uid.
        val ok = pm != null && trusted(callingPackage) { sha ->
            pm.hasSigningCertificate(uid, sha.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), PackageManager.CERT_INPUT_SHA256)
        }
        val row = desk.answer(ok, method, arg, extras?.getString("sessionId"))
        return bundleOf(*row.map { (k, v) -> k to if (v is List<*>) v.filterIsInstance<String>().toTypedArray() else v }.toTypedArray())
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
