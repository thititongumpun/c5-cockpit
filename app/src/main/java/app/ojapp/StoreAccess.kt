package app.ojapp

import android.content.Context
import org.json.JSONObject

/** Automatic store enrollment for this app installation. The proof is kept in private preferences. */
internal object StoreAccess {
    enum class State { OPEN, REVOKED, RETRY }

    class Result(val state: State, val key: String? = null)

    fun available() = Edition.PUBLIC && BuildConfig.STORE_BASE.startsWith("https://")

    fun parseResponse(code: Int, body: String?): Result {
        if (body == null) return Result(State.RETRY)
        return try {
            val response = JSONObject(body)
            when {
                code == 200 && response.optString("status") == "open" ->
                    response.optString("key").takeIf(StoreKey::valid)?.let { Result(State.OPEN, it) } ?: Result(State.RETRY)
                code == 403 && response.optString("status") == "revoked" -> Result(State.REVOKED)
                else -> Result(State.RETRY)
            }
        } catch (_: Exception) {
            Result(State.RETRY)
        }
    }

    fun open(c: Context): State {
        val proof = StoreKey.installationProof(c) ?: return State.RETRY
        val result = try {
            val conn = Updater.open("${BuildConfig.STORE_BASE}/store-access/open").apply {
                requestMethod = "POST"
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Authorization", "Bearer $proof")
            }
            try {
                val code = conn.responseCode
                val stream = when (code) { 200 -> conn.inputStream; 403 -> conn.errorStream; else -> null }
                parseResponse(code, stream?.let { String(AppStore.readCapped(it, 4096), Charsets.UTF_8) })
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            Result(State.RETRY)
        }
        val key = result.key
        if (key != null && !StoreKey.saveAutomatic(c, key)) return State.RETRY
        return result.state
    }
}
