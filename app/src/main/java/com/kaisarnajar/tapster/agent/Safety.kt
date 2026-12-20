package com.kaisarnajar.tapster.agent

/** What the safety layer says about an action before it runs. */
sealed interface GateDecision {
    data object Allow : GateDecision
    /** Ask the user first; [reason] says what kind of action it is ("send a message"). */
    data class Confirm(val reason: String) : GateDecision
    /** Stop and hand the phone back: the user must do this part (password, OTP). */
    data class HandBack(val reason: String) : GateDecision
}

/** Checks each action before it runs. */
fun interface ActionGate {
    fun check(action: AgentAction, screen: Observation, task: String): GateDecision
}
