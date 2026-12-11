package app.ojapp

import android.app.AlertDialog
import android.text.TextUtils
import android.view.Gravity

internal class MainStorageDialog(private val a: MainActivity) {
    @Volatile private var readingStorage = false

    var storageNote = "เช็กแอปกินที่"

    /** #48: reads `dumpsys diskstats` off the main thread, logs `event:"storage"`, and displays a breakdown dialog. */
    fun inspectStorage() {
        with(a) {
            if (readingStorage) {
                setStatus("พื้นที่เก็บ: กำลังอ่านข้อมูล…")
                return
            }
            readingStorage = true
            setStatus("พื้นที่เก็บ: กำลังอ่านข้อมูล…")
            Thread {
                val res = Storage.read(this)
                readingStorage = false
                handler.post {
                    if (isFinishing || isDestroyed) return@post
                    when (res) {
                        is Storage.ReadResult.Error -> setStatus(res.message)
                        is Storage.ReadResult.Ok -> {
                            val r = res.report
                            storageNote = if (r.freeBytes != null && r.totalBytes != null) {
                                "ว่าง ${Storage.formatGb(r.freeBytes)} / ${Storage.formatGb(r.totalBytes)}"
                            } else {
                                "top ${minOf(r.packages.size, Storage.TOP_LIMIT)} แอป"
                            }
                            setStatus(if (r.freeBytes != null && r.totalBytes != null) "พื้นที่เก็บ: $storageNote" else "พื้นที่เก็บ: อ่านข้อมูลแล้ว")
                            showStorageDialog(r)
                        }
                    }
                }
            }.start()
        }
    }

    fun showStorageDialog(report: Storage.Report) {
        with(a) {
            val d = AlertDialog.Builder(this).create()
            val summary = if (report.freeBytes != null && report.totalBytes != null) {
                val used = (report.totalBytes - report.freeBytes).coerceAtLeast(0L)
                "ว่าง ${Storage.formatGb(report.freeBytes)} / ${Storage.formatGb(report.totalBytes)}  ·  ใช้ไป ${Storage.formatGb(used)}"
            } else {
                "ไม่พบข้อมูลพื้นที่ว่างรวม"
            }
            val content = col {
                val top = report.packages.take(Storage.TOP_LIMIT)
                addView(Ui.text(context, "แอปที่ใช้พื้นที่มากสุด (${top.size} อันดับ)", 24f, p.muted, bold = true), lp(-1, -2, top = 16))
                if (top.isEmpty()) {
                    val emptyMsg = if (report.freeBytes != null && report.totalBytes != null) {
                        "ไม่มีข้อมูลรายแอป (ระบบยังไม่ได้สร้างข้อมูลขนาดแอป)"
                    } else {
                        "ไม่มีข้อมูลรายแอป"
                    }
                    addView(Ui.text(context, emptyMsg + (report.note?.let { " ($it)" } ?: ""), 24f, p.muted), lp(-1, -2, top = 8))
                } else {
                    top.forEachIndexed { idx, pkg ->
                        val label = appLabel(pkg.name)
                        addView(line {
                            background = Ui.box(p.tonal, dp(16)); setPadding(dp(16), dp(10), dp(16), dp(10))
                            addView(Ui.text(context, "${idx + 1}.", 24f, p.muted, bold = true), lp(46, -2))
                            addView(appIconView(pkg.name), lp(44, 44))
                            addView(col {
                                addView(Ui.text(context, label, 24f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                                if (label != pkg.name) {
                                    addView(Ui.text(context, pkg.name, 18f, p.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, lp(-1, -2, top = 2))
                                }
                            }, lp(0, -2, 1f, left = 14))
                            addView(col {
                                gravity = Gravity.END
                                addView(Ui.text(context, Storage.formatSize(pkg.total), 24f, p.ink, bold = true).apply { gravity = Gravity.END })
                                addView(Ui.text(context, "ข้อมูล ${Storage.formatSize(pkg.data)} · แคช ${Storage.formatSize(pkg.cache)}", 19f, p.muted).apply { gravity = Gravity.END }, lp(-2, -2, top = 2))
                            }, lp(-2, -2, left = 14))
                        }, lp(-1, -2, top = 8))
                    }
                }
            }
            val closeBtn = Ui.text(this, "ปิด", 28f, p.onInk, bold = true).apply {
                gravity = Gravity.CENTER; background = Ui.box(p.on, dp(20)); setOnClickListener { d.dismiss() }
            }
            val maxW = minOf(dp(1060), resources.displayMetrics.widthPixels - dp(40))
            val maxH = (resources.displayMetrics.heightPixels - dp(160)).coerceAtLeast(dp(340))
            d.setView(col {
                background = Ui.box(p.dialog, dp(28)); setPadding(dp(28), dp(22), dp(28), dp(22))
                addView(line {
                    addView(col {
                        addView(Ui.text(context, "พื้นที่เก็บ", 34f, p.ink, bold = true))
                        addView(Ui.text(context, summary, 24f, p.muted), lp(-1, -2, top = 4))
                    }, lp(0, -2, 1f))
                    addView(closeBtn, lp(160, 68, left = 16))
                }, lp(-1, -2))
                addView(android.widget.ScrollView(context).apply { addView(content) }, lp(-1, 0, 1f, top = 12))
            })
            d.show()
            d.window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
                setGravity(Gravity.TOP)
                attributes = attributes.apply { y = dp(24) }
                setLayout(maxW, maxH)
            }
        }
    }
}
