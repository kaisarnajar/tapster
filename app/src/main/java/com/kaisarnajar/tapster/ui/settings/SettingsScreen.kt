package com.kaisarnajar.tapster.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaisarnajar.tapster.data.settings.ProviderIds
import com.kaisarnajar.tapster.llm.claude.ClaudeProvider
import com.kaisarnajar.tapster.llm.local.InstallState
import com.kaisarnajar.tapster.llm.local.ModelInfo
import com.kaisarnajar.tapster.llm.local.download.DownloadState

@Composable
fun SettingsScreen(vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)

        Section("Who decides each step") {
            ProviderRow("On the phone (Gemma)", "Free and private: nothing leaves the phone. Slower, and simpler tasks only.", s.providerId == ProviderIds.LOCAL) { vm.setProvider(ProviderIds.LOCAL) }
            ProviderRow("Claude", "Best results. Screen contents are sent to Anthropic's API; you pay per step.", s.providerId == ProviderIds.CLAUDE) { vm.setProvider(ProviderIds.CLAUDE) }
            ProviderRow("Gemini", "Screen contents are sent to Google's API; you pay per step.", s.providerId == ProviderIds.GEMINI) { vm.setProvider(ProviderIds.GEMINI) }
        }

        Section("On-device models") {
            Text("This phone has about ${"%.0f".format(vm.totalRamGb)} GB of RAM.", style = MaterialTheme.typography.bodySmall)
            vm.catalog.forEach { m -> LocalModelRow(vm, m, selected = (s.localModelId ?: vm.catalog.first().id) == m.id) }
        }

        Section("Claude") {
            KeyField("Claude API key", hasKey = s.claudeKeyEncrypted != null, onSave = vm::saveClaudeKey)
            ClaudeProvider.models.forEach { m ->
                ProviderRow(m, "$${ClaudeProvider.pricingFor(m).inputPerMTok} in / $${ClaudeProvider.pricingFor(m).outputPerMTok} out per million tokens", s.claudeModel == m) { vm.setClaudeModel(m) }
            }
        }

        Section("Gemini") {
            KeyField("Gemini API key", hasKey = s.geminiKeyEncrypted != null, onSave = vm::saveGeminiKey)
            var model by rememberSaveable(s.geminiModel) { mutableStateOf(s.geminiModel) }
            OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (model != s.geminiModel) TextButton(onClick = { vm.setGeminiModel(model) }) { Text("Save model") }
        }

        Section("Agent") {
            var steps by remember(s.maxSteps) { mutableFloatStateOf(s.maxSteps.toFloat()) }
            Text("Give up after ${steps.toInt()} steps")
            Slider(steps, { steps = it }, valueRange = 5f..60f, onValueChangeFinished = { vm.setMaxSteps(steps.toInt()) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Screenshots when needed")
                    Text("When the screen can't be read as text, send a picture of it to the model.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(s.screenshots, vm::setScreenshots)
            }
        }

        Section("Safety") {
            Text("Tapster always asks before sending a message, calling, paying, deleting, granting a permission or changing a setting. It never types passwords, PINs or one-time codes: it stops and hands the phone back to you. Every step is logged in History.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ProviderRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun KeyField(label: String, hasKey: Boolean, onSave: (String) -> Unit) {
    var key by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(
        key, { key = it },
        label = { Text(if (hasKey) "$label (saved)" else label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
    Row {
        TextButton(onClick = { onSave(key); key = "" }, enabled = key.isNotBlank()) { Text("Save key") }
        if (hasKey) TextButton(onClick = { onSave("") }) { Text("Remove key") }
    }
}

@Composable
private fun LocalModelRow(vm: SettingsViewModel, m: ModelInfo, selected: Boolean) {
    val statuses by vm.statuses.collectAsState()
    val dl by vm.downloadState(m).collectAsState(initial = DownloadState.Idle)
    val status = statuses[m.id]
    LaunchedEffect(dl) { if (dl is DownloadState.Done) vm.refresh() }
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = { vm.setLocalModel(m.id) }, enabled = status?.state == InstallState.INSTALLED)
        Column(Modifier.weight(1f)) {
            Text("${m.name} · ${"%.1f".format(m.sizeBytes / 1e9)} GB")
            Text(m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    when {
        status?.state == InstallState.INSTALLED -> Row {
            Text("On this phone", style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterVertically))
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { vm.delete(m) }) { Text("Delete") }
        }
        dl is DownloadState.Running -> {
            val r = dl as DownloadState.Running
            LinearProgressIndicator(progress = { r.fraction }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (r.verifying) "Checking the file…" else "${(r.fraction * 100).toInt()}% of ${"%.1f".format(r.total / 1e9)} GB", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { vm.pause(m) }) { Text("Pause") }
            }
        }
        dl is DownloadState.Waiting || dl is DownloadState.Starting -> Text("Waiting for Wi-Fi…", style = MaterialTheme.typography.bodySmall)
        else -> {
            (dl as? DownloadState.Failed)?.let { Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            FilledTonalButton(onClick = { vm.download(m) }) {
                Text(if (status?.state == InstallState.PARTIAL) "Resume download" else "Download")
            }
        }
    }
}
