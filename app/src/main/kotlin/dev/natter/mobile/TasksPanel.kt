package dev.natter.mobile

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.natter.mobile.tasks.ScheduledTaskRunner
import dev.natter.mobile.tasks.ScheduledTaskScheduler
import dev.natter.mobile.tasks.TaskRepeat
import dev.natter.mobile.tasks.firstRun
import dev.natter.mobile.tasks.nextRun
import dev.natter.mobile.tasks.taskWhen
import dev.natter.mobile.tasks.withStore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the AI does by itself at a set time. */
@Composable
internal fun TasksPanel(enabled: Boolean, onEnable: () -> Unit, onCreate: () -> Unit, onDismiss: () -> Unit, onCloseAll: (() -> Unit)?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<ScheduledTaskRecord>?>(null) }
    var editing by remember { mutableStateOf<ScheduledTaskRecord?>(null) }
    var creating by remember { mutableStateOf(false) }
    suspend fun load() { tasks = withContext(Dispatchers.IO) { withStore(context) { it.loadScheduledTasks() } } }
    fun change(work: (ChatStore) -> Unit) = scope.launch { withContext(Dispatchers.IO) { withStore(context, work); ScheduledTaskScheduler.sync(context) }; load() }
    LaunchedEffect(Unit) { load() }
    NatterPanel("Scheduled tasks", onDismiss, subtitle = "The AI does these by itself and tells you the result", onCloseAll = onCloseAll, footer = {
        PanelButton("New task", { creating = true; onCreate() }, icon = Icons.Outlined.Add)
    }) {
        if (!enabled) PanelGroup { PanelRow("Scheduled tasks are off", subtitle = "Tap to turn them on", icon = Icons.Outlined.Schedule, onClick = onEnable) }
        val found = tasks
        if (found != null && found.isEmpty()) PanelNote("Nothing scheduled yet. You can also ask in a chat, such as “every morning at 8, tell me today's cricket news”.")
        if (!found.isNullOrEmpty()) PanelGroup {
            found.forEach { task ->
                PanelRow(
                    task.title,
                    subtitle = taskWhen(task) + task.lastStatus?.let { " · " + if (it == "Completed") "worked last time" else "failed last time" }.orEmpty(),
                    trailing = {
                        Switch(
                            task.enabled,
                            { on ->
                                // A time that passed while the task was off must not start it at once.
                                val now = System.currentTimeMillis()
                                val next = if (task.intervalMinutes > 0) nextRun(task.nextRunAt, task.intervalMinutes, now) else firstRun(Instant.ofEpochMilli(task.nextRunAt).atZone(ZoneId.systemDefault()).toLocalTime(), null, ZonedDateTime.now())
                                change { it.saveScheduledTask(task.copy(enabled = on, nextRunAt = if (on && task.nextRunAt <= now) next else task.nextRunAt)) }
                            },
                            Modifier.semantics { contentDescription = "Run ${task.title}" }, colors = natterSwitchColors(),
                        )
                    },
                    onClick = { editing = task },
                )
            }
        }
        PanelNote("They use the model you have selected at that time. Android may start them some minutes late to save battery.")
    }
    if (creating || editing != null) TaskPanel(
        editing,
        onSave = { task -> creating = false; editing = null; change { it.saveScheduledTask(task) }; if (!enabled) onEnable() },
        onDelete = { task -> editing = null; change { it.deleteScheduledTask(task.id) } },
        onDismiss = { creating = false; editing = null; scope.launch { load() } },
    )
}

@Composable
private fun TaskPanel(task: ScheduledTaskRecord?, onSave: (ScheduledTaskRecord) -> Unit, onDelete: (ScheduledTaskRecord) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val at = remember { task?.let { Instant.ofEpochMilli(it.nextRunAt).atZone(ZoneId.systemDefault()) } }
    var title by rememberSaveable { mutableStateOf(task?.title.orEmpty()) }
    var prompt by rememberSaveable { mutableStateOf(task?.prompt.orEmpty()) }
    var minutes by rememberSaveable { mutableIntStateOf(task?.intervalMinutes ?: TaskRepeat.DAILY.minutes) }
    var hour by rememberSaveable { mutableIntStateOf(at?.hour ?: 8) }
    var minute by rememberSaveable { mutableIntStateOf(at?.minute ?: 0) }
    // The day of a weekly task, or of one that runs once. Null is the next time it is that time.
    var day by rememberSaveable { mutableStateOf(at?.toLocalDate()?.takeIf { minutes > 0 || at.isAfter(ZonedDateTime.now()) }) }
    val picksDay = minutes == TaskRepeat.ONCE.minutes || minutes == TaskRepeat.WEEKLY.minutes
    val next = nextRun(firstRun(LocalTime.of(hour, minute), day.takeIf { picksDay }, ZonedDateTime.now()), minutes, System.currentTimeMillis())
    var web by rememberSaveable { mutableStateOf(task?.useWebSearch ?: false) }
    var running by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf(task?.lastOutput) }
    NatterPanel(if (task == null) "New task" else "Task", onDismiss, footer = {
        PanelButton("Save", {
            val name = title.trim().ifEmpty { prompt.trim().take(40) }
            onSave((task ?: ScheduledTaskRecord(UUID.randomUUID().toString(), name, "", "", minutes, nextRunAt = next)).copy(title = name, prompt = prompt.trim(), intervalMinutes = minutes, useWebSearch = web, nextRunAt = next, enabled = true, lastOutput = result))
        }, enabled = prompt.isNotBlank() && !running && next > System.currentTimeMillis())
    }) {
        PanelField(title, { title = it.take(100) }, "Name", "Morning news")
        PanelField(prompt, { prompt = it.take(4_000) }, "What should Natter do?", "Tell me the most important news of today in 5 points", minLines = 3, maxLines = 7)
        PanelLabel("When")
        PanelChoices((TaskRepeat.entries.map { it.minutes to it.label } + listOfNotNull(task?.intervalMinutes?.let { it to "Every $it min" })).distinctBy { it.first }, minutes) { minutes = it }
        PanelGroup {
            PanelRow(if (minutes == TaskRepeat.HOURLY.minutes) "First time" else "Time", icon = Icons.Outlined.Schedule, subtitle = "%02d:%02d".format(hour, minute), onClick = {
                TimePickerDialog(context, { _, h, m -> hour = h; minute = m }, hour, minute, DateFormat.is24HourFormat(context)).show()
            })
            if (picksDay) PanelRow("Day", icon = Icons.Outlined.CalendarMonth, subtitle = Instant.ofEpochMilli(next).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEEE d MMMM")), onClick = {
                val shown = Instant.ofEpochMilli(next).atZone(ZoneId.systemDefault())
                DatePickerDialog(context, { _, y, m, d -> day = LocalDate.of(y, m + 1, d) }, shown.year, shown.monthValue - 1, shown.dayOfMonth).show()
            })
            PanelSwitchRow("Search the web", "Search words go to DuckDuckGo", web) { web = it }
        }
        if (next <= System.currentTimeMillis()) PanelNote("That time has already passed. Pick a later one.", error = true)
        if (task != null) {
            PanelButton("Run it now", {
                running = true
                scope.launch {
                    try { result = withContext(Dispatchers.IO) { ScheduledTaskRunner.runTask(context, task) }.lastOutput } finally { running = false }
                }
            }, kind = PanelButtonKind.QUIET, loading = running, icon = Icons.Outlined.PlayArrow)
            result?.takeIf(String::isNotBlank)?.let {
                PanelLabel("Last result")
                MarkdownMessage(it, onCopyCode = {})
            }
            PanelButton("Delete task", { deleting = true }, kind = PanelButtonKind.DANGER)
        }
    }
    if (deleting && task != null) NatterDialog("Delete this task?", { deleting = false }, "Delete", { deleting = false; onDelete(task) }, "“${task.title}” will not run again.", destructive = true)
}
