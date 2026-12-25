package com.hojayega.app.phone

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone

data class Contact(val id: String, val name: String, val number: String)

object Contacts {
    private val COLUMNS = arrayOf(Phone._ID, Phone.DISPLAY_NAME, Phone.NUMBER)

    fun search(context: Context, names: List<String>): List<Contact> =
        names.filter { it.isNotBlank() }.take(8)
            .flatMap { query(context, Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(it.trim())), null, null) }
            .distinctBy { it.name to it.number.filter(Char::isDigit).takeLast(10) }
            .take(8)

    fun byId(context: Context, id: String): Contact? =
        query(context, Phone.CONTENT_URI, "${Phone._ID} = ?", arrayOf(id)).firstOrNull()

    private fun query(context: Context, uri: Uri, where: String?, args: Array<String>?): List<Contact> =
        context.contentResolver.query(uri, COLUMNS, where, args, null)?.use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val number = rows.getString(2) ?: continue
                    add(Contact(rows.getString(0), rows.getString(1) ?: number, number))
                }
            }
        }.orEmpty()

    /** WhatsApp links need the full number with its country code and no plus sign. */
    fun internationalNumber(number: String, countryCode: String): String {
        val digits = number.filter(Char::isDigit)
        return when {
            number.trim().startsWith("+") -> digits
            digits.startsWith("00") -> digits.drop(2)
            digits.startsWith("0") -> countryCode + digits.dropWhile { it == '0' }
            digits.length > 10 -> digits
            else -> countryCode + digits
        }
    }
}
