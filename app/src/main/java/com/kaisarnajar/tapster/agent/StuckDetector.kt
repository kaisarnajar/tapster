package com.kaisarnajar.tapster.agent

/**
 * Notices when the agent is going nowhere: actions that don't change the screen, the same
 * action over and over, or bouncing between two screens. Gives a hint first, then a Back, then
 * gives up.
 */
class StuckDetector(
    private val hintAfter: Int = 2,
    private val backAfter: Int = 4,
    private val giveUpAfter: Int = 7
) {
    sealed interface Verdict {
        data object Fine : Verdict
        data class Hint(val note: String) : Verdict
        data class PressBack(val note: String) : Verdict
        data class GiveUp(val reason: String) : Verdict
    }

    private var noChange = 0
    private val recent = ArrayDeque<String>()
    private val screens = ArrayDeque<String>()

    /** For the whole run: how often tapping each label changed nothing. Going back and coming in again doesn't clear it. */
    private val deadTaps = mutableMapOf<String, Int>()

    /**
     * Call after each executed action. A failed action counts as no change. Repeats are counted
     * by the action alone: a screen with a playing video or a clock changes on its own, so the
     * same action can "change" it every time without getting anywhere.
     */
    fun record(actionKey: String, fingerprintAfter: String, changed: Boolean, tappedLabel: String? = null): Verdict {
        noChange = if (changed) 0 else noChange + 1
        val dead = tappedLabel?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && !changed }
            ?.let { label -> (deadTaps[label] ?: 0).plus(1).also { deadTaps[label] = it } } ?: 0
        recent.addLast(actionKey)
        if (recent.size > 6) recent.removeFirst()
        screens.addLast(fingerprintAfter)
        if (screens.size > 6) screens.removeFirst()

        val repeats = recent.count { it == recent.last() }
        val alternating = alternatingRun()
        val bouncing = screens.size >= 6 && screens.distinct().size == 2
        return when {
            noChange >= giveUpAfter || repeats >= 5 || alternating >= 6 || dead >= 6 -> Verdict.GiveUp("Stuck: the last actions didn't move the task forward")
            alternating >= 4 -> Verdict.Hint(
                "You are alternating between two actions (${recent.last()} and ${recent[recent.size - 2]}), undoing each one. " +
                    "Stop: if the screen shows the task is complete, reply done."
            )
            noChange >= backAfter || repeats >= 4 -> Verdict.PressBack(
                "Several actions changed nothing, so Back was pressed. Look at the screen again and choose a different way."
            )
            dead >= 2 -> Verdict.Hint(
                "Tapping \"$tappedLabel\" has done nothing $dead times. It is a label, not a button: never tap it again. " +
                    "Tap a different element, or use another route such as quick settings or the search box."
            )
            bouncing -> Verdict.Hint("You are going back and forth between two screens. Try a different element or approach.")
            repeats >= 3 -> Verdict.Hint("You repeated the same action 3 times. It is not working: do something different, or reply done if the task is already complete.")
            noChange >= hintAfter -> Verdict.Hint(
                "Your last $noChange actions did not change the screen. Pick a different element, scroll to find the right one, or go back."
            )
            else -> Verdict.Fine
        }
    }

    /** How many of the latest actions go A, B, A, B… with A ≠ B. */
    private fun alternatingRun(): Int {
        if (recent.size < 2 || recent.last() == recent[recent.size - 2]) return 0
        var n = 2
        while (n < recent.size && recent[recent.size - 1 - n] == recent[recent.size - 1 - n + 2]) n++
        return n
    }

    fun reset() {
        noChange = 0
        deadTaps.clear()
        recent.clear()
        screens.clear()
    }
}
