package com.kaisarnajar.tapster.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.kaisarnajar.tapster.screen.Bounds
import com.kaisarnajar.tapster.screen.Range
import com.kaisarnajar.tapster.screen.ScreenSnapshot
import com.kaisarnajar.tapster.screen.UiNode
import com.kaisarnajar.tapster.screen.UiWindow

/** A snapshot plus the live nodes it was copied from, so actions can be done on real views. */
class CapturedScreen(
    val snapshot: ScreenSnapshot,
    internal val liveNodes: Map<Int, AccessibilityNodeInfo>
) {
    fun liveNode(key: Int): AccessibilityNodeInfo? = liveNodes[key]
}

/** Copies Android's accessibility tree into plain [UiNode]s. */
object TreeCapture {

    private const val MAX_NODES = 1500
    private const val MAX_DEPTH = 60
    private const val MAX_TEXT = 300

    fun capture(service: AccessibilityService, ownPackage: String): CapturedScreen {
        val live = HashMap<Int, AccessibilityNodeInfo>()
        var nextKey = 1
        val metrics = service.resources.displayMetrics
        val screen = Bounds(0, 0, metrics.widthPixels, metrics.heightPixels)

        fun copy(info: AccessibilityNodeInfo, depth: Int): UiNode? {
            if (live.size >= MAX_NODES || depth > MAX_DEPTH) return null
            val rect = Rect().also(info::getBoundsInScreen)
            val key = nextKey++
            live[key] = info
            val children = buildList {
                for (i in 0 until info.childCount) {
                    val child = runCatching { info.getChild(i) }.getOrNull() ?: continue
                    copy(child, depth + 1)?.let(::add)
                }
            }
            return UiNode(
                key = key,
                className = info.className?.toString().orEmpty(),
                text = info.text?.toString()?.take(MAX_TEXT),
                contentDescription = info.contentDescription?.toString()?.take(MAX_TEXT),
                hint = info.hintText?.toString(),
                viewId = info.viewIdResourceName,
                bounds = Bounds(rect.left, rect.top, rect.right, rect.bottom),
                clickable = info.isClickable,
                longClickable = info.isLongClickable,
                editable = info.isEditable,
                scrollable = info.isScrollable,
                checkable = info.isCheckable,
                checked = info.isChecked,
                selected = info.isSelected,
                focused = info.isFocused,
                enabled = info.isEnabled,
                visible = info.isVisibleToUser && Bounds(rect.left, rect.top, rect.right, rect.bottom).intersects(screen),
                password = info.isPassword,
                stateDescription = if (Build.VERSION.SDK_INT >= 30) info.stateDescription?.toString() else null,
                paneTitle = info.paneTitle?.toString(),
                range = info.rangeInfo?.let { Range(it.min, it.max, it.current) },
                children = children
            )
        }

        val windows = mutableListOf<UiWindow>()
        var keyboard = false
        // Top-most window first, the way the user sees them.
        val all = runCatching { service.windows }.getOrNull().orEmpty().sortedByDescending { it.layer }
        for (w in all) {
            when (w.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> { keyboard = true; continue }
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> continue
            }
            val root = w.root ?: continue
            val pkg = root.packageName?.toString()
            if (pkg == ownPackage && w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            // Status and navigation bars add noise and nothing to act on.
            if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && isBar(w, screen)) continue
            val node = copy(root, 0) ?: continue
            windows += UiWindow(w.title?.toString(), pkg, typeName(w.type), node)
        }
        if (windows.isEmpty()) {
            service.rootInActiveWindow?.let { root ->
                copy(root, 0)?.let { windows += UiWindow(null, root.packageName?.toString(), "APPLICATION", it) }
            }
        }
        val front = windows.firstOrNull { it.type == "APPLICATION" }?.packageName ?: windows.firstOrNull()?.packageName
        return CapturedScreen(
            ScreenSnapshot(
                packageName = front,
                windows = windows,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
                keyboardVisible = keyboard,
                takenAtMillis = System.currentTimeMillis()
            ),
            live
        )
    }

    /** Status and navigation bars, and slim handles like Samsung's edge panel. */
    private fun isBar(w: AccessibilityWindowInfo, screen: Bounds): Boolean {
        val r = Rect().also(w::getBoundsInScreen)
        val area = r.width().toLong() * r.height()
        return r.height() < screen.height / 8 || r.width() < screen.width / 6 || area < screen.width.toLong() * screen.height / 20
    }

    private fun typeName(type: Int) = when (type) {
        AccessibilityWindowInfo.TYPE_APPLICATION -> "APPLICATION"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "SYSTEM"
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> "DIVIDER"
        else -> "OTHER"
    }
}
