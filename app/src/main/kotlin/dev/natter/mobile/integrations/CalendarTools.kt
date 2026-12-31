package dev.natter.mobile.integrations

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

// Works on the phone's own calendar storage. Google Calendar and other accounts on the phone sync with it by themselves.

internal val CALENDAR_PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

/** When an event starts. All-day events are stored as midnight in UTC. */
internal class EventStart(val millis: Long, val allDay: Boolean)

internal fun parseEventStart(text: String, zone: ZoneId = ZoneId.systemDefault()): EventStart {
    val clean = text.trim().replace(' ', 'T')
    runCatching { LocalDate.parse(clean) }.getOrNull()?.let { return EventStart(it.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), true) }
    val time = runCatching { LocalDateTime.parse(clean.take(19)) }.getOrElse { throw IOException("Use a local time such as 2026-12-19T14:30, or only a date for an all-day event.") }
    return EventStart(time.atZone(zone).toInstant().toEpochMilli(), false)
}

internal fun showEventTime(millis: Long, allDay: Boolean, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofPattern(if (allDay) "EEE yyyy-MM-dd" else "EEE yyyy-MM-dd HH:mm", Locale.US).withZone(if (allDay) ZoneOffset.UTC else zone).format(Instant.ofEpochMilli(millis)) + if (allDay) " (all day)" else ""

private class Event(val id: Long, val title: String, val start: Long, val end: Long, val allDay: Boolean, val repeats: Boolean, val editable: Boolean) {
    fun line() = "${showEventTime(start, allDay)} · $title"
}

private class PhoneCalendar(context: Context) {
    private val appContext = context.applicationContext
    val resolver = appContext.contentResolver!!

    fun ready() = apply {
        if (CALENDAR_PERMISSIONS.any { appContext.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED })
            throw IOException("Natter may not use the calendar yet. Ask the user to turn on Calendar in Settings, Plugins.")
    }

    /** The main Google calendar if there is one, then any other that can be written to. */
    fun main(): Pair<Long, String> = resolver.query(
        Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_TYPE, Calendars.ACCOUNT_NAME, Calendars.OWNER_ACCOUNT),
        "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${Calendars.VISIBLE} = 1", null, null,
    )?.use { rows ->
        val found = buildList { while (rows.moveToNext()) add(Triple(rows.getLong(0), rows.getString(1).orEmpty(), (if (rows.getString(2) == "com.google") 2 else 0) + if (rows.getString(3) == rows.getString(4)) 1 else 0)) }
        found.maxByOrNull { it.third }?.let { it.first to it.second }
    } ?: throw IOException("There is no calendar on this phone that can be changed. Add an account in the Calendar app first.")

    fun event(id: Long): Event = resolver.query(
        ContentUris.withAppendedId(Events.CONTENT_URI, id),
        arrayOf(Events.TITLE, Events.DTSTART, Events.DTEND, Events.ALL_DAY, Events.RRULE, Events.CALENDAR_ACCESS_LEVEL, Events.DELETED), null, null, null,
    )?.use { row ->
        if (!row.moveToFirst() || row.getInt(6) != 0) null
        else Event(id, row.getString(0).orEmpty().ifBlank { "(no title)" }, row.getLong(1), row.getLong(2), row.getInt(3) != 0, !row.getString(4).isNullOrBlank(), row.getInt(5) >= Calendars.CAL_ACCESS_CONTRIBUTOR)
    } ?: throw IOException("There is no event with id $id. Find it with calendar_upcoming.")
}

class CalendarUpcomingTool(context: Context) : Tool {
    private val calendar = PhoneCalendar(context)
    override val name = "calendar_upcoming"
    override val description = "Read the user's calendar, including Google Calendar: coming events with their ids."
    override val permission = ToolPermission.ALLOW
    override val privateContent = true
    // Other people can send invitations.
    override val outsideContent = true
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"days":{"type":"integer","description":"How many days ahead, 7 if left out, at most 365"},
        "query":{"type":"string","description":"Only events with this in their title or place"}}}""",
    )

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        calendar.ready()
        val days = arguments.optInt("days", 7).coerceIn(1, 365)
        val query = arguments.optString("query").trim()
        val now = System.currentTimeMillis()
        val range = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now); ContentUris.appendId(it, now + days * 86_400_000L) }.build()
        val found = mutableListOf<String>()
        calendar.resolver.query(
            range, arrayOf(Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.EVENT_LOCATION), "${Instances.VISIBLE} = 1", null, "${Instances.BEGIN} ASC",
        )?.use { row ->
            while (row.moveToNext() && found.size < 40) {
                val title = row.getString(1).orEmpty().ifBlank { "(no title)" }
                val place = row.getString(5).orEmpty().trim()
                if (query.isNotEmpty() && !title.contains(query, true) && !place.contains(query, true)) continue
                val allDay = row.getInt(4) != 0
                val end = if (allDay) "" else " to " + showEventTime(row.getLong(3), false).substringAfterLast(' ')
                found += "[id ${row.getLong(0)}] ${showEventTime(row.getLong(2), allDay)}$end · $title${if (place.isEmpty()) "" else " @ $place"}"
            }
        }
        return found.joinToString("\n").ifEmpty { "No events${if (query.isEmpty()) "" else " with \"$query\""} in the next $days days." }
    }
}

private val repeatRules = mapOf("daily" to "FREQ=DAILY", "weekly" to "FREQ=WEEKLY", "monthly" to "FREQ=MONTHLY", "yearly" to "FREQ=YEARLY")

class CalendarCreateEventTool(context: Context) : Tool {
    private val calendar = PhoneCalendar(context)
    override val name = "calendar_create_event"
    override val description = "Add an event or a dated reminder to the user's calendar, such as Google Calendar."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"title":{"type":"string"},
        "start_iso":{"type":"string","description":"Local time such as 2026-12-19T14:30, or only a date for all day"},
        "duration_minutes":{"type":"integer","description":"60 if left out"},"location":{"type":"string"},"description":{"type":"string"},
        "repeat":{"type":"string","enum":["daily","weekly","monthly","yearly"]},
        "reminder_minutes":{"type":"integer","description":"Notify this many minutes before, 10 if left out"}},"required":["title","start_iso"]}""",
    )

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val start = parseEventStart(arguments.getString("start_iso"))
        val (_, into) = calendar.ready().main()
        return ToolApprovalRequest(
            name, "Add “${arguments.getString("title").trim()}”?",
            listOf(showEventTime(start.millis, start.allDay), if (start.allDay) "" else "${minutes(arguments)} min", arguments.optString("repeat"), "in $into").filter(String::isNotBlank).joinToString(" · "),
            listOf(arguments.optString("location"), arguments.optString("description")).filter(String::isNotBlank).joinToString("\n").ifEmpty { null },
        )
    }

    private fun minutes(arguments: JSONObject) = arguments.optInt("duration_minutes", 60).coerceIn(1, 14 * 1_440)

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val (into, calendarName) = calendar.ready().main()
        val start = parseEventStart(arguments.getString("start_iso"))
        val rule = repeatRules[arguments.optString("repeat").lowercase(Locale.ROOT)]
        val length = if (start.allDay) 86_400_000L else minutes(arguments) * 60_000L
        val id = calendar.resolver.insert(Events.CONTENT_URI, ContentValues().apply {
            put(Events.CALENDAR_ID, into)
            put(Events.TITLE, arguments.getString("title").trim().take(500))
            put(Events.DTSTART, start.millis)
            // Android wants a length for repeating events and an end for the others.
            if (rule == null) put(Events.DTEND, start.millis + length) else { put(Events.RRULE, rule); put(Events.DURATION, if (start.allDay) "P1D" else "PT${length / 60_000}M") }
            put(Events.ALL_DAY, if (start.allDay) 1 else 0)
            put(Events.EVENT_TIMEZONE, if (start.allDay) "UTC" else ZoneId.systemDefault().id)
            arguments.optString("location").takeIf(String::isNotBlank)?.let { put(Events.EVENT_LOCATION, it) }
            arguments.optString("description").takeIf(String::isNotBlank)?.let { put(Events.DESCRIPTION, it) }
        })?.let(ContentUris::parseId) ?: throw IOException("The calendar did not accept this event.")
        runCatching {
            calendar.resolver.insert(Reminders.CONTENT_URI, ContentValues().apply {
                put(Reminders.EVENT_ID, id); put(Reminders.METHOD, Reminders.METHOD_ALERT); put(Reminders.MINUTES, arguments.optInt("reminder_minutes", 10).coerceIn(0, 40_320))
            })
        }
        return "Added to $calendarName: [id $id] ${calendar.event(id).line()}."
    }
}

class CalendarChangeEventTool(context: Context) : Tool {
    private val calendar = PhoneCalendar(context)
    override val name = "calendar_change_event"
    override val description = "Change or delete one calendar event by its id from calendar_upcoming. Send only what changes."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"id":{"type":"integer"},"delete":{"type":"boolean"},"title":{"type":"string"},
        "start_iso":{"type":"string","description":"New local start, e.g. 2026-12-19T14:30"},"duration_minutes":{"type":"integer"},
        "location":{"type":"string"},"description":{"type":"string"}},"required":["id"]}""",
    )

    private fun find(arguments: JSONObject): Event = calendar.ready().event(arguments.getLong("id")).also {
        if (!it.editable) throw IOException("\"${it.title}\" is in a calendar that cannot be changed from this phone.")
        if (it.repeats && !arguments.optBoolean("delete") && (arguments.has("start_iso") || arguments.has("duration_minutes")))
            throw IOException("\"${it.title}\" repeats, and moving it here would change every one of them. Tell the user to move it in the Calendar app.")
    }

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val event = find(arguments)
        val every = if (event.repeats) "This event repeats. Every one of them changes. " else ""
        if (arguments.optBoolean("delete")) return ToolApprovalRequest(name, "Delete “${event.title}”?", every.replace("changes", "is deleted") + showEventTime(event.start, event.allDay))
        val changes = listOf("title", "start_iso", "duration_minutes", "location", "description").filter(arguments::has).joinToString("\n") { "+ ${it.substringBefore('_')}: ${arguments.get(it)}" }
        return ToolApprovalRequest(name, "Change “${event.title}”?", every + "Now ${showEventTime(event.start, event.allDay)}", changes)
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val event = find(arguments)
        val address = ContentUris.withAppendedId(Events.CONTENT_URI, event.id)
        if (arguments.optBoolean("delete")) {
            if (calendar.resolver.delete(address, null, null) == 0) throw IOException("The calendar did not delete this event.")
            return "Deleted ${event.line()}."
        }
        val values = ContentValues()
        for ((from, to) in listOf("title" to Events.TITLE, "location" to Events.EVENT_LOCATION, "description" to Events.DESCRIPTION)) if (arguments.has(from)) values.put(to, arguments.getString(from))
        if (arguments.has("start_iso") || arguments.has("duration_minutes")) {
            val start = if (arguments.has("start_iso")) parseEventStart(arguments.getString("start_iso")) else EventStart(event.start, event.allDay)
            val length = when {
                start.allDay -> 86_400_000L
                arguments.has("duration_minutes") -> arguments.getInt("duration_minutes").coerceIn(1, 14 * 1_440) * 60_000L
                event.allDay -> 3_600_000L
                else -> (event.end - event.start).coerceAtLeast(60_000L)
            }
            values.put(Events.DTSTART, start.millis)
            values.put(Events.DTEND, start.millis + length)
            values.put(Events.ALL_DAY, if (start.allDay) 1 else 0)
            values.put(Events.EVENT_TIMEZONE, if (start.allDay) "UTC" else ZoneId.systemDefault().id)
        }
        require(values.size() > 0) { "Nothing to change. Send a new title, start_iso, duration_minutes, location or description, or delete." }
        if (calendar.resolver.update(address, values, null, null) == 0) throw IOException("The calendar did not change this event.")
        return "Changed: ${calendar.event(event.id).line()}."
    }
}
