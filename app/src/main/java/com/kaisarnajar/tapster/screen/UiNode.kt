package com.kaisarnajar.tapster.screen

import kotlinx.serialization.Serializable

/** Screen rectangle in pixels. Plain Kotlin so the parser can be tested without Android. */
@Serializable
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isEmpty: Boolean get() = width <= 0 || height <= 0
    fun contains(other: Bounds) = other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom
    fun intersects(other: Bounds) = left < other.right && other.left < right && top < other.bottom && other.top < bottom
    override fun toString() = "[$left,$top][$right,$bottom]"
}

/** A slider's range and its current value. */
@Serializable
data class Range(val min: Float, val max: Float, val current: Float) {
    /** The value as 0–100. */
    val percent: Int get() = if (max > min) (((current - min) / (max - min)) * 100).toInt().coerceIn(0, 100) else 0
}

/**
 * One view on the screen, copied out of Android's accessibility tree.
 *
 * [key] identifies the live node it came from, so an action chosen from this copy can be done on
 * the real view.
 */
@Serializable
data class UiNode(
    val key: Int,
    val className: String = "",
    val text: String? = null,
    val contentDescription: String? = null,
    val hint: String? = null,
    val viewId: String? = null,
    val bounds: Bounds = Bounds(0, 0, 0, 0),
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val focused: Boolean = false,
    val enabled: Boolean = true,
    val visible: Boolean = true,
    val password: Boolean = false,
    val stateDescription: String? = null,
    val paneTitle: String? = null,
    /** A slider's range and value, when the view reports one. */
    val range: Range? = null,
    val children: List<UiNode> = emptyList()
) {
    val shortClass: String get() = className.substringAfterLast('.')

    /** The node and everything under it, depth first. */
    fun walk(): Sequence<UiNode> = sequence {
        yield(this@UiNode)
        children.forEach { yieldAll(it.walk()) }
    }
}

/** One window on the screen: the app in front, the notification shade, a dialog. */
@Serializable
data class UiWindow(
    val title: String?,
    val packageName: String?,
    val type: String,
    val root: UiNode
)

/** Everything Tapster saw on the screen at one moment. */
@Serializable
data class ScreenSnapshot(
    val packageName: String?,
    val windows: List<UiWindow>,
    val screenWidth: Int,
    val screenHeight: Int,
    val keyboardVisible: Boolean = false,
    val takenAtMillis: Long = 0L
) {
    fun allNodes(): Sequence<UiNode> = windows.asSequence().flatMap { it.root.walk() }
    fun node(key: Int): UiNode? = allNodes().firstOrNull { it.key == key }

    /**
     * The list a plain "scroll" should move: the innermost of the big scrollable views. Apps
     * often wrap their real list in a full-screen scroll container that accepts the scroll
     * action and then doesn't move (Samsung's Settings does), so the biggest one is the wrong pick.
     */
    fun mainScrollable(): UiNode? {
        val found = mutableListOf<Pair<UiNode, Int>>()
        fun visit(n: UiNode, depth: Int) {
            if (n.scrollable && n.visible) found += n to depth
            n.children.forEach { visit(it, depth + 1) }
        }
        windows.forEach { visit(it.root, 0) }
        if (found.isEmpty()) return null
        fun area(n: UiNode) = n.bounds.width.toLong() * n.bounds.height
        val biggest = found.maxOf { area(it.first) }
        return found.filter { area(it.first) * 5 >= biggest * 2 }.maxBy { it.second }.first
    }
}
