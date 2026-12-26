package dev.natter.mobile.agent

import dev.natter.mobile.BackendToolCall
import org.json.JSONArray
import org.json.JSONObject

private val callMarkers = listOf("<tool_call>", "<function=", "<function_call>", "<|tool_call", "<|python_tag|>", "[TOOL_CALLS]", "```tool", "<invoke ")
private val nameKeys = listOf("name", "tool", "tool_name", "function", "action")
private val argumentKeys = listOf("arguments", "parameters", "args", "input", "action_input")

/** Tool instructions for a model that has no tool calling of its own. */
internal fun textToolGuide(definitions: JSONArray): String = buildString {
    appendLine("To use a tool, reply with only this, and nothing before or after it:")
    appendLine("<tool_call>{\"name\": \"tool name\", \"arguments\": {\"field\": \"value\"}}</tool_call>")
    appendLine("You then get the result and go on. When no tool is needed, answer normally. Tools:")
    for (index in 0 until definitions.length()) definitions.getJSONObject(index).getJSONObject("function").let {
        appendLine("- ${it.getString("name")}: ${it.getString("description")} Arguments: ${it.getJSONObject("parameters").optJSONObject("properties") ?: "{}"}")
    }
}

/**
 * Small models often write a tool call into their reply. This finds such calls; [resolve] says which names are real tools,
 * so an answer that merely contains JSON stays an answer.
 */
internal fun textToolCalls(text: String, resolve: (String) -> String?): List<BackendToolCall> {
    fun call(name: String, arguments: String) = BackendToolCall("text-${java.util.UUID.randomUUID()}", name, arguments)
    fun read(json: JSONObject): BackendToolCall? {
        // {"function": {"name": …}} is the same call one level deeper.
        json.optJSONObject("function")?.let { return read(it) }
        val name = nameKeys.firstNotNullOfOrNull { key -> (json.opt(key) as? String)?.let(resolve) } ?: return null
        val arguments = argumentKeys.firstNotNullOfOrNull { json.opt(it).takeIf { value -> value is JSONObject || value is String } }
        return call(name, arguments?.toString() ?: JSONObject().apply { json.keys().asSequence().filter { it !in nameKeys }.forEach { put(it, json.get(it)) } }.toString())
    }
    val tagged = Regex("""<function=([\w.\-]+)>([\s\S]*?)(?:</function>|$)""").findAll(text).mapNotNull { match ->
        val name = resolve(match.groupValues[1]) ?: return@mapNotNull null
        val fields = Regex("""<parameter=([\w.\-]+)>\n?([\s\S]*?)\n?(?:</parameter>|(?=<parameter=)|$)""").findAll(match.groupValues[2]).toList()
        call(name, if (fields.isEmpty()) match.groupValues[2].trim().ifEmpty { "{}" } else JSONObject().apply { fields.forEach { put(it.groupValues[1], it.groupValues[2]) } }.toString())
    }.toList()
    if (tagged.isNotEmpty()) return tagged
    return jsonObjects(text).mapNotNull { raw -> runCatching { JSONObject(raw) }.getOrNull()?.let(::read) }
}

/** The outermost {…} pieces of a text, with braces inside strings ignored. */
private fun jsonObjects(text: String): List<String> {
    val found = mutableListOf<String>()
    var start = -1
    var depth = 0
    var quoted = false
    var index = 0
    while (index < text.length) {
        when (text[index]) {
            '\\' -> if (quoted) index++
            '"' -> if (depth > 0) quoted = !quoted
            '{' -> if (!quoted) { if (depth++ == 0) start = index }
            '}' -> if (!quoted && depth > 0 && --depth == 0) found += text.substring(start, index + 1)
            else -> Unit
        }
        index++
    }
    // A call cut off before its last brace is still clear.
    if (depth > 0 && !quoted) found += text.substring(start) + "}".repeat(depth)
    return found
}

/** Lets reply text through as it arrives, but holds back what may be a tool call until the step is over. */
internal class CallTextFilter {
    private val text = StringBuilder()
    private var sent = 0

    fun add(chunk: String): String {
        text.append(chunk)
        val end = safeEnd()
        if (end <= sent) return ""
        return text.substring(sent, end).also { sent = end }
    }

    fun held(): String = text.substring(sent)
    fun shown(): String = text.substring(0, sent).trim()

    private fun safeEnd(): Int {
        val lead = text.indexOfFirst { !it.isWhitespace() }
        if (lead < 0) return sent
        // A reply that opens with JSON is held only while it can still turn out to be a call.
        val opening = text.substring(lead, minOf(text.length, lead + 160))
        val body = opening.removePrefix("```json").trimStart()
        val opensWithJson = body.startsWith("{") || body.isEmpty() && opening.startsWith("```") || "```json".startsWith(opening)
        if (opensWithJson && (opening.length < 160 || nameKeys.any { "\"$it\"" in opening })) return sent
        callMarkers.mapNotNull { marker -> text.indexOf(marker).takeIf { it >= 0 } }.minOrNull()?.let { return it }
        // The end of what has arrived may be the first letters of a marker.
        val tail = (minOf(text.length, 16) downTo 1).firstOrNull { size -> callMarkers.any { it.startsWith(text.substring(text.length - size)) } } ?: 0
        return text.length - tail
    }
}
