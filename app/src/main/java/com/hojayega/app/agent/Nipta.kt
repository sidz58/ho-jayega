package com.hojayega.app.agent

import com.hojayega.app.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import java.time.LocalDateTime

/** Who can do a to-do. */
enum class Kind { APP, NEEDS_DETAIL, USER, UNSURE }

/** The answers a user can tap or say. [meaning] is what Prism matches spoken words against. "%d" in a label stands for minutes. */
enum class Choice(val label: String, val meaning: String) {
    START("Start %d min", "yes, they will start now, maybe for a time of their own choice"),
    GO("On my way", "yes, they are leaving or going now"),
    MORE("%d more min", "they want to keep going for longer"),
    APP("You do it", "the assistant should do it"),
    SELF("I'll do it", "they will do it themselves"),
    DONE("Done", "it is finished, or they reached the person"),
    LATER("Later", "they want to do it at another time, are not in the mood now, or nobody answered the call"),
    SKIP("Skip", "leave it as it is and go to the next one"),
    DROP("Drop it", "they never want to do it, so it can come off the list"),
    STOP("Stop", "they want to stop going through the list for now, or to end the conversation");

    fun label(minutes: Int) = label.replace("%d", "$minutes")
}

/** An easy way to begin, and how long to keep at it. [leaves] means the user goes out for it, so a countdown would be no use. */
data class FirstStep(val text: String, val minutes: Int, val leaves: Boolean = false)

sealed interface Reply {
    /** [words] is null when the user tapped. */
    data class Picked(val choice: Choice, val words: String? = null) : Reply
    data class Said(val words: String) : Reply
}

/** What came of the agent working on one to-do. */
sealed interface Attempt {
    data object Done : Attempt
    data object CallEnded : Attempt
    data object Declined : Attempt
    /** The agent gave it a new time, because the user said so. */
    data object Moved : Attempt
    data object Dropped : Attempt
    data class Question(val text: String) : Attempt
    data class Unclear(val text: String) : Attempt
}

/**
 * "Nipta do": goes through pending to-dos one by one. It does what the app can do, and helps the user start on the rest.
 * This class only decides what happens next. [Actions] does it.
 */
class Nipta(private val actions: Actions) {
    interface Actions {
        suspend fun kind(task: Task): Kind
        fun show(number: Int, total: Int, task: Task)
        /** Lets the agent work on [task]. [detail] is the user's answer to its last question. */
        suspend fun attempt(task: Task, askFirst: Boolean, detail: String?): Attempt
        /** A first step with a time that suits the to-do. Both are smaller when it should be [tiny]. */
        suspend fun firstStep(task: Task, tiny: Boolean): FirstStep
        /** Asks out loud and on screen. [minutes] belongs to the choices that start a countdown. Returns null when the user does not react. */
        suspend fun ask(question: String, choices: List<Choice>, minutes: Int = 0): Reply?
        /** The user has left to do it, so a reminder asks about it afterwards. */
        suspend fun checkLater(task: Task, minutes: Int)
        suspend fun countdown(minutes: Int)
        /** Waits for Done, Later, Skip or Stop, which can be tapped while the app is working. */
        suspend fun tapped(): Choice
        suspend fun done(task: Task)
        suspend fun later(task: Task, words: String?)
        /** Returns false when the user changes their mind. */
        suspend fun drop(task: Task, spoken: Boolean): Boolean
        fun problem(task: Task, message: String)
    }

    private enum class Outcome { DONE, STARTED, MOVED, DROPPED, LEFT, ENDED }

    /** [ended] is true when the user stopped or walked away before the last to-do. */
    data class Summary(val total: Int, val done: Int, val moved: Int, val dropped: Int, val ended: Boolean = false, val started: Int = 0) {
        private val left get() = total - done - started - moved - dropped
        val text: String
            get() = when {
                done == total -> if (total == 1) "हो गया!" else "सब हो गया! $total में से $total काम निपट गए।"
                else -> listOfNotNull(
                    if (done > 0) "$total में से $done काम हो ${if (done == 1) "गया" else "गए"}" else if (started > 0) "बढ़िया" else "कोई बात नहीं",
                    "$started शुरू हो गया".takeIf { started > 0 },
                    "$moved बाद के लिए रखा".takeIf { moved > 0 },
                    "$dropped list से हटा दिया".takeIf { dropped > 0 },
                    "$left अभी pending है".takeIf { left > 0 },
                ).joinToString(", ") + "।"
            }
    }

    suspend fun run(tasks: List<Task>): Summary = coroutineScope {
        val kinds = tasks.map { async { actions.kind(it) } }
        val outcomes = mutableListOf<Outcome>()
        var problems = 0
        for ((i, task) in tasks.withIndex()) {
            actions.show(i + 1, tasks.size, task)
            outcomes += try {
                interruptible(task) { work(task, kinds[i].await()) }.also { problems = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++problems == 2) throw e // probably no connection, so the rest would fail too
                actions.problem(task, e.message ?: "Something went wrong")
                Outcome.LEFT
            }
            if (outcomes.last() == Outcome.ENDED) break
        }
        coroutineContext.cancelChildren()
        fun count(outcome: Outcome) = outcomes.count { it == outcome }
        Summary(tasks.size, count(Outcome.DONE), count(Outcome.MOVED), count(Outcome.DROPPED), ended = count(Outcome.ENDED) > 0, started = count(Outcome.STARTED))
    }

    private suspend fun interruptible(task: Task, work: suspend () -> Outcome): Outcome {
        val tap = coroutineScope {
            val working = async { work() }
            val tapped = async { actions.tapped() }
            val first: Any = select { working.onAwait { it }; tapped.onAwait { it } }
            coroutineContext.cancelChildren()
            first
        }
        return tap as? Outcome ?: settle(task, Reply.Picked(tap as Choice)) ?: Outcome.LEFT
    }

    private suspend fun work(task: Task, kind: Kind): Outcome = when (kind) {
        Kind.APP -> doIt(task, askFirst = false)
        Kind.NEEDS_DETAIL -> doIt(task, askFirst = true)
        Kind.USER -> helpStart(task)
        Kind.UNSURE -> {
            val reply = actions.ask("${task.text}: ये मैं करूँ, या आप खुद करेंगे?", listOf(Choice.APP, Choice.SELF) + ALWAYS)
            settle(task, reply) ?: when ((reply as? Reply.Picked)?.choice) {
                Choice.APP -> doIt(task, askFirst = false)
                Choice.SELF -> helpStart(task)
                else -> doIt(task, askFirst = false, (reply as? Reply.Said)?.words)
            }
        }
    }

    private suspend fun doIt(task: Task, askFirst: Boolean, answer: String? = null): Outcome {
        var detail = answer
        repeat(3) {
            val question = when (val result = actions.attempt(task, askFirst && detail == null, detail)) {
                Attempt.Done -> return Outcome.DONE
                Attempt.Moved -> return Outcome.MOVED
                Attempt.Dropped -> return Outcome.DROPPED
                Attempt.CallEnded -> "बात हो गई?"
                Attempt.Declined -> "ठीक है। इसे कब करें?"
                is Attempt.Question -> result.text
                is Attempt.Unclear -> "${result.text} क्या ये काम हो गया?"
            }
            val reply = actions.ask(question, ALWAYS)
            settle(task, reply)?.let { return it }
            detail = (reply as? Reply.Said)?.words
        }
        return Outcome.LEFT
    }

    private suspend fun helpStart(task: Task): Outcome {
        val avoided = task.postponed >= OFTEN
        var step = actions.firstStep(task, avoided)
        var reply = offer("${task.text}: ${step.text}", step, avoided)
        // Something like "mann nahi hai" deserves one easier offer, not an argument.
        if (reply is Reply.Said) {
            step = actions.firstStep(task, true)
            reply = offer(step.text, step, avoided)
        }
        settle(task, reply)?.let { return it }
        val picked = reply as? Reply.Picked ?: return Outcome.LEFT
        if (picked.choice == Choice.GO) {
            actions.checkLater(task, step.minutes)
            return Outcome.STARTED
        }
        if (picked.choice != Choice.START) return Outcome.LEFT

        var minutes = minutesIn(picked.words) ?: step.minutes
        val more = (minutes / 2).coerceIn(5, 30)
        while (true) {
            actions.countdown(minutes)
            reply = actions.ask("${task.text}: हो गया?", listOf(Choice.MORE) + ALWAYS, more)
            settle(task, reply)?.let { return it }
            if ((reply as? Reply.Picked)?.choice != Choice.MORE) return Outcome.LEFT
            minutes = minutesIn(reply.words) ?: more
        }
    }

    private suspend fun offer(text: String, step: FirstStep, avoided: Boolean): Reply? {
        val start = if (step.leaves) Choice.GO else Choice.START
        val question = if (step.leaves) "अभी निकल रहे हैं?" else "${step.minutes} मिनट करें?"
        val reply = actions.ask("$text $question", listOf(start) + ALWAYS + if (avoided) listOf(Choice.DROP) else emptyList(), step.minutes)
        // "Bas 10 minute" is a yes, with a time of the user's own.
        return if (reply is Reply.Said && !step.leaves && minutesIn(reply.words) != null) Reply.Picked(Choice.START, reply.words) else reply
    }

    /** Ends this to-do if [reply] does that, otherwise returns null. */
    private suspend fun settle(task: Task, reply: Reply?): Outcome? = when (reply) {
        null -> Outcome.ENDED
        is Reply.Said -> null
        is Reply.Picked -> when (reply.choice) {
            Choice.DONE -> { actions.done(task); Outcome.DONE }
            Choice.LATER -> { actions.later(task, reply.words); Outcome.MOVED }
            Choice.SKIP -> Outcome.LEFT
            Choice.STOP -> Outcome.ENDED
            Choice.DROP -> if (actions.drop(task, reply.words != null)) Outcome.DROPPED else Outcome.LEFT
            else -> null
        }
    }

    companion object {
        val ALWAYS = listOf(Choice.DONE, Choice.LATER, Choice.SKIP)
        private const val OFTEN = 3
        private const val AT_ONCE = 5

        /** What can be worked on today: overdue, due today, or with no date. A to-do planned for a later day is left alone. */
        fun current(pending: List<Task>, now: LocalDateTime): List<Task> {
            val tomorrow = now.toLocalDate().plusDays(1).atStartOfDay()
            return pending.filter { it.dueAt?.isBefore(tomorrow) != false }
        }

        /** Today's to-dos, a few at a time: overdue first, then today, then to-dos with no date. */
        fun queue(pending: List<Task>, now: LocalDateTime): List<Task> = current(pending, now).sortedBy { it.dueAt ?: LocalDateTime.MAX }.take(AT_ONCE)

        /** The time in words such as "bas 10 minute" or "1 ghanta", in minutes. */
        fun minutesIn(words: String?): Int? {
            val (number, unit) = Regex("(\\d{1,3})\\s*(min|मिन|मिनिट|ghant|घंट|घण्ट|hour)", RegexOption.IGNORE_CASE).find(words ?: return null)?.destructured ?: return null
            return (number.toInt() * if (unit.lowercase().startsWith("मि") || unit.lowercase() == "min") 1 else 60).takeIf { it > 0 }?.coerceAtMost(LONGEST)
        }
        const val LONGEST = 120

        /** Where a to-do goes when the user says "later" and nothing more: the same time tomorrow, unless it is already due after today. */
        fun tomorrow(task: Task, now: LocalDateTime): LocalDateTime =
            task.dueAt?.takeIf { it.toLocalDate().isAfter(now.toLocalDate()) } ?: now.toLocalDate().plusDays(1).atTime(task.dueAt?.toLocalTime() ?: java.time.LocalTime.of(9, 0))
    }
}
