package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherTapTest {
    private val L = LauncherTap.LAUNCHER
    private val S = LauncherTap.SYSTEMUI

    @Test fun navCardIds() {
        assertTrue(LauncherTap.isNavCard(L, "$L:id/cl_nav_bg"))
        assertTrue(LauncherTap.isNavCard(L, "$L:id/cl_nav_nor"))
        assertTrue(LauncherTap.isNavCard(L, "$L:id/iv_icon"))
        assertTrue(LauncherTap.isNavCard(S, "$S:id/img_navi"))
        assertFalse(LauncherTap.isNavCard(S, "$S:id/img_home"))
        assertTrue(LauncherTap.isNavCard(L, "$L:id/iv_nav_collect"))
        assertTrue(LauncherTap.isNavCard(L, "$L:id/iv_nav_home"))
        assertTrue(LauncherTap.isNavCard(L, "$L:id/cl_nav_work"))
    }
    @Test fun idsArePerPackage() {
        assertFalse(LauncherTap.isNavCard(S, "$S:id/iv_icon"))
        assertFalse(LauncherTap.isNavCard(L, "$L:id/img_navi"))
        assertFalse(LauncherTap.isNavCard("com.other", "com.other:id/iv_icon"))
        assertFalse(LauncherTap.isNavCard(null, "$L:id/cl_nav_bg"))
    }
    @Test fun unknownOrMalformedIdsRejected() {
        assertFalse(LauncherTap.isNavCard(L, "$L:id/cl_main"))
        assertFalse(LauncherTap.isNavCard(L, null))
        assertFalse(LauncherTap.isNavCard(L, ""))
        assertFalse(LauncherTap.isNavCard(L, "cl_nav_bg"))
    }
    @Test fun pickMaps() {
        assertEquals("app.morphe.android.apps.maps", LauncherTap.pickMaps { true })
        assertEquals("com.google.android.apps.maps", LauncherTap.pickMaps { it == "com.google.android.apps.maps" })
        assertNull(LauncherTap.pickMaps { false })
    }
    @Test fun starOpensOjApp() {
        assertTrue(LauncherTap.opensOjApp("$L:id/iv_nav_collect"))
        assertFalse(LauncherTap.opensOjApp("$L:id/iv_nav_home"))
        assertFalse(LauncherTap.opensOjApp(null))
    }

    @Test fun homeNav() {
        assertEquals("google.navigation:q=13.8,100.5&mode=d", LauncherTap.homeNav("$L:id/iv_nav_home", "13.8,100.5"))
        assertNull(LauncherTap.homeNav("$L:id/iv_nav_home", null))
        assertNull(LauncherTap.homeNav("$L:id/cl_nav_bg", "13.8,100.5"))
    }

    @Test fun deskEditor() {
        assertTrue(LauncherTap.isDeskEditor("com.android.myapplication.activity.DesktopManagementActivity"))
        assertTrue(LauncherTap.isDeskEditor("com.android.myapplication.activity.WallpaperPreviewActivity"))
        assertFalse(LauncherTap.isDeskEditor("com.desaysv.launcher.activity.LauncherActivity"))
        assertFalse(LauncherTap.isDeskEditor(null))
    }

    @Test fun navUri() {
        assertTrue(LauncherTap.isNavUri("google.navigation:q=13.7,100.5&mode=d"))
        assertTrue(LauncherTap.isNavUri("https://www.google.com/maps/dir/?api=1&destination=13.7,100.5&travelmode=driving&dir_action=navigate"))
        assertTrue(LauncherTap.isNavUri("google.navigation:q=13.7,100.5"))
        assertFalse(LauncherTap.isNavUri("geo:0,0?q=x"))
    }

    @Test fun confirmWindow() {
        assertFalse(LauncherTap.confirmWindow(0, 5_000))
        assertTrue(LauncherTap.confirmWindow(100_000, 105_000))
        assertFalse(LauncherTap.confirmWindow(100_000, 111_000))
    }

    @Test fun isConfirm() {
        assertTrue(LauncherTap.isConfirm("android:id/button1", "อะไรก็ได้"))
        assertTrue(LauncherTap.isConfirm(null, "ใช่"))
        assertFalse(LauncherTap.isConfirm(null, "ใช่เลย"))
        assertFalse(LauncherTap.isConfirm(null, "ยกเลิก"))
        assertFalse(LauncherTap.isConfirm(null, null))
    }

    @Test fun thenLabel() {
        assertTrue(LauncherTap.isThenLabel("แล้ว"))
        assertTrue(LauncherTap.isThenLabel(" แล้ว ↰"))
        assertTrue(LauncherTap.isThenLabel("Then"))
        assertTrue(LauncherTap.isThenLabel("then turn left"))
        assertFalse(LauncherTap.isThenLabel(null))
        assertFalse(LauncherTap.isThenLabel(""))
        assertFalse(LauncherTap.isThenLabel("ถึงแล้ว"))
        assertFalse(LauncherTap.isThenLabel("200 ม."))
    }

    @Test fun thenKind() { // #107, descriptions from the car log 2026-11-29
        assertEquals("left", LauncherTap.thenKind("แล้ว เลี้ยวซ้าย เข้าสู่ ถนน ตัวอย่าง"))
        assertEquals("right", LauncherTap.thenKind("แล้ว เลี้ยวขวา ไปยัง ซอย หมู่บ้านตัวอย่าง"))
        assertEquals("sright", LauncherTap.thenKind("แล้ว เบี่ยงขวาเล็กน้อย"))
        assertEquals("round", LauncherTap.thenKind("แล้ว เมื่อถึงวงเวียน ใช้ทางออก ที่ 1 และวิ่งต่อไปบน ซอย ตัวอย่าง"))
        assertEquals("uturn", LauncherTap.thenKind("แล้ว กลับรถ"))
        assertEquals("left", LauncherTap.thenKind("Then turn left onto X"))
        assertEquals(null, LauncherTap.thenKind("แล้ว KANOKNON กนกนนท์ : มากินกันเถอะ"))
        assertEquals(null, LauncherTap.thenKind("เลี้ยวซ้าย")) // not the chip
        assertEquals(null, LauncherTap.thenKind(null))
    }

    @Test fun thenFollowsTheManeuver() {
        NavState.set(NavState.Snap(key = "k", title = "200 ม.", text = "ถนน A", iconHash = "h1"))
        NavState.setThen("left")
        assertEquals("left", NavState.thenKind())
        NavState.set(NavState.Snap(key = "k", title = "150 ม.", text = "ถนน A", iconHash = "h1"))
        assertEquals("left", NavState.thenKind()) // distance changes keep it
        NavState.set(NavState.Snap(key = "k", title = "300 ม.", text = "ถนน B", iconHash = "h2"))
        assertEquals(null, NavState.thenKind()) // next maneuver: gone
        NavState.clear("k")
    }

    @Test fun routesProbeGate() {
        fun due(inMaps: Boolean = true, nav: Boolean = false, dest: Boolean = true, changed: Boolean = true, last: Long = 0, now: Long = 10_000, n: Int = 0) =
            LauncherTap.routesProbeDue(inMaps, nav, dest, changed, last, now, n)
        assertTrue(due())
        assertFalse(due(inMaps = false)); assertFalse(due(nav = true)); assertFalse(due(dest = false)); assertFalse(due(changed = false))
        assertFalse(due(last = 9_000, n = 1)) // < 3 s since the last row
        assertTrue(due(last = 6_000, n = 1))
        assertFalse(due(n = 15)) // cap per run
    }

    @Test fun routeCardHits() {
        assertTrue(LauncherTap.isRouteHit("45 นาที")); assertTrue(LauncherTap.isRouteHit("฿60")); assertTrue(LauncherTap.isRouteHit("มีค่าผ่านทาง"))
        assertTrue(LauncherTap.isRouteHit("Toll road")); assertTrue(LauncherTap.isRouteHit("12 กม."))
        assertFalse(LauncherTap.isRouteHit("แชร์")); assertFalse(LauncherTap.isRouteHit(null))
    }

}
