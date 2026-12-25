package com.hojayega.app

import com.hojayega.app.agent.*
import com.hojayega.app.sarvam.text
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AgentLoopTest {
    private val sent = mutableListOf<JsonArray>()
    private val ran = mutableListOf<String>()

    private fun answer(text: String?) = buildJsonObject { put("role", "assistant"); put("content", text) }
    private fun call(name: String, args: String = "{}") = buildJsonObject {
        put("content", null as String?)
        putJsonArray("tool_calls") {
            addJsonObject { put("id", "c1"); put("type", "function"); putJsonObject("function") { put("name", name); put("arguments", args) } }
        }
    }

    private fun loop(vararg replies: JsonObject, result: String = "ok"): AgentLoop {
        val queue = ArrayDeque(replies.toList())
        return AgentLoop({ m, _ -> sent += m; if (queue.size > 1) queue.removeFirst() else queue.first() },
            { name, args -> ran += "$name$args"; result }, Tools.specs, maxSteps = 6)
    }

    @Test fun `runs a tool then answers`() = runBlocking {
        assertEquals("हो गया", loop(call("add_task", """{"text":"doodh"}"""), answer("हो गया")).run("sys", "doodh"))
        assertEquals(listOf("""add_task{"text":"doodh"}"""), ran)
        assertEquals("c1", sent[1].last().jsonObject.text("tool_call_id"))
    }

    @Test fun `retries when content is null`() = runBlocking {
        assertEquals("hi", loop(answer(null), answer("hi")).run("sys", "hello"))
    }

    @Test fun `bad arguments are reported instead of run`() = runBlocking {
        loop(call("tap", "{oops"), answer("sorry")).run("sys", "x")
        assertTrue(ran.isEmpty())
        assertTrue("not valid JSON" in sent[1].last().jsonObject.text("content"))
    }

    @Test fun `stops a stuck agent`() = runBlocking {
        val said = loop(call("tap", """{"id":1}""")).run("sys", "x")
        assertEquals(2, ran.size)
        assertEquals(6, sent.size)
        assertTrue("6 steps" in said)
    }

    @Test fun `remembers the last request and drops old screens`() = runBlocking {
        val loop = loop(call("read_screen"), call("scroll"), answer("done"), answer("yes"), result = "<screen>\nlots")
        loop.run("sys", "first")
        assertEquals(1, sent[2].count { it.jsonObject.text("content").startsWith("<screen>") })
        loop.run("sys", "second")
        assertEquals(listOf("sys", "first", "done", "second"), sent.last().map { it.jsonObject.text("content") })
    }

    @Test fun `every tool has a name and a description`() {
        for (tool in Tools.specs) {
            val function = tool.jsonObject.getValue("function").jsonObject
            assertTrue(function.text("name").isNotEmpty() && function.text("description").isNotEmpty())
        }
    }
}
