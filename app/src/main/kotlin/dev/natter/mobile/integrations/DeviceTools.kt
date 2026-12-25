package dev.natter.mobile.integrations

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ContactsSearchTool(private val context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "contacts_search"
    override val description = "Search phone contacts by name to find phone numbers or email addresses (requires Contacts permission)."
    override val permission = ToolPermission.ALLOW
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
            return "Contacts permission is not granted yet. Ask the user to allow Contacts access in Plugins & Integrations."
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

class CalendarUpcomingTool(private val context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "calendar_upcoming"
    override val description = "Read upcoming events from the user's Android calendar (requires Calendar permission)."
    override val permission = ToolPermission.ALLOW
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("days", JSONObject().put("type", "integer").put("description", "How many days ahead to check (default 7, max 30)")),
        )

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        if (appContext.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Calendar permission is not granted yet. Ask the user to allow Calendar access in Plugins & Integrations."
        }
        val days = arguments.optInt("days", 7).coerceIn(1, 30)
        val startMs = System.currentTimeMillis()
        val endMs = startMs + days * 24L * 60L * 60L * 1000L
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, startMs)
        ContentUris.appendId(builder, endMs)

        val formatter = DateTimeFormatter.ofPattern("EEE MMM d, HH:mm").withZone(ZoneId.systemDefault())
        val allDayFormatter = DateTimeFormatter.ofPattern("EEE MMM d").withZone(java.time.ZoneOffset.UTC)
        val rows = mutableListOf<String>()
        appContext.contentResolver.query(
            builder.build(),
            arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.ALL_DAY,
            ),
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext() && rows.size < 20) {
                val title = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: "(Untitled event)"
                val begin = cursor.getLong(1)
                val end = cursor.getLong(2)
                val location = cursor.getString(3).orEmpty().trim()
                // All-day events are stored as UTC midnights, so local times would show the wrong hours or day.
                val whenText = if (cursor.getInt(4) != 0) "${allDayFormatter.format(Instant.ofEpochMilli(begin))} (all day)"
                else "${formatter.format(Instant.ofEpochMilli(begin))} -> ${formatter.format(Instant.ofEpochMilli(end))}"
                rows += if (location.isNotBlank()) "- $whenText | $title @ $location" else "- $whenText | $title"
            }
        }
        return if (rows.isEmpty()) "No calendar events found in the next $days days." else rows.joinToString("\n")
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
            diffPreview = body.take(600),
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

class CalendarCreateEventTool(private val context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "calendar_create_event"
    override val description = "Open a prefilled calendar event form in the user's Calendar app after confirmation. Use local ISO-8601 datetime like 2026-12-19T10:00."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("title", JSONObject().put("type", "string").put("description", "Event title"))
                .put("start_iso", JSONObject().put("type", "string").put("description", "Start local datetime (yyyy-MM-ddTHH:mm)"))
                .put("duration_minutes", JSONObject().put("type", "integer").put("description", "Duration in minutes (default 60)"))
                .put("location", JSONObject().put("type", "string").put("description", "Optional location"))
                .put("description", JSONObject().put("type", "string").put("description", "Optional event notes")),
        )
        .put("required", JSONArray().put("title").put("start_iso"))

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val title = arguments.optString("title")
        val start = arguments.optString("start_iso")
        val mins = arguments.optInt("duration_minutes", 60)
        return ToolApprovalRequest(
            toolName = name,
            title = "Create calendar event '$title'?",
            summary = "Starts $start ($mins min)",
            diffPreview = arguments.optString("description").takeIf { !arguments.isNull("description") },
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val title = arguments.getString("title").trim()
        val startIso = arguments.getString("start_iso").trim()
        val durationMin = arguments.optInt("duration_minutes", 60).coerceIn(5, 1440)
        val startMs = parseLocalIsoMillis(startIso)
        val endMs = startMs + durationMin * 60_000L
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
            arguments.optString("location").takeIf { !arguments.isNull("location") && it.isNotBlank() }?.let {
                putExtra(CalendarContract.Events.EVENT_LOCATION, it)
            }
            arguments.optString("description").takeIf { !arguments.isNull("description") && it.isNotBlank() }?.let {
                putExtra(CalendarContract.Events.DESCRIPTION, it)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext.startActivity(intent) }.getOrElse {
            throw IOException("No calendar app is available to create this event.")
        }
        return "Opened calendar event draft '$title' at $startIso."
    }

    private fun parseLocalIsoMillis(raw: String): Long {
        val parsed = runCatching { LocalDateTime.parse(raw.take(19)) }.getOrElse {
            throw IOException("Use local ISO datetime format yyyy-MM-ddTHH:mm (for example 2026-12-19T14:30).")
        }
        return parsed.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}

const val DEVICE_TOOLS_GUIDE: String =
    "Device integration tools are enabled (contacts_search, calendar_upcoming, email_compose, calendar_create_event, set_timer, set_alarm). Reading contacts/calendar requires Android permission; composing emails, creating events, starting timers or setting alarms asks user confirmation first."
