package app.ojapp

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * #25 probe C: Google Maps' share sheet -> OJApp. Only logs what arrives (a maps.app.goo.gl link is the pass); no navigation yet.
 * Invisible: Theme.NoDisplay needs finish() inside onCreate.
 */
class ShareActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val text = try { intent?.getStringExtra(Intent.EXTRA_TEXT) } catch (_: Throwable) { null }
        ProbeLog.post(applicationContext, "share", linkedMapOf(
            "action" to intent?.action, "type" to intent?.type, "link" to link(text), "text" to text?.take(500),
            "subject" to try { intent?.getStringExtra(Intent.EXTRA_SUBJECT)?.take(200) } catch (_: Throwable) { null }, "from" to referrer?.toString()))
        Toast.makeText(this, if (link(text) != null) "C5 App: ได้ลิงก์แล้ว (บันทึกใน log)" else "C5 App: ไม่มีลิงก์ในข้อความที่แชร์", Toast.LENGTH_LONG).show()
        finish()
    }

    companion object {
        private val URL = Regex("""https?://[^\s"<>]+""")
        /** "ร้าน X\nhttps://maps.app.goo.gl/abc?g_st=ac" -> the link; no link -> null. */
        fun link(text: String?): String? = text?.let { URL.find(it)?.value }
    }
}
