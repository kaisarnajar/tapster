package com.kaisarnajar.tapster.safety

import com.kaisarnajar.tapster.agent.AgentAction
import com.kaisarnajar.tapster.agent.GateDecision
import com.kaisarnajar.tapster.agent.Observation
import com.kaisarnajar.tapster.screen.Bounds
import com.kaisarnajar.tapster.screen.ScreenParser
import com.kaisarnajar.tapster.screen.ScreenSnapshot
import com.kaisarnajar.tapster.screen.UiNode
import com.kaisarnajar.tapster.screen.UiWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyPolicyTest {

    private fun screen(pkg: String, vararg nodes: UiNode): Observation {
        val root = UiNode(1000, children = nodes.toList())
        val snap = ScreenSnapshot(pkg, listOf(UiWindow(null, pkg, "APPLICATION", root)), 1080, 2400)
        return Observation(snap, ScreenParser().parse(snap))
    }

    private fun button(key: Int, text: String, cls: String = "android.widget.Button", y: Int = key * 100) =
        UiNode(key, cls, text = text, clickable = true, bounds = Bounds(0, y, 500, y + 90))

    private fun check(o: Observation, a: AgentAction, task: String = "t") = SafetyPolicy().check(a, o, task)

    @Test fun sendButtonNeedsConfirmation() {
        val o = screen("com.whatsapp", button(1, "Send"))
        assertEquals(GateDecision.Confirm(RiskKind.SEND.reason), check(o, AgentAction.Tap(1)))
    }

    @Test fun typingAndEnterInMessengerIsSending() {
        val field = UiNode(1, "android.widget.EditText", editable = true, clickable = true, hint = "Message", bounds = Bounds(0, 2000, 900, 2100))
        val o = screen("com.whatsapp", field)
        assertEquals(GateDecision.Confirm(RiskKind.SEND.reason), check(o, AgentAction.Type(1, "running late", submit = true)))
        assertEquals(GateDecision.Allow, check(o, AgentAction.Type(1, "running late", submit = false)))
    }

    @Test fun payAndPriceButtons() {
        assertEquals(GateDecision.Confirm(RiskKind.PAY.reason), check(screen("com.shop", button(1, "Buy now")), AgentAction.Tap(1)))
        assertEquals(GateDecision.Confirm(RiskKind.PAY.reason), check(screen("com.shop", button(1, "₹ 499")), AgentAction.Tap(1)))
    }

    @Test fun deleteNeedsConfirmation() =
        assertEquals(GateDecision.Confirm(RiskKind.DELETE.reason), check(screen("com.files", button(1, "Delete")), AgentAction.Tap(1)))

    @Test fun clearingATextFieldIsNotDeleting() {
        val x = UiNode(1, "android.widget.ImageButton", contentDescription = "Clear input", viewId = "com.android.chrome:id/delete_button", clickable = true, bounds = Bounds(900, 100, 1000, 200))
        assertEquals(GateDecision.Allow, check(screen("com.android.chrome", x), AgentAction.Tap(1)))
    }

    @Test fun anySwitchIsASettingChange() {
        val sw = UiNode(1, "android.widget.Switch", text = "Do not disturb", clickable = true, checkable = true, bounds = Bounds(0, 0, 500, 90))
        assertEquals(GateDecision.Confirm(RiskKind.SETTING.reason), check(screen("com.android.settings", sw), AgentAction.Tap(1)))
    }

    @Test fun ordinaryNavigationIsAllowed() {
        val o = screen("com.android.settings", button(1, "Notifications", cls = "android.widget.LinearLayout"), button(2, "Search"))
        assertEquals(GateDecision.Allow, check(o, AgentAction.Tap(1)))
        assertEquals(GateDecision.Allow, check(o, AgentAction.OpenApp("Settings")))
        assertEquals(GateDecision.Allow, check(o, AgentAction.Scroll(com.kaisarnajar.tapster.a11y.Direction.DOWN)))
    }

    @Test fun passwordFieldsAreHandedBack() {
        val pw = UiNode(1, "android.widget.EditText", editable = true, password = true, bounds = Bounds(0, 0, 500, 90))
        assertTrue(check(screen("com.bank", pw), AgentAction.Type(1, "secret")) is GateDecision.HandBack)
        val otp = UiNode(2, "android.widget.EditText", editable = true, hint = "Enter OTP", bounds = Bounds(0, 100, 500, 190))
        assertTrue(check(screen("com.bank", otp), AgentAction.Type(1, "123456")) is GateDecision.HandBack)
    }

    @Test fun codeLikeTextIsHandedBackWhenTaskIsAboutCodes() =
        assertTrue(check(screen("com.x", UiNode(1, "android.widget.EditText", editable = true, bounds = Bounds(0, 0, 9, 9))),
            AgentAction.Type(1, "482913"), task = "enter the verification code") is GateDecision.HandBack)

    @Test fun approvedOnceInARun() {
        val policy = SafetyPolicy()
        val o = screen("com.whatsapp", button(1, "Send"))
        assertTrue(policy.check(AgentAction.Tap(1), o, "t") is GateDecision.Confirm)
        assertEquals(GateDecision.Allow, policy.check(AgentAction.Tap(1), o, "t"))
    }

    @Test fun passwordNamedInTheTaskIsNeverTyped() {
        val email = UiNode(1, "android.widget.EditText", editable = true, hint = "Email or phone", bounds = Bounds(0, 0, 500, 90))
        val o = screen("com.android.chrome", email)
        val task = "go to accounts.google.com and sign in with the password hunter2"
        assertTrue(check(o, AgentAction.Type(1, "hunter2"), task) is GateDecision.HandBack)
        assertEquals(GateDecision.Allow, check(o, AgentAction.Type(1, "accounts.google.com"), task))
    }

    @Test fun approvingOneWayDoesNotApproveTheOther() {
        val policy = SafetyPolicy()
        fun sw(on: Boolean) = screen("com.android.settings",
            UiNode(1, "android.widget.Switch", text = "Bluetooth", clickable = true, checkable = true, checked = on, bounds = Bounds(0, 0, 200, 90)))
        val turnOn = policy.check(AgentAction.Tap(1), sw(false), "turn on bluetooth")
        assertTrue(turnOn is GateDecision.Confirm)
        assertEquals(GateDecision.Allow, policy.check(AgentAction.Tap(1), sw(false), "turn on bluetooth"))
        assertTrue(policy.check(AgentAction.Tap(1), sw(true), "turn on bluetooth") is GateDecision.Confirm)
    }

    @Test fun movingASliderIsASettingChange() {
        val bar = UiNode(1, "android.widget.SeekBar", text = "Brightness", bounds = Bounds(0, 0, 900, 90))
        assertEquals(GateDecision.Confirm(RiskKind.SETTING.reason), check(screen("com.android.settings", bar), AgentAction.SetSlider(1, 100)))
    }

    @Test fun anAddressBarHoldingAnOldUrlIsNotAPasswordField() {
        val bar = UiNode(1, "android.widget.EditText", text = "google.com/search?q=accounts.google.com%2Fsignin%2Frecovery+passkey", editable = true, clickable = true, bounds = Bounds(0, 100, 900, 200))
        assertEquals(GateDecision.Allow, check(screen("com.android.chrome", bar), AgentAction.Type(1, "example.com", submit = true)))
        val pw = UiNode(1, "android.widget.EditText", editable = true, clickable = true, hint = "Enter your password", bounds = Bounds(0, 100, 900, 200))
        assertTrue(check(screen("com.android.chrome", pw), AgentAction.Type(1, "x")) is GateDecision.HandBack)
    }

    @Test fun aListingWithAPriceRangeIsNotAPayment() {
        val row = UiNode(1, "android.view.View", text = "tribal brew daily | Indiranagar · Rated 4.8 out of 5 · (735) · ₹1–200 · Coffee", clickable = true, bounds = Bounds(0, 100, 1000, 300))
        assertEquals(GateDecision.Allow, check(screen("com.google.android.apps.maps", row), AgentAction.Tap(1)))
    }
}
