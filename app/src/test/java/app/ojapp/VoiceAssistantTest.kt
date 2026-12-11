package app.ojapp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class VoiceAssistantTest {
    @Test fun voiceEndpointDerivation() {
        assertEquals(
            "wss://worker.example.com/voice",
            VoiceAssistant.voiceEndpoint("https://worker.example.com/upload")
        )
        assertEquals(
            "wss://worker.example.com/voice",
            VoiceAssistant.voiceEndpoint("  https://worker.example.com  ")
        )
        assertNull(VoiceAssistant.voiceEndpoint(""))
        assertNull(VoiceAssistant.voiceEndpoint("http://insecure.example/upload"))
    }

    @Test fun setupJsonMatchesGeminiLiveShape() {
        val root = JSONObject(VoiceAssistant.buildSetupJson())
        val setup = root.getJSONObject("setup")
        assertEquals("models/gemini-3.8-live", setup.getString("model"))

        val gen = setup.getJSONObject("generationConfig")
        val mods = gen.getJSONArray("responseModalities")
        assertEquals(1, mods.length())
        assertEquals("AUDIO", mods.getString(0))

        val voiceName = gen.getJSONObject("speechConfig")
            .getJSONObject("voiceConfig")
            .getJSONObject("prebuiltVoiceConfig")
            .getString("voiceName")
        assertEquals("Kore", voiceName)

        val sysText = setup.getJSONObject("systemInstruction")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
        assertTrue(sysText.isNotBlank())
        assertEquals("NO_INTERRUPTION", setup.getJSONObject("realtimeInputConfig").getString("activityHandling"))
    }

    @Test fun audioChunkJsonEncodes16kPcm() {
        val pcm = byteArrayOf(1, 2, 3, 4, 5, 6)
        val root = JSONObject(VoiceAssistant.buildAudioChunkJson(pcm.copyOf(4)))
        val audio = root.getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        val decoded = Base64.getDecoder().decode(audio.getString("data"))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), decoded)
    }

    @Test fun textTurnJsonIsAClientContentUserTurn() {
        val c = JSONObject(VoiceAssistant.buildTextTurnJson("สวัสดี")).getJSONObject("clientContent")
        assertTrue(c.getBoolean("turnComplete"))
        val turn = c.getJSONArray("turns").getJSONObject(0)
        assertEquals("user", turn.getString("role"))
        assertEquals("สวัสดี", turn.getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun parseServerMessageExtractsSetupAudioAndTurnComplete() {
        val setupMsg = VoiceAssistant.parseServerMessage("""{"setupComplete":{}}""")
        assertTrue(setupMsg.setupComplete)
        assertTrue(setupMsg.audioChunks.isEmpty())
        assertFalse(setupMsg.turnComplete)

        val pcmOut = byteArrayOf(10, 20, 30, 40)
        val b64 = Base64.getEncoder().encodeToString(pcmOut)
        val serverMsg = VoiceAssistant.parseServerMessage(
            """
            {
              "serverContent": {
                "modelTurn": {
                  "parts": [
                    { "inlineData": { "mimeType": "audio/pcm;rate=24000", "data": "$b64" } },
                    { "text": "สวัสดีครับ" }
                  ]
                },
                "turnComplete": true
              }
            }
            """.trimIndent()
        )
        assertFalse(serverMsg.setupComplete)
        assertTrue(serverMsg.turnComplete)
        assertEquals(1, serverMsg.audioChunks.size)
        assertArrayEquals(pcmOut, serverMsg.audioChunks[0])
        assertNull(serverMsg.error)
    }

    @Test fun setupDeclaresToolsAndInputTranscription() {
        val setup = JSONObject(VoiceAssistant.buildSetupJson()).getJSONObject("setup")
        assertTrue(setup.has("inputAudioTranscription"))
        val fns = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals("hvac_step", fns.getJSONObject(0).getString("name"))
        assertEquals("OBJECT", fns.getJSONObject(0).getJSONObject("parameters").getString("type"))
    }

    @Test fun parsesToolCallAndHeardTextAndBuildsTheResponse() {
        val m = VoiceAssistant.parseServerMessage("""{"toolCall":{"functionCalls":[{"id":"fc1","name":"hvac_step","args":{"what":"fan","direction":"up"}},{"id":"fc2","name":"camera_360"}]}}""")
        assertEquals(2, m.toolCalls.size)
        assertEquals("fc1", m.toolCalls[0].id)
        assertEquals("fan", m.toolCalls[0].args.getString("what"))
        assertEquals(0, m.toolCalls[1].args.length())
        assertEquals("เพิ่มลม", VoiceAssistant.parseServerMessage("""{"serverContent":{"inputTranscription":{"text":"เพิ่มลม"}}}""").heard)
        assertNull(VoiceAssistant.parseServerMessage("""{"setupComplete":{}}""").heard)
        assertEquals("ได้เลย", VoiceAssistant.parseServerMessage("""{"serverContent":{"outputTranscription":{"text":"ได้เลย"}}}""").said)
        assertNull(VoiceAssistant.parseServerMessage("""{"setupComplete":{}}""").said)
        val r = JSONObject(VoiceAssistant.buildToolResponseJson("fc1", "hvac_step", "พัดลม 3 / 10")).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("fc1", r.getString("id"))
        assertEquals("hvac_step", r.getString("name"))
        assertEquals("พัดลม 3 / 10", r.getJSONObject("response").getString("result"))
    }

    @Test fun peak16ReadsLoudestLittleEndianSample() {
        assertEquals(0, VoiceAssistant.peak16(ByteArray(6), 6))
        assertEquals(300, VoiceAssistant.peak16(byteArrayOf(0, 0, 0x2C, 0x01, 0, 0), 6))
        assertEquals(256, VoiceAssistant.peak16(byteArrayOf(0, 0xFF.toByte()), 2))
        assertEquals(0, VoiceAssistant.peak16(byteArrayOf(9, 9), 0))
    }

    @Test fun parseServerMessageHandlesErrorsAndBadJson() {
        val errMsg = VoiceAssistant.parseServerMessage("""{"error":{"code":400,"message":"bad model"}}""")
        assertEquals("bad model", errMsg.error)

        val invalid = VoiceAssistant.parseServerMessage("not-json")
        assertNotNull(invalid.error)
    }
}
