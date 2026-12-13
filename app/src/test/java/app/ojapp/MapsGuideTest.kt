package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsGuideTest {
    @Test fun dumpsNestedMessagesThaiStringsAndBadTails() {
        val thai = "แล้ว เลี้ยวซ้าย".toByteArray(Charsets.UTF_8)
        // 1: varint 1 · 4: { 2: { 1: varint 3 } } · 3: "แล้ว เลี้ยวซ้าย"
        val b = byteArrayOf(0x08, 0x01, 0x22, 0x04, 0x12, 0x02, 0x08, 0x03, 0x1a, thai.size.toByte()) + thai
        assertEquals("1:1 4:{2:{1:3}} 3:\"แล้ว เลี้ยวซ้าย\"", MapsGuide.dump(b))
        assertEquals("1:1 !bad@4", MapsGuide.dump(byteArrayOf(0x08, 0x01, 0x12, 0x09, 0x01)))
    }

    private fun len(n: Int) = if (n < 128) byteArrayOf(n.toByte()) else byteArrayOf((n and 0x7f or 0x80).toByte(), (n shr 7).toByte()) // n < 16384
    private fun ld(f: Int, b: ByteArray) = byteArrayOf(((f shl 3) or 2).toByte()) + len(b.size) + b
    private fun vi(f: Int, v: Int) = byteArrayOf((f shl 3).toByte(), v.toByte()) // v < 128
    private fun step(m: Int?, then: String) = ld(2, vi(1, 47) + (m?.let { ld(3, vi(1, it)) } ?: byteArrayOf()) + ld(10, then.toByteArray()))

    @Test fun nextStepTextFromCarShapedNavinfo() {
        // car dump 2026-11-30 shape: 3:{1:54 2:{1:{dest} 2:{start} 2:{current} 2:{next} …}}
        fun info(vararg s: ByteArray) = vi(1, 1) + ld(3, vi(1, 54) + ld(2, ld(1, ld(1, "SJ".toByteArray())) + s.reduce { a, b -> a + b }))
        val start = step(null, "แล้ว มุ่งหน้าทางตะวันออก")
        val near = info(start, step(100, "แล้ว ใช้ทางออก"), step(60, "แล้ว เลี้ยวซ้าย"), step(90, "แล้ว เลี้ยวขวา"))
        assertEquals(listOf(null, 100L, 60L, 90L), MapsGuide.steps(near).map { it.m })
        assertEquals("แล้ว เลี้ยวซ้าย", MapsGuide.thenText(MapsGuide.steps(near)))
        assertEquals("left", LauncherTap.thenKind(MapsGuide.thenText(MapsGuide.steps(near))))
        assertEquals(null, MapsGuide.thenText(MapsGuide.steps(info(start, step(100, "แล้ว ใช้ทางออก"), step(120, "x").let { ld(2, vi(1, 6) + ld(3, byteArrayOf(0x08, 0xd0.toByte(), 0x0f)) + ld(10, "แล้ว เบี่ยงขวา".toByteArray())) })))) // 2000 m: too far
        assertEquals(null, MapsGuide.thenText(MapsGuide.steps(info(start, step(100, "แล้ว ถึงแล้ว"))))) // no next step
        assertEquals(emptyList<MapsGuide.Companion.Step>(), MapsGuide.steps(byteArrayOf(0x08, 0x01)))
    }

    @Test fun lanesOfTheCurrentStep() {
        fun dir(shape: Int, use: Boolean) = ld(1, vi(1, shape) + vi(2, 2) + (if (use) vi(3, 1) else byteArrayOf()))
        fun lane(vararg d: ByteArray) = ld(1, d.reduce { a, b -> a + b } + byteArrayOf(0x15, 0, 0, 0, 0)) // + 2: 0.0f
        // car 2026-11-30 "150 ม., เลี้ยวซ้าย": [*5+2, 2, 2]
        val lanes = ld(7, lane(dir(5, true), dir(2, false)) + lane(dir(2, false)) + lane(dir(2, false)))
        val cur = ld(2, vi(1, 7) + ld(3, vi(1, 100)) + lanes + ld(10, "แล้ว เลี้ยวซ้าย".toByteArray()))
        val info = vi(1, 1) + ld(3, vi(1, 54) + ld(2, ld(1, ld(1, "SJ".toByteArray())) + step(null, "แล้ว มุ่งหน้า") + cur))
        assertEquals("{\"d\":[\"LEFT\",\"STRAIGHT\",\"STRAIGHT\"],\"f\":[0]}", MapsGuide.lanesJs(MapsGuide.steps(info)))
        // car 2026-11-30 18:20 "เบี่ยงขวาเล็กน้อย" (code 6): [2, 2, *3] and "เลี้ยวขวา" (code 8): [2, 2, *5] = right, not left
        assertEquals("SLIGHT_RIGHT", MapsGuide.laneDir(3, 2, 3, 6))
        assertEquals("RIGHT", MapsGuide.laneDir(5, 2, 3, 8))
        assertEquals("STRAIGHT", MapsGuide.laneDir(2, 0, 3, 8))
        assertEquals("LEFT", MapsGuide.laneDir(5, 1, 3, 7)) // middle lane: the maneuver's side
        assertEquals("RIGHT", MapsGuide.laneDir(5, 1, 3, 8))
        // no lane to use = nothing drawn
        val none = ld(2, vi(1, 7) + ld(3, vi(1, 100)) + ld(7, lane(dir(2, false))))
        assertEquals(null, MapsGuide.lanesJs(MapsGuide.steps(vi(1, 1) + ld(3, ld(2, ld(1, byteArrayOf()) + none)))))
    }

    @Test fun savesTheWholeMessageOnANewDestinationThenEvery120s() {
        assertEquals("อาคารตัวอย่าง", MapsGuide.destText(vi(1, 1) + ld(3, ld(2, ld(1, ld(1, "อาคารตัวอย่าง".toByteArray())) + step(null, "x")))))
        assertEquals(null, MapsGuide.destText(byteArrayOf(0x08, 0x01)))
        assertEquals(true, MapsGuide.shouldSave(true, 1000, 1001, 0)) // new destination
        assertEquals(false, MapsGuide.shouldSave(false, 1000, 100_000, 3)) // same destination, < 120 s
        assertEquals(true, MapsGuide.shouldSave(false, 1000, 121_000, 3)) // same destination, 120 s later
        assertEquals(false, MapsGuide.shouldSave(true, 0, 999_999, 8)) // file cap
    }

    private fun cstep(man: Int, m: Int?, then: String, road: String? = null, lanes: ByteArray = byteArrayOf()) =
        ld(2, (road?.let { ld(1, ld(1, ld(1, ld(1, ld(1, it.toByteArray()) + vi(2, 1) + vi(3, 1))))) } ?: byteArrayOf()) + ld(2, vi(1, man)) +
            (m?.let { ld(3, vi(1, it)) } ?: byteArrayOf()) + lanes + ld(10, then.toByteArray()))

    @Test fun plan107_maneuverCodesAreOnlyTheProvenOnes() {
        assertEquals("sleft", MapsGuide.maneuverKind(5)); assertEquals("sright", MapsGuide.maneuverKind(6))
        assertEquals("left", MapsGuide.maneuverKind(7)); assertEquals("right", MapsGuide.maneuverKind(8)); assertEquals("straight", MapsGuide.maneuverKind(47))
        assertEquals("sleft", MapsGuide.maneuverKind(3)); assertEquals("sright", MapsGuide.maneuverKind(26)); assertEquals("left", MapsGuide.maneuverKind(9)); assertEquals("right", MapsGuide.maneuverKind(24))
        for (c in listOf(null, 0L, 1L, 2L, 11L, 27L, 33L, 37L, 50L, 52L, 54L)) assertEquals(c.toString(), null, MapsGuide.maneuverKind(c)) // depart, U-turn, merge, roundabouts, destination
        assertEquals("uturn", MapsGuide.navKind(12)); assertEquals("round", MapsGuide.navKind(33)); assertEquals("round", MapsGuide.navKind(56)); assertEquals("sleft", MapsGuide.navKind(13))
        assertEquals(null, MapsGuide.navKind(54)); assertEquals(null, MapsGuide.navKind(52)); assertEquals("round", MapsGuide.navKind(54, exit = true))
    }

    @Test fun plan107_googleStepFromNavinfo() {
        fun info(vararg s: ByteArray) = vi(1, 1) + ld(3, vi(1, 54) + ld(2, ld(1, ld(1, "SJ".toByteArray())) + s.reduce { a, b -> a + b }))
        val start = cstep(1, null, "แล้ว มุ่งหน้า")
        val st = MapsGuide.steps(info(start, cstep(7, 100, "แล้ว เลี้ยวซ้าย", "ถนน ตัวอย่าง"), cstep(8, 90, "แล้ว เลี้ยวขวา")))
        assertEquals("ถนน ตัวอย่าง", st[1].road); assertEquals(7L, st[1].man)
        val g = MapsGuide.google(st)!!
        assertEquals("left", g.kind); assertEquals(100L, g.stepM); assertEquals("ถนน ตัวอย่าง", g.road); assertEquals("right", g.then); assertEquals(90L, g.thenM)
        assertEquals("7:ถนน ตัวอย่าง", g.id)
        // car log 2026-12-12: the current step's metres count down while driving (58, 52, 49 …), so they are not part of the identity
        assertEquals(g.id, MapsGuide.google(MapsGuide.steps(info(start, cstep(7, 95, "แล้ว เลี้ยวซ้าย", "ถนน ตัวอย่าง"))))!!.id)
        assertTrue(MapsGuide.google(MapsGuide.steps(info(start, cstep(7, 100, "แล้ว เลี้ยวซ้าย"))))!!.id != g.id) // another road
        // a roundabout (33) or unknown current maneuver: nothing to draw
        assertEquals(null, MapsGuide.google(MapsGuide.steps(info(start, cstep(33, 100, "แล้ว เมื่อถึงวงเวียน")))))
        assertEquals(null, MapsGuide.google(MapsGuide.steps(info(start))))
        assertEquals(null, MapsGuide.roadName(byteArrayOf(0x08, 0x01)))
    }

    // ---- plan 116 C3: the destination and line from GuideDest (our Maps build) ----

    private fun a(lon: Double) = Math.round(((lon + 180) / 360 - 0.5) * 1073741824.0).toInt()
    private fun b(lat: Double) = Math.round(Math.log(Math.tan(Math.PI / 4 + Math.toRadians(lat) / 2)) / (2 * Math.PI) * 1073741824.0).toInt()

    @Test fun hook_readsThePointAndDecodesMapsLine() {
        val line = intArrayOf(a(100.50), b(13.80), a(100.51), b(13.805), a(100.52), b(13.81))
        val h = MapsGuide.hookOf(13.81, 100.52, line, 42, 300)!!
        assertEquals(13.81, h.lat, 1e-9); assertEquals(100.52, h.lon, 1e-9); assertEquals(42L, h.ms); assertEquals(300, h.nodes)
        val r = h.line!!
        assertEquals(3, r.size); assertEquals("maps", r.src)
        assertEquals(13.80, r.lat[0], 1e-5); assertEquals(100.50, r.lon[0], 1e-5); assertEquals(13.81, r.lat[2], 1e-5); assertEquals(100.52, r.lon[2], 1e-5)
    }

    @Test fun hook_rejectsWhatIsNotAThaiPoint_andDropsABadLine() {
        assertEquals(null, MapsGuide.hookOf(48.85, 2.35, null, 1, 1))              // not Thailand
        assertEquals(null, MapsGuide.hookOf(Double.NaN, 100.5, null, 1, 1))
        assertEquals(null, MapsGuide.hookOf(13.81, 100.52, intArrayOf(1, 2, 3), 1, 1)!!.line) // odd length
        assertEquals(null, MapsGuide.hookOf(13.81, 100.52, intArrayOf(a(2.35), b(48.85), a(100.5), b(13.8)), 1, 1)!!.line) // a point outside Thailand
        assertEquals(null, MapsGuide.hookOf(13.81, 100.52, IntArray(2 * 2001) { if (it % 2 == 0) a(100.5) else b(13.8) }, 1, 1)!!.line) // too long
    }

    // Plan 117: the shape of the car capture 2026-12-13 (Maps Automotive, two steps, distances from the car); names replaced.
    private fun nstep(m: Int?, type: Int, cue: String, lanes: ByteArray = byteArrayOf(), exit: Int? = null) =
        ld(1, (m?.let { ld(1, byteArrayOf(0x08) + len(it)) } ?: byteArrayOf()) + // 1: {1: metres} as a varint
            ld(2, vi(1, type) + (exit?.let { vi(2, it) } ?: byteArrayOf())) + lanes + ld(5, ld(2, cue.toByteArray())))
    private fun nlane(vararg d: Pair<Int, Boolean>) = ld(3, d.map { ld(1, vi(1, it.first) + if (it.second) vi(2, 1) else byteArrayOf()) }.reduce { a, b -> a + b })

    @Test fun clusterNavigationState_stepsLanesAndNext() {
        // 14:47:06 on the car, here with a right turn 300 m ahead: 4 lanes, the last one (slight right) to use; then a slight-left ramp 200 m later
        val b = nstep(300, 8, "มุ่งสู่ ถนน ตัวอย่าง", nlane(1 to false) + nlane(1 to false) + nlane(1 to false) + nlane(3 to true)) +
            nstep(500, 13, "เบี่ยงซ้ายเล็กน้อย เข้าสู่ทางลาด") + ld(2, ld(1, "ปลายทาง".toByteArray())) + vi(4, 1)
        val st = MapsGuide.navSteps(b)
        assertEquals(listOf(300L, 500L), st.map { it.m })
        assertEquals(listOf("right", "sleft"), st.map { it.then })
        assertEquals("sleft", MapsGuide.navThen(st))
        assertEquals("{\"d\":[\"STRAIGHT\",\"STRAIGHT\",\"STRAIGHT\",\"SLIGHT_RIGHT\"],\"f\":[3]}", MapsGuide.lanesJs(st.take(1)))
        val g = MapsGuide.navGoogle(st)!!
        assertEquals(listOf("right", 300L, "sleft", 200L), listOf(g.kind, g.stepM, g.then, g.thenM))
        // 14:53:51: the ramp's first lane is slight left (to use) or straight
        assertEquals("{\"d\":[\"SLIGHT_LEFT\",\"STRAIGHT\",\"STRAIGHT\"],\"f\":[0]}",
            MapsGuide.lanesJs(MapsGuide.navSteps(nstep(150, 13, "x", ld(3, ld(1, vi(1, 2) + vi(2, 1)) + ld(1, vi(1, 1))) + nlane(1 to false) + nlane(1 to false))).take(1)))
        // next step too far: no chip; roundabout (exit number) next: "round", and no junction picture for a roundabout itself; start step without a distance
        assertEquals(null, MapsGuide.navThen(MapsGuide.navSteps(nstep(100, 7, "a") + nstep(700, 8, "b"))))
        assertEquals("round", MapsGuide.navThen(MapsGuide.navSteps(nstep(21, 7, "a") + nstep(60, 33, "b", exit = 1))))
        assertEquals(null, MapsGuide.navGoogle(MapsGuide.navSteps(nstep(60, 33, "b", exit = 1))))
        assertEquals(null, MapsGuide.navThen(MapsGuide.navSteps(nstep(null, 1, "a") + nstep(21, 7, "b"))))
        assertEquals(emptyList<MapsGuide.Companion.Step>(), MapsGuide.navSteps(vi(4, 1)))
    }
}
