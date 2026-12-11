package app.ojapp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FreeformBubbleTest {
    // car centre screen 1920x720, dock covers the bottom 110 px, default window 800x450
    @Test fun fourCornersStayOnScreenAboveTheDock() {
        assertArrayEquals(intArrayOf(0, 0, 800, 450), Freeform.bounds(0, 1920, 720))
        assertArrayEquals(intArrayOf(1120, 0, 1920, 450), Freeform.bounds(1, 1920, 720))
        assertArrayEquals(intArrayOf(0, 160, 800, 610), Freeform.bounds(2, 1920, 720))
        assertArrayEquals(intArrayOf(1120, 160, 1920, 610), Freeform.bounds(3, 1920, 720))
    }

    @Test fun windowIsShrunkToFitASmallScreen() {
        assertArrayEquals(intArrayOf(0, 0, 600, 390), Freeform.bounds(0, 600, 500)) // 500 - 110 dock = 390
    }

    @Test fun fitKeepsTheWindowOnScreenAndAboveMin() {
        assertArrayEquals(intArrayOf(100, 50, 900, 500), Freeform.fit(100, 50, 800, 450, 1920, 610))
        assertArrayEquals(intArrayOf(1120, 160, 1920, 610), Freeform.fit(1500, 400, 800, 450, 1920, 610)) // pushed back inside
        assertArrayEquals(intArrayOf(0, 0, 300, 300), Freeform.fit(-50, -50, 10, 10, 1920, 610)) // min 300
        assertArrayEquals(intArrayOf(0, 0, 1920, 610), Freeform.fit(0, 0, 5000, 5000, 1920, 610)) // capped to the area
    }

    @Test fun bubbleStartsBottomRightAboveTheDock() {
        assertEquals(Pair(1920 - 72 - 24, 720 - Freeform.DOCK_PX - 72 - 36), Bubble.homeSpot(1920, 720, 72, 24, 36))
    }

    @Test fun appRowOpensRightOfTheBubbleOrLeftAtTheEdge() {
        assertEquals(24 + 88 + 12, Bubble.rowLeft(24, 88, 500, 1920, 12))
        assertEquals(1800 - 12 - 500, Bubble.rowLeft(1800, 88, 500, 1920, 12))
        assertEquals(0, Bubble.rowLeft(100, 88, 900, 800, 12)) // wider than the screen: pinned to the edge
    }

    @Test fun resizeMovesOnlyTheDraggedCorner() {
        val r = intArrayOf(400, 100, 1200, 500)
        org.junit.Assert.assertArrayEquals(intArrayOf(300, 50, 1200, 500), Freeform.resize(r, -100, -50, true, true, 1920, 610))
        org.junit.Assert.assertArrayEquals(intArrayOf(400, 100, 1920, 610), Freeform.resize(r, 5000, 5000, false, false, 1920, 610))
        org.junit.Assert.assertArrayEquals(intArrayOf(900, 100, 1200, 500), Freeform.resize(r, 800, 0, true, false, 1920, 610)) // min 300 wide
    }

    @Test fun splitFillsTheAreaAndKeepsBothPanesUsable() {
        val (l, r) = Freeform.split(1920, 610, 960)
        assertArrayEquals(intArrayOf(0, 0, 960, 610), l); assertArrayEquals(intArrayOf(960, 0, 1920, 610), r)
        assertEquals(Freeform.MIN, Freeform.split(1920, 610, 10).first[2]) // seam dragged off the left: left pane stays MIN wide
        assertEquals(1920 - Freeform.MIN, Freeform.split(1920, 610, 5000).second[0])
        assertEquals(250, Freeform.split(500, 300, 0).first[2]) // screen narrower than 2 x MIN: halves
    }

    @Test fun seamSnapsToThirdsAndHalfWithinReach() {
        assertEquals(960, Freeform.snapSeam(990, 1920)) // a drag released at 990 becomes 960 | 960
        assertEquals(960, Freeform.snapSeam(1008, 1920)); assertEquals(960, Freeform.snapSeam(970, 1921)) // upper side; odd width
        Freeform.split(1920, 610, Freeform.snapSeam(990, 1920)).let { (l, r) -> assertEquals(listOf(0, 0, 960, 610), l.toList()); assertEquals(listOf(960, 0, 1920, 610), r.toList()) }
        assertEquals(640, Freeform.snapSeam(600, 1920)); assertEquals(1280, Freeform.snapSeam(1300, 1920))
        assertEquals(960, Freeform.snapSeam(960 - 48, 1920)) // exactly at the snap distance still snaps
        assertEquals(800, Freeform.snapSeam(800, 1920)) // between 1/3 and 1/2: left alone
        assertEquals(1010, Freeform.snapSeam(1010, 1920)) // 50 px from 960: out of reach
    }

    @Test fun taskIdParsers() {
        val recents = "  * Recent #0: Task{d8e7f1 #54 visible=true type=standard mode=fullscreen A=10123:com.google.android.youtube U=0 StackId=5 sz=1}\n" +
            "  * Recent #1: Task{a1b2c3 #48 visible=false type=standard mode=freeform A=10140:app.morphe.android.apps.maps U=0 StackId=9 sz=1}\n"
        assertEquals(48, Freeform.taskIdFromRecents(recents, "app.morphe.android.apps.maps"))
        assertEquals(54, Freeform.taskIdFromRecents(recents, "com.google.android.youtube"))
        assertNull(Freeform.taskIdFromRecents(recents, "android.apps.maps")) // a suffix of another package is not a match
        assertNull(Freeform.taskIdFromRecents("  * Recent #3: Task{e52eebd #15832 visible=false type=standard mode=freeform A=10140:app.morphe.android.apps.maps U=0 StackId=9 sz=0}\n", "app.morphe.android.apps.maps")) // dead task: start a new one
        assertNull(Freeform.taskIdFromRecents("Permission Denial: can't dump ActivityManager", "com.x"))
    }

    @Test fun pickRecentPackagesExcludesSystemAndDeduplicatesInMruOrder() {
        val excluded = setOf("app.ojapp", LauncherTap.LAUNCHER, LauncherTap.SYSTEMUI)
        val recents = listOf(
            "app.ojapp",
            "com.google.android.youtube",
            LauncherTap.LAUNCHER,
            "app.morphe.android.apps.maps",
            "com.google.android.youtube", // duplicate in recents
            LauncherTap.SYSTEMUI,
            "com.spotify.music",
            "com.android.chrome",
            "com.netflix.mediaclient",
            "com.linecorp.linetv",
            "com.example.extra",
        )
        assertEquals(
            listOf(
                "com.google.android.youtube",
                "app.morphe.android.apps.maps",
                "com.spotify.music",
                "com.android.chrome",
                "com.netflix.mediaclient",
                "com.linecorp.linetv",
            ),
            Bubble.pickRecentPackages(recents, usageFallback = listOf("com.fallback"), excluded = excluded),
        )
        // when recents has only excluded packages (or is empty), falls back to usage order
        assertEquals(
            listOf("com.spotify.music", "app.morphe.android.apps.maps"),
            Bubble.pickRecentPackages(
                listOf("app.ojapp", LauncherTap.LAUNCHER),
                usageFallback = listOf("app.ojapp", "com.spotify.music", LauncherTap.SYSTEMUI, "app.morphe.android.apps.maps", "com.spotify.music"),
                excluded = excluded,
            ),
        )
        // allowed filter runs before the limit cap so skipped entries don't shrink the row
        assertEquals(
            listOf("com.b", "com.c"),
            Bubble.pickRecentPackages(listOf("com.a", "com.b", "com.c"), excluded = excluded, limit = 2) { it != "com.a" },
        )
    }

    @Test fun orderUsagePackagesSortsNewestFirstAndDropsUnused() {
        val ordered = Bubble.orderUsagePackages(listOf(
            "com.old" to 100L,
            "com.unused" to 0L,
            "com.newest" to 500L,
            "com.mid" to 300L,
            "com.newest" to 200L, // older duplicate bucket
            "" to 999L,
        ))
        assertEquals(listOf("com.newest", "com.mid", "com.old"), ordered)
    }

    @Test fun origRoundTrip() {
        assertEquals(listOf(1, 0, -1), Freeform.decodeOrig(Freeform.encodeOrig(listOf(1, 0, -1))))
    }

    @Test fun actionKeyRoundTrip() {
        val ev = GestureActions.Action.EV_TOGGLE
        assertEquals(ev, Bubble.actionOf(Bubble.actionKey(ev)))
        assertNull(Bubble.actionOf("ojapp:mic"))
        assertNull(Bubble.actionOf("com.google.android.youtube"))
        assertNull(Bubble.actionOf("ojapp:act:NOPE"))
    }

    @Test fun pickableActionsExcludeHomeVoiceNone() {
        val p = Bubble.pickableActions()
        assertEquals(false, GestureActions.Action.NONE in p)
        assertEquals(false, GestureActions.Action.HOME in p)
        assertEquals(false, GestureActions.Action.VOICE in p)
        assertEquals(true, GestureActions.Action.EV_TOGGLE in Bubble.pickableActions(public = false))
        assertEquals(false, GestureActions.Action.EV_TOGGLE in Bubble.pickableActions(public = true))
    }

    @Test fun tileOnStates() {
        assertEquals(true, Bubble.tileOn(GestureActions.Action.GAUGE_MAP_TOGGLE, true, false, false))
        assertEquals(false, Bubble.tileOn(GestureActions.Action.GAUGE_MAP_TOGGLE, false, true, true))
        assertEquals(true, Bubble.tileOn(GestureActions.Action.EV_TOGGLE, false, true, false))
        assertEquals(false, Bubble.tileOn(GestureActions.Action.EV_TOGGLE, true, false, true))
        assertEquals(true, Bubble.tileOn(GestureActions.Action.DOCK_TOGGLE, false, false, true))
        assertEquals(false, Bubble.tileOn(GestureActions.Action.DOCK_TOGGLE, true, true, false))
        assertEquals(false, Bubble.tileOn(GestureActions.Action.FAN_UP, true, true, true))
    }

    @Test fun origMalformedIsNull() {
        assertNull(Freeform.decodeOrig(null))
        assertNull(Freeform.decodeOrig("1,x,0"))
        assertNull(Freeform.decodeOrig("1,0"))
    }

    @Test fun onScreenStartsBelowTheStatusBar() {
        assertArrayEquals(intArrayOf(0, 70, 960, 620), Freeform.onScreen(intArrayOf(0, 0, 960, 610))) // split half: below the status bar, 10 px under the dock's clear top
        assertArrayEquals(intArrayOf(1120, 160, 1920, 620), Freeform.onScreen(intArrayOf(1120, 160, 1920, 610)))
        assertArrayEquals(intArrayOf(100, 100, 900, 500), Freeform.onScreen(intArrayOf(100, 100, 900, 500))) // mid-screen window: unchanged
    }
}
