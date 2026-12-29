package app.ojapp

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsMusicProviderTest {
    private val maps = "app.morphe.android.apps.maps.automotive"
    private val store = "b925295945a8b10a3aed796775ce359d99fcc3a6cbf1c1829ec7e9088f152684"
    private val sent = mutableListOf<String>()
    private var reads = 0
    private val spotify = MapsMusic.Player("com.spotify.music", "t", PlaybackState.STATE_PLAYING, true,
        PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT) { sent += it.id }
    private var playing: List<MapsMusic.Player> = listOf(spotify)
    private val desk = MapsMusicProvider.Desk({ reads++; playing }, { mapOf("title" to "Song", "artKey" to "k1") }, { _, key -> if (key == "k1") "cover" else null })

    private fun id() = desk.answer(true, "snapshot", null, null)["sessionId"] as String

    @Test fun wrongPackageGetsNothing() {
        assertFalse(MapsMusicProvider.trusted("app.morphe.android.apps.maps") { true })
        assertFalse(MapsMusicProvider.trusted(null) { true })
        assertTrue(MapsMusicProvider.trusted(maps) { it == store })
    }

    @Test fun wrongSignerGetsNothing() {
        assertFalse("every signer but the store's", MapsMusicProvider.trusted(maps) { it != store })
        assertFalse(MapsMusicProvider.trusted(maps) { false })
    }

    @Test fun untrustedCallerLeaksNothingAndSendsNothing() {
        val id = id()
        reads = 0
        assertEquals(emptyMap<String, Any?>(), desk.answer(false, "snapshot", null, null))
        assertEquals(emptyMap<String, Any?>(), desk.answer(false, "art", "k1", id))
        assertEquals(emptyMap<String, Any?>(), desk.answer(false, "control", "next", id))
        assertEquals(0, reads) // the sessions are not even read
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun snapshotNamesTheSessionItsSourceAndItsButtons() {
        val row = desk.answer(true, "snapshot", null, null)
        assertEquals("Spotify", row["source"])
        assertEquals(true, row["playing"])
        assertEquals(listOf("pause", "next"), row["actions"])
        assertEquals("Song", row["title"])
        assertNotNull(row["sessionId"])
        playing = listOf(MapsMusic.Player("app.morphe.android.apps.youtube.music", "y", PlaybackState.STATE_PAUSED, true, 0) {})
        assertEquals("YouTube Music", desk.answer(true, "snapshot", null, null)["source"])
        assertEquals(false, desk.answer(true, "snapshot", null, null)["playing"])
    }

    @Test fun revokedAccessIsAnEmptyAnswerAndForgetsTheSession() {
        val id = id()
        playing = emptyList() // what MapsMusic.players answers without notification access
        assertEquals(emptyMap<String, Any?>(), desk.answer(true, "snapshot", null, null))
        assertEquals(mapOf("accepted" to false), desk.answer(true, "control", "next", id))
        playing = listOf(spotify)
        assertEquals(mapOf("accepted" to false), desk.answer(true, "control", "next", id)) // granted again: a new session id
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun accessLostSeenByAnyRequestEndsTheSession() {
        for (method in listOf("art" to "k1", "art" to null, "control" to "next", "control" to "unknown")) {
            playing = listOf(spotify)
            val id = id()
            playing = emptyList()
            desk.answer(true, method.first, method.second, id)
            playing = listOf(spotify) // the same player again, and no snapshot yet
            assertEquals("$method", mapOf("accepted" to false), desk.answer(true, "control", "next", id))
            assertEquals("$method", emptyMap<String, Any?>(), desk.answer(true, "art", "k1", id))
            assertEquals("$method", mapOf("accepted" to true), desk.answer(true, "control", "next", id()))
        }
        assertEquals(List(4) { "next" }, sent)
    }

    @Test fun idFromBeforeARestartDoesNothing() {
        val old = id()
        val restarted = MapsMusicProvider.Desk({ playing }, { emptyMap() }, { _, _ -> "cover" })
        assertEquals(mapOf("accepted" to false), restarted.answer(true, "control", "next", old))
        restarted.answer(true, "snapshot", null, null)
        assertEquals(mapOf("accepted" to false), restarted.answer(true, "control", "next", old))
        assertEquals(emptyMap<String, Any?>(), restarted.answer(true, "art", "k1", old))
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun unknownOrUnsupportedCommandsAreRefused() {
        val id = id()
        for (action in listOf("stop", "seek", "NEXT", "", null, "previous", "play"))
            assertEquals("$action", mapOf("accepted" to false), desk.answer(true, "control", action, id))
        assertEquals(emptyMap<String, Any?>(), desk.answer(true, "delete", "next", id))
        assertEquals(mapOf("accepted" to false), desk.answer(true, "control", "next", null))
        assertEquals(emptyList<String>(), sent)
        assertEquals(mapOf("accepted" to true), desk.answer(true, "control", "next", id))
        assertEquals(listOf("next"), sent)
    }

    @Test fun artOnlyForTheShownSessionAndItsCurrentCover() {
        val id = id()
        assertEquals(mapOf("art" to "cover"), desk.answer(true, "art", "k1", id))
        assertEquals(emptyMap<String, Any?>(), desk.answer(true, "art", "k0", id))
        assertEquals(emptyMap<String, Any?>(), desk.answer(true, "art", "k1", "other"))
        assertEquals(emptyMap<String, Any?>(), desk.answer(true, "art", null, id))
        playing = listOf(MapsMusic.Player("com.spotify.music", "t2", PlaybackState.STATE_PLAYING, true, 0) {})
        assertEquals(emptyMap<String, Any?>(), desk.answer(true, "art", "k1", id))
    }

    private val cloud = "com.soundcloud.android"
    private var last: String? = null
    private var installed = true
    private val writes = mutableListOf<String>()
    private val started = mutableListOf<String>()
    private val car = MapsMusicProvider.Desk({ playing }, { mapOf("title" to "Song", "artKey" to "k1") }, { _, _ -> "cover" },
        label = { if (installed && it == cloud) "SoundCloud" else null }, last = { last },
        remember = { last = it; writes += it }, start = { started += it }, icon = { "icon of $it" }, hint = { "Tap to play" })

    private fun cloudPlayer() = MapsMusic.Player(cloud, "c", PlaybackState.STATE_PLAYING, true, PlaybackState.ACTION_SKIP_TO_NEXT) { sent += it.id }

    @Test fun anyMusicAppIsShownUnderItsOwnNameAndControlled() {
        playing = listOf(cloudPlayer())
        val row = car.answer(true, "snapshot", null, null)
        assertEquals("SoundCloud", row["source"])
        assertEquals(mapOf("accepted" to true), car.answer(true, "control", "next", row["sessionId"] as String))
        assertEquals(listOf("next"), sent)
    }

    @Test fun iconOfTheShownAppOnly() {
        playing = listOf(cloudPlayer())
        val id = car.answer(true, "snapshot", null, null)["sessionId"] as String
        assertEquals(mapOf("icon" to "icon of $cloud"), car.answer(true, "icon", null, id))
        assertEquals(emptyMap<String, Any?>(), car.answer(true, "icon", null, "other"))
        assertEquals(emptyMap<String, Any?>(), car.answer(false, "icon", null, id))
        playing = emptyList(); last = cloud // the offer of the last app has its icon too
        val offer = car.answer(true, "snapshot", null, null)["sessionId"] as String
        assertEquals(mapOf("icon" to "icon of $cloud"), car.answer(true, "icon", null, offer))
    }

    @Test fun theShownAppIsRememberedOnce() {
        playing = listOf(cloudPlayer())
        repeat(3) { car.answer(true, "snapshot", null, null) }
        assertEquals(listOf(cloud), writes)
    }

    @Test fun anotherAppsPausedSongDoesNotBecomeTheLastApp() {
        last = cloud
        playing = listOf(MapsMusic.Player("com.spotify.music", "s", PlaybackState.STATE_PAUSED, true, PlaybackState.ACTION_PLAY) { sent += it.id })
        assertEquals("Spotify", car.answer(true, "snapshot", null, null)["source"])
        assertEquals(emptyList<String>(), writes)
        assertEquals(cloud, last)
    }

    @Test fun nothingPlayingOffersTheLastAppAndPlayStartsIt() {
        playing = emptyList()
        last = cloud
        val row = car.answer(true, "snapshot", null, null)
        val id = row["sessionId"] as String?
        assertEquals(mapOf("sessionId" to id, "source" to "SoundCloud", "title" to "Tap to play", "artist" to "", "playing" to false,
            "positionMs" to -1L, "durationMs" to 0L, "actions" to listOf("play"), "artKey" to ""), row)
        assertNotNull(id)
        assertEquals(id, car.answer(true, "snapshot", null, null)["sessionId"])
        assertEquals(emptyMap<String, Any?>(), car.answer(true, "art", "", id))
        for (action in listOf("pause", "next", "previous")) assertEquals(action, mapOf("accepted" to false), car.answer(true, "control", action, id))
        assertEquals(mapOf("accepted" to false), car.answer(true, "control", "play", "other"))
        assertEquals(emptyList<String>(), started)
        assertEquals(mapOf("accepted" to true), car.answer(true, "control", "play", id))
        assertEquals(listOf(cloud), started)
        assertEquals(emptyList<String>(), writes)
    }

    @Test fun noOfferForAnAppThatIsGone() {
        playing = emptyList()
        assertEquals("nothing remembered", emptyMap<String, Any?>(), car.answer(true, "snapshot", null, null))
        last = cloud
        val id = car.answer(true, "snapshot", null, null)["sessionId"] as String?
        assertNotNull(id)
        installed = false
        assertEquals(mapOf("accepted" to false), car.answer(true, "control", "play", id))
        assertEquals(emptyMap<String, Any?>(), car.answer(true, "snapshot", null, null))
        assertEquals(emptyList<String>(), started)
    }

    @Test fun aRealSessionTakesOverFromTheOffer() {
        playing = emptyList()
        last = cloud
        val offer = car.answer(true, "snapshot", null, null)["sessionId"] as String?
        assertNotNull(offer)
        playing = listOf(cloudPlayer())
        assertEquals(mapOf("accepted" to false), car.answer(true, "control", "play", offer))
        val row = car.answer(true, "snapshot", null, null)
        assertEquals("Song", row["title"])
        assertNotEquals(offer, row["sessionId"])
        assertEquals(emptyList<String>(), started)
    }
}
