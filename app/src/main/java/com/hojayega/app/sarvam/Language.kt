package com.hojayega.app.sarvam

/** The 11 languages that Bulbul can speak. [speaker] is its voice for each, a woman's everywhere, because the app speaks of itself as one. */
enum class Language(val code: String, val label: String, val speaker: String, private val script: CharRange?) {
    HINDI("hi-IN", "Hindi", "simran_enhi_customer", '\u0900'..'\u097F'),
    ENGLISH("en-IN", "English", "simran_en_customer", null),
    BENGALI("bn-IN", "Bengali", "roopa_bn_conversational", '\u0980'..'\u09FF'),
    GUJARATI("gu-IN", "Gujarati", "pooja_gu_conversational", '\u0A80'..'\u0AFF'),
    KANNADA("kn-IN", "Kannada", "chaitra_kn_conversation", '\u0C80'..'\u0CFF'),
    MALAYALAM("ml-IN", "Malayalam", "simran_en_customer", '\u0D00'..'\u0D7F'),
    MARATHI("mr-IN", "Marathi", "ishita_mr_conversational", null),
    ODIA("od-IN", "Odia", "simran_en_customer", '\u0B00'..'\u0B7F'),
    PUNJABI("pa-IN", "Punjabi", "simran_enhi_customer", '\u0A00'..'\u0A7F'),
    TAMIL("ta-IN", "Tamil", "kavitha_te_conversation", '\u0B80'..'\u0BFF'),
    TELUGU("te-IN", "Telugu", "kavitha_te_conversation", '\u0C00'..'\u0C7F');

    companion object {
        /** Saaras calls Odia "or-IN" on the live connection. */
        fun from(code: String?): Language? = if (code == "or-IN") ODIA else entries.find { it.code == code }

        /** The language of [text] by its script, or null for Latin letters. Marathi shares Hindi's script, so [hint] settles it. */
        fun of(text: String, hint: Language? = null): Language? {
            val found = entries.firstOrNull { language -> language.script != null && text.any { it in language.script && it != '\u0964' && it != '\u0965' } }
            return if (found == HINDI && hint == MARATHI) MARATHI else found
        }
    }
}
