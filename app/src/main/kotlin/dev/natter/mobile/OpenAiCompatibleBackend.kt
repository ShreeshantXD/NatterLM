package dev.natter.mobile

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

/** Client for providers that implement the OpenAI /v1/models and /v1/chat/completions APIs. */
class OpenAiCompatibleBackend(
    endpoint: String,
    private val apiKey: String,
    private val supportsReasoningEffort: Boolean = false,
) : InferenceBackend {
    private val baseUrl = normalizeOpenAiEndpoint(endpoint)
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun listModels(): List<String> = withContext(kotlinx.coroutines.Dispatchers.IO) {
        val request = request("$baseUrl/models").get().build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Provider returned HTTP ${response.code}: ${body.take(500)}")
            val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
            buildList { for (i in 0 until data.length()) data.optJSONObject(i)?.optString("id")?.takeIf(String::isNotBlank)?.let(::add) }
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
        onToken: suspend (String) -> Unit,
    ): ContextUsage? {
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
                messages.put(JSONObject().put("role", turn.role).put("content", content))
            }
        }
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", true)
            .apply { thinkingEffort?.takeIf { supportsReasoningEffort }?.let { put("reasoning_effort", it) } }
        stream(payload).collect { event ->
            event.thinking?.takeIf(String::isNotEmpty)?.let { onThinking(it) }
            event.token?.takeIf(String::isNotEmpty)?.let { onToken(it) }
        }
        // OpenAI-compatible providers do not expose a standard model context limit.
        return null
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
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(e) }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!response.isSuccessful) {
                        close(IOException("Provider returned HTTP ${response.code}: ${response.body?.string().orEmpty().take(500)}"))
                        return
                    }
                    val source = response.body?.source() ?: run { close(IOException("Provider returned an empty stream.")); return }
                    try {
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data == "[DONE]") { close(); return }
                            val json = runCatching { JSONObject(data) }.getOrNull() ?: continue
                            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }?.let {
                                close(IOException(it))
                                return
                            }
                            val delta = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                            val token = delta?.optString("content")?.takeIf { it.isNotEmpty() }
                            val thinking = delta?.let { deltaObject ->
                                sequenceOf("reasoning_content", "thinking", "reasoning")
                                    .map { field -> deltaObject.optString(field) }
                                    .firstOrNull(String::isNotEmpty)
                            }
                            if (thinking != null && trySend(ApiStreamEvent(thinking = thinking)).isFailure) {
                                call.cancel(); return
                            }
                            if (token != null && trySend(ApiStreamEvent(token)).isFailure) {
                                call.cancel(); return
                            }
                        }
                        close()
                    } catch (exception: Exception) { close(exception) }
                }
            }
        })
        awaitClose { call.cancel() }
    }.buffer(Channel.UNLIMITED)

    private data class ApiStreamEvent(val token: String? = null, val thinking: String? = null)

    private companion object { val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType() }
}

private fun normalizeOpenAiEndpoint(raw: String): String {
    val uri = runCatching { URI(raw.trim().trimEnd('/')) }.getOrElse {
        throw IllegalArgumentException("Enter a valid provider base URL, for example https://api.example.com/v1")
    }
    val host = uri.host?.removePrefix("[")?.removeSuffix("]")?.lowercase() ?: throw IllegalArgumentException("Enter a valid provider hostname")
    val scheme = uri.scheme?.lowercase() ?: throw IllegalArgumentException("Provider URL must start with https://")
    if (uri.userInfo != null || uri.query != null || uri.fragment != null) throw IllegalArgumentException("Do not include credentials, query parameters, or fragments in the provider URL")
    if (scheme != "https" && !(scheme == "http" && isPrivateProviderHost(host))) {
        throw IllegalArgumentException("Use HTTPS for hosted providers. HTTP is allowed only for a private-network endpoint.")
    }
    if (uri.port != -1 && uri.port !in 1..65535) throw IllegalArgumentException("Enter a valid provider port")
    val path = uri.path.trimEnd('/')
    val apiPath = if (path.isEmpty()) "/v1" else path
    val renderedHost = if (host.contains(':')) "[$host]" else host
    return "$scheme://$renderedHost${if (uri.port == -1) "" else ":${uri.port}"}$apiPath"
}

private fun isPrivateProviderHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".local")) return true
    val ipv6 = host.removePrefix("[").removeSuffix("]").lowercase()
    if (ipv6 == "::1" || ipv6.startsWith("fc") || ipv6.startsWith("fd") || ipv6.startsWith("fe80:")) return true
    val octets = host.split('.').map { it.toIntOrNull() ?: return false }
    if (octets.size != 4 || octets.any { it !in 0..255 }) return false
    return octets[0] == 10 || octets[0] == 192 && octets[1] == 168 || octets[0] == 172 && octets[1] in 16..31 || octets[0] == 127
}
