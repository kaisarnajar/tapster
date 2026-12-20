package com.kaisarnajar.tapster.llm.gemini

import android.os.SystemClock
import android.util.Base64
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
import com.kaisarnajar.tapster.llm.toJsonElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** Gemini over its REST API, asked for JSON that fits [ActionSchema]. */
@Singleton
class GeminiProvider @Inject constructor(
    private val settings: SettingsRepository,
    private val cipher: SecretCipher
) : LlmProvider {

    override val id = "gemini"
    override val displayName: String get() = "Gemini ($model)"
    override val pricing: Pricing get() = pricingFor(model)
    override val supportsImages = true

    @Volatile private var model = "gemini-2.5-flash"
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun apiKey(): String? {
        val s = settings.current()
        model = s.geminiModel
        return s.geminiKeyEncrypted?.let(cipher::decrypt)?.takeIf { it.isNotBlank() }
            ?: BuildConfig.GEMINI_API_KEY.takeIf { it.isNotBlank() }
    }

    override suspend fun readiness(): String? = if (apiKey() == null) "Add a Gemini API key in Settings" else null

    override suspend fun decide(request: DecisionRequest): Decision = withContext(Dispatchers.IO) {
        val key = apiKey() ?: throw LlmException("No Gemini API key")
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { add(buildJsonObject { put("text", request.system) }) } }
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        request.screenshot?.let { jpeg ->
                            add(buildJsonObject {
                                putJsonObject("inlineData") {
                                    put("mimeType", "image/jpeg")
                                    put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                                }
                            })
                        }
                        add(buildJsonObject { put("text", request.prompt) })
                    })
                })
            }
            putJsonObject("generationConfig") {
                put("temperature", 0.0)
                put("responseMimeType", "application/json")
                put("responseJsonSchema", mapOf(
                    "type" to "object",
                    "properties" to ActionSchema.properties,
                    "required" to ActionSchema.required
                ).toJsonElement())
            }
        }
        val started = SystemClock.elapsedRealtime()
        val conn = URL("$BASE_URL/models/$model:generateContent").openConnection() as HttpURLConnection
        val raw = try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", key)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            when {
                code == 401 || code == 403 -> throw LlmException("Gemini rejected the API key")
                code == 429 -> throw LlmException("Gemini rate limit; try again shortly", retryable = true)
                code !in 200..299 -> throw LlmException("Gemini error $code: ${text.take(300)}", retryable = code >= 500)
            }
            text
        } catch (e: IOException) {
            throw LlmException("Network problem reaching Gemini: ${e.message}", retryable = true, cause = e)
        } finally {
            conn.disconnect()
        }
        val root = json.parseToJsonElement(raw).jsonObject
        val text = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }?.joinToString("")
            ?: throw LlmException("Gemini sent no answer", retryable = true)
        val meta = root["usageMetadata"]?.jsonObject
        val usage = Usage(
            inputTokens = meta?.get("promptTokenCount")?.jsonPrimitive?.longOrNull ?: 0,
            outputTokens = (meta?.get("candidatesTokenCount")?.jsonPrimitive?.longOrNull ?: 0) +
                (meta?.get("thoughtsTokenCount")?.jsonPrimitive?.longOrNull ?: 0)
        )
        Decision(text = text, usage = usage, latencyMs = SystemClock.elapsedRealtime() - started)
    }

    companion object {
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

        /** List prices per million tokens; check Google's pricing page for the model you pick. */
        fun pricingFor(model: String): Pricing = when {
            model.contains("flash-lite") -> Pricing(0.10, 0.40)
            model.contains("flash") -> Pricing(0.30, 2.50)
            model.contains("pro") -> Pricing(1.25, 10.0)
            else -> Pricing(0.30, 2.50)
        }
    }
}
