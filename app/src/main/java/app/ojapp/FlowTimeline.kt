package app.ojapp

import org.json.JSONArray
import org.json.JSONObject

/**
 * Trip-end driving timeline: one sample a second of energy flow (327682 cmd 65) + speed, kept as seconds per state and at most
 * [MAX] buckets that double in width when full. Flow values (docs/superpowers/specs/2026-11-28-engine-sound-design.md, car
 * 2026-11-29: 1 follows the foot, 4 on lift-off): 1 driving, 4 regen, 0/3 idle (= coasting when moving), 2 charging.
 * Durations only: flow says nothing about kWh. Pure, unit-tested; no location.
 */
class FlowTimeline(val secs: IntArray = IntArray(5), var width: Int = 1, val buckets: MutableList<IntArray> = mutableListOf()) {
    fun add(speedKmh: Double?, flow: Int?) {
        val s = state(speedKmh, flow)
        secs[s]++
        if (buckets.isEmpty() || buckets.last().sum() >= width) {
            if (buckets.size >= MAX) {
                val merged = buckets.chunked(2) { pair -> IntArray(5) { i -> pair.sumOf { it[i] } } }
                buckets.clear(); buckets += merged; width *= 2
            }
            buckets += IntArray(5)
        }
        buckets.last()[s]++
    }

    /** One letter per bucket ([LETTERS]): regen when it filled a quarter or more (short bursts must still show on long trips), else the state that filled most of it. */
    fun line() = buckets.joinToString("") { b -> LETTERS[letter(b)].toString() }

    fun json(): JSONObject = JSONObject().put("secs", JSONArray(secs.toList())).put("w", width)
        .put("b", JSONArray(buckets.map { JSONArray(it.toList()) }))

    companion object {
        const val DRIVE = 0; const val COAST = 1; const val REGEN = 2; const val STOP = 3; const val UNKNOWN = 4
        const val LETTERS = "DCRSU"
        const val MAX = 60

        internal fun letter(b: IntArray) = if (b[REGEN] * 4 >= b.sum() && b[REGEN] > 0) REGEN else (0 until 5).maxByOrNull { b[it] }!!

        /** Speed first: flow may read 1 at a standstill with the A/C on. */
        fun state(speedKmh: Double?, flow: Int?) = when {
            speedKmh == null -> UNKNOWN
            speedKmh < 1 -> STOP
            flow == 1 -> DRIVE
            flow == 4 -> REGEN
            flow == 0 || flow == 3 -> COAST
            else -> UNKNOWN
        }

        fun parse(o: JSONObject?): FlowTimeline? = try {
            o?.let {
                val s = it.getJSONArray("secs"); val b = it.getJSONArray("b")
                FlowTimeline(IntArray(5) { i -> s.getInt(i) }, it.getInt("w").coerceAtLeast(1),
                    (0 until b.length()).mapTo(mutableListOf()) { j -> b.getJSONArray(j).let { a -> IntArray(5) { i -> a.getInt(i) } } })
            }
        } catch (_: Exception) { null }

        private fun dur(s: Int) = when {
            s < 60 -> tr("$s s", "$s วิ")
            s % 60 == 0 -> tr("${s / 60} min", "${s / 60} นาที")
            else -> tr("${s / 60} min ${s % 60} s", "${s / 60} นาที ${s % 60} วิ")
        }

        /** "regen 6 นาที 42 วิ · ปล่อยไหล 3 นาที · จอด 5 นาที" from the saved seconds [secs] (DCRSU order). */
        fun summary(secs: List<Int>) = tr("regen ${dur(secs[REGEN])} · coasting ${dur(secs[COAST])} · stopped ${dur(secs[STOP])}", "regen ${dur(secs[REGEN])} · ปล่อยไหล ${dur(secs[COAST])} · จอด ${dur(secs[STOP])}")
    }
}
