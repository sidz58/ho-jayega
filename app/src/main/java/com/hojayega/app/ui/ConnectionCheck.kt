package com.hojayega.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.hojayega.app.App
import com.hojayega.app.agent.AgentLoop
import com.hojayega.app.docs.BillReader
import com.hojayega.app.sarvam.text
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

data class CheckResult(val name: String, val error: String?)

/** Calls every Sarvam product once. Costs about ₹1 to ₹2, mostly for the Document AI page. */
suspend fun checkSarvam(context: Context, onResult: (List<CheckResult>) -> Unit) {
    val app = App.of(context)
    val results = mutableListOf<CheckResult>()
    suspend fun check(name: String, call: suspend () -> Unit) {
        val error = try { call(); null } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "failed" }
        results += CheckResult(name, error)
        onResult(results.toList())
    }
    onResult(emptyList())
    check("Sarvam 105B") {
        val reply = app.sarvam.chat(buildJsonArray { add(AgentLoop.message("user", "Reply with the word OK")) }, null)
        check(reply.text("content").isNotBlank()) { "empty reply" }
    }
    check("Prism") { app.sarvam.yesProbability(buildJsonObject { put("label", "Send") }, "Does pressing this send something?") }
    var speech: ByteArray? = null
    check("Bulbul") { speech = app.sarvam.speak("कल सुबह छह बजे alarm लगा दो") }
    check("Saaras") {
        val audio = checkNotNull(speech) { "not tested, because it needs Bulbul's audio" }
        check(app.sarvam.transcribe(audio).isNotBlank()) { "empty transcript" }
    }
    check("Document AI") {
        val fields = BillReader(context, app.sarvam).readImage(sampleBill())
        check("1240" in fields["amount_due"].toString()) { "misread the sample bill: $fields" }
    }
}

private fun sampleBill(): Bitmap = Bitmap.createBitmap(1000, 700, Bitmap.Config.ARGB_8888).also { bitmap ->
    val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 44f }
    listOf("SAMPLE ELECTRICITY BOARD", "Electricity bill", "Consumer number: 123456789", "Amount due: Rs. 1240", "Due date: 05 January 2027")
        .forEachIndexed { i, line -> canvas.drawText(line, 60f, 110f + i * 100, paint) }
}
