package com.kaisarnajar.tapster.agent

import com.kaisarnajar.tapster.a11y.Direction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** The model's reply didn't name a usable action. [message] is sent back to it. */
class ActionParseException(message: String) : IllegalArgumentException(message)

/**
 * Reads the model's JSON reply into an [AgentAction]. Forgiving on purpose: small on-device
 * models wrap JSON in prose or code fences, quote numbers and use near-synonyms.
 */
object ActionParser {

    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    fun parse(reply: String): AgentAction {
        val obj = extractObject(reply) ?: salvage(reply) ?: throw ActionParseException("Reply had no JSON object")
        return parse(obj)
    }

    fun parse(obj: JsonObject): AgentAction {
        // Some models nest the call: {"action": {"name": "tap", "element": 3}}.
        val nested = obj["action"] as? JsonObject
        val o = if (nested != null) JsonObject(obj + nested) else obj
        val name = (str(o, "action", "name", "type", "tool", "function") ?: throw ActionParseException("Missing \"action\""))
            .lowercase().replace(' ', '_').replace('-', '_')
        val thought = str(o, "thought", "reason", "reasoning", "why").orEmpty()
        return when (name) {
            "tap", "click", "press", "select", "toggle" -> {
                val e = int(o, "element", "index", "id", "target")
                val x = int(o, "x"); val y = int(o, "y")
                when {
                    e != null -> AgentAction.Tap(e, thought)
                    x != null && y != null -> AgentAction.TapAt(x, y, thought)
                    else -> throw ActionParseException("tap needs \"element\"")
                }
            }
            "tap_at", "tap_xy", "click_xy" -> AgentAction.TapAt(
                int(o, "x") ?: throw ActionParseException("tap_at needs x"),
                int(o, "y") ?: throw ActionParseException("tap_at needs y"), thought
            )
            "long_press", "long_click", "longpress", "hold" ->
                AgentAction.LongPress(int(o, "element", "index", "id") ?: throw ActionParseException("long_press needs \"element\""), thought)
            "type", "input", "input_text", "type_text", "enter_text", "write", "set_text" -> AgentAction.Type(
                element = int(o, "element", "index", "id", "target"),
                text = str(o, "text", "value", "content", "message") ?: throw ActionParseException("type needs \"text\""),
                submit = bool(o, "submit", "enter", "press_enter") ?: false,
                thought = thought
            )
            "scroll", "swipe", "scroll_down", "scroll_up" -> {
                val dirWord = str(o, "direction", "dir")
                    ?: if (name.endsWith("_up")) "up" else "down"
                AgentAction.Scroll(direction(dirWord), int(o, "element", "index", "id"), thought)
            }
            "open_app", "open", "launch", "launch_app", "start_app" -> {
                val app = str(o, "app", "app_name", "name_of_app", "package", "target")
                    ?: str(o, "text") ?: throw ActionParseException("open_app needs \"app\"")
                // Quick settings is a panel, not an app: "open_app Quick settings" would launch Settings.
                if (Regex("""(?i)^\s*(quick\s*(settings|panel)|notification\s*(panel|shade))\s*$""").matches(app)) AgentAction.QuickSettings(thought)
                else AgentAction.OpenApp(app, thought)
            }
            "back", "go_back", "press_back" -> AgentAction.Back(thought)
            "home", "go_home", "press_home" -> AgentAction.Home(thought)
            "set_slider", "slide", "set_value", "adjust" -> AgentAction.SetSlider(
                int(o, "element", "index", "id") ?: throw ActionParseException("set_slider needs \"element\""),
                (int(o, "value", "percent", "level") ?: throw ActionParseException("set_slider needs \"value\"")).coerceIn(0, 100), thought)
            "quick_settings", "open_quick_settings", "quick_panel", "notification_panel", "notifications" -> AgentAction.QuickSettings(thought)
            "wait", "sleep" -> AgentAction.Wait((int(o, "seconds", "secs", "duration") ?: 2).coerceIn(1, 10), thought)
            "done", "finish", "finished", "complete", "completed", "success", "stop" ->
                AgentAction.Done(str(o, "summary", "message", "result", "text") ?: thought.ifEmpty { "Done" }, thought)
            "fail", "failed", "give_up", "abort", "error" ->
                AgentAction.Fail(str(o, "reason", "message", "summary") ?: "The agent gave up", thought)
            "ask_user", "ask", "handoff", "hand_off", "need_user", "question" ->
                AgentAction.AskUser(str(o, "question", "message", "text", "reason") ?: "I need your help to continue", thought)
            else -> throw ActionParseException("Unknown action \"$name\"")
        }
    }

    /**
     * A reply cut off mid-object (the model ran out of tokens in a long field): keep the
     * complete "key": value pairs that came through, if one of them is the action.
     */
    fun salvage(text: String): JsonObject? {
        val start = text.indexOf('{').takeIf { it >= 0 } ?: return null
        val body = text.substring(start)
        val pair = Regex("\"(\\w+)\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|-?\\d+|true|false)")
        val fields = pair.findAll(body).associate { it.groupValues[1] to it.groupValues[2] }
        if ("action" !in fields) return null
        val rebuilt = fields.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }
        return runCatching { json.parseToJsonElement(rebuilt).jsonObject }.getOrNull()
    }

    /** The first balanced {...} in [text], parsed; null when there's none that parses. */
    fun extractObject(text: String): JsonObject? {
        var start = text.indexOf('{')
        while (start >= 0) {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until text.length) {
                val c = text[i]
                if (inString) {
                    when { escaped -> escaped = false; c == '\\' -> escaped = true; c == '"' -> inString = false }
                    continue
                }
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            val candidate = text.substring(start, i + 1)
                            runCatching { json.parseToJsonElement(candidate).jsonObject }.getOrNull()?.let { return it }
                            break
                        }
                    }
                }
            }
            start = text.indexOf('{', start + 1)
        }
        return null
    }

    private fun prim(o: JsonObject, vararg keys: String): JsonPrimitive? =
        keys.firstNotNullOfOrNull { k -> (o[k] as? JsonPrimitive)?.takeIf { it.contentOrNull != null } }

    private fun str(o: JsonObject, vararg keys: String): String? = prim(o, *keys)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun int(o: JsonObject, vararg keys: String): Int? {
        val p = prim(o, *keys) ?: return null
        return p.intOrNull ?: Regex("-?\\d+").find(p.content)?.value?.toIntOrNull()
    }

    private fun bool(o: JsonObject, vararg keys: String): Boolean? {
        val p = prim(o, *keys) ?: return null
        return p.booleanOrNull ?: when (p.content.lowercase()) { "yes", "1" -> true; "no", "0" -> false; else -> null }
    }

    private fun direction(word: String): Direction = when (word.lowercase().trim()) {
        "down", "forward", "next", "below" -> Direction.DOWN
        "up", "backward", "back", "previous", "above" -> Direction.UP
        "left" -> Direction.LEFT
        "right" -> Direction.RIGHT
        else -> throw ActionParseException("Unknown scroll direction \"$word\"")
    }

    @Suppress("unused")
    private fun JsonElement.asObjectOrNull() = this as? JsonObject
}
