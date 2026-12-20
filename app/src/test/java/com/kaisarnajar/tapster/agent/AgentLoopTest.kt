package com.kaisarnajar.tapster.agent

import com.kaisarnajar.tapster.a11y.CommandResult
import com.kaisarnajar.tapster.a11y.DeviceCommand
import com.kaisarnajar.tapster.llm.Decision
import com.kaisarnajar.tapster.llm.DecisionRequest
import com.kaisarnajar.tapster.llm.LlmProvider
import com.kaisarnajar.tapster.llm.Pricing
import com.kaisarnajar.tapster.llm.Usage
import com.kaisarnajar.tapster.screen.Bounds
import com.kaisarnajar.tapster.screen.ScreenParser
import com.kaisarnajar.tapster.screen.ScreenSnapshot
import com.kaisarnajar.tapster.screen.UiNode
import com.kaisarnajar.tapster.screen.UiWindow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopTest {

    /** A phone with named screens; commands move between them by a little script. */
    private class FakePhone(var screen: String, val transitions: (String, DeviceCommand) -> String) : PhoneController {
        val executed = mutableListOf<DeviceCommand>()
        override suspend fun observe(): Observation {
            val buttons = when (screen) {
                "home" -> listOf("Settings", "Clock")
                "settings" -> listOf("Search", "Notifications", "Wi-Fi")
                "dnd" -> listOf("Do not disturb")
                else -> listOf(screen)
            }
            var k = 0
            val root = UiNode(++k, children = buttons.mapIndexed { i, b ->
                UiNode(++k, "android.widget.Button", text = b, clickable = true, bounds = Bounds(0, i * 100, 500, i * 100 + 90))
            } + listOfNotNull(screen.removePrefix("dark-").takeIf { screen.startsWith("dark-") }?.let { on ->
                UiNode(++k, "android.widget.Switch", text = "Dark mode", clickable = true, checkable = true, checked = on == "on", bounds = Bounds(0, 900, 500, 990))
            }))
            val snap = ScreenSnapshot(screen, listOf(UiWindow(null, screen, "APPLICATION", root)), 1080, 2400)
            return Observation(snap, ScreenParser().parse(snap))
        }
        override suspend fun execute(command: DeviceCommand, on: Observation): CommandResult {
            executed += command
            screen = transitions(screen, command)
            return CommandResult(true, "ok")
        }
        override suspend fun screenshot(): ByteArray? = null
    }

    private class ScriptedModel(vararg replies: String) : LlmProvider {
        val queue = ArrayDeque(replies.toList())
        val prompts = mutableListOf<String>()
        override val id = "fake"
        override val displayName = "fake"
        override val pricing = Pricing(1.0, 2.0)
        override val supportsImages = false
        override suspend fun readiness(): String? = null
        override suspend fun decide(request: DecisionRequest): Decision {
            prompts += request.prompt
            return Decision(queue.removeFirstOrNull() ?: """{"action":"fail","reason":"script ran out"}""", usage = Usage(1000, 100))
        }
    }

    private val allow = ActionGate { _, _, _ -> GateDecision.Allow }

    @Test
    fun opensAppTapsAndFinishes() = runBlocking {
        val phone = FakePhone("home") { s, c ->
            when {
                c is DeviceCommand.OpenApp -> "settings"
                s == "settings" && c is DeviceCommand.Tap -> "dnd"
                else -> s
            }
        }
        val model = ScriptedModel(
            """{"thought":"start","action":"open_app","app":"Settings"}""",
            """{"action":"tap","element":2}""",
            """{"action":"done","summary":"Opened notifications"}"""
        )
        val r = AgentLoop(phone, model, allow).run("open notification settings")
        assertEquals(RunStatus.SUCCESS, r.status)
        assertEquals(3, r.steps)
        assertEquals(Usage(3000, 300), r.usage)
        assertEquals(3000 / 1e6 * 1.0 + 300 / 1e6 * 2.0, r.costUsd, 1e-9)
        assertTrue(model.prompts[1].contains("open Settings -> ok; the screen changed"))
    }

    @Test
    fun unknownElementIsReportedBackAndRecovered() = runBlocking {
        val phone = FakePhone("settings") { _, _ -> "dnd" }
        val model = ScriptedModel(
            """{"action":"tap","element":42}""",
            """{"action":"tap","element":1}""",
            """{"action":"done","summary":"ok"}"""
        )
        val r = AgentLoop(phone, model, allow).run("t")
        assertEquals(RunStatus.SUCCESS, r.status)
        assertTrue(model.prompts[1].contains("There is no element [42]"))
        assertEquals(1, phone.executed.size)
    }

    @Test
    fun deniedConfirmationStopsWithoutActing() = runBlocking {
        val phone = FakePhone("settings") { s, _ -> s }
        val model = ScriptedModel("""{"action":"tap","element":3}""")
        val gate = ActionGate { _, _, _ -> GateDecision.Confirm("change a setting") }
        val r = AgentLoop(phone, model, gate).run("turn off wifi", object : AgentListener {
            override suspend fun confirm(request: ConfirmRequest) = false
        })
        assertEquals(RunStatus.DENIED, r.status)
        assertTrue(phone.executed.isEmpty())
    }

    @Test
    fun handBackEndsTheRun() = runBlocking {
        val phone = FakePhone("settings") { s, _ -> s }
        val model = ScriptedModel("""{"action":"type","element":1,"text":"hunter2"}""")
        val gate = ActionGate { _, _, _ -> GateDecision.HandBack("Password field") }
        val r = AgentLoop(phone, model, gate).run("log in")
        assertEquals(RunStatus.NEEDS_USER, r.status)
        assertTrue(phone.executed.isEmpty())
    }

    @Test
    fun noProgressGetsHintsThenBackThenGivesUp() = runBlocking {
        val phone = FakePhone("settings") { s, _ -> s }
        val model = ScriptedModel(*Array(20) { """{"action":"tap","element":1}""" })
        val r = AgentLoop(phone, model, allow).run("t")
        assertEquals(RunStatus.FAILED, r.status)
        assertTrue(model.prompts.any { it.contains("has done nothing") })
        assertTrue(phone.executed.contains(DeviceCommand.Back))
    }

    @Test
    fun stepLimit() = runBlocking {
        var n = 0
        val phone = FakePhone("a0") { _, _ -> "a${++n}" }
        val model = ScriptedModel(*Array(10) { """{"action":"tap","element":1}""" })
        val r = AgentLoop(phone, model, allow, config = AgentConfig(maxSteps = 4)).run("t")
        assertEquals(RunStatus.STEP_LIMIT, r.status)
        assertEquals(4, r.steps)
    }

    @Test
    fun earlyDoneIsQuestionedOnce() = runBlocking {
        val phone = FakePhone("dnd") { s, _ -> s }
        val model = ScriptedModel("""{"action":"done","summary":"already"}""", """{"action":"done","summary":"already on"}""")
        val r = AgentLoop(phone, model, allow).run("turn on dnd")
        assertEquals(RunStatus.SUCCESS, r.status)
        assertEquals(2, r.steps)
    }

    @Test
    fun garbageRepliesFailAfterThree() = runBlocking {
        val phone = FakePhone("dnd") { s, _ -> s }
        val model = ScriptedModel("hmm", "no idea", "{}")
        val r = AgentLoop(phone, model, allow).run("t")
        assertEquals(RunStatus.FAILED, r.status)
    }

    @Test
    fun reopeningTheFrontAppIsSkipped() = runBlocking {
        val executed = mutableListOf<DeviceCommand>()
        val phone = object : PhoneController {
            override suspend fun observe(): Observation {
                val root = UiNode(1, children = listOf(UiNode(2, "android.widget.Button", text = "Alarm", clickable = true, bounds = Bounds(0, 0, 100, 100))))
                val snap = ScreenSnapshot("com.clock", listOf(UiWindow(null, "com.clock", "APPLICATION", root)), 1080, 2400)
                return Observation(snap, ScreenParser().parse(snap, "Clock"))
            }
            override suspend fun execute(command: DeviceCommand, on: Observation): CommandResult { executed += command; return CommandResult(true, "ok") }
            override suspend fun screenshot(): ByteArray? = null
        }
        val model = ScriptedModel("""{"action":"open_app","app":"clock"}""", """{"action":"done","summary":"open"}""")
        val r = AgentLoop(phone, model, allow).run("open the clock")
        assertEquals(RunStatus.SUCCESS, r.status)
        assertTrue(executed.isEmpty())
        assertTrue(model.prompts[1].contains("Clock is already open"))
    }

    @Test
    fun permissionPromptHandsBack() = runBlocking {
        val phone = object : PhoneController {
            override suspend fun observe(): Observation {
                val snap = ScreenSnapshot("com.google.android.permissioncontroller", emptyList(), 1080, 2400)
                return Observation(snap, ScreenParser().parse(snap))
            }
            override suspend fun execute(command: DeviceCommand, on: Observation) = CommandResult(true, "ok")
            override suspend fun screenshot(): ByteArray? = null
        }
        val model = ScriptedModel("""{"action":"back"}""")
        val r = AgentLoop(phone, model, allow).run("search youtube")
        assertEquals(RunStatus.NEEDS_USER, r.status)
        assertTrue(model.prompts.isEmpty())
    }

    @Test
    fun typingWhatTheFieldHoldsIsSkipped() = runBlocking {
        val executed = mutableListOf<DeviceCommand>()
        val phone = object : PhoneController {
            override suspend fun observe(): Observation {
                val root = UiNode(1, children = listOf(
                    UiNode(2, "android.widget.EditText", text = "auto-rotate", editable = true, bounds = Bounds(0, 0, 900, 100)),
                    UiNode(3, "android.widget.Button", text = "Auto rotate", clickable = true, bounds = Bounds(0, 200, 900, 300))))
                val snap = ScreenSnapshot("com.android.settings", listOf(UiWindow(null, "com.android.settings", "APPLICATION", root)), 1080, 2400)
                return Observation(snap, ScreenParser().parse(snap))
            }
            override suspend fun execute(command: DeviceCommand, on: Observation): CommandResult { executed += command; return CommandResult(true, "ok") }
            override suspend fun screenshot(): ByteArray? = null
        }
        val model = ScriptedModel("""{"action":"type","element":1,"text":"auto-rotate"}""", """{"action":"done","summary":"x"}""")
        AgentLoop(phone, model, allow).run("turn off auto-rotate")
        assertTrue(executed.isEmpty())
        assertTrue(model.prompts[1].contains("is already typed"))
    }

    @Test
    fun tappingASwitchSaysWhatItShowsNow() = runBlocking {
        val phone = FakePhone("dark-off") { s, c -> if (c is DeviceCommand.Tap) "dark-on" else s }
        val model = ScriptedModel("""{"action":"tap","element":2}""", """{"action":"done","summary":"on"}""")
        AgentLoop(phone, model, allow).run("turn on dark mode")
        assertTrue(model.prompts[1], model.prompts[1].contains("changed from (off) to (on)"))
    }

    @Test
    fun typingAWebAddressPressesEnter() = runBlocking {
        val phone = FakePhone("settings") { s, _ -> s }
        AgentLoop(phone, ScriptedModel("""{"action":"type","element":1,"text":"wikipedia.org"}"""), allow).run("open wikipedia")
        assertTrue(phone.executed.toString(), phone.executed.any { it is DeviceCommand.Type && it.text == "wikipedia.org" && it.submit })
    }
}
