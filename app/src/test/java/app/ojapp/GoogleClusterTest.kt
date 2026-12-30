package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleClusterTest {
    private val google = "app.morphe.android.apps.maps.automotive/com.google.android.apps.gmm.car.embedded.auxiliarymap.EmbeddedClusterActivity"
    private val dump = """
ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #2 (activities from top to bottom):
    * Task{a1 #18 visible=true type=standard mode=fullscreen A=10167:app.ojapp.cluster U=0 StackId=18 sz=1}
      * Hist #0: ActivityRecord{e12 u0 app.ojapp/.ClusterCover t18}
    * Task{b0 #15 visible=true type=standard mode=freeform I=$google U=0 StackId=15 sz=1}
      * Hist #0: ActivityRecord{586 u0 $google t15}
Display #0 (activities from top to bottom):
    * Task{59 #14 visible=true type=standard mode=fullscreen A=10167:app.ojapp U=0 StackId=14 sz=1}
      * Hist #0: ActivityRecord{9e8 u0 app.ojapp/.MainActivity t14}
"""

    @Test fun findsTasksOnlyOnTheirOwnDisplay() {
        assertEquals(15, GoogleCluster.taskOn(dump, 2, "EmbeddedClusterActivity"))
        assertEquals(null, GoogleCluster.taskOn(dump, 0, "EmbeddedClusterActivity"))
        assertEquals(14, GoogleCluster.taskOn(dump, 0))
        assertEquals(null, GoogleCluster.taskOn("Permission Denial: can't dump ActivityManager", 2))
        assertEquals(null, GoogleCluster.taskOn(dump.replace("Display #2", "Display #21"), 2))
    }

    @Test fun ourMapStaysUnlessGooglesIsReallyThere() {
        fun next(readable: Boolean = true, top: Boolean = false, shown: Boolean = false, starts: Int = 0) = GoogleCluster.next(readable, top, shown, starts)
        assertEquals(GoogleCluster.Step.OPEN, next())
        assertEquals(GoogleCluster.Step.SHOW, next(top = true, starts = 1))
        assertEquals(GoogleCluster.Step.KEEP, next(top = true, shown = true))
        assertEquals("crashed or covered: open it again", GoogleCluster.Step.OPEN, next(shown = true))
        assertEquals("not without end", GoogleCluster.Step.GIVE_UP, next(starts = 3))
        assertEquals(GoogleCluster.Step.GIVE_UP, next(readable = false))
        assertEquals("one failed read", GoogleCluster.Step.KEEP, next(readable = false, shown = true))
    }

    @Test fun theBoxFillsTheRoundWindowUnlessMapsGuides() {
        assertEquals("no route: down to the round window's lower edge", 570, GoogleCluster.boxBottom(nav = false))
        assertEquals("guiding: the arrival bar ends above the car's own hint", 445, GoogleCluster.boxBottom(nav = true))
    }
}
