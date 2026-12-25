package com.hojayega.app.ui

import android.Manifest.permission.RECORD_AUDIO
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.agent.Line
import com.hojayega.app.agent.Who
import com.hojayega.app.audio.Recorder
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val assistant = App.of(context).assistant
    val state by assistant.ui.collectAsState()
    val scope = rememberCoroutineScope()
    val recorder = remember { Recorder() }
    val level by recorder.level.collectAsState()
    var recording by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var text by rememberSaveable { mutableStateOf("") }
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    val idle = state.busy == null && !recording

    val camera = rememberLauncherForActivityResult(TakePicture()) { taken -> if (taken) photo?.let(assistant::readDocument) }
    val files = rememberLauncherForActivityResult(OpenDocument()) { it?.let(assistant::readDocument) }

    fun record() {
        assistant.quiet()
        problem = null
        recording = true
        scope.launch {
            try {
                assistant.askByVoice(recorder.record())
            } catch (e: IllegalStateException) {
                problem = e.message
            } finally {
                recording = false
            }
        }
    }
    val microphone = rememberLauncherForActivityResult(RequestPermission()) { allowed ->
        if (allowed) record() else problem = "Allow the microphone to speak, or type your request."
    }
    DisposableEffect(Unit) { onDispose { recorder.stop() } }

    val list = rememberLazyListState()
    LaunchedEffect(state.lines.size) { if (state.lines.isNotEmpty()) list.animateScrollToItem(state.lines.lastIndex) }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.lines.isEmpty()) item { Welcome { text = it } }
            items(state.lines) { LineView(it) }
        }

        Column(
            Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).navigationBarsPadding().padding(16.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            state.shared?.let { SharedNote(it, assistant::clearShared) }
            problem?.let { Text(it, color = Marigold, style = MaterialTheme.typography.bodyMedium) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                DockAction("Scan bill", idle, Modifier.weight(1f)) {
                    val file = File(context.cacheDir, "photos").apply { mkdirs() }.resolve("document.jpg")
                    photo = FileProvider.getUriForFile(context, "com.hojayega.app.files", file).also(camera::launch)
                }
                MicButton(recording, state.busy != null, level) {
                    when {
                        state.busy != null -> assistant.stop()
                        recording -> recorder.stop()
                        context.checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED -> record()
                        else -> microphone.launch(RECORD_AUDIO)
                    }
                }
                DockAction("Open file", idle, Modifier.weight(1f)) { files.launch(arrayOf("image/*", "application/pdf")) }
            }
            Text(
                state.busy?.let { "$it… tap to stop" } ?: if (recording) "सुन रही हूँ… tap when done" else "Tap and speak",
                Modifier.align(Alignment.CenterHorizontally), color = Color.White, style = MaterialTheme.typography.labelMedium,
            )
            TextField(
                text, { text = it }, Modifier.fillMaxWidth(), maxLines = 4, shape = RoundedCornerShape(18.dp),
                placeholder = { Text("या यहाँ type करें") },
                trailingIcon = {
                    TextButton({ assistant.ask(text.trim()); text = "" }, enabled = text.isNotBlank() && idle) { Text("Go") }
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        }
    }

    state.approval?.let { approval ->
        AlertDialog(
            onDismissRequest = { approval.answer.complete(false) },
            containerColor = Color.White,
            title = { Text(approval.title, style = MaterialTheme.typography.titleLarge) },
            text = { Text(approval.body, style = MaterialTheme.typography.bodyLarge) },
            confirmButton = { Button({ approval.answer.complete(true) }) { Text("Yes, do it") } },
            dismissButton = { TextButton({ approval.answer.complete(false) }) { Text("No, stop") } },
        )
    }
}

/** The one loud thing on screen. Its rings follow the loudness of the user's voice. */
@Composable
private fun MicButton(recording: Boolean, busy: Boolean, level: Float, onClick: () -> Unit) {
    val loudness by animateFloatAsState(if (recording) 0.25f + level * 0.75f else 0f, label = "loudness")
    Box(
        Modifier.size(128.dp).drawBehind {
            for (ring in 1..3) drawCircle(Marigold.copy(alpha = 0.32f / ring), radius = 44.dp.toPx() + 20.dp.toPx() * loudness * ring / 3)
        },
        Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(104.dp), color = Marigold, strokeWidth = 5.dp)
        FilledIconButton(onClick, Modifier.size(88.dp), shape = CircleShape, colors = IconButtonDefaults.filledIconButtonColors(Marigold, Ink)) {
            val (icon, label) = when {
                busy -> R.drawable.ic_stop to "Stop"
                recording -> R.drawable.ic_check to "Finish speaking"
                else -> R.drawable.ic_mic to "Speak"
            }
            Icon(painterResource(icon), label, Modifier.size(40.dp))
        }
    }
}

@Composable
private fun DockAction(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) =
    TextButton(onClick, modifier, enabled, colors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color(0xFF7D79A3))) { Text(label) }

@Composable
private fun SharedNote(text: String, onRemove: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(Color(0xFF2C2763), RoundedCornerShape(14.dp)).padding(start = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f).padding(vertical = 8.dp), Color.White, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
    TextButton(onRemove, colors = ButtonDefaults.textButtonColors(contentColor = Marigold)) { Text("Remove") }
}

@Composable
private fun Welcome(onPick: (String) -> Unit) = Column {
    Text("बोलिए,\nहो जाएगा।", style = MaterialTheme.typography.displaySmall, color = Indigo)
    Text("Hindi, Hinglish or English. Try one of these:", Modifier.padding(top = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyLarge)
    listOf(
        "Kal subah 6 baje utha dena",
        "Mummy ko WhatsApp karo ki main late ho jaunga",
        "Doodh lana to-do list me daal do",
        "Mera kya kya pending hai?",
        "Blinkit pe doodh cart me daal do",
    ).forEach { example ->
        Text(
            example,
            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(Color.White)
                .clickable { onPick(example) }.padding(horizontal = 16.dp, vertical = 13.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun LineView(line: Line) = when (line.who) {
    Who.STEP -> Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = Leaf)
        Spacer(Modifier.width(10.dp))
        Text(line.text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
    Who.USER -> Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
        Text(line.text, Modifier.widthIn(max = 300.dp).background(Indigo, RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)).padding(16.dp, 11.dp), Color.White, style = MaterialTheme.typography.bodyLarge)
    }
    Who.ASSISTANT -> Text(line.text, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.titleLarge)
    Who.ERROR -> Text(
        line.text,
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(16.dp)).padding(14.dp),
        MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium,
    )
}
