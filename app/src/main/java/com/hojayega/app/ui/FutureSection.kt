package com.hojayega.app.ui

import android.Manifest.permission.RECORD_AUDIO
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.audio.Player
import com.hojayega.app.audio.Recorder
import com.hojayega.app.tasks.Calls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

private const val CONSENT = "मेरी इजाज़त है कि Ho Jayega मेरी आवाज़ की copy बनाए, ताकि कल से मुझे phone आ सके। " +
    "जो काम आज हो सकता है, उसे कल पर क्यों छोड़ना? चलिए, आज ही निपटा देते हैं।"
private val VOICE_ID = Regex("svc-[A-Za-z0-9-]+")
private const val CONSENT_ENGLISH = "I allow Ho Jayega to copy my voice, so that tomorrow can call me. Why leave for tomorrow what can be done today?"

/** Teaching the app your voice, and whether tomorrow may ring by itself. */
@Composable
fun FutureSection() {
    val context = LocalContext.current
    val app = App.of(context)
    val scope = rememberCoroutineScope()
    var voice by remember { mutableStateOf(app.settings.voiceId) }
    var rings by remember { mutableStateOf(app.settings.futureCalls) }
    var recording by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var pasted by remember { mutableStateOf("") }
    var madeHere by remember { mutableStateOf(app.settings.voiceMadeHere) }

    fun attempt(work: suspend () -> Unit) {
        scope.launch {
            problem = null
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "Something went wrong"
            } finally {
                recording = false
                working = false
                app.wakeTest.value = false
            }
        }
    }

    fun record() = attempt {
        app.wakeTest.value = true
        recording = true
        val sound = ByteArrayOutputStream()
        app.mic.stream(Recorder.RATE * 2 * 15L) { sound.write(it) }
        recording = false
        require(sound.size() > Recorder.RATE * 2 * 6) { "Too short. Read the whole sentence, about 10 seconds." }
        working = true
        val made = app.sarvam.createVoice(Recorder.wav(sound.toByteArray()), app.settings.language?.code ?: "hi-IN")
        app.settings.voiceId?.takeIf { madeHere }?.let { old -> runCatching { app.sarvam.deleteVoice(old) } }
        app.settings.voiceId = made
        app.settings.voiceMadeHere = true
        voice = made
        madeHere = true
    }

    /** A voice already saved in Sarvam. It says one line first, which shows that the ID works and whose voice it is. */
    fun use() = attempt {
        val id = pasted.trim()
        require(VOICE_ID.matches(id)) { "A voice ID starts with svc-" }
        working = true
        val hello = app.sarvam.speakAs(id, "नमस्ते, मैं कल वाले आप हूँ।", "hi-IN")
        app.settings.voiceId?.takeIf { madeHere && it != id }?.let { old -> runCatching { app.sarvam.deleteVoice(old) } }
        if (app.settings.voiceId != id) {
            app.settings.voiceId = id
            app.settings.voiceMadeHere = false
            voice = id
            madeHere = false
        }
        pasted = ""
        Player(context).play(hello)
    }

    val microphone = rememberLauncherForActivityResult(RequestPermission()) { if (it) record() else problem = "Allow the microphone first." }

    Section(R.drawable.ic_mic, "Tomorrow's you", voice != null) {
        Note("Record your own voice, and tomorrow's you calls about what you keep putting off. The clip is sent to Sarvam and stored there as a voice until you delete it. Only use your own voice.")
        Note("Read aloud:\n$CONSENT\n($CONSENT_ENGLISH)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                if (recording) app.mic.stop()
                else if (context.checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED) record()
                else microphone.launch(RECORD_AUDIO)
            }, enabled = !working) { Text(if (recording) "Stop" else if (working) "Making your voice…" else if (voice != null) "Record again" else "Record my voice") }
            if (voice != null) OutlinedButton({
                attempt {
                    working = true
                    if (madeHere) app.sarvam.deleteVoice(voice!!)
                    app.settings.voiceId = null
                    voice = null
                }
            }, enabled = !working && !recording) { Text(if (madeHere) "Delete" else "Remove") }
        }
        OutlinedTextField(
            pasted, { pasted = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Or paste your saved voice ID (svc-…)") },
        )
        OutlinedButton({ use() }, enabled = pasted.isNotBlank() && !working && !recording) { Text(if (working) "Checking…" else "Use this voice") }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Row(
            Modifier.fillMaxWidth().toggleable(rings, role = Role.Switch) { rings = it; app.settings.futureCalls = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Let tomorrow ring me about to-dos I keep putting off", Modifier.weight(1f))
            Switch(rings, null)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ Calls.ringSoon(context, 10) }) { Text("Ring me in 10 seconds") }
            if (Build.VERSION.SDK_INT >= 34 && !context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) {
                OutlinedButton({
                    context.startActivity(Intent(ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}")))
                }) { Text("Allow full screen") }
            }
        }
    }
}
