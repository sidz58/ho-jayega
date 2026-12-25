package com.hojayega.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.tasks.Reminders
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val DUE = DateTimeFormatter.ofPattern("d MMM, h:mm a")

@Composable
fun TasksScreen() {
    val context = LocalContext.current
    val store = App.of(context).tasks
    val tasks by store.tasks.collectAsState()
    val sorted = tasks.sortedWith(compareBy({ it.done }, { it.dueAt ?: LocalDateTime.MAX }))

    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(16.dp)) {
        if (sorted.isEmpty()) item { Text("Nothing pending. Say \"isko to-do list me daal do\" to add something.") }
        items(sorted, key = { it.id }) { task ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(task.done, { done ->
                    store.setDone(task.id, done)?.let { if (done) Reminders.cancel(context, it.id) else Reminders.schedule(context, it) }
                })
                Column(Modifier.weight(1f)) {
                    Text(task.text, style = MaterialTheme.typography.bodyLarge, textDecoration = if (task.done) TextDecoration.LineThrough else null)
                    task.dueAt?.let {
                        val late = !task.done && it.isBefore(LocalDateTime.now())
                        Text((if (late) "Overdue: " else "") + it.format(DUE), color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton({ store.delete(task.id); Reminders.cancel(context, task.id) }) { Text("Delete") }
            }
        }
    }
}
