package com.kaisarnajar.tapster.llm.local

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.kaisarnajar.tapster.data.settings.SettingsRepository
import com.kaisarnajar.tapster.llm.ActionSchema
import com.kaisarnajar.tapster.llm.Decision
import com.kaisarnajar.tapster.llm.DecisionRequest
import com.kaisarnajar.tapster.llm.LlmException
import com.kaisarnajar.tapster.llm.LlmProvider
import com.kaisarnajar.tapster.llm.Pricing
import com.kaisarnajar.tapster.llm.Usage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gemma 4 on the phone through LiteRT-LM. Free, private and offline once downloaded.
 * Loads on first use (GPU first, CPU if that fails), asks for JSON that fits [ActionSchema], and
 * lets the model go after a few idle minutes.
 */
@Singleton
class GemmaProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val models: ModelManager,
    private val settings: SettingsRepository,
    private val device: DeviceInfo
) : LlmProvider {

    override val id = "local"
    override val displayName: String get() = currentModel()?.name ?: "Gemma (on device)"
    override val pricing = Pricing.FREE
    override val supportsImages: Boolean get() = loaded?.vision ?: (currentModel()?.vision == true)

    private class Loaded(val model: ModelInfo, val engine: Engine, val backend: String, val vision: Boolean)

    private val lock = Mutex()
    @Volatile private var loaded: Loaded? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleUnload: Job? = null
    /** Constrained decoding is new in LiteRT-LM; if the runtime rejects it, ask in the prompt only. */
    @Volatile private var constrained = true

    /** "GPU" or "CPU" once loaded. */
    val backendInUse: String? get() = loaded?.backend

    /** The model picked in Settings, as of the last readiness check or step. */
    @Volatile private var preferredId: String? = null

    private fun currentModel(): ModelInfo? = models.activeModel(preferredId)

    override suspend fun readiness(): String? {
        models.refresh()
        preferredId = settings.current().localModelId
        val model = models.activeModel(preferredId)
            ?: return "Download ${ModelCatalog.defaultModel(device.totalRamGb).name} in Settings first"
        if (loaded?.model != model && !MemoryCheck.hasRoom(model, device.availableRamBytes())) {
            return "Not enough free memory for ${model.name}; close some apps and try again"
        }
        return null
    }

    override suspend fun decide(request: DecisionRequest): Decision = withContext(Dispatchers.Default) {
        lock.withLock {
            idleUnload?.cancel()
            val model = models.activeModel(settings.current().localModelId)
                ?: throw LlmException("No on-device model downloaded")
            val l = engineFor(model)
            val started = SystemClock.elapsedRealtime()
            val image = request.screenshot?.takeIf { l.vision }
            val message = if (image != null) {
                Message.user(Contents.of(Content.ImageBytes(image), Content.Text(request.prompt)))
            } else {
                Message.user(request.prompt)
            }
            val text = try {
                send(l.engine, request.system, message)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "Generation failed: ${e.message}")
                throw LlmException("On-device model failed: ${e.message}", retryable = true, cause = e)
            } finally {
                unloadWhenIdle()
            }
            val usage = Usage(
                inputTokens = estimateTokens(request.system) + estimateTokens(request.prompt) + if (image != null) 256 else 0,
                outputTokens = estimateTokens(text)
            )
            Decision(text = text, usage = usage, latencyMs = SystemClock.elapsedRealtime() - started)
        }
    }

    private fun send(engine: Engine, system: String, message: Message): String {
        val conversation = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0, seed = 0),
                enableResponseFormat = constrained
            )
        )
        // A reply is one small JSON object. Cap its length, and cancel a generation that still
        // runs past the deadline (a small model can loop on a token forever otherwise).
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val watchdog = Thread {
            try {
                Thread.sleep(REPLY_DEADLINE_MS)
                timedOut.set(true)
                Log.w(TAG, "Reply took over ${REPLY_DEADLINE_MS / 1000} s; cancelling it")
                conversation.cancelProcess()
            } catch (_: InterruptedException) {
            }
        }.apply { isDaemon = true; start() }
        try {
            val reply = if (constrained) {
                try {
                    conversation.sendMessage(message, maxOutputToken = MAX_REPLY_TOKENS,
                        responseFormat = ResponseFormat.json(ActionSchema.jsonSchema()))
                } catch (e: Exception) {
                    if (timedOut.get()) throw e
                    Log.w(TAG, "JSON-constrained decoding not available, asking in the prompt: ${e.message}")
                    constrained = false
                    conversation.sendMessage(message, maxOutputToken = MAX_REPLY_TOKENS)
                }
            } else {
                conversation.sendMessage(message, maxOutputToken = MAX_REPLY_TOKENS)
            }
            if (timedOut.get()) throw LlmException("The on-device model took too long to answer", retryable = true)
            return reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
        } finally {
            watchdog.interrupt()
            conversation.close()
        }
    }

    private fun engineFor(model: ModelInfo): Loaded {
        loaded?.let { if (it.model == model) return it else it.engine.close() }
        loaded = null
        val path = models.fileFor(model, model.files.single()).path
        val started = SystemClock.elapsedRealtime()
        val attempts = buildList {
            if (model.vision) add(Triple(Backend.GPU(), "GPU", true))
            add(Triple(Backend.GPU(), "GPU", false))
            if (model.vision) add(Triple(Backend.CPU(), "CPU", true))
            add(Triple(Backend.CPU(), "CPU", false))
        }
        var last: Exception? = null
        for ((backend, name, vision) in attempts) {
            try {
                val engine = Engine(
                    EngineConfig(
                        modelPath = path,
                        backend = backend,
                        visionBackend = if (vision) Backend.GPU() else null,
                        maxNumTokens = MAX_TOKENS,
                        maxNumImages = if (vision) 1 else null,
                        cacheDir = context.cacheDir.path
                    )
                ).also { it.initialize() }
                Log.i(TAG, "Loaded ${model.name} on $name (vision=$vision) in ${SystemClock.elapsedRealtime() - started} ms")
                return Loaded(model, engine, name, vision).also { loaded = it }
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't load on $name (vision=$vision): ${e.message}")
                last = e
            }
        }
        throw LlmException("Couldn't load ${model.name}: ${last?.message}", cause = last)
    }

    private fun unloadWhenIdle() {
        idleUnload?.cancel()
        idleUnload = scope.launch {
            delay(IDLE_UNLOAD_MS)
            release()
        }
    }

    override suspend fun release() {
        lock.withLock {
            loaded?.engine?.close()
            loaded = null
        }
    }

    companion object {
        private const val TAG = "GemmaProvider"
        /** Prompt plus answer: a full screen list, recent steps and one action. */
        const val MAX_TOKENS = 4096
        /** About 3 times the longest action reply. */
        const val MAX_REPLY_TOKENS = 300
        const val REPLY_DEADLINE_MS = 60_000L
        private const val IDLE_UNLOAD_MS = 3 * 60_000L

        /** About four characters a token for English UI text. */
        fun estimateTokens(s: String): Long = (s.length / 4 + 1).toLong()
    }
}
