package com.hojayega.app

import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.sarvam.SarvamException
import com.hojayega.app.sarvam.text
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.*
import org.junit.Assert.*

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
}
