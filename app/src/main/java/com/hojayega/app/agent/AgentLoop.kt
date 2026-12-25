package com.hojayega.app.agent

import com.hojayega.app.sarvam.text
import kotlinx.serialization.json.*

/** Runs one tool and returns a plain-text result for the model. */
fun interface ToolRunner {
    suspend fun run(name: String, args: JsonObject): String
}

/** Asks Sarvam 105B for the next step, runs it, and repeats until the model answers in words. */
class AgentLoop(
    private val chat: suspend (JsonArray, JsonArray) -> JsonObject,
    private val tools: ToolRunner,
    private val toolSpecs: JsonArray,
    private val maxSteps: Int = 15,
) {
    private val history = mutableListOf<JsonObject>()

    suspend fun run(systemPrompt: String, request: String): String {
        val messages = mutableListOf(message("system", systemPrompt))
        messages += history
        messages += message("user", request)

        var emptyReplies = 0
        var lastCall = ""
        var sameCall = 0
        repeat(maxSteps) {
            val reply = chat(JsonArray(messages), toolSpecs)
            val call = (reply["tool_calls"] as? JsonArray)?.firstOrNull() as? JsonObject
            if (call == null) {
                val answer = reply.text("content").trim()
                if (answer.isNotEmpty()) return finish(request, answer)
                // Reasoning can use up the whole token budget and leave no content, so try once more.
                if (++emptyReplies > 1) return finish(request, "माफ़ कीजिए, मुझे जवाब नहीं मिला। फिर से try करें।")
                return@repeat
            }

            val function = call["function"]?.jsonObject ?: JsonObject(emptyMap())
            val name = function.text("name")
            val rawArgs = function.text("arguments")
            sameCall = if (name + rawArgs == lastCall) sameCall + 1 else 0
            lastCall = name + rawArgs

            val args = runCatching { Json.parseToJsonElement(rawArgs.ifBlank { "{}" }).jsonObject }.getOrNull()
            val result = when {
                args == null -> "Error: the arguments were not valid JSON. Send them again."
                sameCall >= 2 && name != "scroll" -> "Error: you have repeated this step with no progress. Try another way, or tell the user what is blocking you."
                else -> tools.run(name, args)
            }

            shrinkOldScreens(messages)
            messages += buildJsonObject {
                put("role", "assistant")
                put("content", reply.text("content"))
                putJsonArray("tool_calls") { add(call) }
            }
            messages += buildJsonObject {
                put("role", "tool")
                put("tool_call_id", call.text("id"))
                put("content", result)
            }
        }
        return finish(request, "यह काम $maxSteps steps में पूरा नहीं हुआ, इसलिए मैं रुक गई। Screen देखकर आगे आप कर लीजिए।")
    }

    fun forget() = history.clear()

    private fun finish(request: String, answer: String): String {
        history += message("user", request)
        history += message("assistant", answer)
        while (history.size > 12) history.removeAt(0)
        return answer
    }

    /** Only the newest screen matters. Dropping the older ones keeps requests small and fast. */
    private fun shrinkOldScreens(messages: MutableList<JsonObject>) {
        messages.forEachIndexed { i, m ->
            if (m.text("role") == "tool" && SCREEN_TAG in m.text("content")) {
                messages[i] = JsonObject(m + ("content" to JsonPrimitive(m.text("content").substringBefore(SCREEN_TAG) + "(old screen removed)")))
            }
        }
    }

    companion object {
        const val SCREEN_TAG = "<screen>"
        fun message(role: String, content: String) = buildJsonObject { put("role", role); put("content", content) }
    }
}
