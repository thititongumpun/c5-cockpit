package app.ojapp

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterMusicTest {
    @Test fun formatsSongName() {
        assertEquals("Artist - Title", ClusterMusic.formatSongName("Title", "Artist"))
        assertEquals("Title", ClusterMusic.formatSongName("Title", ""))
        assertEquals("Artist", ClusterMusic.formatSongName("", "Artist"))
        assertEquals("", ClusterMusic.formatSongName("", ""))
    }

    @Test fun classifiesPlaybackStates() {
        assertTrue(ClusterMusic.isPlayingState(PlaybackState.STATE_PLAYING))
        assertTrue(ClusterMusic.isPlayingState(PlaybackState.STATE_BUFFERING))
        assertFalse(ClusterMusic.isPlayingState(PlaybackState.STATE_PAUSED))
        assertFalse(ClusterMusic.isPlayingState(PlaybackState.STATE_STOPPED))
        assertFalse(ClusterMusic.isPlayingState(null))

        assertTrue(ClusterMusic.isStoppedState(null))
        assertTrue(ClusterMusic.isStoppedState(PlaybackState.STATE_NONE))
        assertTrue(ClusterMusic.isStoppedState(PlaybackState.STATE_STOPPED))
        assertTrue(ClusterMusic.isStoppedState(PlaybackState.STATE_ERROR))
        assertFalse(ClusterMusic.isStoppedState(PlaybackState.STATE_PAUSED))
        assertFalse(ClusterMusic.isStoppedState(PlaybackState.STATE_PLAYING))
    }

    @Test fun calculatesPlayTimeMs() {
        assertNull(ClusterMusic.calcPlayTimeMs(10, 0, true, 1000L, 5000L))
        assertEquals(14_000 to 120_000, ClusterMusic.calcPlayTimeMs(10, 120, true, 1_000L, 5_000L))
        assertEquals(10_000 to 120_000, ClusterMusic.calcPlayTimeMs(10, 120, false, 1_000L, 5_000L))
        // Clamped at duration
        assertEquals(120_000 to 120_000, ClusterMusic.calcPlayTimeMs(115, 120, true, 1_000L, 20_000L))
    }
}
