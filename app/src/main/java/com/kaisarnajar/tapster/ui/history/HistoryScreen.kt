package com.kaisarnajar.tapster.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.kaisarnajar.tapster.data.RunRepository
import com.kaisarnajar.tapster.data.db.RunEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class HistoryViewModel @Inject constructor(private val runs: RunRepository) : ViewModel() {
    val items = runs.recent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun clearHistory() = viewModelScope.launch { runs.deleteAll() }
}

/** Every task you ran, newest first. Tap one to replay it step by step. */
@Composable
fun HistoryScreen(onOpenRun: (Long) -> Unit, onOpenEvals: () -> Unit, vm: HistoryViewModel = hiltViewModel()) {
    val runs by vm.items.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 20.dp, 8.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("History", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenEvals) { Text("Evals") }
            if (runs.isNotEmpty()) TextButton(onClick = { vm.clearHistory() }) { Text("Clear all") }
        }
        if (runs.isEmpty()) {
            Text(
                "No tasks yet. Runs show up here with every step, so you can see what Tapster did.",
                Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyColumn {
            items(runs, key = { it.id }) { run ->
                RunRow(run, onClick = { onOpenRun(run.id) })
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun RunRow(run: RunEntity, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(run.task, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 2)
            Text(statusWord(run.status), color = statusColor(run.status), style = MaterialTheme.typography.labelMedium)
        }
        run.summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2) }
        Text(
            "${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(run.startedAt))} · ${run.provider} · " +
                "${run.steps} steps · $${"%.4f".format(run.costUsd)}" + (run.evalId?.let { " · eval $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

fun statusWord(status: String) = when (status) {
    "SUCCESS" -> "Done"
    "NEEDS_USER" -> "Your turn"
    "STOPPED" -> "Stopped"
    "DENIED" -> "Denied"
    "STEP_LIMIT" -> "Out of steps"
    "RUNNING" -> "Running"
    "FAILED" -> "Failed"
    else -> "Error"
}

@Composable
fun statusColor(status: String): Color = when (status) {
    "SUCCESS" -> Color(0xFF2E7D32)
    "NEEDS_USER", "DENIED", "STOPPED", "RUNNING" -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.error
}
