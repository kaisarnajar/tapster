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

    /** Call after each executed action. */
    fun record(actionKey: String, fingerprintAfter: String, changed: Boolean): Verdict {
        noChange = if (changed) 0 else noChange + 1
        recent.addLast("$actionKey@$fingerprintAfter")
        if (recent.size > 6) recent.removeFirst()
        screens.addLast(fingerprintAfter)
        if (screens.size > 6) screens.removeFirst()

        val repeats = recent.count { it == recent.last() }
        val bouncing = screens.size >= 6 && screens.distinct().size == 2
        return when {
            noChange >= giveUpAfter || repeats >= 5 -> Verdict.GiveUp("Stuck: the last actions didn't move the task forward")
            noChange >= backAfter || repeats >= 4 -> Verdict.PressBack(
                "Several actions changed nothing, so Back was pressed. Look at the screen again and choose a different way."
            )
            bouncing -> Verdict.Hint("You are going back and forth between two screens. Try a different element or approach.")
            repeats >= 3 -> Verdict.Hint("You repeated the same action on the same screen 3 times. Do something different.")
            noChange >= hintAfter -> Verdict.Hint(
                "Your last $noChange actions did not change the screen. Pick a different element, scroll to find the right one, or go back."
            )
            else -> Verdict.Fine
        }
    }

    fun reset() {
        noChange = 0
        recent.clear()
        screens.clear()
    }
}
