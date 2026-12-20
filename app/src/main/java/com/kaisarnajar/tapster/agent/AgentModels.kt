package com.kaisarnajar.tapster.agent

import com.kaisarnajar.tapster.llm.Usage

enum class RunStatus {
    /** The model said done. */
    SUCCESS,
    /** The model gave up, or the agent was stuck. */
    FAILED,
    /** You pressed Stop. */
    STOPPED,
    /** Handed back to you: a password, OTP or a question. */
    NEEDS_USER,
    /** You said no to a confirmation. */
    DENIED,
    STEP_LIMIT,
    ERROR
}

/** A confirmation the agent is waiting on. */
data class ConfirmRequest(val reason: String, val action: String, val thought: String)

/** Everything the log and the replay view keep about one step. */
data class StepRecord(
    val number: Int,
    val packageName: String?,
    val screenText: String,
    val usedScreenshot: Boolean,
    val prompt: String,
    val modelReply: String,
    val thought: String,
    val action: String,
    /** ALLOW, CONFIRMED, DENIED, HANDBACK, or empty when no action ran. */
    val gate: String,
    val result: String,
    val ok: Boolean,
    val screenChanged: Boolean,
    val usage: Usage,
    val costUsd: Double,
    val latencyMs: Long,
    val elementBounds: String? = null
)

data class RunResult(
    val status: RunStatus,
    val summary: String,
    val steps: Int,
    val usage: Usage,
    val costUsd: Double,
    val durationMs: Long
)

/** The agent tells the UI (overlay, debug receiver, eval runner) what's happening. */
interface AgentListener {
    fun onStep(step: Int, maxSteps: Int, status: String) {}
    /** Suspends until the user answers; true allows the action. */
    suspend fun confirm(request: ConfirmRequest): Boolean = false
    fun onFinished(result: RunResult) {}
}

/** Keeps the run log. The Room-backed one is the real one. */
interface RunRecorder {
    suspend fun start(task: String, provider: String): Long
    suspend fun step(runId: Long, record: StepRecord)
    suspend fun finish(runId: Long, result: RunResult)

    object None : RunRecorder {
        override suspend fun start(task: String, provider: String) = 0L
        override suspend fun step(runId: Long, record: StepRecord) = Unit
        override suspend fun finish(runId: Long, result: RunResult) = Unit
    }
}
