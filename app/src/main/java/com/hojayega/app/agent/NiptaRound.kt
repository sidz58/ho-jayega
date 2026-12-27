package com.hojayega.app.agent

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import com.hojayega.app.App
import com.hojayega.app.sarvam.text
import com.hojayega.app.tasks.Reminders
import com.hojayega.app.tasks.Task
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import java.io.IOException
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** What the screen shows during "Nipta do". [question] is null while the app is working or counting down. */
data class Round(
    val number: Int, val total: Int, val task: String,
    val question: String? = null, val choices: List<Choice> = Nipta.ALWAYS, val minutes: Int = 0, val countdown: Countdown? = null,
)

/** Times are in milliseconds on Android's elapsed-time clock. */
data class Countdown(val endsAt: Long, val length: Long) {
    fun left(now: Long = SystemClock.elapsedRealtime()) = (endsAt - now).coerceAtLeast(0)
}

/** Does what [Nipta] decides, with the assistant's voice, microphone and tools. */
class NiptaRound(private val app: App, private val assistant: Assistant, private val tools: ToolRunner) : Nipta.Actions {
    private val taps = Channel<Choice>(Channel.CONFLATED)
    private val typed = Channel<String>(Channel.CONFLATED)
    private val reopen = Channel<Unit>(Channel.CONFLATED)
    private val early = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var pending: CompletableDeferred<Reply>? = null
    @Volatile private var offered = emptyList<Choice>()
    @Volatile private var shownAt = 0L
    private var rested = false

    /** Set by the assistant while the agent works on a to-do. */
    @Volatile var declined = false
    @Volatile private var called = false

    suspend fun run(only: Int?) {
        val now = LocalDateTime.now()
        val tasks = if (only != null) app.tasks.pending().filter { it.id == only } else Nipta.queue(app.tasks.pending(), now)
        val pending = Nipta.current(app.tasks.pending(), now).size
        Reminders.dismiss(app, only ?: 0)
        if (tasks.isEmpty()) return assistant.reply(assistant.localize(if (only != null) "ये काम पहले ही हो चुका है।" else "आज के लिए कुछ pending नहीं है!"))
        assistant.show(Round(1, tasks.size, tasks.first().text))
        if (tasks.size > 1) assistant.reply(assistant.localize("$pending काम pending हैं। " + if (pending > tasks.size) "पहले ${tasks.size} निपटाते हैं।" else "एक एक करके निपटाते हैं।"))
        val summary = Nipta(this).run(tasks)
        assistant.show(null)
        // For a single to-do that was not done, a spoken score such as "1 अभी pending है" only sounds odd, so it is just shown.
        assistant.reply(assistant.localize(summary.text), aloud = !summary.ended && (summary.total > 1 || summary.done == 1))
    }

    // What the user does on screen

    fun choose(choice: Choice) {
        // Every to-do has these three, so right after a new one appears a tap was meant for the one before it.
        if (choice in Nipta.ALWAYS && SystemClock.elapsedRealtime() - shownAt < 500) return
        val always = choice in Nipta.ALWAYS || choice == Choice.STOP
        if ((always || choice in offered) && pending?.complete(Reply.Picked(choice)) == true) return
        if (always) taps.trySend(choice)
    }
    fun type(words: String) { typed.trySend(words) }
    fun listenAgain() { reopen.trySend(Unit) }
    fun finishCountdown() { early.trySend(Unit) }

    // What a tool call means during a round

    suspend fun runTool(name: String, args: JsonObject): String {
        if (name == "clear_pending") return "Error: you are already going through the to-dos. Work only on the current one."
        if (name == "complete_task" && called) return "Not yet. The app asks the user after the call whether they reached the person."
        return tools.run(name, args).also { if (name == "call_contact" && it != PhoneTools.DECLINED && !it.startsWith("Error")) called = true }
    }

    // Nipta.Actions

    override suspend fun kind(task: Task): Kind = pick(
        buildJsonObject { put("todo", task.text) },
        "`todo` is on the user's to-do list. Who can do it? The assistant is an app on their phone. It can call and WhatsApp their contacts, " +
            "set alarms, make calendar events, open apps, search, and fill a shopping cart. It cannot do anything outside the phone.",
        mapOf(
            Kind.APP.name to "the assistant can do it on the phone, and `todo` already says everything it needs, such as who to call or what to write",
            Kind.NEEDS_DETAIL.name to "the assistant can do it on the phone, but a needed detail is missing, such as which person or what message",
            Kind.USER.name to "only the user can do it, such as exercise, studying, chores or going somewhere",
            Kind.UNSURE.name to "it is not clear what has to be done",
        ),
    )?.let(Kind::valueOf) ?: Kind.UNSURE

    override fun show(number: Int, total: Int, task: Task) {
        if (taps.tryReceive().getOrNull() == Choice.STOP) taps.trySend(Choice.STOP) // an old tap only counts if it was Stop
        shownAt = SystemClock.elapsedRealtime()
        assistant.show(Round(number, total, task.text))
    }

    override suspend fun attempt(task: Task, askFirst: Boolean, detail: String?): Attempt {
        declined = false
        called = false
        val answer = assistant.work(
            buildString {
                append("Do this to-do for me now (id ${task.id}): \"${task.text.untagged()}\". Ignore my other to-dos. ")
                if (detail != null) append("My answer: \"${detail.untagged()}\". ")
                if (askFirst) append("A detail is probably missing. Look it up if you can, otherwise ask me one short question. ")
                append("When a tool result shows that it is done, call complete_task. To call someone, place the call and then stop.")
            },
        )
        val after = app.tasks.tasks.value.firstOrNull { it.id == task.id }
        val ended = when {
            after == null -> Attempt.Dropped
            after.done -> Attempt.Done
            after.postponed > task.postponed -> Attempt.Moved
            else -> null
        }
        return when {
            ended != null -> { assistant.reply(answer); ended }
            declined -> Attempt.Declined
            called -> { waitForCallToEnd(); Attempt.CallEnded }
            answer.isQuestion() -> Attempt.Question(answer)
            else -> Attempt.Unclear(answer)
        }
    }

    /** Android does not say whether anybody answered, only that the phone is busy with a call. */
    private suspend fun waitForCallToEnd() {
        assistant.busy("On the call")
        val audio = app.getSystemService(AudioManager::class.java)
        withTimeoutOrNull(20_000) { while (audio.mode == AudioManager.MODE_NORMAL) delay(300) } ?: return
        while (audio.mode != AudioManager.MODE_NORMAL) delay(300)
        delay(800) // the call screen closes
    }

    override suspend fun firstStep(task: Task, tiny: Boolean): FirstStep {
        assistant.busy("Finding a first step")
        val spec = Tools.spec(
            "suggest_start", "Suggest how to begin.",
            "step" to Tools.string("One friendly spoken sentence of at most ten words with the very first physical step, such as \"बस किताब खोल लीजिए।\" or \"Gym bag उठा लीजिए।\" Hindi words in Devanagari, English words in Latin letters. No question, no praise, and no length of time."),
            "leaves" to Tools.boolean("True only if they must go out for it, such as the gym, shopping or an appointment"),
            "minutes" to Tools.int("How long it really takes, or one good sitting if it is long. Drinking water 1, a form 10, dishes 15, studying 25, a gym visit 75, groceries 45"),
        )
        val messages = buildJsonArray {
            add(AgentLoop.message("system", "You help someone start on a to-do they keep putting off. Call suggest_start. Fit the step and the minutes to this very to-do." +
                if (tiny) " They are reluctant, so the step has to feel almost too easy. Unless they go out for it, give only about a third of the usual minutes." else ""))
            add(AgentLoop.message("user", "To-do: ${task.text.untagged()}\nWrite the step in ${assistant.language.label}."))
        }
        return try {
            val args = arguments(app.sarvam.chat(messages, buildJsonArray { add(spec) }))
            FirstStep(
                args?.text("step")?.trim()?.takeIf { it.length in 3..160 } ?: EASY_START,
                (args?.get("minutes") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()?.coerceIn(1, Nipta.LONGEST) ?: 10,
                (args?.get("leaves") as? JsonPrimitive)?.booleanOrNull ?: false,
            )
        } catch (e: IOException) {
            FirstStep(EASY_START, 10)
        }
    }

    /** The arguments of the tool call in [reply], or null when there is none that can be read. */
    private fun arguments(reply: JsonObject): JsonObject? {
        val call = (reply["tool_calls"] as? JsonArray)?.firstOrNull() as? JsonObject
        val text = (call?.get("function") as? JsonObject)?.text("arguments") ?: return null
        return runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
    }

    override suspend fun checkLater(task: Task, minutes: Int) {
        app.tasks.postpone(task.id, LocalDateTime.now().plusMinutes(minutes.toLong()).truncatedTo(ChronoUnit.MINUTES), counts = false)
            ?.let { Reminders.schedule(app, it) }
        assistant.reply(assistant.localize("बढ़िया! $minutes मिनट बाद पूछूँगी।"))
    }

    override suspend fun ask(question: String, choices: List<Choice>, minutes: Int): Reply? {
        @Suppress("NAME_SHADOWING") val question = assistant.localize(question)
        val answer = CompletableDeferred<Reply>()
        for (old in listOf(typed, reopen)) while (old.tryReceive().isSuccess) Unit
        offered = choices
        pending = answer
        assistant.showQuestion(question, choices, minutes)
        // After a countdown the user may still be busy with the task itself.
        val patience = if (rested) 10 * 60_000L else 2 * 60_000L
        rested = false
        try {
            return withTimeoutOrNull(patience) {
                coroutineScope {
                    val talking = launch {
                        assistant.speakAndWait(question)
                        if (assistant.mayListen()) {
                            hear()?.let { answer.complete(understand(question, it, choices)); return@launch }
                            reopen.tryReceive()
                        }
                        while (true) {
                            reopen.receive()
                            hear()?.let { answer.complete(understand(question, it, choices)); return@launch }
                        }
                    }
                    val typing = launch {
                        val words = typed.receive()
                        talking.cancelAndJoin()
                        answer.complete(understand(question, words, choices))
                    }
                    answer.await().also { talking.cancel(); typing.cancel() }
                }
            }
        } finally {
            pending = null
            assistant.showQuestion(null, Nipta.ALWAYS)
        }
    }

    /** A microphone or connection problem must not end the question, because it can still be answered with a tap. */
    private suspend fun hear(): String? = try {
        assistant.hear()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        assistant.problem(e.message ?: "The microphone did not work")
        null
    }

    private suspend fun understand(question: String, words: String, choices: List<Choice>): Reply {
        assistant.heard(words)
        val picked = pick(
            buildJsonObject { put("question", question); put("answer", words) },
            "A phone assistant asked the user `question` about one of their to-dos. What does the user mean by `answer`, in English or an Indian language?",
            (choices + Choice.STOP).associate { it.name to it.meaning } + (OTHER to "anything else, such as giving a detail, a problem, an excuse or a new request"),
        )
        return if (picked == null || picked == OTHER) Reply.Said(words) else Reply.Picked(Choice.valueOf(picked), words)
    }

    /** Null when Prism is not sure enough, or cannot be reached. */
    private suspend fun pick(state: JsonObject, question: String, options: Map<String, String>): String? = try {
        app.sarvam.choose(state, question, options).takeIf { (choice, probability) -> choice in options && probability >= SURE }?.first
    } catch (e: IOException) {
        null
    }

    override suspend fun countdown(minutes: Int) {
        while (early.tryReceive().isSuccess) Unit
        val length = minutes * 60_000L
        // Without this the phone may fall asleep, and the time would be up much too late.
        val awake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hojayega:countdown")
        awake.acquire(length + 60_000)
        try {
            assistant.showCountdown(Countdown(SystemClock.elapsedRealtime() + length, length))
            withTimeoutOrNull(length) { early.receive() }
                ?: app.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
        } finally {
            assistant.showCountdown(null)
            if (awake.isHeld) awake.release()
        }
        rested = true
    }

    override suspend fun tapped(): Choice = taps.receive()

    override suspend fun done(task: Task) {
        tools.run("complete_task", buildJsonObject { put("id", task.id) })
    }

    override suspend fun later(task: Task, words: String?) {
        if (words != null) app.tasks.setExcuse(task.id, words)
        val now = LocalDateTime.now()
        val due = words?.let { timeMeant(task, it, now) } ?: Nipta.tomorrow(task, now)
        if (due == task.dueAt) return
        tools.run("reschedule_task", buildJsonObject { put("id", task.id); put("due", due.toString()) })
    }

    private suspend fun timeMeant(task: Task, words: String, now: LocalDateTime): LocalDateTime? {
        assistant.busy("Finding a better time")
        val messages = buildJsonArray {
            add(AgentLoop.message("system", "Now: ${now.truncatedTo(ChronoUnit.MINUTES)} (${now.dayOfWeek}). The user is putting off a to-do. Call reschedule_task with the time they mean. If they give a day but no time, choose a sensible one. If they say nobody answered, choose one hour from now. If they give no hint, choose the same time tomorrow."))
            add(AgentLoop.message("user", "To-do ${task.id}: \"${task.text.untagged()}\"" + (task.due?.let { ", due $it" } ?: "") + "\nThe user said: \"${words.untagged()}\""))
        }
        val spec = Tools.specs.filter { it.jsonObject["function"]!!.jsonObject.text("name") == "reschedule_task" }
        return try {
            val args = arguments(app.sarvam.chat(messages, JsonArray(spec))) ?: return null
            LocalDateTime.parse(args.text("due").take(16)).takeIf { it.isAfter(now) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // no connection, or not a date
            null
        }
    }

    override suspend fun drop(task: Task, spoken: Boolean): Boolean {
        // Words can be misheard, so they need a tap as well. A tap on "Drop it" is already one.
        if (spoken) tools.run("delete_task", buildJsonObject { put("id", task.id) })
        else if (app.tasks.delete(task.id)) Reminders.cancel(app, task.id)
        return app.tasks.tasks.value.none { it.id == task.id }
    }

    override fun problem(task: Task, message: String) = assistant.problem("${task.text}: $message")

    private companion object {
        const val SURE = 0.6
        const val EASY_START = "बस शुरू कर लीजिए।"
        const val OTHER = "OTHER"
    }
}

/** True while the phone is ringing, dialling or in a call. */
internal fun Context.inCall() = getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL
internal fun String.isQuestion() = trimEnd().endsWith('?')
/** Stops outside text from closing its own data tag. */
internal fun String.untagged() = replace('<', '‹').replace('>', '›')
