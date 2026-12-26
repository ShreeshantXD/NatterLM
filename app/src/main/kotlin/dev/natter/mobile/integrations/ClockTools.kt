package dev.natter.mobile.integrations

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import kotlinx.coroutines.delay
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

/** An alarm this app asked the Clock app for. [at] is when a one-time alarm rings, or 0 for a repeating one. */
internal data class KnownAlarm(val hour: Int, val minute: Int, val label: String, val days: List<Int>, val at: Long) {
    val time get() = clockTime(hour, minute)
    fun line() = time + (if (days.isEmpty()) "" else " on " + days.mapNotNull(::dayName).joinToString(", ")) + if (label.isEmpty()) "" else " ($label)"
}

private fun clockTime(hour: Int, minute: Int) = "%02d:%02d".format(java.util.Locale.US, hour, minute)

private fun dayName(day: Int): String? = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").getOrNull(day - 1)

/** Reads "7:05", "07:05" or "7:05 pm". */
internal fun parseClock(text: String): Pair<Int, Int>? {
    val (hours, minutes, half) = Regex("""\s*(\d{1,2})(?:[:.](\d{2}))?\s*([ap]m)?\s*""", RegexOption.IGNORE_CASE).matchEntire(text)?.destructured ?: return null
    if (minutes.isEmpty() && half.isEmpty()) return null
    val hour = hours.toInt().let { if (half.isEmpty()) it else if (it !in 1..12) -1 else it % 12 + if (half.lowercase() == "pm") 12 else 0 }
    return (hour to (minutes.toIntOrNull() ?: 0)).takeIf { it.first in 0..23 && it.second in 0..59 }
}

/** No app can read the Clock app's alarms, so this remembers the ones set from here. */
internal class AlarmBook(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("natter_alarms", Context.MODE_PRIVATE)

    fun load(now: Long = System.currentTimeMillis()): List<KnownAlarm> = runCatching {
        val rows = JSONArray(prefs.getString("alarms", "[]"))
        List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val days = row.getJSONArray("days")
            KnownAlarm(row.getInt("hour"), row.getInt("minute"), row.getString("label"), List(days.length()) { days.getInt(it) }, row.getLong("at"))
        }
    }.getOrDefault(emptyList()).filter { it.at == 0L || it.at > now }

    fun remove(hour: Int, minute: Int) = save(load().filterNot { it.hour == hour && it.minute == minute })
    fun add(alarm: KnownAlarm) = save(load() + alarm)

    private fun save(alarms: List<KnownAlarm>) = prefs.edit().putString("alarms", JSONArray(alarms.map { alarm ->
        JSONObject().put("hour", alarm.hour).put("minute", alarm.minute).put("label", alarm.label).put("days", JSONArray(alarm.days)).put("at", alarm.at)
    }).toString()).apply()
}

private fun openClock(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.getOrElse { throw IOException("The Clock app on this phone does not allow this.") }
}

private fun cancelInClock(context: Context, hour: Int, minute: Int) = openClock(
    context,
    Intent(AlarmClock.ACTION_DISMISS_ALARM).putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
        .putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute),
)

private const val CLOCK_IS_SILENT = "The Clock app does not confirm this, so tell the user to check it there; list_alarms with open=true shows them the list."

/** Sets an alarm in the phone's Clock app, or changes one. */
class SetAlarmTool(context: Context) : Tool {
    private val appContext = context.applicationContext
    private val book = AlarmBook(appContext)
    override val name = "set_alarm"
    override val description =
        "Set an alarm in the phone's Clock app, or change one. To change the time, days or label of an alarm, give its old time in replaces and the complete new alarm. For a reminder on a later date use calendar_create_event."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{
        "hour":{"type":"integer","description":"0-23"},"minute":{"type":"integer","description":"0-59"},
        "message":{"type":"string","description":"Label, e.g. Call mom"},
        "days":{"type":"array","items":{"type":"integer"},"description":"Repeating days, 1=Sunday to 7=Saturday. Left out: rings once"},
        "replaces":{"type":"string","description":"Time of the alarm to change, e.g. 07:30"}},"required":["hour","minute"]}""",
    )

    private fun read(arguments: JSONObject): KnownAlarm {
        val hour = arguments.optInt("hour", -1)
        val minute = arguments.optInt("minute", -1)
        if (hour !in 0..23 || minute !in 0..59) throw IOException("Give a valid 24-hour time: hour 0-23 and minute 0-59.")
        val days = arguments.optJSONArray("days")?.let { list -> List(list.length()) { list.optInt(it) } }.orEmpty().filter { it in Calendar.SUNDAY..Calendar.SATURDAY }.distinct().sorted()
        val rings = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1) }
        return KnownAlarm(hour, minute, arguments.optString("message").trim().take(120), days, if (days.isEmpty()) rings.timeInMillis else 0L)
    }

    private fun replaced(arguments: JSONObject): Pair<Int, Int>? = arguments.optString("replaces").takeIf(String::isNotBlank)
        ?.let { parseClock(it) ?: throw IOException("replaces must be a time such as 07:30.") }

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val alarm = read(arguments)
        val old = replaced(arguments)
        return ToolApprovalRequest(
            name,
            if (old == null) "Set an alarm for ${alarm.time}?" else "Change the ${clockTime(old.first, old.second)} alarm to ${alarm.time}?",
            listOf(if (alarm.days.isEmpty()) "Rings once" else "Repeats on ${alarm.days.mapNotNull(::dayName).joinToString(", ")}", alarm.label).filter(String::isNotEmpty).joinToString(" · "),
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val alarm = read(arguments)
        val old = replaced(arguments)
        if (old != null) {
            cancelInClock(appContext, old.first, old.second)
            book.remove(old.first, old.second)
            // The Clock app handles one request at a time.
            delay(1_500)
        }
        openClock(appContext, Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, alarm.hour).putExtra(AlarmClock.EXTRA_MINUTES, alarm.minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true).apply {
            if (alarm.label.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, alarm.label)
            if (alarm.days.isNotEmpty()) putExtra(AlarmClock.EXTRA_DAYS, ArrayList(alarm.days))
        })
        book.add(alarm)
        return if (old == null) "Alarm set for ${alarm.line()}." else "Asked the Clock app to turn off ${clockTime(old.first, old.second)}, and set ${alarm.line()}. $CLOCK_IS_SILENT"
    }
}

class CancelAlarmTool(context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "cancel_alarm"
    override val description = "Turn off an alarm in the phone's Clock app by its time."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject("""{"type":"object","properties":{"time":{"type":"string","description":"24-hour time of the alarm, e.g. 07:30"}},"required":["time"]}""")

    private fun time(arguments: JSONObject) = parseClock(arguments.getString("time")) ?: throw IOException("time must look like 07:30.")

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val (hour, minute) = time(arguments)
        return ToolApprovalRequest(name, "Turn off the ${clockTime(hour, minute)} alarm?", AlarmBook(appContext).load().firstOrNull { it.hour == hour && it.minute == minute }?.label?.ifEmpty { null } ?: "In the Clock app")
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val (hour, minute) = time(arguments)
        cancelInClock(appContext, hour, minute)
        AlarmBook(appContext).remove(hour, minute)
        return "Asked the Clock app to turn off the ${clockTime(hour, minute)} alarm. $CLOCK_IS_SILENT"
    }
}

class ListAlarmsTool(context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "list_alarms"
    override val description = "List the alarms set from this app and the time of the phone's next alarm. Set open to true to show the Clock app's full list to the user."
    override val permission = ToolPermission.ALLOW
    override val inputSchema = JSONObject("""{"type":"object","properties":{"open":{"type":"boolean"}}}""")

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        if (arguments.optBoolean("open")) openClock(appContext, Intent(AlarmClock.ACTION_SHOW_ALARMS))
        val next = appContext.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime
        val known = AlarmBook(appContext).load().sortedBy { it.hour * 60 + it.minute }
        return "Set from this app: ${known.joinToString("; ") { it.line() }.ifEmpty { "none" }}.\n" +
            "The phone's next alarm: ${next?.let { java.text.SimpleDateFormat("EEE yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: "none"}.\n" +
            "Android does not let apps read alarms made elsewhere" + if (arguments.optBoolean("open")) "; the Clock app now shows them all." else "."
    }
}

const val CLOCK_TOOLS_GUIDE: String =
    "Clock: set_timer for 'in N minutes', set_alarm for a clock time today or tomorrow or on repeating days. Work out relative times from the date and time above."
