package com.hojayega.app.ui

import android.Manifest.permission.RECORD_AUDIO
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.agent.Line
import com.hojayega.app.agent.Nipta
import com.hojayega.app.agent.Who
import java.io.File
import java.time.LocalDateTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val assistant = App.of(context).assistant
    val mic = App.of(context).mic
    val state by assistant.ui.collectAsState()
    // Only the change between silent and speaking redraws the screen. The orb reads the loudness itself.
    val voice = assistant.voice.collectAsState()
    val speaking by remember { derivedStateOf { voice.value != null } }
    var problem by remember { mutableStateOf<String?>(null) }
    var text by rememberSaveable { mutableStateOf("") }
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    val hearing = state.hearing
    val round = state.round
    val free = state.busy == null && hearing == null && round == null
    // A question can be answered by typing as well, also while the microphone is open.
    val canType = if (round != null) round.question != null else state.busy == null
    val tasks by App.of(context).tasks.tasks.collectAsState()
    val due = Nipta.current(tasks.filter { !it.done }, LocalDateTime.now()).size
    val rings = App.of(context).settings.futureCalls
    val mood = state.mood(speaking)
    val settings = App.of(context).settings
    val wakeOn by settings.wakeOn.collectAsState()
    val wakeName by settings.wakeName.collectAsState()
    val visible = App.of(context).visible

    val camera = rememberLauncherForActivityResult(TakePicture()) { taken -> if (taken) photo?.let(assistant::readDocument) }
    val files = rememberLauncherForActivityResult(OpenDocument()) { it?.let(assistant::readDocument) }

    fun record() {
        problem = null
        assistant.listen()
    }
    val microphone = rememberLauncherForActivityResult(RequestPermission()) { allowed ->
        if (allowed) record() else problem = "Allow the microphone to speak, or type your request."
    }
    DisposableEffect(Unit) { onDispose { if (visible.value) assistant.cancelListening() } }

    val view = LocalView.current
    val counting = round?.countdown != null
    DisposableEffect(counting) {
        view.keepScreenOn = counting
        onDispose { view.keepScreenOn = false }
    }

    val list = rememberLazyListState()
    // The list also gets shorter when a card or button appears below it, which would hide the newest line.
    val listHeight by remember { derivedStateOf { list.layoutInfo.viewportSize.height } }
    LaunchedEffect(state.lines.size, listHeight) { if (state.lines.isNotEmpty()) list.animateScrollToItem(state.lines.lastIndex) }

    fun speak() {
        when {
            hearing != null -> assistant.finishListening()
            state.busy != null -> assistant.stop()
            counting -> assistant.finishCountdown()
            context.checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED -> record()
            else -> microphone.launch(RECORD_AUDIO)
        }
    }
    val level = { if (hearing != null) mic.level.value else voice.value ?: 0f }
    val caption = when (mood) {
        Mood.IDLE -> if (wakeOn && round == null) "Tap, or say \"${wakeName.phrase}\"" else "Tap and speak"
        Mood.LISTENING -> hearing.orEmpty().ifEmpty { "Listening… tap to send now" }
        Mood.THINKING -> "${state.busy}… tap to stop"
        Mood.SPEAKING -> "Speaking… tap to reply"
        Mood.FOCUS -> "Go ahead, I'm here. Tap when you finish."
    }
    val typing = WindowInsets.isImeVisible

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val empty = state.lines.isEmpty()
        val orbSize = minOf(230.dp, maxHeight * 0.3f)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Before the first request the orb is the whole point. After it, the conversation gets the room.
            if (empty) Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                Greeting()
                // The keyboard needs the room, so the orb steps aside while the user types.
                if (!typing || !free) {
                    VoiceOrb(mood, level, Modifier.padding(top = 8.dp).size(orbSize), round?.countdown) { speak() }
                    Caption(caption, mood, !hearing.isNullOrEmpty(), assistant::quiet)
                }
            } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = PaddingValues(20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(state.lines) { LineView(it) }
            }

            if (round != null) RoundCard(round, assistant::choose)
            else if (free && due > 0 && !typing) Actions(
                due, rings,
                onClear = { problem = null; assistant.niptaDo() },
                onFuture = { context.startActivity(CallActivity.intent(context)) },
            )
            if (!empty && mood != Mood.IDLE) Caption(caption, mood, !hearing.isNullOrEmpty(), assistant::quiet)

            problem?.let { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (empty && !typing) Examples { text = it }
            Composer(
                text, { text = it }, free, canType, state.shared, assistant::clearShared,
                onScan = {
                    val file = File(context.cacheDir, "photos").apply { mkdirs() }.resolve("document.jpg")
                    photo = FileProvider.getUriForFile(context, "com.hojayega.app.files", file).also(camera::launch)
                },
                onFile = { files.launch(arrayOf("image/*", "application/pdf")) },
                onSend = { focus.clearFocus(); problem = null; assistant.ask(text.trim()); text = "" },
                // The small orb makes way for the send button once there is something to send.
                orb = if (empty || text.isNotBlank() && hearing == null) null else {
                    { VoiceOrb(mood, level, Modifier.size(84.dp), round?.countdown, compact = true) { speak() } }
                },
            )
        }
    }

    state.approval?.let { approval ->
        AlertDialog(
            onDismissRequest = { approval.answer.complete(false) },
            icon = { LucideIcon(R.drawable.ic_shield_check) },
            title = { Text(approval.title, style = MaterialTheme.typography.titleLarge) },
            text = { Text(approval.body, style = MaterialTheme.typography.bodyLarge) },
            confirmButton = { Button({ approval.answer.complete(true) }) { Text("Yes, do it") } },
            dismissButton = { TextButton({ approval.answer.complete(false) }) { Text("No, stop") } },
        )
    }
}

@Composable
fun LucideIcon(@DrawableRes icon: Int, description: String? = null, modifier: Modifier = Modifier.size(24.dp), tint: Color = LocalContentColor.current) =
    Icon(painterResource(icon), description, modifier, tint)

@Composable
private fun Greeting() = Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
        "Say it.\nHo jayega.", textAlign = TextAlign.Center,
        style = MaterialTheme.typography.displayMedium.copy(brush = SunriseBrush),
    )
    Text(
        "Hinglish, English and 10 Indian languages", Modifier.padding(top = 4.dp),
        MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
    )
}

/** What the orb is doing, and the way to hush it. */
@Composable
private fun Caption(text: String, mood: Mood, hearing: Boolean, onQuiet: () -> Unit) =
    Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, Modifier.weight(1f, fill = false).padding(horizontal = 24.dp), textAlign = TextAlign.Center,
            maxLines = 3, overflow = TextOverflow.StartEllipsis,
            color = if (hearing) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
        )
        if (mood == Mood.SPEAKING) IconButton(onQuiet) { LucideIcon(R.drawable.ic_volume_x, "Stop the voice") }
    }

/** The two ways to stop putting things off: go through the list now, or hear from the one who has to live with it. */
@Composable
private fun Actions(due: Int, rings: Boolean, onClear: () -> Unit, onFuture: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
        val colors = MaterialTheme.colorScheme
        Surface(onClear, Modifier.weight(1f).fillMaxHeight(), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerHigh) {
            Action(R.drawable.ic_list_todo, "Nipta do", "$due to do today", colors.primary, colors.onSurface, colors.onSurfaceVariant)
        }
        Surface(onFuture, Modifier.weight(1f).fillMaxHeight(), shape = MaterialTheme.shapes.medium, color = Color.Transparent) {
            Box(Modifier.background(SunriseBrush), propagateMinConstraints = true) {
                Action(R.drawable.ic_phone, "Future You", if (rings) "Call now · auto on" else "Get a call now", Color.White, Color.White, Color.White)
            }
        }
    }

@Composable
private fun Action(@DrawableRes icon: Int, title: String, note: String, tint: Color, color: Color, quiet: Color) =
    Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LucideIcon(icon, null, Modifier.size(20.dp), tint)
            Text(title, Modifier.padding(start = 8.dp), color = color, style = MaterialTheme.typography.labelLarge)
        }
        Text(note, color = quiet, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
    }

private val examples = listOf(
    R.drawable.ic_alarm_clock to "Wake me at 6 tomorrow",
    R.drawable.ic_clipboard_list to "What is pending today?",
    R.drawable.ic_message_circle to "WhatsApp Mum that I will be late",
    R.drawable.ic_list_todo to "Add buy milk to my list",
    R.drawable.ic_shopping_cart to "Put milk in my Blinkit cart",
)

@Composable
private fun Examples(onPick: (String) -> Unit) = Row(
    // Cards share the height of the tallest one, so large text settings are not cut off.
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp).height(IntrinsicSize.Max),
    Arrangement.spacedBy(10.dp),
) {
    for ((icon, example) in examples) {
        Surface({ onPick(example) }, Modifier.width(180.dp).fillMaxHeight(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                LucideIcon(icon, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
                Text(example, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Composer(
    text: String, onText: (String) -> Unit, free: Boolean, canType: Boolean, shared: String?, onRemoveShared: () -> Unit,
    onScan: () -> Unit, onFile: () -> Unit, onSend: () -> Unit, orb: (@Composable () -> Unit)?,
) = Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = if (orb == null) 12.dp else 4.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Surface(Modifier.weight(1f), shape = RoundedCornerShape(30.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            shared?.let {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, top = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    LucideIcon(R.drawable.ic_file_text, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
                    Text(it, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                    IconButton(onRemoveShared) { LucideIcon(R.drawable.ic_x, "Remove") }
                }
            }
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.Bottom) {
                IconButton(onScan, Modifier.padding(vertical = 4.dp).width(42.dp), free) { LucideIcon(R.drawable.ic_camera, "Scan bill") }
                IconButton(onFile, Modifier.padding(vertical = 4.dp).width(42.dp), free) { LucideIcon(R.drawable.ic_paperclip, "Open file") }
                TextField(
                    text, onText, Modifier.weight(1f), maxLines = 4,
                    placeholder = { Text("Type here…", maxLines = 1) },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
                if (orb == null) FilledIconButton(onSend, Modifier.padding(4.dp), text.isNotBlank() && canType) { LucideIcon(R.drawable.ic_arrow_up, "Send") }
            }
        }
    }
    orb?.invoke()
}

@Composable
private fun LineView(line: Line) {
    val colors = MaterialTheme.colorScheme
    when (line.who) {
        Who.STEP -> Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            LucideIcon(R.drawable.ic_circle_check, null, Modifier.size(18.dp), colors.tertiary)
            Text(line.text, Modifier.padding(start = 10.dp), colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Who.USER -> Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
            Bubble(line.text, colors.primaryContainer, colors.onPrimaryContainer, RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
        }
        Who.ASSISTANT -> Bubble(line.text, colors.surfaceContainerHigh, colors.onSurface, RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
        Who.ERROR -> Row(
            Modifier.fillMaxWidth().background(colors.errorContainer, MaterialTheme.shapes.medium).padding(16.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            LucideIcon(R.drawable.ic_circle_alert, null, Modifier.size(22.dp), colors.onErrorContainer)
            Text(line.text, color = colors.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Bubble(text: String, background: Color, color: Color, shape: RoundedCornerShape) =
    Text(text, Modifier.widthIn(max = 320.dp).background(background, shape).padding(18.dp, 12.dp), color, style = MaterialTheme.typography.bodyLarge)
