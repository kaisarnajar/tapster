package com.kaisarnajar.tapster.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Does [DeviceCommand]s on the phone. Prefers accessibility actions on the view itself
 * (exact, works when partly covered) and falls back to a touch gesture at the view's center.
 */
class ActionPerformer(private val service: AccessibilityService) {

    suspend fun perform(command: DeviceCommand, screen: CapturedScreen): CommandResult = when (command) {
        is DeviceCommand.Tap -> tap(command.key, screen)
        is DeviceCommand.TapAt -> gestureTap(command.x, command.y, 60).let { CommandResult(it, if (it) "Tapped (${command.x}, ${command.y})" else "Tap gesture was cancelled") }
        is DeviceCommand.LongPress -> longPress(command.key, screen)
        is DeviceCommand.Type -> type(command, screen)
        is DeviceCommand.Scroll -> scroll(command, screen)
        is DeviceCommand.SetSlider -> setSlider(command, screen)
        is DeviceCommand.OpenApp -> AppLauncher.launch(service, command.name)
        DeviceCommand.Back -> global(AccessibilityService.GLOBAL_ACTION_BACK, "Pressed Back")
        DeviceCommand.Home -> global(AccessibilityService.GLOBAL_ACTION_HOME, "Went to the home screen")
        DeviceCommand.Notifications -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "Opened the notification shade")
        DeviceCommand.QuickSettings -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "Opened quick settings")
        is DeviceCommand.Wait -> { delay(command.millis.coerceIn(0, 10_000)); CommandResult(true, "Waited ${command.millis} ms") }
    }

    private fun global(action: Int, message: String) =
        if (service.performGlobalAction(action)) CommandResult(true, message) else CommandResult(false, "Android refused: $message")

    private suspend fun tap(key: Int, screen: CapturedScreen): CommandResult {
        val node = screen.liveNode(key) ?: return CommandResult(false, "Element is gone from the screen")
        // Click the view or the nearest clickable parent (a row's text is often inside the clickable row).
        var target: AccessibilityNodeInfo? = node
        var hops = 0
        while (target != null && !target.isClickable && hops < 4) { target = target.parent; hops++ }
        if (target != null && target.isClickable && target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return CommandResult(true, "Tapped ${describe(node)}")
        }
        val r = bounds(node)
        if (r.isEmpty) return CommandResult(false, "Element has no size on screen")
        return if (gestureTap(r.centerX(), r.centerY(), 60)) CommandResult(true, "Tapped ${describe(node)} (by touch)")
        else CommandResult(false, "Tap on ${describe(node)} was cancelled")
    }

    private suspend fun setSlider(command: DeviceCommand.SetSlider, screen: CapturedScreen): CommandResult {
        val node = screen.liveNode(command.key) ?: return CommandResult(false, "Element is gone from the screen")
        val pct = command.percent.coerceIn(0, 100)
        val range = node.rangeInfo
        if (range != null && range.max > range.min) {
            val value = range.min + (range.max - range.min) * pct / 100f
            val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value) }
            if (node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)) {
                // Some sliders (Samsung's brightness) accept the action and ignore it: check it moved.
                delay(300)
                node.refresh()
                val now = node.rangeInfo?.current
                if (now != null && kotlin.math.abs(now - value) <= (range.max - range.min) * 0.03f) {
                    return CommandResult(true, "Set ${describe(node)} to $pct%")
                }
            }
        }
        // No progress action, or it didn't move: touch the track at that point.
        val r = bounds(node)
        if (r.isEmpty) return CommandResult(false, "Slider has no size on screen")
        val x = (r.left + 2 + (r.width() - 4) * pct / 100f).toInt()
        return if (gestureTap(x, r.centerY(), 60)) CommandResult(true, "Set ${describe(node)} to $pct% (by touch)")
        else CommandResult(false, "Touch on the slider was cancelled")
    }

    private suspend fun longPress(key: Int, screen: CapturedScreen): CommandResult {
        val node = screen.liveNode(key) ?: return CommandResult(false, "Element is gone from the screen")
        var target: AccessibilityNodeInfo? = node
        var hops = 0
        while (target != null && !target.isLongClickable && hops < 4) { target = target.parent; hops++ }
        if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
            return CommandResult(true, "Long-pressed ${describe(node)}")
        }
        val r = bounds(node)
        return if (gestureTap(r.centerX(), r.centerY(), 800)) CommandResult(true, "Long-pressed ${describe(node)} (by touch)")
        else CommandResult(false, "Long press was cancelled")
    }

    private suspend fun type(cmd: DeviceCommand.Type, screen: CapturedScreen): CommandResult {
        val given = cmd.key?.let { screen.liveNode(it) }
        var field = given?.let(::editableIn) ?: findFocusedEditable()
        if (field == null && given != null) {
            // A search row or bar that opens a real text field when tapped (Settings, Play Store).
            given.performAction(AccessibilityNodeInfo.ACTION_CLICK) || run {
                val r = bounds(given); gestureTap(r.centerX(), r.centerY(), 60)
            }
            repeat(10) { if (field == null) { delay(200); field = findFocusedEditable() ?: findAnyEditable() } }
        }
        val target = field ?: return CommandResult(false, "No text field to type into")
        return typeInto(target, cmd)
    }

    private fun findAnyEditable(): AccessibilityNodeInfo? = service.rootInActiveWindow?.let(::editableIn)

    private suspend fun typeInto(field: AccessibilityNodeInfo, cmd: DeviceCommand.Type): CommandResult {
        if (field.isPassword) return CommandResult(false, "Refused: that is a password field")
        if (!field.isFocused) {
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            delay(150)
        }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, cmd.text) }
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return CommandResult(false, "The field wouldn't take text")
        }
        if (cmd.submit) {
            delay(150)
            val entered = field.performAction(AccessibilityAction.ACTION_IME_ENTER.id)
            return CommandResult(true, "Typed \"${cmd.text}\"" + if (entered) " and pressed Enter" else " (Enter not supported here)")
        }
        return CommandResult(true, "Typed \"${cmd.text}\"")
    }

    private fun editableIn(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { c -> editableIn(c)?.let { return it } }
        return null
    }

    private fun findFocusedEditable(): AccessibilityNodeInfo? =
        service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    private suspend fun scroll(cmd: DeviceCommand.Scroll, screen: CapturedScreen): CommandResult {
        val given = cmd.key?.let { screen.liveNode(it) }
        val target = given?.let(::scrollableAround) ?: mainScrollable(screen)
        if (target != null) {
            val directional = when (cmd.direction) {
                Direction.DOWN -> AccessibilityAction.ACTION_SCROLL_DOWN
                Direction.UP -> AccessibilityAction.ACTION_SCROLL_UP
                Direction.LEFT -> AccessibilityAction.ACTION_SCROLL_LEFT
                Direction.RIGHT -> AccessibilityAction.ACTION_SCROLL_RIGHT
            }
            if (target.actionList.any { it.id == directional.id } && target.performAction(directional.id)) {
                return CommandResult(true, "Scrolled ${cmd.direction.name.lowercase()}")
            }
            val generic = if (cmd.direction == Direction.DOWN || cmd.direction == Direction.RIGHT)
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (target.performAction(generic)) return CommandResult(true, "Scrolled ${cmd.direction.name.lowercase()}")
        }
        // No scrollable view answered: swipe across its area, or the middle of the screen.
        val r = target?.let(::bounds) ?: Rect(0, 0, screen.snapshot.screenWidth, screen.snapshot.screenHeight)
        val cx = r.centerX().toFloat(); val cy = r.centerY().toFloat()
        val dy = r.height() * 0.3f; val dx = r.width() * 0.3f
        val (from, to) = when (cmd.direction) {
            Direction.DOWN -> (cx to cy + dy) to (cx to cy - dy)
            Direction.UP -> (cx to cy - dy) to (cx to cy + dy)
            Direction.LEFT -> (cx - dx to cy) to (cx + dx to cy)
            Direction.RIGHT -> (cx + dx to cy) to (cx - dx to cy)
        }
        return if (swipe(from, to)) CommandResult(true, "Swiped to scroll ${cmd.direction.name.lowercase()}")
        else CommandResult(false, "Scroll gesture was cancelled")
    }

    private fun scrollableAround(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var hops = 0
        while (n != null && hops < 8) { if (n.isScrollable) return n; n = n.parent; hops++ }
        return null
    }

    private fun mainScrollable(screen: CapturedScreen): AccessibilityNodeInfo? =
        screen.snapshot.mainScrollable()?.let { screen.liveNode(it.key) }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun describe(node: AccessibilityNodeInfo): String {
        val label = (node.text ?: node.contentDescription)?.toString()?.take(40)
        return if (label.isNullOrBlank()) node.className?.toString()?.substringAfterLast('.') ?: "element" else "\"$label\""
    }

    private suspend fun gestureTap(x: Int, y: Int, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return dispatch(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build())
    }

    private suspend fun swipe(from: Pair<Float, Float>, to: Pair<Float, Float>): Boolean {
        val path = Path().apply { moveTo(from.first, from.second); lineTo(to.first, to.second) }
        return dispatch(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 350)).build())
    }

    private suspend fun dispatch(gesture: GestureDescription): Boolean = suspendCancellableCoroutine { cont ->
        val ok = service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(g: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }
}
