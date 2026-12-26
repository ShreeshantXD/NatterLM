package dev.natter.mobile.integrations

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

class ContactsSearchTool(private val context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "contacts_search"
    override val description = "Search phone contacts by name to find phone numbers or email addresses (requires Contacts permission)."
    override val permission = ToolPermission.ALLOW
    override val privateContent = true
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "Contact name or partial name to search")),
        )
        .put("required", JSONArray().put("query"))

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        if (appContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "Contacts permission is not granted yet. Ask the user to allow Contacts in Settings, Plugins."
        }
        val query = arguments.getString("query").trim()
        require(query.isNotBlank()) { "Provide a contact name to search." }
        val resolver = appContext.contentResolver
        val matched = linkedMapOf<String, MutableList<String>>()

        resolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$query%"),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext() && matched.size < 15) {
                val name = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                val number = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                matched.getOrPut(name) { mutableListOf() }.add("tel: $number")
            }
        }

        resolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME, ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.CommonDataKinds.Email.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Email.ADDRESS} LIKE ?",
            arrayOf("%$query%", "%$query%"),
            "${ContactsContract.CommonDataKinds.Email.DISPLAY_NAME} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext() && matched.size < 15) {
                val name = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                val email = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                matched.getOrPut(name) { mutableListOf() }.add("email: $email")
            }
        }

        if (matched.isEmpty()) return "No contacts matched '$query'."
        return matched.entries.joinToString("\n") { (name, details) ->
            "$name: ${details.distinct().joinToString(", ")}"
        }
    }
}

class EmailComposeTool(private val context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "email_compose"
    override val description = "Open a prefilled email draft in the user's mail app after user confirmation."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("to", JSONObject().put("type", "string").put("description", "Recipient email address"))
                .put("subject", JSONObject().put("type", "string").put("description", "Email subject"))
                .put("body", JSONObject().put("type", "string").put("description", "Email body text")),
        )
        .put("required", JSONArray().put("to").put("subject").put("body"))

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val to = arguments.optString("to")
        val subject = arguments.optString("subject")
        val body = arguments.optString("body")
        return ToolApprovalRequest(
            toolName = name,
            title = "Open email draft to $to?",
            summary = "Subject: $subject",
            diffPreview = body,
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val to = arguments.getString("to").trim()
        val subject = arguments.getString("subject").trim()
        val body = arguments.getString("body")
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext.startActivity(intent) }.getOrElse {
            throw IOException("No email app is available on this device to open the draft.")
        }
        return "Opened email draft to $to with subject '$subject'."
    }
}
