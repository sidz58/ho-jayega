package com.hojayega.app.docs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import com.hojayega.app.sarvam.SarvamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import kotlin.math.max

/** Reads a bill, notice or letter with Sarvam Document AI. */
class BillReader(private val context: Context, private val sarvam: SarvamClient) {

    suspend fun read(uri: Uri): JsonObject = withContext(Dispatchers.IO) {
        if (context.contentResolver.getType(uri) == "application/pdf") {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Could not open that file")
            require(bytes.size < 20_000_000) { "That PDF is larger than 20 MB" }
            sarvam.extract(bytes, "document.pdf", "application/pdf", SCHEMA)
        } else {
            // Re-encoding handles HEIC photos and rotation, and keeps the upload small.
            val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > 2_400) decoder.setTargetSize(info.size.width * 2_400 / longest, info.size.height * 2_400 / longest)
            }
            readImage(image)
        }
    }

    suspend fun readImage(image: Bitmap): JsonObject {
        val jpeg = ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        return sarvam.extract(jpeg, "document.jpg", "image/jpeg", SCHEMA)
    }

    companion object {
        val SCHEMA: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                field("document_type", "string", "Bill, notice, appointment letter, receipt or other")
                field("issuer", "string", "Company or office that issued it")
                field("amount_due", "number", "Total amount to pay, in rupees")
                field("due_date", "string", "Last date to pay or act, as YYYY-MM-DD")
                field("reference_number", "string", "Consumer, account or reference number")
                field("action_needed", "string", "What the recipient has to do, in one short sentence")
            }
        }

        private fun JsonObjectBuilder.field(name: String, type: String, about: String) =
            putJsonObject(name) { put("type", type); put("description", about) }
    }
}
