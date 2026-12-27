package com.hojayega.app

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hojayega.app.agent.CallPhase
import com.hojayega.app.audio.Mic
import com.hojayega.app.audio.Recorder
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.tasks.Calls
import com.hojayega.app.ui.CallActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import mockwebserver3.*
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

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
                    "/voices/clone" -> """{"request_id":"r","audio_b64":"$wav"}"""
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
        assertEquals("the cloned voice spoke both lines and the thank-you", 3, requests.count { it == "/voices/clone" })
    }

    @Test fun ringingPostsACallNotification() {
        val task = app.tasks.add("Gym", null, "voice")
        val manager = app.getSystemService(NotificationManager::class.java)
        Calls.ring(app, task.id)
        runBlocking { withTimeout(5_000) { while (manager.activeNotifications.none { it.id == Calls.NOTIFICATION }) delay(100) } }
        manager.cancel(Calls.NOTIFICATION)
    }
}
