package dev.natter.mobile.opencode

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class OpencodeSession(
    val id: String,
    val title: String,
    val agent: String,
    val model: String,
    val updated: Long,
    /** While an undo is in place, the first message it hides. */
    val undoneFrom: String = "",
)

data class OpencodeAgent(
    val id: String,
    val name: String,
    val description: String,
    val mode: String,
)

data class OpencodeModel(
    val id: String,
    val providerID: String,
    val name: String,
    /** How many tokens the model can read, 0 when unknown. */
    val context: Int = 0,
    /** Thinking levels. */
    val variants: List<String> = emptyList(),
)

data class OpencodeCommand(
    val name: String,
    val description: String,
    /** Runs as soon as it is picked, because it needs no text. */
    val instant: Boolean = false,
)

data class OpencodePermission(
    val id: String,
    val sessionId: String,
    val action: String,
    val resources: String,
    val message: String,
)

data class OpencodeMessagePart(
    val type: String,
    val text: String = "",
    val name: String = "",
    val status: String = "",
    val input: String = "",
    val output: String = "",
)

data class OpencodeMessage(
    val id: String,
    val role: String,
    val text: String,
    val parts: List<OpencodeMessagePart> = emptyList(),
    val error: String = "",
    val created: Long = 0L,
    /** Everything the model read and wrote for this message. */
    val tokens: Int = 0,
)

/** One question of a form the agent is waiting on. */
data class OpencodeFormField(
    val key: String,
    val title: String,
    val description: String,
    val type: String,
    val required: Boolean,
    val options: List<Pair<String, String>>,
    val custom: Boolean,
    val default: String,
)

data class OpencodeForm(val id: String, val sessionId: String, val title: String, val fields: List<OpencodeFormField>)

internal fun parseForm(item: JSONObject, sessionId: String): OpencodeForm? {
    val id = item.optString("id").ifBlank { return null }
    return OpencodeForm(
        id, item.optString("sessionID").ifBlank { sessionId }, item.optString("title"),
        item.optJSONArray("fields").objects().mapNotNull { field ->
            val key = field.optString("key").ifBlank { return@mapNotNull null }
            OpencodeFormField(
                key, field.optString("title").ifBlank { key }, field.optString("description"), field.optString("type", "string"), field.optBoolean("required"),
                field.optJSONArray("options").objects().map { option ->
                    val value = option.optString("value")
                    value to listOf(option.optString("label").ifBlank { value }, option.optString("description")).filter(String::isNotBlank).joinToString(": ")
                },
                field.optBoolean("custom"),
                field.opt("default")?.takeIf { it != JSONObject.NULL }?.let { value ->
                    if (value is JSONArray) (0 until value.length()).joinToString("\n") { value.optString(it) } else value.toString()
                }.orEmpty(),
            )
        },
    )
}

/** The answer in the types the runtime checks for; null while a required field is empty or a number cannot be read. */
internal fun formAnswer(form: OpencodeForm, values: Map<String, String>): JSONObject? {
    val answer = JSONObject()
    for (field in form.fields) {
        val value = values[field.key].orEmpty().trim()
        if (value.isEmpty()) {
            if (field.required && field.type != "external") return null
            continue
        }
        answer.put(
            field.key,
            when (field.type) {
                "integer" -> value.toLongOrNull() ?: return null
                "number" -> value.toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null
                "boolean" -> value.toBoolean()
                "multiselect" -> JSONArray(value.lines().filter(String::isNotBlank))
                else -> value
            },
        )
    }
    return answer
}

internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

internal fun messageTokens(tokens: JSONObject?): Int {
    if (tokens == null) return 0
    val cache = tokens.optJSONObject("cache")
    return tokens.optInt("input") + tokens.optInt("output") + tokens.optInt("reasoning") + (cache?.optInt("read") ?: 0) + (cache?.optInt("write") ?: 0)
}

/** The runtime notes a failure on the reply and again when it goes idle. */
internal fun List<OpencodeMessage>.withoutRepeatedErrors(): List<OpencodeMessage> =
    filterIndexed { index, message -> message.role != "idle" || getOrNull(index - 1)?.error.isNullOrBlank() }

/** What is left to show while an undo is in place. */
internal fun List<OpencodeMessage>.before(undoneFrom: String): List<OpencodeMessage> {
    val end = if (undoneFrom.isEmpty()) -1 else indexOfFirst { it.id == undoneFrom }
    return if (end < 0) this else take(end)
}

internal const val UNTITLED = "New session"

/** Text the agent is writing now, which the message list does not hold until that part has ended. */
internal data class OpencodeLiveText(val messageId: String, val text: String)

internal fun assistantText(parts: List<OpencodeMessagePart>): String =
    parts.filter { it.type == "text" }.joinToString("\n") { it.text }.trim()

/** Puts the live text into its own message, so nothing moves when the finished message replaces it. */
internal fun List<OpencodeMessage>.withLiveText(live: OpencodeLiveText?): List<OpencodeMessage> {
    if (live == null || live.text.isBlank()) return this
    val livePart = OpencodeMessagePart(type = "text", text = live.text)
    val index = indexOfLast { it.id == live.messageId }
    if (index < 0) {
        return this + OpencodeMessage(id = live.messageId, role = "assistant", text = live.text.trim(), parts = listOf(livePart))
    }
    val message = this[index]
    // The runtime adds an empty text part when it starts writing one.
    val started = message.parts.indexOfLast { it.type == "text" }.takeIf { it >= 0 && live.text.startsWith(message.parts[it].text) }
    val parts = if (started == null) message.parts + livePart else message.parts.toMutableList().apply { this[started] = livePart }
    return toMutableList().apply { this[index] = message.copy(text = assistantText(parts), parts = parts) }
}

data class OpencodeEvent(val event: String, val data: JSONObject)

class OpencodeClient(baseUrl: String, password: String) {
    private val cleanBase = baseUrl.trimEnd('/')
    private val auth = Credentials.basic("opencode", password)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val patientClient = httpClient.newBuilder().readTimeout(5, TimeUnit.MINUTES).build()

    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    suspend fun info(): JSONObject = getJson("/api/info")

    suspend fun agents(): List<OpencodeAgent> = withContext(Dispatchers.IO) {
        val array = getJson("/api/agent").optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optBoolean("hidden", false)) continue
                val id = item.optString("id")
                if (id.isBlank()) continue
                add(
                    OpencodeAgent(
                        id = id,
                        name = item.optString("name").ifBlank { id },
                        description = item.optString("description"),
                        mode = item.optString("mode"),
                    ),
                )
            }
        }
    }

    suspend fun commands(): List<OpencodeCommand> = withContext(Dispatchers.IO) {
        val array = getJson("/api/command").optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val name = item.optString("name").trim().removePrefix("/")
                if (name.isBlank()) continue
                add(OpencodeCommand(name = name, description = item.optString("description")))
            }
        }
    }

    suspend fun runCommand(sessionId: String, name: String, text: String) {
        withContext(Dispatchers.IO) {
            postJson(
                "/api/session/${enc(sessionId)}/command",
                JSONObject().put("name", name).put("text", text),
            )
        }
    }

    suspend fun defaultModel(): OpencodeModel? = withContext(Dispatchers.IO) {
        val item = getJson("/api/model/default").optJSONObject("data") ?: return@withContext null
        parseModel(item)
    }

    suspend fun models(): List<OpencodeModel> = withContext(Dispatchers.IO) {
        val array = getJson("/api/model").optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val type = item.optString("type")
                if (type.isNotBlank() && type != "chat") continue
                parseModel(item)?.let { add(it) }
            }
        }
    }

    suspend fun setModel(sessionId: String, model: OpencodeModel, variant: String = "") {
        withContext(Dispatchers.IO) {
            postJson(
                "/api/session/${enc(sessionId)}/model",
                JSONObject().put(
                    "model",
                    JSONObject()
                        .put("id", model.id)
                        .put("providerID", model.providerID)
                        .apply { if (variant in model.variants) put("variant", variant) },
                ),
            )
        }
    }

    suspend fun setAgent(sessionId: String, agent: String) {
        withContext(Dispatchers.IO) {
            postJson("/api/session/${enc(sessionId)}/agent", JSONObject().put("agent", agent))
        }
    }

    suspend fun sessions(directory: String? = null, limit: Int = 50): List<OpencodeSession> = withContext(Dispatchers.IO) {
        val path = buildString {
            append("/api/session?limit=$limit&order=desc")
            if (!directory.isNullOrBlank()) append("&directory=").append(enc(directory))
        }
        val array = getJson(path).optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(parseSession(item))
            }
        }
    }

    suspend fun activeSessions(): List<String> = withContext(Dispatchers.IO) {
        val data = getJson("/api/session/active").optJSONObject("data") ?: JSONObject()
        data.keys().asSequence().toList()
    }

    suspend fun createSession(agent: String? = null, model: OpencodeModel? = null, variant: String = ""): OpencodeSession =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
            if (!agent.isNullOrBlank()) body.put("agent", agent)
            if (model != null) {
                body.put(
                    "model",
                    JSONObject()
                        .put("id", model.id)
                        .put("providerID", model.providerID)
                        .apply { if (variant in model.variants) put("variant", variant) },
                )
            }
            val data = postJson("/api/session", body).optJSONObject("data")
                ?: throw IOException("NatterCode returned no session")
            parseSession(data)
        }

    suspend fun messages(sessionId: String): List<OpencodeMessage> = withContext(Dispatchers.IO) {
        val array = getJson("/api/session/${enc(sessionId)}/message?order=desc&limit=200")
            .optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                parseMessage(item)?.let { add(it) }
            }
        }.asReversed().withoutRepeatedErrors()
    }

    suspend fun prompt(sessionId: String, text: String) {
        withContext(Dispatchers.IO) {
            postJson("/api/session/${enc(sessionId)}/prompt", JSONObject().put("text", text))
        }
    }

    /** Everything without its own function: `path` starts after `/api/`. [patient] calls wait for a model. */
    suspend fun call(method: String, path: String, body: JSONObject? = null, patient: Boolean = false): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$cleanBase/api/$path")
            .header("Authorization", auth)
            .header("Accept", "application/json")
            .method(method, body?.toString()?.toRequestBody(JSON_MEDIA_TYPE) ?: if (method == "POST" || method == "PATCH") "{}".toRequestBody(JSON_MEDIA_TYPE) else null)
            .build()
        executeJson(request, if (patient) patientClient else httpClient)
    }

    suspend fun session(sessionId: String, method: String, action: String, body: JSONObject? = null, patient: Boolean = false): JSONObject =
        call(method, "session/${enc(sessionId)}$action", body, patient)

    suspend fun rename(sessionId: String, title: String) = session(sessionId, "PATCH", "", JSONObject().put("title", title))

    suspend fun delete(sessionId: String) = session(sessionId, "DELETE", "")

    /** A copy of the session; with [before], only what came before that message. */
    suspend fun fork(sessionId: String, before: String? = null): OpencodeSession = parseSession(
        session(sessionId, "POST", "/fork", JSONObject().apply { if (before != null) put("before", before) }).optJSONObject("data")
            ?: throw IOException("NatterCode returned no session"),
    )

    /** Takes back [messageId], everything after it and the file changes made since. */
    suspend fun undo(sessionId: String, messageId: String) {
        interrupt(sessionId)
        repeat(20) { if (sessionId in activeSessions()) delay(250) }
        session(sessionId, "POST", "/revert/stage", JSONObject().put("messageID", messageId))
    }

    suspend fun redo(sessionId: String) = session(sessionId, "DELETE", "/revert")

    suspend fun forms(sessionId: String): List<OpencodeForm> =
        session(sessionId, "GET", "/form").optJSONArray("data").objects().mapNotNull { parseForm(it, sessionId) }

    /** A null [answer] dismisses the form. */
    suspend fun replyForm(form: OpencodeForm, answer: JSONObject?) {
        if (answer == null) session(form.sessionId, "DELETE", "/form/${enc(form.id)}")
        else session(form.sessionId, "POST", "/form/${enc(form.id)}/reply", JSONObject().put("answer", answer))
    }

    suspend fun interrupt(sessionId: String) {
        withContext(Dispatchers.IO) {
            postJson("/api/session/${enc(sessionId)}/interrupt", JSONObject())
        }
    }

    suspend fun permissions(sessionId: String): List<OpencodePermission> = withContext(Dispatchers.IO) {
        val array = getJson("/api/session/${enc(sessionId)}/permission").optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) continue
                val resources = item.optJSONArray("resources")
                val resourceText = buildList {
                    if (resources != null) {
                        for (r in 0 until resources.length()) {
                            resources.optString(r).takeIf { it.isNotBlank() }?.let { add(it) }
                        }
                    }
                }.joinToString("\n")
                add(
                    OpencodePermission(
                        id = id,
                        sessionId = item.optString("sessionID").ifBlank { sessionId },
                        action = item.optString("action").ifBlank { "action" },
                        resources = resourceText,
                        message = item.optString("message"),
                    ),
                )
            }
        }
    }

    suspend fun replyPermission(sessionId: String, requestId: String, decision: String) {
        withContext(Dispatchers.IO) {
            postJson(
                "/api/session/${enc(sessionId)}/permission/${enc(requestId)}/reply",
                JSONObject().put("decision", decision),
            )
        }
    }

    fun events(): Flow<OpencodeEvent> = callbackFlow {
        val request = Request.Builder()
            .url("$cleanBase/api/event")
            .header("Authorization", auth)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        val call = sseClient.newCall(request)
        launch(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Event stream returned HTTP ${response.code}")
                    val source = response.body?.source() ?: throw IOException("Event stream was empty")
                    var eventName = "message"
                    val data = StringBuilder()
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> {
                                if (data.isNotEmpty()) {
                                    parseEventData(data.toString())?.let { send(OpencodeEvent(eventName, it)) }
                                    data.clear()
                                }
                                eventName = "message"
                            }
                            line.startsWith(":") -> Unit
                            line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> {
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.removePrefix("data:").trimStart())
                            }
                            line.startsWith("id:") -> Unit
                        }
                    }
                }
                close()
            } catch (e: IOException) {
                close(e)
            }
        }
        // Cancelling the call is the only way to end a read that is waiting for the next event.
        awaitClose { call.cancel() }
    }

    private fun parseEventData(raw: String): JSONObject? {
        runCatching { return JSONObject(raw) }
        if (raw.startsWith("\"")) {
            runCatching {
                val unwrapped = JSONObject("{\"v\":$raw}").optString("v")
                return JSONObject(unwrapped)
            }
        }
        return null
    }

    private suspend fun getJson(path: String): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$cleanBase$path")
            .header("Authorization", auth)
            .header("Accept", "application/json")
            .get()
            .build()
        executeJson(request)
    }

    private suspend fun postJson(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$cleanBase$path")
            .header("Authorization", auth)
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(request)
    }

    private fun executeJson(request: Request, client: OkHttpClient = httpClient): JSONObject {
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("NatterCode HTTP ${response.code}: ${text.take(600).ifBlank { response.message }}")
            }
            if (text.isBlank()) return JSONObject()
            return runCatching { JSONObject(text) }.getOrElse { throw IOException("NatterCode returned invalid JSON: ${text.take(300)}") }
        }
    }

    private fun parseSession(item: JSONObject): OpencodeSession {
        val model = item.optJSONObject("model")
        val time = item.optJSONObject("time")
        return OpencodeSession(
            id = item.optString("id"),
            title = item.optString("title").ifBlank { UNTITLED },
            agent = item.optString("agent"),
            model = model?.let {
                listOf(it.optString("providerID"), it.optString("id")).filter(String::isNotBlank).joinToString("/")
            }.orEmpty(),
            updated = time?.optLong("updated", time.optLong("created", 0L)) ?: 0L,
            undoneFrom = item.optJSONObject("revert")?.optString("messageID").orEmpty(),
        )
    }

    private fun parseModel(item: JSONObject): OpencodeModel? {
        val id = item.optString("id").ifBlank { item.optString("modelID") }
        if (id.isBlank()) return null
        return OpencodeModel(
            id = id,
            providerID = item.optString("providerID"),
            name = item.optString("name").ifBlank { id },
            context = item.optJSONObject("limit")?.optInt("context") ?: 0,
            variants = item.optJSONArray("variants").objects().map { it.optString("id") }.filter(String::isNotBlank),
        )
    }

    private fun parseMessage(item: JSONObject): OpencodeMessage? {
        val type = item.optString("type")
        val id = item.optString("id")
        val created = item.optJSONObject("time")?.optLong("created", 0L) ?: 0L
        return when (type) {
            "user" -> OpencodeMessage(
                id = id,
                role = "user",
                text = item.optString("text"),
                created = created,
            )
            "assistant" -> {
                val content = item.optJSONArray("content") ?: JSONArray()
                val parts = buildList {
                    for (i in 0 until content.length()) {
                        val part = content.optJSONObject(i) ?: continue
                        when (part.optString("type")) {
                            "text" -> add(OpencodeMessagePart(type = "text", text = part.optString("text")))
                            "reasoning" -> add(OpencodeMessagePart(type = "reasoning", text = part.optString("text")))
                            "tool" -> {
                                val state = part.optJSONObject("state") ?: JSONObject()
                                add(
                                    OpencodeMessagePart(
                                        type = "tool",
                                        name = part.optString("name").ifBlank { "tool" },
                                        status = state.optString("status"),
                                        input = toolInput(state),
                                        output = toolOutput(state).take(4_000),
                                    ),
                                )
                            }
                        }
                    }
                }
                val error = messageError(item)
                OpencodeMessage(
                    id = id,
                    role = "assistant",
                    text = assistantText(parts),
                    parts = parts,
                    error = error,
                    created = created,
                    tokens = messageTokens(item.optJSONObject("tokens")),
                )
            }
            "shell" -> OpencodeMessage(
                id = id,
                role = "assistant",
                text = "",
                parts = listOf(
                    OpencodeMessagePart(
                        type = "tool",
                        name = "shell",
                        status = item.optString("status").let { if (it == "exited") "completed" else it },
                        input = JSONObject().put("command", item.optString("command")).toString(),
                        output = item.optJSONObject("output")?.optString("output").orEmpty().take(4_000),
                    ),
                ),
                created = created,
            )
            "compaction" -> OpencodeMessage(id = id, role = "note", text = "Older messages summarised", created = created)
            "idle" -> messageError(item).takeIf(String::isNotBlank)?.let { OpencodeMessage(id = id, role = "idle", text = "", error = it, created = created) }
            else -> null
        }
    }

    private fun messageError(item: JSONObject): String = item.optJSONObject("error")?.let { err ->
        listOf(err.optString("message"), err.optString("name")).filter(String::isNotBlank).joinToString(" - ").ifBlank { err.toString() }
    }.orEmpty()

    /** Shortens long values, not the JSON text, so the result still parses. */
    internal fun toolInput(state: JSONObject): String {
        val input = state.optJSONObject("input") ?: return state.opt("input")?.toString().orEmpty().take(1_500)
        return JSONObject().apply {
            input.keys().forEach { key -> put(key, input.get(key).let { if (it is String) it.take(1_500) else it }) }
        }.toString()
    }

    private fun toolOutput(state: JSONObject): String {
        val builder = StringBuilder()
        state.optJSONArray("content")?.let { content ->
            for (i in 0 until content.length()) {
                val entry = content.optJSONObject(i)
                val text = entry?.optString("text").orEmpty().ifBlank { entry?.toString().orEmpty() }
                if (text.isNotBlank()) {
                    if (builder.isNotEmpty()) builder.append('\n')
                    builder.append(text)
                }
            }
        }
        if (builder.isEmpty()) {
            state.opt("error")?.let { if (it != JSONObject.NULL) builder.append(it.toString()) }
            if (builder.isEmpty()) state.opt("output")?.let { if (it != JSONObject.NULL) builder.append(it.toString()) }
        }
        return builder.toString()
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
