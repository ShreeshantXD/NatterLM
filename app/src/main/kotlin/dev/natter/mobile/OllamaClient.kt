package dev.natter.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.Flow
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
import java.io.IOException
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.TimeUnit

data class BackendToolCall(val id: String, val name: String, val arguments: String)
data class ChatTurn(
    val role: String,
    val content: String,
    val imagePaths: List<String> = emptyList(),
    val toolCalls: List<BackendToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val thinking: String = "",
)
data class ContextUsage(val promptTokens: Int, val contextLength: Int)
data class ThinkingOption(val value: String, val label: String)
data class ThinkingControls(
    val supported: Boolean = false,
    val options: List<ThinkingOption> = emptyList(),
    val defaultValue: String? = null,
    val defaultLabel: String = "Provider default",
)

interface InferenceBackend {
    suspend fun listModels(): List<String>

    suspend fun thinkingControls(model: String): ThinkingControls = ThinkingControls()

    /** Loads the model ahead of the first message, where that is something the app can do. */
    suspend fun warmUp(model: String) = Unit

    /** How much the model can read, as far as is known. It decides how long tool results may be. */
    suspend fun contextTokens(model: String): Int? = 16_000

    suspend fun streamChat(
        model: String,
        turns: List<ChatTurn>,
        thinkingEffort: String? = null,
        onThinking: suspend (String) -> Unit = {},
        toolDefinitions: JSONArray = JSONArray(),
        onToolCall: suspend (BackendToolCall) -> Unit = {},
        onToken: suspend (String) -> Unit,
    ): ContextUsage?
}

class OllamaBackend(
    private val endpoint: String,
    private val contextWindowOverride: Int? = null,
) : InferenceBackend {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        // Generation can pause for a long time while a laptop loads or evaluates a model.
        // Do not turn a slow-but-live local inference into an app-imposed disconnect.
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val base = validateEndpoint(endpoint)
        val connection = openConnection("$base/api/tags", "GET")
        try {
            val body = readResponse(connection)
            val models = JSONObject(body).optJSONArray("models") ?: JSONArray()
            buildList {
                for (index in 0 until models.length()) {
                    val name = models.optJSONObject(index)?.optString("name")
                    if (!name.isNullOrBlank()) add(name)
                }
            }
        } finally {
            connection.disconnect()
        }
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
        val base = validateEndpoint(endpoint)
        var imageCount = 0
        var imageCharacters = 0
        val payload = withContext(Dispatchers.IO) {
            val messages = JSONArray().apply {
                turns.forEach { turn ->
                    val message = JSONObject().put("role", turn.role).put("content", turn.content)
                    turn.toolName?.let { message.put("tool_name", it) }
                    turn.toolCallId?.let { message.put("tool_call_id", it) }
                    if (turn.thinking.isNotEmpty()) message.put("thinking", turn.thinking)
                    if (turn.toolCalls.isNotEmpty()) message.put("tool_calls", JSONArray().apply {
                        turn.toolCalls.forEach { call ->
                            val argsJson = runCatching { JSONObject(call.arguments) }.getOrElse { JSONObject() }
                            put(JSONObject().put("function", JSONObject().put("name", call.name).put("arguments", argsJson)))
                        }
                    })
                    if (turn.imagePaths.isNotEmpty()) {
                        message.put("images", JSONArray().apply {
                            turn.imagePaths.forEach { path ->
                                val image = File(path)
                                if (!image.isFile) throw IOException("An attached image is no longer available. Remove it and attach it again.")
                                put(java.util.Base64.getEncoder().encodeToString(image.readBytes()).also { imageCount++; imageCharacters += it.length })
                            }
                        })
                    }
                    put(message)
                }
            }
            JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("stream", true)
                .apply {
                    if (toolDefinitions.length() > 0) put("tools", toolDefinitions)
                    thinkingEffort?.let { effort ->
                        put("think", when (effort.lowercase()) {
                            "true" -> true
                            "false" -> false
                            else -> effort
                        })
                    }
                }
        }

        withContext(Dispatchers.IO) {
            val needed = estimatedTokens(payload.toString().length - imageCharacters, imageCount)
            contextFor(base, model, needed)?.let { payload.put("options", JSONObject().put("num_ctx", it)) }
        }

        var promptTokens: Int? = null
        streamEvents(base, payload).collect { event ->
            event.thinking?.takeIf(String::isNotEmpty)?.let { onThinking(it) }
            event.toolCalls.forEach { onToolCall(it) }
            if (!event.token.isNullOrEmpty()) onToken(event.token)
            if (event.done) promptTokens = event.promptTokens
        }

        val contextLength = withContext(Dispatchers.IO) { getRunningContextLength(base, model) }
        val usedTokens = promptTokens
        return if (usedTokens == null || contextLength == null) null else ContextUsage(usedTokens, contextLength)
    }

    override suspend fun warmUp(model: String) = withContext(Dispatchers.IO) {
        load(validateEndpoint(endpoint), model)
        Unit
    }

    override suspend fun contextTokens(model: String): Int? = withContext(Dispatchers.IO) {
        contextWindowOverride?.takeIf { it > 0 } ?: getRunningContextLength(validateEndpoint(endpoint), model)
    }

    /** Loads the model if it is not running, and returns the context length it runs with. */
    private fun load(base: String, model: String): Int? {
        getRunningContextLength(base, model)?.let { return it }
        // Models that run on Ollama's servers are never loaded here.
        if (model.endsWith("cloud")) return null
        val body = JSONObject().put("model", model).put("stream", false)
        contextWindowOverride?.takeIf { it > 0 }?.let { body.put("options", JSONObject().put("num_ctx", it)) }
        return runCatching { post("$base/api/generate", body, readTimeout = 180_000) }.getOrNull()?.let { getRunningContextLength(base, model) }
    }

    /**
     * Ollama silently drops the start of a prompt that does not fit, instructions and tools first. So the length in use is kept
     * while it is enough, and raised when a chat outgrows it. It is always sent, because leaving it out reloads the model.
     */
    private fun contextFor(base: String, model: String, needed: Int): Int? {
        contextWindowOverride?.takeIf { it > 0 }?.let { return it }
        val current = load(base, model) ?: return null
        if (needed <= current) return current
        val longest = runCatching { post("$base/api/show", JSONObject().put("model", model)) }.getOrNull()?.optJSONObject("model_info")
            ?.let { info -> info.keys().asSequence().firstOrNull { it.endsWith(".context_length") }?.let(info::optInt) }?.takeIf { it > 0 }
        return largerContext(needed, current, longest)
    }

    private fun post(address: String, body: JSONObject, readTimeout: Int = 12_000): JSONObject {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6_000
            this.readTimeout = readTimeout
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            return JSONObject(readResponse(connection))
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun thinkingControls(model: String): ThinkingControls = withContext(Dispatchers.IO) {
        val base = validateEndpoint(endpoint)
        try {
            val metadata = post("$base/api/show", JSONObject().put("model", model)).optJSONObject("thinking") ?: return@withContext ThinkingControls()
            val values = metadata.optJSONArray("values") ?: return@withContext ThinkingControls()
            val options = buildList {
                for (index in 0 until values.length()) {
                    when (val value = values.opt(index)) {
                        is Boolean -> add(ThinkingOption(value.toString(), if (value) "On" else "Off"))
                        is String -> value.takeIf(String::isNotBlank)?.let { add(ThinkingOption(it, it.replaceFirstChar(Char::uppercase))) }
                    }
                }
            }.distinctBy(ThinkingOption::value)
            val supported = options.isNotEmpty() && !(options.size == 1 && options.single().value == "false")
            val default = metadata.opt("default")?.let { if (it == JSONObject.NULL) null else it.toString() }
            ThinkingControls(
                supported = supported,
                options = options,
                defaultValue = default,
                defaultLabel = default?.let { "Model default (${when (it) { "true" -> "on"; "false" -> "off"; else -> it }})" } ?: "Model default",
            )
        } catch (_: Exception) {
            ThinkingControls()
        }
    }

    private fun streamEvents(base: String, payload: JSONObject): Flow<ChatStreamEvent> = callbackFlow {
        val request = Request.Builder()
            .url("$base/api/chat")
            .header("Accept", "application/x-ndjson")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val call = httpClient.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!response.isSuccessful) {
                        close(OllamaHttpException(response.code, response.body?.string().orEmpty()))
                        return
                    }

                    val source = response.body?.source()
                    if (source == null) {
                        close(IOException("Ollama returned an empty response."))
                        return
                    }

                    try {
                        var completed = false
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (line.isBlank()) continue
                            val event = JSONObject(line)
                            val serverError = event.optNonNullString("error")
                            if (serverError != null && serverError.isNotBlank()) {
                                close(IOException(serverError))
                                return
                            }

                            val messageObj = event.optJSONObject("message")
                            val token = messageObj?.optNonNullString("content").orEmpty()
                            val toolCalls = messageObj?.optJSONArray("tool_calls")?.let { calls ->
                                buildList {
                                    for (index in 0 until calls.length()) {
                                        val callObj = calls.optJSONObject(index) ?: continue
                                        val function = callObj.optJSONObject("function") ?: continue
                                        val args = function.opt("arguments")
                                        val callId = callObj.optNonNullString("id")?.takeIf(String::isNotBlank) ?: "call-${java.util.UUID.randomUUID()}"
                                        val callName = function.optNonNullString("name").orEmpty()
                                        if (callName.isBlank()) continue
                                        add(BackendToolCall(
                                            id = callId,
                                            name = callName,
                                            arguments = if (args is JSONObject) args.toString() else args?.takeIf { it != JSONObject.NULL }?.toString() ?: "{}",
                                        ))
                                    }
                                }
                            }.orEmpty()
                            if (toolCalls.isNotEmpty() && trySend(ChatStreamEvent(toolCalls = toolCalls)).isFailure) {
                                call.cancel(); return
                            }
                            val thinking = messageObj?.optNonNullString("thinking")?.takeIf(String::isNotEmpty)
                            if (thinking != null && trySend(ChatStreamEvent(thinking = thinking)).isFailure) {
                                call.cancel()
                                return
                            }
                            if (token.isNotEmpty() && trySend(ChatStreamEvent(token = token)).isFailure) {
                                call.cancel()
                                return
                            }
                            if (event.optBoolean("done")) {
                                val promptTokens = event.optInt("prompt_eval_count").takeIf { it > 0 }
                                trySend(ChatStreamEvent(done = true, promptTokens = promptTokens))
                                completed = true
                                close()
                                return
                            }
                        }
                        if (!completed) close(IOException("Ollama ended the reply before marking it complete. You can retry."))
                    } catch (exception: Exception) {
                        close(exception)
                    }
                }
            }
        })

        awaitClose { call.cancel() }
    }.buffer(Channel.UNLIMITED)

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private fun getRunningContextLength(base: String, model: String): Int? {
        val connection = openConnection("$base/api/ps", "GET")
        return try {
            val body = readResponse(connection)
            val running = JSONObject(body).optJSONArray("models") ?: JSONArray()
            (0 until running.length())
                .mapNotNull { running.optJSONObject(it) }
                .firstOrNull { it.optString("name") == model || it.optString("model") == model }
                ?.optInt("context_length")
                ?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun validateEndpoint(raw: String): String {
        val uri = try {
            URI(raw.trim().trimEnd('/'))
        } catch (_: Exception) {
            throw IllegalArgumentException("Enter a valid local address, such as http://192.168.1.20:11434")
        }

        val host = uri.host?.lowercase()
            ?: throw IllegalArgumentException("Enter the laptop's local IP address or .local hostname")
        if (uri.scheme != "http") throw IllegalArgumentException("Use http for a local Ollama address")
        if (uri.userInfo != null || uri.query != null || uri.fragment != null || uri.path.isNotEmpty()) {
            throw IllegalArgumentException("Enter only the server address, without a path or credentials")
        }
        if (!isLocalHost(host)) {
            throw IllegalArgumentException("Natter only connects to private-network addresses; internet hosts are blocked")
        }

        val port = if (uri.port == -1) 11434 else uri.port
        if (port !in 1..65535) throw IllegalArgumentException("Enter a valid port number")
        return "http://$host:$port"
    }

    private fun isLocalHost(host: String): Boolean {
        if (host.endsWith(".local")) return true
        val octets = host.split('.')
        if (octets.size != 4) return false
        val address = octets.map { it.toIntOrNull()?.takeIf { value -> value in 0..255 } ?: return false }
        return address[0] == 10 ||
            address[0] == 192 && address[1] == 168 ||
            address[0] == 172 && address[1] in 16..31 ||
            address[0] == 169 && address[1] == 254
    }

    private fun openConnection(address: String, method: String): HttpURLConnection {
        return (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 6_000
            readTimeout = 60_000
            setRequestProperty("Accept", if (method == "POST") "application/x-ndjson" else "application/json")
        }
    }

    private fun readResponse(connection: HttpURLConnection): String {
        val status = connection.responseCode
        if (status !in 200..299) throw OllamaHttpException(status, responseText(connection))
        return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun responseText(connection: HttpURLConnection): String {
        return try {
            connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}

/** A careful guess at the tokens a request needs, with room for the reply. */
internal fun estimatedTokens(characters: Int, images: Int): Int = characters / 3 + images * 1_200 + 3_000

// shortcut: 32k is what most laptops can hold, ask for the free memory if people need longer chats.
internal fun largerContext(needed: Int, current: Int, longest: Int?): Int {
    val step = generateSequence(4_096) { it * 2 }.first { it >= needed || it >= 32_768 }
    return maxOf(current, minOf(step, longest ?: step))
}

internal class OllamaHttpException(
    val statusCode: Int,
    response: String,
) : java.io.IOException("Ollama returned HTTP $statusCode${if (response.isBlank()) "" else ": ${response.take(4_000)}"}") {
    val responseBody: String = response.take(4_000)
}

private fun JSONObject.optNonNullString(key: String): String? =
    if (isNull(key)) null else optString(key)

private data class ChatStreamEvent(
    val token: String? = null,
    val thinking: String? = null,
    val toolCalls: List<BackendToolCall> = emptyList(),
    val done: Boolean = false,
    val promptTokens: Int? = null,
)
