package com.hojayega.app.sarvam

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class SarvamException(val status: Int, message: String) : IOException(message)

/** Direct REST calls to Sarvam. There is no Kotlin SDK, so request shapes follow the published OpenAPI spec. */
class SarvamClient(
    private val apiKey: () -> String,
    private val baseUrl: String = "https://api.sarvam.ai",
    private val pollMillis: Long = 2_500,
    private val retryMillis: Long = 1_500,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()

    /** The language Saaras last heard. */
    @Volatile var heard: Language? = null
        private set

    /** Saaras: speech to text. Audio must be 30 seconds or shorter. */
    suspend fun transcribe(wav: ByteArray, keyterms: List<String> = emptyList()): String {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", "saaras:v4")
            .addFormDataPart("mode", "codemix")
            .addFormDataPart("language_code", "unknown")
        val terms = keyterms.filter { it.length in 1..64 }.distinct().take(50)
        if (terms.isNotEmpty()) {
            form.addFormDataPart("keyterms", JsonArray(terms.map(::JsonPrimitive)).toString())
        }
        val reply = post("/speech-to-text", form.build())
        heard = Language.from(reply.text("language_code")) ?: heard
        return reply.text("transcript").trim()
    }

    /** Saaras, live: reports words as they are spoken and notices when the speaker stops. */
    fun live(keyterms: List<String>, onEvent: (Live) -> Unit): LiveSession {
        val url = (baseUrl + "/speech-to-text-realtime/ws").toHttpUrl().newBuilder()
            .addQueryParameter("model", "saaras:v4")
            .addQueryParameter("language_code", "auto")
            .addQueryParameter("mode", "codemix")
            .addQueryParameter("stream_type", "fast")
            .addQueryParameter("silence_duration_ms", "1200")
            .addQueryParameter("keyterms", JsonArray(keyterms.map(::JsonPrimitive)).toString())
            .build()
        val request = Request.Builder().url(url).header("api-subscription-key", key()).build()
        val listener = LiveSocket(::explain) {
            if (it is Live.Final) heard = Language.from(it.language) ?: heard
            onEvent(it)
        }
        return http.newWebSocket(request, listener).asSession()
    }

    /** Sarvam 105B: returns the assistant message, which holds `content`, `tool_calls`, or both. */
    suspend fun chat(messages: JsonArray, tools: JsonArray?): JsonObject {
        val body = buildJsonObject {
            put("model", "sarvam-105b")
            put("messages", messages)
            put("reasoning_effort", "low")
            put("temperature", 0.2)
            put("max_tokens", 3000)
            if (tools != null) {
                put("tools", tools)
                put("tool_choice", "auto")
                put("parallel_tool_calls", false)
            }
        }
        return post("/v2/chat/completions", body.asBody())["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")?.jsonObject
            ?: throw SarvamException(200, "Sarvam 105B returned no message")
    }

    /** Prism: probability from 0 to 1 that the answer to [question] about [state] is yes. */
    suspend fun yesProbability(state: JsonObject, question: String): Double {
        val body = buildJsonObject {
            put("model", "sarvam-prism")
            put("state", state)
            putJsonObject("questions") {
                putJsonObject("q") {
                    put("type", "noul")
                    put("instructions", question)
                }
            }
        }
        return post("/v2/systemone", body.asBody())["answers"]?.jsonObject?.get("q")
            ?.jsonObject?.get("noul")?.jsonPrimitive?.doubleOrNull
            ?: throw SarvamException(200, "Prism returned no answer")
    }

    /** Prism: picks the best of [options] (id to meaning) and says how likely it is, from 0 to 1. Include an "other" option. */
    suspend fun choose(state: JsonObject, question: String, options: Map<String, String>): Pair<String, Double> {
        val body = buildJsonObject {
            put("model", "sarvam-prism")
            put("state", state)
            putJsonObject("questions") {
                putJsonObject("q") {
                    put("type", "choice")
                    put("instructions", question)
                    putJsonObject("criteria") { options.forEach { (id, meaning) -> put(id, meaning) } }
                }
            }
        }
        val answer = post("/v2/systemone", body.asBody())["answers"]?.jsonObject?.get("q")?.jsonObject
        val choice = answer?.get("choice")?.jsonPrimitive?.contentOrNull
        val probability = answer?.get("probabilities")?.jsonObject?.get(choice)?.jsonPrimitive?.doubleOrNull
        if (choice == null || probability == null) throw SarvamException(200, "Prism returned no answer")
        return choice to probability
    }

    /** Bulbul: text to WAV, in the language of the text's script. Indian words should be in their own script. */
    suspend fun speak(text: String, hint: Language? = heard): ByteArray {
        val language = Language.of(text, hint) ?: Language.ENGLISH
        val body = buildJsonObject {
            put("text", text.take(2_500))
            put("model", "bulbul:v4-flash")
            put("language_code", language.code)
            put("speaker", language.speaker)
        }
        val audio = post("/text-to-speech", body.asBody())["audios"]?.jsonArray?.firstOrNull()
            ?: throw SarvamException(200, "Bulbul returned no audio")
        return Base64.getDecoder().decode(audio.jsonPrimitive.content)
    }

    /** Instant voice cloning: saves a voice from a short recording and returns its id. */
    suspend fun createVoice(wav: ByteArray, languageCode: String): String {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "voice.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("name", "Ho Jayega me")
            .addFormDataPart("language", languageCode)
            .build()
        return post("/voices/create", form)["data"]?.jsonObject?.text("voice_id")?.takeIf { it.isNotEmpty() }
            ?: throw SarvamException(200, "Sarvam returned no voice")
    }

    /** [text] spoken in a saved cloned voice, as WAV. */
    suspend fun speakAs(voiceId: String, text: String, languageCode: String): ByteArray {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("voice_id", voiceId)
            .addFormDataPart("text", text.take(1_000))
            .addFormDataPart("language_code", languageCode)
            .build()
        val audio = post("/voices/clone", form).text("audio_b64")
        if (audio.isEmpty()) throw SarvamException(200, "Sarvam returned no audio")
        return Base64.getDecoder().decode(audio)
    }

    /**
     * [speakAs], but the sound arrives while the rest of it is still being made: 16-bit mono samples at [VOICE_RATE] Hz,
     * with no sample split between two pieces. Cancelling the collector drops the connection.
     */
    fun streamAs(voiceId: String, text: String, languageCode: String): Flow<ByteArray> = callbackFlow {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("voice_id", voiceId)
            .addFormDataPart("text", text.take(1_000))
            .addFormDataPart("language_code", languageCode)
            .addFormDataPart("output_audio_codec", "linear16")
            .addFormDataPart("speech_sample_rate", "$VOICE_RATE")
            .build()
        val call = http.newCall(Request.Builder().url("$baseUrl/voices/clone/stream").header("api-subscription-key", key()).post(form).build())
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!it.isSuccessful) throw SarvamException(it.code, explain(it.code, it.body.string()))
                        val source = it.body.source()
                        val buffer = ByteArray(8_192)
                        var kept = 0 // the first half of a sample that is still on its way
                        var any = false
                        while (true) {
                            val read = source.read(buffer, kept, buffer.size - kept)
                            if (read < 0) break
                            val whole = (kept + read) / 2 * 2
                            kept = kept + read - whole
                            if (whole == 0) continue
                            trySendBlocking(buffer.copyOf(whole))
                            any = true
                            if (kept == 1) buffer[0] = buffer[whole]
                        }
                        if (!any) throw SarvamException(200, "Sarvam returned no audio")
                    }
                    close()
                } catch (e: IOException) {
                    close(e)
                }
            }
        })
        awaitClose { call.cancel() }
    }.buffer(Channel.UNLIMITED).retryWhen { e, attempt ->
        // A busy server says so before any sound, so nothing is heard twice.
        (e is SarvamException && e.status in RETRYABLE && attempt < 2).also { if (it) delay(retryMillis * (attempt + 1)) }
    }

    suspend fun deleteVoice(voiceId: String) {
        send(Request.Builder().url("$baseUrl/voices/delete/$voiceId").delete())
    }

    /** Mayura: [text] in the language [code]. */
    suspend fun translate(text: String, code: String): String {
        val body = buildJsonObject {
            put("input", text.take(1_000))
            put("source_language_code", "auto")
            put("target_language_code", code)
            put("model", "mayura:v1")
            put("mode", "modern-colloquial")
            put("speaker_gender", "Female") // Bulbul's voices here are women's
        }
        return post("/translate", body.asBody()).text("translated_text").ifBlank { text }
    }

    /** Document AI: pulls the [schema] fields out of an image or PDF. */
    suspend fun extract(bytes: ByteArray, fileName: String, mime: String, schema: JsonObject): JsonObject {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody(mime.toMediaType()))
            .addFormDataPart("schema", schema.toString())
            .addFormDataPart("output_format", "json")
            .build()
        val job = post("/doc-ai/v1/job/extract", form).text("job_id")
        repeat(48) {
            delay(pollMillis)
            val status = get("/doc-ai/v1/job/$job/status")
            when (status.text("status").lowercase()) {
                "completed", "partially_completed" ->
                    return get("/doc-ai/v1/job/$job/results")["result"] as? JsonObject
                        ?: throw SarvamException(200, "Document AI returned no fields")
                "failed", "rejected" -> throw SarvamException(
                    200, (status["error"] as? JsonObject)?.text("message") ?: "Document AI could not read this file",
                )
            }
        }
        throw SarvamException(408, "Document AI took too long")
    }

    private suspend fun get(path: String) = send(Request.Builder().url(baseUrl + path).get())
    private suspend fun post(path: String, body: RequestBody) = send(Request.Builder().url(baseUrl + path).post(body))

    private fun key() = apiKey().ifBlank { throw SarvamException(401, "Add your Sarvam API key in Settings first") }

    private suspend fun send(builder: Request.Builder): JsonObject {
        val request = builder.header("api-subscription-key", key()).build()
        var attempt = 0
        while (true) {
            val (code, text) = http.newCall(request).await()
            if (code in 200..299) return Json.parseToJsonElement(text).jsonObject
            if (code in RETRYABLE && attempt < 2) {
                attempt++
                delay(retryMillis * attempt)
                continue
            }
            throw SarvamException(code, explain(code, text))
        }
    }

    private fun explain(code: Int, body: String): String {
        val detail = runCatching {
            val json = Json.parseToJsonElement(body).jsonObject
            ((json["error"] as? JsonObject) ?: json).text("message")
        }.getOrDefault("")
        return when (code) {
            401, 403 -> "Sarvam rejected the API key. Check it in Settings."
            402 -> "Your Sarvam credits have run out."
            429 -> "Sarvam is getting too many requests. Try again in a minute."
            else -> "Sarvam error $code. $detail".trim()
        }
    }

    private suspend fun Call.await(): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching { response.use { it.code to it.body.string() } }
                if (cont.isActive) result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
            }
        })
    }

    companion object {
        /** Samples a second in what [streamAs] sends. */
        const val VOICE_RATE = 22_050
        private val RETRYABLE = setOf(429, 502, 503)
    }
}

private fun JsonObject.asBody() = toString().toRequestBody("application/json".toMediaType())

/** The string value of [key], or an empty string when it is missing or null. */
fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
