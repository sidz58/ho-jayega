package com.hojayega.app.agent

import android.Manifest.permission.RECORD_AUDIO
import android.app.KeyguardManager
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.util.Log
import com.hojayega.app.App
import com.hojayega.app.audio.Player
import com.hojayega.app.docs.BillReader
import com.hojayega.app.phone.PhoneControlService
import com.hojayega.app.sarvam.Language
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.ui.CallActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import java.io.IOException
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

enum class Who { USER, STEP, ASSISTANT, ERROR }
data class Line(val who: Who, val text: String)
class Approval(val title: String, val body: String, val answer: CompletableDeferred<Boolean>)

data class AssistantState(
    val lines: List<Line> = emptyList(),
    val busy: String? = null,
    /** The words heard so far, or null when the app is not listening. */
    val hearing: String? = null,
    val approval: Approval? = null,
    /** Text shared from another app, waiting for the user to say what to do with it. */
    val shared: String? = null,
    /** Where "Nipta do" is, or null when it is not running. */
    val round: Round? = null,
    /** The call from tomorrow that is going on, or null. */
    val call: Call? = null,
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
    /** Only the part of [job] that uses the microphone. */
    private var ears: Job? = null
    /** True when the reply was a question and only the user's answer is missing. A new request may take over then. */
    @Volatile private var waiting = false
    /** Loudness of the reply being spoken, from 0 to 1, or null when nothing is playing. */
    val voice: StateFlow<Float?> = player.level

    /** The language the user last used, Hindi until they use another script. */
    @Volatile private var spoken = Language.HINDI
    internal val language: Language get() = app.settings.language ?: spoken

    /** The app's own fixed sentences are in Hindi, so they are translated for everyone else. */
    internal suspend fun localize(text: String): String = if (language == Language.HINDI) text else try {
        app.sarvam.translate(text, language.code)
    } catch (e: IOException) {
        text
    }

    private val gate = SafetyGate { action ->
        app.sarvam.yesProbability(
            buildJsonObject { put("app", action.packageName); put("label", action.label); put("screen", action.screenText.take(3_000)) },
            SafetyGate.RISK_QUESTION,
        )
    }
    private val tools = PhoneTools(app, app.tasks, gate, { app.settings.countryCode }, ::approve) { say(Who.STEP, it) }
    private val round = NiptaRound(app, this, tools)
    private val loop = AgentLoop({ messages, specs -> app.sarvam.chat(messages, specs) }, { name, args ->
        when {
            state.value.round != null -> round.runTool(name, args)
            name == "clear_pending" -> throw StartRound()
            else -> tools.run(name, args).also {
                if (name == "reschedule_task") keepExcuse(args)
                if (name == "call_contact" && it != PhoneTools.DECLINED && !it.startsWith("Error")) calling = true
            }
        }
    }, Tools.specs)

    @Volatile private var lastWords = ""
    /** True once a request has placed a phone call. Its reply is only shown, so that the app does not talk into the call. */
    @Volatile private var calling = false

    /** What was said while putting a to-do off is quoted back by tomorrow's you. */
    private fun keepExcuse(args: JsonObject) {
        val id = (args["id"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return
        app.tasks.setExcuse(id, lastWords)
    }

    /** Leaves the agent loop, because a round of "Nipta do" runs the loop itself. */
    private class StartRound : Exception()

    fun ask(text: String) {
        if (state.value.round != null) round.type(text) else start(WORKING) { handle(text) }
    }

    /** "Nipta do": goes through what is pending, or only through one to-do. */
    fun niptaDo(only: Int? = null) = start(WORKING) { round.run(only) }
    fun choose(choice: Choice) = round.choose(choice)

    // The call from tomorrow

    fun answerCall(taskId: Int) = start(null, takeOver = true) {
        val task = FutureCall.pick(app.tasks.pending(), taskId) ?: return@start
        state.update { it.copy(call = Call(task.id, task.text)) }
        when (FutureCall(PhoneCall(app, this)).talk(task)) {
            FutureCall.End.DO_IT -> carryOut(task.id)
            FutureCall.End.DONE -> { tools.run("complete_task", buildJsonObject { put("id", task.id) }); thank(task.id) }
            FutureCall.End.BYE -> Unit
        }
    }

    /** The user gave in with a tap. */
    fun doItNow(taskId: Int) = start(null, takeOver = true) {
        val task = app.tasks.pending().firstOrNull { it.id == taskId } ?: return@start
        state.update { it.copy(call = Call(task.id, task.text)) }
        carryOut(taskId)
    }

    fun hangUp() {
        if (state.value.call != null) job?.cancel()
    }

    private suspend fun carryOut(taskId: Int) {
        showCall(null, CallPhase.DOING)
        round.run(taskId)
        thank(taskId)
    }

    /** Only a to-do that really got done earns the thank-you. */
    private suspend fun thank(taskId: Int) {
        val task = app.tasks.tasks.value.firstOrNull { it.id == taskId && it.done } ?: return
        speech?.join()
        val line = localize("Thank you. मेरी सुबह बदल गई।")
        state.update { it.copy(call = Call(task.id, task.text, line, CallPhase.THANKS)) }
        say(Who.ASSISTANT, line)
        app.startActivity(CallActivity.intent(app, task.id, live = true))
        speakAsFuture(line)
        delay(2_000)
    }

    internal fun showCall(line: String?, phase: CallPhase) =
        state.update { it.copy(call = it.call?.copy(line = line ?: it.call.line, phase = phase), busy = null) }

    /** In the user's own voice when they have recorded one, otherwise in Bulbul's. */
    internal suspend fun speakAsFuture(text: String) = orSay {
        val voice = app.settings.voiceId
        if (voice != null) {
            var started = false
            try {
                player.play(app.sarvam.streamAs(voice, text, language.code).onEach { started = true }, SarvamClient.VOICE_RATE)
                return@orSay
            } catch (e: IOException) {
                say(Who.ERROR, "Your voice could not be used: ${e.message}")
                if (started) return@orSay // part of the line was heard, so saying all of it again would only confuse
            }
        }
        player.play(app.sarvam.speak(text, language))
    }
    fun finishCountdown() = round.finishCountdown()

    /** Listens until the user stops talking, then does what they asked. A [woken] app may have misheard its name, so silence is fine. */
    fun listen(woken: Boolean = false) {
        if (state.value.hearing != null) return
        if (state.value.round != null) { // the answer to its question
            speech?.cancel()
            return round.listenAgain()
        }
        start(null) {
            Log.i(TAG, if (woken) "woken by the name" else "mic tapped")
            val request = hear()
            Log.i(TAG, "heard ${request?.split(' ')?.size ?: 0} words") // the count only, never the words
            if (request != null) handle(request)
            else if (!woken) say(Who.ERROR, "I didn't hear anything. Tap the mic and try again.")
        }
    }

    /** Opens the microphone until the user stops talking. Returns null when they say nothing. */
    internal suspend fun hear(): String? = coroutineScope {
        state.update { it.copy(hearing = "", busy = null) }
        val listening = async {
            Listener(
                app.mic,
                live = { app.sarvam.live(KEYTERMS, it) },
                transcribe = { app.sarvam.transcribe(it, KEYTERMS) },
                unfinished = ::soundsUnfinished,
            ).listen { words -> state.update { it.copy(hearing = words) } }
        }
        ears = listening
        var words: String? = null
        try {
            words = listening.await()
        } catch (e: CancellationException) {
            ensureActive() // only the microphone was switched off
        } finally {
            state.update { it.copy(hearing = null, busy = if (words != null) WORKING else null) }
        }
        words
    }

    /** Whether the microphone may open by itself. The user has to be there, and has to see that it is on. */
    internal fun mayListen(): Boolean {
        val seen = app.visible.value || app.settings.wakeOn.value && PhoneControlService.instance != null
        return seen && app.settings.speakReplies && !app.inCall() && !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
            app.checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED
    }

    /** Sends what has been said so far, without waiting for a pause. */
    fun finishListening() = app.mic.stop()

    fun cancelListening() {
        if (state.value.hearing != null) (if (state.value.round != null || state.value.call != null) ears else job)?.cancel()
    }

    /** Prism decides whether a pause was only a pause. If it is slow or unavailable, the request is sent as it is. */
    private suspend fun soundsUnfinished(words: String) = judge(UNFINISHED_QUESTION) { put("said", words) }

    /** Whether the user was ending the conversation, so that a polite question in [reply] must not open the microphone again. */
    private suspend fun saidGoodbye(words: String, reply: String) = judge(GOODBYE_QUESTION) { put("said", words); put("reply", reply) }

    /** Prism's answer to a yes or no question. It counts as no when Prism is slow or unavailable. */
    private suspend fun judge(question: String, about: JsonObjectBuilder.() -> Unit) = try {
        withTimeout(1_200) { app.sarvam.yesProbability(buildJsonObject(about), question) } > 0.7
    } catch (e: TimeoutCancellationException) {
        false
    } catch (e: IOException) {
        false
    }

    fun readDocument(uri: Uri) = start("Reading the document") {
        say(Who.USER, "📄 Document")
        val fields = bills.read(uri)
        converse(
            "I have shared a document. Tell me what it is, how much is due and by when. If it needs action and is not already " +
                "on my to-do list, add it with a reminder at 09:00 the day before the due date, or on the due date if that has passed." +
                "\n<document>\n${fields.toString().untagged()}\n</document>",
        )
    }

    fun share(text: String) = state.update { it.copy(shared = text.take(4_000)) }
    fun clearShared() = state.update { it.copy(shared = null) }

    fun stop() {
        if (state.value.round != null) return round.choose(Choice.STOP)
        quiet()
        val running = job?.takeIf { it.isActive } ?: return
        running.cancel()
        say(Who.STEP, "Stopped")
    }

    /** Stops the voice, and does not wait for an answer to what it was asking. */
    fun quiet() {
        speech?.cancel()
        if (waiting) job?.cancel()
    }

    fun clear() {
        speech?.cancel()
        job?.cancel()
        loop.forget()
        state.value = AssistantState()
    }

    private suspend fun handle(text: String) {
        say(Who.USER, text)
        lastWords = text
        spoken = Language.of(text, app.sarvam.heard) ?: Language.HINDI
        val shared = state.value.shared
        clearShared()
        try {
            converse(if (shared == null) text else "$text\n<shared>\n${shared.untagged()}\n</shared>")
        } catch (e: StartRound) {
            round.run(null)
        }
    }

    /** Works on [request]. When the reply is a question, the microphone opens for the answer, and so on. */
    private suspend fun converse(request: String) {
        var words = request
        while (true) {
            calling = false
            val answer = work(words)
            reply(answer, aloud = !calling)
            if (calling || !answer.isQuestion() || !mayListen()) return
            waiting = true
            state.update { it.copy(busy = null) }
            if (saidGoodbye(words, answer)) return // the voice still finishes
            speech?.join()
            words = hear() ?: return // no answer is fine, too
            waiting = false
            lastWords = words
            say(Who.USER, words)
        }
    }

    /** Lets the agent work on [request] and returns its answer, without showing it. */
    internal suspend fun work(request: String): String {
        busy(WORKING)
        val now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        return loop.run(Tools.systemPrompt(now, PhoneTools.describe(app.tasks), app.settings.language), request)
    }

    /** Shows [text] and starts speaking it. The voice has its own job, so the next step does not have to wait for it. */
    internal suspend fun reply(text: String, aloud: Boolean = true) {
        say(Who.ASSISTANT, text)
        if (!aloud || !app.settings.speakReplies || app.inCall()) return
        busy("Getting the voice ready")
        speak(text)
    }

    /** Plays the voice of a reel, unless the app is busy with something else. Cancel the caller to stop it. */
    suspend fun narrate(wav: ByteArray) {
        val now = state.value
        if (now.busy != null || now.hearing != null || now.round != null || now.call != null || app.inCall()) return
        speech?.cancelAndJoin()
        val mine = scope.launch { orSay { player.play(wav) } }
        speech = mine
        try { mine.join() } finally { mine.cancel() }
    }

    internal suspend fun speakAndWait(text: String) {
        if (!app.settings.speakReplies || app.inCall()) return
        speak(text)
        val mine = speech ?: return
        try { mine.join() } finally { mine.cancel() }
    }

    /** Lets the reply before this one finish. */
    private suspend fun speak(text: String) = orSay {
        val wav = app.sarvam.speak(text, language)
        speech?.join()
        speech = scope.launch { orSay { player.play(wav) } }
    }

    private suspend fun orSay(speaking: suspend () -> Unit) = try {
        speaking()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        say(Who.ERROR, "The reply could not be spoken: ${e.message}")
    }

    private fun start(label: String?, takeOver: Boolean = false, work: suspend () -> Unit) {
        val previous = job
        // While the app only waits for an answer, a tap or a typed request takes over.
        if (!takeOver && previous?.isActive == true && (state.value.call != null || !waiting && state.value.hearing == null)) return
        previous?.cancel()
        quiet()
        job = scope.launch {
            // A request that was just stopped clears the state and lets go of the microphone as it ends.
            previous?.join()
            state.update { it.copy(busy = label) }
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(Who.ERROR, e.message ?: "Something went wrong")
            } finally {
                state.update { it.copy(busy = null, hearing = null, approval = null, round = null, call = null) }
                waiting = false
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
        if (!yes) round.declined = true
        say(Who.STEP, if (yes) "You approved: $title" else "You said no: $title")
        return yes
    }

    // How a round of "Nipta do" appears on screen

    internal fun show(round: Round?) = state.update { it.copy(round = round, busy = WORKING) }
    internal fun showQuestion(question: String?, choices: List<Choice>, minutes: Int = 0) {
        if (question != null) say(Who.ASSISTANT, question)
        state.update { it.copy(round = it.round?.copy(question = question, choices = choices, minutes = minutes), busy = if (question == null) WORKING else null) }
    }
    internal fun showCountdown(countdown: Countdown?) =
        state.update { it.copy(round = it.round?.copy(countdown = countdown), busy = if (countdown == null) WORKING else null) }
    internal fun heard(words: String) {
        spoken = Language.of(words, app.sarvam.heard) ?: spoken
        say(Who.USER, words); busy(WORKING)
    }
    internal fun problem(message: String) = say(Who.ERROR, message)

    /** What is said on a call from Future You stays on the call, and only its language is remembered. */
    internal fun noteLanguage(words: String) { spoken = Language.of(words, app.sarvam.heard) ?: spoken }

    internal fun busy(label: String) = state.update { it.copy(busy = label) }
    private fun say(who: Who, text: String) = state.update { it.copy(lines = (it.lines + Line(who, text)).takeLast(200)) }

    private companion object {
        const val WORKING = "Working on it"
        const val TAG = "HoJayega"
        const val UNFINISHED_QUESTION =
            "`said` is a spoken request to a phone assistant, in English or an Indian language. Does it clearly break off in the " +
                "middle, so that the speaker must still say more, as in \"Mummy ko bolo ki\"? Short but complete requests do not count."
        const val GOODBYE_QUESTION =
            "`said` is what a user told a phone assistant in English or an Indian language, and `reply` is its answer. Did the user only end the " +
                "conversation, as in \"thank you\", \"bas\", \"band karo\", \"nahi, kuch nahi\" or \"bye\"? It is no if they also asked for " +
                "something, or if `reply` asks for a detail it needs for a task."
        val KEYTERMS = listOf("WhatsApp", "Blinkit", "Zepto", "Swiggy", "Zomato", "Amazon", "Flipkart", "YouTube", "Google Maps", "to-do list", "alarm", "reminder", "Ho Jayega")
    }
}
