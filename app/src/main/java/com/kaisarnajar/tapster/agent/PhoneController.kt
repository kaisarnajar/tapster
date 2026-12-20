package com.kaisarnajar.tapster.agent

import com.kaisarnajar.tapster.a11y.CommandResult
import com.kaisarnajar.tapster.a11y.DeviceCommand
import com.kaisarnajar.tapster.screen.ParsedScreen
import com.kaisarnajar.tapster.screen.ScreenSnapshot

/** One look at the phone. [handle] is the live screen the commands act on (opaque to the agent). */
class Observation(
    val snapshot: ScreenSnapshot,
    val parsed: ParsedScreen,
    val handle: Any? = null
)

/** What the agent needs from the phone. The real one wraps the accessibility service; tests fake it. */
interface PhoneController {
    /** Reads the screen once it has settled; null when the accessibility service is off. */
    suspend fun observe(): Observation?
    suspend fun execute(command: DeviceCommand, on: Observation): CommandResult
    /** A JPEG of the screen, or null when it can't be taken. */
    suspend fun screenshot(): ByteArray?
}
