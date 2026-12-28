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
        assertEquals("app.morphe.android.apps.maps.automotive", LauncherTap.pickMaps(true) { true })
        assertEquals("app.morphe.android.apps.maps", LauncherTap.pickMaps(true) { it == "app.morphe.android.apps.maps" }) // not installed: the phone Maps
    }
    @Test fun starOpensOjApp() {
        assertTrue(LauncherTap.opensOjApp("$L:id/iv_nav_collect"))
        assertFalse(LauncherTap.opensOjApp("$L:id/iv_nav_home"))
        assertFalse(LauncherTap.opensOjApp(null))
    }

    @Test fun homeNav() {
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=13.800000,100.500000&travelmode=driving&dir_action=navigate", LauncherTap.homeNav("$L:id/iv_nav_home", "13.8,100.5"))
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

    // ---- plan 116 F1: the directions screen read as one snapshot (text fixtures, placeholders only) ----
    private fun n(text: String? = null, desc: String? = null, cls: String = "TextView", checked: Boolean = false) = LauncherTap.Node(null, text, desc, cls, checked)
    private val ME = n("ตำแหน่งของคุณ", "ตำแหน่งเริ่มต้น, ตำแหน่งของคุณ")
    private fun dest(t: String) = n(t, "จุดหมาย, $t")
    private val START = n("เริ่ม", "เริ่ม", "Button")
    private fun loaded(vararg extra: LauncherTap.Node) = listOf(ME, dest("บ้าน (12 ซอยตัวอย่าง 3)"), START,
        n(desc = "โหมดขับรถ: 6 นาที", cls = "LinearLayout"), n(desc = "โหมดเดินเท้า: 15 นาที", cls = "LinearLayout"),
        n("6 นาที"), n("(1.7 กม.)"), n(desc = "เลือกเส้นทาง 6 นาที โดยใช้ถนน ถนนตัวอย่าง และ ซอยตัวอย่าง 3")) + extra

    @Test fun placeCard_titleIsTheName() {
        val title = LauncherTap.Node("place_details_title", " ห้างตัวอย่าง ", null, "TextView")
        assertEquals("ห้างตัวอย่าง", LauncherTap.placeCardName(listOf(n("34 นาที"), title, n("ศูนย์การค้า"))))
        assertEquals(null, LauncherTap.placeCardName(listOf(n("34 นาที"), n("ศูนย์การค้า"))))
        assertEquals(null, LauncherTap.placeCardName(listOf(LauncherTap.Node("place_details_title", " ", null, "TextView"))))
    }

    @Test fun directions_loading_isNotAReading() {
        val d = LauncherTap.parseDirections(listOf(ME, dest("บ้าน"), n("กำลังค้นหาเส้นทางที่ดีที่สุด...")))
        assertEquals("บ้าน", d.dest); assertFalse(d.loaded); assertFalse(d.isTrip)
    }

    @Test fun directions_loaded_readsEverything() {
        val d = LauncherTap.parseDirections(loaded())
        assertTrue(d.isTrip)
        assertEquals("บ้าน (12 ซอยตัวอย่าง 3)", d.dest)
        assertEquals(1700, d.km); assertEquals(6, d.min); assertEquals(15, d.walkMin)
        assertEquals(listOf("ถนนตัวอย่าง", "ซอยตัวอย่าง 3"), d.via)
    }

    @Test fun directions_originNotTheCar_isNotAReading() {
        val d = LauncherTap.parseDirections(listOf(n("บ้าน (12 ซอยตัวอย่าง 3)", "ตำแหน่งเริ่มต้น, บ้าน (12 ซอยตัวอย่าง 3)"), dest("ตลาดตัวอย่าง"), START, n("(3.4 กม.)")))
        assertFalse(d.isTrip)
    }

    @Test fun directions_destIsYourLocation_isNotAReading() {
        assertFalse(LauncherTap.parseDirections(listOf(ME, dest("ตำแหน่งของคุณ"), START, n("(1.7 กม.)"))).isTrip)
    }

    @Test fun directions_stepCount_andTollSwitch() {
        val d = LauncherTap.parseDirections(loaded(n(desc = "แสดงเส้นทางโดยใช้ภาพ Street View สำหรับขั้นตอนที่ 18 จาก 18", cls = "ImageView"),
            n(desc = "เลี่ยงค่าผ่านทาง", cls = "CompoundButton", checked = true)))
        assertEquals(18, d.steps); assertEquals(true, d.avoidTolls)
        assertEquals(null, LauncherTap.parseDirections(loaded()).avoidTolls)
    }

    @Test fun directions_minutesFallBackToTheTimeBesideTheKm() {
        val d = LauncherTap.parseDirections(listOf(ME, dest("ตลาดตัวอย่าง"), START, n("8 นาที"), n("(3.4 กม.)")))
        assertEquals(8, d.min); assertEquals(3400, d.km); assertTrue(d.via.isEmpty())
    }
}
