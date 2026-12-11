package app.ojapp

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.text.TextUtils
import android.widget.ImageView
import java.util.concurrent.atomic.AtomicInteger

/** Plan 114 task 10: public build, ร้านแอป → ใส่ store key. The phone opens the Worker's `/k/<id>` from the QR and sends the key; we poll `/pair/<id>`. The key is never shown or logged. */
internal class MainPairDialog(private val a: MainActivity) {
    fun show(onPaired: () -> Unit) {
        with(a) {
            val base = BuildConfig.STORE_BASE.removeSuffix("/") // no //k/<id>
            val d = AlertDialog.Builder(this).create()
            // bumped on every new QR and on dismiss: a poll thread runs only while its number is current
            val gen = AtomicInteger()
            var worker: Thread? = null
            val img = ImageView(this).apply { setBackgroundColor(Color.WHITE); setPadding(dp(12), dp(12), dp(12), dp(12)) }
            val url = Ui.text(this, "", 20f, p.muted).apply { setSingleLine(true); ellipsize = TextUtils.TruncateAt.END }
            val status = Ui.text(this, "", 28f, p.ink, bold = true)
            val code = Ui.text(this, "", 56f, p.ink, bold = true).apply { letterSpacing = 0.1f }
            var expired = false
            fun newQr() {
                val my = gen.incrementAndGet(); expired = false
                val id = StoreKey.newId()
                val want = StoreKey.newCode()
                val link = StoreKey.pairUrl(base, id)
                val m = StoreKey.qr(link)
                val px = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) Color.BLACK else Color.WHITE }
                // nearest-neighbour scale keeps the modules sharp
                img.setImageBitmap(Bitmap.createScaledBitmap(Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888), dp(396), dp(396), false))
                url.text = link; status.text = "รอรับ key จากมือถือ…"; code.text = "รหัส $want"
                fun ui(f: () -> Unit) = handler.post { if (gen.get() == my && !isDestroyed) f() }
                worker = Thread {
                    val end = SystemClock.elapsedRealtime() + StoreKey.PAIR_MS
                    try {
                        while (gen.get() == my && !isDestroyed && SystemClock.elapsedRealtime() < end) {
                            val key = try {
                                val c = Updater.open(StoreKey.pollUrl(base, id)).apply { connectTimeout = 8000; readTimeout = 8000 }
                                try {
                                    val code = c.responseCode
                                    val k = StoreKey.parsePoll(code, if (code == 200) String(AppStore.readCapped(c.inputStream, 4096), Charsets.UTF_8) else null, want)
                                    ui { status.text = if (code == 200 || code == 404) "รอรับ key จากมือถือ…" else "ต่อเน็ตไม่ได้" }
                                    k
                                } finally { c.disconnect() }
                            } catch (_: Exception) { ui { status.text = "ต่อเน็ตไม่ได้" }; null }
                            if (key != null && !key.codeOk) {
                                // the id is single use (the Worker already deleted it): drop the key, a new QR + code on tap
                                ui { expired = true; status.text = "รหัสไม่ตรง · แตะเพื่อสร้าง QR ใหม่" }
                                return@Thread
                            }
                            if (key != null) {
                                // saved even after dismiss: the Worker already handed it out once and the phone says sent
                                StoreKey.set(applicationContext, key.key); ui { status.text = "ได้รับ key แล้ว"; setStatus("ได้รับ store key แล้ว"); d.dismiss(); onPaired() }
                                return@Thread
                            }
                            Thread.sleep(StoreKey.POLL_MS)
                        }
                        ui { expired = true; status.text = "หมดเวลา · แตะเพื่อสร้าง QR ใหม่" }
                    } catch (_: InterruptedException) {}
                }.apply { isDaemon = true; start() }
            }
            val retry = { if (expired) newQr() }
            img.setOnClickListener { retry() }; status.setOnClickListener { retry() }
            d.setView(dialogPanel(side = 36, top = 26) {
                addView(line {
                    addView(img, lp(420, 420))
                    addView(col {
                        addView(dialogHeader("ใส่ store key", "จากเจ้าของร้าน", p.muted, smallButton("ปิด", false) { d.dismiss() }))
                        addView(Ui.text(context, "สแกนด้วยมือถือ พิมพ์รหัสนี้ในมือถือ แล้วกด ส่ง key ไปที่รถ", 30f, p.ink), lp(-1, -2, top = 24))
                        addView(code, lp(-1, -2, top = 16))
                        addView(status, lp(-1, -2, top = 12))
                        addView(url, lp(-1, -2, top = 12))
                    }, lp(0, -2, 1f, left = 28))
                })
            })
            d.setOnDismissListener { gen.incrementAndGet(); worker?.interrupt() }
            newQr()
            showTop(d, 1180)
        }
    }
}
