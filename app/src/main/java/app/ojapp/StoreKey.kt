package app.ojapp

import android.content.Context
import java.security.SecureRandom

/**
 * Public build store key (plan 114 Part B, `c5k_` + 43 base64url chars): sent only to STORE_BASE/store/ (Updater.bearerAllowed).
 * Own private prefs file like `wifi_manual`, so Backup (main prefs + trips only) never carries it; never logged.
 */
object StoreKey {
    private const val FILE = "store_key"
    private const val KEY = "key"
    private const val INSTALLATION = "installation"
    val KEY_RE = Regex("^c5k_[A-Za-z0-9_-]{43}$")

    fun valid(s: String?): Boolean = s != null && KEY_RE.matches(s)

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun get(c: Context): String? = p(c).getString(KEY, null)?.takeIf(::valid)
    @Synchronized internal fun clear(c: Context, expected: String?) {
        if (get(c) == expected) p(c).edit().remove(KEY).apply()
    }
    fun has(c: Context): Boolean = get(c) != null

    @Synchronized internal fun installationProof(c: Context): String? {
        val prefs = p(c)
        val proof = prefs.getString(INSTALLATION, null) ?: run {
            val random = SecureRandom()
            newId(random) + newId(random)
        }
        // Make the proof durable before any network attempt so a lost response reuses it.
        return proof.takeIf { prefs.edit().putString(INSTALLATION, proof).commit() }
    }

    @Synchronized internal fun saveAutomatic(c: Context, key: String): Boolean {
        require(valid(key)) { "bad store key" }
        if (has(c)) return true // an existing store credential takes precedence
        return p(c).edit().putString(KEY, key).commit()
    }

    private fun newId(r: SecureRandom): String = ByteArray(16).also(r::nextBytes).joinToString("") { "%02x".format(it) }
}
