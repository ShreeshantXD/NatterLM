package dev.natter.mobile.tasks

import android.content.Context
import dev.natter.mobile.ChatStore
import dev.natter.mobile.ScheduledTaskRecord
import dev.natter.mobile.integrations.parseClock
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import org.json.JSONObject

/** How often a task runs, in the minutes the database keeps. 0 runs once. */
internal enum class TaskRepeat(val minutes: Int, val label: String) {
    ONCE(0, "Once"), HOURLY(60, "Hourly"), DAILY(1_440, "Daily"), WEEKLY(10_080, "Weekly");
}

/** The first time a task runs: at [time] on [date], or the next time the clock shows it. */
internal fun firstRun(time: LocalTime, date: LocalDate?, now: ZonedDateTime): Long {
    val chosen = (date ?: now.toLocalDate()).atTime(time).atZone(now.zone)
    return (if (date == null && !chosen.isAfter(now)) chosen.plusDays(1) else chosen).toInstant().toEpochMilli()
}

/** The next run after [now], keeping the time of day even when the clocks change. */
internal fun nextRun(previous: Long, minutes: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
    if (previous > now || minutes <= 0) return previous
    if (minutes % 1_440 != 0) return previous + ((now - previous) / (minutes * 60_000L) + 1) * minutes * 60_000L
    val days = minutes / 1_440L
    var next = Instant.ofEpochMilli(previous).atZone(zone)
    next = next.plusDays(((now - previous) / 86_400_000L / days) * days)
    while (next.toInstant().toEpochMilli() <= now) next = next.plusDays(days)
    return next.toInstant().toEpochMilli()
}

internal fun taskWhen(task: ScheduledTaskRecord, zone: ZoneId = ZoneId.systemDefault()): String {
    val at = Instant.ofEpochMilli(task.nextRunAt).atZone(zone)
    fun show(pattern: String) = at.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    return when (task.intervalMinutes) {
        0 -> "Once, ${show("EEE d MMM HH:mm")}"
        1_440 -> "Every day at ${show("HH:mm")}"
        10_080 -> "Every ${show("EEEE")} at ${show("HH:mm")}"
        60 -> "Every hour"
        else -> "Every ${task.intervalMinutes} minutes"
    }
}

// The database helper is only closeable by interface from Android 10 on.
internal fun <T> withStore(context: Context, work: (ChatStore) -> T): T = ChatStore(context).let { store -> try { work(store) } finally { store.close() } }

class ScheduleTaskTool(context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "schedule_task"
    override val description =
        "Have the AI do something later by itself, once or again and again, and notify the user with the result, e.g. a news summary every morning. For a simple reminder use set_alarm or calendar_create_event."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"title":{"type":"string"},
        "prompt":{"type":"string","description":"The complete instruction to carry out then. It cannot see this chat"},
        "time":{"type":"string","description":"24-hour time, e.g. 08:00"},"repeat":{"type":"string","enum":["once","hourly","daily","weekly"]},
        "date":{"type":"string","description":"First day, e.g. 2026-12-19. Left out: the next time it is that time"},
        "web":{"type":"boolean","description":"true if it needs to search the web"}},"required":["title","prompt","time","repeat"]}""",
    )

    private fun read(arguments: JSONObject): ScheduledTaskRecord {
        val (hour, minute) = parseClock(arguments.getString("time")) ?: throw IOException("time must look like 08:00.")
        val repeat = TaskRepeat.entries.firstOrNull { it.name.equals(arguments.getString("repeat").trim(), true) } ?: throw IOException("repeat must be once, hourly, daily or weekly.")
        val date = arguments.optString("date").takeIf(String::isNotBlank)?.let { runCatching { LocalDate.parse(it.trim().take(10)) }.getOrElse { throw IOException("date must look like 2026-12-19.") } }
        val now = ZonedDateTime.now()
        val at = firstRun(LocalTime.of(hour, minute), date, now)
        if (at <= now.toInstant().toEpochMilli()) throw IOException("That time has already passed.")
        val prompt = arguments.getString("prompt").trim()
        require(prompt.isNotEmpty()) { "prompt is empty." }
        return ScheduledTaskRecord(UUID.randomUUID().toString(), arguments.getString("title").trim().ifEmpty { prompt.take(40) }, prompt, "", repeat.minutes, arguments.optBoolean("web"), nextRunAt = at)
    }

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest = read(arguments).let {
        ToolApprovalRequest(name, "Schedule “${it.title}”?", taskWhen(it) + if (it.useWebSearch) " · Searches the web" else "", it.prompt)
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val task = read(arguments)
        withStore(appContext) { it.saveScheduledTask(task) }
        ScheduledTaskScheduler.sync(appContext)
        return "Scheduled \"${task.title}\": ${taskWhen(task)}. The user finds it under Settings, Scheduled tasks. Android may start it some minutes late to save battery."
    }
}

class ListTasksTool(context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "scheduled_tasks"
    override val description = "List the user's scheduled tasks, or delete one by its number in that list."
    override val permission = ToolPermission.ALLOW
    // A task's last result can hold text from a web page or an email.
    override val outsideContent = true
    override val privateContent = true
    override val inputSchema = JSONObject("""{"type":"object","properties":{"delete":{"type":"integer","description":"Number of the task to delete"}}}""")

    private fun tasks() = withStore(appContext) { it.loadScheduledTasks() }
    private fun chosen(arguments: JSONObject) = tasks().getOrNull(arguments.getInt("delete") - 1) ?: throw IOException("There is no task with that number.")

    override fun needsApproval(arguments: JSONObject) = arguments.has("delete")

    override fun describeApproval(context: ToolContext, arguments: JSONObject) = chosen(arguments).let { ToolApprovalRequest(name, "Delete the task “${it.title}”?", taskWhen(it)) }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        if (arguments.has("delete")) {
            val task = chosen(arguments)
            withStore(appContext) { it.deleteScheduledTask(task.id) }
            ScheduledTaskScheduler.sync(appContext)
            return "Deleted \"${task.title}\"."
        }
        return tasks().withIndex().joinToString("\n") { (index, task) ->
            "${index + 1}. ${task.title} · ${taskWhen(task)}${if (task.enabled) "" else " · off"}${task.lastOutput?.let { " · last result: ${it.replace('\n', ' ').take(200)}" }.orEmpty()}"
        }.ifEmpty { "There are no scheduled tasks." }
    }
}
