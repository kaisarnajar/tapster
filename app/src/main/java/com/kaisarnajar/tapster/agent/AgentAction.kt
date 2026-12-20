package com.kaisarnajar.tapster.agent

import com.kaisarnajar.tapster.a11y.Direction

/**
 * One step the model asks for. Elements are the numbers from the parsed screen.
 * [thought] is the model's one-line reason, kept for the log and the overlay.
 */
sealed interface AgentAction {
    val thought: String

    data class Tap(val element: Int, override val thought: String = "") : AgentAction
    data class TapAt(val x: Int, val y: Int, override val thought: String = "") : AgentAction
    data class LongPress(val element: Int, override val thought: String = "") : AgentAction
    data class Type(val element: Int?, val text: String, val submit: Boolean = false, override val thought: String = "") : AgentAction
    data class Scroll(val direction: Direction, val element: Int? = null, override val thought: String = "") : AgentAction
    /** Moves a slider (brightness, volume) to [value] percent. */
    data class SetSlider(val element: Int, val value: Int, override val thought: String = "") : AgentAction
    data class OpenApp(val app: String, override val thought: String = "") : AgentAction
    data class Back(override val thought: String = "") : AgentAction
    data class Home(override val thought: String = "") : AgentAction
    /** Pulls down the quick settings panel: flashlight, Wi-Fi, Bluetooth, Do Not Disturb tiles. */
    data class QuickSettings(override val thought: String = "") : AgentAction
    data class Wait(val seconds: Int = 2, override val thought: String = "") : AgentAction
    /** The task is finished; [summary] is told to the user. */
    data class Done(val summary: String, override val thought: String = "") : AgentAction
    /** The model gives up; [reason] is told to the user. */
    data class Fail(val reason: String, override val thought: String = "") : AgentAction
    /** Something only the user can answer or do (which contact, a login). */
    data class AskUser(val question: String, override val thought: String = "") : AgentAction

    /** Short words for the overlay and the log, like `tap [4]`. */
    fun describe(): String = when (this) {
        is Tap -> "tap [$element]"
        is TapAt -> "tap at ($x, $y)"
        is LongPress -> "long press [$element]"
        is Type -> "type \"$text\"" + (element?.let { " into [$it]" } ?: "") + if (submit) " + enter" else ""
        is Scroll -> "scroll ${direction.name.lowercase()}" + (element?.let { " in [$it]" } ?: "")
        is SetSlider -> "set [$element] to $value%"
        is OpenApp -> "open $app"
        is Back -> "back"
        is Home -> "home"
        is QuickSettings -> "open quick settings"
        is Wait -> "wait ${seconds}s"
        is Done -> "done: $summary"
        is Fail -> "give up: $reason"
        is AskUser -> "ask you: $question"
    }

    val isTerminal: Boolean get() = this is Done || this is Fail || this is AskUser
}
