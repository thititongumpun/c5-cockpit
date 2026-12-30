package app.ojapp

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsMusicTest {
    private val spotify = "com.spotify.music"
    private val ytm = "app.morphe.android.apps.youtube.music"
    private val all = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
    private val sent = mutableListOf<String>()

    private fun player(pkg: String, state: Int?, titled: Boolean = true, token: Any = pkg, actions: Long = all) =
        MapsMusic.Player(pkg, token, state, titled, actions) { sent += "$pkg ${it.id}" }

    @Test fun playingBeatsPaused() {
        val paused = player(spotify, PlaybackState.STATE_PAUSED)
        val playing = player(ytm, PlaybackState.STATE_PLAYING)
        assertSame(playing, MapsMusic.pick(listOf(paused, playing)))
        assertSame(playing, MapsMusic.pick(listOf(playing, paused)))
        // the same state: the system's order, its most recently used session first
        val other = player(spotify, PlaybackState.STATE_PLAYING)
        assertSame(other, MapsMusic.pick(listOf(other, playing)))
        assertSame(playing, MapsMusic.pick(listOf(playing, other)))
    }

    @Test fun twoPausedAppsTheOneHeardLastKeepsTheCard() {
        val a = player(spotify, PlaybackState.STATE_PAUSED)
        val b = player(ytm, PlaybackState.STATE_PAUSED)
        assertSame(b, MapsMusic.pick(listOf(a, b), last = ytm))
        assertSame(a, MapsMusic.pick(listOf(a, b), last = spotify))
        assertSame(a, MapsMusic.pick(listOf(a, b), last = "gone.app")) // the system's order as before
        assertSame(a, MapsMusic.pick(listOf(a, player(ytm, PlaybackState.STATE_PAUSED, titled = false)), last = ytm))
        val playing = player(spotify, PlaybackState.STATE_PLAYING)
        assertSame(playing, MapsMusic.pick(listOf(playing, b), last = ytm)) // sound still wins
        // the buttons go to the same one
        val board = MapsMusic.Board()
        val id = board.show(MapsMusic.pick(listOf(a, b), last = ytm))!!
        assertTrue(board.control(id, "play", listOf(a, b), last = ytm))
        assertEquals("$ytm play", sent.last())
    }

    @Test fun aStartedAppThatStaysSilentGetsItsWindow() {
        assertTrue(MapsMusic.silent(emptyList(), ytm))
        assertTrue(MapsMusic.silent(listOf(player(ytm, PlaybackState.STATE_PAUSED), player(spotify, PlaybackState.STATE_PLAYING)), ytm))
        assertFalse(MapsMusic.silent(listOf(player(ytm, PlaybackState.STATE_PLAYING)), ytm))
        assertFalse(MapsMusic.silent(listOf(player(ytm, PlaybackState.STATE_BUFFERING)), ytm))
    }

    @Test fun soundBeatsLoading() {
        val playing = player(ytm, PlaybackState.STATE_PLAYING)
        val paused = player(ytm, PlaybackState.STATE_PAUSED)
        listOf(PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING).forEach {
            val loading = player(spotify, it)
            assertSame("state $it", playing, MapsMusic.pick(listOf(loading, playing)))
            assertSame("state $it", loading, MapsMusic.pick(listOf(paused, loading)))
        }
    }

    @Test fun aLargeCoverIsReadSampled() {
        assertEquals(1, MapsMusic.sample(100, 100))
        assertEquals(1, MapsMusic.sample(300, 300))
        assertEquals(3, MapsMusic.sample(1280, 720))
        assertEquals(20, MapsMusic.sample(4000, 4000))
        assertEquals(50, MapsMusic.sample(192, 100_000)) // a strip: its long side counts
    }

    @Test fun anyMusicAppButNoVideoApp() {
        listOf(spotify, ytm, "com.google.android.apps.youtube.music").forEach { assertTrue(it, MapsMusic.isMusicApp(it, false, false)) }
        assertTrue("says it is audio", MapsMusic.isMusicApp("com.apple.android.music", true, false))
        assertTrue("has a media browser", MapsMusic.isMusicApp("com.soundcloud.android", false, true))
        assertFalse(MapsMusic.isMusicApp("com.netflix.mediaclient", false, false))
        listOf("app.ojapp", "com.google.android.apps.maps", "app.morphe.android.apps.maps", "app.morphe.android.apps.maps.automotive").forEach {
            assertFalse(it, MapsMusic.isMusicApp(it, true, true))
        }
        // owner 2026-12-30: YouTube too, for its sound while Maps stays in front
        listOf("com.google.android.youtube", "app.morphe.android.youtube", "app.revanced.android.youtube").forEach { assertTrue(it, MapsMusic.isMusicApp(it, false, false)) }
    }

    @Test fun pausedCanResume() {
        val paused = listOf(player(spotify, PlaybackState.STATE_PAUSED))
        val board = MapsMusic.Board()
        val id = board.show(MapsMusic.pick(paused))!!
        assertTrue(board.control(id, "play", paused))
        assertEquals(listOf("$spotify play"), sent)
    }

    @Test fun stoppedHides() {
        listOf(PlaybackState.STATE_STOPPED, PlaybackState.STATE_NONE, PlaybackState.STATE_ERROR, null).forEach {
            assertNull("state $it", MapsMusic.pick(listOf(player(spotify, it))))
        }
        // an app that was opened and has nothing loaded; while it plays, a gap in the metadata keeps the card
        assertNull(MapsMusic.pick(listOf(player(spotify, PlaybackState.STATE_PAUSED, titled = false))))
        assertEquals(spotify, MapsMusic.pick(listOf(player(spotify, PlaybackState.STATE_PLAYING, titled = false)))?.pkg)
        assertNull(MapsMusic.Board().show(null))
    }

    @Test fun staleSessionCannotSkip() {
        val board = MapsMusic.Board()
        val shown = board.show(player(spotify, PlaybackState.STATE_PLAYING))!!
        // YouTube Music took over between the card's last read and the tap
        val now = listOf(player(ytm, PlaybackState.STATE_PLAYING), player(spotify, PlaybackState.STATE_PAUSED))
        assertFalse(board.control(shown, "next", now))
        assertEquals(emptyList<String>(), sent)
        val fresh = board.show(MapsMusic.pick(now))!!
        assertNotEquals(shown, fresh)
        assertFalse(board.control(shown, "next", now))
        assertEquals(emptyList<String>(), sent)
        assertTrue(board.control(fresh, "next", now))
        assertEquals(listOf("$ytm next"), sent)
    }

    @Test fun aNewSessionOfTheSameAppIsAnotherSession() {
        val board = MapsMusic.Board()
        val first = board.show(player(spotify, PlaybackState.STATE_PLAYING, token = "a"))!!
        assertEquals(first, board.show(player(spotify, PlaybackState.STATE_PAUSED, token = "a")))
        assertFalse(board.control(first, "pause", listOf(player(spotify, PlaybackState.STATE_PLAYING, token = "b"))))
        assertNotEquals(first, board.show(player(spotify, PlaybackState.STATE_PLAYING, token = "b")))
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun position_movesOnlyWhilePlayingAndNeverGuesses() {
        val playing = PlaybackState.STATE_PLAYING
        assertEquals(14_000L, MapsMusic.positionMs(playing, 10_000, 1_000, 1f, 5_000, 120_000))
        assertEquals(18_000L, MapsMusic.positionMs(playing, 10_000, 1_000, 2f, 5_000, 120_000))
        assertEquals(10_000L, MapsMusic.positionMs(PlaybackState.STATE_PAUSED, 10_000, 1_000, 1f, 5_000, 120_000))
        assertEquals(10_000L, MapsMusic.positionMs(PlaybackState.STATE_BUFFERING, 10_000, 1_000, 1f, 5_000, 120_000))
        assertEquals(120_000L, MapsMusic.positionMs(playing, 119_000, 1_000, 1f, 9_000, 120_000))
        assertEquals(10_000L, MapsMusic.positionMs(playing, 10_000, 0, 1f, 5_000, 120_000)) // no time of the reading
        assertEquals(-1L, MapsMusic.positionMs(playing, -1, 1_000, 1f, 5_000, 120_000)) // the player does not know it
    }
}
