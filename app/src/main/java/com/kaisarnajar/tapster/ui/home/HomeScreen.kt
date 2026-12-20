package com.kaisarnajar.tapster.ui.home

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kaisarnajar.tapster.agent.AgentState
import com.kaisarnajar.tapster.agent.RunStatus

private val examples = listOf(
    "Turn on Do Not Disturb",
    "Open the clock app and set a timer for 5 minutes",
    "Turn on the flashlight",
    "Search YouTube for lofi music"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(onOpenRun: (Long) -> Unit, onOpenSettings: () -> Unit, vm: HomeViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val task by vm.task.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.refresh() } }

    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(vm::setTask)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Tapster", style = MaterialTheme.typography.headlineMedium)
        Text("Say what to do. Tapster works the phone for you, and asks before anything you can't take back.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (!ui.serviceOn || ui.modelProblem != null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Before the first task", style = MaterialTheme.typography.titleSmall)
                    if (!ui.serviceOn) {
                        Text("Turn on \"Tapster agent\" in Accessibility so it can read the screen and tap for you.")
                        FilledTonalButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Open Accessibility settings") }
                    }
                    ui.modelProblem?.let {
                        Text(it)
                        FilledTonalButton(onClick = onOpenSettings) { Text("Open Tapster settings") }
                    }
                }
            }
        }

        OutlinedTextField(
            value = task,
            onValueChange = vm::setTask,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("What should Tapster do?") },
            minLines = 2,
            trailingIcon = {
                IconButton(onClick = {
                    speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "What should Tapster do?"))
                }) { Icon(Icons.Outlined.Mic, contentDescription = "Speak the task") }
            }
        )
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        val busy = ui.agent is AgentState.Running || ui.agent is AgentState.AwaitingConfirm
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { vm.run() }, enabled = !busy && task.isNotBlank()) {
                Icon(Icons.Outlined.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Run")
            }
            Spacer(Modifier.width(12.dp))
            Text("with ${ui.providerName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            examples.forEach { ex -> AssistChip(onClick = { vm.setTask(ex) }, label = { Text(ex) }) }
        }

        AgentCard(ui.agent, onStop = vm::stop, onAnswer = vm::answer, onOpenRun = onOpenRun, onDismiss = vm::dismiss)
    }
}

@Composable
private fun AgentCard(
    state: AgentState,
    onStop: () -> Unit,
    onAnswer: (Boolean) -> Unit,
    onOpenRun: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    when (state) {
        AgentState.Idle -> Unit
        is AgentState.Running -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(state.task, style = MaterialTheme.typography.titleSmall)
                LinearProgressIndicator(
                    progress = { if (state.maxSteps > 0) state.step.toFloat() / state.maxSteps else 0f },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Step ${state.step}: ${state.status}")
                OutlinedButton(onClick = onStop) { Icon(Icons.Outlined.Stop, null); Spacer(Modifier.width(6.dp)); Text("Stop") }
            }
        }
        is AgentState.AwaitingConfirm -> Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tapster wants to ${state.request.reason}", style = MaterialTheme.typography.titleSmall)
                Text(state.request.action)
                Row {
                    OutlinedButton(onClick = { onAnswer(false) }) { Text("Deny") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onAnswer(true) }) { Text("Allow") }
                }
            }
        }
        is AgentState.Finished -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val r = state.result
                Text(
                    when (r.status) {
                        RunStatus.SUCCESS -> "Done"
                        RunStatus.NEEDS_USER -> "Your turn"
                        RunStatus.STOPPED -> "Stopped"
                        RunStatus.DENIED -> "Stopped: you said no"
                        RunStatus.STEP_LIMIT -> "Ran out of steps"
                        else -> "Couldn't finish"
                    },
                    style = MaterialTheme.typography.titleSmall
                )
                Text(r.summary)
                Text("${r.steps} steps · ${"%.1f".format(r.durationMs / 1000.0)} s · ${r.usage.inputTokens + r.usage.outputTokens} tokens · $${"%.4f".format(r.costUsd)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row {
                    TextButton(onClick = { onOpenRun(state.runId) }) { Text("Replay") }
                    TextButton(onClick = onDismiss) { Text("Clear") }
                }
            }
        }
    }
}
