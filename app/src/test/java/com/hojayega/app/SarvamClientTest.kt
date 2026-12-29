package com.hojayega.app

import com.hojayega.app.sarvam.Language
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.sarvam.SarvamException
import com.hojayega.app.sarvam.text
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.*
import org.junit.Assert.*
import java.util.concurrent.TimeUnit

class SarvamClientTest {
    private val server = MockWebServer()
    private lateinit var client: SarvamClient

    @Before fun start() { server.start(); client = SarvamClient({ "k" }, server.url("").toString().trimEnd('/'), 1, 1) }
    @After fun stop() = server.close()
    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse(code = code, body = body))

    @Test fun `transcribe sends the documented form`() = runBlocking {
        reply("""{"request_id":null,"transcript":" kal utha dena ","language_code":"hi-IN"}""")
        assertEquals("kal utha dena", client.transcribe(ByteArray(10), listOf("Blinkit")))
        val request = server.takeRequest()
        val body = request.body!!.utf8()
        assertEquals("/speech-to-text", request.url.encodedPath)
        assertEquals("k", request.headers["api-subscription-key"])
        assertTrue("saaras:v4" in body && "codemix" in body && "[\"Blinkit\"]" in body)
    }

    @Test fun `prism reads the yes probability`() = runBlocking {
        reply("""{"model":"sarvam-prism","answers":{"q":{"type":"noul","noul":0.93}},"usage":{}}""")
        assertEquals(0.93, client.yesProbability(buildJsonObject { put("label", "Send") }, "?"), 0.0)
    }

    @Test fun `prism picks one option and says how sure it is`() = runBlocking {
        reply("""{"model":"sarvam-prism","answers":{"q":{"type":"choice","choice":"later","confidence":0.7,"probabilities":{"done":0.2,"later":0.8}}},"usage":{}}""")
        assertEquals("later" to 0.8, client.choose(buildJsonObject { put("said", "kal") }, "?", mapOf("done" to "finished", "later" to "another time")))
        assertTrue("\"criteria\":{\"done\":\"finished\"" in server.takeRequest().body!!.utf8())
    }

    @Test fun `bulbul picks a voice that matches the script`() = runBlocking {
        repeat(2) { reply("""{"request_id":"r","audios":["AQID"]}""") }
        assertArrayEquals(byteArrayOf(1, 2, 3), client.speak("आपका alarm set है"))
        client.speak("Your alarm is set")
        assertTrue("simran_enhi_customer" in server.takeRequest().body!!.utf8())
        assertTrue("en-IN" in server.takeRequest().body!!.utf8())
    }

    @Test fun `document job is polled until the result is ready`() = runBlocking {
        reply("""{"job_id":"j1","status":"accepted","run_id":"r"}""", 201)
        reply("""{"job_id":"j1","status":"running"}""")
        reply("""{"job_id":"j1","status":"completed"}""")
        reply("""{"type":"extract","result":{"issuer":"BSES"}}""")
        assertEquals("BSES", client.extract(ByteArray(3), "a.jpg", "image/jpeg", buildJsonObject {}).text("issuer"))
        repeat(3) { server.takeRequest() }
        assertEquals("/doc-ai/v1/job/j1/results", server.takeRequest().url.encodedPath)
    }

    @Test fun `retries when busy and explains a bad key`() = runBlocking {
        reply("{}", 429)
        reply("""{"choices":[{"message":{"role":"assistant","content":"OK"}}]}""")
        assertEquals("OK", client.chat(JsonArray(emptyList()), null).text("content"))
        reply("{}", 403)
        try { client.speak("hi"); fail() } catch (e: SarvamException) { assertTrue("API key" in e.message!!) }
    }

    @Test fun `a cloned voice is made and then used`() = runBlocking {
        reply("""{"status":"success","data":{"voice_id":"svc-1"}}""")
        assertEquals("svc-1", client.createVoice(byteArrayOf(1, 2), "hi-IN"))
        assertEquals("/voices/create", server.takeRequest().url.encodedPath)
        reply("""{"request_id":"r","audio_b64":"AQI="}""")
        assertArrayEquals(byteArrayOf(1, 2), client.speakAs("svc-1", "kal", "hi-IN"))
        val request = server.takeRequest()
        assertEquals("/voices/clone", request.url.encodedPath)
        assertTrue("svc-1" in request.body!!.utf8())
    }

    @Test fun `a cloned voice arrives in pieces of whole samples`() = runBlocking {
        reply("{}", 429)
        // Three bytes at a time, so samples arrive cut in half.
        server.enqueue(MockResponse.Builder().body("abcdefghijkl").throttleBody(3, 20, TimeUnit.MILLISECONDS).build())
        val pieces = client.streamAs("svc-1", "kal", "hi-IN").toList()
        assertEquals("abcdefghijkl", pieces.joinToString("") { String(it) })
        assertTrue("no sample is split", pieces.all { it.size % 2 == 0 })
        server.takeRequest()
        val request = server.takeRequest()
        val body = request.body!!.utf8()
        assertEquals("/voices/clone/stream", request.url.encodedPath)
        assertTrue("svc-1" in body && "linear16" in body && "${SarvamClient.VOICE_RATE}" in body)
    }

    @Test fun `a refused or empty voice stream says why`() = runBlocking {
        reply("{}", 403)
        try { client.streamAs("svc-1", "kal", "hi-IN").toList(); fail() } catch (e: SarvamException) { assertTrue("API key" in e.message!!) }
        reply("")
        try { client.streamAs("svc-1", "kal", "hi-IN").toList(); fail() } catch (e: SarvamException) { assertTrue("no audio" in e.message!!) }
    }

    @Test fun `the script of a reply picks its language`() {
        assertEquals(Language.TAMIL, Language.of("சரி, முடிந்தது"))
        assertEquals(Language.HINDI, Language.of("ठीक है"))
        assertEquals(Language.MARATHI, Language.of("ठीक आहे", Language.MARATHI))
        assertNull(Language.of("theek hai"))
    }
}
