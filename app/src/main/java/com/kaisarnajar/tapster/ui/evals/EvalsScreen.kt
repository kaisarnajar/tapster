package com.kaisarnajar.tapster.ui.evals

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.kaisarnajar.tapster.data.db.RunDao
import com.kaisarnajar.tapster.data.db.RunEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** One eval batch: the runs the host script tagged with the same batch name. */
data class EvalBatch(val name: String, val runs: List<RunEntity>) {
    val passed: Int get() = runs.count { it.evalPassed == true }
    val meanSteps: Double get() = runs.map { it.steps }.average().takeIf { !it.isNaN() } ?: 0.0
    val totalCost: Double get() = runs.sumOf { it.costUsd }
    val meanSeconds: Double get() = runs.map { it.durationMs / 1000.0 }.average().takeIf { !it.isNaN() } ?: 0.0
    val provider: String get() = runs.firstOrNull()?.provider.orEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class EvalsViewModel @Inject constructor(dao: RunDao) : ViewModel() {
    val batches = dao.evalBatches().flatMapLatest { names ->
        if (names.isEmpty()) flowOf(emptyList())
        else combine(names.map { n -> dao.evalRuns(n) }) { lists -> names.zip(lists).map { (n, r) -> EvalBatch(n, r) } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}

/** Eval batches run from `evals/run_evals.py`: success rate, steps, time and cost per task. */
@Composable
fun EvalsScreen(onBack: () -> Unit, onOpenRun: (Long) -> Unit, vm: EvalsViewModel = hiltViewModel()) {
    val batches by vm.batches.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                Text("Evals", style = MaterialTheme.typography.titleLarge)
            }
        }
        if (batches.isEmpty()) item {
            Text("No eval runs yet. Run evals/run_evals.py on a computer with this phone connected over adb.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(batches, key = { it.name }) { b ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(b.name, style = MaterialTheme.typography.titleMedium)
                    Text("${b.passed}/${b.runs.size} passed · ${"%.1f".format(b.meanSteps)} steps · ${"%.0f".format(b.meanSeconds)} s · " +
                        "$${"%.4f".format(b.totalCost / b.runs.size.coerceAtLeast(1))} per task", style = MaterialTheme.typography.bodyMedium)
                    Text(b.provider, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    b.runs.forEach { r ->
                        Row(Modifier.fillMaxWidth().clickable { onOpenRun(r.id) }.padding(vertical = 4.dp)) {
                            Text(if (r.evalPassed == true) "✓" else "✗", color = if (r.evalPassed == true) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(end = 8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(r.evalId ?: r.task, style = MaterialTheme.typography.bodyMedium)
                                Text("${r.status} · ${r.steps} steps · ${r.durationMs / 1000} s · $${"%.4f".format(r.costUsd)}" + (r.evalNote?.let { " · $it" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            }
                        }
                    }
                }
            }
        }
    }
}
