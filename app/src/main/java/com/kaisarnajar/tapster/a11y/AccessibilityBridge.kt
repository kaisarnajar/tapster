package com.kaisarnajar.tapster.a11y

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one way the rest of the app talks to [TapsterAccessibilityService]: whether it is on,
 * when the screen last changed, and (in later layers) reading the screen and acting on it.
 */
@Singleton
class AccessibilityBridge @Inject constructor() {

    @Volatile var service: TapsterAccessibilityService? = null
        private set

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    /** Uptime of the last window change Android told us about. */
    @Volatile var lastEventAt: Long = 0L
        private set

    /** Package of the app in front, as of the last window-state event. */
    @Volatile var foregroundPackage: String? = null
        private set

    fun attach(s: TapsterAccessibilityService) {
        service = s
        _connected.value = true
    }

    fun detach(s: TapsterAccessibilityService) {
        if (service === s) {
            service = null
            _connected.value = false
        }
    }

    fun onEvent(type: Int, packageName: String?) {
        lastEventAt = SystemClock.uptimeMillis()
        if (type == android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && packageName != null) {
            foregroundPackage = packageName
        }
    }

    /** Reads the screen now, or null when the service is off. */
    fun capture(): CapturedScreen? = service?.let { TreeCapture.capture(it, it.packageName) }

    /** Does [command] on [screen]'s live views. */
    suspend fun perform(command: DeviceCommand, screen: CapturedScreen): CommandResult {
        val s = service ?: return CommandResult(false, "Accessibility service is off")
        // Touch gestures could land on the overlay; tuck it away while one might be sent.
        val mayTouch = command is DeviceCommand.Tap || command is DeviceCommand.TapAt ||
            command is DeviceCommand.LongPress || command is DeviceCommand.Scroll
        val hider = overlayHider
        if (mayTouch) hider?.invoke(true)
        return try {
            ActionPerformer(s).perform(command, screen)
        } finally {
            if (mayTouch) hider?.invoke(false)
        }
    }

    /** Set by the overlay: hide (true) or show (false) it. */
    @Volatile var overlayHider: (suspend (Boolean) -> Unit)? = null

    /**
     * Waits until the screen has been quiet for [quietMs] (animations done, list loaded), or
     * [maxMs] at most. Returns how long it waited.
     */
    suspend fun awaitSettled(quietMs: Long = 400, maxMs: Long = 3000): Long {
        val start = SystemClock.uptimeMillis()
        while (true) {
            val now = SystemClock.uptimeMillis()
            if (now - lastEventAt >= quietMs || now - start >= maxMs) return now - start
            delay(50)
        }
    }
}
