package com.kaisarnajar.tapster.a11y

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.kaisarnajar.tapster.agent.AgentRunner
import com.kaisarnajar.tapster.overlay.OverlayController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * The phone side of Tapster: Android binds this service once you switch it on in
 * Settings > Accessibility. It does nothing by itself; [AccessibilityBridge] uses it to read the
 * screen and act while a task runs.
 */
@AndroidEntryPoint
class TapsterAccessibilityService : AccessibilityService() {

    @Inject lateinit var bridge: AccessibilityBridge
    @Inject lateinit var runner: AgentRunner

    private var overlay: OverlayController? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        bridge.attach(this)
        overlay = OverlayController(this, runner, bridge).also { it.start() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        bridge.onEvent(event.eventType, event.packageName?.toString())
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        overlay?.stop(); overlay = null
        runner.stop()
        bridge.detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        overlay?.stop(); overlay = null
        bridge.detach(this)
        super.onDestroy()
    }
}
