package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarProbeTest {
    @Test fun speechLogTracksOverlappingFocusRequestsWithoutRecordingOtherClients() {
        val log = CarProbe.SpeechLog()
        val tag = "I/MediaFocusControl(  520): "
        fun request(pid: Int, pkg: String, gain: Int) = log.parse(tag +
            "requestAudioFocus() from uid/pid 10167/$pid clientId=android.media.AudioManager@aba9377 callingPack=$pkg req=$gain flags=0x0 sdk=30")
        fun release(pid: Int) = log.parse(tag + "abandonAudioFocus() from uid/pid 10167/$pid clientId=android.media.AudioManager@aba9377")
        assertNull(request(42, "other.app", 1))
        assertEquals(mapOf("what" to "focusRequest", "pkg" to "app.ojapp", "gain" to 4), request(43, "app.ojapp", 4))
        val maps = BatteryProvider.MAPS_AUTO
        assertEquals(mapOf("what" to "focusRequest", "pkg" to maps, "gain" to 3), request(44, maps, 3))
        assertNull(release(42))
        assertEquals(mapOf("what" to "focusAbandon", "pkg" to "app.ojapp"), release(43))
        assertEquals(mapOf("what" to "focusAbandon", "pkg" to maps), release(44))
        assertNull(release(44))
        val bound = "I/TextToSpeech( 3360): Connected to ComponentInfo"
        assertEquals(mapOf("what" to "logcat", "l" to bound), log.parse(bound))
        assertNull(log.parse(bound))
    }

    @Test fun mapsRowKeepsOnlyTheNoDuckAndCarSpeedLines() {
        assertEquals(mapOf("what" to "GuidanceFocus", "l" to "music kept: usage 12, gain 3, mode 0, call 0"),
            CarProbe.mapsRow("I/MorpheGuidanceFocus( 3360): music kept: usage 12, gain 3, mode 0, call 0"))
        assertEquals(mapOf("what" to "WheelSpeed", "l" to "Maps gets the car's speed from android.car: 8.3 m/s"),
            CarProbe.mapsRow("I/MorpheWheelSpeed( 3360): Maps gets the car's speed from android.car: 8.3 m/s"))
        assertEquals(mapOf("what" to "musicVol", "v" to 5),
            CarProbe.mapsRow("I/dsp_module|mixer_controller(  579): tinymix_set_value: control: Media_Vol; values: 5; num_values 1:"))
        assertEquals(mapOf("what" to "naviChannel", "v" to 1),
            CarProbe.mapsRow("I/dsp_hal|Dsp(  579): setChannel: channel type is navi, channel state 1"))
        assertNull(CarProbe.mapsRow("I/dsp_module|mixer_controller(  579): tinymix_set_value: control: Channel; values: 0; num_values 1:"))
        assertNull(CarProbe.mapsRow("I/MorpheSendToCar( 3360): shared place"))
        assertEquals(mapOf("what" to "sentTrip", "l" to "left to Maps, params q,ftid"), CarProbe.mapsRow("I/MorpheSendToCar( 3360): C5 sent trip: left to Maps, params q,ftid"))
        assertEquals(mapOf("what" to "forecast", "l" to "stops=1 arrive_wh=30100 km=41.0 min=44 quality=ok charge_stops=0"),
            CarProbe.mapsRow("I/MorpheBydBattery( 3360): C5 energy forecast: stops=1 arrive_wh=30100 km=41.0 min=44 quality=ok charge_stops=0"))
        assertNull(CarProbe.mapsRow("I/MorpheBydBattery( 3360): C5 battery 80.0% 48840/61050 Wh, ok"))
    }

    @Test fun idsAreUniqueAndKeepTheControls() {
        assertEquals(CarValueProbe.IDS.size, CarValueProbe.IDS.toSet().size)
        assertTrue(CarValueProbe.IDS.contains(327682 to 44))
        assertTrue(CarValueProbe.IDS.contains(327684 to 110))
    }
}
