package app.ojapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.session.MediaSessionManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * #24: the functions Gemini may call (docs/voice-assistant.md is the list). Gemini never touches the car: a call is checked
 * here ([parse]) and then runs the same OJApp path a button or gesture already uses ([run]). No new car command ids or values.
 */
object VoiceTools {
    const val MAX_STEPS = 5 // "ลดลม 2 ระดับ": more than this in one sentence is a mishearing

    sealed class Cmd {
        data class HvacStep(val action: GestureActions.Action, val steps: Int) : Cmd()
        /** [raw] 0..16 = 15..31 °C */
        data class HvacTemp(val driver: Boolean, val raw: Int) : Cmd()
        data class HvacFan(val level: Int) : Cmd()
        /** [want] = the value the toggle's write would have: 1 on / inside air, 2 off / outside air */
        data class HvacSwitch(val action: GestureActions.Action, val want: Int) : Cmd()
        object Camera : Cmd()
        /** [to] null = home */
        data class Navigate(val to: String?, val noTolls: Boolean = false) : Cmd()
        data class PlacePick(val number: Int) : Cmd()
        data class Charger(val filter: EvFilter, val navigate: Boolean, val near: String? = null) : Cmd()
        object ChargerAvail : Cmd()
        data class ChargerPick(val number: Int) : Cmd()
        data class Status(val what: String) : Cmd()
        data class OpenApp(val name: String) : Cmd()
        data class MapSearch(val query: String) : Cmd()
        data class YouTube(val query: String, val channel: Boolean, val play: Boolean = false) : Cmd()
        data class YouTubePick(val number: Int) : Cmd()
        data class SplitApps(val left: String, val right: String) : Cmd()
        data class CloseApp(val name: String) : Cmd()
        data class Media(val action: String) : Cmd()
        data class GaugeMap(val on: Boolean) : Cmd()
        data class EvOnGauge(val on: Boolean) : Cmd()
        object DmsOff : Cmd()
        /** Plan 076: [dest] null = home */
        data class Trip(val dest: String?) : Cmd()
        /** Plan 090: [dest] null = the trip Maps is navigating now; "home"/"บ้าน" kept as said */
        data class DistanceLeft(val dest: String?) : Cmd()
        object TripStops : Cmd()
        data class TripGo(val stop: Boolean, val noTolls: Boolean = false, val number: Int? = null) : Cmd()
        data class Bad(val error: String) : Cmd()
    }

    private val STATUS = listOf("battery", "last_trip", "battery_12v", "dms", "wifi", "outside_temp", "cabin_temp")
    private val MEDIA = listOf("play", "pause", "next", "previous")
    private val YOUTUBE = listOf("app.morphe.android.youtube", "com.google.android.youtube") // like LauncherTap.MAPS
    private val HOME = setOf("home", "บ้าน", "กลับบ้าน")

    // ---- Pure: declarations, argument checks (unit-tested) ----

    private fun str(desc: String, vararg enum: String) = JSONObject().put("type", "STRING").put("description", desc)
        .apply { if (enum.isNotEmpty()) put("enum", JSONArray(enum.toList())) }
    private fun fn(name: String, desc: String, vararg props: Pair<String, JSONObject>, optional: Set<String> = emptySet()) =
        JSONObject().put("name", name).put("description", desc).apply {
            if (props.isNotEmpty()) put("parameters", JSONObject().put("type", "OBJECT")
                .put("properties", JSONObject().apply { props.forEach { put(it.first, it.second) } })
                .put("required", JSONArray(props.map { it.first }.filter { it !in optional })))
        }
    private val NO_TOLLS = "avoid_tolls" to JSONObject().put("type", "BOOLEAN").put("description",
        "true only when the user asks to avoid tollways / expressways (ไม่ขึ้นทางด่วน, เลี่ยงทางด่วน, ไม่เอาโทลเวย์, ไม่เสียค่าผ่านทาง)")
    private val ON = "on" to JSONObject().put("type", "BOOLEAN").put("description", "true = turn on, false = turn off")

    /** Gemini Live `setup.tools[0].functionDeclarations`. */
    fun declarations(): JSONArray = JSONArray(listOf(
        fn("hvac_step", "Air conditioner: fan speed or temperature up/down by steps (1 step = 1 fan level or 1 °C).",
            "what" to str("what to change", "fan", "temp_driver", "temp_passenger"), "direction" to str("up or down", "up", "down"),
            "steps" to JSONObject().put("type", "INTEGER").put("description", "1 to $MAX_STEPS, default 1"), optional = setOf("steps")),
        fn("hvac_set_fan", "Air conditioner: set the fan speed to a level (1 to 10). Thai users say \"ลม/พัดลม ระดับ N\" for this.",
            "level" to JSONObject().put("type", "INTEGER").put("description", "1 to 10")),
        fn("hvac_set_temp", "Air conditioner: set one side to a temperature in °C (15 to 31), never a fan speed.",
            "side" to str("which side", "driver", "passenger"), "celsius" to JSONObject().put("type", "INTEGER").put("description", "15 to 31")),
        fn("hvac_switch", "Air conditioner: A/C compressor, Auto mode, or air recirculation (on = inside air) on/off.",
            "what" to str("which switch", "ac", "auto", "recirculation"), ON),
        fn("camera_360", "Press the 360 camera button (opens the camera, or closes it when it is open)."),
        fn("navigate", "Start turn-by-turn driving navigation to ONE place the user named (นำทางไป X, ไป X, พาไป X, กลับบ้าน). Not for looking for places: use map_search. When the user asks whether the battery is enough or where to charge on the way, use trip_plan instead. If the result lists several places, read them all with their numbers, answer questions about them from that list, ask which number, then call place_pick; never call navigate with the user's answer to that question. Never for questions about distance or time left: use distance_left.",
            "destination" to str("\"home\" for the saved home, else the place name as the user said it, in the user's language"), NO_TOLLS, optional = setOf("avoid_tolls")),
        fn("place_pick", "Navigate to one place from the list the last navigate call read out (หนึ่ง, สอง, สาม, หมายเลข 2, อันที่ 2, สาขาแรก, อันใกล้สุด). Only when the number is clear: if the answer is not clearly one of the listed places, ask for the number again, never guess.",
            "number" to JSONObject().put("type", "INTEGER").put("description", "1 = the first place read out")),
        fn("map_search", "Search Google Maps and show the results on the map WITHOUT starting navigation (ค้นหา/หา X ในแผนที่, X ใกล้ๆ, แถวนี้มี X ไหม; a kind of place such as ร้านกาแฟ, ปั๊มน้ำมัน, ร้านอาหาร). EV chargers: use find_charger.",
            "query" to str("what to look for, in the user's language, without words like ค้นหา / ในแผนที่ / ใกล้ๆ")),
        fn("find_charger", "Nearby EV charging stations (หาที่ชาร์จใกล้สุด, แถวนี้มีที่ชาร์จไหม): up to 5 with km, kW and free connectors, the ones with a free connector first. Read them all and ask which one, then call charger_pick. Not for charging on a trip: trip_plan. When the user names a place, pass it as near.",
            "type" to str("charger type", "ALL", "AC", "DC"), "navigate" to JSONObject().put("type", "BOOLEAN").put("description", "true = also start navigation there"),
            "near" to str("a place or province the user named (ใกล้เชียงใหม่, แถวหัวหิน); empty = around the car"),
            optional = setOf("type", "navigate", "near")),
        fn("trip_plan", "Plan a drive WITHOUT starting navigation, only when the user asks about battery or charging for a trip (ไป X แบตพอไหม, ต้องแวะชาร์จไหม, วางแผนไป X): distance, time, battery at arrival and a DC charging stop on the way. Plain \"ไป X\" is navigate.",
            "destination" to str("\"home\" for the saved home, else the place name as the user said it")),
        fn("distance_left", "How far / how long / battery at arrival, WITHOUT starting or changing navigation (อีกกี่กิโลถึงบ้าน, เหลือระยะทางเท่าไหร่, อีกนานไหม, ถึงกี่โมง, ถึงแล้วแบตเหลือเท่าไหร่). Leave destination empty for the current navigation.",
            "destination" to str("\"home\", a place name, or empty for the trip Maps is navigating now"), optional = setOf("destination")),
        fn("trip_stops", "After trip_plan: list up to 5 reachable DC charging stations along the route (แวะตรงไหนได้บ้าง, มีที่ชาร์จตรงไหนบ้าง, มีที่ไหนอีก, อีกกี่ กม.)."),
        fn("trip_go", "After trip_plan or trip_stops: start navigation. stop=true goes to the suggested charging station first (แวะ, แวะชาร์จ, or number = a station number from trip_stops, or the stop number (จุดที่ N) from trip_plan); stop=false goes to the destination (ไม่แวะ, ไปเลย, and ไปต่อ after charging).",
            "stop" to JSONObject().put("type", "BOOLEAN").put("description", "true = the charging stop, false = the destination"),
            "number" to JSONObject().put("type", "INTEGER").put("description", "a station number from trip_stops, or the stop number (จุดที่ N) from trip_plan, when the user picks one by number"),
            NO_TOLLS, optional = setOf("number", "avoid_tolls")),
        fn("charger_pick", "Navigate to one station from the list the last find_charger read out (อันที่ 2, ไปอันแรก, อันใกล้สุด).",
            "number" to JSONObject().put("type", "INTEGER").put("description", "1 = the first station read out")),
        fn("charger_availability", "Free connectors at the station find_charger returned last (or the nearest station)."),
        fn("car_status", "Read a car value.", "what" to str("battery = drive battery %, last_trip = last trip km/kWh/cost, battery_12v = 12 V battery volts, dms = driver monitor state, wifi = connected network, outside_temp = outside air temperature, cabin_temp = in-car temperature (estimate)", *STATUS.toTypedArray())),
        fn("open_app", "Open an installed app full screen, only the app itself (เปิด YouTube, เปิด Maps). When the user names a song, video, channel or place, use youtube_search, map_search or navigate instead.",
            "name" to str("app name in English as on its icon, e.g. YouTube")),
        fn("youtube_search", "Find a song, video or channel on YouTube: show the results, or play the top video when the user asks to play / listen (หาเพลง X, เปิดเพลง X, ฟังเพลง X, เล่นเพลง X, หาคลิป X, เปิดช่อง X, หาช่อง X). Use it for any named song, artist, video or channel even when the user does not say YouTube. Not for opening YouTube with nothing to search: use open_app.",
            "query" to str("only the song, artist, video or channel name, in the user's language; no words like หา / เปิด / ช่อง / ใน YouTube"),
            "channel" to JSONObject().put("type", "BOOLEAN").put("description", "true when the user says ช่อง or channel"),
            "play" to JSONObject().put("type", "BOOLEAN").put("description", "true when the user wants it played now (เปิดเพลง, ฟังเพลง, เล่น, ขอเพลง); false for หา / ค้นหา (show the list)"),
            optional = setOf("channel")),
        fn("youtube_pick", "Play one video from the list the last youtube_search read out (อันที่ 2, เอาอันแรก, เพลงที่สาม, อันสุดท้าย).",
            "number" to JSONObject().put("type", "INTEGER").put("description", "1 = the first one read out")),
        fn("split_apps", "Open two apps side by side.", "left" to str("app name for the left half"), "right" to str("app name for the right half")),
        fn("close_app", "Close an app.", "name" to str("app name in English as on its icon")),
        fn("media", "Control what is ALREADY playing: pause, resume, next, previous. Not for choosing a song by name (youtube_search).", "action" to str("transport action", *MEDIA.toTypedArray())),
        fn("gauge_map", "The map on the instrument cluster (always-on switch) on/off.", ON),
        fn("ev_on_gauge", "Charging stations on the cluster map on/off.", ON),
        fn("dms_off", "Turn the driver monitoring camera (DMS) off."),
    ))

    /** Checks one function call. Anything not in [declarations] or with unusable arguments is [Cmd.Bad]: nothing runs. */
    fun parse(name: String, a: JSONObject): Cmd {
        val bad = Cmd.Bad("bad args for $name: $a")
        fun text(k: String) = a.optString(k, "").trim().takeIf { it.isNotEmpty() && !a.isNull(k) }
        fun on() = a.opt("on") as? Boolean
        return when (name) {
            "hvac_step" -> {
                val up = when (text("direction")) { "up" -> true; "down" -> false; else -> return bad }
                val action = when (text("what")) {
                    "fan" -> if (up) GestureActions.Action.FAN_UP else GestureActions.Action.FAN_DOWN
                    "temp_driver" -> if (up) GestureActions.Action.TEMP_DRV_UP else GestureActions.Action.TEMP_DRV_DOWN
                    "temp_passenger" -> if (up) GestureActions.Action.TEMP_PASS_UP else GestureActions.Action.TEMP_PASS_DOWN
                    else -> return bad
                }
                Cmd.HvacStep(action, (if (a.has("steps")) a.optInt("steps", 0) else 1).coerceIn(1, MAX_STEPS))
            }
            "hvac_set_temp" -> {
                val driver = when (text("side")) { "driver" -> true; "passenger" -> false; else -> return bad }
                val c = a.optDouble("celsius").takeIf { !it.isNaN() }?.roundToInt() ?: return bad
                if (c !in 15..31) return Cmd.Bad("อุณหภูมิต้องอยู่ระหว่าง 15–31°C (ถ้าหมายถึงความแรงลม ใช้ hvac_set_fan)")
                Cmd.HvacTemp(driver, c - 15)
            }
            "hvac_set_fan" -> {
                val l = a.optDouble("level").takeIf { !it.isNaN() }?.roundToInt() ?: return bad
                if (l !in 1..10) return Cmd.Bad("ความแรงลมต้องอยู่ระหว่าง 1–10")
                Cmd.HvacFan(l)
            }
            "hvac_switch" -> {
                val action = when (text("what")) {
                    "ac" -> GestureActions.Action.AC_TOGGLE; "auto" -> GestureActions.Action.AUTO_TOGGLE; "recirculation" -> GestureActions.Action.RECIRC_TOGGLE
                    else -> return bad
                }
                Cmd.HvacSwitch(action, if (on() ?: return bad) 1 else 2)
            }
            "camera_360" -> Cmd.Camera
            "navigate" -> (text("destination") ?: return bad).let { Cmd.Navigate(it.takeIf { d -> d.lowercase() !in HOME }, a.optBoolean("avoid_tolls")) }
            "place_pick" -> if (a.has("number")) Cmd.PlacePick(a.optInt("number", 0)) else bad
            "find_charger" -> Cmd.Charger(EvFilter.fromName(text("type")?.uppercase()), a.opt("navigate") == true, text("near"))
            "charger_availability" -> Cmd.ChargerAvail
            "charger_pick" -> if (a.has("number")) Cmd.ChargerPick(a.optInt("number", 0)) else bad
            "car_status" -> text("what")?.takeIf { it in STATUS }?.let { Cmd.Status(it) } ?: bad
            "open_app" -> text("name")?.let { Cmd.OpenApp(it) } ?: bad
            "map_search" -> Cmd.MapSearch(text("query") ?: return bad)
            "youtube_search" -> Cmd.YouTube(text("query") ?: return bad, a.optBoolean("channel"), !a.optBoolean("channel") && a.optBoolean("play"))
            "youtube_pick" -> if (a.has("number")) Cmd.YouTubePick(a.optInt("number", 0)) else bad
            "split_apps" -> Cmd.SplitApps(text("left") ?: return bad, text("right") ?: return bad)
            "close_app" -> text("name")?.let { Cmd.CloseApp(it) } ?: bad
            "media" -> text("action")?.takeIf { it in MEDIA }?.let { Cmd.Media(it) } ?: bad
            "gauge_map" -> Cmd.GaugeMap(on() ?: return bad)
            "ev_on_gauge" -> Cmd.EvOnGauge(on() ?: return bad)
            "dms_off" -> Cmd.DmsOff
            "trip_plan" -> (text("destination") ?: return bad).let { Cmd.Trip(it.takeIf { d -> d.lowercase() !in HOME }) }
            "distance_left" -> Cmd.DistanceLeft(text("destination"))
            "trip_stops" -> Cmd.TripStops
            "trip_go" -> {
                val stop = a.opt("stop") as? Boolean ?: return bad
                val num = if (a.has("number") && !a.isNull("number")) a.optInt("number", 0).takeIf { it >= 1 } ?: return bad else null
                Cmd.TripGo(stop, a.optBoolean("avoid_tolls"), num)
            }
            else -> Cmd.Bad("unknown function $name")
        }
    }

    /** Package whose label is [name] (exact, then contains either way, then the package name). [apps] = (package, label). */
    fun matchApp(apps: List<Pair<String, String>>, name: String): String? {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return null
        fun l(a: Pair<String, String>) = a.second.trim().lowercase()
        return (apps.firstOrNull { l(it) == n } ?: apps.firstOrNull { n in l(it) } ?: apps.firstOrNull { l(it).isNotEmpty() && l(it) in n }
            ?: apps.firstOrNull { n.replace(" ", "") in it.first.lowercase() })?.first
    }

    /** find_charger row; [free]/[total] null = no live connector data for that station. */
    data class ChargerHit(val s: EvStation, val free: Int? = null, val total: Int? = null)

    /** Stations with a free connector first, then by distance. */
    fun rankChargers(l: List<ChargerHit>): List<ChargerHit> = l.sortedWith(compareBy({ if ((it.free ?: 0) > 0) 0 else 1 }, { it.s.distKm }))

    /** District + province: drop the postcode / country, keep the last 3 space- or comma-separated parts. */
    internal fun shortAddr(a: String): String {
        val p = a.replace(Regex("(ประเทศไทย|Thailand)\\s*$", RegexOption.IGNORE_CASE), "").trim().replace(Regex("\\s*\\b\\d{5}\\s*$"), "")
            .split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        return p.takeLast(3).joinToString(" ")
    }

    fun chargersLine(l: List<ChargerHit>): String = l.mapIndexed { i, x ->
        "${i + 1}) ${x.s.name} ${EvStations.formatDist(x.s.distKm)} ${if (x.s.dc) "DC" else "AC"} ${EvStations.formatKw(x.s.maxKw)}" +
            (x.free?.let { " ว่าง $it/${x.total} หัว" } ?: "") + shortAddr(x.s.address).let { if (it.isEmpty()) "" else " · $it" }
    }.joinToString(" ") + " ให้บอกผู้ใช้ทุกที่ แล้วถามว่าจะไปอันไหน แล้วเรียก charger_pick"

    // ---- Runtime: main thread; [done] gets one Thai line (the resulting state, or why nothing happened), main thread ----

    private val h by lazy { Handler(Looper.getMainLooper()) }
    private const val STEP_GAP_MS = 900L // HvacControl stays busy until its 300 ms read-back returns
    private var lastStation: EvStation? = null

    fun run(ctx: Context, cmd: Cmd, done: (String) -> Unit) {
        val c = ctx.applicationContext
        when (cmd) {
            is Cmd.Bad -> done(cmd.error)
            is Cmd.HvacStep -> steps(c, cmd.action, cmd.steps, 0, done)
            is Cmd.HvacTemp -> {
                if (Telemetry.power != 2) return done(HvacControl.hudStatus("not READY"))
                val who = if (cmd.driver) "คนขับ" else "ผู้โดยสาร"
                CarInfoBus.get(c, HvacControl.MODULE, if (cmd.driver) HvacControl.CMD_TEMP_DRV_READ else HvacControl.CMD_TEMP_PASS_READ) { v, msg ->
                    val cur = v?.firstOrNull()?.takeIf { HvacControl.readOk(msg) && it in 0..16 }
                    val up = cur != null && cmd.raw > cur
                    when {
                        cur == null -> done("แอร์: อ่านอุณหภูมิไม่ได้")
                        cur == cmd.raw -> done("$who ${cur + 15}°C อยู่แล้ว")
                        // owner 2026-11-25: one write of the target, not one degree a second
                        else -> HvacControl.run(c, if (cmd.driver) (if (up) GestureActions.Action.TEMP_DRV_UP else GestureActions.Action.TEMP_DRV_DOWN)
                            else (if (up) GestureActions.Action.TEMP_PASS_UP else GestureActions.Action.TEMP_PASS_DOWN), to = cmd.raw, onHud = { done(it.text) })
                    }
                }
            }
            is Cmd.HvacFan -> {
                if (Telemetry.power != 2) return done(HvacControl.hudStatus("not READY"))
                CarInfoBus.get(c, HvacControl.MODULE, HvacControl.CMD_FAN_READ) { v, msg ->
                    val cur = v?.firstOrNull()?.takeIf { HvacControl.readOk(msg) && it in 0..10 }
                    when {
                        cur == null -> done("แอร์: อ่านระดับพัดลมไม่ได้")
                        cur == cmd.level -> done("พัดลม ${cur} / 10 อยู่แล้ว")
                        else -> HvacControl.run(c, if (cmd.level > cur) GestureActions.Action.FAN_UP else GestureActions.Action.FAN_DOWN, to = cmd.level, onHud = { done(it.text) })
                    }
                }
            }
            is Cmd.HvacSwitch -> HvacControl.run(c, cmd.action, want = cmd.want, onHud = { done(it.text) })
            Cmd.Camera -> CarInfoBus.avmPress(c) { r -> done(if (r.startsWith("sent ")) "กดปุ่มกล้อง 360 แล้ว" else "กล้อง 360 ไม่สำเร็จ: $r") }
            is Cmd.Trip -> Thread { val r = try { tripPlan(c, cmd.dest) } catch (t: Throwable) { "วางแผนไม่ได้: ${t.javaClass.simpleName}" }; h.post { done(r) } }.start()
            is Cmd.DistanceLeft -> distanceLeft(c, cmd.dest, done)
            Cmd.TripStops -> {
                val t = lastTrip?.takeIf { System.currentTimeMillis() - it.at < 12 * 3600_000L } ?: return done("ยังไม่มีแผนการเดินทาง ให้ถามเส้นทางก่อน")
                val choices = TripPlan.pickStops(t.along, t.soc, t.avg, t.legs.firstOrNull()?.stop)
                t.choices = choices
                done(TripPlan.stopsLine(choices))
            }
            is Cmd.TripGo -> {
                val t = lastTrip?.takeIf { System.currentTimeMillis() - it.at < 12 * 3600_000L } ?: return done("ยังไม่มีแผนการเดินทาง ให้ถามเส้นทางก่อน")
                TripResume.onTripGo(c, cmd.stop)
                if (!cmd.stop) TripResume.onGoTo(c, t.lat, t.lon)
                // number: a trip_stops pick when that list exists, else the stop number (จุดที่ N) from trip_plan
                val sa = if (cmd.stop && cmd.number != null) (t.choices.ifEmpty { t.legs.map { it.stop } }).getOrNull(cmd.number - 1)
                    else t.legs.firstOrNull()?.stop
                val s = sa?.dc
                val g = t.hit
                when {
                    cmd.stop && cmd.number != null && s == null -> done("ไม่มีสถานีที่ ${cmd.number}")
                    cmd.stop && s != null -> {
                        EvStations.log(c, linkedMapOf("nav" to s.name, "lat" to s.lat, "lon" to s.lon, "by" to "trip"))
                        if (sa != null && t.lenM > sa.atM) TripResume.save(c, TripResume.Pending(t.name, t.lat, t.lon, t.saved, t.home, t.hit?.id,
                            t.hit?.addr.orEmpty(), s.lat, s.lon, t.lenM - sa.atM, t.avg, System.currentTimeMillis()))
                        done(nav(c, "%.6f,%.6f".format(Locale.US, s.lat, s.lon), s.name, cmd.noTolls) { RouteLine.setDest(c, s.lat, s.lon, "ev", cmd.noTolls) })
                    }
                    t.saved -> done(nav(c, "%.6f,%.6f".format(Locale.US, t.lat, t.lon), t.name, cmd.noTolls) { RouteLine.setDest(c, t.lat, t.lon, if (t.home) "home" else "voice", cmd.noTolls) })
                    g != null -> done(google(c, g, cmd.noTolls))
                    else -> navByName(c, t.name, cmd.noTolls, done) // a TomTom point is never sent to Maps
                }
            }
            is Cmd.Navigate -> {
                val to = cmd.to
                if (to == null) {
                    val home = Prefs.home(c) ?: return done(tr("Cannot navigate: set the home location in C5 App first", "ยังไม่ได้ตั้งตำแหน่งบ้านใน C5 App"))
                    done(nav(c, home, tr("Home", "บ้าน"), cmd.noTolls) { RouteLine.setDest(c, home, "home", cmd.noTolls) })
                } else {
                    // The list was just read out: this name is the answer to "which one?", so it is matched to the list, never geocoded (car 2026-12-05: a misheard name -> another province)
                    val asked = lastPlaces.takeIf { System.currentTimeMillis() - placesAskAt < PLACE_ASK_MS }
                    val k = asked?.let { pendingPick(to, it.map { g -> g.name }) } ?: PICK_PASS
                    val p = if (k >= 0) null else RouteLine.pinFor(Prefs.places(c), to) // equality only: "หมู่บ้าน X" never hits "บ้าน" (plan 116)
                    when {
                        asked != null && k >= 0 -> done(google(c, asked[k], cmd.noTolls || lastPlacesNoTolls))
                        p != null -> done(nav(c, "${p.lat},${p.lon}", p.label, cmd.noTolls) { RouteLine.setDest(c, p.lat, p.lon, "voice", cmd.noTolls) })
                        // shortcut: a really new destination is also refused until PLACE_ASK_MS after the last question (a number, home or a saved place gets out), a "new place" intent needs its own tool argument
                        asked != null && k == PICK_ASK -> { placesAskAt = System.currentTimeMillis(); done("ยังไม่ได้นำทาง ได้ยินว่า \"$to\" ซึ่งไม่ตรงกับที่ไหนในรายการ ให้ถามผู้ใช้อีกครั้งว่าไปหมายเลข 1 ถึง ${asked.size} ห้ามเดา") } // every refusal restarts the wait, or the third mis-heard answer is geocoded
                        else -> { placesAskAt = 0; navByName(c, to, cmd.noTolls, done) }
                    }
                }
            }
            is Cmd.PlacePick -> {
                val l = lastPlaces.takeIf { System.currentTimeMillis() - lastPlacesAt < PLACE_PICK_MS && it.isNotEmpty() }
                    ?: return done("ยังไม่มีรายการสถานที่ ให้บอกชื่อที่จะไปก่อน")
                val g = l.getOrNull(cmd.number - 1) ?: return done("รายการมีแค่หมายเลข 1 ถึง ${l.size} ให้ถามผู้ใช้อีกครั้งว่าไปหมายเลขไหน ห้ามเดา")
                done(google(c, g, lastPlacesNoTolls))
            }
            is Cmd.Charger -> if (cmd.near != null) chargersNear(c, cmd, done) else withStations(c) { err ->
                if (err != null) return@withStations done(err)
                val top = EvStations.nearest(EvStations.filterStations(EvStations.snapshot.stations, cmd.filter), EvStations.liveLat, EvStations.liveLon, 5)
                if (top.isEmpty()) { evTempOff.run(); return@withStations done(EvStations.emptyFilterText(cmd.filter) ?: "ไม่มีสถานีชาร์จใกล้ๆ") }
                Thread {
                    val hits = withLiveAvail(top)
                    h.post {
                        lastChargers = hits; lastChargersAt = System.currentTimeMillis(); lastStation = hits[0].s
                        done(if (cmd.navigate) goCharger(c, hits[0].s) else chargersLine(hits))
                    }
                }.start()
            }
            is Cmd.ChargerPick -> {
                val s = lastChargers.takeIf { System.currentTimeMillis() - lastChargersAt < PLACE_PICK_MS }?.getOrNull(cmd.number - 1)?.s
                    ?: return done("ยังไม่มีรายการสถานีชาร์จ ให้ถามหาที่ชาร์จก่อน")
                lastStation = s
                done(goCharger(c, s))
            }
            Cmd.ChargerAvail -> {
                val s = lastStation ?: EvStations.nearest(EvStations.snapshot.stations, EvStations.liveLat, EvStations.liveLon, 1).firstOrNull()
                    ?: return done("ยังไม่มีรายการสถานีชาร์จ")
                fun line() = EvStations.availFor(c, s.avail)
                if ("กำลังเช็ก" !in line()) return done("${s.name}: ${line()}")
                var fin = false
                var l: (() -> Unit)? = null
                fun finish(force: Boolean) { // the answer arrives through the EV listener; give up after 12 s
                    if (fin || (!force && "กำลังเช็ก" in line())) return
                    fin = true; EvStations.listeners.remove(l); done("${s.name}: ${line()}")
                }
                l = { h.post { finish(false) } }
                EvStations.listeners.add(l); h.postDelayed({ finish(true) }, 12_000)
            }
            is Cmd.Status -> when (cmd.what) {
                "battery" -> CarInfoBus.get(c, 327682, 44) { v, _ -> // ID_DISPLAY_SOC, the read TripRecorder watches
                    done(v?.let(TripStore::socPct)?.let { "แบตเตอรี่ ${it.roundToInt()}%" } ?: "อ่านแบตเตอรี่ไม่ได้")
                }
                "last_trip" -> done(TripRecorder.trips(c).firstOrNull()?.let { t ->
                    "ทริปล่าสุด ${f1(t.km)} กม." + (t.kwh?.let { " ใช้ไฟ ${f1(it)} kWh" } ?: " ไม่มีข้อมูลไฟ") +
                        (t.cost?.let { " ${it.roundToInt()} บาท" } ?: if (t.kwh != null) " ยังไม่ได้ตั้งค่าไฟ" else "")
                } ?: "ยังไม่มีทริป")
                "battery_12v" -> done(Telemetry.v12?.let { "แบต 12 โวลต์ $it โวลต์" } ?: "ยังไม่มีค่าแบต 12 โวลต์")
                "outside_temp" -> done(Telemetry.outText() ?: "ยังไม่มีค่าอุณหภูมิข้างนอก")
                "cabin_temp" -> done(Telemetry.cabinText() ?: "ยังไม่มีค่าอุณหภูมิในรถ")
                "dms" -> done(when (Ui.dmsSide(DmsAuto.status)) { true -> "DMS เปิดอยู่"; false -> "DMS ปิดอยู่"; null -> "ไม่ทราบสถานะ DMS (${DmsAuto.status})" })
                else -> done(WifiWatch.last.let { w -> when {
                    w == null -> "ไม่ทราบสถานะ Wi-Fi"
                    !w.first -> "Wi-Fi ปิดอยู่"
                    w.second == null -> "Wi-Fi ไม่ได้เชื่อมต่อ"
                    else -> "ต่อ Wi-Fi ${w.second!!.ifEmpty { "(ไม่ทราบชื่อ)" }}"
                } })
            }
            is Cmd.OpenApp -> app(c, cmd.name, done) { pkg, label -> done(if (Freeform.full(c, pkg).endsWith(" ok")) "เปิด $label แล้ว" else "เปิด $label ไม่สำเร็จ") }
            is Cmd.MapSearch -> done(maps(c, "geo:0,0?q=${Uri.encode(cmd.query)}", "ค้นหา ${cmd.query} ในแผนที่แล้ว") {})
            is Cmd.YouTube -> if (cmd.channel) done(youtube(c, cmd)) else ytResults(cmd.query) { hits ->
                if (hits.isNotEmpty()) lastHits = hits
                when {
                    cmd.play && hits.isNotEmpty() -> done(playVideo(c, hits[0]) ?: youtube(c, cmd))
                    hits.isEmpty() -> done(youtube(c, cmd))
                    else -> done(youtube(c, cmd).let { line -> if (!line.startsWith("ค้นหา")) line else readOut(cmd.query, hits) })
                }
            }
            is Cmd.YouTubePick -> {
                val hit = lastHits.getOrNull(cmd.number - 1) ?: return done(if (lastHits.isEmpty()) "ยังไม่มีรายการ ให้ค้นหาเพลงก่อน" else "ไม่มีอันที่ ${cmd.number} มีแค่ ${lastHits.size} อัน")
                done(playVideo(c, hit) ?: "เปิดคลิปไม่สำเร็จ")
            }

            is Cmd.SplitApps -> app(c, cmd.left, done) { l, _ -> app(c, cmd.right, done) { r, _ -> done(Freeform.launchSplit(c, l, r)) } }
            is Cmd.CloseApp -> app(c, cmd.name, done) { pkg, label ->
                // same limits as the ปิดแอป list: never OJApp, the launcher or a system app
                val system = try { c.packageManager.getApplicationInfo(pkg, 0).uid < android.os.Process.FIRST_APPLICATION_UID } catch (_: Throwable) { true }
                if (system || pkg == c.packageName || pkg == LauncherTap.LAUNCHER) done("ปิด $label ไม่ได้ (แอปของระบบ)") else AppCloser.close(c, pkg, label, done)
            }
            is Cmd.Media -> {
                val mc = try {
                    c.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(c, NotifProbeService::class.java)).firstOrNull()
                } catch (_: Throwable) { null } // notification access off
                val t = mc?.transportControls ?: return done(tr("No music or video is open", "ไม่มีเพลงหรือวิดีโอที่เปิดอยู่"))
                when (cmd.action) { "play" -> t.play(); "pause" -> t.pause(); "next" -> t.skipToNext(); else -> t.skipToPrevious() }
                done(when (cmd.action) { "play" -> tr("Playback resumed", "เล่นต่อแล้ว"); "pause" -> tr("Playback paused", "หยุดเพลงแล้ว"); "next" -> tr("Next track", "เพลงถัดไป"); else -> tr("Previous track", "เพลงก่อนหน้า") })
            }
            is Cmd.GaugeMap -> {
                if (cmd.on && c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                    return done(tr("Allow location on the C5 App page first", "ต้องเปิดสิทธิ์ตำแหน่งในหน้า C5 App ก่อน"))
                if (cmd.on) Prefs.setGaugeMap(c, true)
                Prefs.setGaugeMapAlways(c, cmd.on); NavBridge.poke()
                done(if (cmd.on) tr("Cluster map on", "เปิดแผนที่หน้าปัดแล้ว") else tr("Cluster map off (still shows while navigating)", "ปิดแผนที่หน้าปัดแล้ว (ยังขึ้นตอนนำทาง)"))
            }
            is Cmd.EvOnGauge -> {
                h.removeCallbacks(evTempOff); evTempCtx = null // the user's own choice now
                setEv(c, cmd.on)
                done(if (cmd.on) "เปิดสถานีชาร์จบนหน้าปัดแล้ว" else "ปิดสถานีชาร์จบนหน้าปัดแล้ว")
            }
            Cmd.DmsOff -> CarInfoBus.set(c, CarInfoBus.DMS_MODULE, CarInfoBus.DMS_CMD, intArrayOf(CarInfoBus.DMS_OFF)) { r ->
                DmsAuto.log(c, r); done(if (r.startsWith("sent ")) tr("DMS off command sent", "สั่งปิด DMS แล้ว") else tr("Turning DMS off failed: $r", "ปิด DMS ไม่สำเร็จ: $r"))
            }
        }
    }

    private fun f1(v: Double) = "%.1f".format(Locale.US, v)

    /** Plan 076 / 081: the last trip_plan, for trip_stops and trip_go (kept across sessions, 12 h). [saved] = home or a saved place (exact point);
     *  [hit] = a Google place; neither = Maps searches [name]. */
    private class Trip(val name: String, val lat: Double, val lon: Double, val saved: Boolean, val home: Boolean,
                       val hit: RouteLine.GeoHit?, val legs: List<TripPlan.Leg>, val at: Long,
                       val along: List<TripPlan.Along>, val soc: Double?, val avg: Double, val lenM: Double,
                       @Volatile var choices: List<TripPlan.Along> = emptyList())
    @Volatile private var lastTrip: Trip? = null

    /** [TripResume]: the plan kept on disk becomes [lastTrip] again, so trip_go stop=false ("ไปต่อ") goes to its destination. */
    internal fun restoreTrip(p: TripResume.Pending) {
        lastTrip = Trip(p.name, p.lat, p.lon, p.saved, p.home, p.placeId?.let { RouteLine.GeoHit(p.name, p.lat, p.lon, "google", 0, it, p.addr) },
            emptyList(), System.currentTimeMillis(), emptyList(), null, p.avg, p.restM)
    }

    private class Pt(val name: String, val lat: Double, val lon: Double, val hit: RouteLine.GeoHit?)

    /** Blocking (Worker calls): [dest] null = home. Second = the Thai error line when the point is unknown. */
    private fun resolve(c: Context, dest: String?, from: DoubleArray): Pair<Pt?, String?> {
        fun ll(v: Double) = "%.5f".format(Locale.US, v)
        if (dest == null) {
            val h = Prefs.home(c)?.split(",")?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 2 } ?: return null to "ยังไม่ได้ตั้งตำแหน่งบ้านใน C5 App"
            return Pt("บ้าน", h[0], h[1], null) to null
        }
        val p = RouteLine.pinFor(Prefs.places(c), dest)
        if (p != null) return Pt(p.label, p.lat, p.lon, null) to null
        val (body, err) = RouteLine.workerGet("/geocode", "q=${java.net.URLEncoder.encode(dest, "UTF-8")}&near=${ll(from[0])},${ll(from[1])}")
        val g = body?.let(RouteLine::parseGeoHits)?.firstOrNull() ?: return null to "หา $dest ไม่เจอ${err?.let { " ($it)" } ?: ""}"
        return Pt(g.name.ifEmpty { dest }, g.lat, g.lon, g.takeIf { it.kind == "google" && it.id.isNotEmpty() }) to null
    }

    /** Blocking (Worker calls): the Thai line for trip_plan. */
    private fun tripPlan(c: Context, dest: String?): String {
        val from = RouteLine.lastFix ?: EvStations.liveLat?.let { la -> EvStations.liveLon?.let { doubleArrayOf(la, it) } } ?: return "ยังไม่รู้ตำแหน่งรถ"
        val (pt, err) = resolve(c, dest, from)
        pt ?: return err!!
        val saved = pt.hit == null && (dest == null || Prefs.places(c).any { RouteLine.norm(pt.name) in it.names })
        TripResume.onNewPlan(c)
        return tripPlanTo(c, pt.name, pt.lat, pt.lon, saved, dest == null, pt.hit, roundTrip = true)
    }

    /** Home leg Worker call: 2 s to connect + 2 s to read, so it never adds more than ~4 s; a slow answer drops the home line. */
    const val HOME_CONNECT_MS = 2_000
    const val HOME_READ_MS = 2_000
    @Volatile private var homeCache: Pair<String, Int>? = null // destination>home key -> route metres: asking again on the trip costs no call

    /** Cache key: points rounded to ~10 m, so the same destination asked again (or a re-resolved pin) hits. */
    internal fun homeKey(lat: Double, lon: Double, home: DoubleArray) = "%.4f,%.4f>%.4f,%.4f".format(Locale.US, lat, lon, home[0], home[1])
    internal fun cachedHome(cache: Pair<String, Int>?, key: String): Int? = cache?.takeIf { it.first == key }?.second

    private fun homePoint(c: Context) = Prefs.home(c)?.split(",")?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 2 }?.toDoubleArray()

    /** Blocking: (route metres from the point to Home, error). One Worker /route, cached; (null, null) without Home or within 500 m of it. */
    private fun homeM(c: Context, lat: Double, lon: Double): Pair<Int?, String?> {
        val h = homePoint(c) ?: return null to null
        if (RouteLine.dist(lat, lon, h[0], h[1]) < 500) return null to null
        val key = homeKey(lat, lon, h)
        cachedHome(homeCache, key)?.let { return it to null }
        fun ll(v: Double) = "%.5f".format(Locale.US, v)
        val (body, err) = RouteLine.workerGet("/route", "from=${ll(lat)},${ll(lon)}&to=${ll(h[0])},${ll(h[1])}", HOME_CONNECT_MS, HOME_READ_MS)
        val m = body?.let(RouteLine::parse)?.len?.roundToInt() ?: return null to (err ?: "no_route")
        homeCache = key to m
        return m to null
    }

    /** [homeM] on its own thread; the socket timeouts do not cover DNS, so the wait itself is capped too. */
    private fun startHome(c: Context, lat: Double, lon: Double) = android.os.SystemClock.elapsedRealtime() to
        java.util.concurrent.CompletableFuture.supplyAsync { runCatching { homeM(c, lat, lon) }.getOrElse { null to it.javaClass.simpleName } }

    /** Waits at most [HOME_CONNECT_MS] + [HOME_READ_MS] from the start; a dropped home leg logs `roundtrip_miss`. */
    private fun awaitHome(c: Context, started: Pair<Long, java.util.concurrent.CompletableFuture<Pair<Int?, String?>>>): Int? {
        val (t0, f) = started
        val left = HOME_CONNECT_MS + HOME_READ_MS - (android.os.SystemClock.elapsedRealtime() - t0)
        val (m, err) = try { f.get(left.coerceAtLeast(0), java.util.concurrent.TimeUnit.MILLISECONDS) }
            catch (t: Throwable) { null to (if (t is java.util.concurrent.TimeoutException) "timeout" else t.javaClass.simpleName) }
        if (m == null && err != null)
            ProbeLog.post(c, "voice", linkedMapOf("what" to "roundtrip_miss", "err" to err, "ms" to android.os.SystemClock.elapsedRealtime() - t0))
        return m
    }

    /** Blocking, at most ~4 s: " ขับกลับบ้านต่อ…" for the point, or "" (no Home, home itself, no arrival %, no route in time). */
    private fun roundTrip(c: Context, lat: Double, lon: Double, destM: Int, destPct: Double?, avg: Double?): String {
        if (destPct == null || avg == null || !roundTripOk(homePoint(c), lat, lon, destPct, avg)) return ""
        return homeLeg(c, destM, awaitHome(c, startHome(c, lat, lon)), destPct, avg)
    }

    private fun homeLeg(c: Context, destM: Int, homeM: Int?, destPct: Double, avg: Double): String {
        homeM ?: return ""
        val homePct = TripStore.arrivalPct(destPct, homeM, avg) ?: return ""
        ProbeLog.post(c, "voice", linkedMapOf("what" to "roundtrip", "destM" to destM, "homeM" to homeM, "destPct" to destPct.roundToInt(), "homePct" to homePct.roundToInt()))
        return " " + TripPlan.homeLine(homePct, homeM.toDouble(), avg)
    }

    /** Round trip only with a Home point, a destination 500 m or more from it, and a usable arrival % and average. */
    internal fun roundTripOk(home: DoubleArray?, lat: Double, lon: Double, destPct: Double?, avg: Double?) =
        home != null && destPct != null && destPct >= 0 && avg != null && RouteLine.dist(lat, lon, home[0], home[1]) >= 500

    /** Skip-the-stop shadow mode: logged only, never spoken. */
    private fun scenario(c: Context, soc: Double, route: RouteLine.Route) {
        val factor = TripEnergy.learn(TripRecorder.trips(c)) // the cache is empty until a trip runs
        val sc = TripPlan.scenario(soc, route.len, route.limits.maxOfOrNull { it.kmh }, factor)
        ProbeLog.post(c, "plan", linkedMapOf("what" to "scenario", "band" to sc.band, "coverage" to sc.coverageKm.roundToInt(),
            "lenM" to route.len.roundToInt(), "soc" to soc.roundToInt(), "predicted" to sc.predicted?.roundToInt(), "reserve" to sc.reserve.roundToInt(),
            "skip_ok" to sc.predicted?.let { sc.skipOk }, "factor" to factor?.value))
    }

    /** Plan 090: km / time / battery left, never starts Maps. */
    private fun distanceLeft(c: Context, dest: String?, done: (String) -> Unit) {
        val home = dest != null && dest.lowercase() in HOME
        val snap = NavState.current
        val maps = if (snap.active) TurnText.parseSub(snap.sub) else null
        // "home" while Maps navigates elsewhere: Maps' numbers only when its remaining km fit a trip home (shortcut: straight-line plausibility, not the real target)
        val toHome = home && maps != null && run {
            val hp = Prefs.home(c)?.split(",")?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 2 } ?: return@run false
            val from = RouteLine.lastFix ?: EvStations.liveLat?.let { la -> EvStations.liveLon?.let { doubleArrayOf(la, it) } } ?: return@run true
            headingHome(maps.second, RouteLine.dist(from[0], from[1], hp[0], hp[1]))
        }
        if (maps != null && (dest == null || toHome)) {
            val pct = TripStore.arrivalPct(TripRecorder.socNow, maps.second, TripRecorder.planAvg)?.roundToInt()
            val eta = TurnText.tripLine(snap.sub)?.substringAfter(" · ", "")?.ifEmpty { null }
            ProbeLog.post(c, "voice", linkedMapOf("what" to "distance", "src" to "maps", "remain" to maps.second, "sec" to maps.first, "pct" to pct))
            val line = distanceLine(null, maps.second, maps.first.takeIf { it > 0 }, eta, pct)
            // OJApp's point must fit Maps' remaining km, so a stale destination never gives a confident wrong home leg
            val car = RouteLine.lastFix ?: EvStations.liveLat?.let { la -> EvStations.liveLon?.let { doubleArrayOf(la, it) } }
            val to = RouteLine.destPoint?.takeIf { car != null && headingHome(maps.second, RouteLine.dist(car[0], car[1], it[0], it[1])) }
            if (toHome || to == null || pct == null) return done(line)
            Thread {
                val more = runCatching { roundTrip(c, to[0], to[1], maps.second, pct.toDouble(), TripRecorder.planAvg) }.getOrDefault("")
                h.post { done(line + more) }
            }.start()
            return
        }
        if (dest == null) return done("ตอนนี้ไม่ได้นำทางอยู่ ถามว่าไปที่ไหนได้ค่ะ")
        Thread {
            val r = try {
                val from = RouteLine.lastFix ?: EvStations.liveLat?.let { la -> EvStations.liveLon?.let { doubleArrayOf(la, it) } }
                if (from == null) "ยังไม่รู้ตำแหน่งรถ" else {
                    val (pt, err) = resolve(c, if (home) null else dest, from)
                    if (pt == null) err!! else {
                        fun ll(v: Double) = "%.5f".format(Locale.US, v)
                        val (body, e) = RouteLine.workerGet("/route", "from=${ll(from[0])},${ll(from[1])}&to=${ll(pt.lat)},${ll(pt.lon)}")
                        val route = body?.let(RouteLine::parse)
                        if (route == null) "หาเส้นทางไม่ได้: ${e ?: "ไม่มีเส้นทาง"}" else {
                            val sec = try { JSONObject(body).optInt("sec") } catch (_: Throwable) { 0 }
                            val len = route.len.roundToInt()
                            val pct = TripStore.arrivalPct(TripRecorder.socNow, len, TripRecorder.planAvg)?.roundToInt()
                            val eta = if (sec > 0) java.text.SimpleDateFormat("H:mm", Locale.US).format(java.util.Date(System.currentTimeMillis() + sec * 1000L)) else null
                            ProbeLog.post(c, "voice", linkedMapOf("what" to "distance", "src" to "route", "remain" to len, "sec" to sec, "pct" to pct))
                            distanceLine(pt.name, len, sec.takeIf { it > 0 }, eta, pct) +
                                if (home) "" else runCatching { roundTrip(c, pt.lat, pt.lon, len, pct?.toDouble(), TripRecorder.planAvg) }.getOrDefault("")
                        }
                    }
                }
            } catch (t: Throwable) { "ถามระยะทางไม่ได้: ${t.javaClass.simpleName}" }
            h.post { done(r) }
        }.start()
    }

    /** Plan 090: Maps' remaining metres are plausible for a trip home, given the straight-line metres to home. */
    internal fun headingHome(remainM: Int, crowM: Double) = remainM >= crowM * 0.9 - 300 && remainM <= crowM * 2.5 + 1000

    /** Plan 090: the spoken line; null parts are left out. */
    internal fun distanceLine(destName: String?, remainM: Int, sec: Int?, eta: String?, arrivePct: Int?): String {
        val km = when {
            remainM < 1000 -> "$remainM ม."
            remainM < 10_000 -> "${f1(remainM / 1000.0)} กม."
            else -> "${(remainM / 1000.0).roundToInt()} กม."
        }
        val m = sec?.let { (it + 30) / 60 }
        return listOfNotNull(destName?.let { "ไป $it" }, "อีก $km",
            m?.let { "ประมาณ " + if (it >= 60) "${it / 60} ชม. ${it % 60} นาที" else "$it นาที" },
            eta?.let { "ถึงราว $it" }, arrivePct?.let { if (it < 0) "แบตไม่พอถึง" else "ถึงแล้วแบตเหลือราว $it%" }).joinToString(" ")
    }

    /** Blocking: route to a known point, stations along it, the plan; stores [lastTrip] (also used by LowBattAlert, plan 077). */
    internal fun tripPlanTo(c: Context, name: String, lat: Double, lon: Double, saved: Boolean, home: Boolean, hit: RouteLine.GeoHit?, roundTrip: Boolean = false): String {
        val from = RouteLine.lastFix ?: EvStations.liveLat?.let { la -> EvStations.liveLon?.let { doubleArrayOf(la, it) } } ?: return "ยังไม่รู้ตำแหน่งรถ"
        fun ll(v: Double) = "%.5f".format(Locale.US, v)
        // the home leg needs only the destination: it runs beside the plan's own calls, so it adds no wait
        val homeF = if (roundTrip && !home) startHome(c, lat, lon) else null
        val (body, err) = RouteLine.workerGet("/route", "from=${ll(from[0])},${ll(from[1])}&to=${ll(lat)},${ll(lon)}")
        val route = body?.let(RouteLine::parse) ?: return "วางแผนไม่ได้: ${err ?: "ไม่มีเส้นทาง"}"
        val sec = try { JSONObject(body).optInt("sec") } catch (_: Throwable) { 0 }
        val ptsJson = "{\"pts\":${RouteLine.toJs((0 until route.size).map { doubleArrayOf(route.lat[it], route.lon[it]) })}}"
        val (gBody, gErr) = RouteLine.workerPost("/ev/along", ptsJson, 8_000)
        val google = gBody?.let(TripPlan::parseGoogle).orEmpty()
        val along = TripPlan.dedupe(google)
        val soc = TripRecorder.socNow
        val avg = TripPlan.avgFor(TripRecorder.avgNow)
        val plan = soc?.let { fillAddr(c, TripPlan.planStops(it, avg, route.len, along)) }
        lastTrip = Trip(name, lat, lon, saved, home, hit, plan?.legs.orEmpty(), System.currentTimeMillis(), along, soc, avg, route.len)
        ProbeLog.post(c, "voice", linkedMapOf("what" to "trip", "dest" to name, "lenM" to route.len.roundToInt(), "sec" to sec, "soc" to soc, "avg" to avg,
            "arrive" to plan?.arrivePct?.roundToInt(), "reachable" to plan?.reachable,
            "legs" to plan?.legs?.map { linkedMapOf("name" to it.stop.dc.name, "atM" to it.stop.atM.roundToInt(), "pct" to it.pctAtStop.roundToInt(), "to" to it.chargeTo, "prov" to it.stop.dc.prov) },
            "n" to along.size, "g" to google.size, "gerr" to (if (gBody == null) gErr ?: "error" else null)))
        // No KML fallback any more: a failed station lookup must not read as "no chargers on the way".
        val noList = if (gBody == null) " โหลดรายชื่อสถานีชาร์จไม่ได้ จุดแวะชาร์จที่บอกอาจไม่ครบ" else ""
        if (soc != null && plan != null && plan.legs.isNotEmpty()) runCatching { scenario(c, soc, route) }
        val homeLine = if (homeF != null && plan != null && plan.reachable && roundTripOk(homePoint(c), lat, lon, plan.arrivePct, avg)) runCatching {
            homeLeg(c, route.len.roundToInt(), awaitHome(c, homeF), plan.arrivePct, avg)
        }.getOrDefault("") else ""
        return TripPlan.speak(name, route.len, sec, System.currentTimeMillis(), soc, plan, along.size, java.util.TimeZone.getDefault(), homeLine) + noList
    }

    /** Plan 092: a stop without an address: ask TomTom `/ev` at the stop (station within 300 m), at most 4. Failures leave them empty. */
    private fun fillAddr(c: Context, m: TripPlan.Multi): TripPlan.Multi = m.copy(legs = m.legs.mapIndexed { i, l ->
        val d = l.stop.dc
        if (d.addr.isNotEmpty() || i >= 4) return@mapIndexed l
        try {
            fun ll(v: Double) = "%.5f".format(Locale.US, v)
            val body = RouteLine.workerGet("/ev", "lat=${ll(d.lat)}&lon=${ll(d.lon)}").first ?: return@mapIndexed l
            val st = EvStations.parseStations(body).filter { it.address.isNotBlank() && RouteLine.dist(d.lat, d.lon, it.lat, it.lon) <= 300.0 }
                .minByOrNull { RouteLine.dist(d.lat, d.lon, it.lat, it.lon) } ?: return@mapIndexed l
            val a = shortAddr(st.address)
            l.copy(stop = l.stop.copy(dc = d.copy(addr = a, prov = a.substringAfterLast(' '))))
        } catch (_: Throwable) { l }
    })

    /** One HvacControl step at a time; stops at a limit, on any refusal (not READY, defrost, error) or after [left] steps. */
    private fun steps(c: Context, action: GestureActions.Action, left: Int, retries: Int, done: (String) -> Unit) {
        HvacControl.run(c, action, onHud = { hud ->
            when {
                !VoiceAssistant.isRunning() -> done(hud.text) // session ended: no unspoken steps after it (review 2026-11-25)
                hud.text == HvacControl.hudStatus("busy") && retries < 3 -> h.postDelayed({ steps(c, action, left, retries + 1, done) }, 500)
                hud.level == null || left <= 1 || tr(" · max", "สุด") in hud.text || tr(" · min", "สุด") in hud.text -> done(hud.text)
                else -> h.postDelayed({ steps(c, action, left - 1, 0, done) }, STEP_GAP_MS)
            }
        })
    }

    private fun app(c: Context, name: String, done: (String) -> Unit, found: (String, String) -> Unit) {
        val apps = AutoLaunch.queryLaunchableApps(c, includeSelf = true)
        val pkg = matchApp(apps, name) ?: return done("ไม่พบแอป $name; แอปที่มี: ${apps.joinToString(", ") { it.second }.take(400)}")
        found(pkg, apps.first { it.first == pkg }.second)
    }

    private const val GEO_TIMEOUT_MS = 6_000L

    private fun youtubePkg(c: Context): String? { val pm = c.packageManager
        return YOUTUBE.firstOrNull { pm.getLaunchIntentForPackage(it) != null } ?: matchApp(AutoLaunch.queryLaunchableApps(c), "YouTube") }

    /** The search results in YouTube (no auto-play). Main thread; returns the Thai result line. */
    private fun youtube(c: Context, cmd: Cmd.YouTube): String {
        val pm = c.packageManager
        val pkg = youtubePkg(c) ?: return "ไม่พบแอป YouTube"
        // sp=EgIQAg%3D%3D is YouTube's "channels only" filter; ACTION_SEARCH when the patched app has no youtube.com filter
        val url = "https://www.youtube.com/results?search_query=${Uri.encode(cmd.query)}" + if (cmd.channel) "&sp=EgIQAg%3D%3D" else ""
        val intent = listOf(Intent(Intent.ACTION_VIEW, Uri.parse(url)), Intent(Intent.ACTION_SEARCH).putExtra("query", cmd.query))
            .map { it.setPackage(pkg) }.firstOrNull { it.resolveActivity(pm) != null }
        return when {
            intent == null -> { Freeform.full(c, pkg); "เปิด YouTube แล้ว แต่ค้นหาให้ไม่ได้ ต้องพิมพ์ค้นหาเอง" }
            Freeform.full(c, pkg, intent).endsWith(" ok") -> "ค้นหา ${cmd.query} ใน YouTube แล้ว"
            else -> "เปิด YouTube ไม่สำเร็จ"
        }
    }

    /** One video on YouTube's results page. */
    data class YtHit(val id: String, val title: String, val channel: String, val length: String)
    /** The list the last youtube_search read out, for youtube_pick (kept across sessions: "อันที่ 2" may come in a new one). */
    @Volatile private var lastHits: List<YtHit> = emptyList()
    private const val READ_OUT = 3

    /** Owner 2026-11-28: the car fetches YouTube's results page itself (no API key, desktop page: the mobile one has no data)
     *  and parses the videos; empty on no network / page change / 6 s. [done] on the main thread. */
    private fun ytResults(query: String, done: (List<YtHit>) -> Unit) {
        val once = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finish(r: List<YtHit>) { if (once.compareAndSet(false, true)) done(r) }
        h.postDelayed({ finish(emptyList()) }, GEO_TIMEOUT_MS)
        Thread {
            val hits = try {
                val conn = java.net.URL("https://www.youtube.com/results?search_query=${Uri.encode(query)}").openConnection() as java.net.HttpURLConnection
                try {
                    conn.connectTimeout = 5_000; conn.readTimeout = 5_000
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36")
                    conn.setRequestProperty("Accept-Language", "th-TH,th;q=0.9,en;q=0.8")
                    if (conn.responseCode == 200) parseYtResults(conn.inputStream.bufferedReader().use { it.readText() }) else emptyList()
                } finally { conn.disconnect() }
            } catch (_: Throwable) { emptyList() }
            h.post { finish(hits) }
        }.start()
    }

    /** Opens the video in YouTube full screen (plays at once); null when it could not. Main thread. */
    private fun playVideo(c: Context, hit: YtHit): String? {
        val pkg = youtubePkg(c) ?: return "ไม่พบแอป YouTube"
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=${hit.id}")).setPackage(pkg)
        return if (i.resolveActivity(c.packageManager) != null && Freeform.full(c, pkg, i).endsWith(" ok")) "เปิด ${short(hit.title)} แล้ว" else null
    }

    private fun short(t: String) = if (t.length > 60) t.take(59) + "…" else t

    /** The Thai result line Gemini speaks: the top [READ_OUT] titles, numbered, and the question. */
    fun readOut(query: String, hits: List<YtHit>): String =
        "ค้นหา $query ใน YouTube แล้ว เจอ " + hits.take(READ_OUT).mapIndexed { n, h ->
            "${n + 1}) ${short(h.title)}" + (if (h.channel.isEmpty()) "" else " ช่อง ${h.channel}") + (if (h.length.isEmpty()) "" else " ยาว ${h.length}")
        }.joinToString(" ") + " ให้ถามผู้ใช้ว่าจะเปิดอันไหน แล้วเรียก youtube_pick"

    /** Videos on a YouTube results page (desktop HTML, ytInitialData videoRenderer entries; shorts / ads / channels skipped), in page order. */
    fun parseYtResults(html: String, max: Int = 10): List<YtHit> {
        fun field(w: String, re: String) = Regex(re).find(w)?.groupValues?.get(1)?.let {
            try { JSONArray("[\"$it\"]").getString(0) } catch (_: Throwable) { it }
        } ?: ""
        val starts = Regex(""""videoRenderer":\{"videoId":"([A-Za-z0-9_-]{11})"""").findAll(html).toList()
        return starts.take(max).mapIndexed { i, m ->
            val w = html.substring(m.range.last, minOf(html.length, starts.getOrNull(i + 1)?.range?.first ?: (m.range.last + 8000)))
            YtHit(m.groupValues[1], field(w, """"title":\{"runs":\[\{"text":"((?:[^"\\]|\\.)*)""""),
                field(w, """"ownerText":\{"runs":\[\{"text":"((?:[^"\\]|\\.)*)""""),
                field(w, """"lengthText":\{[^}]*\}\},"simpleText":"([^"]*)""""))
        }.filter { it.title.isNotEmpty() }
    }

    /**
     * Plan 042: a Google Places hit from the Worker (6 s budget) -> Maps navigates to that exact place and the gauge line gets its point.
     * Plan 080: when 2+ Google hits share a name (chain branches), Gemini reads them out instead of starting Maps, and place_pick chooses one.
     * No Google hit / error / timeout -> Maps searches the spoken name, which drives the route-line guess (owner 2026-11-27: line
     * went to a saved place by km). A TomTom point is never sent to Maps (owner: what Maps navigates to must be exact).
     */
    @Volatile private var lastPlaces: List<RouteLine.GeoHit> = emptyList()
    @Volatile private var lastPlacesNoTolls = false
    @Volatile private var lastPlacesAt = 0L
    /** When the list was read out and no answer has come yet; a navigate inside [PLACE_ASK_MS] is that answer. */
    @Volatile private var placesAskAt = 0L
    @Volatile private var lastChargers: List<ChargerHit> = emptyList()
    @Volatile private var lastChargersAt = 0L
    private const val EV_TEMP_MS = 10 * 60_000L
    /** Set while find_charger has the station switch on only for its answer; off again after charger_pick or [EV_TEMP_MS]. */
    private var evTempCtx: Context? = null
    private val evTempOff = Runnable { evTempCtx?.let { evTempCtx = null; if (Prefs.evStations(it)) setEv(it, false) } }

    private fun setEv(c: Context, on: Boolean) { Prefs.setEvStations(c, on); EvStations.onSwitchChanged(c, on); NavBridge.poke() }

    /** Blocking: live free connectors in parallel, 8 s for all; a station without TomTom availability stays null. */
    private fun withLiveAvail(top: List<EvStation>): List<ChargerHit> {
        val got = arrayOfNulls<List<EvAvail>>(top.size)
        val ts = top.mapIndexed { i, s -> Thread { s.avail?.let { got[i] = EvStations.fetchAvail(it, 7_000) } }.apply { start() } }
        val end = System.currentTimeMillis() + 8_000
        ts.forEach { it.join((end - System.currentTimeMillis()).coerceAtLeast(1)) }
        return rankChargers(top.mapIndexed { i, s ->
            got[i]?.takeIf { it.isNotEmpty() }?.let { ChargerHit(s, it.sumOf { a -> a.available }, it.sumOf { a -> a.total }) } ?: ChargerHit(s)
        })
    }

    /** Plan 091: stations around a named place; the remote list never replaces EvStations.snapshot. */
    private fun chargersNear(c: Context, cmd: Cmd.Charger, done: (String) -> Unit) {
        Thread {
            var go: EvStation? = null
            val r = try {
                val from = RouteLine.lastFix ?: EvStations.liveLat?.let { la -> EvStations.liveLon?.let { doubleArrayOf(la, it) } }
                if (from == null) "ยังไม่รู้ตำแหน่งรถ" else {
                    val near = cmd.near!!
                    val (pt, err) = resolve(c, if (near.lowercase() in HOME) null else near, from)
                    if (pt == null) err!! else {
                        fun ll(v: Double) = "%.5f".format(Locale.US, v)
                        val (body, e) = RouteLine.workerGet("/ev", "lat=${ll(pt.lat)}&lon=${ll(pt.lon)}")
                        if (body == null) "หาที่ชาร์จไม่ได้${e?.let { " ($it)" } ?: ""}" else {
                            val top = EvStations.nearest(EvStations.filterStations(EvStations.parseStations(body), cmd.filter), pt.lat, pt.lon, 5)
                            ProbeLog.post(c, "ev", linkedMapOf("what" to "near", "q" to near, "n" to top.size))
                            if (top.isEmpty()) "ไม่มีสถานีชาร์จใกล้ ${pt.name}" else {
                                val hits = withLiveAvail(top)
                                h.post { lastChargers = hits; lastChargersAt = System.currentTimeMillis(); lastStation = hits[0].s }
                                if (cmd.navigate) { go = hits[0].s; "" } else "ใกล้ ${pt.name}: " + chargersLine(hits)
                            }
                        }
                    }
                }
            } catch (t: Throwable) { "หาที่ชาร์จไม่ได้: ${t.javaClass.simpleName}" }
            h.post { done(go?.let { goCharger(c, it) } ?: r) }
        }.start()
    }

    private fun goCharger(c: Context, s: EvStation): String {
        EvStations.log(c, linkedMapOf("nav" to s.name, "lat" to s.lat, "lon" to s.lon, "by" to "voice"))
        val r = nav(c, "%.6f,%.6f".format(Locale.US, s.lat, s.lon), "${s.name} ${EvStations.formatDist(s.distKm)}") { RouteLine.setDest(c, s.lat, s.lon, "ev") }
        h.removeCallbacks(evTempOff); evTempOff.run() // owner: stations off again once a station is picked
        return r
    }

    /** find_charger: switch the stations on when off (temporarily), make sure a fetch runs, then [then] with null or why not (main thread, ≤ 15 s). */
    private fun withStations(c: Context, then: (String?) -> Unit) {
        if (!Prefs.evStations(c)) { evTempCtx = c; setEv(c, true) }
        if (evTempCtx != null) { h.removeCallbacks(evTempOff); h.postDelayed(evTempOff, EV_TEMP_MS) }
        if (EvStations.liveLat == null) EvStations.lastKnown(c)?.let { EvStations.onLocation(c, it[0], it[1]) } // gauge map off: no fix fed yet
        EvStations.retryIfNeeded(c)
        var fin = false
        var l: (() -> Unit)? = null
        fun finish(force: Boolean) {
            if (fin) return
            val err = when (EvStations.snapshot.state) {
                EvStations.State.OK, EvStations.State.EMPTY -> null
                EvStations.State.NO_NET -> "ไม่มีอินเทอร์เน็ต โหลดสถานีชาร์จไม่ได้"
                EvStations.State.ERROR -> "โหลดสถานีชาร์จไม่ได้"
                EvStations.State.WAITING_GPS -> if (force) "ยังไม่รู้ตำแหน่งรถ" else return
                else -> if (force) "โหลดสถานีชาร์จไม่ทัน" else return
            }
            fin = true; EvStations.listeners.remove(l)
            if (err != null) evTempOff.run()
            then(err)
        }
        l = { h.post { finish(false) } }
        EvStations.listeners.add(l)
        finish(false)
        h.postDelayed({ finish(true) }, 15_000)
    }
    private const val PLACE_PICK_MS = 30 * 60_000L
    private const val PLACE_ASK_MS = 90_000L
    const val PICK_ASK = -1
    const val PICK_PASS = -2

    /**
     * What a navigate destination means while the list [names] waits for an answer: the index of the one place it names
     * (a number, or a branch word found in exactly one name), [PICK_PASS] when it is the shared chain name again (list again),
     * else [PICK_ASK]. No sound-alike matching: a mis-heard word is asked again by number.
     */
    fun pendingPick(to: String, names: List<String>): Int {
        fun norm(s: String) = s.lowercase(Locale.ROOT).replace(Regex("""[\s\p{P}\p{S}]+"""), "")
        val q = norm(to).removePrefix("ไป")
        val num = q.replace(Regex("^(หมายเลข|สาขาที่|อันที่|อัน|ที่)"), "")
        mapOf("หนึ่ง" to 1, "แรก" to 1, "สอง" to 2, "สาม" to 3)[num]?.let { return if (it <= names.size) it - 1 else PICK_ASK }
        if (num.isNotEmpty() && num.all { it.isDigit() }) return (num.toIntOrNull() ?: 0).let { if (it in 1..names.size) it - 1 else PICK_ASK }
        val all = names.map(::norm)
        val chain = all.reduce { a, b -> a.commonPrefixWith(b) }
        val shared = q.commonPrefixWith(chain)
        val word = (if (shared.length >= minOf(4, chain.length)) q.removePrefix(shared) else q).removePrefix("สาขา")
        if (word.isEmpty()) return PICK_PASS
        val m = all.indices.filter { word.length >= 2 && all[it].contains(word) }
        return m.singleOrNull() ?: PICK_ASK
    }

    private fun navByName(c: Context, to: String, noTolls: Boolean, done: (String) -> Unit) {
        val once = java.util.concurrent.atomic.AtomicBoolean(false)
        fun byName() { if (once.compareAndSet(false, true)) done(nav(c, Uri.encode(to), to, noTolls) { RouteLine.noTolls = noTolls; RouteLine.onName(c, to) }) }
        h.postDelayed({ byName() }, GEO_TIMEOUT_MS)
        val fix = RouteLine.lastFix
        val near = fix?.let { "&near=${"%.5f".format(Locale.US, it[0])},${"%.5f".format(Locale.US, it[1])}" } ?: ""
        Thread {
            val hits = try {
                RouteLine.workerGet("/geocode", "q=${java.net.URLEncoder.encode(to, "UTF-8")}$near").first
                    ?.let(RouteLine::parseGeoHits)?.filter { it.kind == "google" && it.id.isNotEmpty() }?.take(3).orEmpty()
            } catch (_: Throwable) { emptyList() }
            h.post {
                if (hits.isEmpty()) byName()
                else if (once.compareAndSet(false, true)) {
                    if (sameName(hits)) {
                        lastPlaces = hits; lastPlacesNoTolls = noTolls; lastPlacesAt = System.currentTimeMillis(); placesAskAt = lastPlacesAt
                        ProbeLog.post(c, "voice", linkedMapOf("what" to "places", "n" to hits.size, "names" to hits.map { it.name }))
                        done(pickLine(hits, RouteLine.lastFix ?: fix))
                    } else done(google(c, hits[0], noTolls))
                }
            }
        }.start()
    }

    /** Plan 080: true when hits[1] shares a name with hits[0] (after lowercasing and stripping spaces/punctuation, one contains the other or they share 6+ chars without splitting a compound word). */
    fun sameName(hits: List<RouteLine.GeoHit>): Boolean {
        if (hits.size < 2) return false
        fun norm(s: String) = s.lowercase(Locale.ROOT).replace(Regex("""[\s\p{P}\p{S}]+"""), "")
        val a = norm(hits[0].name); val b = norm(hits[1].name)
        if (minOf(a.length, b.length) < 2) return false
        if (a.contains(b) || b.contains(a)) return true
        val s0 = hits[0].name.trim().lowercase(Locale.ROOT); val s1 = hits[1].name.trim().lowercase(Locale.ROOT)
        val p = s0.commonPrefixWith(s1)
        val splitWord = p.isNotEmpty() && !p.last().isWhitespace() &&
            (s0.getOrNull(p.length)?.isWhitespace() == true) != (s1.getOrNull(p.length)?.isWhitespace() == true)
        return !splitWord && minOf(a.length, b.length) >= 6 && a.take(6) == b.take(6)
    }

    /** Plan 080: the numbered list Gemini speaks when several branches match. */
    fun pickLine(hits: List<RouteLine.GeoHit>, fix: DoubleArray?): String =
        "มี ${hits.size} ที่ชื่อนี้: " + hits.mapIndexed { i, g ->
            val addr = if (g.addr.length > 40) g.addr.take(39) + "…" else g.addr
            val km = if (fix != null && fix.size >= 2) {
                val k = (RouteLine.dist(fix[0], fix[1], g.lat, g.lon) / 1000.0).roundToInt()
                if (k < 1) " · < 1 กม." else " · $k กม."
            } else ""
            "${i + 1}) ${g.name}" + (if (addr.isEmpty()) "" else " · $addr") + km
        }.joinToString(" ") + " ให้อ่านทุกที่พร้อมหมายเลข แล้วถามว่าไปหมายเลขไหน"

    /** Maps to a Google place. The place-id URL has no avoid option, so with [noTolls] the place's own point goes to `google.navigation` (still Google's point). */
    private fun google(c: Context, g: RouteLine.GeoHit, noTolls: Boolean): String {
        placesAskAt = 0
        val addr = if (g.addr.length > 40) g.addr.take(39) + "…" else g.addr
        val label = g.name + (if (addr.isEmpty()) "" else " · $addr")
        return if (noTolls) nav(c, "%.6f,%.6f".format(Locale.US, g.lat, g.lon), label, true) { RouteLine.setDest(c, g.lat, g.lon, "voice", true) }
        else maps(c, placeNavUri(g.lat, g.lon, g.id), "นำทางไป $label") { RouteLine.setDest(c, g.lat, g.lon, "voice") }
    }

    /** Google Maps directions URL that starts guidance to the exact place ([id] = Google place id) or point.
     *  Not `google.navigation:q=lat,lon`: Maps Automotive takes some points to the middle of their subdistrict. Pure, unit-tested. */
    fun placeNavUri(lat: Double, lon: Double, id: String? = null): String =
        "https://www.google.com/maps/dir/?api=1&destination=${"%.6f".format(Locale.US, lat)},${"%.6f".format(Locale.US, lon)}" +
            (if (id == null) "" else "&destination_place_id=${java.net.URLEncoder.encode(id, "UTF-8")}") + "&travelmode=driving&dir_action=navigate"

    /** Same link as the launcher's ⌂ ([navUri]) to the installed Maps. */
    private fun nav(c: Context, q: String, label: String, noTolls: Boolean = false, started: () -> Unit): String {
        placesAskAt = 0 // a navigation started: the place list no longer waits for an answer
        val ok = if (noTolls) tr("Navigating to $label, avoiding expressways", "เริ่มนำทางไป $label แบบเลี่ยงทางด่วน") else tr("Navigating to $label", "เริ่มนำทางไป $label")
        return maps(c, navUri(q, noTolls), ok, started)
    }

    /** [q] = "lat,lon" or an encoded name. A point goes through [placeNavUri]; a name has no point, and #111's `avoid=t` (no tollways) has no
     *  equivalent in the directions URL, so both stay on `google.navigation`. Pure, unit-tested. */
    fun navUri(q: String, noTolls: Boolean): String {
        val p = q.split(",").mapNotNull { it.trim().toDoubleOrNull() }
        return if (!noTolls && p.size == 2) placeNavUri(p[0], p[1]) else "google.navigation:q=$q&mode=d" + if (noTolls) "&avoid=t" else ""
    }

    /** Opens [uri] (`google.navigation:`, `geo:` or an https Maps URL) in the installed Maps; `geo:0,0?q=` searches around the map's view, which follows the car. */
    internal fun maps(c: Context, uri: String, ok: String, started: () -> Unit): String {
        val pkg = LauncherTap.pickMaps(c) ?: return tr("Google Maps is not installed", "ไม่พบ Google Maps")
        return try {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (LauncherTap.isNavUri(uri)) LauncherTap.markNav() // #83
            started()
            ok
        } catch (t: Throwable) { tr("Opening Google Maps failed: ${t.javaClass.simpleName}", "เปิด Google Maps ไม่สำเร็จ: ${t.javaClass.simpleName}") }
    }
}
