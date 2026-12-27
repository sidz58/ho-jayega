package com.hojayega.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.agent.Nipta
import com.hojayega.app.tasks.Reminders
import com.hojayega.app.tasks.Task
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val DUE = DateTimeFormatter.ofPattern("d MMM, h:mm a")

@Composable
fun TasksScreen() {
    val context = LocalContext.current
    val store = App.of(context).tasks
    val tasks by store.tasks.collectAsState()
    val (done, pending) = tasks.sortedBy { it.dueAt ?: LocalDateTime.MAX }.partition { it.done }

    if (tasks.isEmpty()) return Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        LucideIcon(R.drawable.ic_list_todo, null, Modifier.size(56.dp), MaterialTheme.colorScheme.primary)
        Text("Nothing pending", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleLarge)
        Text("Say \"Add buy milk to my list\" to add something.", Modifier.padding(top = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }

    val due = Nipta.current(pending, LocalDateTime.now()).size

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (due > 0) item("nipta") {
            val working = App.of(context).assistant.ui.collectAsState().value.let { it.busy != null || it.round != null }
            Button({ App.of(context).assistant.niptaDo() }, Modifier.fillMaxWidth().height(56.dp), !working) {
                LucideIcon(R.drawable.ic_list_todo, null, Modifier.size(20.dp))
                Text("Nipta do ($due today)", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
            }
        }
        for ((title, group) in listOf("Pending" to pending, "Done" to done)) {
            if (group.isEmpty()) continue
            item(title) { Text("$title (${group.size})", Modifier.padding(8.dp, 8.dp, 8.dp, 0.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium) }
            items(group, key = { it.id }) { task ->
                TaskCard(
                    task, Modifier.animateItem(),
                    onDone = { isDone -> store.setDone(task.id, isDone)?.let { if (isDone) Reminders.cancel(context, it.id) else Reminders.schedule(context, it) } },
                    onDelete = { store.delete(task.id); Reminders.cancel(context, task.id) },
                )
            }
        }
    }
}

@Composable
private fun TaskCard(task: Task, modifier: Modifier, onDone: (Boolean) -> Unit, onDelete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), MaterialTheme.shapes.medium, if (task.done) colors.surfaceContainerLow else colors.surfaceContainer) {
        Row(Modifier.padding(4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(task.done, onDone)
            Column(Modifier.weight(1f)) {
                Text(
                    task.text, color = if (task.done) colors.onSurfaceVariant else colors.onSurface,
                    textDecoration = if (task.done) TextDecoration.LineThrough else null, style = MaterialTheme.typography.bodyLarge,
                )
                task.dueAt?.let {
                    val late = !task.done && it.isBefore(LocalDateTime.now())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val color = if (late) colors.error else colors.onSurfaceVariant
                        LucideIcon(R.drawable.ic_alarm_clock, null, Modifier.size(16.dp), color)
                        Text((if (late) "Overdue: " else "") + it.format(DUE), Modifier.padding(start = 6.dp), color, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            IconButton(onDelete) { LucideIcon(R.drawable.ic_trash_2, "Delete ${task.text}", Modifier.size(20.dp), colors.onSurfaceVariant) }
        }
    }
}
