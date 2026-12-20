package com.kaisarnajar.tapster.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenParserTest {

    private var k = 0
    private fun node(
        cls: String = "android.view.View", text: String? = null, desc: String? = null, id: String? = null,
        b: Bounds = Bounds(0, 0, 100, 100), clickable: Boolean = false, editable: Boolean = false,
        scrollable: Boolean = false, checkable: Boolean = false, checked: Boolean = false, password: Boolean = false,
        children: List<UiNode> = emptyList()
    ) = UiNode(++k, cls, text, desc, null, id, b, clickable, false, editable, scrollable, checkable, checked,
        password = password, children = children)

    private fun snap(root: UiNode) = ScreenSnapshot("com.example", listOf(UiWindow(null, "com.example", "APPLICATION", root)), 1080, 2400)

    @Test
    fun clickableRowTakesItsInnerText() {
        val row = node(clickable = true, b = Bounds(0, 100, 1080, 250), children = listOf(
            node("android.widget.TextView", text = "Do not disturb", b = Bounds(40, 120, 600, 170)),
            node("android.widget.TextView", text = "Off", b = Bounds(40, 180, 600, 230))
        ))
        val parsed = ScreenParser().parse(snap(node(children = listOf(row))))
        assertEquals(1, parsed.elements.size)
        assertEquals("Do not disturb · Off", parsed.elements[0].label)
        assertEquals("[1] item \"Do not disturb · Off\"", parsed.elements[0].line())
    }

    @Test
    fun switchShowsItsState() {
        val sw = node("android.widget.Switch", desc = "Wi-Fi", clickable = true, checkable = true, checked = true)
        val parsed = ScreenParser().parse(snap(node(children = listOf(sw))))
        assertEquals("[1] switch \"Wi-Fi\" (on)", parsed.elements[0].line())
    }

    @Test
    fun staticTextIsKeptAndInputsShowHints() {
        val title = node("android.widget.TextView", text = "Chats", b = Bounds(0, 0, 500, 80))
        val field = node("android.widget.EditText", editable = true, clickable = true, b = Bounds(0, 2000, 900, 2100))
            .copy(hint = "Message")
        val parsed = ScreenParser().parse(snap(node(children = listOf(title, field))))
        assertEquals(listOf("text", "input"), parsed.elements.map { it.role })
        assertTrue(parsed.text.contains("[2] input hint=\"Message\""))
    }

    @Test
    fun unlabelledIconFallsBackToViewId() {
        val icon = node("android.widget.ImageButton", id = "com.whatsapp:id/send", clickable = true)
        val parsed = ScreenParser().parse(snap(node(children = listOf(icon))))
        assertEquals("id:send", parsed.elements[0].label)
        assertEquals("icon", parsed.elements[0].role)
    }

    @Test
    fun invisibleAndEmptyNodesAreDropped() {
        val hidden = node(text = "secret", b = Bounds(0, 0, 0, 0))
        val unlabeled = node(clickable = true)
        val parsed = ScreenParser().parse(snap(node(children = listOf(hidden, unlabeled))))
        assertTrue(parsed.elements.isEmpty())
        assertTrue(parsed.needsScreenshot)
    }

    @Test
    fun readingOrderIsTopToBottom() {
        val low = node("android.widget.Button", text = "Bottom", clickable = true, b = Bounds(0, 2000, 300, 2100))
        val high = node("android.widget.Button", text = "Top", clickable = true, b = Bounds(0, 100, 300, 200))
        val parsed = ScreenParser().parse(snap(node(children = listOf(low, high))))
        assertEquals(listOf("Top", "Bottom"), parsed.elements.map { it.label })
    }

    @Test
    fun fingerprintChangesWithState() {
        fun screen(on: Boolean) = ScreenParser().parse(snap(node(children = listOf(
            node("android.widget.Switch", desc = "Wi-Fi", clickable = true, checkable = true, checked = on)))))
        assertNotEquals(screen(true).fingerprint, screen(false).fingerprint)
        assertEquals(screen(true).fingerprint, screen(true).fingerprint)
    }

    @Test
    fun passwordFieldIsMarked() {
        val pw = node("android.widget.EditText", editable = true, password = true, text = "••••")
        val parsed = ScreenParser().parse(snap(node(children = listOf(pw))))
        assertTrue(parsed.elements[0].password)
        assertTrue(parsed.elements[0].state.contains("password"))
        assertFalse(parsed.text.isEmpty())
    }

    @Test
    fun unnamedScrollContainersAreLeftOut() {
        val list = node("androidx.recyclerview.widget.RecyclerView", id = "com.x:id/recycler_view", scrollable = true, b = Bounds(0, 0, 1080, 2000),
            children = listOf(node("android.widget.TextView", text = "Wi-Fi", clickable = true, b = Bounds(0, 0, 1080, 100))))
        val parsed = ScreenParser().parse(snap(node(children = listOf(list))))
        assertEquals(listOf("Wi-Fi"), parsed.elements.map { it.label })
    }

    @Test
    fun unnamedSwitchTakesItsRowsTitle() {
        val row = node(b = Bounds(0, 0, 1080, 150), children = listOf(
            node("android.widget.TextView", text = "Do not disturb", b = Bounds(40, 20, 700, 80)),
            node("android.widget.TextView", text = "Off", b = Bounds(40, 90, 700, 130)),
            node("android.widget.Switch", id = "android:id/switch_widget", clickable = true, checkable = true, b = Bounds(900, 40, 1040, 110))
        ))
        val parsed = ScreenParser().parse(snap(node(children = listOf(row))))
        val sw = parsed.elements.single { it.role == "switch" }
        assertEquals("Do not disturb", sw.label)
        assertEquals(listOf("off"), sw.state)
    }

    @Test
    fun plainScrollMovesTheInnerListNotItsWrapper() {
        val chip = node("android.widget.HorizontalScrollView", scrollable = true, b = Bounds(0, 300, 1080, 420))
        val list = node("androidx.recyclerview.widget.RecyclerView", scrollable = true, b = Bounds(0, 281, 1080, 2340), children = listOf(chip))
        val wrapper = node("android.widget.ScrollView", scrollable = true, b = Bounds(0, 0, 1080, 2340), children = listOf(list))
        assertEquals("androidx.recyclerview.widget.RecyclerView", snap(node(children = listOf(wrapper))).mainScrollable()?.className)
    }

    @Test
    fun rowWithAnUntappableRadioBecomesOneRadio() {
        fun option(name: String, on: Boolean, x: Int) = node(clickable = true, b = Bounds(x, 800, x + 480, 1010), children = listOf(
            node("android.widget.TextView", text = name, b = Bounds(x + 40, 840, x + 400, 900)),
            node("android.widget.RadioButton", checkable = true, checked = on, b = Bounds(x + 200, 910, x + 290, 1000))
        ))
        val parsed = ScreenParser().parse(snap(node(children = listOf(option("Light", false, 0), option("Dark", true, 540)))))
        assertEquals(2, parsed.elements.size)
        val dark = parsed.elements.single { it.label == "Dark" }
        assertEquals("radio", dark.role)
        assertEquals(listOf("on"), dark.state)
    }

    @Test
    fun switchNamedOnlyByItsStateTakesTheHeadingAbove() {
        val parsed = ScreenParser().parse(snap(node(children = listOf(
            node("android.widget.TextView", text = "Bluetooth", b = Bounds(40, 100, 600, 160)),
            node("android.widget.Switch", text = "Off", clickable = true, checkable = true, b = Bounds(40, 200, 1000, 300))
        ))))
        assertEquals("[2] switch \"Bluetooth\" (off)", parsed.elements[1].line())
    }

    @Test
    fun brightnessSeekBarIsASliderNamedByItsHeading() {
        val bar = UiNode(++k, "android.widget.SeekBar", contentDescription = "93323264", viewId = "com.android.settings:id/brightness_seekbar",
            bounds = Bounds(169, 1358, 1001, 1448), range = Range(0f, 100f, 40f))
        val parsed = ScreenParser().parse(snap(node(children = listOf(
            node("android.widget.TextView", text = "Brightness", b = Bounds(40, 1280, 600, 1340)), bar
        ))))
        assertEquals("[2] slider \"Brightness\" (40%)", parsed.elements[1].line())
    }

    @Test
    fun galleryCellNamedButtonIsAPhoto() {
        val cell = node("android.widget.Image", desc = "Button", id = "com.sec.android.gallery3d:id/recycler_view_item", clickable = true,
            b = Bounds(1, 1027, 270, 1296), children = listOf(node("android.widget.ImageView", id = "com.sec.android.gallery3d:id/thumbnail", b = Bounds(2, 1028, 269, 1295))))
        val parsed = ScreenParser().parse(snap(node(children = listOf(cell))))
        assertEquals("[1] image \"photo\"", parsed.elements[0].line())
    }
}
