package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitHandleTest {
    @Test fun handleXCentersOnSeamAndClampsToScreen() {
        assertEquals(948, SplitHandle.handleX(960, 24, 1920))
        assertEquals(628, SplitHandle.handleX(640, 24, 1920))
        assertEquals(0, SplitHandle.handleX(5, 24, 1920))
        assertEquals(1896, SplitHandle.handleX(1915, 24, 1920))
        assertEquals(0, SplitHandle.handleX(10, 24, 16))
    }

    @Test fun dragSeamRespectsMinimumPaneWidth() {
        assertEquals(1060, SplitHandle.dragSeam(960, 100f, 1920, 610))
        assertEquals(Freeform.MIN, SplitHandle.dragSeam(400, -300f, 1920, 610))
        assertEquals(1920 - Freeform.MIN, SplitHandle.dragSeam(1500, 300f, 1920, 610))
    }

    @Test fun visiblePkgsReadsNowVisiblePerActivity() {
        val d = """
          * Hist #0: ActivityRecord{1a u0 com.desaysv.launcher/.Launcher t2}
              mVisible=true mVisibleRequested=true nowVisible=true lastVisibleTime=-1s
          * Hist #0: ActivityRecord{2b u0 app.morphe.android.youtube/.morphe_black_1 t15492}
              mVisible=false mVisibleRequested=false nowVisible=false
          * Hist #0: ActivityRecord{3c u0 app.morphe.android.apps.maps/com.google.android.maps.MapsActivity t15464}
              mVisible=false nowVisible=false
          mResumedActivity: ActivityRecord{1a u0 com.desaysv.launcher/.Launcher t2}
        """.trimIndent()
        assertEquals(setOf("com.desaysv.launcher"), SplitHandle.visiblePkgs(d))
        assertEquals(setOf("com.desaysv.launcher", "app.morphe.android.youtube"), SplitHandle.visiblePkgs(d.replaceFirst("nowVisible=false", "nowVisible=true")))
        assertNull(SplitHandle.visiblePkgs("Permission Denial"))
    }

    @Test fun shouldCheckOnWindowEventFiltersOverlaysAndSplitApps() {
        val maps = "app.morphe.android.apps.maps"
        val yt = "com.google.android.youtube"
        val self = "app.ojapp"
        assertFalse(SplitHandle.shouldCheckOnWindowEvent(null, null, maps, yt, self))
        assertFalse(SplitHandle.shouldCheckOnWindowEvent(maps, "com.google.android.maps.MapsActivity", maps, yt, self))
        assertFalse(SplitHandle.shouldCheckOnWindowEvent(yt, "com.google.android.apps.youtube.Main", maps, yt, self))
        assertFalse(SplitHandle.shouldCheckOnWindowEvent(LauncherTap.SYSTEMUI, "android.widget.FrameLayout", maps, yt, self))
        assertFalse(SplitHandle.shouldCheckOnWindowEvent(self, "android.widget.FrameLayout", maps, yt, self))
        assertTrue(SplitHandle.shouldCheckOnWindowEvent(self, "app.ojapp.MainActivity", maps, yt, self))
        assertTrue(SplitHandle.shouldCheckOnWindowEvent(LauncherTap.LAUNCHER, "com.desaysv.launcher.activity.LauncherActivity", maps, yt, self))
        assertTrue(SplitHandle.shouldCheckOnWindowEvent("com.spotify.music", "com.spotify.music.MainActivity", maps, yt, self))
    }
}
