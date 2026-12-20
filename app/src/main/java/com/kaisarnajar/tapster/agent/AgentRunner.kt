package com.kaisarnajar.tapster.agent

import android.content.Context
import android.util.Log
import com.kaisarnajar.tapster.a11y.AccessibilityBridge
import com.kaisarnajar.tapster.data.RunRepository
import com.kaisarnajar.tapster.data.settings.SettingsRepository
import com.kaisarnajar.tapster.llm.ProviderRegistry
import com.kaisarnajar.tapster.safety.SafetyPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** What the agent is doing, for the overlay, the app and the eval runner. */
sealed interface AgentState {
    data object Idle : AgentState
    data class Running(val task: String, val step: Int, val maxSteps: Int, val status: String, val runId: Long) : AgentState
    data class AwaitingConfirm(val task: String, val step: Int, val request: ConfirmRequest, val runId: Long) : AgentState
    data class Finished(val task: String, val result: RunResult, val runId: Long) : AgentState
}

/**
 * Starts and stops runs. One run at a time; it keeps going while you're in other apps because
 * the accessibility service keeps Tapster's process alive.
 */
@Singleton
class AgentRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bridge: AccessibilityBridge,
    private val providers: ProviderRegistry,
    private val settings: SettingsRepository,
    private val runs: RunRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<AgentState>(AgentState.Idle)
    val state: StateFlow<AgentState> = _state.asStateFlow()

    init {
        // Debug builds narrate runs to logcat, for adb-driven tests and evals. Release builds don't:
        // tasks and screens are private.
        if (com.kaisarnajar.tapster.BuildConfig.DEBUG) scope.launch {
            state.collect { s ->
                when (s) {
                    is AgentState.Running -> Log.i(LOG, "STEP run=${s.runId} ${s.step}/${s.maxSteps} ${s.status}")
                    is AgentState.AwaitingConfirm -> Log.i(LOG, "CONFIRM run=${s.runId} reason=${s.request.reason} | ${s.request.action}")
                    is AgentState.Finished -> Log.i(LOG, "FINISHED run=${s.runId} status=${s.result.status} steps=${s.result.steps} " +
                        "in=${s.result.usage.inputTokens} out=${s.result.usage.outputTokens} cost=${s.result.costUsd} ms=${s.result.durationMs} | ${s.result.summary}")
                    AgentState.Idle -> Unit
                }
            }
        }
    }

    private var job: Job? = null
    private var pendingConfirm: CompletableDeferred<Boolean>? = null
    @Volatile private var runId = 0L

    /** Set by the overlay so screenshots and touch gestures don't hit it. */
    @Volatile var overlayHider: (suspend (Boolean) -> Unit)? = null

    val isBusy: Boolean get() = job?.isActive == true

    /** Starts [task]; returns an error to show instead when it can't. [onDone] gets the run id. */
    suspend fun start(task: String, onDone: (suspend (Long, RunResult) -> Unit)? = null): String? {
        if (isBusy) return "Tapster is already running a task"
        if (task.isBlank()) return "Say what to do first"
        if (!bridge.connected.value) return "Turn on Tapster in Settings > Accessibility first"
        val provider = providers.current()
        provider.readiness()?.let { return it }
        val s = settings.current()

        val recorder = object : RunRecorder {
            override suspend fun start(task: String, provider: String) = runs.start(task, provider).also { runId = it }
            override suspend fun step(runId: Long, record: StepRecord) = runs.step(runId, record)
            override suspend fun finish(runId: Long, result: RunResult) = runs.finish(runId, result)
        }
        val listener = object : AgentListener {
            override fun onStep(step: Int, maxSteps: Int, status: String) {
                _state.value = AgentState.Running(task, step, maxSteps, status, runId)
            }

            override suspend fun confirm(request: ConfirmRequest): Boolean {
                val deferred = CompletableDeferred<Boolean>()
                pendingConfirm = deferred
                val prev = _state.value
                _state.value = AgentState.AwaitingConfirm(task, (prev as? AgentState.Running)?.step ?: 0, request, runId)
                return try { deferred.await() } finally { pendingConfirm = null }
            }

            override fun onFinished(result: RunResult) {
                _state.value = AgentState.Finished(task, result, runId)
            }
        }
        val phone = AccessibilityPhone(context, bridge, hideOverlay = { hide -> overlayHider?.invoke(hide) })
        val loop = AgentLoop(phone, provider, SafetyPolicy(), recorder, AgentConfig(maxSteps = s.maxSteps, screenshots = s.screenshots))
        _state.value = AgentState.Running(task, 0, s.maxSteps, "Starting", 0)
        job = scope.launch {
            // Started from Tapster itself: get out of the way so the agent sees the phone, not us.
            if (bridge.capture()?.snapshot?.packageName == context.packageName) {
                bridge.service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
                kotlinx.coroutines.delay(700)
            }
            val result = try {
                loop.run(task, listener)
            } catch (e: kotlinx.coroutines.CancellationException) {
                null
            } catch (e: Exception) {
                Log.e(TAG, "Run crashed", e)
                RunResult(RunStatus.ERROR, e.message ?: e.javaClass.simpleName, 0, com.kaisarnajar.tapster.llm.Usage(), 0.0, 0)
                    .also { runs.finish(runId, it); _state.value = AgentState.Finished(task, it, runId) }
            }
            if (result != null) onDone?.invoke(runId, result)
        }
        return null
    }

    fun stop() {
        pendingConfirm?.complete(false)
        job?.cancel()
    }

    /** The user's answer to the confirmation on screen. */
    fun answer(allow: Boolean) {
        pendingConfirm?.complete(allow)
    }

    /** Clears a finished run from the overlay. */
    fun dismiss() {
        if (_state.value is AgentState.Finished) _state.value = AgentState.Idle
    }

    /** Waits for the current run to end. */
    suspend fun join() { job?.join() }

    companion object {
        private const val TAG = "AgentRunner"
        private const val LOG = "TapsterAgent"
    }
}
