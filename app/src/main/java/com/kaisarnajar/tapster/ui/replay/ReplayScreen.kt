package com.kaisarnajar.tapster.ui.replay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.kaisarnajar.tapster.data.RunRepository
import com.kaisarnajar.tapster.data.db.StepEntity
import com.kaisarnajar.tapster.ui.history.statusColor
import com.kaisarnajar.tapster.ui.history.statusWord
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class ReplayViewModel @Inject constructor(handle: SavedStateHandle, runs: RunRepository) : ViewModel() {
    private val runId: Long = checkNotNull(handle["runId"])
    val run = runs.observe(runId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val steps = runs.steps(runId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}

/**
 * Plays a run back one step at a time: the screen the agent saw (with the element it acted on
 * highlighted), its reasoning, the action, the safety decision and what happened.
 */
@Composable
fun ReplayScreen(onBack: () -> Unit, vm: ReplayViewModel = hiltViewModel()) {
    val run by vm.run.collectAsStateWithLifecycle()
    val steps by vm.steps.collectAsStateWithLifecycle()
    var index by rememberSaveable { mutableIntStateOf(0) }
    var playing by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(playing, steps.size) {
        while (playing && index < steps.lastIndex) {
            delay(1800)
            index++
        }
        playing = false
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                Text("Replay", style = MaterialTheme.typography.titleLarge)
            }
        }
        run?.let { r ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(r.task, style = MaterialTheme.typography.titleMedium)
                        Text(statusWord(r.status), color = statusColor(r.status), style = MaterialTheme.typography.labelLarge)
                        r.summary?.let { Text(it) }
                        Text(
                            "${r.provider} · ${r.steps} steps · ${"%.1f".format(r.durationMs / 1000.0)} s · " +
                                "${r.inputTokens} in + ${r.outputTokens} out tokens · $${"%.4f".format(r.costUsd)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        if (steps.isEmpty()) {
            item { Text("No steps recorded.") }
        } else {
            val i = index.coerceIn(0, steps.lastIndex)
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { index = (i - 1).coerceAtLeast(0) }, enabled = i > 0) { Icon(Icons.Outlined.ChevronLeft, "Previous step") }
                    IconButton(onClick = { if (i >= steps.lastIndex) index = 0; playing = !playing }) {
                        Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playing) "Pause" else "Play")
                    }
                    IconButton(onClick = { index = (i + 1).coerceAtMost(steps.lastIndex) }, enabled = i < steps.lastIndex) { Icon(Icons.Outlined.ChevronRight, "Next step") }
                    Text("Step ${steps[i].number} · ${i + 1} of ${steps.size}", style = MaterialTheme.typography.labelLarge)
                }
                if (steps.size > 1) {
                    Slider(i.toFloat(), { index = it.toInt() }, valueRange = 0f..steps.lastIndex.toFloat(), steps = (steps.size - 2).coerceAtLeast(0))
                }
            }
            item { StepDetail(steps[i]) }
            item { Text("All steps", style = MaterialTheme.typography.titleSmall) }
            itemsIndexed(steps, key = { _, s -> s.id }) { n, s ->
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (n == i) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .clickable { index = n; playing = false }
                        .padding(8.dp)
                ) {
                    Text("${s.number}. ${s.action}", style = MaterialTheme.typography.bodyMedium)
                    Text(s.result, style = MaterialTheme.typography.bodySmall, color = if (s.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun StepDetail(s: StepEntity) {
    var showPrompt by rememberSaveable(s.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.packageName ?: "unknown app", style = MaterialTheme.typography.labelMedium)
            if (s.thought.isNotBlank()) Text("“${s.thought}”", style = MaterialTheme.typography.bodyMedium)
            Text(s.action, style = MaterialTheme.typography.titleSmall)
            if (s.gate.isNotBlank() && s.gate != "ALLOW") {
                Text(
                    when (s.gate) { "CONFIRMED" -> "You allowed this"; "DENIED" -> "You said no"; "HANDBACK" -> "Handed back to you"; else -> s.gate },
                    color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelLarge
                )
            }
            Text(s.result, color = if (s.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
            Text(
                "${s.inputTokens} in + ${s.outputTokens} out tokens · ${s.latencyMs} ms · $${"%.5f".format(s.costUsd)}" + if (s.usedScreenshot) " · with screenshot" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider()
            Text("What the agent saw", style = MaterialTheme.typography.labelMedium)
            ScreenText(s.screenText, actedOn = Regex("\\[(\\d+)]").find(s.action)?.groupValues?.get(1))
            TextButton(onClick = { showPrompt = !showPrompt }) { Text(if (showPrompt) "Hide prompt and reply" else "Show prompt and reply") }
            if (showPrompt) {
                Text(s.prompt, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                HorizontalDivider()
                Text(s.modelReply, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}

/** The numbered screen list, with the line the agent acted on in bold and colored. */
@Composable
private fun ScreenText(text: String, actedOn: String?) {
    val highlight = MaterialTheme.colorScheme.primary
    Text(
        buildAnnotatedString {
            text.lines().forEachIndexed { n, line ->
                if (n > 0) append('\n')
                if (actedOn != null && line.startsWith("[$actedOn]")) {
                    withStyle(SpanStyle(color = highlight, fontWeight = FontWeight.Bold)) { append("▶ "); append(line) }
                } else append(line)
            }
        },
        fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp
    )
}
