package dev.natter.mobile.tasks

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.natter.mobile.ApiProviderStore
import dev.natter.mobile.ChatStore
import dev.natter.mobile.ChatTurn
import dev.natter.mobile.ErrorSummarizer
import dev.natter.mobile.ondevice.ON_DEVICE_ID
import dev.natter.mobile.ondevice.OnDeviceBackend
import dev.natter.mobile.FeatureSettingsStore
import dev.natter.mobile.InferenceBackend
import dev.natter.mobile.Plugin
import dev.natter.mobile.SecureTokenStore
import dev.natter.mobile.integrations.CalendarUpcomingTool
import dev.natter.mobile.integrations.EmailReadTool
import dev.natter.mobile.integrations.EmailSearchTool
import dev.natter.mobile.integrations.MailAccounts
import dev.natter.mobile.MainActivity
import dev.natter.mobile.OllamaBackend
import dev.natter.mobile.OpenAiCompatibleBackend
import dev.natter.mobile.ScheduledTaskRecord
import dev.natter.mobile.agent.ToolCallingLoop
import dev.natter.mobile.agent.buildChatSystemPrompt
import dev.natter.mobile.search.DuckDuckGoHtmlSearchProvider
import dev.natter.mobile.search.SafeWebFetcher
import dev.natter.mobile.search.WebFetchTool
import dev.natter.mobile.search.WebSearchTool
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object ScheduledTaskScheduler {
    private const val BACKUP_JOB = 4201
    private const val DUE_JOB = 4202
    private const val BACKUP_DELAY = 10 * 60_000L

    /** Plans the next run. The alarm is on time; the job behind it survives a restart of the phone. */
    fun sync(context: Context) {
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return
        val alarms = appContext.getSystemService(AlarmManager::class.java) ?: return
        val alarm = PendingIntent.getBroadcast(appContext, 0, Intent(appContext, ScheduledTaskReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val next = if (FeatureSettingsStore(appContext).load().runsTasks) withStore(appContext) { it.loadScheduledTasks() }.filter { it.enabled }.minOfOrNull { it.nextRunAt } else null
        if (next == null) {
            alarms.cancel(alarm)
            scheduler.cancel(BACKUP_JOB)
            return
        }
        // Not exact, because exact alarms need a permission meant for clocks and calendars.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm)
        scheduler.schedule(job(appContext, BACKUP_JOB).setMinimumLatency((next - System.currentTimeMillis()).coerceAtLeast(0) + BACKUP_DELAY).setPersisted(true).build())
    }

    fun runDue(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.schedule(
            // Older Androids refuse a job without any condition, and a phone model needs none.
            job(context, DUE_JOB).setMinimumLatency(0).build(),
        )
    }

    private fun job(context: Context, id: Int) = JobInfo.Builder(id, ComponentName(context, ScheduledTaskJobService::class.java)).setRequiredNetworkType(
        // A model on the phone needs no internet.
        if (context.getSharedPreferences("natter", Context.MODE_PRIVATE).getString("active_provider_id", "") == ON_DEVICE_ID) JobInfo.NETWORK_TYPE_NONE else JobInfo.NETWORK_TYPE_ANY,
    )
}

class ScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) = ScheduledTaskScheduler.runDue(context.applicationContext)
}

object ScheduledTaskRunner {
    private const val CHANNEL_ID = "scheduled_tasks"

    suspend fun runTask(context: Context, task: ScheduledTaskRecord): ScheduledTaskRecord {
        val appContext = context.applicationContext
        val store = ChatStore(appContext)
        val now = System.currentTimeMillis()
        val resultText = StringBuilder()
        var status = "Completed"
        try {
            val (backend, defaultModel) = resolveConfiguredBackend(appContext)
            val model = task.model.ifBlank { defaultModel }
            require(model.isNotBlank()) { "No model selected or configured for scheduled task." }

            val sysPrompt = buildChatSystemPrompt(
                webToolsEnabled = task.useWebSearch,
                toolsEnabled = true,
                customSystemPrompt = "This is a scheduled background run for task '${task.title}'. Be concise and actionable.",
            )
            val turns = buildList {
                sysPrompt?.let { add(ChatTurn("system", it)) }
                add(ChatTurn("user", task.prompt))
            }

            val plugins = FeatureSettingsStore(appContext).load().plugins
            // Only tools that read. Nobody is there to confirm anything else.
            val tools = buildList {
                if (task.useWebSearch) { add(WebSearchTool(DuckDuckGoHtmlSearchProvider())); add(WebFetchTool(SafeWebFetcher())) }
                if (Plugin.CALENDAR in plugins) add(CalendarUpcomingTool(appContext))
                if (Plugin.EMAIL in plugins) MailAccounts.load(SecureTokenStore(appContext))?.let { add(EmailSearchTool(it)); add(EmailReadTool(it)) }
            }
            if (tools.isNotEmpty()) {
                val runtime = ToolRuntime(tools)
                try {
                    ToolCallingLoop(backend = backend, runtime = runtime, defaultSystemPrompt = null).run(
                        model = model,
                        inputTurns = turns,
                        context = ToolContext(sessionId = "task-${task.id}"),
                        onToken = { resultText.append(it) },
                    )
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    resultText.clear()
                    backend.streamChat(model = model, turns = turns, onToken = { resultText.append(it) })
                }
            } else {
                backend.streamChat(model = model, turns = turns, onToken = { resultText.append(it) })
            }
            if (resultText.isBlank()) resultText.append("(Model returned an empty response)")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val summary = ErrorSummarizer.summarize(failure, task.model.ifBlank { "default" }).message
            status = "Failed"
            resultText.clear()
            resultText.append(summary)
        }

        // The task may have been edited or deleted while it ran.
        val current = store.loadScheduledTasks().firstOrNull { it.id == task.id } ?: return task
        val updated = current.copy(
            lastRunAt = now,
            nextRunAt = nextRun(current.nextRunAt, current.intervalMinutes, now),
            // A task that runs once is done, unless it was only tried out before its time.
            enabled = current.enabled && (current.intervalMinutes > 0 || current.nextRunAt > now),
            lastStatus = status,
            lastOutput = resultText.toString().take(16_000),
        )
        store.saveScheduledTask(updated)
        postNotification(appContext, updated)
        return updated
    }

    private fun resolveConfiguredBackend(context: Context): Pair<InferenceBackend, String> {
        val prefs = context.getSharedPreferences("natter", Context.MODE_PRIVATE)
        val activeProviderId = prefs.getString("active_provider_id", "").orEmpty()
        val savedModel = prefs.getString("model", "").orEmpty()
        // Never moves to another source: an error is better than sending a private task somewhere else.
        if (activeProviderId == ON_DEVICE_ID) return OnDeviceBackend(context) to prefs.getString("model_$ON_DEVICE_ID", "").orEmpty()
        if (activeProviderId.isNotBlank()) {
            val providerStore = ApiProviderStore(context)
            val profile = providerStore.load().firstOrNull { it.id == activeProviderId }
            if (profile != null) {
                return OpenAiCompatibleBackend(
                    profile.endpoint,
                    providerStore.apiKey(profile.id).orEmpty(),
                    profile.supportsReasoningEffort,
                ) to savedModel
            }
        }
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        require(endpoint.isNotBlank()) { "Connect to Ollama or an API provider before running scheduled tasks." }
        return OllamaBackend(endpoint) to savedModel
    }

    private fun postNotification(context: Context, task: ScheduledTaskRecord) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Scheduled tasks", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val openIntent = PendingIntent.getActivity(
            context,
            task.id.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.OPEN_TASKS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (task.lastStatus == "Completed") "Task ready: ${task.title}" else "Task failed: ${task.title}"
        val preview = task.lastOutput.orEmpty().replace('\n', ' ').take(160)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(title)
            .setContentText(preview)
            .setStyle(Notification.BigTextStyle().bigText(preview))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(5000 + (task.id.hashCode() and 0x7FF), notification) }
    }
}

class ScheduledTaskJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        val appContext = applicationContext
        serviceScope.launch {
            try {
                // The alarm and its backup must not run the same task twice.
                oneAtATime.withLock {
                    if (FeatureSettingsStore(appContext).load().runsTasks) {
                        withStore(appContext) { it.loadScheduledTasks() }.filter { it.enabled && it.nextRunAt <= System.currentTimeMillis() }
                            .forEach { ScheduledTaskRunner.runTask(appContext, it) }
                    }
                }
            } finally {
                ScheduledTaskScheduler.sync(appContext)
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        serviceScope.coroutineContext.cancelChildren()
        return true
    }

    private companion object { val oneAtATime = Mutex() }
}
