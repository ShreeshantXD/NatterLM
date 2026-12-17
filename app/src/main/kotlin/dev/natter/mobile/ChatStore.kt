package dev.natter.mobile

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

enum class MessageStatus { WAITING, STREAMING, COMPLETE, STOPPED, FAILED }

data class ChatAttachment(
    val name: String,
    val mimeType: String,
    val localPath: String? = null,
    val textContent: String? = null,
)

data class ChatSource(val title: String, val url: String)

enum class ActivityStepKind { THINKING, TOOL }
enum class ActivityStepStatus { RUNNING, DONE, ERROR }

data class ChatActivityStep(
    val id: String = java.util.UUID.randomUUID().toString(),
    val kind: ActivityStepKind,
    val title: String,
    val detail: String = "",
    val note: String = "",
    val status: ActivityStepStatus = ActivityStepStatus.DONE,
)

data class ChatMessage(
    val role: String,
    val content: String,
    val id: String = java.util.UUID.randomUUID().toString(),
    val model: String? = null,
    val status: MessageStatus = MessageStatus.COMPLETE,
    val error: String? = null,
    val errorDetails: String? = null,
    val thinkingContent: String? = null,
    val activitySteps: List<ChatActivityStep> = emptyList(),
    val attachments: List<ChatAttachment> = emptyList(),
    val sources: List<ChatSource> = emptyList(),
)

data class LocalConversation(
    val id: String,
    val title: String,
    val model: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>,
    val promptTokens: Int? = null,
    val contextLength: Int? = null,
    val compactedSummary: String? = null,
    val compactedThroughMessageId: String? = null,
)

data class LocalMemory(val id: Long, val content: String, val createdAt: Long)

class ChatStore(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {
    private val appContext = context.applicationContext
    override fun onCreate(database: SQLiteDatabase) {
        database.execSQL(
            """CREATE TABLE $TABLE_NAME (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                model TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                messages_json TEXT NOT NULL,
                prompt_tokens INTEGER,
                context_length INTEGER,
                compacted_summary TEXT,
                compacted_through_message_id TEXT
            )""".trimIndent(),
        )
        database.execSQL(
            """CREATE TABLE memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                content TEXT NOT NULL UNIQUE COLLATE NOCASE,
                created_at INTEGER NOT NULL
            )""".trimIndent(),
        )
    }

    override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            database.execSQL(
                """CREATE TABLE memories (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    content TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    created_at INTEGER NOT NULL
                )""".trimIndent(),
            )
        }
        if (oldVersion < 3) {
            database.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN compacted_summary TEXT")
            database.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN compacted_through_message_id TEXT")
        }
    }

    fun loadMemories(): List<LocalMemory> {
        val memories = mutableListOf<LocalMemory>()
        readableDatabase.query("memories", arrayOf("id", "content", "created_at"), null, null, null, null, "created_at DESC").use { cursor ->
            while (cursor.moveToNext()) memories += LocalMemory(cursor.getLong(0), cursor.getString(1), cursor.getLong(2))
        }
        return memories
    }

    fun addMemory(content: String): LocalMemory? {
        val normalized = content.trim().take(500)
        if (normalized.isBlank()) return null
        val createdAt = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("content", normalized)
            put("created_at", createdAt)
        }
        val id = writableDatabase.insertWithOnConflict("memories", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        if (id == -1L) return null
        return LocalMemory(id, normalized, createdAt)
    }

    fun deleteMemory(id: Long) {
        writableDatabase.delete("memories", "id = ?", arrayOf(id.toString()))
    }

    fun loadAll(): List<LocalConversation> {
        val chats = mutableListOf<LocalConversation>()
        readableDatabase.query(
            TABLE_NAME,
            arrayOf("id", "title", "model", "updated_at", "messages_json", "prompt_tokens", "context_length", "compacted_summary", "compacted_through_message_id"),
            null,
            null,
            null,
            null,
            "updated_at DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                chats += LocalConversation(
                    id = cursor.getString(0),
                    title = cursor.getString(1),
                    model = cursor.getString(2),
                    updatedAt = cursor.getLong(3),
                    messages = decodeMessages(cursor.getString(4), cursor.getString(2)),
                    promptTokens = cursor.takeIntOrNull(5),
                    contextLength = cursor.takeIntOrNull(6),
                    compactedSummary = cursor.getString(7),
                    compactedThroughMessageId = cursor.getString(8),
                )
            }
        }
        return chats
    }

    fun save(conversation: LocalConversation) {
        val values = ContentValues().apply {
            put("id", conversation.id)
            put("title", conversation.title)
            put("model", conversation.model)
            put("updated_at", conversation.updatedAt)
            put("messages_json", encodeMessages(conversation.messages))
            putNullable("prompt_tokens", conversation.promptTokens)
            putNullable("context_length", conversation.contextLength)
            putNullable("compacted_summary", conversation.compactedSummary)
            putNullable("compacted_through_message_id", conversation.compactedThroughMessageId)
        }
        writableDatabase.insertWithOnConflict(TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun rename(id: String, title: String) {
        writableDatabase.update(TABLE_NAME, ContentValues().apply { put("title", title) }, "id = ?", arrayOf(id))
    }

    fun delete(id: String) {
        val encodedMessages = readableDatabase.query(
            TABLE_NAME,
            arrayOf("messages_json"),
            "id = ?",
            arrayOf(id),
            null,
            null,
            null,
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        encodedMessages?.let { encoded ->
            decodeMessages(encoded).flatMap { it.attachments }.forEach { discardLocalAttachment(appContext, it) }
        }
        writableDatabase.delete(TABLE_NAME, "id = ?", arrayOf(id))
    }

    private fun encodeMessages(messages: List<ChatMessage>): String = JSONArray().apply {
        messages.forEach { message ->
            put(
                JSONObject()
                    .put("id", message.id)
                    .put("role", message.role)
                    .put("content", message.content)
                    .put("model", message.model)
                    .put("status", message.status.name)
                    .put("error", message.error)
                    .put("errorDetails", message.errorDetails)
                    .put("thinkingContent", message.thinkingContent?.take(32_000))
                    .put("activitySteps", JSONArray().apply {
                        message.activitySteps.take(40).forEach { step ->
                            put(
                                JSONObject()
                                    .put("id", step.id)
                                    .put("kind", step.kind.name)
                                    .put("title", step.title.take(120))
                                    .put("detail", step.detail.take(16_000))
                                    .put("note", step.note.take(400))
                                    .put("status", step.status.name),
                            )
                        }
                    })
                    .put("sources", JSONArray().apply {
                        message.sources.take(12).forEach { source -> put(JSONObject().put("title", source.title.take(240)).put("url", source.url.take(2_000))) }
                    })
                    .put("attachments", JSONArray().apply {
                        message.attachments.forEach { attachment ->
                            put(
                                JSONObject()
                                    .put("name", attachment.name)
                                    .put("mimeType", attachment.mimeType)
                                    .put("localPath", attachment.localPath)
                                    .put("textContent", attachment.textContent),
                            )
                        }
                    }),
            )
        }
    }.toString()

    private fun decodeMessages(encoded: String, conversationModel: String = ""): List<ChatMessage> = runCatching {
        val array = JSONArray(encoded)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val role = item.optString("role")
                if (role == "user" || role == "assistant") {
                    val content = item.optString("content")
                    val model = if (item.isNull("model")) null else item.optString("model").takeIf { it.isNotBlank() }
                    val savedError = if (item.isNull("error")) null else item.optString("error").takeIf { it.isNotBlank() }
                    val oldHttpFailure = savedError?.let {
                        Regex("^Ollama returned HTTP (\\d+)(?::\\s*(.*))?$", RegexOption.DOT_MATCHES_ALL).matchEntire(it)
                    }
                    val migratedFailure = oldHttpFailure?.let { match ->
                        formatOllamaHttpFailure(
                            statusCode = match.groupValues[1].toIntOrNull() ?: 500,
                            responseBody = match.groupValues.getOrElse(2) { "" },
                            model = model ?: conversationModel.ifBlank { "the selected model" },
                        )
                    }
                    val fallbackStatus = if (role == "assistant" && content.isBlank()) MessageStatus.WAITING else MessageStatus.COMPLETE
                    val status = runCatching { MessageStatus.valueOf(item.optString("status")) }.getOrDefault(fallbackStatus)
                    add(
                        ChatMessage(
                            role = role,
                            content = content,
                            id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                            model = model,
                            status = status,
                            error = migratedFailure?.message ?: savedError,
                            errorDetails = if (item.isNull("errorDetails")) migratedFailure?.details else item.optString("errorDetails").takeIf { it.isNotBlank() },
                            thinkingContent = if (item.isNull("thinkingContent")) null else item.optString("thinkingContent").takeIf { it.isNotBlank() },
                            activitySteps = item.optJSONArray("activitySteps")?.let { steps ->
                                buildList {
                                    for (stepIndex in 0 until steps.length()) {
                                        val step = steps.optJSONObject(stepIndex) ?: continue
                                        val kind = runCatching { ActivityStepKind.valueOf(step.optString("kind")) }.getOrNull() ?: continue
                                        val parsedStatus = runCatching { ActivityStepStatus.valueOf(step.optString("status")) }
                                            .getOrDefault(ActivityStepStatus.DONE)
                                        val resolvedStatus = if (parsedStatus == ActivityStepStatus.RUNNING) ActivityStepStatus.DONE else parsedStatus
                                        add(
                                            ChatActivityStep(
                                                id = step.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                                                kind = kind,
                                                title = step.optString("title").take(120),
                                                detail = step.optString("detail").take(16_000),
                                                note = step.optString("note").take(400),
                                                status = resolvedStatus,
                                            ),
                                        )
                                    }
                                }
                            }.orEmpty(),
                            sources = item.optJSONArray("sources")?.let { sources ->
                                buildList {
                                    for (sourceIndex in 0 until sources.length()) {
                                        val source = sources.optJSONObject(sourceIndex) ?: continue
                                        val url = source.optString("url")
                                        if (url.startsWith("https://") || url.startsWith("http://")) add(ChatSource(source.optString("title").take(240), url.take(2_000)))
                                    }
                                }
                            }.orEmpty(),
                            attachments = item.optJSONArray("attachments")?.let { attachments ->
                                buildList {
                                    for (attachmentIndex in 0 until attachments.length()) {
                                        val attachment = attachments.optJSONObject(attachmentIndex) ?: continue
                                        add(
                                            ChatAttachment(
                                                name = attachment.optString("name").ifBlank { "Attachment" },
                                                mimeType = attachment.optString("mimeType").ifBlank { "application/octet-stream" },
                                                localPath = if (attachment.isNull("localPath")) null else attachment.optString("localPath").takeIf { it.isNotBlank() },
                                                textContent = if (attachment.isNull("textContent")) null else attachment.optString("textContent").takeIf { it.isNotBlank() },
                                            ),
                                        )
                                    }
                                }
                            }.orEmpty(),
                        ),
                    )
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun ContentValues.putNullable(key: String, value: Int?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun ContentValues.putNullable(key: String, value: String?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun android.database.Cursor.takeIntOrNull(index: Int): Int? =
        if (isNull(index)) null else getInt(index)

    private companion object {
        const val DATABASE_NAME = "natter_chats.db"
        const val DATABASE_VERSION = 3
        const val TABLE_NAME = "conversations"
    }
}
