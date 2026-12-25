package com.hojayega.app

import com.hojayega.app.agent.Listener
import com.hojayega.app.audio.Mic
import com.hojayega.app.sarvam.Live
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.sarvam.SarvamException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.*
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds

/** A microphone that produces silence until it is stopped. */
class QuietMic : Mic {
    override val level = MutableStateFlow(0f)
    @Volatile private var on = false
    override fun stop() { on = false }
    override suspend fun stream(maxBytes: Long, onChunk: (ByteArray) -> Unit) {
        on = true
        while (on && coroutineContext.isActive) { onChunk(ByteArray(3_200)); delay(5) }
    }
}

/** The real client and web socket, talking to a scripted Saaras server. */
class ListenerTest {
    private val server = MockWebServer()
    private val mic = QuietMic()
    private val words = mutableListOf<String>()
    private var uploads = 0
    private var asked = mutableListOf<String>()

    @After fun close() = server.close()

    private fun heard(text: String) = """{"event":"transcript.final","text":"$text"}"""

    /** [onAudio] sends the server's messages once sound arrives, [onEnd] when the app says it is finished. */
    private fun listener(
        unfinished: Boolean = false, onAudio: List<String> = emptyList(), onEnd: List<String> = listOf("""{"event":"session.end"}"""),
        upgrade: Boolean = true, status: Int = 500, drop: Boolean = false,
    ): Listener {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                assertEquals("key", request.headers["api-subscription-key"])
                assertEquals("codemix", request.url.queryParameter("mode"))
                if (!upgrade) return MockResponse(code = status, body = "{}")
                return MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    var started = false
                    override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send("""{"event":"session.begin"}""") }
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        if (started) return
                        started = true
                        onAudio.forEach(webSocket::send)
                        if (drop) webSocket.close(1011, null)
                    }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
                    override fun onMessage(webSocket: WebSocket, text: String) { if ("end" in text) onEnd.forEach(webSocket::send) }
                }).build()
            }
        }
        server.start()
        val client = SarvamClient({ "key" }, server.url("").toString().trimEnd('/'))
        return Listener(
            mic, { client.live(listOf("WhatsApp"), it) }, { uploads++; "from the recording" }, { asked += it; unfinished },
            giveUpAfter = 300.milliseconds, extraWait = 300.milliseconds,
        )
    }

    private fun Listener.run(tapAfter: Long? = null) = runBlocking {
        withTimeout(5_000) {
            if (tapAfter != null) launch { delay(tapAfter); finish() }
            listen { words += it }
        }
    }

    @Test fun sendsWhenTheUserStopsTalking() {
        val result = listener(onAudio = listOf("""{"event":"vad.speech_start"}""", """{"event":"transcript.partial","text":"doodh"}""", heard("doodh lana"))).run()
        assertEquals("doodh lana", result)
        assertEquals(listOf("doodh", "doodh lana"), words)
        assertEquals(0, uploads)
    }

    @Test fun waitsForTheRestOfAnUnfinishedSentence() {
        val result = listener(unfinished = true, onAudio = listOf(heard("Mummy ko bolo ki"), """{"event":"vad.speech_start"}""", heard("late ho jaunga"))).run()
        assertEquals("Mummy ko bolo ki late ho jaunga", result)
        assertEquals("asks only once, so it cannot keep the user waiting", 1, asked.size)
    }

    @Test fun anUnfinishedSentenceIsSentIfNothingFollows() =
        assertEquals("Mummy ko bolo ki", listener(unfinished = true, onAudio = listOf(heard("Mummy ko bolo ki"))).run())

    @Test fun tappingSendsWithoutWaitingForAPause() =
        assertEquals("alarm lagao", listener(onAudio = listOf("""{"event":"vad.speech_start"}"""), onEnd = listOf(heard("alarm lagao"), """{"event":"session.end"}""")).run(tapAfter = 400))

    @Test fun silenceGivesUp() {
        assertNull(listener().run())
        assertEquals(0, uploads)
    }

    @Test fun aDroppedConnectionUsesTheRecording() {
        val result = listener(onAudio = listOf("""{"event":"transcript.partial","text":"half a"}"""), drop = true).run(tapAfter = 500)
        assertEquals("from the recording", result)
        assertEquals(1, uploads)
    }

    @Test fun aServerWithoutLiveSpeechUsesTheRecording() =
        assertEquals("from the recording", listener(upgrade = false).run(tapAfter = 500))

    @Test fun aRejectedKeyIsReportedStraightAway() {
        val error = assertThrows(SarvamException::class.java) { listener(upgrade = false, status = 403).run() }
        assertTrue(error.message!!, "API key" in error.message!!)
    }

    @Test fun aRejectedKeyInsideTheSessionIsReportedToo() {
        val error = assertThrows(SarvamException::class.java) {
            listener(onAudio = listOf("""{"event":"error","code":"invalid_subscription_key","is_fatal":true,"message":"no"}""")).run()
        }
        assertEquals(401, error.status)
    }

    @Test fun smallErrorsDoNotEndTheSession() =
        assertEquals("ok", listener(onAudio = listOf("""{"event":"error","code":"chunk_too_large","is_fatal":false}""", heard("ok"))).run())
}
