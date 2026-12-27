package com.hojayega.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hojayega.app.R
import com.hojayega.app.agent.Choice
import com.hojayega.app.agent.Nipta
import com.hojayega.app.agent.Round

/** Where "Nipta do" is, and what the user can answer. */
@Composable
fun RoundCard(round: Round, onChoose: (Choice) -> Unit) =
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(start = 20.dp, top = 8.dp, end = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator({ (round.number - 1f) / round.total }, Modifier.weight(1f), drawStopIndicator = {})
                Text("${round.number} / ${round.total}", Modifier.padding(start = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                IconButton({ onChoose(Choice.STOP) }) { LucideIcon(R.drawable.ic_x, "Stop going through the list", Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Text(round.task, Modifier.padding(end = 12.dp, bottom = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
            Choices(round, onChoose)
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Choices(round: Round, onChoose: (Choice) -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    val first = round.choices.first()
    val room = PaddingValues(horizontal = 16.dp) // four choices fit in one row
    for (choice in round.choices) {
        // The way forward stands out, except while the app is still working.
        if (choice == first && (choice !in Nipta.ALWAYS || round.question != null)) Button({ onChoose(choice) }, contentPadding = room) { Text(choice.label(round.minutes)) }
        else FilledTonalButton({ onChoose(choice) }, contentPadding = room) { Text(choice.label(round.minutes)) }
    }
}
