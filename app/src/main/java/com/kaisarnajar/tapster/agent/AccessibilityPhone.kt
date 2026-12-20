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

    override suspend fun observe(): Observation? {
        bridge.awaitSettled()
        val captured = bridge.capture() ?: return null
        val pkg = captured.snapshot.packageName
        return Observation(captured.snapshot, parser.parse(captured.snapshot, pkg?.let(::appLabel)), captured)
    }

    override suspend fun execute(command: DeviceCommand, on: Observation): CommandResult {
        val screen = on.handle as? CapturedScreen ?: return CommandResult(false, "Screen is out of date")
        return bridge.perform(command, screen)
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

    private fun appLabel(pkg: String): String? = labels.getOrPut(pkg) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))).toString()
        }.getOrNull()
    }
}
