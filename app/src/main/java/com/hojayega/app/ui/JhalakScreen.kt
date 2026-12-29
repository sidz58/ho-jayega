package com.hojayega.app.ui

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.agent.Nipta
import com.hojayega.app.agent.Reel
import com.hojayega.app.agent.Scene
import com.hojayega.app.tasks.Reminders
import com.hojayega.app.tasks.Task
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val WHEN = DateTimeFormatter.ofPattern("d MMM, h:mm a")
private val Faint = Color.White.copy(alpha = 0.78f)
/** How many reels are made before the user gets to them. */
private const val AHEAD = 2

/** The to-dos that are due, as a feed of reels told by Future You. Unlike other feeds, it ends. */
@Composable
fun JhalakScreen(onList: () -> Unit, onDo: (Int) -> Unit) {
    val context = LocalContext.current
    val app = App.of(context)
    val tasks by app.tasks.tasks.collectAsState()
    val state by app.assistant.ui.collectAsState()
    val pending = tasks.filter { !it.done }
    val due = Nipta.current(pending, LocalDateTime.now()).sortedBy { it.dueAt ?: LocalDateTime.MAX }
    val latest by rememberUpdatedState(due)
    var sound by remember { mutableStateOf(app.settings.reelSound) }
    val pager = rememberPagerState { due.size + 1 }

    LaunchedEffect(Unit) {
        combine(snapshotFlow { latest.drop(pager.settledPage).take(1 + AHEAD) to sound }, app.visible) { (next, aloud), visible ->
            Triple(next, aloud, visible)
        }.distinctUntilChanged().collectLatest { (next, aloud, visible) ->
            if (!visible) return@collectLatest
            for (task in next) if (aloud) app.reels.voice(task) else app.reels.reel(task)
            if (aloud) next.firstOrNull()?.let { task -> app.reels.voice(task).await()?.let { app.assistant.narrate(it) } }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // A short flick is enough, as people are used to from other feeds.
        val flick = PagerDefaults.flingBehavior(pager, snapPositionalThreshold = 0.15f)
        VerticalPager(pager, Modifier.fillMaxSize(), flingBehavior = flick, key = { due.getOrNull(it)?.id ?: "end" }) { page ->
            val task = due.getOrNull(page)
            if (task == null) TheEnd(due.isEmpty(), pending.size - due.size, onList)
            else ReelPage(
                task, sound, busy = state.busy != null || state.round != null,
                level = { if (pager.settledPage == page) app.assistant.voice.value ?: 0f else 0f },
                onSound = { sound = !sound; app.settings.reelSound = sound },
                onDo = { onDo(task.id) },
                onDone = { app.tasks.setDone(task.id, true); Reminders.cancel(context, task.id) },
                onLater = {
                    app.tasks.postpone(task.id, Nipta.tomorrow(task, LocalDateTime.now()))?.let {
                        Reminders.dismiss(context, it.id)
                        Reminders.schedule(context, it)
                        Toast.makeText(context, "Moved to ${it.dueAt?.format(WHEN)}", Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
        Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.4f), Color.Transparent))).windowInsetsPadding(WindowInsets.statusBars)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), Arrangement.spacedBy(4.dp)) {
                for (i in due.indices) Box(Modifier.weight(1f).height(3.dp).background(Color.White.copy(alpha = if (i <= pager.currentPage) 0.95f else 0.3f), CircleShape))
            }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Jhalak", Modifier.weight(1f), Color.White, style = MaterialTheme.typography.titleLarge)
                if (pager.currentPage < due.size) Text("${pager.currentPage + 1} / ${due.size}", color = Faint, style = MaterialTheme.typography.labelLarge)
                IconButton(onList) { LucideIcon(R.drawable.ic_list_todo, "Show as list", tint = Color.White) }
            }
        }
    }
}

@Composable
private fun ReelPage(
    task: Task, sound: Boolean, busy: Boolean, level: () -> Float,
    onSound: () -> Unit, onDo: () -> Unit, onDone: () -> Unit, onLater: () -> Unit,
) {
    val app = App.of(LocalContext.current)
    val reel by produceState<Reel?>(null, task) { value = app.reels.reel(task).await() }
    val scope = rememberCoroutineScope()
    val burst = remember { Animatable(0f) }
    var leaving by remember(task) { mutableStateOf(false) }
    /** Shows a big tick, then does [action]. A second tap while it shows is ignored. */
    fun cheer(action: () -> Unit) {
        if (leaving) return
        leaving = true
        scope.launch {
            burst.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
            action()
            burst.snapTo(0f)
            leaving = false
        }
    }
    val doIt by rememberUpdatedState { if (!busy) cheer(onDo) }
    val toggle by rememberUpdatedState(onSound)

    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onDoubleTap = { doIt() }, onTap = { toggle() }) }) {
        Crossfade(reel?.scene ?: Scene.OTHER, animationSpec = tween(700), label = "scene") { Backdrop(it, level, Modifier.fillMaxSize()) }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))).padding(start = 20.dp, end = 12.dp, top = 56.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).background(SunriseBrush, CircleShape), Alignment.Center) { LucideIcon(R.drawable.ic_sun, null, Modifier.size(20.dp), Color.White) }
                        Column(Modifier.padding(start = 10.dp)) {
                            Text("Future You", color = Color.White, style = MaterialTheme.typography.titleSmall)
                            Text(if (app.settings.voiceId != null) "AI voice cloned from yours" else "AI, standard voice", color = Faint, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    AnimatedContent(reel?.line, Modifier.padding(top = 12.dp), { fadeIn(tween(400)) togetherWith fadeOut(tween(200)) }, label = "line") {
                        Text(it ?: "…", color = Color.White, maxLines = 6, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall)
                    }
                    Surface(Modifier.padding(top = 12.dp), RoundedCornerShape(50), Color.White.copy(alpha = 0.18f)) {
                        Text(task.text, Modifier.padding(horizontal = 14.dp, vertical = 6.dp), Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                    }
                    val facts = listOfNotNull(task.dueAt?.let { "Overdue: ${it.format(WHEN)}" }, "put off ${task.postponed}×".takeIf { task.postponed > 0 })
                    if (facts.isNotEmpty()) Text(facts.joinToString(" · "), Modifier.padding(top = 6.dp), Faint, style = MaterialTheme.typography.bodySmall)
                    reel?.problem?.let { Text(it, Modifier.padding(top = 6.dp), Color(0xFFFFB4AB), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Side(if (sound) R.drawable.ic_volume_2 else R.drawable.ic_volume_x, if (sound) "Sound on" else "Sound off", onSound)
                    Side(R.drawable.ic_alarm_clock, "Later") { if (!leaving) onLater() }
                    Side(R.drawable.ic_check, "Done") { cheer(onDone) }
                }
            }
            Button(
                { doIt() }, Modifier.padding(top = 16.dp, end = 8.dp).fillMaxWidth().height(56.dp), !busy,
                colors = ButtonDefaults.buttonColors(Color.White, Night[0], Color.White.copy(alpha = 0.4f), Night[0]),
            ) { Text(if (busy) "Busy with another to-do" else "Do it now", style = MaterialTheme.typography.titleMedium) }
            Text("Double-tap: do it  ·  Swipe up: skip", Modifier.padding(top = 8.dp, end = 8.dp).fillMaxWidth(), Faint, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
        }
        Box(Modifier.fillMaxWidth().fillMaxHeight(2 * MIDDLE), Alignment.Center) { Box(
            Modifier.size(150.dp)
                .graphicsLayer { scaleX = burst.value; scaleY = burst.value; alpha = burst.value.coerceIn(0f, 1f) }.background(SunriseBrush, CircleShape),
            Alignment.Center,
        ) { LucideIcon(R.drawable.ic_check, null, Modifier.size(84.dp), Color.White) } }
    }
}

@Composable
private fun Side(@DrawableRes icon: Int, label: String, onClick: () -> Unit) = Column(Modifier.widthIn(min = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    FilledIconButton(onClick, Modifier.size(52.dp), colors = IconButtonDefaults.filledIconButtonColors(Color.White.copy(alpha = 0.2f), Color.White)) { LucideIcon(icon, label) }
    Text(label, Modifier.padding(top = 2.dp), Color.White, style = MaterialTheme.typography.labelSmall)
}

/** The page other feeds do not have. */
@Composable
private fun TheEnd(nothingDue: Boolean, planned: Int, onList: () -> Unit) = Box(Modifier.fillMaxSize()) {
    Backdrop(Scene.OTHER, { 0f }, Modifier.fillMaxSize())
    Column(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)))).padding(24.dp, 48.dp, 24.dp, 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(if (nothingDue) "Nothing is waiting." else "That's all.", color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.displaySmall)
        Text("A feed that ends. Go enjoy your day.", Modifier.padding(top = 4.dp), Faint, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        if (planned > 0) Text("$planned planned for later", Modifier.padding(top = 12.dp), Faint, style = MaterialTheme.typography.labelLarge)
        Button(onList, Modifier.padding(top = 20.dp).height(52.dp), colors = ButtonDefaults.buttonColors(Color.White, Night[0])) { Text("See the full list") }
    }
}
