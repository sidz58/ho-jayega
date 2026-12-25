package com.hojayega.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.app.UiAutomation
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hojayega.app.agent.Who
import com.hojayega.app.audio.ListeningService
import com.hojayega.app.audio.Mic
import com.hojayega.app.audio.Recorder
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.ui.MainActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import mockwebserver3.*
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Waking the app by name, inside it and behind other apps, with a pretend voice and a fake Sarvam server. */
@RunWith(AndroidJUnit4::class)
class HandsFreeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val app = App.of(instrumentation.targetContext)
    private val server = MockWebServer()
    private val real = Triple(app.sarvam, app.mic, app.wake)
    private val wasOn = app.settings.wakeOn.value
    private val spoken = Channel<Unit>()
    /** How many detectors are waiting for the name right now. */
    private val waiting = MutableStateFlow(0)

    @Before fun start() {
        // A service that is already running would keep the real detector.
        app.settings.setWakeOn(false)
        await("an older service ends") { !serviceRuns() }
        automation.grantRuntimePermission(app.packageName, android.Manifest.permission.RECORD_AUDIO)
        automation.switchOnPhoneControl()
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS } // to see the bubble
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/speech-to-text-realtime/ws" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    var pieces = 0
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        if (++pieces == 4) webSocket.send("""{"event":"transcript.partial","text":"Mera kya kya pending"}""")
                        if (pieces == 70) webSocket.send("""{"event":"transcript.final","text":"Mera kya kya pending hai?"}""")
                    }
                }).build()
                "/v2/systemone" -> MockResponse(body = """{"answers":{"q":{"noul":0.1}}}""")
                "/v2/chat/completions" -> MockResponse.Builder().headersDelay(2, TimeUnit.SECONDS)
                    .body("""{"choices":[{"message":{"role":"assistant","content":"आज सिर्फ़ बिजली का bill बाकी है।"}}]}""").build()
                "/text-to-speech" -> MockResponse(body = """{"audios":["${Base64.getEncoder().encodeToString(Recorder.wav(ByteArray(256_000)))}"]}""")
                else -> MockResponse(code = 404)
            }
        }
        server.start()
        app.mic = object : Mic {
            override val level = MutableStateFlow(0.5f)
            override fun stop() = Unit
            override suspend fun stream(maxBytes: Long, onChunk: (ByteArray) -> Unit) { while (true) { onChunk(ByteArray(3_200)); delay(50) } }
        }
        app.sarvam = SarvamClient({ "test" }, server.url("").toString().trimEnd('/'), pollMillis = 10)
        app.wake = { _, onHeard ->
            waiting.value++
            try { while (true) { spoken.receive(); onHeard() } } finally { waiting.value-- }
        }
        app.assistant.clear()
        automation.shell("am start -n ${app.packageName}/${MainActivity::class.java.name}") // Android may stop an app from opening itself
        await("the app opens") { app.visible.value }
        app.settings.setWakeOn(true)
        instrumentation.runOnMainSync { ListeningService.startIfOn(app) }
    }

    @After fun finish() {
        app.settings.setWakeOn(wasOn)
        app.assistant.clear()
        app.sarvam = real.first; app.mic = real.second; app.wake = real.third
        automation.shell("input keyevent KEYCODE_HOME")
        server.close()
    }

    private fun await(what: String, seconds: Int = 10, condition: () -> Boolean) = runBlocking {
        assertNotNull(what, withTimeoutOrNull(seconds * 1_000L) { while (!condition()) delay(50); true })
    }

    @Suppress("DEPRECATION") // still reports the app's own services
    private fun serviceRuns() = app.getSystemService(ActivityManager::class.java).getRunningServices(20).any { ListeningService::class.java.name == it.service.className }

    private fun sayTheName() = runBlocking { withTimeout(10_000) { spoken.send(Unit) } }

    private fun bubble() = automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }

    private fun photograph(name: String) {
        Thread.sleep(1_200)
        File(app.getExternalFilesDir(null), "$name.png").outputStream().use { automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private val state get() = app.assistant.ui.value

    @Test fun wakesInsideTheApp() {
        await("waiting for the name") { waiting.value == 1 }
        sayTheName()
        await("listening") { state.hearing != null }
        await("lets go of the microphone") { waiting.value == 0 }
        await("a reply", 20) { state.busy == null && state.lines.lastOrNull()?.who == Who.ASSISTANT }
        assertFalse("no bubble over our own app", bubble())
        await("waiting for the name again") { waiting.value == 1 }
    }

    @Test fun wakesOverAnotherAppWithABubble() {
        automation.shell("input keyevent KEYCODE_HOME")
        await("the app is behind") { !app.visible.value }
        await("still waiting for the name") { waiting.value == 1 }
        assertFalse(bubble())
        sayTheName()
        await("the bubble") { bubble() }
        await("live words") { !state.hearing.isNullOrEmpty() }
        photograph("bubble_listening")
        await("working") { state.busy != null }
        photograph("bubble_working")
        await("speaking", 20) { app.assistant.voice.value != null }
        photograph("bubble_reply")
        assertEquals(listOf(Who.USER, Who.ASSISTANT), state.lines.map { it.who })
        await("the bubble leaves", 25) { !bubble() }
        await("waiting for the name again") { waiting.value == 1 }
    }

    @Test fun aRoundInTheBubble() {
        val task = app.tasks.add("Kapde dhona", null, "voice")
        try {
            automation.shell("input keyevent KEYCODE_HOME")
            await("the app is behind") { !app.visible.value }
            app.assistant.niptaDo(task.id)
            await("a question in the bubble") { bubble() && state.round?.question != null }
            await("the microphone opens by itself") { state.hearing != null }
            await("nobody listens for the name") { waiting.value == 0 }
            photograph("bubble_round")
            automation.press("Skip")
            await("the end") { state.round == null && state.busy == null }
            assertFalse(app.tasks.tasks.value.first { it.id == task.id }.done)
        } finally {
            app.tasks.delete(task.id)
        }
    }

    @Test fun restsWhileLockedAndStopsWhenSwitchedOff() {
        await("waiting for the name") { waiting.value == 1 }
        app.wakeTest.value = true
        await("rests during the test in Settings") { waiting.value == 0 }
        app.wakeTest.value = false
        await("resumes") { waiting.value == 1 }
        automation.shell("input keyevent KEYCODE_SLEEP")
        await("rests while the screen is off") { waiting.value == 0 }
        automation.shell("input keyevent KEYCODE_WAKEUP")
        automation.shell("wm dismiss-keyguard")
        await("resumes after unlocking") { waiting.value == 1 }
        app.settings.setWakeOn(false)
        await("stops") { waiting.value == 0 }
        await("the service ends") { !serviceRuns() }
    }
}
