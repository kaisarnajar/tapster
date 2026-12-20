package com.kaisarnajar.tapster.screen

import kotlinx.serialization.Serializable

/** What the model can do with an element. */
enum class Ability { TAP, LONG_PRESS, TYPE, SCROLL, ADJUST }

/**
 * One numbered line the model sees, like `[4] switch "Do not disturb" (off)`.
 *
 * @param index the number shown to the model, from 1.
 * @param key the [UiNode.key] to act on.
 */
@Serializable
data class ScreenElement(
    val index: Int,
    val key: Int,
    val role: String,
    val label: String,
    val state: List<String>,
    val abilities: Set<Ability>,
    val bounds: Bounds,
    val password: Boolean = false,
    val hint: String? = null,
    val viewId: String? = null
) {
    fun line(): String = buildString {
        append('[').append(index).append("] ").append(role)
        if (label.isNotEmpty()) append(" \"").append(label).append('"')
        if (hint != null && hint != label) append(" hint=\"").append(hint).append('"')
        if (state.isNotEmpty()) append(" (").append(state.joinToString(", ")).append(')')
    }
}

/** The screen as the model sees it, plus what the agent needs to act and compare. */
data class ParsedScreen(
    val packageName: String?,
    /** The front app's name, like "Clock", when known. */
    val appLabel: String? = null,
    val elements: List<ScreenElement>,
    val text: String,
    /** Same value for screens that look the same to the model. */
    val fingerprint: String,
    /** The tree says too little about this screen; a screenshot would help. */
    val needsScreenshot: Boolean,
    val keyboardVisible: Boolean
) {
    fun element(index: Int): ScreenElement? = elements.firstOrNull { it.index == index }
    val labels: Set<String> get() = elements.map { it.role + ":" + it.label }.toSet()
}

/**
 * Shrinks the full UI tree to a short numbered list of what matters: things you can tap,
 * type into, switch or scroll, and the text on screen that says where you are.
 */
class ScreenParser(
    private val maxElements: Int = 70,
    private val maxLabel: Int = 80
) {

    /**
     * A switch whose only name is its state ("Off") belongs to the heading above it, as in
     * Samsung's Bluetooth panel: "Bluetooth" / switch "Off". The nearest plain text before it.
     */
    private fun headingBefore(ordered: List<Pending>, i: Int): String? =
        (i - 1 downTo maxOf(0, i - 4)).map { ordered[it] }
            .firstOrNull { it.abilities.isEmpty() && it.label.isNotBlank() && it.label.trim().lowercase() !in STATE_WORDS }
            ?.label

    fun parse(snapshot: ScreenSnapshot, appLabel: String? = null): ParsedScreen {
        val raw = mutableListOf<Pending>()
        for ((windowOrder, window) in snapshot.windows.withIndex()) {
            val consumed = HashSet<Int>()
            collect(window.root, windowOrder, consumed, raw)
        }
        // Interactive first when there's too much, but always shown in reading order.
        val kept = if (raw.size <= maxElements) raw else {
            val interactive = raw.filter { it.abilities.isNotEmpty() }
            val texts = raw.filter { it.abilities.isEmpty() }
            (interactive.take(maxElements) + texts.take((maxElements - interactive.size).coerceAtLeast(0)))
        }
        val ordered = kept.sortedWith(compareBy({ it.window }, { it.node.bounds.top / 8 }, { it.node.bounds.left }))
            .distinctBy { Triple(it.role, it.label, it.node.bounds) }
        val elements = ordered.mapIndexed { i, p ->
            ScreenElement(
                index = i + 1,
                key = p.node.key,
                role = p.role,
                label = when {
                    p.state.isNotEmpty() && p.label.trim().lowercase() in STATE_WORDS -> headingBefore(ordered, i) ?: p.label
                    p.role == "slider" && p.label.none { it.isLetter() } -> headingBefore(ordered, i) ?: p.label
                    else -> p.label
                },
                state = p.state,
                abilities = p.abilities,
                bounds = p.node.bounds,
                password = p.node.password,
                hint = p.node.hint?.take(maxLabel)?.takeIf { it.isNotBlank() },
                viewId = p.node.viewId
            )
        }
        val text = buildString {
            append("App: ").append(appLabel?.let { "$it (${snapshot.packageName})" } ?: snapshot.packageName ?: "unknown")
            snapshot.windows.filter { it.packageName != snapshot.packageName }.mapNotNull { it.title }
                .filter { it.isNotBlank() }.distinct().takeIf { it.isNotEmpty() }?.let {
                append("\nAlso on screen: ").append(it.joinToString(", "))
            }
            if (snapshot.keyboardVisible) append("\nKeyboard: open")
            append('\n')
            if (elements.isEmpty()) append("(no readable elements)")
            elements.forEach { append('\n').append(it.line()) }
        }
        val fingerprint = (snapshot.packageName.orEmpty() + "|" + elements.joinToString("|") { it.role + it.label + it.state }).hashCode().toString(16)
        return ParsedScreen(
            packageName = snapshot.packageName,
            appLabel = appLabel,
            elements = elements,
            text = text,
            fingerprint = fingerprint,
            needsScreenshot = needsScreenshot(snapshot, elements),
            keyboardVisible = snapshot.keyboardVisible
        )
    }

    private class Pending(
        val node: UiNode,
        val window: Int,
        val role: String,
        val label: String,
        val state: List<String>,
        val abilities: Set<Ability>
    )

    /**
     * @param rowText the words of the row this node sits in, so an unnamed switch can be called
     *   after its row ("Do not disturb") instead of its view id.
     */
    private fun collect(node: UiNode, window: Int, consumed: MutableSet<Int>, out: MutableList<Pending>, rowText: String = "") {
        if (!node.visible && node.children.none { it.visible }) return
        val abilities = abilitiesOf(node)
        // A radio or switch folded into its row (below) isn't listed on its own.
        val folded = node.checkable && !node.clickable && node.key in consumed
        if (node.visible && abilities.isNotEmpty() && !node.bounds.isEmpty && !folded) {
            // "Button" or "Image" as a whole name says nothing (Samsung Gallery's photos are all "Button").
            val own = ownLabel(node).takeUnless { it.trim().lowercase() in ROLE_WORDS }.orEmpty()
            val label = when {
                own.isNotEmpty() -> own
                Ability.SCROLL in abilities && Ability.TAP !in abilities -> ""
                else -> innerText(node, consumed)
            }.ifEmpty { if (node.checkable) rowText.substringBefore(" · ") else "" }
                .ifEmpty { if (looksLikePhoto(node)) "photo" else "" }
                .ifEmpty { idLabel(node.viewId) }
            if (own.isNotEmpty() && Ability.SCROLL !in abilities) markInner(node, consumed)
            val scrollOnly = abilities == setOf(Ability.SCROLL)
            // Unnamed scroll containers are noise: "scroll down" with no element finds the main list.
            val keep = if (scrollOnly) label.isNotEmpty() && !label.startsWith("id:")
                else label.isNotEmpty() || Ability.TYPE in abilities || Ability.ADJUST in abilities || node.checkable
            // A clickable row whose only control is a radio or switch that can't be tapped by
            // itself ("Dark" over its radio button): one element, carrying the control's state.
            val control = if (node.clickable && !node.checkable) foldableControl(node) else null
            if (control != null) consumed += control.key
            val role = if (control != null) roleOf(control, abilitiesOf(control)) else roleOf(node, abilities)
            val state = if (control != null) stateOf(control) else stateOf(node)
            if (keep) out += Pending(node, window, role, label.take(maxLabel), state, abilities)
        } else if (node.visible && node.key !in consumed && node.children.isEmpty()) {
            val t = ownLabel(node)
            if (t.isNotEmpty() && !node.bounds.isEmpty) out += Pending(node, window, "text", t.take(maxLabel), emptyList(), emptySet())
        } else if (node.visible && node.key !in consumed && node.children.isNotEmpty()) {
            // A container with its own words (a heading made of a layout, say).
            val t = node.text?.trim().orEmpty()
            if (t.isNotEmpty()) out += Pending(node, window, "text", t.take(maxLabel), emptyList(), emptySet())
        }
        val words = node.children.filter { !(it.clickable || it.editable || it.checkable) }
            .flatMap { c -> c.walk().filter { !(it.clickable || it.editable || it.checkable) }.map(::ownLabel).filter { it.isNotEmpty() }.toList() }
            .joinToString(" · ")
        node.children.forEach { collect(it, window, consumed, out, words.ifEmpty { rowText }) }
    }

    /** The single checkable, not separately clickable view inside [row], if there's exactly one. */
    private fun foldableControl(row: UiNode): UiNode? {
        val found = mutableListOf<UiNode>()
        fun visit(c: UiNode) {
            if (c !== row && (c.clickable || c.editable)) return
            if (c !== row && c.checkable) found += c
            c.children.forEach(::visit)
        }
        visit(row)
        return found.singleOrNull()?.takeIf { !it.clickable }
    }

    private fun abilitiesOf(n: UiNode): Set<Ability> = buildSet {
        if (!n.enabled && !n.scrollable) return@buildSet
        if (n.clickable || n.checkable) add(Ability.TAP)
        if (n.longClickable) add(Ability.LONG_PRESS)
        if (n.editable) add(Ability.TYPE)
        if (n.scrollable && !isSlider(n)) add(Ability.SCROLL)
        if (isSlider(n)) add(Ability.ADJUST)
    }

    /** A tappable picture: an image view itself, or a cell with a thumbnail inside. */
    private fun looksLikePhoto(n: UiNode): Boolean =
        n.shortClass.lowercase().let { it == "image" || it == "imageview" } ||
            n.walk().any { it.viewId?.contains("thumbnail", ignoreCase = true) == true }

    private fun isSlider(n: UiNode) = n.range != null || n.shortClass.lowercase().let { it.contains("seekbar") || it.contains("slider") }

    private fun ownLabel(n: UiNode): String =
        listOfNotNull(n.text, n.contentDescription).map { clean(it) }.filter { it.isNotEmpty() }.distinct().joinToString(" · ")

    /** The words inside a clickable row, which usually name what the row does. */
    private fun innerText(n: UiNode, consumed: MutableSet<Int>): String {
        val parts = mutableListOf<String>()
        fun visit(c: UiNode) {
            if (c !== n && (c.clickable || c.editable || c.checkable)) return
            if (c !== n) {
                val t = ownLabel(c)
                if (t.isNotEmpty()) { parts += t; consumed += c.key }
            }
            c.children.forEach(::visit)
        }
        visit(n)
        return parts.distinct().joinToString(" · ")
    }

    private fun markInner(n: UiNode, consumed: MutableSet<Int>) {
        n.children.forEach { c ->
            if (!(c.clickable || c.editable || c.checkable)) {
                if (ownLabel(c).isNotEmpty() && ownLabel(n).contains(ownLabel(c))) consumed += c.key
                markInner(c, consumed)
            }
        }
    }

    private fun roleOf(n: UiNode, abilities: Set<Ability>): String {
        val c = n.shortClass.lowercase()
        return when {
            n.editable -> "input"
            c.contains("switch") || c.contains("toggle") -> "switch"
            c.contains("checkbox") -> "checkbox"
            c.contains("radio") -> "radio"
            n.checkable -> "switch"
            c.contains("seekbar") || c.contains("slider") -> "slider"
            c.contains("tab") -> "tab"
            c == "image" -> "image"
            c.contains("imagebutton") || c.contains("imageview") -> if (Ability.TAP in abilities) "icon" else "image"
            c.contains("button") -> "button"
            Ability.SCROLL in abilities && Ability.TAP !in abilities -> "list"
            else -> "item"
        }
    }

    private fun stateOf(n: UiNode): List<String> = buildList {
        n.range?.let { add("${it.percent}%") }
        if (n.checkable) add(if (n.checked) "on" else "off")
        else n.stateDescription?.let { clean(it) }?.takeIf { it.isNotEmpty() && it.length < 30 }?.let(::add)
        if (n.selected) add("selected")
        if (n.focused && n.editable) add("focused")
        if (!n.enabled) add("disabled")
        if (n.password) add("password")
        if (n.scrollable) add("scrollable")
    }

    private fun idLabel(viewId: String?): String =
        viewId?.substringAfter(":id/")?.replace('_', ' ')?.takeIf { it.isNotBlank() && it.length < 40 }?.let { "id:$it" } ?: ""

    private fun clean(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private fun needsScreenshot(snapshot: ScreenSnapshot, elements: List<ScreenElement>): Boolean {
        val labelled = elements.count { it.abilities.isNotEmpty() && it.label.isNotEmpty() && !it.label.startsWith("id:") }
        if (labelled < 3) return true
        val area = snapshot.screenWidth.toLong() * snapshot.screenHeight
        return snapshot.allNodes().any { n ->
            n.visible && n.children.isEmpty() && n.text.isNullOrBlank() && n.contentDescription.isNullOrBlank() &&
                listOf("WebView", "SurfaceView", "TextureView", "GLSurfaceView").any { n.className.endsWith(it) } &&
                n.bounds.width.toLong() * n.bounds.height > area * 4 / 10
        }
    }
}

private val STATE_WORDS = setOf("on", "off")
private val ROLE_WORDS = setOf("button", "image", "icon", "item")
