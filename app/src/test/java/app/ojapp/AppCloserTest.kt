package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCloserTest {
    // AOSP 11 shapes (the car's real text arrives with the `close what:"recents"/"procs"` probe rows)
    private val recents = """
        ACTIVITY MANAGER RECENT TASKS (dumpsys activity recents)
          * Recent #0: Task{a1b2c3 #41 visible=true type=standard mode=fullscreen translucent=false A=10098:app.ojapp U=0 StackId=41 sz=1}
            intent={act=android.intent.action.MAIN cat=[android.intent.category.LAUNCHER] flg=0x10000000 cmp=app.ojapp/.MainActivity}
          * Recent #1: Task{d4e5f6 #39 visible=false type=standard mode=fullscreen translucent=true A=10121:com.google.android.youtube U=0 StackId=39 sz=1}
            realActivity={com.google.android.youtube/com.google.android.apps.youtube.app.watchwhile.MainActivity}
          * Recent #2: Task{0a0b0c #12 visible=false type=home mode=fullscreen translucent=true I=com.desaysv.launcher/.Launcher U=0 StackId=0 sz=1}
          * Recent #3: Task{112233 #37 visible=false type=standard mode=fullscreen translucent=true A=10130:app.morphe.android.apps.maps U=0 StackId=37 sz=1}
    """.trimIndent()
    private val procs = """
        ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)
          *APP* UID 10121 ProcessRecord{9f8e7d 4321:com.google.android.youtube/u0a121}
          *APP* UID 10140 ProcessRecord{1a2b3c 5001:com.spotify.music:remote/u0a140}
          *PERS* UID 1000 ProcessRecord{77aa11 900:system/1000}
    """.trimIndent()
    private val apps = listOf("app.morphe.android.apps.maps" to "Maps", "com.desaysv.launcher" to "Launcher", "com.google.android.youtube" to "YouTube", "com.spotify.music" to "Spotify")

    @Test fun openApps_recentsOrder_noRepeats() {
        assertEquals(listOf("app.ojapp", "com.google.android.youtube", "com.desaysv.launcher", "app.morphe.android.apps.maps"), AppCloser.openApps(recents))
        assertTrue(AppCloser.openApps("Permission Denial: can't dump ActivityManager").isEmpty())
        assertTrue(AppCloser.openApps("").isEmpty())
    }

    @Test fun alive_exactPackage_unknownWithoutProcessList() {
        assertEquals(true, AppCloser.alive(procs, "com.google.android.youtube"))
        assertEquals(true, AppCloser.alive(procs, "com.spotify.music"))       // only its :remote process is left
        assertEquals(false, AppCloser.alive(procs, "com.google.android"))     // a prefix is not the app
        assertEquals(false, AppCloser.alive(procs, "app.morphe.android.apps.maps"))
        assertNull(AppCloser.alive("", "com.google.android.youtube"))
        assertNull(AppCloser.alive("Permission Denial", "com.google.android.youtube"))
    }

    @Test fun pick_openAppsFirst_fallbackToAllLaunchable_neverHidden() {
        val hidden = setOf("app.ojapp", "com.desaysv.launcher")
        assertEquals(listOf("com.google.android.youtube" to "YouTube", "app.morphe.android.apps.maps" to "Maps"), AppCloser.pick(AppCloser.openApps(recents), apps, hidden))
        assertEquals(listOf("Maps", "YouTube", "Spotify"), AppCloser.pick(emptyList(), apps, hidden).map { it.second })
    }

    @Test fun report_saysWhatHappened_andMarksFailuresForTheBanner() {
        assertEquals(Ui.Result.OK, Ui.result(AppCloser.report("YouTube", false)))
        assertEquals(Ui.Result.ERROR, Ui.result(AppCloser.report("JaecooApp", true)))
        assertEquals(Ui.Result.OK, Ui.result(AppCloser.report("YouTube", null)))
        assertEquals(Ui.Result.BUSY, Ui.result("กำลังปิด YouTube…"))
    }
}
