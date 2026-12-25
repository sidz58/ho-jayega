package com.hojayega.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.audio.ListeningService
import com.hojayega.app.audio.Mic
import com.hojayega.app.audio.Recorder
import com.hojayega.app.audio.WakeName
import com.hojayega.app.audio.WakeWord
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

private const val TIMES = 10

/** Switches the wake-up name on, teaches the app how the user says it, and counts how often it is heard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WakeSection(microphoneAllowed: Boolean, phoneControl: Boolean) {
    val context = LocalContext.current
    val app = App.of(context)
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val wake = remember { WakeWord(context.applicationContext) }
    val on by app.settings.wakeOn.collectAsState()
    val name by app.settings.wakeName.collectAsState()
    var learned by remember(name) { mutableStateOf(app.settings.wakeSounds(name)) }
    var message by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<Job?>(null) }

    fun run(work: suspend () -> Unit) {
        app.assistant.quiet()
        app.wakeTest.value = true
        running = scope.launch {
            try { work() } catch (e: IllegalStateException) { message = e.message }
        }.also { it.invokeOnCompletion { app.wakeTest.value = false; running = null } }
    }

    fun teach() = run {
        val recordings = mutableListOf<ByteArray>()
        for (i in 1..TIMES) {
            message = if (i <= TIMES / 2) "$i of $TIMES: get ready…" else "$i of $TIMES: phone at arm's length or on a table…"
            delay(if (i == TIMES / 2 + 1) 3_500 else 900)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            message = "$i of $TIMES: say \"${name.phrase}\" now"
            recordings += app.mic.take(seconds = 2.2f)
        }
        message = "Learning…"
        val sounds = wake.sounds(name, recordings)
        if (sounds.isEmpty()) message = "I couldn't make out the name. Try again somewhere quieter." else {
            app.settings.learnWakeSounds(name, sounds)
            learned = sounds
            message = "Done. I know how you say it now."
        }
    }

    fun tryIt() = run {
        var heard = 0
        message = "Say \"${name.phrase}\". Heard: 0"
        wake.listen(app.mic, name, learned) {
            heard++
            message = "Say \"${name.phrase}\". Heard: $heard"
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    Section(R.drawable.ic_mic, "Wake-up name", ready = on && microphoneAllowed) {
        Row(
            Modifier.fillMaxWidth().toggleable(on, microphoneAllowed, Role.Switch) {
                app.settings.setWakeOn(it)
                ListeningService.startIfOn(context)
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Wake up when I say \"${name.phrase}\"", Modifier.weight(1f))
            Switch(on, null, enabled = microphoneAllowed)
        }
        Note(
            if (!microphoneAllowed) "Allow the microphone first, under Permissions."
            else if (phoneControl) "Works here and over other apps while the phone is unlocked. The name is recognised on your phone. Only what you say after it goes to Sarvam."
            else "Works only inside this app for now. Turn on Phone control to use it over other apps.",
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in WakeName.entries) FilterChip(choice == name, {
                app.settings.setWakeName(choice)
                message = null
            }, { Text(choice.phrase) }, enabled = running == null)
        }
        Note(if (learned.isEmpty()) "If it misses you, press Teach and say the name $TIMES times." else "The app has learned how you say this name.")
        message?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
        val job = running
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (job != null) FilledTonalButton({ job.cancel() }) { Text("Stop") } else {
                Button(::teach, enabled = microphoneAllowed) { Text(if (learned.isEmpty()) "Teach" else "Teach again") }
                FilledTonalButton(::tryIt, enabled = microphoneAllowed) { Text("Try it") }
            }
        }
        if (on) {
            Note("If it stops listening after a while, open App info, then Battery, and choose \"Unrestricted\".")
            OutlinedButton({ context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("App info") }
        }
    }
}

private suspend fun Mic.take(seconds: Float): ByteArray {
    val sound = ByteArrayOutputStream()
    stream((Recorder.RATE * 2 * seconds).toLong()) { sound.write(it, 0, it.size) }
    return sound.toByteArray()
}
