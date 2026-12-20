package com.kaisarnajar.tapster.agent

import android.content.Context
import android.content.pm.PackageManager
import com.kaisarnajar.tapster.a11y.AccessibilityBridge
import com.kaisarnajar.tapster.a11y.CapturedScreen
import com.kaisarnajar.tapster.a11y.CommandResult
import com.kaisarnajar.tapster.a11y.DeviceCommand
import com.kaisarnajar.tapster.a11y.Screenshots
import com.kaisarnajar.tapster.screen.ScreenParser

/** The real phone: reads and acts through Tapster's accessibility service. */
class AccessibilityPhone(
    private val context: Context,
    private val bridge: AccessibilityBridge,
    private val parser: ScreenParser = ScreenParser(),
    /** Hides the overlay while a screenshot is taken, so the model sees the app only. */
    private val hideOverlay: suspend (Boolean) -> Unit = {}
) : PhoneController {

    private val labels = HashMap<String, String?>()

    /** Uptime of the last action, so the next look waits for the screen to react. */
    private var actedAt = 0L

    override suspend fun observe(): Observation? {
        // Give the app a moment to start reacting, then wait for its events to go quiet.
        val sinceAction = android.os.SystemClock.uptimeMillis() - actedAt
        if (sinceAction < MIN_REACT_MS) kotlinx.coroutines.delay(MIN_REACT_MS - sinceAction)
        bridge.awaitSettled()
        var obs = read() ?: return null
        // Mid-transition the tree can be empty; look again a few times before believing it.
        var tries = 0
        while (obs.parsed.elements.isEmpty() && tries < 3) {
            kotlinx.coroutines.delay(700)
            bridge.awaitSettled()
            obs = read() ?: return null
            tries++
        }
        return obs
    }

    private fun read(): Observation? {
        var captured = bridge.capture() ?: return null
        // Some windows (Android's permission prompts) hide their views from accessibility
        // services. Name the app in front anyway, so the agent knows what it can't see.
        if (captured.snapshot.packageName == null && bridge.foregroundPackage != null) {
            captured = CapturedScreen(captured.snapshot.copy(packageName = bridge.foregroundPackage), captured.liveNodes)
        }
        val pkg = captured.snapshot.packageName
        return Observation(captured.snapshot, parser.parse(captured.snapshot, pkg?.let(::appLabel)), captured)
    }

    override suspend fun execute(command: DeviceCommand, on: Observation): CommandResult {
        val screen = on.handle as? CapturedScreen ?: return CommandResult(false, "Screen is out of date")
        return bridge.perform(command, screen).also { actedAt = android.os.SystemClock.uptimeMillis() }
    }

    override suspend fun screenshot(): ByteArray? {
        val service = bridge.service ?: return null
        hideOverlay(true)
        return try {
            Screenshots.take(service)
        } finally {
            hideOverlay(false)
        }
    }

    private companion object {
        const val MIN_REACT_MS = 500L
    }

    private fun appLabel(pkg: String): String? = labels.getOrPut(pkg) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrNull()
    }
}
