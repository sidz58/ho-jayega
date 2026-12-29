package com.hojayega.app

import android.Manifest.permission.*
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentProviderOperation
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hojayega.app.agent.Choice
import com.hojayega.app.agent.Who
import com.hojayega.app.audio.Mic
import com.hojayega.app.audio.Recorder
import com.hojayega.app.phone.Contacts
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.tasks.ReminderReceiver
import com.hojayega.app.tasks.Reminders
import com.hojayega.app.ui.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import mockwebserver3.*
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Base64

/** A real round of "Nipta do" against a fake Sarvam server. It places a call and empties the to-do list, so it only runs on an emulator. */
@RunWith(AndroidJUnit4::class)
class NiptaDoTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val app = App.of(instrumentation.targetContext)
    private val server = MockWebServer()
    private val real = app.sarvam to app.mic
    private val speech = ArrayDeque<String>()
    private val answers = mutableMapOf<String, String>()
    private val chats = mutableListOf<String>()
    private var agent: (String) -> String = { says("ठीक है।") }
    private val state get() = app.assistant.ui.value
    private val audio = app.getSystemService(AudioManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)

    @Before fun start() {
        assumeTrue("only on an emulator", Build.HARDWARE == "ranchu")
        listOf(RECORD_AUDIO, READ_CONTACTS, CALL_PHONE, POST_NOTIFICATIONS).forEach { automation.grantRuntimePermission(app.packageName, it) }
        app.settings.setWakeOn(false)
        app.tasks.tasks.value.forEach { app.tasks.delete(it.id) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = when (request.url.encodedPath) {
                    "/speech-to-text-realtime/ws" -> return MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                        var pieces = 0
                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            if (++pieces == 12) speech.removeFirstOrNull()?.let { webSocket.send("""{"event":"transcript.final","text":"$it"}""") }
                        }
                    }).build()
                    "/v2/systemone" -> {
                        val text = request.body!!.utf8()
                        // Matches on what was said or the to-do itself, never on the question.
                        val about = Json.parseToJsonElement(text).jsonObject["state"]!!.jsonObject.let { it["answer"] ?: it["todo"] }?.jsonPrimitive?.content
                        val choice = answers[about]
                        if (choice == null) """{"answers":{"q":{"noul":0.1}}}"""
                        else """{"answers":{"q":{"choice":"$choice","probabilities":{"$choice":0.9}}}}"""
                    }
                    "/v2/chat/completions" -> request.body!!.utf8().let { chats += it; agent(it) }
                    "/text-to-speech" -> """{"audios":["${Base64.getEncoder().encodeToString(Recorder.wav(ByteArray(8_000)))}"]}"""
                    else -> return MockResponse(code = 404)
                }
                return MockResponse(body = body)
            }
        }
        server.start()
        app.mic = object : Mic {
            override val level = MutableStateFlow(0.4f)
            override fun stop() = Unit
            override suspend fun stream(maxBytes: Long, onChunk: (ByteArray) -> Unit) { while (true) { onChunk(ByteArray(3_200)); delay(50) } }
        }
        app.sarvam = SarvamClient({ "test" }, server.url("").toString().trimEnd('/'), pollMillis = 10)
        app.assistant.clear()
        openApp()
    }

    @After fun finish() {
        app.assistant.clear()
        app.sarvam = real.first; app.mic = real.second
        if (server.started) server.close()
    }

    private fun openApp() {
        instrumentation.targetContext.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("the app opens") { app.visible.value }
    }

    private fun says(text: String) = """{"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(text)}}}]}"""
    private fun calls(name: String, args: String) =
        """{"choices":[{"message":{"content":null,"tool_calls":[{"id":"1","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]}}]}"""

    private fun lastMessage(body: String) = Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content

    private fun start(step: String, minutes: Int, leaves: Boolean = false) = calls("suggest_start", """{"step":"$step","minutes":$minutes,"leaves":$leaves}""")

    private fun await(what: String, seconds: Int = 15, condition: () -> Boolean) = runBlocking {
        val happened = withTimeoutOrNull(seconds * 1_000L) { while (!condition()) delay(40); true }
        assertNotNull("$what, but was $state", happened)
    }

    private fun photograph(name: String) {
        Thread.sleep(700)
        File(app.getExternalFilesDir(null), "$name.png").outputStream().use { automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** Taps are ignored just after a new to-do appears. */
    private fun choose(choice: Choice) { Thread.sleep(550); app.assistant.choose(choice) }
    private fun task(id: Int) = app.tasks.tasks.value.first { it.id == id }

    private fun addMummy(): String {
        automation.adoptShellPermissionIdentity(WRITE_CONTACTS, READ_CONTACTS)
        try {
            val data = ContactsContract.Data.CONTENT_URI
            fun row(type: String, column: String, value: String) = ContentProviderOperation.newInsert(data)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0).withValue(ContactsContract.Data.MIMETYPE, type).withValue(column, value).build()
            app.contentResolver.applyBatch(ContactsContract.AUTHORITY, arrayListOf(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null).withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build(),
                row(StructuredName.CONTENT_ITEM_TYPE, StructuredName.DISPLAY_NAME, "Mummy Test"),
                row(Phone.CONTENT_ITEM_TYPE, Phone.NUMBER, "5550142"),
            ))
        } finally {
            automation.dropShellPermissionIdentity()
        }
        return Contacts.search(app, listOf("Mummy Test")).first().id
    }

    @Test fun aRoundWithACallTheGymAndStudying() {
        val contact = addMummy()
        val call = app.tasks.add("Mummy को call करना", LocalDateTime.now().minusDays(1), "voice")
        val gym = app.tasks.add("Gym जाना", LocalDateTime.now().minusHours(1), "voice")
        val study = app.tasks.add("Chapter 3 पढ़ना", LocalDateTime.now().minusMinutes(2), "voice")
        val bill = app.tasks.add("Bijli ka bill", LocalDateTime.now().minusMinutes(1), "voice")
        val planned = app.tasks.add("Gas book करना", LocalDate.now().plusDays(1).atTime(17, 0), "voice")
        val tomorrow = LocalDate.now().plusDays(1).atTime(8, 0)
        answers += mapOf(call.text to "APP", gym.text to "USER", study.text to "USER", bill.text to "USER", "haan ho gayi" to "DONE", "kal subah karunga" to "LATER")
        agent = { body ->
            when {
                "suggest_start" in body -> if ("To-do: Gym" in body) start("Gym bag उठा लीजिए।", 75, leaves = true) else start("बस किताब खोल लीजिए।", 25)
                "add_task" !in body -> calls("reschedule_task", """{"id":99,"due":"$tomorrow"}""")
                "call_contact\\\"" in body || "\"tool_call_id\"" in body -> says("Call लगा दी है।")
                else -> calls("call_contact", """{"contact_id":"$contact"}""")
            }
        }
        speech += "haan ho gayi"
        app.assistant.niptaDo()

        // The call waits for a tap.
        await("approval") { state.approval != null }
        assertEquals(1 to 4, state.round!!.let { it.number to it.total })
        Thread.sleep(1_500)
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
        state.approval!!.answer.complete(true)
        await("the call starts") { audio.mode != AudioManager.MODE_NORMAL }
        Thread.sleep(1_500)
        assertNull("quiet during the call", state.round!!.question)
        assertFalse(task(call.id).done)
        automation.shell("input keyevent KEYCODE_ENDCALL")
        await("asks after the call") { state.round?.question == "बात हो गई?" }
        if (!app.visible.value) openApp()
        if (state.hearing == null) app.assistant.listen()
        await("the call is ticked off") { task(call.id).done }

        // The gym: no countdown on the phone, but a reminder that asks afterwards.
        await("a first step") { "bag" in state.round?.question.orEmpty() }
        assertEquals(listOf(Choice.GO) + com.hojayega.app.agent.Nipta.ALWAYS, state.round!!.choices)
        await("the microphone opens by itself") { state.hearing != null }
        photograph("round_question")
        choose(Choice.GO)
        await("a reminder in 75 minutes") { task(gym.id).dueAt?.isAfter(LocalDateTime.now().plusMinutes(73)) == true }
        assertEquals("starting is not putting it off", 0, task(gym.id).postponed)

        // Studying: a countdown that suits it, and then it is done.
        await("a time for studying") { "25 मिनट" in state.round?.question.orEmpty() }
        automation.press("Start 25 min")
        await("a countdown") { state.round?.countdown != null }
        assertNull("the microphone is off meanwhile", state.hearing)
        assertEquals(25 * 60_000L, state.round!!.countdown!!.length)
        photograph("round_countdown")
        app.assistant.finishCountdown()
        await("asks how it went") { state.round?.question != null }
        assertTrue(Choice.MORE in state.round!!.choices)
        choose(Choice.DONE)
        await("studying is ticked off") { task(study.id).done }

        // The bill is due now. It gets a new time, said out loud. What is planned for tomorrow is not part of the round.
        speech += "kal subah karunga"
        await("the end", 25) { state.round == null && state.busy == null }
        assertEquals(tomorrow, task(bill.id).dueAt)
        assertEquals(1, task(bill.id).postponed)
        assertEquals("left alone", planned.due, task(planned.id).due)
        assertEquals("4 में से 2 काम हो गए, 1 शुरू हो गया, 1 बाद के लिए रखा।", state.lines.last().text)
        assertTrue(state.lines.toString(), state.lines.none { it.who == Who.ERROR })
        photograph("round_end")
    }

    @Test fun typedAnswersAndStop() {
        val gym = app.tasks.add("Gym जाना", null, "voice")
        app.tasks.add("Kapde", null, "voice")
        answers += mapOf(gym.text to "USER", "ho gaya bhai" to "DONE") // the second one is unclear
        agent = { start("बस जूते पहन लीजिए।", 5) }
        Thread.sleep(1_000)
        photograph("home_due")
        automation.press("Jhalak")
        automation.press("Show as list")
        photograph("todos_due")
        automation.press("Nipta do (2 today)")
        await("a question") { state.round?.question != null }
        app.assistant.ask("ho gaya bhai")
        await("done") { task(gym.id).done }
        await("asks who should do it") { Choice.APP in state.round?.choices.orEmpty() && state.round?.question != null }
        app.assistant.stop()
        await("the round ends") { state.round == null && state.busy == null }
        assertEquals("2 में से 1 काम हो गया, 1 अभी pending है।", state.lines.last().text)
    }

    @Test fun startsByVoiceAndOffersToDropWhatIsAlwaysPostponed() {
        val gym = app.tasks.add("Gym जाना", null, "voice")
        repeat(3) { app.tasks.postpone(gym.id, LocalDateTime.now().minusMinutes(5)) }
        answers += gym.text to "USER"
        agent = { if ("suggest_start" in it) start("बस जूते पहन लीजिए।", 1) else calls("clear_pending", "{}") }
        app.assistant.ask("sab nipta do")
        await("offers to drop it") { Choice.DROP in state.round?.choices.orEmpty() }
        assertTrue("an even smaller step", "reluctant" in chats.last())
        choose(Choice.DROP)
        await("it is gone") { app.tasks.tasks.value.isEmpty() }
        await("the end") { state.round == null && state.busy == null }
    }

    @Test fun theMicrophoneOpensAfterAQuestionAndOnlyThen() {
        agent = { if (lastMessage(it) == "Rahul Sharma ko") says("ठीक है, हो गया।") else says("कौन से Rahul को?") }
        speech += "Rahul Sharma ko"
        app.assistant.ask("Rahul ko message karo")
        await("listens") { state.hearing != null }
        await("the answer is used") { state.busy == null && state.lines.lastOrNull()?.text == "ठीक है, हो गया।" }
        Thread.sleep(1_500)
        assertNull("no question, no microphone", state.hearing)
        assertEquals(listOf(Who.USER, Who.ASSISTANT, Who.USER, Who.ASSISTANT), state.lines.map { it.who })

        // A new typed request replaces the wait for an answer.
        app.assistant.ask("Rahul ko phir se message karo")
        await("listens again") { state.hearing != null }
        app.assistant.ask("Rahul Sharma ko")
        await("the new request is handled") { state.hearing == null && state.busy == null && state.lines.last().text == "ठीक है, हो गया।" }
    }

    @Test fun reminderButtons() {
        val gym = app.tasks.add("Gym जाना", LocalDateTime.now().minusMinutes(1), "voice")
        app.tasks.add("Something else", null, "voice")
        answers += gym.text to "USER"
        agent = { start("बस जूते पहन लीजिए।", 5) }
        fun remind(id: Int) {
            app.sendBroadcast(Intent(app, ReminderReceiver::class.java).putExtra(Reminders.EXTRA_TASK, id))
            await("a reminder") { notifications.activeNotifications.any { it.id == id && it.notification.channelId == "reminders" } }
        }
        fun buttons(id: Int) = notifications.activeNotifications.first { it.id == id && it.notification.channelId == "reminders" }.notification.actions
        fun gone(id: Int) = notifications.activeNotifications.none { it.id == id && it.notification.channelId == "reminders" }

        remind(0)
        assertEquals(listOf("Do it with me"), buttons(0).map { it.title })
        remind(gym.id)
        assertEquals(listOf("Do it with me", "In 1 hour", "Done"), buttons(gym.id).map { it.title })
        automation.shell("cmd statusbar expand-notifications")
        Thread.sleep(1_500)
        photograph("reminder")
        automation.shell("cmd statusbar collapse")
        buttons(gym.id)[1].actionIntent.send()
        await("moved by an hour") { task(gym.id).postponed == 1 && task(gym.id).dueAt!!.isAfter(LocalDateTime.now().plusMinutes(58)) }
        await("the reminder leaves") { gone(gym.id) }
        assertNull("nothing starts", state.round)

        // Other apps must not be able to start a round.
        automation.shell("am start -n ${app.packageName}/${MainActivity.NIPTA_DO}")
        Thread.sleep(1_000)
        assertNull(state.round)

        remind(gym.id)
        val now: PendingIntent = buttons(gym.id)[0].actionIntent
        assertTrue(now.isImmutable)
        now.send()
        await("only this to-do") { state.round?.question != null && state.round?.total == 1 && state.round?.task == gym.text }
        assertTrue(gone(gym.id))
        app.assistant.stop()
        await("ends") { state.round == null }

        remind(gym.id)
        buttons(gym.id)[2].actionIntent.send()
        await("ticked off") { task(gym.id).done && gone(gym.id) }
        notifications.cancelAll()
    }
}
