package dev.natter.mobile.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Permission defaults are intentionally conservative for tools that can change data. */
enum class ToolPermission { ALLOW, ASK, DENY }

data class ToolCall(val id: String, val name: String, val arguments: String)

data class ToolResult(val callId: String, val name: String, val output: String, val isError: Boolean = false)

data class ToolContext(
    val sessionId: String,
    val modelContextTokens: Int? = null,
    val incognito: Boolean = false,
)

data class ToolApprovalRequest(
    val toolName: String,
    val title: String,
    val summary: String,
    val diffPreview: String? = null,
)

interface Tool {
    val name: String
    val description: String
    val inputSchema: JSONObject
    val permission: ToolPermission

    /** Returns text written by others, such as a web page, which may try to give the model orders. */
    val outsideContent: Boolean get() = false

    /** Returns the user's own private information, such as emails. */
    val privateContent: Boolean get() = false

    /** Sends its input to a place on the internet that the model chooses. */
    val sendsOut: Boolean get() = false

    /** Must be confirmed by the user once such text has been read in the same reply. */
    val askAfterOutsideContent: Boolean get() = false

    /** Whether this call must be confirmed by the user first. */
    fun needsApproval(arguments: JSONObject): Boolean = permission == ToolPermission.ASK

    fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest =
        ToolApprovalRequest(name, "Approve $name?", arguments.toString().take(240))

    suspend fun execute(context: ToolContext, arguments: JSONObject): String
}

/** Shared registry/dispatch boundary for normal chat and the agent. */
class ToolRuntime(
    tools: Collection<Tool>,
    /** Asks the user. Without it, tools that need asking are refused. */
    private val authorize: suspend (Tool, ToolContext, JSONObject) -> Boolean = { _, _, _ -> false },
    private val outputBudget: ToolOutputBudget = ToolOutputBudget(),
) {
    private val toolsByName = tools.associateBy(Tool::name)
    private var readOutsideContent = false
    private var readPrivateContent = false

    fun definitions(): JSONArray = JSONArray().apply {
        toolsByName.values.forEach { tool ->
            put(
                JSONObject()
                    .put("type", "function")
                    .put("function", JSONObject()
                        .put("name", tool.name)
                        .put("description", tool.description)
                        .put("parameters", tool.inputSchema)),
            )
        }
    }

    /** The tool meant by a name a model wrote, such as "functions.webSearch" or "search". */
    fun resolve(written: String): String? {
        fun plain(name: String) = name.lowercase().filter(Char::isLetterOrDigit)
        if (written in toolsByName) return written
        val short = written.substringAfterLast('.').substringAfterLast(':').substringAfterLast('/')
        return toolsByName.keys.firstOrNull { plain(it) == plain(short) } ?: otherNames[plain(short)]?.takeIf(toolsByName::containsKey)
    }

    suspend fun execute(context: ToolContext, call: ToolCall): ToolResult {
        val tool = resolve(call.name)?.let(toolsByName::get)
            ?: return ToolResult(call.id, call.name, "Unknown tool '${call.name}'. Available tools: ${toolsByName.keys.sorted().joinToString()}", true)
        val arguments = runCatching { ToolInputRepair.parse(call.arguments, tool.inputSchema) }
            .getOrElse { return ToolResult(call.id, call.name, "Invalid arguments: ${it.message ?: "expected a JSON object matching the tool schema"}", true) }
        if (tool.permission == ToolPermission.DENY) {
            return ToolResult(call.id, call.name, "Tool '${tool.name}' is disabled.", true)
        }
        val approved = try {
            val ask = tool.needsApproval(arguments) || tool.askAfterOutsideContent && readOutsideContent ||
                // Text from others could tell the model to carry private information out in a web address.
                tool.sendsOut && readOutsideContent && readPrivateContent
            !ask || authorize(tool, context, arguments)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return ToolResult(call.id, call.name, "Cannot prepare '${tool.name}': ${failure.message ?: failure.javaClass.simpleName}", true)
        }
        if (!approved) return ToolResult(call.id, call.name, "Permission denied by user. Do not retry this mutation without explicit instructions.", true)
        return try {
            if (tool.outsideContent) readOutsideContent = true
            if (tool.privateContent) readPrivateContent = true
            val raw = withContext(Dispatchers.IO) { tool.execute(context, arguments) }
            ToolResult(call.id, call.name, outputBudget.limit(raw, context.modelContextTokens))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ToolResult(call.id, call.name, "Tool failed: ${failure.message ?: failure.javaClass.simpleName}", true)
        }
    }
}

// What other apps call the same tools, without case and signs.
private val otherNames = mapOf(
    "search" to "web_search", "googlesearch" to "web_search", "internetsearch" to "web_search", "searchweb" to "web_search",
    "fetch" to "web_fetch", "fetchurl" to "web_fetch", "openurl" to "web_fetch", "browse" to "web_fetch", "readurl" to "web_fetch",
    "createfile" to "create_document", "writefile" to "create_document", "createpresentation" to "create_document", "createslides" to "create_document",
    "createpdf" to "create_document", "createspreadsheet" to "create_document", "makedocument" to "create_document", "writedocument" to "create_document",
    "editfile" to "edit_document", "updatedocument" to "edit_document", "updatefile" to "edit_document", "readfile" to "read_document", "opendocument" to "read_document",
    "sendemail" to "email_send", "searchemail" to "email_search", "reademail" to "email_read", "createalarm" to "set_alarm", "editalarm" to "set_alarm", "deletealarm" to "cancel_alarm",
    "createevent" to "calendar_create_event", "updateevent" to "calendar_change_event", "deleteevent" to "calendar_change_event", "listevents" to "calendar_upcoming",
    "remember" to "memory", "savememory" to "memory", "addmemory" to "memory", "updatememory" to "memory",
)

/** Accepts what models commonly send instead of the schema's names and types, then validates it. */
object ToolInputRepair {
    // Names models carry over from other apps' tools.
    private val aliases = mapOf(
        "filename" to listOf("file_name", "fileName", "path", "file_path", "filePath", "file", "name", "title"),
        "path" to listOf("file_path", "filePath", "filename", "file"),
        "content" to listOf("contents", "text", "body", "markdown", "data"),
        "text" to listOf("content", "memory", "fact", "value"),
        "query" to listOf("q", "search", "search_query", "keywords"),
        "url" to listOf("link", "href", "uri"),
        "old_text" to listOf("oldText", "old_string", "old_str", "old", "find", "search"),
        "new_text" to listOf("newText", "new_string", "new_str", "new", "replace", "replacement"),
        "part" to listOf("slide", "slide_number", "section", "page", "number"),
        "start" to listOf("offset"),
        "id" to listOf("memory_id"),
    )

    private fun rename(value: JSONObject, properties: JSONObject) {
        properties.keys().asSequence().filterNot(value::has).toList().forEach { wanted ->
            val sent = aliases[wanted].orEmpty().firstOrNull { value.has(it) && !properties.has(it) } ?: return@forEach
            value.put(wanted, value.remove(sent))
        }
    }

    fun parse(raw: String, schema: JSONObject): JSONObject {
        val parsed = parseObject(raw, schema)
        // Models send null for "not set"; optString would turn it into the text "null".
        parsed.keys().asSequence().toList().filter(parsed::isNull).forEach(parsed::remove)
        val properties = schema.optJSONObject("properties") ?: JSONObject()
        rename(parsed, properties)
        // One edit sent without its list is still one edit.
        properties.keys().asSequence().filterNot(parsed::has).toList().forEach { key ->
            val items = properties.optJSONObject(key)?.optJSONObject("items") ?: return@forEach
            val item = items.optJSONObject("properties") ?: return@forEach
            rename(parsed, item)
            val needed = items.optJSONArray("required")?.let { list -> List(list.length()) { list.optString(it) } } ?: item.keys().asSequence().toList()
            if (needed.all(parsed::has)) parsed.put(key, JSONArray().put(JSONObject().apply { item.keys().asSequence().filter(parsed::has).forEach { put(it, parsed.get(it)) } }))
        }
        for (key in properties.keys()) {
            if (!parsed.has(key)) continue
            val expected = properties.optJSONObject(key)?.optString("type").orEmpty()
            val current = parsed.opt(key)
            val repaired = when (expected) {
                "object" -> if (current is String) runCatching { JSONObject(current) }.getOrNull() else current
                "array" -> if (current is String) runCatching { JSONArray(current) }.getOrNull() else current
                "integer", "number" -> if (current is String) current.toDoubleOrNull()?.let { if (expected == "integer" && it % 1.0 == 0.0) it.toLong() else it } else current
                "boolean" -> if (current is String) current.toBooleanStrictOrNull() else current
                "string" -> if (current != null && current !is JSONObject && current !is JSONArray) current.toString() else current
                else -> current
            }
            if (repaired != null) parsed.put(key, repaired)
            val item = properties.optJSONObject(key)?.optJSONObject("items")?.optJSONObject("properties") ?: continue
            parsed.optJSONArray(key)?.let { list -> for (index in 0 until list.length()) list.optJSONObject(index)?.let { rename(it, item) } }
        }
        val required = schema.optJSONArray("required") ?: JSONArray()
        for (index in 0 until required.length()) {
            val key = required.optString(index)
            require(parsed.has(key)) {
                val takes = properties.keys().asSequence().joinToString { name ->
                    "$name (${properties.optJSONObject(name)?.optString("type")}${if ((0 until required.length()).any { required.optString(it) == name }) ", required" else ""})"
                }
                "missing required field '$key'. This tool takes: $takes"
            }
        }
        for (key in parsed.keys()) {
            val expected = properties.optJSONObject(key)?.optString("type") ?: continue // Unknown keys are ignored.
            val value = parsed.opt(key)
            val valid = when (expected) {
                "object" -> value is JSONObject
                "array" -> value is JSONArray
                "string" -> value is String
                "integer" -> value is Int || value is Long
                "number" -> value is Number
                "boolean" -> value is Boolean
                else -> true
            }
            require(valid) { "field '$key' must be $expected" }
        }
        return parsed
    }

    private fun parseObject(raw: String, schema: JSONObject): JSONObject {
        val trimmed = raw.trim()
        runCatching { JSONObject(trimmed) }.getOrNull()?.let { return it }
        val unwrapped = trimmed.removeSurrounding("\u0060\u0060\u0060json", "\u0060\u0060\u0060").trim()
        runCatching { JSONObject(unwrapped) }.getOrNull()?.let { return it }
        val array = runCatching { JSONArray(unwrapped) }.getOrNull()
        if (array != null) {
            val properties = schema.optJSONObject("properties") ?: JSONObject()
            val list = properties.keys().asSequence().firstOrNull { properties.optJSONObject(it)?.optString("type") == "array" }
            return JSONObject().put(list ?: "items", array)
        }
        throw IllegalArgumentException("could not parse a JSON object")
    }
}

/**
 * Caps tool output, keeping the start and the end: the start says what it is, and the end often holds the total or the error.
 * This follows oppi, but keeps more of the start, because pages and documents matter there most.
 */
class ToolOutputBudget(
    private val defaultCharacters: Int = 8_000,
    private val maxCharacters: Int = 48_000,
) {
    fun limit(output: String, contextTokens: Int?): String {
        val budget = (contextTokens?.coerceAtLeast(512)?.let { it * 2 } ?: defaultCharacters).coerceIn(1_024, maxCharacters)
        if (output.length <= budget) return output
        val head = budget * 2 / 3
        val tail = output.length - (budget - head)
        // Cut at a line end when one is near, and never inside a character pair.
        val headEnd = output.lastIndexOf('\n', head).takeIf { it > head / 2 } ?: if (output[head].isLowSurrogate()) head - 1 else head
        val tailStart = output.indexOf('\n', tail).takeIf { it >= 0 && it - tail < (budget - head) / 2 } ?: if (output[tail].isLowSurrogate()) tail + 1 else tail
        return output.take(headEnd) + "\n[... ${tailStart - headEnd} of ${output.length} characters left out. Ask for a smaller part to see them. ...]\n" + output.drop(tailStart).trimStart('\n')
    }
}
