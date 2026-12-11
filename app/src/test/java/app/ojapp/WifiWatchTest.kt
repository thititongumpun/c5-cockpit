package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Test

class WifiWatchTest {
    @Test fun cleansSsid() {
        assertEquals("Home 5G", WifiWatch.cleanSsid("\"Home 5G\""))
        assertEquals("", WifiWatch.cleanSsid("<unknown ssid>"))
        assertEquals("", WifiWatch.cleanSsid(null))
        assertEquals("deadbeef", WifiWatch.cleanSsid("deadbeef")) // hex SSID comes unquoted
    }
    @Test fun pillLook() {
        assertEquals("Wi-Fi Home", StatusPills.wifiLook(true, "Home").first)
        assertEquals("Wi-Fi ต่ออยู่", StatusPills.wifiLook(true, "").first)
        assertEquals("Wi-Fi ไม่ต่อ", StatusPills.wifiLook(true, null).first)
        assertEquals("Wi-Fi ปิด", StatusPills.wifiLook(false, null).first)
        assertEquals(0xFFFF5252.toInt(), StatusPills.wifiLook(true, null).second)
    }
    @Test fun networksDedupedStrongestFirst() {
        val n = WifiWatch.networks(listOf(WifiWatch.Net("a", true, -70), WifiWatch.Net("b", false, -40), WifiWatch.Net("a", true, -50), WifiWatch.Net("", false, -30)))
        assertEquals(listOf(WifiWatch.Net("b", false, -40), WifiWatch.Net("a", true, -50)), n)
    }
    @Test fun signalBars() {
        assertEquals(listOf(4, 4, 3, 2, 1), listOf(-40, -55, -60, -70, -90).map(WifiWatch::bars))
    }
    @Test fun saveActionKeepsSavedPassword() {
        assertEquals("", WifiWatch.saveAction(false, "", "old"))
        assertEquals("new12345", WifiWatch.saveAction(true, "new12345", "old"))
        assertEquals("old", WifiWatch.saveAction(true, "", "old"))
        assertEquals(null, WifiWatch.saveAction(true, "", null))
    }

    @Test fun switchPlanFromWhatOJAppSaved() {
        val mine = setOf("Home", "iPhone")
        assertEquals(WifiWatch.Switch.ALREADY, WifiWatch.switchPlan("Home", "Home", mine))
        assertEquals(WifiWatch.Switch.NOT_SAVED, WifiWatch.switchPlan("Cafe", "Home", mine))
        assertEquals(WifiWatch.Switch.DROP_CURRENT, WifiWatch.switchPlan("iPhone", "Home", mine))
        assertEquals(WifiWatch.Switch.PREFER_ONLY, WifiWatch.switchPlan("iPhone", "CarWifi", mine)) // current saved by another app
        assertEquals(WifiWatch.Switch.PREFER_ONLY, WifiWatch.switchPlan("iPhone", null, mine))
    }

    @Test fun restoreActionSkipsResavedAndManual() {
        assertEquals(WifiWatch.Restore.ADD, WifiWatch.restoreAction("A", setOf("B"), false))
        assertEquals(WifiWatch.Restore.SKIP_SAVED, WifiWatch.restoreAction("A", setOf("A", "B"), false))
        assertEquals(WifiWatch.Restore.SKIP_MANUAL, WifiWatch.restoreAction("A", setOf("B"), true))
        assertEquals(WifiWatch.Restore.SKIP_SAVED, WifiWatch.restoreAction("A", setOf("A"), true))
    }

    @Test fun failTextAuthWeak() = assertEquals(
        "Wi-Fi N ต่อไม่ได้: รหัสไม่ผ่าน (รหัสผิด หรือสัญญาณอ่อนจนจับมือไม่ครบ) · สัญญาณ -80 dBm อ่อน · Android จะพักต่อตัวนี้ ~5 นาที",
        WifiWatch.failText("N", android.net.wifi.WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_AUTHENTICATION, -80))
    @Test fun failTextNotSeen() = assertEquals("Wi-Fi N ต่อไม่ได้: ไม่ได้ IP · Android จะพักต่อตัวนี้ ~5 นาที",
        WifiWatch.failText("N", android.net.wifi.WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_IP_PROVISIONING, null))
    @Test fun noTryStrongerNetwork() = org.junit.Assert.assertEquals("Wi-Fi N: Android ไม่ได้ลองต่อ · ยังติด D ที่แรงกว่า หรือเคยรหัสผิดเลยถูกพักไว้ · ปิด D หรือ แก้รหัส", WifiWatch.noTryText("N", "D", -60))
    @Test fun noTryOutOfRange() = org.junit.Assert.assertTrue("ไม่เจอ" in WifiWatch.noTryText("N", "D", null))
}
