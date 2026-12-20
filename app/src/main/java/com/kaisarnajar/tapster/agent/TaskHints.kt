package com.kaisarnajar.tapster.agent

import com.kaisarnajar.tapster.screen.Ability
import com.kaisarnajar.tapster.screen.ParsedScreen
import com.kaisarnajar.tapster.screen.ScreenElement

/**
 * Small, task-aware nudges for "turn X on/off" tasks. A small model reads a note about the
 * current step far more reliably than a rule in the system prompt.
 */
object TaskHints {

    private val toggle = Regex("""\b(?:turn|switch|set)\s+(on|off)\s+(?:the\s+)?(.+)|\b(?:turn|switch)\s+(?:the\s+)?(.+?)\s+(on|off)\b""", RegexOption.IGNORE_CASE)

    /** Other names the same switch goes by. */
    private val aliases = listOf(
        setOf("flashlight", "torch"),
        setOf("do not disturb", "dnd"),
        setOf("auto rotate", "rotation", "screen rotation"),
        setOf("dark mode", "dark theme", "night mode"),
        setOf("wi fi", "wifi"),
        setOf("bluetooth"),
        setOf("mobile data"),
        setOf("location"),
    )

    /** What a toggle task wants: the switch's names and the state, or null if it's not one. */
    fun goal(task: String): Pair<Set<String>, String>? {
        val m = toggle.find(task) ?: return null
        val state = (m.groups[1] ?: m.groups[4])?.value?.lowercase() ?: return null
        val what = norm((m.groups[2] ?: m.groups[3])?.value ?: return null).removeSuffix(" mode").trim()
        val names = aliases.firstOrNull { set -> set.any { what.contains(it) || it.contains(what) } } ?: setOf(what)
        return names to state
    }

    /** A note for the first step: these switches are all in quick settings. */
    fun start(task: String): String? {
        val (names, _) = goal(task) ?: return null
        if (aliases.none { it == names }) return null
        return "This switch is in quick settings: your first action should be quick_settings."
    }

    /** A note when the screen already shows the switch the task names in the state it asks for. */
    fun reached(task: String, screen: ParsedScreen): String? {
        val (names, state) = goal(task) ?: return null
        val hit = screen.elements.firstOrNull { e ->
            state in e.state && names.any { n -> norm(e.label).contains(n) }
        } ?: return null
        return "[${hit.index}] ${hit.role} \"${hit.label}\" shows ($state): the task is complete. Reply done."
    }

    /**
     * A note when quick settings closed after the switch was tapped (a dialog's "Turn on" closes
     * the panel), so the switch is out of sight: look again instead of hunting through Settings.
     */
    fun recheck(task: String, screen: ParsedScreen, tappedInQuickSettings: Boolean): String? {
        if (!tappedInQuickSettings || screen.packageName == SYSTEM_UI) return null
        val (names, state) = goal(task) ?: return null
        if (aliases.none { it == names }) return null
        return "Quick settings closed. Open quick_settings again to check the switch shows ($state); if it does, reply done."
    }

    const val SYSTEM_UI = "com.android.systemui"

    private val page = Regex("""(?:\bopen|\bshow(?: me)?|\bgo to)\s+(?:the\s+)?(.+?)(?:\s+in\s+[\w ]+)?\s*$""", RegexOption.IGNORE_CASE)

    /** The page an "open / show me / go to X" task wants, by its title; null for other tasks. */
    fun pageGoal(task: String): String? {
        val last = task.split(Regex("""\s+(?:and|then)\s+""", RegexOption.IGNORE_CASE)).last()
        val m = page.find(last) ?: return null
        if (m.groupValues[1].contains('.')) return null  // a web address, not a page title
        var what = norm(m.groupValues[1])
        while (true) what = PAGE_WORDS.firstOrNull { what.endsWith(" $it") }?.let { what.removeSuffix(" $it") } ?: break
        if (what.isEmpty() || what.endsWith(" app")) return null
        return what
    }

    /** A note when the title at the top of the screen is the page the task asks for. */
    fun pageReached(task: String, screen: ParsedScreen): String? {
        val want = pageGoal(task) ?: return null
        val title = screen.elements.firstOrNull { e ->
            e.bounds.top < TITLE_AREA && Ability.TYPE !in e.abilities && norm(e.label) == want
        } ?: return null
        return "The screen's title is \"${title.label}\": this looks like the page the task asks for. If it is, reply done."
    }

    private val PAGE_WORDS = listOf("page", "settings", "screen", "tab", "section")

    /** Titles sit in the top part of the screen, above any list. */
    private const val TITLE_AREA = 450

    /** The browser's address bar on this screen, if there is one. */
    fun addressBar(screen: ParsedScreen): ScreenElement? = screen.elements.firstOrNull { e ->
        e.role == "input" && (e.hint?.contains("url", ignoreCase = true) == true || e.viewId?.contains("url_bar") == true)
    }

    private val address = Regex("""\b((?:[\w-]+\.)+[a-z]{2,})(/\S*)?""", RegexOption.IGNORE_CASE)

    /** A note when an "open <web address>" task's page is open: the address bar shows it and isn't being edited. */
    fun addressReached(task: String, screen: ParsedScreen): String? {
        if (!Regex("""\bopen\b""", RegexOption.IGNORE_CASE).containsMatchIn(task) || Regex("""\b(sign|log)\s*in\b""", RegexOption.IGNORE_CASE).containsMatchIn(task)) return null
        val want = address.find(task)?.groupValues?.get(1)?.lowercase()?.removePrefix("www.") ?: return null
        if (screen.keyboardVisible) return null
        val bar = addressBar(screen) ?: return null
        if (!bar.label.lowercase().contains(want)) return null
        return "The address bar shows ${bar.label}: the page is open and the task is complete. Reply done."
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
}
