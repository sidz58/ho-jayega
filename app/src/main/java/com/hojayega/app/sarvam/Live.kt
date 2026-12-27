package com.hojayega.app.sarvam

import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString.Companion.toByteString

/** What Saaras reports while the user is still talking. */
sealed interface Live {
    data object Ready : Live
    data object SpeechStarted : Live
    /** Words so far in the current sentence. They can still change. */
    data class Partial(val text: String) : Live
    /** A finished sentence, sent once the user has paused. */
    data class Final(val text: String, val language: String = "") : Live
    data object Ended : Live
    /** The connection is no use any more. [rejected] means trying another way will not help either. */
    data class Failed(val error: SarvamException, val rejected: Boolean) : Live
}

/** An open connection. Sound can be sent straight away: it waits in line until the connection is ready. */
interface LiveSession {
    fun send(pcm: ByteArray)
    /** No more sound is coming, so finish the last sentence. */
    fun finish()
    fun close()
}

/** Turns Saaras realtime messages into [Live] events. */
internal class LiveSocket(private val explain: (Int, String) -> String, private val onEvent: (Live) -> Unit) : WebSocketListener() {
    override fun onMessage(webSocket: WebSocket, text: String) {
        val message = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        when (message.text("event")) {
            "session.begin" -> onEvent(Live.Ready)
            "vad.speech_start" -> onEvent(Live.SpeechStarted)
            "transcript.partial" -> onEvent(Live.Partial(message.text("text").trim()))
            "transcript.final" -> onEvent(Live.Final(message.text("text").trim(), message.text("language")))
            "session.end" -> onEvent(Live.Ended)
            "error" -> if (message["is_fatal"]?.jsonPrimitive?.booleanOrNull != false) {
                val badKey = message.text("code") == "invalid_subscription_key"
                val status = if (badKey) 401 else message["status_code"]?.jsonPrimitive?.intOrNull ?: 500
                fail(status, text)
            }
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
        onEvent(Live.Failed(SarvamException(500, "Live speech closed ($code)"), rejected = false))
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
        if (response == null) onEvent(Live.Failed(SarvamException(0, t.message ?: "No connection"), rejected = false))
        else fail(response.code, "{}")

    private fun fail(status: Int, body: String) =
        onEvent(Live.Failed(SarvamException(status, explain(status, body)), rejected = status in setOf(401, 402, 403)))
}

internal fun WebSocket.asSession() = object : LiveSession {
    override fun send(pcm: ByteArray) { this@asSession.send(pcm.toByteString()) }
    override fun finish() { this@asSession.send("""{"event":"end"}""") }
    override fun close() { this@asSession.close(1000, null) }
}
