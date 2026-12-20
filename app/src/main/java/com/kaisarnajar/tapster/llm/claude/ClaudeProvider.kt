package com.kaisarnajar.tapster.llm.claude

import android.os.SystemClock
import android.util.Base64
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTool
import com.anthropic.models.beta.messages.MessageCreateParams
import com.kaisarnajar.tapster.BuildConfig
import com.kaisarnajar.tapster.data.security.SecretCipher
import com.kaisarnajar.tapster.data.settings.SettingsRepository
import com.kaisarnajar.tapster.llm.ActionSchema
import com.kaisarnajar.tapster.llm.Decision
import com.kaisarnajar.tapster.llm.DecisionRequest
import com.kaisarnajar.tapster.llm.LlmException
import com.kaisarnajar.tapster.llm.LlmProvider
import com.kaisarnajar.tapster.llm.Pricing
import com.kaisarnajar.tapster.llm.Usage
import com.kaisarnajar.tapster.llm.toJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Claude through the official Java SDK. One `act` tool carries the action, so the answer is
 * structured; server-side fallbacks keep a refused step from ending the run.
 */
@Singleton
class ClaudeProvider @Inject constructor(
    private val settings: SettingsRepository,
    private val cipher: SecretCipher
) : LlmProvider {

    override val id = "claude"
    override val displayName: String get() = "Claude ($model)"
    override val pricing: Pricing get() = pricingFor(model)
    override val supportsImages = true

    @Volatile private var model: String = "claude-opus-5-5"
    private var client: AnthropicClient? = null
    private var clientKey: String? = null

    private suspend fun apiKey(): String? {
        val s = settings.current()
        model = s.claudeModel
        return s.claudeKeyEncrypted?.let(cipher::decrypt)?.takeIf { it.isNotBlank() }
            ?: BuildConfig.ANTHROPIC_API_KEY.takeIf { it.isNotBlank() }
    }

    override suspend fun readiness(): String? = if (apiKey() == null) "Add a Claude API key in Settings" else null

    private fun clientFor(key: String): AnthropicClient {
        if (clientKey != key) {
            client = AnthropicOkHttpClient.builder().apiKey(key).build()
            clientKey = key
        }
        return client!!
    }

    private val tool: BetaTool by lazy {
        BetaTool.builder()
            .name("act")
            .description("Do exactly one action on the phone. Always call this tool, once per reply.")
            .inputSchema(
                BetaTool.InputSchema.builder()
                    .properties(
                        BetaTool.InputSchema.Properties.builder().apply {
                            ActionSchema.properties.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) }
                        }.build()
                    )
                    .required(ActionSchema.required)
                    .build()
            )
            .build()
    }

    override suspend fun decide(request: DecisionRequest): Decision = withContext(Dispatchers.IO) {
        val key = apiKey() ?: throw LlmException("No Claude API key")
        val content = buildList {
            request.screenshot?.let { jpeg ->
                add(
                    BetaContentBlockParam.ofImage(
                        BetaBase64ImageSource.builder()
                            .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                            .data(Base64.encodeToString(jpeg, Base64.NO_WRAP))
                            .build()
                    )
                )
            }
            add(BetaContentBlockParam.ofText(request.prompt))
        }
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(4096L)
            .system(request.system)
            .addTool(tool)
            .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            .fallbacksDefault()
            .addUserMessageOfContentBlockParams(content)
            .build()
        val started = SystemClock.elapsedRealtime()
        val message = try {
            clientFor(key).beta().messages().create(params)
        } catch (e: UnauthorizedException) {
            throw LlmException("Claude rejected the API key", cause = e)
        } catch (e: RateLimitException) {
            throw LlmException("Claude rate limit; try again shortly", retryable = true, cause = e)
        } catch (e: AnthropicServiceException) {
            throw LlmException("Claude error ${e.statusCode()}: ${e.message}", retryable = e.statusCode() >= 500, cause = e)
        } catch (e: AnthropicIoException) {
            throw LlmException("Network problem reaching Claude: ${e.message}", retryable = true, cause = e)
        }
        val latency = SystemClock.elapsedRealtime() - started
        if (message.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
            throw LlmException("Claude declined this step")
        }
        val u = message.usage()
        val usage = Usage(
            inputTokens = u.inputTokens() + u.cacheReadInputTokens().orElse(0L) + u.cacheCreationInputTokens().orElse(0L),
            outputTokens = u.outputTokens()
        )
        val toolUse = message.content().firstNotNullOfOrNull { it.toolUse().orElse(null) }
        val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n")
        val input = toolUse?.let {
            @Suppress("UNCHECKED_CAST")
            (it._input().convert(Map::class.java) as? Map<String, Any?>)?.toJsonObject()
        }
        Decision(text = text, toolInput = input, usage = usage, latencyMs = latency)
    }

    companion object {
        val models = listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5")

        fun pricingFor(model: String): Pricing = when {
            model.startsWith("claude-opus-5-5") -> Pricing(4.0, 20.0)
            model.startsWith("claude-sonnet-5") -> Pricing(2.0, 10.0)
            model.startsWith("claude-haiku-5-5") -> Pricing(0.10, 0.50)
            model.startsWith("claude-fable-5-2") -> Pricing(8.0, 40.0)
            else -> Pricing(5.0, 25.0)
        }
    }
}
