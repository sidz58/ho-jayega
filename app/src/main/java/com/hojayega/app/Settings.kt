package com.hojayega.app

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.hojayega.app.audio.WakeName
import com.hojayega.app.sarvam.Language
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** App settings. The Sarvam key is encrypted with a key that never leaves Android Keystore. */
class Settings(private val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Volatile var apiKey: String = runCatching { decrypt(prefs.getString("key", null)) }.getOrDefault("")
        set(value) {
            field = value.trim()
            prefs.edit { if (field.isEmpty()) remove("key") else putString("key", encrypt(field)) }
        }

    var countryCode: String
        get() = prefs.getString("country", null) ?: "91"
        set(value) = prefs.edit { putString("country", value.filter(Char::isDigit)) }

    /** The language to reply in, or null to follow the user. */
    var language: Language?
        get() = Language.from(prefs.getString("language", null))
        set(value) = prefs.edit { if (value == null) remove("language") else putString("language", value.code) }

    /** The user's own cloned voice, or null when they have not recorded one. */
    var voiceId: String?
        get() = prefs.getString("voice", null)
        set(value) = prefs.edit { if (value == null) remove("voice") else putString("voice", value) }

    /** False for a voice that was made elsewhere and pasted in. The app never deletes such a voice from Sarvam. */
    var voiceMadeHere: Boolean
        get() = prefs.getBoolean("voiceMadeHere", true)
        set(value) = prefs.edit { putBoolean("voiceMadeHere", value) }

    /** Whether "tomorrow's you" may ring without being asked. */
    var futureCalls: Boolean
        get() = prefs.getBoolean("futureCalls", false)
        set(value) = prefs.edit { putBoolean("futureCalls", value) }

    var speakReplies: Boolean
        get() = prefs.getBoolean("speak", true)
        set(value) = prefs.edit { putBoolean("speak", value) }

    /** Whether reels are read out loud. Someone who chose a quiet app gets quiet reels, until they say otherwise. */
    var reelSound: Boolean
        get() = prefs.getBoolean("reelSound", speakReplies)
        set(value) = prefs.edit { putBoolean("reelSound", value) }

    private val listening = MutableStateFlow(prefs.getBoolean("wakeOn", false))
    val wakeOn: StateFlow<Boolean> = listening
    fun setWakeOn(on: Boolean) { listening.value = on; prefs.edit { putBoolean("wakeOn", on) } }

    private val chosenName = MutableStateFlow(WakeName.entries.find { it.name == prefs.getString("wakeName", null) } ?: WakeName.JAYA)
    val wakeName: StateFlow<WakeName> = chosenName
    fun setWakeName(name: WakeName) { chosenName.value = name; prefs.edit { putString("wakeName", name.name) } }

    /** How the user says a wake-up name, in the detector's own sound alphabet. */
    fun wakeSounds(name: WakeName): Set<String> = name.plausible(prefs.getStringSet("wakeSounds-$name", null).orEmpty())
    fun learnWakeSounds(name: WakeName, sounds: Set<String>) = prefs.edit { putStringSet("wakeSounds-$name", sounds) }

    private val chosenTheme = MutableStateFlow(ThemeMode.entries.find { it.name == prefs.getString("theme", null) } ?: ThemeMode.SYSTEM)
    val theme: StateFlow<ThemeMode> = chosenTheme

    fun setTheme(mode: ThemeMode) {
        chosenTheme.value = mode
        prefs.edit { putString("theme", mode.name) }
        // Tells Android too, so the launch screen matches. Older versions only have the in-app colours.
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (mode) {
                ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }

    /** For the floating card, which is drawn outside Compose. */
    val isDark: Boolean
        get() = when (theme.value) {
            ThemeMode.SYSTEM -> context.resources.configuration.isNightModeActive
            else -> theme.value == ThemeMode.DARK
        }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
        }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(saved: String?): String {
        val bytes = Base64.decode(saved ?: return "", Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, 12)) }
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    private companion object {
        const val ALIAS = "sarvam"
        const val CIPHER = "AES/GCM/NoPadding"
    }
}
