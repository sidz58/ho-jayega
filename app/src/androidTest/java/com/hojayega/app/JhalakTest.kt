package com.hojayega.app

import android.content.Intent
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hojayega.app.audio.Recorder
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.ui.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.*
import org.junit.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** The reels against a fake Sarvam server. It empties the to-do list, so it only runs on an emulator. */
@RunWith(AndroidJUnit4::class)
class JhalakTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val app = App.of(instrumentation.targetContext)
    private val server = MockWebServer()
    private val real = app.sarvam
    private val written = CopyOnWriteArrayList<String>()
    private val spoken = CopyOnWriteArrayList<String>()
    @Volatile private var broken = false

    private fun call(name: String, args: String) =
        """{"choices":[{"message":{"content":null,"tool_calls":[{"id":"1","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]}}]}"""

    @Before fun start() {
        assumeTrue("only on an emulator", Build.HARDWARE == "ranchu")
        app.settings.setWakeOn(false)
        app.settings.reelSound = true
        app.tasks.tasks.value.forEach { app.tasks.delete(it.id) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (broken) return MockResponse(code = 500, body = "{}")
                val sent = request.body?.utf8().orEmpty()
                return MockResponse(body = when (request.url.encodedPath) {
                    "/v2/chat/completions" -> if ("make_reel" in sent) {
                        val (todo, scene) = SCENES.entries.first { "To-do: \\\"${it.key}\\\"" in sent }
                        written += todo
                        call("make_reel", """{"line":"$todo: कल सुबह वाला मैं बोल रहा हूँ। बस अभी शुरू कर लो!","scene":"$scene"}""")
                    } else call("suggest_start", """{"step":"बस शुरू करो।","minutes":5,"leaves":false}""")
                    "/v2/systemone" -> """{"answers":{"q":{"choice":"USER","probabilities":{"USER":0.9}}}}"""
                    "/text-to-speech" -> { spoken += sent; """{"audios":["$WAV"]}""" }
                    else -> return MockResponse(code = 404)
                })
            }
        }
        server.start()
        app.sarvam = SarvamClient({ "test" }, server.url("").toString().trimEnd('/'), pollMillis = 10)
        app.assistant.clear()
    }

    @After fun finish() {
        app.assistant.clear()
        app.sarvam = real
        if (server.started) server.close()
    }

    private fun await(what: String, condition: () -> Boolean) = runBlocking {
        assertNotNull("Timed out: $what", withTimeoutOrNull(20_000) { while (!condition()) delay(50); true })
    }
    private fun openJhalak() {
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        await("the app opens") { app.visible.value }
        automation.press("Jhalak")
    }
    private fun swipeUp() { automation.shell("input swipe 500 1500 500 500 150"); Thread.sleep(1_200) }
    private fun photograph(name: String) { automation.shell("screencap -p /data/local/tmp/$name.png") }
    private fun task(id: Int) = app.tasks.tasks.value.first { it.id == id }

    @Test fun reelsAreSpokenSkippedFinishedMovedAndDone() {
        val now = LocalDateTime.now()
        val (gym, study, bill) = listOf("Gym", "Chapter 3", "Bijli bill").mapIndexed { i, text -> app.tasks.add(text, now.minusHours(5L - i), "voice") }
        app.tasks.add("Mummy", null, "voice")
        app.tasks.add("Kapde", now.plusDays(1), "voice")
        openJhalak()
        await("two reels are made ahead, and spoken") { written.size == 3 && spoken.size == 3 }
        await("the first one is heard") { app.assistant.voice.value != null }
        Thread.sleep(2_500)
        assertEquals("the fourth waits for a swipe", 3, written.size)

        automation.press("Done")
        await("ticked off") { task(gym.id).done }
        await("the fourth is made") { "Mummy" in written }
        assertFalse("a to-do for tomorrow has no reel", "Kapde" in written)
        automation.press("Later")
        await("moved to tomorrow") { task(study.id).postponed == 1 && task(study.id).dueAt!!.isAfter(now.plusHours(12)) }

        automation.press("Do it now")
        await("the round starts with this to-do") { app.assistant.ui.value.round?.question != null }
        assertEquals(bill.text, app.assistant.ui.value.round?.task)
        automation.press("Done")
        await("done") { task(bill.id).done && app.assistant.ui.value.round == null }
        await("back at the reels, which are kept") { app.assistant.voice.value != null && app.assistant.ui.value.busy == null }
        Thread.sleep(4_000)
        automation.press("Show as list")
        automation.press("Show as reels")
        assertEquals("nothing was made twice", written.distinct(), written.toList())
    }

    @Test fun withoutAConnectionTheToDoIsStillThere() {
        broken = true
        val gym = app.tasks.add("Gym", null, "voice")
        openJhalak()
        Thread.sleep(6_000)
        photograph("jhalak_broken")
        automation.press("Done")
        await("ticked off") { task(gym.id).done }
    }

    @Test fun everySceneIsDrawn() {
        SCENES.keys.forEach { app.tasks.add(it, null, "voice") }
        openJhalak()
        for ((i, scene) in SCENES.values.withIndex()) {
            Thread.sleep(2_000)
            photograph("jhalak_${i}_$scene")
            swipeUp()
        }
        photograph("jhalak_end")
        automation.press("See the full list")
        automation.press("Show as reels")
    }

    private companion object {
        val SCENES = linkedMapOf(
            "Mummy" to "CALL", "Landlord" to "MESSAGE", "Chapter 3" to "STUDY", "Gym" to "MOVE",
            "Doodh" to "SHOP", "Kapde" to "HOME", "Bijli bill" to "MONEY", "Kuch bhi" to "OTHER",
        )
        val WAV: String = Base64.getEncoder().encodeToString(Recorder.wav(ByteArray(32_000) { if (it % 2 == 1) (20 * Math.sin(it / 40.0)).toInt().toByte() else 0 }))
    }
}
