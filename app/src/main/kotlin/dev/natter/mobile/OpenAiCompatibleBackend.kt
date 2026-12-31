package dev.natter.mobile

import dev.natter.mobile.online.FREE_LIMIT_MESSAGE
import dev.natter.mobile.online.builtInModels
import dev.natter.mobile.online.freeModelIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Base64
import java.util.concurrent.TimeUnit

private val OPENCODE_FREE_MODELS = setOf("big-pickle", "grok-code", "beam-contributor")

internal fun isOpenCodeHost(endpoint: String): Boolean =
    runCatching { URI(endpoint.trim()).host?.lowercase() }.getOrNull().let { it == "opencode.ai" || it?.endsWith(".opencode.ai") == true }

/**
 * OpenCode does not let apps give their users its free models, so they are hidden and refused, also with a key.
 * shortcut: its list has no prices, so this goes by name, add new names that don't end in "-free" by hand.
 */
internal fun isOpenCodeFreeModel(endpoint: String, model: String): Boolean =
    isOpenCodeHost(endpoint) && model.substringAfterLast('/').lowercase().let { it.endsWith("-free") || it in OPENCODE_FREE_MODELS }

/** Client for providers that implement the OpenAI /v1/models and /v1/chat/completions APIs. */
class OpenAiCompatibleBackend(
    endpoint: String,
    private val apiKey: String,
    private val supportsReasoningEffort: Boolean = false,
    /** Known only for a model that runs on this phone; then the reply also reports how full the context is. */
    private val contextLength: Int? = null,
    private val extraFields: JSONObject = JSONObject(),
    private val freeOnly: Boolean = false,
    /** Why nothing may be sent right now, or null. */
    private val refusal: () -> String? = { null },
) : InferenceBackend {
    /** The free models as last listed, and when; a free-only provider sends to nothing else. */
    @Volatile private var free: Pair<Set<String>, Long>? = null
    private val baseUrl = normalizeOpenAiEndpoint(endpoint)

    /** Some services reject this field, so it goes back only to one that sent it. */
    @Volatile private var sendsReasoningContent = false
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        // A proxy set for the Wi-Fi must not get to see, or break, traffic inside the phone.
        .apply { if (URI(baseUrl).host == "127.0.0.1") proxy(java.net.Proxy.NO_PROXY) }
        .build()

    override suspend fun listModels(): List<String> = withContext(kotlinx.coroutines.Dispatchers.IO) {
        val request = request("$baseUrl/models").get().build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) builtInModels(baseUrl, response.code)?.let { return@use it }
            if (!response.isSuccessful) throw IOException("Provider returned HTTP ${response.code}: ${body.take(500)}")
            if (freeOnly) return@use freeModelIds(body).also { free = it.toSet() to System.nanoTime() }
            val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
            buildList { for (i in 0 until data.length()) data.optJSONObject(i)?.optString("id")?.takeIf(String::isNotBlank)?.let(::add) }.distinct().filterNot { isOpenCodeFreeModel(baseUrl, it) }
        }
    }

    override suspend fun thinkingControls(model: String): ThinkingControls = if (supportsReasoningEffort) {
        ThinkingControls(
            supported = true,
            options = listOf(
                ThinkingOption("none", "Off"),
                ThinkingOption("minimal", "Minimal"),
                ThinkingOption("low", "Low"),
                ThinkingOption("medium", "Medium"),
                ThinkingOption("high", "High"),
                ThinkingOption("xhigh", "Extra high"),
                ThinkingOption("max", "Max"),
            ),
            defaultLabel = "Provider default",
        )
    } else {
        ThinkingControls()
    }

    override suspend fun streamChat(
        model: String,
        turns: List<ChatTurn>,
        thinkingEffort: String?,
        onThinking: suspend (String) -> Unit,
        toolDefinitions: JSONArray,
        onToolCall: suspend (BackendToolCall) -> Unit,
        onToken: suspend (String) -> Unit,
    ): ContextUsage? {
        if (isOpenCodeFreeModel(baseUrl, model)) throw IOException("OpenCode's free models can't be used in this app. Choose another model.")
        refusal()?.let { throw IOException(it) }
        if (freeOnly) {
            // Asked again after a while, so a model that stopped being free is not sent from an old list.
            if (free?.let { System.nanoTime() - it.second < TimeUnit.MINUTES.toNanos(10) } != true) listModels()
            if (model !in free?.first.orEmpty()) throw IOException("This model isn't free any more, so choose another one. (Code: NOT-FREE)")
        }
        val messages = JSONArray()
        withContext(Dispatchers.IO) {
            turns.forEach { turn ->
                val content: Any = if (turn.imagePaths.isEmpty()) turn.content else JSONArray().apply {
                    put(JSONObject().put("type", "text").put("text", turn.content))
                    turn.imagePaths.forEach { path ->
                        val image = File(path)
                        if (!image.isFile) throw IOException("An attached image is no longer available. Remove it and attach it again.")
                        val mime = when (image.extension.lowercase()) { "png" -> "image/png"; "webp" -> "image/webp"; else -> "image/jpeg" }
                        val dataUrl = "data:$mime;base64,${Base64.getEncoder().encodeToString(image.readBytes())}"
                        put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", dataUrl)))
                    }
                }
                val message = JSONObject().put("role", turn.role).put("content", content)
                // Groq refuses messages with this field.
                turn.toolName?.takeUnless { URI(baseUrl).host == "api.groq.com" }?.let { message.put("name", it) }
                turn.toolCallId?.let { message.put("tool_call_id", it) }
                if (sendsReasoningContent && turn.thinking.isNotEmpty()) message.put("reasoning_content", turn.thinking)
                if (turn.toolCalls.isNotEmpty()) message.put("tool_calls", JSONArray().apply {
                    turn.toolCalls.forEach { call ->
                        put(JSONObject().put("id", call.id).put("type", "function")
                            .put("function", JSONObject().put("name", call.name).put("arguments", call.arguments)))
                    }
                })
                messages.put(message)
            }
        }
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", true)
            .apply {
                thinkingEffort?.takeIf { supportsReasoningEffort }?.let { put("reasoning_effort", it) }
                if (toolDefinitions.length() > 0) put("tools", toolDefinitions)
                if (contextLength != null) put("stream_options", JSONObject().put("include_usage", true))
                extraFields.keys().forEach { put(it, extraFields.get(it)) }
            }
        var used: Int? = null
        stream(payload).collect { event ->
            event.usedTokens?.let { used = it }
            event.thinking?.takeIf(String::isNotEmpty)?.let { onThinking(it) }
            event.toolCalls.forEach { onToolCall(it) }
            event.token?.takeIf(String::isNotEmpty)?.let { onToken(it) }
        }
        // OpenAI-compatible providers do not expose a standard model context limit.
        return contextLength?.let { length -> used?.let { ContextUsage(it, length) } }
    }

    private fun request(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }

    private fun stream(payload: JSONObject): Flow<ApiStreamEvent> = callbackFlow {
        val request = request("$baseUrl/chat/completions")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val call = client.newCall(request)
        val toolFragments = sortedMapOf<Int, OpenAiToolFragment>()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(e) }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!response.isSuccessful) {
                        if (freeOnly && response.code == 429) {
                            close(IOException(FREE_LIMIT_MESSAGE))
                            return
                        }
                        close(IOException("Provider returned HTTP ${response.code}: ${response.body?.string().orEmpty().take(500)}"))
                        return
                    }
                    val source = response.body?.source() ?: run { close(IOException("Provider returned an empty stream.")); return }
                    try {
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data == "[DONE]") {
                                toolFragments.values.forEach { fragment ->
                                    if (trySend(ApiStreamEvent(toolCalls = listOf(fragment.toCall()))).isFailure) call.cancel()
                                }
                                close(); return
                            }
                            val parsed = parseOpenAiSseDataLine(data, toolFragments) ?: continue
                            parsed.error?.let {
                                close(IOException(it))
                                return
                            }
                            if (parsed.reasoningContent) sendsReasoningContent = true
                            if (parsed.usedTokens != null) trySend(ApiStreamEvent(usedTokens = parsed.usedTokens))
                            if (parsed.thinking != null && trySend(ApiStreamEvent(thinking = parsed.thinking)).isFailure) {
                                call.cancel(); return
                            }
                            if (parsed.token != null && trySend(ApiStreamEvent(parsed.token)).isFailure) {
                                call.cancel(); return
                            }
                        }
                        toolFragments.values.forEach { fragment ->
                            if (trySend(ApiStreamEvent(toolCalls = listOf(fragment.toCall()))).isFailure) call.cancel()
                        }
                        close()
                    } catch (exception: Exception) { close(exception) }
                }
            }
        })
        awaitClose { call.cancel() }
    }.buffer(Channel.UNLIMITED)

    private data class ApiStreamEvent(
        val token: String? = null,
        val thinking: String? = null,
        val toolCalls: List<BackendToolCall> = emptyList(),
        val usedTokens: Int? = null,
    )

    private companion object { val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType() }
}

internal fun parseOpenAiSseDataLine(data: String, toolFragments: MutableMap<Int, OpenAiToolFragment>): OpenAiParsedDelta? {
    val json = runCatching { JSONObject(data) }.getOrNull() ?: return null
    val error = (json.optJSONObject("error")?.optNonNullString("message") ?: json.opt("error") as? String)?.takeIf { it.isNotBlank() }
    if (error != null) return OpenAiParsedDelta(error = error)
    val usedTokens = json.optJSONObject("usage")?.optInt("total_tokens")?.takeIf { it > 0 }
    val delta = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: return OpenAiParsedDelta(usedTokens = usedTokens)
    val deltas = delta.optJSONArray("tool_calls")
    if (deltas != null) {
        for (index in 0 until deltas.length()) {
            val item = deltas.optJSONObject(index) ?: continue
            val id = item.optNonNullString("id")?.takeIf(String::isNotBlank)
            // Some providers omit "index"; there, an unseen id starts the next call.
            val key = when {
                !item.isNull("index") -> item.optInt("index")
                id != null && toolFragments.values.none { it.id == id } -> toolFragments.size
                else -> (toolFragments.size - 1).coerceAtLeast(0)
            }
            val fragment = toolFragments.getOrPut(key) { OpenAiToolFragment() }
            id?.let { fragment.id = it }
            item.optJSONObject("function")?.let { function ->
                function.optNonNullString("name")?.takeIf(String::isNotBlank)?.let(fragment.name::append)
                function.optNonNullString("arguments")?.takeIf(String::isNotEmpty)?.let(fragment.arguments::append)
            }
        }
    }
    val token = delta.optNonNullString("content")?.takeIf { it.isNotEmpty() }
    val thinking = sequenceOf("reasoning_content", "thinking", "reasoning")
        .mapNotNull { field -> delta.optNonNullString(field) }
        .firstOrNull(String::isNotEmpty)
    return OpenAiParsedDelta(token = token, thinking = thinking, reasoningContent = !delta.optNonNullString("reasoning_content").isNullOrEmpty(), usedTokens = usedTokens)
}

internal data class OpenAiParsedDelta(
    val token: String? = null,
    val thinking: String? = null,
    val reasoningContent: Boolean = false,
    val error: String? = null,
    val usedTokens: Int? = null,
)

internal data class OpenAiToolFragment(
    var id: String = "",
    val name: StringBuilder = StringBuilder(),
    val arguments: StringBuilder = StringBuilder(),
) {
    fun toCall() = BackendToolCall(id.ifBlank { "call-${java.util.UUID.randomUUID()}" }, name.toString(), arguments.toString().ifBlank { "{}" })
}

private fun JSONObject.optNonNullString(key: String): String? =
    if (isNull(key)) null else optString(key)

private fun normalizeOpenAiEndpoint(raw: String): String {
    val uri = runCatching { URI(raw.trim().trimEnd('/')) }.getOrElse {
        throw IllegalArgumentException("Enter a valid provider base URL, for example https://api.example.com/v1")
    }
    val host = uri.host?.removePrefix("[")?.removeSuffix("]")?.lowercase() ?: throw IllegalArgumentException("Enter a valid provider hostname")
    val scheme = uri.scheme?.lowercase() ?: throw IllegalArgumentException("Provider URL must start with https://")
    if (uri.userInfo != null || uri.query != null || uri.fragment != null) throw IllegalArgumentException("Do not include credentials, query parameters, or fragments in the provider URL")
    if (scheme != "https" && !(scheme == "http" && isPrivateHost(host))) {
        throw IllegalArgumentException("Use HTTPS for hosted providers. HTTP is allowed only for a private-network endpoint.")
    }
    if (uri.port != -1 && uri.port !in 1..65535) throw IllegalArgumentException("Enter a valid provider port")
    val path = uri.path.trimEnd('/')
    val apiPath = if (path.isEmpty()) "/v1" else path
    val renderedHost = if (host.contains(':')) "[$host]" else host
    return "$scheme://$renderedHost${if (uri.port == -1) "" else ":${uri.port}"}$apiPath"
}

internal fun isPrivateHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".local")) return true
    val ipv6 = host.removePrefix("[").removeSuffix("]").lowercase()
    // The colon check keeps ordinary names such as fdic.gov from passing as IPv6 private addresses.
    if (ipv6.contains(':')) return ipv6 == "::1" || ipv6.startsWith("fc") || ipv6.startsWith("fd") || ipv6.startsWith("fe80:")
    val octets = host.split('.').map { it.toIntOrNull() ?: return false }
    if (octets.size != 4 || octets.any { it !in 0..255 }) return false
    return octets[0] == 10 || octets[0] == 192 && octets[1] == 168 || octets[0] == 172 && octets[1] in 16..31 || octets[0] == 127
}
