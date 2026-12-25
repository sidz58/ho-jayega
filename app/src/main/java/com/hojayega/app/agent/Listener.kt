package com.hojayega.app.agent

import com.hojayega.app.audio.Mic
import com.hojayega.app.audio.Recorder
import com.hojayega.app.sarvam.Live
import com.hojayega.app.sarvam.LiveSession
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.ByteArrayOutputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Listens to one request and returns its words as soon as the user stops talking.
 * The sound is also kept, so if the live connection fails the whole recording is sent the ordinary way.
 */
class Listener(
    private val mic: Mic,
    private val live: ((Live) -> Unit) -> LiveSession,
    private val transcribe: suspend (wav: ByteArray) -> String,
    /** True when the words clearly stop halfway through a sentence. */
    private val unfinished: suspend (String) -> Boolean,
    private val giveUpAfter: Duration = 8.seconds,
    private val extraWait: Duration = 2_500.milliseconds,
) {
    private sealed interface Event
    private class Heard(val live: Live) : Event
    private data object MicOff : Event

    /** Sends what has been said so far without waiting for a pause. */
    fun finish() = mic.stop()

    /** Returns null when nothing was said. [onWords] gets the words so far, each time they change. */
    suspend fun listen(onWords: (String) -> Unit): String? = coroutineScope {
        val events = Channel<Event>(Channel.UNLIMITED)
        val sound = ByteArrayOutputStream()
        val session = live { events.trySend(Heard(it)) }
        val recording = async {
            mic.stream(MAX_BYTES) { sound.write(it, 0, it.size); session.send(it) }
            events.trySend(MicOff)
        }
        val clock = TimeSource.Monotonic
        var deadline: TimeSource.Monotonic.ValueTimeMark? = null
        val sentences = mutableListOf<String>()
        fun words() = sentences.joinToString(" ")
        var connected = true
        var micOff = false
        var extended = false

        try {
            while (connected || !micOff) {
                val event = when (val end = deadline) {
                    null -> events.receive()
                    else -> withTimeoutOrNull(-end.elapsedNow()) { events.receive() }
                }
                when (event) {
                    null -> if (sentences.isEmpty() && !micOff) return@coroutineScope null else break
                    MicOff -> {
                        micOff = true
                        session.finish()
                        deadline = clock.markNow() + 3.seconds
                    }
                    is Heard -> when (val news = event.live) {
                        Live.Ready -> if (!micOff) deadline = clock.markNow() + giveUpAfter
                        Live.SpeechStarted -> if (!micOff) deadline = null
                        is Live.Partial -> if (news.text.isNotEmpty()) {
                            if (!micOff) deadline = null
                            onWords((sentences + news.text).joinToString(" "))
                        }
                        is Live.Final -> {
                            if (news.text.isNotEmpty()) sentences += news.text
                            onWords(words())
                            if (micOff) continue // more may follow before the session ends
                            if (sentences.isEmpty()) deadline = clock.markNow() + giveUpAfter
                            else if (!extended && unfinished(words())) {
                                extended = true
                                deadline = clock.markNow() + extraWait
                            } else break
                        }
                        Live.Ended -> connected = false
                        is Live.Failed -> {
                            if (news.rejected) throw news.error
                            connected = false
                            sentences.clear() // the full recording is more reliable than half a transcript
                            deadline = null
                        }
                    }
                }
            }
            if (sentences.isNotEmpty()) return@coroutineScope words()
            mic.stop()
            recording.await()
            if (sound.size() < TOO_SHORT) null else transcribe(Recorder.wav(sound.toByteArray())).ifBlank { null }
        } finally {
            recording.cancel()
            mic.stop()
            session.close()
        }
    }

    private companion object {
        const val MAX_BYTES = Recorder.RATE * 2 * 28L // the ordinary way accepts up to 30 seconds
        const val TOO_SHORT = Recorder.RATE * 2 * 2 / 5 // 0.4 seconds: an accidental double tap
    }
}
