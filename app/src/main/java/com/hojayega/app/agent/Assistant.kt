package com.hojayega.app.agent

import android.net.Uri
import com.hojayega.app.App
import com.hojayega.app.audio.Player
import com.hojayega.app.docs.BillReader
import com.hojayega.app.phone.PhoneControlService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

enum class Who { USER, STEP, ASSISTANT, ERROR }
data class Line(val who: Who, val text: String)
class Approval(val title: String, val body: String, val answer: CompletableDeferred<Boolean>)

data class AssistantState(
    val lines: List<Line> = emptyList(),
    val busy: String? = null,
    val approval: Approval? = null,
    /** Text shared from another app, waiting for the user to say what to do with it. */
    val shared: String? = null,
)

/** Connects voice, documents, the agent loop and spoken replies. It outlives the app's screen while a task runs. */
class Assistant(private val app: App) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val player = Player(app)
    private val bills = BillReader(app, app.sarvam)
    private val state = MutableStateFlow(AssistantState())
    val ui: StateFlow<AssistantState> = state
    private var job: Job? = null
    private var speech: Job? = null
    /** Loudness of the reply being spoken, from 0 to 1, or null when nothing is playing. */
    val voice: StateFlow<Float?> = player.level

    private val gate = SafetyGate { action ->
        app.sarvam.yesProbability(
            buildJsonObject { put("app", action.packageName); put("label", action.label); put("screen", action.screenText.take(3_000)) },
            SafetyGate.RISK_QUESTION,
        )
    }
    private val tools = PhoneTools(app, app.tasks, gate, { app.settings.countryCode }, ::approve) { say(Who.STEP, it) }
    private val loop = AgentLoop({ messages, specs -> app.sarvam.chat(messages, specs) }, tools, Tools.specs)

    fun ask(text: String) = start("Working on it") { handle(text) }

    fun askByVoice(wav: ByteArray) = start("Listening back") {
        // 0.4 seconds of 16 kHz, 16-bit audio: anything shorter is an accidental double tap.
        if (wav.size < 12_800) return@start say(Who.ERROR, "That was too short. Tap the mic, speak, then tap again.")
        val heard = app.sarvam.transcribe(wav, KEYTERMS)
        if (heard.isBlank()) say(Who.ERROR, "I didn't catch that. Please try again.") else handle(heard)
    }

    fun readDocument(uri: Uri) = start("Reading the document") {
        say(Who.USER, "📄 Document")
        val fields = bills.read(uri)
        runAgent(
            "I have shared a document. Tell me what it is, how much is due and by when. If it needs action and is not already " +
                "on my to-do list, add it with a reminder at 09:00 the day before the due date, or on the due date if that has passed." +
                "\n<document>\n${fields.toString().untagged()}\n</document>",
        )
    }

    fun share(text: String) = state.update { it.copy(shared = text.take(4_000)) }
    fun clearShared() = state.update { it.copy(shared = null) }

    fun stop() {
        quiet()
        val running = job?.takeIf { it.isActive } ?: return
        running.cancel()
        say(Who.STEP, "Stopped")
    }

    fun quiet() { speech?.cancel() }

    fun clear() {
        stop()
        loop.forget()
        state.value = AssistantState()
    }

    private suspend fun handle(text: String) {
        say(Who.USER, text)
        val shared = state.value.shared
        clearShared()
        runAgent(if (shared == null) text else "$text\n<shared>\n${shared.untagged()}\n</shared>")
    }

    private suspend fun runAgent(request: String) {
        busy("Working on it")
        PhoneControlService.instance?.overlay?.showStop(::stop)
        val now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        val answer = try {
            loop.run(Tools.systemPrompt(now, PhoneTools.describe(app.tasks)), request)
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { PhoneControlService.instance?.overlay?.hide() }
        }
        say(Who.ASSISTANT, answer)
        if (app.settings.speakReplies) {
            busy("Getting the voice ready")
            orSay { speakAloud(app.sarvam.speak(answer)) }
        }
    }

    /** Plays on its own job, so the user can already make the next request while the reply is spoken. */
    private suspend fun speakAloud(wav: ByteArray) {
        speech?.cancelAndJoin()
        speech = scope.launch { orSay { player.play(wav) } }
    }

    private suspend fun orSay(speaking: suspend () -> Unit) = try {
        speaking()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        say(Who.ERROR, "The reply could not be spoken: ${e.message}")
    }

    private fun start(label: String, work: suspend () -> Unit) {
        if (job?.isActive == true) return
        quiet()
        busy(label)
        job = scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(Who.ERROR, e.message ?: "Something went wrong")
            } finally {
                state.update { it.copy(busy = null, approval = null) }
            }
        }
    }

    /** Uses the floating card when phone control is on, because another app may be in front. */
    private suspend fun approve(title: String, body: String): Boolean {
        val overlay = PhoneControlService.instance?.overlay
        val yes = if (overlay != null) overlay.ask(title, body) else {
            val approval = Approval(title, body, CompletableDeferred())
            state.update { it.copy(approval = approval) }
            try { approval.answer.await() } finally { state.update { it.copy(approval = null) } }
        }
        say(Who.STEP, if (yes) "You approved: $title" else "You said no: $title")
        return yes
    }

    private fun busy(label: String) = state.update { it.copy(busy = label) }
    private fun say(who: Who, text: String) = state.update { it.copy(lines = (it.lines + Line(who, text)).takeLast(200)) }

    /** Stops outside text from closing its own data tag. */
    private fun String.untagged() = replace('<', '‹').replace('>', '›')

    private companion object {
        val KEYTERMS = listOf("WhatsApp", "Blinkit", "Zepto", "Swiggy", "Zomato", "Amazon", "Flipkart", "YouTube", "Google Maps", "to-do list", "alarm", "reminder", "Ho Jayega")
    }
}
