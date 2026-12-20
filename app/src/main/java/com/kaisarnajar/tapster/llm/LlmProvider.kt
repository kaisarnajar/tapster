package com.kaisarnajar.tapster.llm

import kotlinx.serialization.json.JsonObject

/** Tokens a call used. Local models report what LiteRT-LM counted, or an estimate. */
data class Usage(val inputTokens: Long = 0, val outputTokens: Long = 0) {
    operator fun plus(o: Usage) = Usage(inputTokens + o.inputTokens, outputTokens + o.outputTokens)
}

/** Dollars per million tokens. Zero for on-device models. */
data class Pricing(val inputPerMTok: Double, val outputPerMTok: Double) {
    fun cost(u: Usage): Double = u.inputTokens / 1e6 * inputPerMTok + u.outputTokens / 1e6 * outputPerMTok

    companion object { val FREE = Pricing(0.0, 0.0) }
}

/** What the agent asks the model each step. */
data class DecisionRequest(
    val system: String,
    /** The task, recent steps and the current screen, as one user message. */
    val prompt: String,
    /** A JPEG of the screen, only when the parsed tree isn't enough and the provider takes images. */
    val screenshot: ByteArray? = null
)

/**
 * The model's answer: either a structured tool call ([toolInput]) or plain text holding JSON
 * ([text]). The agent turns either into an action.
 */
data class Decision(
    val text: String,
    val toolInput: JsonObject? = null,
    val usage: Usage = Usage(),
    val latencyMs: Long = 0
)

/** A provider couldn't answer; [retryable] when trying the same step again may work. */
class LlmException(message: String, val retryable: Boolean = false, cause: Throwable? = null) : Exception(message, cause)

/**
 * A model that picks the agent's next action. Implementations: Gemma on the phone
 * (LiteRT-LM), Claude and Gemini over their APIs. Swap them in Settings; the agent doesn't care.
 */
interface LlmProvider {
    val id: String
    val displayName: String
    val pricing: Pricing
    val supportsImages: Boolean

    /** Null when ready, else what's missing ("Download the model", "Add an API key"). */
    suspend fun readiness(): String?

    suspend fun decide(request: DecisionRequest): Decision

    /** Frees memory (on-device models); no-op for APIs. */
    suspend fun release() {}
}
