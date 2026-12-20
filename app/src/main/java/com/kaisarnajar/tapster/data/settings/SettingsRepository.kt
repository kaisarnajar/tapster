package com.kaisarnajar.tapster.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("settings")

/** Which model decides, and how far the agent may go. API keys are kept encrypted. */
data class AgentSettings(
    val providerId: String = ProviderIds.LOCAL,
    val localModelId: String? = null,
    val claudeModel: String = "claude-opus-5-5",
    val geminiModel: String = "gemini-2.5-flash",
    val claudeKeyEncrypted: String? = null,
    val geminiKeyEncrypted: String? = null,
    val maxSteps: Int = 25,
    /** Send a screenshot when the tree is thin, if the model takes images. */
    val screenshots: Boolean = true
)

object ProviderIds {
    const val LOCAL = "local"
    const val CLAUDE = "claude"
    const val GEMINI = "gemini"
}

@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext private val context: Context) {

    private object Keys {
        val provider = stringPreferencesKey("provider")
        val localModel = stringPreferencesKey("local_model")
        val claudeModel = stringPreferencesKey("claude_model")
        val geminiModel = stringPreferencesKey("gemini_model")
        val claudeKey = stringPreferencesKey("claude_key")
        val geminiKey = stringPreferencesKey("gemini_key")
        val maxSteps = intPreferencesKey("max_steps")
        val screenshots = booleanPreferencesKey("screenshots")
    }

    val settings: Flow<AgentSettings> = context.dataStore.data.map { p ->
        val d = AgentSettings()
        AgentSettings(
            providerId = p[Keys.provider] ?: d.providerId,
            localModelId = p[Keys.localModel],
            claudeModel = p[Keys.claudeModel] ?: d.claudeModel,
            geminiModel = p[Keys.geminiModel] ?: d.geminiModel,
            claudeKeyEncrypted = p[Keys.claudeKey],
            geminiKeyEncrypted = p[Keys.geminiKey],
            maxSteps = p[Keys.maxSteps] ?: d.maxSteps,
            screenshots = p[Keys.screenshots] ?: d.screenshots
        )
    }

    suspend fun current(): AgentSettings = settings.first()

    suspend fun setProvider(id: String) = context.dataStore.edit { it[Keys.provider] = id }
    suspend fun setLocalModel(id: String) = context.dataStore.edit { it[Keys.localModel] = id }
    suspend fun setClaudeModel(m: String) = context.dataStore.edit { it[Keys.claudeModel] = m }
    suspend fun setGeminiModel(m: String) = context.dataStore.edit { it[Keys.geminiModel] = m }
    suspend fun setMaxSteps(n: Int) = context.dataStore.edit { it[Keys.maxSteps] = n.coerceIn(5, 60) }
    suspend fun setScreenshots(on: Boolean) = context.dataStore.edit { it[Keys.screenshots] = on }

    suspend fun setClaudeKeyEncrypted(v: String?) = context.dataStore.edit { if (v == null) it.remove(Keys.claudeKey) else it[Keys.claudeKey] = v }
    suspend fun setGeminiKeyEncrypted(v: String?) = context.dataStore.edit { if (v == null) it.remove(Keys.geminiKey) else it[Keys.geminiKey] = v }
}
