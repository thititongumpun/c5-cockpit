package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleClusterTest {
    private val google = "app.morphe.android.apps.maps.automotive/com.google.android.apps.gmm.car.embedded.auxiliarymap.EmbeddedClusterActivity"
    private val dump = """
ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #2 (activities from top to bottom):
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
        fun next(readable: Boolean = true, there: Boolean = false, waiting: Boolean = false, shown: Boolean = false, tries: Int = 0) =
            GoogleCluster.next(readable, there, waiting, shown, tries)
        assertEquals(GoogleCluster.Step.OPEN, next())
        assertEquals("on the driver display the car's own map covers it", GoogleCluster.Step.MOVE, next(waiting = true, tries = 1))
        assertEquals("pulled back there while shown", GoogleCluster.Step.MOVE, next(waiting = true, shown = true))
        assertEquals(GoogleCluster.Step.SHOW, next(there = true, tries = 2))
        assertEquals(GoogleCluster.Step.KEEP, next(there = true, shown = true))
        assertEquals("crashed: open it again", GoogleCluster.Step.OPEN, next(shown = true))
        assertEquals("not without end", GoogleCluster.Step.GIVE_UP, next(tries = 6))
        assertEquals("a car that refuses the move", GoogleCluster.Step.GIVE_UP, next(waiting = true, tries = 6))
        assertEquals(GoogleCluster.Step.GIVE_UP, next(readable = false))
        assertEquals("one failed read", GoogleCluster.Step.KEEP, next(readable = false, shown = true))
    }

    @Test fun theMapFillsTheRoundWindowUnlessMapsGuides() {
        assertEquals("no route: the whole round window, the car in its middle", listOf(1290, 100, 600, 540), GoogleCluster.area(full = false, nav = false))
        assertEquals("guiding: the arrival bar ends above the car's own hint, and Maps draws it only from 360 dp", listOf(1290, 78, 600, 367), GoogleCluster.area(full = false, nav = true))
        assertEquals("guiding: above the car's assist icons", listOf(0, 0, 1920, 656), GoogleCluster.area(full = true, nav = true))
        assertEquals(listOf(0, 0, 1920, 720), GoogleCluster.area(full = true, nav = false))
    }
}
