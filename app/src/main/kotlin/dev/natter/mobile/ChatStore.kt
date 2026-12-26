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
    val filePath: String? = null,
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
    val projectId: String? = null,
    val isAgentSession: Boolean = false,
    val workspaceUri: String? = null,
)

data class LocalMemory(val id: Long, val content: String, val createdAt: Long)

data class LocalProject(
    val id: String,
    val name: String,
    val description: String = "",
    val instructions: String = "",
    val workspaceUri: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

data class TokenUsageEntry(
    val id: Long = 0,
    val chatId: String,
    val model: String,
    val promptTokens: Int,
    val outputChars: Int,
    val createdAt: Long,
)

data class ScheduledTaskRecord(
    val id: String,
    val title: String,
    val prompt: String,
    val model: String,
    val intervalMinutes: Int,
    val useWebSearch: Boolean = false,
    val enabled: Boolean = true,
    val nextRunAt: Long,
    val lastRunAt: Long? = null,
    val lastStatus: String? = null,
    val lastOutput: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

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
                compacted_through_message_id TEXT,
                project_id TEXT,
                is_agent_session INTEGER NOT NULL DEFAULT 0,
                workspace_uri TEXT
            )""".trimIndent(),
        )
        database.execSQL(
            """CREATE TABLE memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                content TEXT NOT NULL UNIQUE COLLATE NOCASE,
                created_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        createV4Tables(database)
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
        if (oldVersion < 4) {
            database.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN project_id TEXT")
            database.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN is_agent_session INTEGER NOT NULL DEFAULT 0")
            database.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN workspace_uri TEXT")
            createV4Tables(database)
        }
    }

    private fun createV4Tables(database: SQLiteDatabase) {
        database.execSQL(
            """CREATE TABLE IF NOT EXISTS projects (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                instructions TEXT NOT NULL DEFAULT '',
                workspace_uri TEXT,
                created_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        database.execSQL(
            """CREATE TABLE IF NOT EXISTS token_usage_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                chat_id TEXT NOT NULL,
                model TEXT NOT NULL,
                prompt_tokens INTEGER NOT NULL,
                output_chars INTEGER NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        database.execSQL(
            """CREATE TABLE IF NOT EXISTS scheduled_tasks (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                prompt TEXT NOT NULL,
                model TEXT NOT NULL,
                interval_minutes INTEGER NOT NULL,
                use_web_search INTEGER NOT NULL DEFAULT 0,
                enabled INTEGER NOT NULL DEFAULT 1,
                next_run_at INTEGER NOT NULL,
                last_run_at INTEGER,
                last_status TEXT,
                last_output TEXT,
                created_at INTEGER NOT NULL
            )""".trimIndent(),
        )
    }

    fun loadProjects(): List<LocalProject> {
        val list = mutableListOf<LocalProject>()
        readableDatabase.query(
            "projects",
            arrayOf("id", "name", "description", "instructions", "workspace_uri", "created_at"),
            null,
            null,
            null,
            null,
            "created_at DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list += LocalProject(
                    id = cursor.getString(0),
                    name = cursor.getString(1),
                    description = cursor.getString(2),
                    instructions = cursor.getString(3),
                    workspaceUri = cursor.getString(4),
                    createdAt = cursor.getLong(5),
                )
            }
        }
        return list
    }

    fun saveProject(project: LocalProject) {
        val values = ContentValues().apply {
            put("id", project.id)
            put("name", project.name.trim().take(80))
            put("description", project.description.trim().take(240))
            put("instructions", project.instructions.trim().take(4_000))
            putNullable("workspace_uri", project.workspaceUri)
            put("created_at", project.createdAt)
        }
        writableDatabase.insertWithOnConflict("projects", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteProject(projectId: String) {
        writableDatabase.update(TABLE_NAME, ContentValues().apply { putNull("project_id") }, "project_id = ?", arrayOf(projectId))
        writableDatabase.delete("projects", "id = ?", arrayOf(projectId))
    }

    fun recordTokenUsage(chatId: String, model: String, promptTokens: Int, outputChars: Int, timestamp: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("chat_id", chatId)
            put("model", model.take(120))
            put("prompt_tokens", promptTokens.coerceAtLeast(0))
            put("output_chars", outputChars.coerceAtLeast(0))
            put("created_at", timestamp)
        }
        writableDatabase.insert("token_usage_log", null, values)
    }

    fun loadTokenUsageSince(sinceMillis: Long): List<TokenUsageEntry> {
        val rows = mutableListOf<TokenUsageEntry>()
        readableDatabase.query(
            "token_usage_log",
            arrayOf("id", "chat_id", "model", "prompt_tokens", "output_chars", "created_at"),
            "created_at >= ?",
            arrayOf(sinceMillis.toString()),
            null,
            null,
            "created_at DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += TokenUsageEntry(
                    id = cursor.getLong(0),
                    chatId = cursor.getString(1),
                    model = cursor.getString(2),
                    promptTokens = cursor.getInt(3),
                    outputChars = cursor.getInt(4),
                    createdAt = cursor.getLong(5),
                )
            }
        }
        return rows
    }

    fun clearTokenUsage() {
        writableDatabase.delete("token_usage_log", null, null)
    }

    fun loadScheduledTasks(): List<ScheduledTaskRecord> {
        val tasks = mutableListOf<ScheduledTaskRecord>()
        readableDatabase.query(
            "scheduled_tasks",
            arrayOf("id", "title", "prompt", "model", "interval_minutes", "use_web_search", "enabled", "next_run_at", "last_run_at", "last_status", "last_output", "created_at"),
            null,
            null,
            null,
            null,
            "created_at DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                tasks += ScheduledTaskRecord(
                    id = cursor.getString(0),
                    title = cursor.getString(1),
                    prompt = cursor.getString(2),
                    model = cursor.getString(3),
                    intervalMinutes = cursor.getInt(4),
                    useWebSearch = cursor.getInt(5) != 0,
                    enabled = cursor.getInt(6) != 0,
                    nextRunAt = cursor.getLong(7),
                    lastRunAt = if (cursor.isNull(8)) null else cursor.getLong(8),
                    lastStatus = cursor.getString(9),
                    lastOutput = cursor.getString(10),
                    createdAt = cursor.getLong(11),
                )
            }
        }
        return tasks
    }

    fun saveScheduledTask(task: ScheduledTaskRecord) {
        val values = ContentValues().apply {
            put("id", task.id)
            put("title", task.title.trim().take(100))
            put("prompt", task.prompt.trim().take(4_000))
            put("model", task.model.trim().take(120))
            put("interval_minutes", task.intervalMinutes.coerceAtLeast(15))
            put("use_web_search", if (task.useWebSearch) 1 else 0)
            put("enabled", if (task.enabled) 1 else 0)
            put("next_run_at", task.nextRunAt)
            if (task.lastRunAt == null) putNull("last_run_at") else put("last_run_at", task.lastRunAt)
            putNullable("last_status", task.lastStatus?.take(120))
            putNullable("last_output", task.lastOutput?.take(16_000))
            put("created_at", task.createdAt)
        }
        writableDatabase.insertWithOnConflict("scheduled_tasks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteScheduledTask(taskId: String) {
        writableDatabase.delete("scheduled_tasks", "id = ?", arrayOf(taskId))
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

    /** False when another memory already says exactly this. */
    fun updateMemory(id: Long, content: String): Boolean {
        val values = ContentValues().apply {
            put("content", content.trim().take(500))
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.updateWithOnConflict("memories", values, "id = ?", arrayOf(id.toString()), SQLiteDatabase.CONFLICT_IGNORE) > 0
    }

    fun deleteMemory(id: Long) {
        writableDatabase.delete("memories", "id = ?", arrayOf(id.toString()))
    }

    fun loadAll(onlyId: String? = null): List<LocalConversation> {
        val chats = mutableListOf<LocalConversation>()
        readableDatabase.query(
            TABLE_NAME,
            arrayOf("id", "title", "model", "updated_at", "prompt_tokens", "context_length", "compacted_summary", "compacted_through_message_id", "project_id", "is_agent_session", "workspace_uri"),
            onlyId?.let { "id = ?" },
            onlyId?.let { arrayOf(it) },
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
                    messages = decodeMessages(readMessagesJson(cursor.getString(0)), cursor.getString(2)),
                    promptTokens = cursor.takeIntOrNull(4),
                    contextLength = cursor.takeIntOrNull(5),
                    compactedSummary = cursor.getString(6),
                    compactedThroughMessageId = cursor.getString(7),
                    projectId = cursor.getString(8),
                    isAgentSession = cursor.getInt(9) != 0,
                    workspaceUri = cursor.getString(10),
                )
            }
        }
        return chats
    }

    /** Reads in slices because Android cannot fetch a row larger than its 2 MB cursor window. */
    private fun readMessagesJson(id: String): String = buildString {
        val database = writableDatabase
        // One transaction, so a save between slices cannot mix two versions.
        database.beginTransaction()
        try {
            var start = 1
            while (true) {
                val slice = database.rawQuery(
                    "SELECT substr(messages_json, $start, $JSON_SLICE_CHARS) FROM $TABLE_NAME WHERE id = ?",
                    arrayOf(id),
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                if (slice.isNullOrEmpty()) break
                append(slice)
                start += JSON_SLICE_CHARS
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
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
            putNullable("project_id", conversation.projectId)
            put("is_agent_session", if (conversation.isAgentSession) 1 else 0)
            putNullable("workspace_uri", conversation.workspaceUri)
        }
        writableDatabase.insertWithOnConflict(TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun rename(id: String, title: String) {
        writableDatabase.update(TABLE_NAME, ContentValues().apply { put("title", title) }, "id = ?", arrayOf(id))
    }

    fun delete(id: String) {
        decodeMessages(readMessagesJson(id)).flatMap { it.attachments }.forEach { discardLocalAttachment(appContext, it) }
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
        const val DATABASE_VERSION = 4
        const val TABLE_NAME = "conversations"
        const val JSON_SLICE_CHARS = 400_000
    }
}
