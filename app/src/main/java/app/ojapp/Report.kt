package app.ojapp

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.StatFs
import android.webkit.WebView
import org.json.JSONObject
import java.io.File

/**
 * A problem report the driver sends by hand (ระบบ → แจ้งปัญหา), in the public build too. It is a snapshot made when the button is pressed and shown
 * before sending: versions, car model, permissions, switches, the last crash. Never a place, route, Wi-Fi name, account or log.
 */
internal object Report {
    enum class Topic(val id: String) { MAP("map"), CLUSTER("cluster"), VOICE("voice"), STORE("store"), CAR("car"), OTHER("other") }

    const val MAX_TEXT = 500
    private const val CRASH_FILE = "last-crash.txt"
    private val APPS = listOf(BatteryProvider.MAPS_AUTO, MicrogCheck.PKG8, MicrogCheck.PKG, "com.google.android.tts",
        "app.morphe.android.youtube", "app.morphe.android.apps.youtube.music", "com.google.android.webview")

    fun available() = BuildConfig.STORE_BASE.startsWith("https://")

    /** Class names and code lines only: a message can hold an address or a name. Pure. */
    fun crashText(e: Throwable): String = generateSequence(e) { it.cause }.take(4).joinToString("\ncaused by ") { t ->
        t.javaClass.name + t.stackTrace.take(14).joinToString("") { "\n  $it" }
    }.take(4000)

    /** The process dies right after this: one small write, never throws. */
    fun saveCrash(c: Context, e: Throwable) {
        try { File(c.filesDir, CRASH_FILE).writeText("${ProbeLog.day(System.currentTimeMillis())} ${BuildConfig.VERSION_NAME}\n${crashText(e)}") } catch (_: Throwable) {}
    }

    /** Sent once: a later report must not carry the same crash again. */
    fun clearCrash(c: Context) { File(c.filesDir, CRASH_FILE).delete() }

    /** What the car knows about itself. Call off the main thread. */
    fun data(c: Context): Map<String, Any?> = linkedMapOf(
        "app" to linkedMapOf("ver" to BuildConfig.VERSION_NAME, "public" to Edition.PUBLIC),
        "car" to linkedMapOf("maker" to Build.MANUFACTURER, "model" to Build.MODEL, "device" to Build.DEVICE, "android" to Build.VERSION.RELEASE,
            "build" to Build.DISPLAY, "abi" to Build.SUPPORTED_ABIS.firstOrNull(), "lang" to c.resources.configuration.locales[0].toLanguageTag(),
            "screens" to c.getSystemService(DisplayManager::class.java).displays.map { d -> android.graphics.Point().also { @Suppress("DEPRECATION") d.getRealSize(it) }.let { "${d.displayId}: ${it.x}x${it.y}" } }),
        "apps" to APPS.associateWith { pkg -> try { c.packageManager.getPackageInfo(pkg, 0).let { "${it.versionName} (${it.longVersionCode})" } } catch (_: Exception) { null } }.filterValues { it != null },
        "webview" to try { WebView.getCurrentWebViewPackage()?.versionName } catch (_: Throwable) { null },
        "free_mb" to (StatFs(c.filesDir.path).availableBytes shr 20),
        "perms" to Telemetry.perms(c, MicrogCheck.read(c).granted),
        "switches" to linkedMapOf("tbt" to Prefs.tbt(c), "gaugeMap" to Prefs.gaugeMap(c), "googleMap" to Prefs.googleMap(c), "clusterMusic" to Prefs.clusterMusic(c),
            "dmsAuto" to Prefs.dmsAuto(c), "autoLaunch" to Prefs.autoLaunch(c)),
        "cluster" to linkedMapOf("google" to MapSpikeService.googleShown, "last" to GoogleCluster.last, "stockMap" to DeviceOwner.stockMaps(c).joinToString(",")),
        "crash" to try { File(c.filesDir, CRASH_FILE).takeIf { it.exists() }?.readText() } catch (_: Exception) { null })

    /** Pure. */
    fun body(topic: Topic, text: String, data: Map<String, Any?>): String = ProbeJson.toJson(linkedMapOf("topic" to topic.id, "text" to text.trim().take(MAX_TEXT), "data" to data))

    /** The server's id, or null when the answer has none. Pure. */
    fun parseId(code: Int, answer: String): String? =
        if (code != 201) null else try { JSONObject(answer).getString("id").takeIf { Regex("[0-9A-Z]{4}-[0-9A-Z]{4}").matches(it) } } catch (_: Exception) { null }

    /** Blocking. The report's id, or null when it was not sent. */
    fun send(body: String): String? = try {
        val bytes = body.toByteArray()
        val conn = Updater.open("${BuildConfig.STORE_BASE}/report").apply {
            requestMethod = "POST"; doOutput = true; instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json"); setFixedLengthStreamingMode(bytes.size)
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code == 201) parseId(code, String(AppStore.readCapped(conn.inputStream, 4096))) else null
        } finally { conn.disconnect() }
    } catch (_: Exception) { null }
}

/** The report dialog in the car's language, also Vietnamese and Malay, which the rest of the app does not have. English for every other language. */
internal class ReportText(
    val title: String, val sub: String, val topics: List<String>, val hint: String, val privacy: String, val show: String, val back: String, val cancel: String, val send: String,
    val sending: String, val sent: String, val follow: String, val failed: String, val close: String,
) {
    companion object {
        fun of(lang: String): ReportText = when (lang) { "th" -> TH; "vi" -> VI; "ms" -> MS; else -> EN }
        val TH = ReportText("แจ้งปัญหา", "ปัญหาเรื่องอะไร", listOf("แผนที่ / นำทาง", "จอคนขับ", "เสียง", "ร้าน / ติดตั้ง", "แอร์ / รถ", "อื่นๆ"), "เกิดอะไรขึ้น (ไม่พิมพ์ก็ได้)",
            "ส่งรุ่นรถ รุ่นแอป สิทธิ์ สวิตช์ และจุดที่แอปล่มล่าสุด ไม่ส่งตำแหน่งหรือบัญชี", "ดูข้อมูลที่ส่ง", "กลับ", "ยกเลิก", "ส่ง",
            "กำลังส่ง…", "ส่งแล้ว", "ถ้าอยากคุยต่อ แจ้งรหัสนี้ที่", "ส่งไม่สำเร็จ เช็กอินเทอร์เน็ต หรือลองใหม่ภายหลัง", "ปิด")
        val EN = ReportText("Report a problem", "What is it about?", listOf("Map / navigation", "Driver display", "Sound / voice", "Store / install", "Climate / car", "Other"), "What happened? (optional)",
            "Sends car model, app versions, permissions, switches and the last crash. No location, no account.", "See what is sent", "Back", "Cancel", "Send",
            "Sending…", "Sent", "To follow up, give this code at", "Not sent. Check the internet, or try again later.", "Close")
        val VI = ReportText("Báo lỗi", "Lỗi về phần nào?", listOf("Bản đồ / dẫn đường", "Màn hình người lái", "Âm thanh", "Cửa hàng / cài ứng dụng", "Điều hòa / xe", "Khác"), "Chuyện gì đã xảy ra? (không bắt buộc)",
            "Gửi mẫu xe, phiên bản ứng dụng, quyền, cài đặt bật/tắt và lần ứng dụng bị sập gần nhất. Không gửi vị trí hay tài khoản.", "Xem dữ liệu sẽ gửi", "Quay lại", "Hủy", "Gửi",
            "Đang gửi…", "Đã gửi", "Để trao đổi thêm, hãy gửi mã này tại", "Chưa gửi được. Kiểm tra mạng hoặc thử lại sau.", "Đóng")
        val MS = ReportText("Lapor masalah", "Masalah tentang apa?", listOf("Peta / navigasi", "Paparan pemandu", "Bunyi / suara", "Kedai / pemasangan", "Aircond / kereta", "Lain-lain"), "Apa yang berlaku? (tidak wajib)",
            "Menghantar model kereta, versi aplikasi, kebenaran, suis dan ranap terakhir. Tiada lokasi, tiada akaun.", "Lihat data yang dihantar", "Kembali", "Batal", "Hantar",
            "Menghantar…", "Telah dihantar", "Untuk susulan, beri kod ini di", "Gagal dihantar. Semak internet atau cuba lagi nanti.", "Tutup")
    }
}
