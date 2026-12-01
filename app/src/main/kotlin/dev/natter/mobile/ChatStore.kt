package dev.natter.mobile

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class ChatMessage(val role: String, val content: String)

data class LocalConversation(
    val id: String,
    val title: String,
    val model: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>,
    val promptTokens: Int? = null,
    val contextLength: Int? = null,
)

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
    }

    override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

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
        messages.forEach { message -> put(JSONObject().put("role", message.role).put("content", message.content)) }
    }.toString()

    private fun decodeMessages(encoded: String): List<ChatMessage> = runCatching {
        val array = JSONArray(encoded)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val role = item.optString("role")
                if (role == "user" || role == "assistant") add(ChatMessage(role, item.optString("content")))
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
        const val DATABASE_VERSION = 1
        const val TABLE_NAME = "conversations"
    }
}
