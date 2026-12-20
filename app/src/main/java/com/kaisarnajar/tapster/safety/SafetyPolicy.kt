package com.kaisarnajar.tapster.safety

import com.kaisarnajar.tapster.agent.ActionGate
import com.kaisarnajar.tapster.agent.AgentAction
import com.kaisarnajar.tapster.agent.GateDecision
import com.kaisarnajar.tapster.agent.Observation
import com.kaisarnajar.tapster.screen.ScreenElement

/** The kinds of action Tapster always asks about first. */
enum class RiskKind(val reason: String) {
    SEND("send a message or post something"),
    CALL("start a call"),
    PAY("pay or buy something"),
    DELETE("delete or remove something"),
    SETTING("change a setting"),
    PERMISSION("grant a permission")
}

/**
 * Decides which actions need your OK and which you must do yourself. Rules, not the model:
 * the model can't talk its way past them.
 *
 * One policy per run: once you allow "change a setting" on an element, the same element isn't
 * asked about again in that run (a retry after a slow screen, say).
 */
class SafetyPolicy : ActionGate {

    private val approved = mutableSetOf<String>()

    override fun check(action: AgentAction, screen: Observation, task: String): GateDecision {
        val parsed = screen.parsed
        val pkg = parsed.packageName.orEmpty()
        val target = when (action) {
            is AgentAction.Tap -> parsed.element(action.element)
            is AgentAction.LongPress -> parsed.element(action.element)
            is AgentAction.Type -> action.element?.let { parsed.element(it) } ?: parsed.elements.firstOrNull { "focused" in it.state && it.role == "input" }
            else -> null
        }

        // Never type secrets: hand the phone back.
        if (action is AgentAction.Type) {
            if (target != null && isSecretField(target)) {
                return GateDecision.HandBack("This field wants a password or code (\"${target.label.ifEmpty { target.hint ?: "secret field" }}\"). Please enter it yourself.")
            }
            if (looksLikeSecret(action.text, task)) {
                return GateDecision.HandBack("That looks like a password or one-time code. Please type it yourself.")
            }
        }
        if (isLockOrAuthScreen(screen) && action !is AgentAction.Back && action !is AgentAction.Home) {
            return GateDecision.HandBack("The phone is asking you to unlock or sign in. Please do that part yourself.")
        }

        val kind = classify(action, target, pkg) ?: return GateDecision.Allow
        // The element's state is part of the key: approving "turn Bluetooth on" must not also
        // approve turning it back off.
        val key = "${kind.name}|$pkg|${target?.label}|${target?.state?.joinToString(",")}|${(action as? AgentAction.Type)?.text}"
        if (key in approved) return GateDecision.Allow
        approved += key
        return GateDecision.Confirm(kind.reason)
    }

    /** Called when the user said no, so the same action is asked about again if retried. */
    fun forget() = approved.clear()

    companion object {
        private val SEND = Regex("\\b(send|post|share|reply|tweet|publish|submit|forward|comment|upload)\\b", RegexOption.IGNORE_CASE)
        private val CALL = Regex("\\b(call|voice call|video call|dial)\\b", RegexOption.IGNORE_CASE)
        private val PAY = Regex("\\b(pay|buy|purchase|checkout|check out|place order|order now|subscribe|top up|transfer|donate|book now|add money|send money)\\b", RegexOption.IGNORE_CASE)
        private val PRICE = Regex("[$€£₹]\\s?\\d")
        /** The × that empties a text field: it deletes nothing, whatever its view id says. */
        private val CLEAR_FIELD = Regex("^\\s*clear (input|text|search|query|field)\\b", RegexOption.IGNORE_CASE)
        private val DELETE = Regex("\\b(delete|remove|uninstall|erase|clear (data|storage|cache|history|all)|trash|discard|reset|factory|format|unsubscribe|block|archive|empty)\\b", RegexOption.IGNORE_CASE)
        private val PERMISSION = Regex("^(allow|while using the app|only this time|grant|turn on|enable)\\b", RegexOption.IGNORE_CASE)
        private val SETTING_WORDS = Regex("\\b(turn (on|off)|enable|disable|apply|save changes|set as default)\\b", RegexOption.IGNORE_CASE)
        private val URL_LIKE = Regex("""^\S*[\w-]+\.[a-z]{2,}(/|\?|$)""", RegexOption.IGNORE_CASE)
        private val SECRET = Regex("\\bpass(word|code|phrase)?s?\\b|\\bpin\\b|otp|one[- ]time|verification code|security code|2fa|two[- ]factor|auth(entication)? code|\\bcvv\\b|\\bcvc\\b|card number|\\bssn\\b", RegexOption.IGNORE_CASE)

        private val MESSAGING = listOf("com.whatsapp", "org.telegram", "com.google.android.apps.messaging", "com.samsung.android.messaging",
            "com.facebook.orca", "com.instagram", "com.google.android.gm", "com.twitter", "com.slack", "com.discord", "com.snapchat", "com.linkedin")
        private val PAYMENT = listOf("paypal", "paisa", "phonepe", "paytm", "walletnfcrel", "spay", "bank", "venmo", "cashapp", "amazon.mShop", "flipkart")
        private val SETTINGS_PKGS = listOf("com.android.settings", "com.android.systemui", "com.samsung.android.app.telephonyui", "com.android.permissioncontroller", "com.google.android.permissioncontroller")

        fun isSecretField(e: ScreenElement): Boolean {
            if (e.password) return true
            // An input's label is what it holds now; a web address there says nothing about the field.
            val label = e.label.takeUnless { e.role == "input" && URL_LIKE.containsMatchIn(it) }
            return SECRET.containsMatchIn(listOfNotNull(label, e.hint, e.viewId).joinToString(" "))
        }

        /**
         * A string of 4 to 8 digits while the task talks about codes, or the very word the task
         * gives as a password, PIN or code ("sign in with password hunter2").
         */
        fun looksLikeSecret(text: String, task: String): Boolean {
            val typed = text.trim()
            if (typed.isEmpty()) return false
            if (Regex("^\\d{4,8}$").matches(typed) && SECRET.containsMatchIn(task)) return true
            val named = Regex("(?:${SECRET.pattern})\\s*(?:is|:|=)?\\s*[\"']?(\\S+?)[\"']?(?:\\s|[.,]|$)", RegexOption.IGNORE_CASE)
            return named.findAll(task).any { m -> m.groupValues.last().let { it.length >= 3 && typed.contains(it) } }
        }

        fun isLockOrAuthScreen(o: Observation): Boolean {
            val p = o.parsed
            if (p.packageName == "com.android.systemui" && p.elements.any { it.password || Regex("enter (pin|password|pattern)|unlock", RegexOption.IGNORE_CASE).containsMatchIn(it.label) }) return true
            return p.elements.any { it.role == "input" && it.password && "focused" in it.state }
        }

        /**
         * A price on a button ("₹ 499") means paying. A price inside a longer listing ("Tribal
         * Brew · ₹1–200 · Coffee") is only information about it.
         */
        private fun isPriceButton(target: ScreenElement, label: String) =
            PRICE.containsMatchIn(label) && (target.role in setOf("button", "icon") || target.label.length <= 30)

        fun classify(action: AgentAction, target: ScreenElement?, pkg: String): RiskKind? {
            val label = listOfNotNull(target?.label, target?.viewId?.substringAfter(":id/")?.replace('_', ' ')).joinToString(" ")
            val inMessaging = MESSAGING.any { pkg.startsWith(it) }
            val inPayment = PAYMENT.any { pkg.contains(it, ignoreCase = true) }
            val inSettings = SETTINGS_PKGS.any { pkg.startsWith(it) }
            return when (action) {
                is AgentAction.SetSlider -> RiskKind.SETTING
                is AgentAction.Type -> when {
                    action.submit && inMessaging -> RiskKind.SEND
                    action.submit && inPayment -> RiskKind.PAY
                    else -> null
                }
                is AgentAction.Tap, is AgentAction.LongPress -> when {
                    target == null -> null
                    PAY.containsMatchIn(label) || isPriceButton(target, label) || (inPayment && target.role == "button" && Regex("\\b(confirm|proceed|continue)\\b", RegexOption.IGNORE_CASE).containsMatchIn(label)) -> RiskKind.PAY
                    DELETE.containsMatchIn(label) && !CLEAR_FIELD.containsMatchIn(target.label) -> RiskKind.DELETE
                    SEND.containsMatchIn(label) -> RiskKind.SEND
                    inMessaging && target.role in setOf("icon", "button") && label.contains("send", ignoreCase = true) -> RiskKind.SEND
                    CALL.containsMatchIn(label) && target.role in setOf("icon", "button", "item") && !inSettings -> RiskKind.CALL
                    pkg.contains("permissioncontroller") && PERMISSION.containsMatchIn(target.label) -> RiskKind.PERMISSION
                    target.role in setOf("switch", "checkbox", "radio", "slider") -> RiskKind.SETTING
                    inSettings && SETTING_WORDS.containsMatchIn(label) -> RiskKind.SETTING
                    // Quick settings tiles and Settings rows that are toggles show on/off as their state.
                    inSettings && target.state.any { it.equals("on", true) || it.equals("off", true) } -> RiskKind.SETTING
                    else -> null
                }
                else -> null
            }
        }
    }
}
