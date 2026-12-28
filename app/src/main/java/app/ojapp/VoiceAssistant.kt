package app.ojapp

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * #24 voice assistant MVP: streams 16 kHz mono PCM16 mic audio over WebSocket (`wss://<worker>/voice`)
 * to the Worker's Gemini Live proxy and plays returned 24 kHz mono PCM16 audio via AudioTrack.
 */
object VoiceAssistant {
    const val DEFAULT_MODEL = "gemini-3.8-live"
    const val DEFAULT_VOICE = "Kore"
    const val DEFAULT_SYSTEM_INSTRUCTION =
        "คุณเป็นผู้ช่วยเสียงในรถยนต์ ตอบเป็นภาษาไทยสั้น กระชับ เข้าใจง่าย เหมาะกับการฟังขณะขับรถ ไม่ต้องอ่านเครื่องหมายวรรคตอน " +
            // owner 2026-11-28: one consistent female voice (Kore) - never mix ครับ/ผม with ค่ะ/ดิฉัน; no บอส, just end with ค่ะ
            "คุณเป็นผู้หญิง แทนตัวเองว่า ดิฉัน และลงท้ายด้วย ค่ะ หรือ คะ ทุกครั้ง ห้ามใช้ ครับ หรือ ผม เด็ดขาด ไม่ต้องเรียกผู้ใช้ด้วยคำเรียกใดๆ เช่น ได้ค่ะ " +
            "เมื่อผู้ใช้สั่งงานรถ แอร์ นำทาง แอป เพลง หรือถามสถานะรถ ให้เรียกฟังก์ชันที่มีให้เท่านั้น ห้ามเดาค่าเอง " +
            "ถ้าผู้ใช้บอกชื่อเพลง ศิลปิน คลิป หรือช่อง ให้เรียก youtube_search ถ้าให้ค้นหาสถานที่หรือร้านในแผนที่โดยไม่ได้สั่งให้นำทาง ให้เรียก map_search ส่วน navigate ใช้เมื่อสั่งให้นำทางหรือไปที่ใดที่หนึ่งเท่านั้น ชื่อที่ส่งให้ฟังก์ชันให้ใช้ภาษาเดียวกับที่ผู้ใช้พูด ห้ามแปล " +
            "ถ้า youtube_search ส่งรายการกลับมา ให้อ่านชื่อแต่ละอันสั้นๆ พร้อมเลขลำดับ แล้วถามว่าจะเปิดอันไหน เมื่อผู้ใช้เลือก เช่น อันที่สอง ให้เรียก youtube_pick " +
            "ถ้า navigate ส่งรายการหลายที่กลับมา ให้อ่านทีละที่โดยขึ้นต้นด้วย หมายเลขหนึ่ง หมายเลขสอง หมายเลขสาม แล้วถามว่า ไปหมายเลขไหนคะ เมื่อผู้ใช้ตอบเลขหรือชื่อสาขาที่ตรงกับรายการชัดเจน ให้เรียก place_pick ถ้าฟังไม่ชัดหรือไม่ตรงกับรายการ ให้ถามหมายเลขอีกครั้ง ห้ามเดา และห้ามเรียก navigate ด้วยคำตอบนั้น " +
            "หลังเรียกฟังก์ชัน ให้พูดยืนยันสั้นๆ ตามข้อความ result ที่ได้กลับมา ถ้า result บอกว่าไม่สำเร็จหรือทำไม่ได้ ให้บอกตามนั้น " +
            "ถ้าผู้ใช้ถามว่าอีกกี่กิโล อีกนานไหม หรือถึงกี่โมง ให้เรียก distance_left ห้ามเรียก navigate " +
            "สิ่งที่ไม่มีฟังก์ชัน เช่น เบาะ กระจก โหมดขับขี่ ไฟ ให้บอกว่ายังทำไม่ได้"
    const val MIC_RATE_HZ = 16_000
    const val PLAY_RATE_HZ = 24_000
    const val MIC_CHUNK_BYTES = 3_200 // 100 ms of 16 kHz mono PCM16
    private const val HANDSHAKE_TIMEOUT_MS = 15_000L
    private const val LISTEN_IDLE_MS = 30_000L
    private const val TURN_IDLE_MS = 10_000L
    private const val TOOL_IDLE_MS = 30_000L // "คนขับ 31 องศา" from 15 is 16 single steps
    private val MIC_SOURCES = listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)

    enum class State { IDLE, CONNECTING, LISTENING, SPEAKING }

    data class ServerMessage(
        val setupComplete: Boolean = false,
        val audioChunks: List<ByteArray> = emptyList(),
        val turnComplete: Boolean = false,
        val error: String? = null,
        val toolCalls: List<ToolCall> = emptyList(),
        /** a piece of what the user said (input transcription); pieces of one turn are appended */
        val heard: String? = null,
        /** a piece of what the model said (output transcription); logged per turn, not shown */
        val said: String? = null,
    )

    class ToolCall(val id: String, val name: String, val args: JSONObject)

    // ---- Pure protocol helpers (unit-tested) ----

    fun voiceEndpoint(uploadUrl: String): String? {
        val trimmed = uploadUrl.trim()
        if (!trimmed.startsWith("https://")) return null
        return try {
            URI(trimmed).resolve("/voice").toString().replaceFirst("https://", "wss://")
        } catch (_: Exception) {
            null
        }
    }

    fun buildSetupJson(): String {
        val generationConfig = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put(
                "speechConfig",
                JSONObject().put(
                    "voiceConfig",
                    JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", DEFAULT_VOICE))
                )
            )
        val setup = JSONObject()
            .put("model", "models/$DEFAULT_MODEL")
            .put("generationConfig", generationConfig)
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", DEFAULT_SYSTEM_INSTRUCTION)))
            )
            .put("realtimeInputConfig", JSONObject().put("activityHandling", "NO_INTERRUPTION"))
            .put("inputAudioTranscription", JSONObject()) // the on-screen card shows what was heard
            .put("outputAudioTranscription", JSONObject()) // logged as `said` on the turn row
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", VoiceTools.declarations())))
        return JSONObject().put("setup", setup).toString()
    }

    fun buildAudioChunkJson(pcm16k: ByteArray): String =
        JSONObject()
            .put(
                "realtimeInput",
                JSONObject().put(
                    "audio",
                    JSONObject()
                        .put("mimeType", "audio/pcm;rate=$MIC_RATE_HZ")
                        .put("data", Base64.getEncoder().encodeToString(pcm16k))
                )
            )
            .toString()

    /** One user text turn (plan 077: the car's own alert, sent once after setupComplete). */
    fun buildTextTurnJson(text: String): String =
        JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true)).toString()

    /** Answer to one `toolCall.functionCalls[]` entry; on this model the turn waits until it arrives. */
    fun buildToolResponseJson(id: String, name: String, result: String): String =
        JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(
            JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", result))))).toString()

    /** Largest absolute 16-bit LE sample in the first [n] bytes (0 = the mic delivers silence). */
    fun peak16(buf: ByteArray, n: Int): Int {
        var peak = 0
        var i = 0
        while (i + 1 < n) {
            peak = maxOf(peak, Math.abs(((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()))
            i += 2
        }
        return peak
    }

    fun parseServerMessage(jsonText: String): ServerMessage {
        val root = try {
            JSONObject(jsonText)
        } catch (_: JSONException) {
            return ServerMessage(error = "invalid json")
        }
        val error = root.optJSONObject("error")?.let { it.optString("message", "").ifBlank { it.toString() } }
        val sc = root.optJSONObject("serverContent")
        val chunks = mutableListOf<ByteArray>()
        val parts = sc?.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val mime = inline.optString("mimeType", "")
                if (mime.isNotEmpty() && !mime.startsWith("audio/")) continue
                val data = inline.optString("data", "").trim()
                if (data.isEmpty()) continue
                try {
                    val decoded = Base64.getDecoder().decode(data)
                    if (decoded.isNotEmpty()) chunks.add(decoded)
                } catch (_: IllegalArgumentException) {
                    // skip invalid base64 chunk
                }
            }
        }
        val calls = root.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { ToolCall(it.optString("id", ""), it.optString("name", ""), it.optJSONObject("args") ?: JSONObject()) }
        } ?: emptyList()
        return ServerMessage(
            toolCalls = calls,
            heard = sc?.optJSONObject("inputTranscription")?.optString("text", "")?.takeIf { it.isNotEmpty() },
            said = sc?.optJSONObject("outputTranscription")?.optString("text", "")?.takeIf { it.isNotEmpty() },
            setupComplete = root.has("setupComplete"),
            audioChunks = chunks,
            turnComplete = sc?.optBoolean("turnComplete", false) == true,
            error = error,
        )
    }

    // ---- Runtime state ----

    /** Everything one session owns; the object holds at most one. A callback or thread whose session is no longer current is stale. */
    private class Session(val app: Context, val opening: String? = null) {
        @Volatile var ws: WebSocket? = null
        @Volatile var ready = false     // setupComplete seen: mic may stream
        @Volatile var playing = false   // model audio queued/playing: mic muted
        @Volatile var turnDone = false  // turnComplete seen: drain, then listen again
        @Volatile var bytesIn = 0L
        @Volatile var bytesOut = 0L
        @Volatile var peak = 0
        @Volatile var heard = ""        // what the user said this turn (card)
        @Volatile var heardLog = ""     // heard / said text of the turn still to be logged (cleared by flushTurnLog)
        @Volatile var saidLog = ""
        @Volatile var heardDone = false // the answer started: the next heard piece begins a new line
        @Volatile var toolsRunning = false // a toolCall is not fully answered yet: keep the tool timeout
        var rec: AudioRecord? = null
        var track: AudioTrack? = null
        var focus: AudioFocusRequest? = null
        val threads = mutableListOf<Thread>()
        val queue = LinkedBlockingQueue<ByteArray>()
    }

    private val lock = Any()
    @Volatile private var session: Session? = null
    private var timeoutFuture: ScheduledFuture<*>? = null

    @Volatile var state: State = State.IDLE
        private set

    val listeners = CopyOnWriteArrayList<(String?) -> Unit>()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "ojapp-voice-timer").apply { isDaemon = true }
    }

    fun isRunning(): Boolean = state != State.IDLE

    fun buttonSub(): String = when (state) {
        State.IDLE -> ""
        State.CONNECTING -> "กำลังเชื่อมต่อ…"
        State.LISTENING -> "กำลังฟัง…"
        State.SPEAKING -> "กำลังตอบ…"
    }

    /** [opening] = a text turn sent once the session is ready, so the assistant speaks first (plan 077). */
    fun start(ctx: Context, opening: String? = null) {
        val app = ctx.applicationContext
        val endpoint = voiceEndpoint(BuildConfig.UPLOAD_URL)
        val token = BuildConfig.UPLOAD_TOKEN
        if (endpoint == null || token.isBlank()) {
            log(app, "error", mapOf("msg" to "not_configured"))
            notify("ผู้ช่วยเสียง error: ยังไม่ได้ตั้งค่า Worker")
            GestureHud.voiceEnd(app, "ผู้ช่วยเสียง: ยังไม่ได้ตั้งค่า Worker")
            return
        }
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            log(app, "error", mapOf("msg" to "no_mic_permission"))
            notify("ผู้ช่วยเสียง: ไม่มีสิทธิ์ไมค์")
            GestureHud.voiceEnd(app, "ผู้ช่วยเสียง: ไม่มีสิทธิ์ไมค์ (กดปุ่มใน C5 App หนึ่งครั้ง)")
            return
        }
        synchronized(lock) {
            if (session != null) return
            val s = Session(app, opening)
            session = s
            state = State.CONNECTING
            armTimeout(s, HANDSHAKE_TIMEOUT_MS, "handshake_timeout", "ผู้ช่วยเสียง error: หมดเวลาเชื่อมต่อ")
            val req = Request.Builder().url(endpoint).header("Authorization", "Bearer $token").build()
            s.ws = httpClient.newWebSocket(req, listenerFor(s))
        }
        log(app, "start")
        VoiceService.start(app)
        carMic(app, release = true)
        notify("กำลังเชื่อมต่อ…")
    }

    fun stop(reason: String = "user") {
        val s = session ?: return
        stopInternal(s, reason, if (reason == "user") "หยุดผู้ช่วยเสียงแล้ว" else null)
    }

    private fun listenerFor(s: Session) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (session !== s) { webSocket.close(1000, "stale"); return }
            log(s.app, "connected")
            webSocket.send(buildSetupJson())
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handleIncoming(s, text)

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handleIncoming(s, bytes.utf8())

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            closed(s, code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closed(s, code, reason)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (session !== s) return
            // The Worker's JSON error body carries the upstream status, never a key.
            val body = try { response?.body?.string()?.take(200) } catch (_: Throwable) { null }
            val detail = response?.let { "HTTP ${it.code}${body?.let { b -> " $b" } ?: ""}" } ?: t.javaClass.simpleName
            log(s.app, "error", mapOf("msg" to detail))
            val banner = if (response?.code == 429) "ผู้ช่วยเสียง: ครบโควต้าวันนี้" else "ผู้ช่วยเสียง error: ${detail.take(80)}"
            stopInternal(s, "error", banner)
        }
    }

    /** Gemini rejects a bad model/setup/key by closing with a code + reason, so anything but a normal close is an error. */
    private fun closed(s: Session, code: Int, reason: String) {
        if (session !== s) return
        val extra = mapOf("code" to code, "reason" to reason.take(200))
        when {
            reason.contains("5 min") -> stopInternal(s, "time_limit", "ผู้ช่วยเสียง: ครบ 5 นาที", extra)
            code == 1000 -> stopInternal(s, "server_closed", "หยุดผู้ช่วยเสียงแล้ว", extra)
            else -> {
                log(s.app, "error", mapOf("msg" to "closed") + extra)
                stopInternal(s, "server_closed", "ผู้ช่วยเสียง error: $code ${reason.take(80)}", extra)
            }
        }
    }

    private fun handleIncoming(s: Session, jsonText: String) {
        if (session !== s) return
        val msg = parseServerMessage(jsonText)
        if (msg.error != null) {
            log(s.app, "error", mapOf("msg" to msg.error.take(200)))
            stopInternal(s, "error", "ผู้ช่วยเสียง error: ${msg.error.take(80)}")
            return
        }
        if (msg.setupComplete && !s.ready) {
            s.ready = true
            log(s.app, "setupComplete")
            if (!startAudio(s)) {
                log(s.app, "error", mapOf("msg" to "audio_init_failed"))
                stopInternal(s, "audio_error", "ผู้ช่วยเสียง error: เปิดไมค์ไม่สำเร็จ")
                return
            }
            s.opening?.let { s.ws?.send(buildTextTurnJson(it)) }
            synchronized(lock) {
                if (session !== s) return
                state = State.LISTENING
                armTimeout(s, LISTEN_IDLE_MS, "idle", "ผู้ช่วยเสียง: หมดเวลารอคำพูด")
            }
            notify("กำลังฟัง…")
        }
        msg.heard?.let { piece ->
            if (s.heardDone) { s.heard = ""; s.heardDone = false }
            s.heard = (s.heard + piece).takeLast(160)
            s.heardLog = (s.heardLog + piece).takeLast(160)
            card(s)
        }
        msg.said?.let { s.saidLog = (s.saidLog + it).takeLast(200) }
        if (msg.toolCalls.isNotEmpty()) {
            synchronized(lock) {
                if (session !== s) return
                s.toolsRunning = true
                armTimeout(s, TOOL_IDLE_MS, "tool_idle", "ผู้ช่วยเสียง: คำสั่งใช้เวลานานเกินไป")
            }
            main.post { runTools(s, msg.toolCalls, 0) }
        }
        if (msg.audioChunks.isNotEmpty()) {
            s.heardDone = true
            val firstChunk = synchronized(lock) {
                if (session !== s) return
                cancelTimeout()
                s.turnDone = false
                s.playing = true
                (state != State.SPEAKING).also { state = State.SPEAKING }
            }
            for (chunk in msg.audioChunks) {
                s.bytesOut += chunk.size
                s.queue.offer(chunk)
            }
            if (firstChunk) notify(null)
        }
        if (msg.turnComplete) {
            s.turnDone = true
            s.queue.offer(ByteArray(0))
        }
    }

    /** One call at a time, in order (HvacControl drops a second action while one runs). Main thread. */
    private fun runTools(s: Session, calls: List<ToolCall>, i: Int) {
        val call = calls.getOrNull(i) ?: run { s.toolsRunning = false; return }
        if (session !== s) return
        val cmd = VoiceTools.parse(call.name, call.args)
        var answered = false
        val done = { result: String ->
            if (!answered) {
                answered = true
                log(s.app, "tool", linkedMapOf("tool" to call.name, "args" to call.args.toString(), "result" to result, "ok" to (cmd !is VoiceTools.Cmd.Bad)))
                if (session === s) {
                    s.ws?.send(buildToolResponseJson(call.id, call.name, result))
                    GestureHud.voice(s.app, buttonSub(), result)
                    runTools(s, calls, i + 1)
                }
            }
        }
        try { VoiceTools.run(s.app, cmd, done) } catch (t: Throwable) { done("ไม่สำเร็จ: ${t.javaClass.simpleName}") }
    }

    private fun card(s: Session) { if (session === s) GestureHud.voice(s.app, buttonSub(), s.heard) }

    private fun startAudio(s: Session): Boolean {
        val rec = openRecord() ?: return false
        val playBuf = maxOf(
            AudioTrack.getMinBufferSize(PLAY_RATE_HZ, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT),
            PLAY_RATE_HZ * 2 / 5
        )
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(PLAY_RATE_HZ)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(playBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Throwable) { null }
        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            try { track?.release() } catch (_: Throwable) {}
            try { rec.release() } catch (_: Throwable) {}
            return false
        }
        val am = s.app.getSystemService(AudioManager::class.java)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setAudioAttributes(attrs).build()
        try { am?.requestAudioFocus(focus) } catch (_: Throwable) {}
        synchronized(lock) {
            if (session !== s) {
                try { rec.release() } catch (_: Throwable) {}
                try { track.release() } catch (_: Throwable) {}
                try { am?.abandonAudioFocusRequest(focus) } catch (_: Throwable) {}
                return false
            }
            s.rec = rec; s.track = track; s.focus = focus
            s.threads += Thread({ runRecordLoop(s, rec) }, "ojapp-voice-rec")
            s.threads += Thread({ runPlayLoop(s, track) }, "ojapp-voice-play")
        }
        s.threads.forEach { it.start() }
        return true
    }

    private fun openRecord(): AudioRecord? {
        val bufSize = maxOf(
            AudioRecord.getMinBufferSize(MIC_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT),
            MIC_CHUNK_BYTES * 2
        )
        for (src in MIC_SOURCES) {
            val rec = try {
                AudioRecord(src, MIC_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
            } catch (_: Throwable) { null }
            if (rec?.state == AudioRecord.STATE_INITIALIZED) return rec
            try { rec?.release() } catch (_: Throwable) {}
        }
        return null
    }

    private fun runRecordLoop(s: Session, rec: AudioRecord) {
        try { rec.startRecording() } catch (_: Throwable) { return }
        val buf = ByteArray(MIC_CHUNK_BYTES)
        while (session === s && !Thread.currentThread().isInterrupted) {
            // Blocking read returns a full 100 ms chunk; a negative value is an error (mic taken by another app).
            val n = try { rec.read(buf, 0, buf.size) } catch (_: Throwable) { -1 }
            if (n < 0) {
                if (session === s) {
                    log(s.app, "error", mapOf("msg" to "mic_read_$n"))
                    stopInternal(s, "error", "ผู้ช่วยเสียง error: อ่านไมค์ไม่ได้")
                }
                return
            }
            if (n == 0 || !s.ready || s.playing) continue
            s.peak = maxOf(s.peak, peak16(buf, n))
            s.ws?.send(buildAudioChunkJson(if (n == buf.size) buf else buf.copyOf(n)))
            s.bytesIn += n
        }
    }

    private fun runPlayLoop(s: Session, track: AudioTrack) {
        try { track.play() } catch (_: Throwable) { return }
        var framesWritten = 0L
        while (session === s && !Thread.currentThread().isInterrupted) {
            val chunk = try { s.queue.take() } catch (_: InterruptedException) { break }
            var off = 0
            while (off < chunk.size && session === s) {
                val written = try { track.write(chunk, off, chunk.size - off) } catch (_: Throwable) { -1 }
                if (written <= 0) break
                off += written
                framesWritten += written / 2L
            }
            if (s.queue.isEmpty() && s.turnDone && session === s) {
                waitForTrackDrain(s, track, framesWritten)
                s.playing = false
                s.turnDone = false
                flushTurnLog(s)
                synchronized(lock) {
                    if (session === s) {
                        state = State.LISTENING
                        // gemini-3.8-live sends an empty turnComplete right after a toolCall, before the spoken result
                        if (!s.toolsRunning) armTimeout(s, TURN_IDLE_MS, "turnComplete_idle", "ผู้ช่วยเสียง: จบการสนทนา")
                    }
                }
                notify("กำลังฟัง…")
            }
        }
    }

    private fun waitForTrackDrain(s: Session, track: AudioTrack, framesWritten: Long) {
        val deadline = System.currentTimeMillis() + 3_000L
        while (session === s && !Thread.currentThread().isInterrupted && System.currentTimeMillis() < deadline) {
            val pos = try { track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL } catch (_: Throwable) { break }
            if (pos >= framesWritten) break
            try { Thread.sleep(30L) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
        }
    }

    /** `peak` = loudest mic sample so far this session: 0 with bytesIn > 0 means silenced mic, not a silent model. */
    private fun flushTurnLog(s: Session) {
        val bIn = s.bytesIn; val bOut = s.bytesOut
        if (bIn + bOut == 0L) return
        s.bytesIn = 0L; s.bytesOut = 0L
        val heard = s.heardLog.trim().takeIf { it.isNotEmpty() }; val said = s.saidLog.trim().takeIf { it.isNotEmpty() }
        s.heardLog = ""; s.saidLog = ""
        log(s.app, "turn", linkedMapOf("heard" to heard, "said" to said, "bytesIn" to bIn, "bytesOut" to bOut, "peak" to s.peak))
    }

    private fun armTimeout(s: Session, delayMs: Long, reason: String, banner: String) {
        cancelTimeout()
        timeoutFuture = scheduler.schedule({ stopInternal(s, reason, banner) }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun cancelTimeout() {
        timeoutFuture?.cancel(false)
        timeoutFuture = null
    }

    private fun stopInternal(s: Session, reason: String, banner: String?, extra: Map<String, Any?> = emptyMap()) {
        val connecting: Boolean
        synchronized(lock) {
            if (session !== s) return
            session = null
            connecting = state == State.CONNECTING
            state = State.IDLE
            cancelTimeout()
        }
        flushTurnLog(s)
        log(s.app, "stop", linkedMapOf<String, Any?>("reason" to reason, "peak" to s.peak) + extra)
        TripResume.onVoiceEnd(s.app, reason)
        // cancel() while still connecting: a queued close would let the Worker open an upstream session for nothing
        try { if (connecting) s.ws?.cancel() else s.ws?.close(1000, reason) } catch (_: Throwable) {}
        s.threads.forEach { try { it.interrupt() } catch (_: Throwable) {} }
        try { s.rec?.stop() } catch (_: Throwable) {}
        try { s.rec?.release() } catch (_: Throwable) {}
        try { s.track?.pause(); s.track?.flush(); s.track?.release() } catch (_: Throwable) {}
        s.focus?.let { try { s.app.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) } catch (_: Throwable) {} }
        s.queue.clear()
        carMic(s.app, release = false)
        VoiceService.stop()
        GestureHud.voiceEnd(s.app, banner ?: "หยุดผู้ช่วยเสียงแล้ว")
        notify(banner)
    }

    /** The car's iFlytek assistant holds the mic, so Android 11 fed us silence (car log 2026-11-25: `peak` 1, no reply).
     *  Ask it to let go while we listen, and take it back on stop (same calls JaecooApp makes). */
    private fun carMic(app: Context, release: Boolean) {
        if (!release && Prefs.voiceKey(app)) return log(app, "carMic", mapOf("kept" to "voiceKey")) // #67: VoiceKey holds the car assistant stopped
        val r = CarInfoBus.iflytek(app, if (release) "stopvr" else "resumevr")
        CarInfoBus.vrControl(app, if (release) CarInfoBus.VR_OFF else CarInfoBus.VR_ON) { log(app, "carMic", mapOf("iflytek" to r, "vr" to it)) }
    }

    private fun notify(banner: String?) {
        session?.let { card(it) }
        listeners.forEach { try { it(banner) } catch (_: Throwable) {} }
    }

    private fun log(ctx: Context, what: String, extra: Map<String, Any?> = emptyMap()) {
        val app = ctx.applicationContext
        val fields = LinkedHashMap<String, Any?>()
        fields["what"] = what
        fields.putAll(extra)
        ProbeLog.post(app, "voice", fields)
    }
}
