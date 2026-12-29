package com.hojayega.app

import com.hojayega.app.agent.FutureCall
import com.hojayega.app.agent.FutureCall.Answer
import com.hojayega.app.agent.PhoneCall
import com.hojayega.app.tasks.Task
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FutureCallTest {
    private val bill = Task(1, "Bijli bill")

    /** Plays back scripted answers and writes down what happened. A null answer is silence. */
    private class Script(answers: List<Answer?>) : FutureCall.Actions {
        val log = mutableListOf<String>()
        private val answers = ArrayDeque(answers)
        private var next: Answer? = null
        override suspend fun line(task: Task, talk: List<String>, last: Boolean) = if (last) "bye" else "line ${talk.size / 2 + 1}"
        override suspend fun say(line: String) { log += line }
        override suspend fun hear(): String? { next = answers.removeFirst(); return next?.name }
        override suspend fun understand(line: String, words: String) = next!!
        override fun excuse(task: Task, words: String) { log += "excuse" }
    }

    private fun Script.talk() = runBlocking { FutureCall(this@talk).talk(bill) }

    @Test fun arguingIsRememberedAndGivingInEndsTheCall() {
        val script = Script(listOf(Answer.ARGUE, Answer.GIVE_IN))
        assertEquals(FutureCall.End.DO_IT, script.talk())
        assertEquals(listOf("line 1", "excuse", "line 2"), script.log)
    }

    @Test fun silenceEndsTheCall() = assertEquals(FutureCall.End.BYE, Script(listOf(null)).talk())

    @Test fun itStopsArguingAfterAFewTurns() {
        val script = Script(List(FutureCall.TURNS) { Answer.ARGUE })
        assertEquals(FutureCall.End.BYE, script.talk())
        assertEquals("bye", script.log.last())
    }

    @Test fun lastTimesExcuseIsOnlyToldForTheOpeningLine() {
        val gym = Task(2, "Gym", excuse = "thak gaya hoon")
        fun told(talk: List<String>) = PhoneCall.messages(gym, talk, "Hindi", ownVoice = true, last = false).toString()
        assertTrue("thak gaya hoon" in told(emptyList()))
        assertFalse("thak gaya hoon" in told(listOf("Chalein?", "abhi nahi")))
    }

    @Test fun picksTheToDoPutOffMost() {
        val gym = Task(2, "Gym", postponed = 3)
        assertEquals(gym, FutureCall.pick(listOf(bill, gym), 0))
        assertEquals(bill, FutureCall.pick(listOf(bill, gym), 1))
        assertNull(FutureCall.pick(emptyList(), 0))
        assertNull("a plan for a later day earns no call", FutureCall.pick(listOf(Task(3, "Gym", "2999-01-01T09:00")), 0))
    }
}
