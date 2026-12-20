package com.kaisarnajar.tapster.agent

import com.kaisarnajar.tapster.a11y.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ActionParserTest {

    @Test fun plainTap() =
        assertEquals(AgentAction.Tap(4, "open chat"), ActionParser.parse("""{"thought":"open chat","action":"tap","element":4}"""))

    @Test fun fencedAndChatty() {
        val reply = "Sure! Here is my action:\n```json\n{\"action\": \"type\", \"element\": \"[2]\", \"text\": \"running late\"}\n```"
        assertEquals(AgentAction.Type(2, "running late"), ActionParser.parse(reply))
    }

    @Test fun synonyms() {
        assertEquals(AgentAction.OpenApp("WhatsApp"), ActionParser.parse("""{"action":"launch","app_name":"WhatsApp"}"""))
        assertEquals(AgentAction.Tap(7), ActionParser.parse("""{"action":"click","index":7}"""))
        assertEquals(AgentAction.Scroll(Direction.UP), ActionParser.parse("""{"action":"scroll_up"}"""))
        assertEquals(AgentAction.Done("DND is on"), ActionParser.parse("""{"action":"finish","summary":"DND is on"}"""))
    }

    @Test fun nestedCall() =
        assertEquals(AgentAction.Tap(3), ActionParser.parse("""{"action":{"name":"tap","element":3}}"""))

    @Test fun bracesInsideStrings() =
        assertEquals(AgentAction.Type(null, "a } b", true), ActionParser.parse("""{"action":"type","text":"a } b","submit":"yes"}"""))

    @Test fun skipsBrokenObjectForLaterGoodOne() =
        assertEquals(AgentAction.Back(), ActionParser.parse("""{oops} then {"action":"back"}"""))

    @Test fun tapByCoordinates() =
        assertEquals(AgentAction.TapAt(100, 200), ActionParser.parse("""{"action":"tap","x":100,"y":200}"""))

    @Test fun missingFieldsAreErrors() {
        assertThrows(ActionParseException::class.java) { ActionParser.parse("""{"action":"tap"}""") }
        assertThrows(ActionParseException::class.java) { ActionParser.parse("""{"action":"dance"}""") }
        assertThrows(ActionParseException::class.java) { ActionParser.parse("no json here") }
    }

    @Test fun cutOffReplyKeepsItsCompleteFields() {
        val a = ActionParser.parse("""{"action": "tap", "element": 7, "thought": "The screen shows a long list and I think""")
        assertEquals(AgentAction.Tap(7), a)
    }

    @Test fun quickSettings() {
        assertEquals(AgentAction.QuickSettings("tiles"), ActionParser.parse("""{"thought":"tiles","action":"quick_settings"}"""))
    }

    @Test fun openingQuickSettingsAsAnAppOpensThePanel() {
        assertEquals(AgentAction.QuickSettings(""), ActionParser.parse("""{"action":"open_app","app":"Quick settings"}"""))
        assertEquals(AgentAction.OpenApp("Settings"), ActionParser.parse("""{"action":"open_app","app":"Settings"}"""))
    }

    @Test fun setSlider() {
        assertEquals(AgentAction.SetSlider(7, 100), ActionParser.parse("""{"action":"set_slider","element":7,"value":100}"""))
        assertEquals(AgentAction.SetSlider(7, 100), ActionParser.parse("""{"action":"set_slider","element":7,"value":150}"""))
    }
}
