package app.ojapp

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock

/** Listen-only study of the nav/cluster broadcast path: never sends a broadcast or binds a vendor service. */
object CarProbe {
    val ACTIONS = listOf(
        "turbodog.navigation.system.message", "lion.navigation.system.message",
        "AUTONAVI_STANDARD_BROADCAST_SEND", "AUTONAVI_STANDARD_BROADCAST_RECV",
        "chery.intent.action.NAVIGATION_STATE_CHANGED", "com.liontech.map.local.broad.action.status")
    val PKGS = listOf("com.astrob.turbodog", "com.desaysv.ivi.vds.navi", "com.desaysv.ivi.vds.carlan",
        "com.desaysv.meterinteraction", "com.desaysv.ivi.vds.carinfo")

    /** Bundle -> Map, recursing into arrays; the JSON conversion itself stays Android-free. */
    fun norm(v: Any?): Any? = when (v) {
        is Bundle -> v.keySet().associateWith { k -> try { @Suppress("DEPRECATION") norm(v.get(k)) } catch (t: Throwable) { "unreadable: $t" } }
        is Iterable<*> -> v.map { norm(it) }
        is Array<*> -> v.map { norm(it) }
        else -> v
    }

    fun describeIntent(ctx: Context, i: Intent): String {
        val now = System.currentTimeMillis()
        return try {
            // keySet() unparcels: vendor Parcelable classes missing from our classpath throw here
            @Suppress("UNCHECKED_CAST")
            ProbeJson.broadcast(now, i.action, ExtrasJson.extras((i.extras?.let { norm(it) } as Map<String, Any?>?) ?: emptyMap()))
        } catch (t: Throwable) { ProbeJson.broadcast(now, i.action, null, t.toString()) }
    }

    private fun err(ctx: Context, what: String, t: Throwable) = ProbeLog.append(ctx,
        """{"time":${System.currentTimeMillis()},"event":"error","what":${ExtrasJson.quote(what)},"error":${ExtrasJson.quote(t.toString())}}""")

    fun probePackages(ctx: Context) {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or PackageManager.GET_DISABLED_COMPONENTS
        for (p in PKGS) try {
            val now = System.currentTimeMillis()
            val pi = try { pm.getPackageInfo(p, flags) } catch (_: PackageManager.NameNotFoundException) { null }
            if (pi == null) { ProbeLog.append(ctx, ProbeJson.pkg(now, p, false, emptyMap())); continue }
            fun comp(i: android.content.pm.ComponentInfo) = linkedMapOf<String, Any?>("name" to i.name, "exported" to i.exported, "enabled" to i.enabled)
            ProbeLog.append(ctx, ProbeJson.pkg(now, p, true, linkedMapOf(
                "enabled" to pi.applicationInfo.enabled,
                "suspended" to (pi.applicationInfo.flags and ApplicationInfo.FLAG_SUSPENDED != 0),
                "versionName" to pi.versionName,
                "receivers" to pi.receivers.orEmpty().map { comp(it) + ("permission" to it.permission) },
                "services" to pi.services.orEmpty().map { comp(it) + ("permission" to it.permission) },
                "providers" to pi.providers.orEmpty().map { comp(it) + mapOf("readPermission" to it.readPermission, "writePermission" to it.writePermission) })))
        } catch (t: Throwable) { try { err(ctx, "pkgprobe $p", t) } catch (_: Throwable) {} }
        for (a in ACTIONS) try {
            val rs = pm.queryBroadcastReceivers(Intent(a), PackageManager.MATCH_ALL).map {
                linkedMapOf("pkg" to it.activityInfo.packageName, "name" to it.activityInfo.name, "exported" to it.activityInfo.exported, "permission" to it.activityInfo.permission)
            }
            ProbeLog.append(ctx, ProbeJson.pkg(System.currentTimeMillis(), "action:$a", true, mapOf("receivers" to rs)))
        } catch (t: Throwable) { try { err(ctx, "action $a", t) } catch (_: Throwable) {} }
        probeTts(ctx)
    }

    /** Owner 2026-12-09: Maps speaks only the recorded part of a step, no street names = it is not using Google TTS. One `tts` row:
     *  the system default engine, the installed engines, Thai on Google TTS (voices; `(net)` = needs the network). */
    private fun probeTts(ctx: Context) {
        val app = ctx.applicationContext
        val def = try { android.provider.Settings.Secure.getString(app.contentResolver, "tts_default_synth") } catch (t: Throwable) { t.toString() }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            var tts: android.speech.tts.TextToSpeech? = null
            tts = try {
                android.speech.tts.TextToSpeech(app, { st ->
                    val t = tts
                    val f = linkedMapOf<String, Any?>("default" to def, "status" to st)
                    try {
                        if (t != null) {
                            f["engines"] = t.engines.map { it.name }
                            f["engine"] = t.defaultEngine
                            f["th"] = t.isLanguageAvailable(java.util.Locale("th", "TH"))
                            f["thVoices"] = t.voices?.filter { it.locale.language == "th" }?.map { it.name + (if (it.isNetworkConnectionRequired) "(net)" else "") + (if ("notInstalled" in it.features) "(notInstalled)" else "") }
                        }
                    } catch (e: Throwable) { f["error"] = e.toString() }
                    f["ver"] = try { app.packageManager.getPackageInfo("com.google.android.tts", 0).longVersionCode } catch (e: Throwable) { null }
                    ProbeLog.post(app, "tts", f)
                    if (t == null || st != android.speech.tts.TextToSpeech.SUCCESS) { try { t?.shutdown() } catch (_: Throwable) {} } else synthTest(app, t)
                }, "com.google.android.tts")
            } catch (e: Throwable) { ProbeLog.post(app, "tts", mapOf("default" to def, "error" to e.toString())); null }
        }
    }

    /** Synthesizes a Thai sentence with a soi name to a file: did the engine really produce audio? */
    private fun synthTest(app: Context, t: android.speech.tts.TextToSpeech) {
        val out = java.io.File(app.cacheDir, "tts-probe.wav")
        val t0 = android.os.SystemClock.elapsedRealtime()
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        fun end(f: Map<String, Any?>) {
            if (!done.compareAndSet(false, true)) return
            ProbeLog.post(app, "tts", mapOf("what" to "synth", "ms" to android.os.SystemClock.elapsedRealtime() - t0, "bytes" to out.length()) + f)
            out.delete(); try { t.shutdown() } catch (_: Throwable) {}
        }
        try {
            t.language = java.util.Locale("th", "TH")
            t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = end(mapOf("ok" to true))
                @Deprecated("old API") override fun onError(id: String?) = end(mapOf("ok" to false, "code" to -1))
                override fun onError(id: String?, code: Int) = end(mapOf("ok" to false, "code" to code))
            })
            val r = t.synthesizeToFile("ไปตามซอย หมู่บ้านตัวอย่าง", null, out, "probe")
            if (r != android.speech.tts.TextToSpeech.SUCCESS) end(mapOf("ok" to false, "call" to r))
            else android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ end(mapOf("ok" to false, "timeout" to true)) }, 20_000)
        } catch (e: Throwable) { end(mapOf("ok" to false, "error" to e.toString())) }
    }

    @Volatile private var ttsWatch: LogWatch? = null
    private val briefRe = Regex("""^[VDIWEF]/([^(]*)\(\s*(\d+)\)""")
    private val startRe = Regex("""(\d+):com\.google\.android\.tts""")

    internal class SpeechLog {
        private val pids = HashSet<String>()
        private var last = ""
        // Android 11 omits the package on abandon. Correlate in memory only, never log the client id.
        private val focus = Regex("""(request|abandon)AudioFocus\(\) from uid/pid (\d+/\d+ clientId=\S+)(?: callingPack=(\S+) req=(\d+))?""")
        private val clients = mutableMapOf<String, String>()

        fun parse(l: String): Map<String, Any>? {
            val m = briefRe.find(l) ?: return null
            val tag = m.groupValues[1].trim(); val pid = m.groupValues[2]
            if (tag == "MediaFocusControl") {
                val (action, client, pkg, gain) = focus.find(l)?.destructured ?: return null
                if (action == "abandon") {
                    val owner = clients.remove(client) ?: return null
                    return mapOf("what" to "focusAbandon", "pkg" to owner)
                }
                if (pkg != BuildConfig.APPLICATION_ID && pkg !in LauncherTap.MAPS_ALL) return null
                val type = gain.toIntOrNull() ?: return null
                clients[client] = pkg
                return mapOf("what" to "focusRequest", "pkg" to pkg, "gain" to type)
            }
            startRe.find(l)?.let { pids.add(it.groupValues[1]) }
            val ttsTag = tag.startsWith("TTS.") || tag.startsWith("TtsMicrog")
            if (ttsTag) pids.add(pid)
            if (!(ttsTag || tag == "TextToSpeech" || pid in pids || l.contains("com.google.android.tts")) || l == last) return null
            last = l
            return mapOf("what" to "logcat", "l" to l.take(300))
        }
    }

    private val MAPS_TAGS = setOf("MorpheGuidanceFocus", "MorpheWheelSpeed", "MorpheTunnelArrow")
    private val mediaVol = Regex("""control: Media_Vol; values: (\d+)""")
    private val naviChannel = Regex("""setChannel: channel type is navi, channel state (\d+)""")

    private const val FORECAST_MS = 60_000L
    private const val FORECAST = "C5 energy forecast: "
    private const val SENT_TRIP = "C5 sent trip: " // whether a trip sent from the phone became an exact destination; no place in it

    /** The Maps build's no-duck, car-speed, arrival-forecast and sent-trip lines, plus the car's music volume and voice channel, which show whether music was lowered. */
    internal fun mapsRow(l: String): Map<String, Any>? {
        val m = briefRe.find(l) ?: return null
        val tag = m.groupValues[1].trim()
        if (tag in MAPS_TAGS) return mapOf("what" to tag.removePrefix("Morphe"), "l" to l.substring(m.range.last + 1).removePrefix(":").trim().take(300))
        if (tag == "MorpheBydBattery") return l.substringAfter(FORECAST, "").trim().takeIf { it.isNotEmpty() }?.let { mapOf("what" to "forecast", "l" to it.take(300)) }
        if (tag == "MorpheSendToCar") return l.substringAfter(SENT_TRIP, "").trim().takeIf { it.isNotEmpty() }?.let { mapOf("what" to "sentTrip", "l" to it.take(300)) }
        if (tag.startsWith("dsp_module")) return mediaVol.find(l)?.let { mapOf("what" to "musicVol", "v" to it.groupValues[1].toInt()) }
        if (tag.startsWith("dsp_hal")) return naviChannel.find(l)?.let { mapOf("what" to "naviChannel", "v" to it.groupValues[1].toInt()) }
        return null
    }

    /** Google TTS diagnostics plus C5 / Maps focus requests. A request does not prove a grant or audible playback.
     *  shortcut: reads the whole logcat and keeps 1000 lines per app start; drop once the TTS cause is known. */
    fun watchTts(ctx: Context) {
        if (ttsWatch != null || Edition.PUBLIC) return // log-only watcher
        val app = ctx.applicationContext
        val speech = SpeechLog()
        var kept = 0
        var mapsKept = 0 // own cap: TTS rows must not use it up
        // Maps' arrival forecast beside the battery now, to compare with the real arrival: one a minute, none from the old lines a start replays.
        var forecastAt = SystemClock.elapsedRealtime() - FORECAST_MS + 5_000
        ttsWatch = LogWatch(listOf("-v", "brief"), listOf("-v", "brief", "-T", "1"), { ProbeLog.post(app, "tts", mapOf("what" to "watch", "msg" to it)) }) { l ->
            mapsRow(l)?.let {
                if (it["what"] == "forecast") {
                    val now = SystemClock.elapsedRealtime()
                    if (now - forecastAt >= FORECAST_MS) { forecastAt = now; ProbeLog.post(app, "maps", it + ("soc" to TripRecorder.socNow)) }
                    return@LogWatch
                }
                if (mapsKept++ < 1000) ProbeLog.post(app, "maps", it)
                return@LogWatch
            }
            if (kept >= 1000) return@LogWatch
            val fields = speech.parse(l) ?: return@LogWatch
            kept++
            ProbeLog.post(app, "tts", fields)
            if (kept == 1000) ProbeLog.post(app, "tts", mapOf("what" to "cap"))
        }.also { it.start() }
    }
}
