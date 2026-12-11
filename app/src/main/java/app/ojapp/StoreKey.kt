package app.ojapp

import android.content.Context
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Public build store key (plan 114 Part B, `c5k_` + 43 base64url chars): sent only to STORE_BASE/store/ (Updater.bearerAllowed).
 * Own private prefs file like `wifi_manual`, so Backup (main prefs + trips only) never carries it; never logged.
 */
object StoreKey {
    private const val FILE = "store_key"
    private const val KEY = "key"
    private const val INSTALLATION = "installation"
    private const val AUTOMATIC = "automatic"
    val KEY_RE = Regex("^c5k_[A-Za-z0-9_-]{43}$")

    fun valid(s: String?): Boolean = s != null && KEY_RE.matches(s)

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun get(c: Context): String? = p(c).getString(KEY, null)?.takeIf(::valid)
    @Synchronized fun set(c: Context, key: String) {
        require(valid(key)) { "bad store key" }
        p(c).edit().putString(KEY, key).remove(AUTOMATIC).apply()
    }
    @Synchronized fun clear(c: Context, expected: String? = get(c)) {
        if (get(c) == expected) p(c).edit().remove(KEY).remove(AUTOMATIC).apply()
    }
    fun has(c: Context): Boolean = get(c) != null
    fun automatic(c: Context): Boolean = p(c).getBoolean(AUTOMATIC, false)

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
        if (has(c)) return true // an existing key entered through QR takes precedence
        return p(c).edit().putString(KEY, key).putBoolean(AUTOMATIC, true).commit()
    }

    /** QR pairing (Worker `/k/<id>` page, `/pair/<id>` poll; the Worker holds a key 5 min from the phone's POST). */
    const val PAIR_MS = 10 * 60_000L
    const val POLL_MS = 3_000L
    fun newId(r: SecureRandom = SecureRandom()): String = ByteArray(16).also(r::nextBytes).joinToString("") { "%02x".format(it) }
    fun pairUrl(base: String, id: String) = "$base/k/$id"
    fun pollUrl(base: String, id: String) = "$base/pair/$id"
    /** Anti-phishing: 4 random digits shown only on the car screen (never in the QR); the phone types them, the Worker carries them back. */
    fun newCode(r: SecureRandom = SecureRandom()): String = r.nextInt(10_000).toString().padStart(4, '0')  // ASCII digits in every locale
    data class Poll(val key: String, val codeOk: Boolean)
    /** A valid key on 200 (codeOk = the typed code equals [want], constant time); anything else = null, keep polling. */
    fun parsePoll(http: Int, body: String?, want: String): Poll? = if (http != 200 || body == null) null else try {
        val o = JSONObject(body)
        o.optString("key").takeIf(::valid)?.let { k ->
            Poll(k, MessageDigest.isEqual(((o.opt("code") as? String) ?: "").toByteArray(), want.toByteArray()))
        }
    } catch (_: Exception) { null }
    fun qr(text: String): BitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2))
}
