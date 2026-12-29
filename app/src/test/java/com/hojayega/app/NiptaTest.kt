package com.hojayega.app

import com.hojayega.app.agent.*
import com.hojayega.app.agent.Choice.*
import com.hojayega.app.tasks.Task
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.LocalDateTime

class NiptaTest {
    private val call = Task(1, "Mummy ko call")
    private val gym = Task(2, "Gym jaana")
    private val study = Task(3, "Chapter 3 padhna")

    /** Plays back scripted answers and writes down what happened. */
    private class Script(
        val kinds: Map<Int, Kind> = emptyMap(), attempts: List<Attempt> = emptyList(), replies: List<Reply?> = emptyList(),
        val tap: CompletableDeferred<Choice>? = null, val onAttempt: suspend (Task) -> Unit = {},
        val step: FirstStep = FirstStep("बस शुरू करो।", 25),
    ) : Nipta.Actions {
        val log = mutableListOf<String>()
        val asked = mutableListOf<List<Choice>>()
        val questions = mutableListOf<String>()
        private val attempts = ArrayDeque(attempts)
        private val replies = ArrayDeque(replies)
        private var tapUsed = false
        override suspend fun kind(task: Task) = kinds[task.id] ?: Kind.APP
        override fun show(number: Int, total: Int, task: Task) { log += "$number/$total" }
        override suspend fun attempt(task: Task, askFirst: Boolean, detail: String?): Attempt {
            log += "attempt ${task.id}" + (if (askFirst) " ask first" else "") + (detail?.let { " with $it" } ?: "")
            onAttempt(task)
            return attempts.removeFirst()
        }
        override suspend fun firstStep(task: Task, tiny: Boolean): FirstStep { log += if (tiny) "tiny step" else "step"; return step }
        override suspend fun checkLater(task: Task, minutes: Int) { log += "check ${task.id} in $minutes" }
        override suspend fun ask(question: String, choices: List<Choice>, minutes: Int): Reply? { asked += choices; questions += question; return replies.removeFirst() }
        override suspend fun countdown(minutes: Int) { log += "$minutes min" }
        override suspend fun tapped(): Choice { if (tap == null || tapUsed) awaitCancellation(); return tap.await().also { tapUsed = true } }
        override suspend fun done(task: Task) { log += "done ${task.id}" }
        override suspend fun later(task: Task, words: String?) { log += "later ${task.id} $words" }
        override suspend fun drop(task: Task, spoken: Boolean): Boolean { log += "drop ${task.id} spoken=$spoken"; return true }
        override fun problem(task: Task, message: String) { log += "problem ${task.id}" }
    }

    private fun Script.run(vararg tasks: Task) = runBlocking { Nipta(this@run).run(tasks.toList()) }
    private fun tap(choice: Choice) = Reply.Picked(choice)

    @Test fun aRoundWithACallTheGymAndStudying() {
        val script = Script(
            mapOf(2 to Kind.USER, 3 to Kind.USER), listOf(Attempt.CallEnded),
            listOf(tap(DONE), tap(START), tap(MORE), tap(DONE), Reply.Picked(LATER, "kal subah")),
        )
        val summary = script.run(call, gym, study)
        assertEquals(listOf("1/3", "attempt 1", "done 1", "2/3", "step", "25 min", "12 min", "done 2", "3/3", "step", "later 3 kal subah"), script.log)
        assertEquals("3 में से 2 काम हो गए, 1 बाद के लिए रखा।", summary.text)
    }

    @Test fun asksForAMissingDetailAndUsesTheAnswer() {
        val script = Script(mapOf(1 to Kind.NEEDS_DETAIL), listOf(Attempt.Question("Kaunse doctor?"), Attempt.Done), listOf(Reply.Said("Dr Sharma")))
        assertEquals("हो गया!", script.run(call).text)
        assertEquals(listOf("1/1", "attempt 1 ask first", "attempt 1 with Dr Sharma"), script.log)
    }

    @Test fun asksWhoShouldDoItWhenUnsure() {
        val script = Script(mapOf(2 to Kind.UNSURE), replies = listOf(tap(SELF), tap(SKIP)))
        script.run(gym)
        assertEquals(listOf("1/1", "step"), script.log)
        assertTrue(APP in script.asked.first())
    }

    @Test fun offersToDropOnlyWhatIsOftenPostponed() {
        val fresh = Script(mapOf(2 to Kind.USER), replies = listOf(tap(SKIP))).apply { run(gym) }
        assertFalse(DROP in fresh.asked.single())
        val avoided = Script(mapOf(2 to Kind.USER), replies = listOf(Reply.Picked(DROP, "hata do"))).apply { run(gym.copy(postponed = 3)) }
        assertTrue(DROP in avoided.asked.single())
        assertEquals(listOf("1/1", "tiny step", "drop 2 spoken=true"), avoided.log)
    }

    @Test fun reluctanceGetsOneEasierOffer() {
        val script = Script(mapOf(2 to Kind.USER), replies = listOf(Reply.Said("mann nahi hai"), Reply.Said("nahi yaar")))
        assertEquals("कोई बात नहीं, 1 अभी pending है।", script.run(gym).text)
        assertEquals(listOf("1/1", "step", "tiny step"), script.log)
    }

    @Test fun aTapEndsATaskTheAppIsStuckOn() {
        val tap = CompletableDeferred<Choice>()
        val script = Script(attempts = listOf(Attempt.Done), tap = tap, onAttempt = { if (it.id == 1) { tap.complete(LATER); awaitCancellation() } })
        val summary = script.run(call, call.copy(id = 4))
        assertEquals(listOf("1/2", "attempt 1", "later 1 null", "2/2", "attempt 4"), script.log)
        assertEquals(1, summary.done)
    }

    @Test fun oneFailureDoesNotEndTheRoundButTwoInARowDo() {
        val once = Script(attempts = listOf(Attempt.Done), onAttempt = { if (it.id == 1) throw IOException("offline") })
        assertEquals(1, once.run(call, gym).done)
        assertTrue("problem 1" in once.log)
        assertThrows(IOException::class.java) { Script(onAttempt = { throw IOException("offline") }).run(call, gym, study) }
    }

    @Test fun stopsAskingWhenNobodyIsThere() {
        val script = Script(mapOf(2 to Kind.USER, 3 to Kind.USER), replies = listOf(null))
        script.run(gym, study)
        assertEquals(listOf("1/2", "step"), script.log)
    }

    @Test fun stoppingEndsTheRoundAndNewTimesCount() {
        val script = Script(mapOf(2 to Kind.USER), listOf(Attempt.Moved), listOf(Reply.Picked(STOP, "bas karo")))
        val summary = script.run(call, gym, study)
        assertEquals(listOf("1/3", "attempt 1", "2/3", "step"), script.log)
        assertTrue(summary.ended)
        assertEquals("कोई बात नहीं, 1 बाद के लिए रखा, 2 अभी pending है।", summary.text)
    }

    @Test fun theTimeFitsTheTaskAndTheUser() {
        val own = Script(mapOf(3 to Kind.USER), replies = listOf(Reply.Said("bas 10 minute"), Reply.Picked(MORE, "aur 1 ghanta"), tap(DONE)))
        own.run(study)
        assertEquals(listOf("1/1", "step", "10 min", "60 min", "done 3"), own.log)
        assertTrue("25 मिनट" in own.questions.first())
        assertEquals(listOf(null, null, null, 15, 30, 120), listOf(null, "haan", "chapter 3 karunga", "15 मिनट", "30min theek hai", "5 घंटे").map(Nipta::minutesIn))
        assertEquals("Start 25 min", START.label(25))
    }

    @Test fun goingOutGetsACheckLaterInsteadOfACountdown() {
        val script = Script(mapOf(2 to Kind.USER), replies = listOf(tap(GO)), step = FirstStep("Bag उठाइए।", 75, leaves = true))
        assertEquals("बढ़िया, 1 शुरू हो गया।", script.run(gym).text)
        assertEquals(listOf("1/1", "step", "check 2 in 75"), script.log)
        assertFalse("मिनट" in script.questions.single())
        assertFalse(START in script.asked.single())
    }

    @Test fun onlyTodaysToDosAreQueuedSoonestFirst() {
        val now = LocalDateTime.parse("2026-12-26T18:00")
        val tasks = listOf(Task(1, "no date"), Task(2, "tomorrow", "2026-12-27T09:00"), Task(3, "tonight", "2026-12-26T21:00"), Task(4, "overdue", "2026-12-20T09:00"))
        assertEquals("what is set for later, even tonight, is left alone", listOf(4, 1), Nipta.queue(tasks, now).map { it.id })
        assertEquals(5, Nipta.queue(List(9) { Task(it, "x") }, now).size)
        assertEquals("already later", "2026-12-28T09:00", Nipta.tomorrow(Task(5, "x", "2026-12-28T09:00"), now).toString())
        assertEquals("2026-12-27T21:00", Nipta.tomorrow(tasks[2], now).toString())
        assertEquals("2026-12-27T09:00", Nipta.tomorrow(tasks[0], now).toString())
    }
}
