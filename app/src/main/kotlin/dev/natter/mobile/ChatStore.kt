package dev.natter.mobile

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

enum class MessageStatus { WAITING, STREAMING, COMPLETE, STOPPED, FAILED }

data class ChatMessage(
    val role: String,
    val content: String,
    val id: String = java.util.UUID.randomUUID().toString(),
    val model: String? = null,
    val status: MessageStatus = MessageStatus.COMPLETE,
    val error: String? = null,
)

data class LocalConversation(
    val id: String,
    val title: String,
    val model: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>,
    val promptTokens: Int? = null,
    val contextLength: Int? = null,
)

data class LocalMemory(val id: Long, val content: String, val createdAt: Long)

class ChatStore(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {
    override fun onCreate(database: SQLiteDatabase) {
        database.execSQL(
            """CREATE TABLE $TABLE_NAME (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                model TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                messages_json TEXT NOT NULL,
                prompt_tokens INTEGER,
                context_length INTEGER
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
            arrayOf("id", "title", "model", "updated_at", "messages_json", "prompt_tokens", "context_length"),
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
                    messages = decodeMessages(cursor.getString(4)),
                    promptTokens = cursor.takeIntOrNull(5),
                    contextLength = cursor.takeIntOrNull(6),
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
        }
        writableDatabase.insertWithOnConflict(TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun rename(id: String, title: String) {
        writableDatabase.update(TABLE_NAME, ContentValues().apply { put("title", title) }, "id = ?", arrayOf(id))
    }

    fun delete(id: String) {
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
                    .put("error", message.error),
            )
        }
    }.toString()

    private fun decodeMessages(encoded: String): List<ChatMessage> = runCatching {
        val array = JSONArray(encoded)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val role = item.optString("role")
                if (role == "user" || role == "assistant") {
                    val content = item.optString("content")
                    val fallbackStatus = if (role == "assistant" && content.isBlank()) MessageStatus.WAITING else MessageStatus.COMPLETE
                    val status = runCatching { MessageStatus.valueOf(item.optString("status")) }.getOrDefault(fallbackStatus)
                    add(
                        ChatMessage(
                            role = role,
                            content = content,
                            id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                            model = if (item.isNull("model")) null else item.optString("model").takeIf { it.isNotBlank() },
                            status = status,
                            error = if (item.isNull("error")) null else item.optString("error").takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun ContentValues.putNullable(key: String, value: Int?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun android.database.Cursor.takeIntOrNull(index: Int): Int? =
        if (isNull(index)) null else getInt(index)

    private companion object {
        const val DATABASE_NAME = "natter_chats.db"
        const val DATABASE_VERSION = 2
        const val TABLE_NAME = "conversations"
    }
}
