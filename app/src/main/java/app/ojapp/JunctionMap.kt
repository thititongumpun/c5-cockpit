package app.ojapp

import java.net.HttpURLConnection
import java.net.URL

/** Plan 107 Google mode: the junction picture's background, fetched for map.html's `/jvmap` from the Worker's /staticmap (bearer token and Google key never reach the page). */
object JunctionMap {
    /** CSS px of the square image (scale 2 = 1280 px): turned about the junction it still covers the 528 x 295 frame (farthest corner ~319 px away). */
    const val SIZE = 640
    private val COORD = Regex("""^-?\d{1,3}\.\d{1,7}$""")

    /** The Worker query for the page's request, or null when it is not one map.html builds. */
    fun workerQuery(lat: String?, lon: String?, z: String?, night: String?): String? {
        if (lat == null || lon == null || !COORD.matches(lat) || !COORD.matches(lon)) return null
        val zoom = z?.toIntOrNull()?.takeIf { it in 15..20 } ?: return null
        if (night != "0" && night != "1") return null
        return "lat=$lat&lon=$lon&z=$zoom&w=$SIZE&h=$SIZE&night=$night"
    }

    /** Only a 200 image is drawn; a cap hit (429), Google refusal (502) or anything else = the page uses the tiles for this junction. */
    fun usable(code: Int, type: String?) = code == 200 && type?.startsWith("image/") == true

    /** Blocking, on the WebView IO thread: (bytes, content type) or (null, error). Short timeouts: the page stops waiting after 6 s. */
    fun fetch(query: String): Pair<ByteArray?, String> {
        val base = EvStations.evEndpoint(BuildConfig.UPLOAD_URL, "/staticmap")
        val token = BuildConfig.UPLOAD_TOKEN
        if (base == null || token.isBlank()) return null to "not_configured"
        return try {
            val conn = URL("$base?$query").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 4_000; conn.readTimeout = 5_000
                conn.setRequestProperty("Authorization", "Bearer $token")
                val code = conn.responseCode
                val type = conn.contentType
                if (!usable(code, type)) null to "http $code" else conn.inputStream.use { it.readBytes() } to type
            } finally { conn.disconnect() }
        } catch (t: Throwable) { null to t.javaClass.simpleName }
    }
}
