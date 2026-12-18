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

    fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest =
        ToolApprovalRequest(name, "Approve $name?", arguments.toString().take(240))

    suspend fun execute(context: ToolContext, arguments: JSONObject): String
}

/** Shared registry/dispatch boundary for normal chat and the agent. */
class ToolRuntime(
    tools: Collection<Tool>,
    private val authorize: suspend (Tool, ToolContext, JSONObject) -> Boolean = { tool, _, _ -> tool.permission == ToolPermission.ALLOW },
    private val outputBudget: ToolOutputBudget = ToolOutputBudget(),
) {
    private val toolsByName = tools.associateBy(Tool::name)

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

    suspend fun execute(context: ToolContext, call: ToolCall): ToolResult {
        val tool = toolsByName[call.name]
            ?: return ToolResult(call.id, call.name, "Unknown tool '${call.name}'. Available tools: ${toolsByName.keys.sorted().joinToString()}", true)
        val arguments = runCatching { ToolInputRepair.parse(call.arguments, tool.inputSchema) }
            .getOrElse { return ToolResult(call.id, call.name, "Invalid arguments: ${it.message ?: "expected a JSON object matching the tool schema"}", true) }
        if (tool.permission == ToolPermission.DENY) {
            return ToolResult(call.id, call.name, "Tool '${tool.name}' is disabled.", true)
        }
        val approved = try {
            authorize(tool, context, arguments)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return ToolResult(call.id, call.name, "Cannot prepare '${tool.name}': ${failure.message ?: failure.javaClass.simpleName}", true)
        }
        if (!approved) return ToolResult(call.id, call.name, "Permission denied by user. Do not retry this mutation without explicit instructions.", true)
        return try {
            val raw = withContext(Dispatchers.IO) { tool.execute(context, arguments) }
            ToolResult(call.id, call.name, outputBudget.limit(raw, context.modelContextTokens))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ToolResult(call.id, call.name, "Tool failed: ${failure.message ?: failure.javaClass.simpleName}", true)
        }
    }
}

/** Repairs common JSON type drift, then validates required fields and property types. */
object ToolInputRepair {
    fun parse(raw: String, schema: JSONObject): JSONObject {
        val parsed = parseObject(raw)
        val properties = schema.optJSONObject("properties") ?: JSONObject()
        for (key in properties.keys()) {
            if (!parsed.has(key) || parsed.isNull(key)) continue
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
        }
        val required = schema.optJSONArray("required") ?: JSONArray()
        for (index in 0 until required.length()) {
            val key = required.optString(index)
            require(parsed.has(key) && !parsed.isNull(key)) { "missing required field '$key'" }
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

    private fun parseObject(raw: String): JSONObject {
        val trimmed = raw.trim()
        runCatching { JSONObject(trimmed) }.getOrNull()?.let { return it }
        val unwrapped = trimmed.removeSurrounding("\u0060\u0060\u0060json", "\u0060\u0060\u0060").trim()
        runCatching { JSONObject(unwrapped) }.getOrNull()?.let { return it }
        val array = runCatching { JSONArray(unwrapped) }.getOrNull()
        if (array != null) return JSONObject().put("items", array)
        throw IllegalArgumentException("could not parse a JSON object")
    }
}

/** Caps tool output by bytes and lines, with room reserved for a continuation hint. */
class ToolOutputBudget(
    private val defaultBytes: Int = 8_000,
    private val maxBytes: Int = 48_000,
    private val maxLines: Int = 400,
) {
    fun limit(output: String, contextTokens: Int?): String {
        val byteBudget = (contextTokens?.coerceAtLeast(512)?.let { it * 2 } ?: defaultBytes).coerceIn(1_024, maxBytes)
        val lines = output.lineSequence().take(maxLines + 1).toList()
        val lineTrimmed = lines.size > maxLines
        val candidate = lines.take(maxLines).joinToString("\n")
        val bytes = candidate.toByteArray(Charsets.UTF_8)
        if (!lineTrimmed && bytes.size <= byteBudget) return output
        val truncated = if (bytes.size <= byteBudget) candidate else String(bytes, 0, safeUtf8Prefix(bytes, byteBudget - 128), Charsets.UTF_8)
        return "$truncated\n[Output truncated. Request a smaller page or continue from the reported offset.]"
    }

    private fun safeUtf8Prefix(bytes: ByteArray, limit: Int): Int {
        var end = limit.coerceAtLeast(0).coerceAtMost(bytes.size)
        while (end > 0 && (bytes[end - 1].toInt() and 0xC0) == 0x80) end--
        if (end > 0) {
            val lead = bytes[end - 1].toInt() and 0xFF
            val width = when {
                lead and 0x80 == 0 -> 1
                lead and 0xE0 == 0xC0 -> 2
                lead and 0xF0 == 0xE0 -> 3
                lead and 0xF8 == 0xF0 -> 4
                else -> 1
            }
            if (end - 1 + width > limit) end--
        }
        return end
    }
}
