package dev.natter.mobile.integrations

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Calendar

/** Starts a countdown timer in the phone's Clock app (also used for "remind me in N minutes"). */
class SetTimerTool(private val context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "set_timer"
    override val description =
        "Start a countdown timer or short reminder in the phone's Clock app after confirmation. Use for 'set a timer for 10 minutes' or 'remind me in 5 minutes to check the oven'."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("duration_seconds", JSONObject().put("type", "integer").put("description", "Timer length in seconds (1 to 86400)"))
                .put("message", JSONObject().put("type", "string").put("description", "Optional label shown on the timer, e.g. 'Check the oven'")),
        )
        .put("required", JSONArray().put("duration_seconds"))

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val seconds = arguments.optInt("duration_seconds", 0).coerceIn(1, MAX_SECONDS)
        val message = arguments.optString("message").trim()
        return ToolApprovalRequest(
            toolName = name,
            title = "Start a ${formatDuration(seconds)} timer?",
            summary = if (message.isNotBlank()) "Label: $message" else "Opens the Clock app timer",
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val seconds = arguments.optInt("duration_seconds", 0)
        if (seconds !in 1..MAX_SECONDS) throw IOException("Timer length must be between 1 second and 24 hours.")
        val message = arguments.optString("message").trim().take(120)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (message.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val startedSilently = runCatching {
            appContext.startActivity(Intent(intent).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
            true
        }.getOrDefault(false)
        if (!startedSilently) {
            runCatching {
                appContext.startActivity(Intent(intent).putExtra(AlarmClock.EXTRA_SKIP_UI, false))
            }.getOrElse {
                throw IOException("No Clock app is available to start this timer.")
            }
        }
        return (if (startedSilently) "Started" else "Opened the Clock app with") + " a ${formatDuration(seconds)} timer" +
            if (message.isNotBlank()) " labelled '$message'." else "."
    }

    private fun formatDuration(seconds: Int): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return buildList {
            if (hours > 0) add("${hours}h")
            if (minutes > 0) add("${minutes}m")
            if (secs > 0 || isEmpty()) add("${secs}s")
        }.joinToString(" ")
    }

    companion object {
        const val MAX_SECONDS = 24 * 60 * 60
    }
}

/** Sets an alarm (or same-time-daily reminder) in the phone's Clock app. */
class SetAlarmTool(private val context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "set_alarm"
    override val description =
        "Set an alarm or a reminder at a clock time (e.g. 'wake me at 7:30', 'remind me at 15:00 to call mom') after confirmation. For a reminder on a future date, use calendar_create_event instead."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("hour", JSONObject().put("type", "integer").put("description", "Hour in 24-hour format (0-23)"))
                .put("minute", JSONObject().put("type", "integer").put("description", "Minute (0-59)"))
                .put("message", JSONObject().put("type", "string").put("description", "Optional label, e.g. 'Call mom'"))
                .put(
                    "days",
                    JSONObject().put("type", "array").put("description", "Optional repeating days as Calendar constants 1=Sunday .. 7=Saturday; omit for a one-time alarm")
                        .put("items", JSONObject().put("type", "integer")),
                )
                .put("skip_ui", JSONObject().put("type", "boolean").put("description", "Create silently if the Clock app supports it (default true)")),
        )
        .put("required", JSONArray().put("hour").put("minute"))

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val hour = arguments.optInt("hour", -1)
        val minute = arguments.optInt("minute", -1)
        val time = if (hour in 0..23 && minute in 0..59) "%02d:%02d".format(hour, minute) else "invalid time"
        val message = arguments.optString("message").trim()
        val days = arguments.optJSONArray("days")
        return ToolApprovalRequest(
            toolName = name,
            title = "Set an alarm for $time?",
            summary = buildString {
                if (message.isNotBlank()) append("Label: $message")
                if (days != null && days.length() > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("Repeats on ${(0 until days.length()).mapNotNull { dayName(days.optInt(it)) }.joinToString(", ")}")
                }
            },
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val hour = arguments.optInt("hour", -1)
        val minute = arguments.optInt("minute", -1)
        if (hour !in 0..23 || minute !in 0..59) throw IOException("Provide a valid 24-hour time (hour 0-23, minute 0-59).")
        val message = arguments.optString("message").trim().take(120)
        val days = arguments.optJSONArray("days")?.let { array ->
            (0 until array.length()).map { array.optInt(it) }.filter { it in Calendar.SUNDAY..Calendar.SATURDAY }.distinct()
        }.orEmpty()
        val skipUi = if (arguments.has("skip_ui")) arguments.optBoolean("skip_ui", true) else true

        fun buildIntent(skip: Boolean) = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (message.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            if (days.isNotEmpty()) putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
            putExtra(AlarmClock.EXTRA_SKIP_UI, skip)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val createdSilently = if (skipUi) {
            try {
                appContext.startActivity(buildIntent(skip = true))
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        } else false
        if (!createdSilently) {
            runCatching { appContext.startActivity(buildIntent(skip = false)) }.getOrElse {
                throw IOException("No Clock app is available to set this alarm.")
            }
        }
        val time = "%02d:%02d".format(hour, minute)
        val repeatText = if (days.isEmpty()) "" else " repeating on ${days.mapNotNull { dayName(it) }.joinToString(", ")}"
        return if (createdSilently) {
            "Alarm set for $time$repeatText" + if (message.isNotBlank()) " ($message)." else "."
        } else {
            "Opened the Clock app with an alarm for $time$repeatText ready to save."
        }
    }

    private fun dayName(day: Int): String? = when (day) {
        Calendar.SUNDAY -> "Sun"
        Calendar.MONDAY -> "Mon"
        Calendar.TUESDAY -> "Tue"
        Calendar.WEDNESDAY -> "Wed"
        Calendar.THURSDAY -> "Thu"
        Calendar.FRIDAY -> "Fri"
        Calendar.SATURDAY -> "Sat"
        else -> null
    }
}

const val CLOCK_TOOLS_GUIDE: String =
    "Timers, alarms and reminders are available: use set_timer for countdowns and 'remind me in N minutes/hours' (message becomes the timer label), set_alarm for a reminder at a clock time today/tomorrow or repeating daily, and calendar_create_event for reminders on a specific date. Always convert relative times using the current date and time above."
