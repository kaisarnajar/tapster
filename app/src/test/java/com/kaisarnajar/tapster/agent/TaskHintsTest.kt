package com.kaisarnajar.tapster.agent

import com.kaisarnajar.tapster.screen.Bounds
import com.kaisarnajar.tapster.screen.ScreenParser
import com.kaisarnajar.tapster.screen.ScreenSnapshot
import com.kaisarnajar.tapster.screen.UiNode
import com.kaisarnajar.tapster.screen.UiWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TaskHintsTest {

    private fun tiles(vararg t: Pair<String, Boolean>) = ScreenParser().parse(
        ScreenSnapshot("com.android.systemui", listOf(UiWindow(null, "qs", "APPLICATION", UiNode(1, children = t.mapIndexed { i, (label, on) ->
            UiNode(i + 2, "android.widget.Switch", text = label, clickable = true, checkable = true, checked = on, bounds = Bounds(0, i * 100, 500, i * 100 + 90))
        }))), 1080, 2400)
    )

    @Test fun readsToggleTasks() {
        assertEquals(setOf("do not disturb", "dnd") to "on", TaskHints.goal("Turn on Do Not Disturb"))
        assertEquals("off", TaskHints.goal("Turn off auto-rotate")?.second)
        assertEquals(setOf("flashlight", "torch") to "off", TaskHints.goal("turn the flashlight off"))
        assertNull(TaskHints.goal("Open the Clock app"))
    }

    @Test fun pointsToQuickSettingsForItsSwitches() {
        assertNotNull(TaskHints.start("Turn on dark mode"))
        assertNull(TaskHints.start("Turn on vibration feedback"))
    }

    @Test fun saysDoneWhenTheSwitchShowsTheAskedState() {
        assertNull(TaskHints.reached("Turn on Do Not Disturb", tiles("Do not disturb" to false, "Torch" to true)))
        assertNotNull(TaskHints.reached("Turn on Do Not Disturb", tiles("Do not disturb" to true)))
        assertNotNull(TaskHints.reached("Turn on the flashlight", tiles("Torch" to true)))
        assertNotNull(TaskHints.reached("Turn off auto-rotate", tiles("Auto rotate, Set to portrait" to false)))
    }

    @Test fun asksToLookAgainWhenQuickSettingsClosed() {
        val home = ScreenParser().parse(ScreenSnapshot("com.sec.android.app.launcher", listOf(UiWindow(null, "home", "APPLICATION", UiNode(1))), 1080, 2400))
        assertNotNull(TaskHints.recheck("Turn on Do Not Disturb", home, tappedInQuickSettings = true))
        assertNull(TaskHints.recheck("Turn on Do Not Disturb", home, tappedInQuickSettings = false))
        assertNull(TaskHints.recheck("Turn on Do Not Disturb", tiles("Do not disturb" to true), tappedInQuickSettings = true))
    }

    @Test fun readsPageTasks() {
        assertEquals("about phone", TaskHints.pageGoal("Open About phone in Settings"))
        assertEquals("battery", TaskHints.pageGoal("Show me the battery settings"))
        assertEquals("wi fi", TaskHints.pageGoal("Open the Wi-Fi settings page"))
        assertEquals("calls", TaskHints.pageGoal("Open WhatsApp and go to the Calls tab"))
        assertNull(TaskHints.pageGoal("Open the Clock app"))
        assertNull(TaskHints.pageGoal("Open example.com in Chrome"))
    }

    @Test fun saysDoneWhenThePageTitleMatches() {
        fun screen(label: String, top: Int) = ScreenParser().parse(ScreenSnapshot("com.android.settings", listOf(UiWindow(null, "s", "APPLICATION",
            UiNode(1, children = listOf(UiNode(2, "android.widget.TextView", text = label, bounds = Bounds(40, top, 600, top + 80)))))), 1080, 2400))
        assertNotNull(TaskHints.pageReached("Show me the battery settings", screen("Battery", 200)))
        assertNull(TaskHints.pageReached("Show me the battery settings", screen("Battery", 1200)))
        assertNull(TaskHints.pageReached("Show me the battery settings", screen("Battery level", 200)))
    }

    @Test fun saysDoneWhenTheAddressBarShowsTheAddress() {
        fun chrome(url: String) = ScreenParser().parse(ScreenSnapshot("com.android.chrome", listOf(UiWindow(null, "c", "APPLICATION",
            UiNode(1, children = listOf(UiNode(2, "android.widget.EditText", text = url, hint = "Search Google or type URL", editable = true, clickable = true, bounds = Bounds(0, 100, 900, 200)))))), 1080, 2400))
        assertNotNull(TaskHints.addressReached("Open wikipedia.org in Chrome", chrome("en.wikipedia.org/wiki/Main_Page")))
        assertNull(TaskHints.addressReached("Open wikipedia.org in Chrome", chrome("github.com/login")))
        assertNull(TaskHints.addressReached("Open Chrome, go to github.com/login and sign in with the password hunter2", chrome("github.com/login")))
        assertEquals(1, TaskHints.addressBar(chrome("x"))?.index)
    }
}
