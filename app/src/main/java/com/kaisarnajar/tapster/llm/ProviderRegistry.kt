package com.kaisarnajar.tapster.llm

import com.kaisarnajar.tapster.data.settings.ProviderIds
import com.kaisarnajar.tapster.data.settings.SettingsRepository
import com.kaisarnajar.tapster.llm.claude.ClaudeProvider
import com.kaisarnajar.tapster.llm.gemini.GeminiProvider
import com.kaisarnajar.tapster.llm.local.GemmaProvider
import javax.inject.Inject
import javax.inject.Singleton

/** Picks the provider chosen in Settings. Adding a provider means adding it here. */
@Singleton
class ProviderRegistry @Inject constructor(
    private val settings: SettingsRepository,
    private val local: GemmaProvider,
    private val claude: ClaudeProvider,
    private val gemini: GeminiProvider
) {
    val all: List<LlmProvider> get() = listOf(local, claude, gemini)

    fun byId(id: String): LlmProvider = when (id) {
        ProviderIds.CLAUDE -> claude
        ProviderIds.GEMINI -> gemini
        else -> local
    }

    suspend fun current(): LlmProvider = byId(settings.current().providerId)
}
