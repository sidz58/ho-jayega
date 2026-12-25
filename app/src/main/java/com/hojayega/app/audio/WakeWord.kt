package com.hojayega.app.audio

import android.content.Context
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The names the app can answer to, and how the detector may hear them. It knows English and Chinese, so the sounds of an
 * Indian voice can land on either: ARPAbet such as "JH AY1 AH0", or pinyin such as "j iě y a". [starts] are the sounds a
 * learned version may begin with.
 */
enum class WakeName(val phrase: String, private val starts: Set<String>, vararg names: String) {
    JAYA(
        "Hey Jaya", J, "JH AY1 AH0", "JH AH0 Y AA1", "JH AH1 Y AH0", "JH AA1 Y AH0", "JH EY1 AH0", "JH AY1 AA0", "JH EY1 Y AH0",
        "JH y a", "j iě y a", "j ié y a", "j iē y a", "j iā y a", "j ià y a", "j iā y à",
        "zh ā y a", "zh e y a", "zh ě y a", "zh ī y a", "zh ái y a", "zh āi y a",
    ),
    BUDDY("Hey Buddy", setOf("B", "P", "b", "p"), "B AH1 D IY0"),
    GENIE("Hey Genie", J, "JH IY1 N IY0"),
    JARVIS("Hey Jarvis", J, "JH AA1 R V AH0 S", "JH AA1 R V IH0 S");

    private val builtIn = names.flatMap { name -> HEY.map { "$it $name" } }

    /**
     * Keeps a learned version only if it is "hey" and then something that begins like the name. Without this, one unclear
     * recording can teach the app to wake up at everyday words such as "here". Two sounds after "hey" are not enough either.
     */
    fun plausible(sounds: Set<String>) = sounds.filterTo(mutableSetOf()) { version ->
        val parts = version.split(' ')
        parts.size in 5..9 && parts.take(2).joinToString(" ") in HEY && parts[2] in starts
    }

    /** What to listen for. Learned versions are less certain, so they need a closer match. */
    fun keywords(learned: Set<String>) =
        (builtIn.map { "$it :2.0 #0.1 @NAME" } + (plausible(learned) - builtIn.toSet()).map { "$it :1.0 #0.35 @NAME" }).joinToString("/")
}

private val HEY = listOf("HH EY1", "h ēi")
private val J = setOf("JH", "CH", "ZH", "j", "zh", "q", "ch")

/** Hears the wake-up name. It runs entirely on the phone, and nothing it hears is sent anywhere. */
class WakeWord(private val context: Context) {
    private val model = OnlineModelConfig(
        transducer = OnlineTransducerModelConfig("wake/encoder.onnx", "wake/decoder.onnx", "wake/joiner.onnx"),
        tokens = "wake/tokens.txt", modelType = "zipformer2",
    )

    /** Listens until cancelled, and calls [onHeard] each time someone says [name]. [learned] comes from [sounds]. */
    suspend fun listen(mic: Mic, name: WakeName, learned: Set<String>, onHeard: () -> Unit) {
        val spotter = KeywordSpotter(context.assets, KeywordSpotterConfig(modelConfig = model, maxActivePaths = 8, keywordsFile = "wake/keywords.txt"))
        val stream = spotter.createStream(name.keywords(learned))
        val leveller = Leveller()
        try {
            mic.stream(Long.MAX_VALUE) { chunk ->
                stream.acceptWaveform(leveller.level(samples(chunk)), Recorder.RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (spotter.getResult(stream).keyword.isNotEmpty()) {
                        spotter.reset(stream)
                        onHeard()
                    }
                }
            }
        } finally {
            stream.release()
            spotter.release()
        }
    }

    /** How the detector hears each recording of [name], written in its own sound alphabet. */
    suspend fun sounds(name: WakeName, recordings: List<ByteArray>): Set<String> = withContext(Dispatchers.Default) {
        val recognizer = OnlineRecognizer(context.assets, OnlineRecognizerConfig(modelConfig = model, enableEndpoint = false))
        try {
            name.plausible(recordings.flatMapTo(mutableSetOf()) { pcm -> listOf(1f, 0.2f).map { hear(recognizer, pcm, it) } })
        } finally {
            recognizer.release()
        }
    }

    private fun hear(recognizer: OnlineRecognizer, pcm: ByteArray, volume: Float): String {
        val stream = recognizer.createStream("")
        val leveller = Leveller()
        try {
            for (at in pcm.indices step Recorder.CHUNK) {
                val piece = samples(pcm.copyOfRange(at, minOf(at + Recorder.CHUNK, pcm.size)))
                stream.acceptWaveform(leveller.level(FloatArray(piece.size) { piece[it] * volume }), Recorder.RATE)
            }
            stream.acceptWaveform(FloatArray(Recorder.RATE / 2), Recorder.RATE) // lets the last sound through
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            return recognizer.getResult(stream).tokens.joinToString(" ")
        } finally {
            stream.release()
        }
    }

    private fun samples(pcm: ByteArray): FloatArray {
        val shorts = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(shorts.remaining()) { shorts[it] / 32_768f }
    }
}
