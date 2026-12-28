package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkedCarTest {
    @Test fun fixBounds() {
        assertTrue(ParkedCar.accept(120000, 50f, 13.74, 100.56))
        assertTrue(ParkedCar.accept(0, 0f, 13.74, 100.56))
        assertFalse("stale", ParkedCar.accept(120001, 50f, 13.74, 100.56))
        assertFalse("clock went backwards", ParkedCar.accept(-1, 10f, 13.74, 100.56))
        assertFalse("coarse", ParkedCar.accept(1000, 51f, 13.74, 100.56))
        assertFalse("no accuracy", ParkedCar.accept(1000, null, 13.74, 100.56))
        assertFalse("negative accuracy", ParkedCar.accept(1000, -1f, 13.74, 100.56))
        assertFalse("nan accuracy", ParkedCar.accept(1000, Float.NaN, 13.74, 100.56))
        assertFalse("0,0", ParkedCar.accept(1000, 10f, 0.0, 0.0))
        assertFalse("nan", ParkedCar.accept(1000, 10f, Double.NaN, 100.56))
        assertFalse("inf", ParkedCar.accept(1000, 10f, 13.74, Double.POSITIVE_INFINITY))
        assertFalse("lat range", ParkedCar.accept(1000, 10f, 90.1, 100.56))
        assertFalse("lon range", ParkedCar.accept(1000, 10f, 13.74, -180.1))
    }

    @Test fun onlyACarOffThatSavedATripCaptures() {
        assertTrue(ParkedCar.shouldCapture(keep = true, why = "car off"))
        assertFalse("trip too short to keep", ParkedCar.shouldCapture(keep = false, why = "car off"))
        assertFalse("manual end in traffic", ParkedCar.shouldCapture(keep = true, why = "manual"))
        assertFalse("stale trip close", ParkedCar.shouldCapture(keep = true, why = "stale"))
    }

    @Test fun failureKeepsTheOldPointDatedAndFlagsTheLatestTrip() {
        val old = ParkedCar.Point(13.74, 100.56, 1_000)
        val ok = ParkedCar.after(ParkedCar.State(old, null), ParkedCar.Point(13.80, 100.60, 9_000), 9_500)
        assertEquals(ParkedCar.State(ParkedCar.Point(13.80, 100.60, 9_000), null), ok)
        val bad = ParkedCar.after(ParkedCar.State(old, null), null, 20_000)
        assertEquals(old, bad.point) // never replaced by a guess
        assertEquals(20_000L, bad.failedAtMs)
        val none = ParkedCar.after(ParkedCar.State(null, null), null, 20_000)
        assertNull(none.point)
        assertEquals(20_000L, none.failedAtMs)
    }

    @Test fun stateRoundTripsAndRejectsBadText() {
        val s = ParkedCar.State(ParkedCar.Point(13.7412345, 100.5612345, 123456789L), 987L)
        assertEquals(s, ParkedCar.decode(ParkedCar.encode(s)))
        val noFail = ParkedCar.State(ParkedCar.Point(13.7, 100.5, 5), null)
        assertEquals(noFail, ParkedCar.decode(ParkedCar.encode(noFail)))
        assertEquals(ParkedCar.State(null, 7L), ParkedCar.decode(ParkedCar.encode(ParkedCar.State(null, 7L))))
        assertEquals(ParkedCar.State(null, null), ParkedCar.decode(null))
        assertEquals(ParkedCar.State(null, null), ParkedCar.decode("junk"))
        assertEquals("a stored 0,0 is not a point", ParkedCar.State(null, null), ParkedCar.decode("0.0,0.0,5,"))
    }

    @Test fun ageFromTheMonotonicClock() {
        // fix 30 s old by the elapsed-realtime clock; wall-clock jumps cannot change that
        assertEquals(30_000L, ParkedCar.ageMs(nowNanos = 100_000_000_000L, fixNanos = 70_000_000_000L))
        assertTrue("fix from the future is negative, so accept refuses it", ParkedCar.ageMs(nowNanos = 1_000_000_000L, fixNanos = 2_000_000_000L) < 0)
    }
}

class ParkedFixTest {
    private fun f(age: Long, acc: Float? = 10f, lat: Double = 13.7) = ParkedCar.Fix(age, acc, lat, 100.5)

    @Test fun unavailableOrDeniedGivesNoPoint() {
        assertNull(ParkedCar.best(emptyList(), 1_000_000)) // no permission: nothing registered, no cached fix
        assertNull(ParkedCar.best(listOf(null, null), 1_000_000)) // GPS off / never fixed
        assertNull(ParkedCar.best(listOf(f(130_000), f(5_000, acc = 80f), f(5_000, acc = null)), 1_000_000))
    }

    @Test fun prefersTheLatestFreshAccurateFix() {
        assertEquals(ParkedCar.Point(13.8, 100.5, 999_000), ParkedCar.best(listOf(f(20_000), f(1_000, lat = 13.8), f(500, acc = 90f)), 1_000_000))
        assertEquals(ParkedCar.Point(13.7, 100.5, 980_000), ParkedCar.best(listOf(null, f(20_000)), 1_000_000))
    }
}

class ParkedWatchTest {
    @Test fun watchesOnlyOwnerWithPermissionOnce() {
        assertTrue(ParkedCar.shouldWatch(public = false, granted = true, registered = false))
        assertFalse(ParkedCar.shouldWatch(public = false, granted = false, registered = false)) // denied: nothing registered, no prompt
        assertFalse(ParkedCar.shouldWatch(public = true, granted = true, registered = false))
        assertFalse(ParkedCar.shouldWatch(public = false, granted = true, registered = true))
    }

    /** Cleanup on every end: the subscription starts in listen (start + resume) and ends in end() after this car off's capture, before Telegram. */
    @Test fun tripRecorderStartsAndStopsTheSubscription() {
        val src = java.io.File("src/main/java/app/ojapp/TripRecorder.kt").readText()
        val listen = src.substringAfter("private fun listen(").substringBefore("private fun feed(")
        assertTrue("ParkedCar.watch(c)" in listen)
        val end = src.substringAfter("fun end(").substringBefore("fun resume(")
        val cap = end.indexOf("ParkedCar.capture(c)"); val un = end.indexOf("ParkedCar.unwatch(c)"); val tg = end.indexOf("Tg.tripSaved(")
        assertTrue("$cap < $un < $tg", cap in 0 until un && un < tg)
        assertFalse(end.substringAfter("active ?: return").substringBefore("ParkedCar.unwatch(c)").contains("return ")) // nothing after the active check skips it
    }
}

class ParkedTextTest {
    private val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    private val p = ParkedCar.Point(13.74, 100.56, 3_600_000)
    @Test fun saysWhatItKnows() {
        assertEquals("จุดจอดที่บันทึกไว้: ยังไม่มี", parkedText(ParkedCar.State(null, null), fmt))
        assertTrue(parkedText(ParkedCar.State(null, 7_200_000), fmt).contains("ไม่มีพิกัด"))
        assertTrue(parkedText(ParkedCar.State(p, null), fmt).startsWith("จุดจอดที่บันทึกไว้ 01:00 13.74000, 100.56000"))
        val old = parkedText(ParkedCar.State(p, 7_200_000), fmt)
        assertTrue(old.contains("ไม่ใช่ที่จอดครั้งนี้") && old.contains("จุดจอดที่บันทึกไว้ 01:00"))
    }
}
