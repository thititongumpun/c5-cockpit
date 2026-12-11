package app.ojapp

/** Pure JSON line builders for the probe log (Android-free, unit-tested). */
object ProbeJson {
    private fun q(s: String?) = if (s == null) "null" else ExtrasJson.quote(s)

    fun mark(time: Long, n: Int) = """{"time":$time,"event":"mark","n":$n}"""

    fun sent(time: Long, extrasJson: String) = """{"time":$time,"event":"sent","extras":$extrasJson}"""

    fun broadcast(time: Long, action: String?, extrasJson: String?, error: String? = null) =
        """{"time":$time,"event":"broadcast","action":${q(action)},"extras":${extrasJson ?: "null"},"error":${q(error)}}"""

    /** Generic flat row: {"time":…,"event":"…",<fields in order>}. */
    fun row(time: Long, event: String, fields: Map<String, Any?> = emptyMap()) =
        """{"time":$time,"event":${q(event)}""" + fields.entries.joinToString("") { ",${q(it.key)}:${toJson(it.value)}" } + "}"

    fun pkg(time: Long, pkg: String, installed: Boolean, fields: Map<String, Any?>) =
        """{"time":$time,"event":"pkgprobe","pkg":${q(pkg)},"installed":$installed""" +
            fields.entries.joinToString("") { ",${q(it.key)}:${toJson(it.value)}" } + "}"

    fun toJson(v: Any?): String = when (v) {
        null -> "null"
        is Boolean -> v.toString()
        is Number -> v.toString().let { if (it == "NaN" || it.contains("Infinity")) q(it) else it }
        is Map<*, *> -> v.entries.joinToString(",", "{", "}") { q(it.key.toString()) + ":" + toJson(it.value) }
        is Iterable<*> -> v.joinToString(",", "[", "]") { toJson(it) }
        else -> q(v.toString())
    }
}
