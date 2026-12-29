package com.hojayega.app

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hojayega.app.agent.CallPhase
import com.hojayega.app.audio.Mic
import com.hojayega.app.audio.Player
import com.hojayega.app.audio.Recorder
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.tasks.Calls
import com.hojayega.app.ui.CallActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import mockwebserver3.*
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import okio.ByteString
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.IOException
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis

/** A whole call from tomorrow against a fake Sarvam server: ring, answer, make an excuse, give in, finish, be thanked. */
@RunWith(AndroidJUnit4::class)
class FutureCallDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = App.of(instrumentation.targetContext)
    private val server = MockWebServer()
    private val real = app.sarvam
    private val realMic = app.mic
    private val before = app.tasks.tasks.value.map { it.id }
    private val requests = CopyOnWriteArrayList<String>()
    private val answers = ArrayDeque(listOf("ARGUE", "GIVE_IN"))

    private fun says(text: String) = """{"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(text)}}}]}"""
    private val lines = ArrayDeque(listOf(says("मैं कल वाले आप हूँ। Bill अभी कर लें?"), says("कल भी यही कहा था। अभी करें?")))
    private val wav = Base64.getEncoder().encodeToString(Recorder.wav(ByteArray(8_000)))

    @Before fun start() {
        instrumentation.uiAutomation.shell("pm grant com.hojayega.app android.permission.RECORD_AUDIO")
        instrumentation.uiAutomation.shell("pm grant com.hojayega.app android.permission.POST_NOTIFICATIONS")
        instrumentation.uiAutomation.shell("wm dismiss-keyguard")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requests += path
                val body = when (path) {
                    "/speech-to-text-realtime/ws" -> return MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                        var heard = false
                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            if (heard) return
                            heard = true
                            webSocket.send("""{"event":"transcript.final","text":"kal karunga"}""")
                        }
                    }).build()
                    "/v2/systemone" -> {
                        val sent = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
                        val state = sent["state"]!!.jsonObject
                        val choice = when {
                            "caller" in state -> answers.removeFirst()
                            "todo" in state -> "USER"
                            "answer" in state -> "DONE"
                            else -> null
                        }
                        if (choice == null) """{"answers":{"q":{"noul":0.1}}}"""
                        else """{"answers":{"q":{"choice":"$choice","probabilities":{"$choice":0.95}}}}"""
                    }
                    "/v2/chat/completions" ->
                        if ("suggest_start" in request.body!!.utf8()) {
                            """{"choices":[{"message":{"content":null,"tool_calls":[{"id":"1","type":"function","function":{"name":"suggest_start","arguments":"{\"step\":\"Bill nikal lijiye.\",\"minutes\":5,\"leaves\":false}"}}]}}]}"""
                        } else lines.removeFirst()
                    // A second of silence, in pieces.
                    "/voices/clone/stream" -> return MockResponse.Builder().body(Buffer().write(ByteArray(44_100))).throttleBody(8_192, 100, TimeUnit.MILLISECONDS).build()
                    "/text-to-speech" -> """{"audios":["$wav"]}"""
                    else -> return MockResponse(code = 404, body = path)
                }
                return MockResponse(body = body)
            }
        }
        server.start()
        app.mic = object : Mic {
            override val level = MutableStateFlow(0f)
            override fun stop() = Unit
            override suspend fun stream(maxBytes: Long, onChunk: (ByteArray) -> Unit) { while (true) { onChunk(ByteArray(3_200)); delay(50) } }
        }
        app.sarvam = SarvamClient({ "test" }, server.url("").toString().trimEnd('/'))
        app.settings.voiceId = "svc-test"
    }

    @After fun finish() {
        app.assistant.clear()
        app.settings.voiceId = null
        app.sarvam = real
        app.mic = realMic
        app.tasks.tasks.value.filter { it.id !in before }.forEach { app.tasks.delete(it.id) }
        server.close()
    }

    @Test fun answeringGivingInAndFinishingEndsWithAThankYou() {
        val task = app.tasks.add("Bijli bill bharna", null, "voice")
        instrumentation.targetContext.startActivity(CallActivity.intent(app, task.id))
        instrumentation.uiAutomation.press("Answer")

        runBlocking { withTimeout(30_000) { app.assistant.ui.first { it.call?.phase == CallPhase.THANKS } } }
        val after = app.tasks.tasks.value.first { it.id == task.id }
        assertTrue("the to-do was finished", after.done)
        assertEquals("kal karunga", after.excuse)
        runBlocking { withTimeout(10_000) { app.assistant.ui.first { it.call == null } } }
        assertEquals("the cloned voice spoke both lines and the thank-you", 3, requests.count { it == "/voices/clone/stream" })
    }

    @Test fun soundThatArrivesInPiecesIsPlayedToTheEnd() = runBlocking {
        val player = Player(app)
        // A second of sound that arrives a little slower than it plays, so the speaker runs dry in between.
        val slow = flow { repeat(10) { emit(ByteArray(4_410)); delay(120) } }
        val took = measureTimeMillis { withTimeout(10_000) { player.play(slow, SarvamClient.VOICE_RATE) } }
        // A stalled speaker is only given up on after two more seconds, so the upper limit catches that.
        assertTrue("1.2 s of arriving sound took $took ms", took in 1_000..2_800)
        // Less than the speaker's buffer holds must still play and return.
        val short = measureTimeMillis { withTimeout(5_000) { player.play(flowOf(ByteArray(100)), SarvamClient.VOICE_RATE) } }
        assertTrue("a moment of sound took $short ms", short < 1_800)
        // What arrived before a failure is played, and then the failure is reported.
        val broken = flow { emit(ByteArray(22_050)); throw IOException("lost") }
        val heard = measureTimeMillis {
            try { player.play(broken, SarvamClient.VOICE_RATE); fail() } catch (e: IOException) { assertEquals("lost", e.message) }
        }
        assertTrue("half a second arrived, $heard ms were played", heard in 500..2_000)
        // Hanging up stops it at once, however much is still to come.
        val endless = flow { while (true) { emit(ByteArray(4_410)); delay(100) } }
        val stopped = measureTimeMillis { withTimeoutOrNull(500) { player.play(endless, SarvamClient.VOICE_RATE) } }
        assertTrue("stopping took $stopped ms", stopped < 1_500)
    }

    @Test fun ringingPostsACallNotification() {
        val task = app.tasks.add("Gym", null, "voice")
        val manager = app.getSystemService(NotificationManager::class.java)
        Calls.ring(app, task.id)
        runBlocking { withTimeout(5_000) { while (manager.activeNotifications.none { it.id == Calls.NOTIFICATION }) delay(100) } }
        manager.cancel(Calls.NOTIFICATION)
    }
}
