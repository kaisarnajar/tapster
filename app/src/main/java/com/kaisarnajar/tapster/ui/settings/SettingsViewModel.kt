package com.kaisarnajar.tapster.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaisarnajar.tapster.data.security.SecretCipher
import com.kaisarnajar.tapster.data.settings.AgentSettings
import com.kaisarnajar.tapster.data.settings.SettingsRepository
import com.kaisarnajar.tapster.llm.local.InstallState
import com.kaisarnajar.tapster.llm.local.ModelCatalog
import com.kaisarnajar.tapster.llm.local.ModelInfo
import com.kaisarnajar.tapster.llm.local.ModelManager
import com.kaisarnajar.tapster.llm.local.download.DownloadState
import com.kaisarnajar.tapster.llm.local.download.ModelDownloads
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SettingsRepository,
    private val cipher: SecretCipher,
    private val models: ModelManager,
    private val downloads: ModelDownloads
) : ViewModel() {

    val settings: StateFlow<AgentSettings> = repo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AgentSettings())
    val statuses = models.statuses
    val catalog: List<ModelInfo> = ModelCatalog.all
    val totalRamGb: Double get() = models.totalRamGb

    fun downloadState(model: ModelInfo): Flow<DownloadState> = downloads.state(model)

    fun setProvider(id: String) = viewModelScope.launch { repo.setProvider(id) }
    fun setLocalModel(id: String) = viewModelScope.launch { repo.setLocalModel(id) }
    fun setClaudeModel(m: String) = viewModelScope.launch { repo.setClaudeModel(m) }
    fun setGeminiModel(m: String) = viewModelScope.launch { repo.setGeminiModel(m.trim()) }
    fun setMaxSteps(n: Int) = viewModelScope.launch { repo.setMaxSteps(n) }
    fun setScreenshots(on: Boolean) = viewModelScope.launch { repo.setScreenshots(on) }

    fun saveClaudeKey(key: String) = viewModelScope.launch { repo.setClaudeKeyEncrypted(key.trim().takeIf { it.isNotEmpty() }?.let(cipher::encrypt)) }
    fun saveGeminiKey(key: String) = viewModelScope.launch { repo.setGeminiKeyEncrypted(key.trim().takeIf { it.isNotEmpty() }?.let(cipher::encrypt)) }

    fun download(model: ModelInfo) {
        downloads.start(model)
        viewModelScope.launch { repo.setLocalModel(model.id) }
    }

    fun pause(model: ModelInfo) = downloads.pause(model)

    fun delete(model: ModelInfo) {
        downloads.pause(model)
        models.delete(model)
    }

    fun refresh() = models.refresh()

    fun isInstalled(model: ModelInfo) = statuses.value[model.id]?.state == InstallState.INSTALLED
}
