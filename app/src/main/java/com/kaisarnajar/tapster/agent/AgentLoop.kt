package com.kaisarnajar.tapster.agent

import android.util.Log
import com.kaisarnajar.tapster.a11y.DeviceCommand
import com.kaisarnajar.tapster.llm.Decision
import com.kaisarnajar.tapster.llm.DecisionRequest
import com.kaisarnajar.tapster.llm.LlmException
import com.kaisarnajar.tapster.llm.LlmProvider
import com.kaisarnajar.tapster.llm.Usage
import com.kaisarnajar.tapster.screen.ScreenElement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

data class AgentConfig(
    val maxSteps: Int = 25,
    val screenshots: Boolean = true,
    /** Wrong or unusable replies in a row before giving up. */
    val maxBadReplies: Int = 3,
    val maxProviderRetries: Int = 2
)

/**
 * The agent: observe the screen, ask the model for one action, check it with the safety gate,
 * do it, check the screen changed, and repeat until done, stopped or out of steps.
 */
class AgentLoop(
    private val phone: PhoneController,
    private val provider: LlmProvider,
    private val gate: ActionGate,
    private val recorder: RunRecorder = RunRecorder.None,
    private val config: AgentConfig = AgentConfig(),
    private val clock: () -> Long = System::currentTimeMillis
) {

    suspend fun run(task: String, listener: AgentListener = object : AgentListener {}): RunResult {
        val started = clock()
        val runId = recorder.start(task, provider.displayName)
        val history = mutableListOf<StepMemory>()
        val notes = mutableListOf<String>()
        val stuck = StuckDetector()
        var usage = Usage()
        var cost = 0.0
        var badReplies = 0
        var actionsDone = 0
        var tappedInQuickSettings = false
        var current: Observation? = null

        fun result(status: RunStatus, summary: String, steps: Int) =
            RunResult(status, summary, steps, usage, cost, clock() - started)

        suspend fun finish(r: RunResult): RunResult {
            recorder.finish(runId, r)
            listener.onFinished(r)
            return r
        }

        var step = 0
        try {
            while (step < config.maxSteps) {
                coroutineContext.ensureActive()
                step++
                listener.onStep(step, config.maxSteps, "Reading the screen")
                val obs = current ?: phone.observe() ?: return finish(result(RunStatus.ERROR, "Tapster's accessibility service is off", step - 1))

                // Android hides its permission prompts from accessibility services, and answering
                // one is the user's call anyway.
                if (obs.parsed.elements.isEmpty() && obs.parsed.packageName?.contains("permissioncontroller") == true) {
                    val msg = "Android is asking you for a permission. Answer it, then run the task again."
                    recorder.step(runId, StepRecord(step, obs.parsed.packageName, obs.parsed.text, false, "", "", "", "permission prompt",
                        "HANDBACK", msg, false, false, com.kaisarnajar.tapster.llm.Usage(), 0.0, 0))
                    return finish(result(RunStatus.NEEDS_USER, msg, step))
                }

                val wantShot = config.screenshots && provider.supportsImages && obs.parsed.needsScreenshot
                val shot = if (wantShot) phone.screenshot() else null
                if (step == 1) TaskHints.start(task)?.let { notes += it }
                TaskHints.reached(task, obs.parsed)?.let { notes += it }
                TaskHints.pageReached(task, obs.parsed)?.let { notes += it }
                TaskHints.addressReached(task, obs.parsed)?.let { notes += it }
                TaskHints.recheck(task, obs.parsed, tappedInQuickSettings)?.let { notes += it }
                val prompt = PromptBuilder.userPrompt(task, step, config.maxSteps, history, obs.parsed, notes, shot != null)
                notes.clear()

                listener.onStep(step, config.maxSteps, "Thinking")
                val decision = decideWithRetry(DecisionRequest(PromptBuilder.SYSTEM, prompt, shot))
                val stepCost = provider.pricing.cost(decision.usage)
                usage += decision.usage
                cost += stepCost

                fun record(thought: String, action: String, gateWord: String, res: String, ok: Boolean, changed: Boolean, bounds: String? = null) =
                    StepRecord(step, obs.parsed.packageName, obs.parsed.text, shot != null, prompt, decision.toolInput?.toString() ?: decision.text,
                        thought, action, gateWord, res, ok, changed, decision.usage, stepCost, decision.latencyMs, bounds)

                val parsedAction = try {
                    decision.toolInput?.let(ActionParser::parse) ?: ActionParser.parse(decision.text)
                } catch (e: ActionParseException) {
                    badReplies++
                    recorder.step(runId, record("", "(unreadable reply)", "", e.message.orEmpty(), false, false))
                    if (badReplies >= config.maxBadReplies) return finish(result(RunStatus.FAILED, "The model's replies couldn't be read", step))
                    notes += "Your last reply was not valid: ${e.message}. Reply with exactly one JSON object."
                    current = obs
                    continue
                }

                // A scroll names its list only as a hint; a wrong number just means "the main list".
                val action = when {
                    parsedAction is AgentAction.Scroll && parsedAction.element != null && obs.parsed.element(parsedAction.element) == null ->
                        parsedAction.copy(element = null)
                    // A web address only opens on Enter; small models often leave submit off.
                    // A web address goes in the browser's address bar, with Enter, whatever field was named.
                    parsedAction is AgentAction.Type && WEB_ADDRESS.matches(parsedAction.text.trim()) ->
                        parsedAction.copy(submit = true, element = TaskHints.addressBar(obs.parsed)?.index ?: parsedAction.element)
                    else -> parsedAction
                }

                // Element numbers must be on this screen.
                val element = when (action) {
                    is AgentAction.Tap -> action.element
                    is AgentAction.LongPress -> action.element
                    is AgentAction.Type -> action.element
                    is AgentAction.Scroll -> action.element
                    is AgentAction.SetSlider -> action.element
                    else -> null
                }
                val target = element?.let { obs.parsed.element(it) }
                if (element != null && target == null) {
                    badReplies++
                    recorder.step(runId, record(action.thought, action.describe(), "", "No element [$element] on this screen", false, false))
                    if (badReplies >= config.maxBadReplies) return finish(result(RunStatus.FAILED, "The model kept naming elements that aren't on screen", step))
                    notes += "There is no element [$element] on this screen. Use a number from the current list."
                    current = obs
                    continue
                }

                when (action) {
                    is AgentAction.Done -> {
                        if (actionsDone == 0 && step == 1 && !task.isBlank()) {
                            // Saying done before doing anything is nearly always wrong; ask once to check.
                            recorder.step(runId, record(action.thought, action.describe(), "", "Rejected: nothing has been done yet", false, false))
                            notes += "You said done but have not done anything yet. Check the screen against the task."
                            current = obs
                            continue
                        }
                        recorder.step(runId, record(action.thought, action.describe(), "", "Finished", true, false))
                        return finish(result(RunStatus.SUCCESS, action.summary, step))
                    }
                    is AgentAction.Fail -> {
                        recorder.step(runId, record(action.thought, action.describe(), "", "Gave up", false, false))
                        return finish(result(RunStatus.FAILED, action.reason, step))
                    }
                    is AgentAction.AskUser -> {
                        recorder.step(runId, record(action.thought, action.describe(), "HANDBACK", "Handed back to you", true, false))
                        return finish(result(RunStatus.NEEDS_USER, action.question, step))
                    }
                    else -> Unit
                }
                badReplies = 0

                var gateWord = "ALLOW"
                when (val g = gate.check(action, obs, task)) {
                    GateDecision.Allow -> Unit
                    is GateDecision.HandBack -> {
                        recorder.step(runId, record(action.thought, action.describe(), "HANDBACK", g.reason, true, false))
                        return finish(result(RunStatus.NEEDS_USER, g.reason, step))
                    }
                    is GateDecision.Confirm -> {
                        listener.onStep(step, config.maxSteps, "Waiting for you: ${g.reason}")
                        val ok = listener.confirm(ConfirmRequest(g.reason, describeForUser(action, obs), action.thought))
                        if (!ok) {
                            recorder.step(runId, record(action.thought, action.describe(), "DENIED", "You said no", false, false))
                            return finish(result(RunStatus.DENIED, "You declined: ${g.reason}", step))
                        }
                        gateWord = "CONFIRMED"
                    }
                }

                // Typing what the field already holds changes nothing; point at the results instead.
                if (action is AgentAction.Type && target != null && target.label.trim().equals(action.text.trim(), ignoreCase = true)) {
                    val msg = "The field already contains \"${action.text}\"; nothing done"
                    recorder.step(runId, record(action.thought, action.describe(), "", msg, true, false))
                    history += StepMemory(step, action.describe(), msg)
                    notes += "\"${action.text}\" is already typed. Tap the matching result in the list below it."
                    if (stuck.record("type:" + action.text.lowercase(), obs.parsed.fingerprint, false) is StuckDetector.Verdict.GiveUp) {
                        return finish(result(RunStatus.FAILED, "Stuck: kept typing text that was already there", step))
                    }
                    current = obs
                    continue
                }

                // Small models often re-open the app they're already in; that resets its screen. Skip it.
                if (action is AgentAction.OpenApp && isFrontApp(action.app, obs)) {
                    val msg = "${obs.parsed.appLabel ?: action.app} is already open; nothing done"
                    recorder.step(runId, record(action.thought, action.describe(), "", msg, true, false))
                    history += StepMemory(step, action.describe(), msg)
                    notes += "${obs.parsed.appLabel ?: action.app} is already open. Act on the elements of the current screen."
                    current = obs
                    continue
                }

                listener.onStep(step, config.maxSteps, action.describe() + (target?.label?.let { " \"$it\"" } ?: ""))
                val command = toCommand(action, obs)
                val outcome = phone.execute(command, obs)
                actionsDone++
                val after = phone.observe() ?: return finish(result(RunStatus.ERROR, "Tapster's accessibility service turned off", step))
                val changed = after.parsed.fingerprint != obs.parsed.fingerprint || after.parsed.packageName != obs.parsed.packageName
                val resultText = outcome.message + when {
                    !outcome.ok -> ""
                    action is AgentAction.Wait -> ""
                    changed -> "; the screen changed"
                    else -> "; the screen did NOT change"
                }
                recorder.step(runId, record(action.thought, action.describe() + (target?.label?.let { " \"${it.take(40)}\"" } ?: ""), gateWord, resultText, outcome.ok, changed, target?.bounds?.toString()))
                history += StepMemory(step, action.describe() + (target?.label?.let { " \"${it.take(40)}\"" } ?: ""), resultText)
                current = after
                if (action is AgentAction.Tap && outcome.ok) (stateChangeNote(target, after) ?: labelChangeNote(target, after))?.let { notes += it }
                if (action is AgentAction.SetSlider && outcome.ok) sliderNote(target, after)?.let { notes += it }
                // With the keyboard still up, the list under the field is suggestions, not results.
                if (action is AgentAction.Type && action.submit && outcome.ok && changed && !after.parsed.keyboardVisible) {
                    notes += if (WEB_ADDRESS.matches(action.text.trim()))
                        "You opened \"${action.text}\" and its page is showing. If the task was to open it, reply done; don't type it again."
                    else "You submitted \"${action.text}\". If results for it are showing, the search is done: reply done."
                }
                if (action is AgentAction.Tap && obs.parsed.packageName == TaskHints.SYSTEM_UI) tappedInQuickSettings = true

                if (action !is AgentAction.Wait) {
                    when (val v = stuck.record(stuckKey(action), after.parsed.fingerprint, changed && outcome.ok, (action as? AgentAction.Tap)?.let { target?.label })) {
                        StuckDetector.Verdict.Fine -> Unit
                        is StuckDetector.Verdict.Hint -> notes += v.note
                        is StuckDetector.Verdict.PressBack -> {
                            phone.execute(DeviceCommand.Back, after)
                            history += StepMemory(step, "back (automatic)", "pressed to get unstuck")
                            notes += v.note
                            current = null
                        }
                        is StuckDetector.Verdict.GiveUp -> return finish(result(RunStatus.FAILED, v.reason, step))
                    }
                }
            }
            return finish(result(RunStatus.STEP_LIMIT, "Stopped after ${config.maxSteps} steps without finishing", step))
        } catch (e: CancellationException) {
            val r = result(RunStatus.STOPPED, "You stopped the task", step)
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { recorder.finish(runId, r) }
            listener.onFinished(r)
            throw e
        } catch (e: LlmException) {
            return finish(result(RunStatus.ERROR, e.message ?: "The model failed", step))
        }
    }

    private suspend fun decideWithRetry(request: DecisionRequest): Decision {
        var attempt = 0
        while (true) {
            try {
                return provider.decide(request)
            } catch (e: LlmException) {
                if (!e.retryable || attempt >= config.maxProviderRetries) throw e
                attempt++
                Log.w(TAG, "Retrying the model (${e.message})")
                delay(1500L * attempt)
            }
        }
    }

    private fun toCommand(action: AgentAction, obs: Observation): DeviceCommand {
        fun key(i: Int) = obs.parsed.element(i)!!.key
        return when (action) {
            is AgentAction.Tap -> DeviceCommand.Tap(key(action.element))
            is AgentAction.TapAt -> DeviceCommand.TapAt(action.x, action.y)
            is AgentAction.LongPress -> DeviceCommand.LongPress(key(action.element))
            is AgentAction.Type -> DeviceCommand.Type(action.element?.let(::key), action.text, action.submit)
            is AgentAction.Scroll -> DeviceCommand.Scroll(action.element?.let(::key), action.direction)
            is AgentAction.SetSlider -> DeviceCommand.SetSlider(key(action.element), action.value)
            is AgentAction.OpenApp -> DeviceCommand.OpenApp(action.app)
            is AgentAction.Back -> DeviceCommand.Back
            is AgentAction.Home -> DeviceCommand.Home
            is AgentAction.QuickSettings -> DeviceCommand.QuickSettings
            is AgentAction.Wait -> DeviceCommand.Wait(action.seconds * 1000L)
            is AgentAction.Done, is AgentAction.Fail, is AgentAction.AskUser -> error("terminal")
        }
    }

    /** After tapping a switch, radio or checkbox, say what it shows now, so the model can tell the task is done. */
    private fun stateChangeNote(target: ScreenElement?, after: Observation): String? {
        if (target == null || target.state.isEmpty() || target.label.isBlank()) return null
        val now = after.parsed.elements.firstOrNull { it.role == target.role && it.label == target.label } ?: return null
        if (now.state == target.state) return null
        return "${target.role} \"${target.label}\" changed from (${target.state.joinToString(", ")}) to (${now.state.joinToString(", ")}). " +
            "If that is what the task asked for, reply done now and do not tap it again."
    }

    /** After moving a slider, say where it is now, so the model can finish instead of moving it again. */
    private fun sliderNote(target: ScreenElement?, after: Observation): String? {
        if (target == null) return null
        val now = after.parsed.elements.firstOrNull { it.role == "slider" && it.bounds == target.bounds } ?: return null
        val value = now.state.firstOrNull { it.endsWith("%") } ?: return null
        return "Slider \"${now.label}\" is now at $value. If that is what the task asked for, reply done."
    }

    /** After tapping a button that renames itself (Start → Stop, Play → Pause), say it took effect. */
    private fun labelChangeNote(target: ScreenElement?, after: Observation): String? {
        if (target == null || target.label.isBlank() || target.label.length > 30) return null
        val now = after.parsed.elements.firstOrNull { it.bounds == target.bounds && it.role == target.role } ?: return null
        if (now.label.isBlank() || now.label == target.label) return null
        return "\"${target.label}\" now reads \"${now.label}\": your tap took effect. If that is what the task asked for, reply done."
    }

    /** Typing the same text counts as the same action, whichever field number it names. */
    private fun stuckKey(action: AgentAction) =
        if (action is AgentAction.Type) "type:" + action.text.lowercase() else action.describe()

    private fun isFrontApp(name: String, obs: Observation): Boolean {
        fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
        val n = norm(name)
        if (n.isEmpty()) return false
        val label = obs.parsed.appLabel?.let(::norm)
        return label == n || obs.parsed.packageName?.lowercase() == name.lowercase().trim()
    }

    /** "Tap "Send" in WhatsApp" rather than "tap [12]". */
    private fun describeForUser(action: AgentAction, obs: Observation): String {
        val app = obs.parsed.packageName ?: "the app"
        fun label(i: Int?) = i?.let { obs.parsed.element(it)?.label }?.takeIf { it.isNotBlank() }
        return when (action) {
            is AgentAction.Tap -> "Tap \"${label(action.element) ?: "element ${action.element}"}\" in $app"
            is AgentAction.LongPress -> "Long-press \"${label(action.element) ?: "element ${action.element}"}\" in $app"
            is AgentAction.SetSlider -> "Set \"${label(action.element) ?: "element ${action.element}"}\" to ${action.value}% in $app"
            is AgentAction.Type -> "Type \"${action.text}\"" + (label(action.element)?.let { " into \"$it\"" } ?: "") + if (action.submit) " and press Enter" else ""
            else -> action.describe()
        }
    }

    companion object { private const val TAG = "AgentLoop" }
}

/** Text that is a web address: "wikipedia.org", "https://accounts.google.com/signin". */
private val WEB_ADDRESS = Regex("""^(https?://)?[\w-]+(\.[\w-]+)*\.[a-z]{2,}(/\S*)?$""", RegexOption.IGNORE_CASE)
