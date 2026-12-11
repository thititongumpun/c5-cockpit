package app.ojapp

/** Pure Map/array -> JSON conversion. Bundles are turned into Maps by the caller (see norm in NotifProbeService). */
object ExtrasJson {
    fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append(String.format("\\u%04x", c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    /** Every value becomes {"class":..., "value":...}; Map and arrays recurse. [img] saves a Bitmap/Icon and returns a filename, or null if not an image. */
    fun describe(v: Any?, img: (Any) -> String? = { null }): String {
        if (v == null) return """{"class":null,"value":null}"""
        val cls = quote(v.javaClass.name)
        val body = when (v) {
            is CharSequence -> quote(v.toString())
            is Number, is Boolean -> v.toString().let { if (it == "NaN" || it.contains("Infinity")) quote(it) else it }
            is Char -> quote(v.toString())
            is Map<*, *> -> v.entries.joinToString(",", "{", "}") { quote(it.key.toString()) + ":" + describe(it.value, img) }
            is Array<*> -> v.joinToString(",", "[", "]") { describe(it, img) }
            is Iterable<*> -> v.joinToString(",", "[", "]") { describe(it, img) }
            is IntArray -> v.joinToString(",", "[", "]")
            is LongArray -> v.joinToString(",", "[", "]")
            is ShortArray -> v.joinToString(",", "[", "]")
            is ByteArray -> v.joinToString(",", "[", "]")
            is BooleanArray -> v.joinToString(",", "[", "]")
            is FloatArray -> v.joinToString(",", "[", "]") { quote(it.toString()) }
            is DoubleArray -> v.joinToString(",", "[", "]") { quote(it.toString()) }
            is CharArray -> quote(String(v))
            else -> {
                val f = try { img(v) } catch (t: Throwable) { null }
                if (f != null) return """{"class":$cls,"img":${quote(f)}}"""
                quote(v.toString())
            }
        }
        return """{"class":$cls,"value":$body}"""
    }

    /** Top-level extras map as a plain JSON object of described entries. */
    fun extras(map: Map<String, Any?>, img: (Any) -> String? = { null }): String =
        map.entries.joinToString(",", "{", "}") { quote(it.key) + ":" + describe(it.value, img) }
}
