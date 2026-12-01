package dev.natter.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

data class ChatTurn(val role: String, val content: String)
data class ContextUsage(val promptTokens: Int, val contextLength: Int)

interface InferenceBackend {
    suspend fun listModels(): List<String>

    suspend fun streamChat(
        model: String,
        turns: List<ChatTurn>,
        onToken: suspend (String) -> Unit,
    ): ContextUsage?
}

class OllamaBackend(private val endpoint: String) : InferenceBackend {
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
        onToken: suspend (String) -> Unit,
    ): ContextUsage? = withContext(Dispatchers.IO) {
        val base = validateEndpoint(endpoint)
        val messages = JSONArray().apply {
            turns.forEach { turn ->
                put(JSONObject().put("role", turn.role).put("content", turn.content))
            }
        }
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", true)

        val connection = openConnection("$base/api/chat", "POST").apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        var promptTokens: Int? = null
        try {
            connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload.toString()) }
            val status = connection.responseCode
            if (status !in 200..299) throw IOExceptionWithResponse(status, responseText(connection))

            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    val event = JSONObject(line)
                    val serverError = event.optString("error")
                    if (serverError.isNotBlank()) throw java.io.IOException(serverError)
                    val chunk = event.optJSONObject("message")?.optString("content").orEmpty()
                    if (chunk.isNotEmpty()) onToken(chunk)
                    if (event.optBoolean("done")) {
                        promptTokens = event.optInt("prompt_eval_count").takeIf { it > 0 }
                        break
                    }
                }
            }
        } finally {
            connection.disconnect()
        }

        val contextLength = getRunningContextLength(base, model)
        val usedTokens = promptTokens
        if (usedTokens == null || contextLength == null) null else ContextUsage(usedTokens, contextLength)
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
        if (status !in 200..299) throw IOExceptionWithResponse(status, responseText(connection))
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

private class IOExceptionWithResponse(code: Int, response: String) :
    java.io.IOException("Ollama returned HTTP $code${if (response.isBlank()) "" else ": $response"}")
