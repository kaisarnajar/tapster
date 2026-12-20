package com.kaisarnajar.tapster.a11y

/** Scroll direction as the user sees it: DOWN shows what's further down the list. */
enum class Direction { UP, DOWN, LEFT, RIGHT }

/** One concrete thing to do on the phone, already resolved to a view [key] where needed. */
sealed interface DeviceCommand {
    data class Tap(val key: Int) : DeviceCommand
    data class TapAt(val x: Int, val y: Int) : DeviceCommand
    data class LongPress(val key: Int) : DeviceCommand
    data class Type(val key: Int?, val text: String, val submit: Boolean) : DeviceCommand
    data class Scroll(val key: Int?, val direction: Direction) : DeviceCommand
    /** Moves a slider to [percent] of its range, 0–100. */
    data class SetSlider(val key: Int, val percent: Int) : DeviceCommand
    data class OpenApp(val name: String) : DeviceCommand
    data object Back : DeviceCommand
    data object Home : DeviceCommand
    data object Notifications : DeviceCommand
    data object QuickSettings : DeviceCommand
    data class Wait(val millis: Long) : DeviceCommand
}

/** What happened when a command ran. [message] goes back to the model next step. */
data class CommandResult(val ok: Boolean, val message: String)
