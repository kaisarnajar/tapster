package com.kaisarnajar.tapster.llm

/** The JSON shape of one action, shared by every provider (tool schema or constrained output). */
object ActionSchema {

    val actions = listOf("tap", "long_press", "type", "scroll", "open_app", "back", "home", "quick_settings", "wait", "done", "fail", "ask_user")

    /** Property name to JSON-schema fragment. */
    val properties: Map<String, Map<String, Any>> = linkedMapOf(
        "thought" to mapOf("type" to "string", "maxLength" to 160, "description" to "One short sentence, under 25 words: why this action."),
        "action" to mapOf("type" to "string", "enum" to actions),
        "element" to mapOf("type" to "integer", "description" to "Number of the element in the screen list, for tap, long_press, type and scroll."),
        "text" to mapOf("type" to "string", "description" to "Text to type, for type."),
        "submit" to mapOf("type" to "boolean", "description" to "Press Enter after typing."),
        "direction" to mapOf("type" to "string", "enum" to listOf("up", "down", "left", "right")),
        "app" to mapOf("type" to "string", "description" to "App name, for open_app."),
        "summary" to mapOf("type" to "string", "maxLength" to 200, "description" to "What was done, in one sentence, for done."),
        "reason" to mapOf("type" to "string", "description" to "Why it can't be done, for fail."),
        "question" to mapOf("type" to "string", "description" to "What you need from the user, for ask_user.")
    )

    val required = listOf("thought", "action")

    /** The schema as a JSON string. */
    fun jsonSchema(): String {
        fun enc(v: Any?): String = when (v) {
            is String -> "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            is Map<*, *> -> v.entries.joinToString(",", "{", "}") { enc(it.key.toString()) + ":" + enc(it.value) }
            is List<*> -> v.joinToString(",", "[", "]") { enc(it) }
            else -> v.toString()
        }
        return enc(mapOf("type" to "object", "properties" to properties, "required" to required))
    }
}
