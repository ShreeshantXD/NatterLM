package dev.natter.mobile.tasks

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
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

object ScheduledTaskScheduler {
    private const val JOB_ID = 4201

    fun sync(context: Context) {
        val appContext = context.applicationContext
        val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return
        val settings = FeatureSettingsStore(appContext).load()
        val tasks = ChatStore(appContext).loadScheduledTasks()
        val hasEnabledTasks = settings.scheduledTasksEnabled && !settings.liteMode && tasks.any { it.enabled }
        if (!hasEnabledTasks) {
            scheduler.cancel(JOB_ID)
            return
        }
        val minIntervalMinutes = tasks.filter { it.enabled }.minOfOrNull { it.intervalMinutes }?.coerceAtLeast(15) ?: 60
        val job = JobInfo.Builder(JOB_ID, ComponentName(appContext, ScheduledTaskJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(minIntervalMinutes * 60_000L, flexMillis(minIntervalMinutes))
            .setPersisted(true)
            .build()
        scheduler.schedule(job)
    }

    /** Android's smallest allowed flex window: 5 minutes or 5% of the period. */
    fun flexMillis(intervalMinutes: Int): Long = maxOf(5 * 60_000L, intervalMinutes * 60_000L / 20)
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
                customSystemPrompt = "This is a scheduled background run for task '${task.title}'. Be concise and actionable.",
            )
            val turns = buildList {
                sysPrompt?.let { add(ChatTurn("system", it)) }
                add(ChatTurn("user", task.prompt))
            }

            if (task.useWebSearch) {
                val runtime = ToolRuntime(
                    listOf(
                        WebSearchTool(DuckDuckGoHtmlSearchProvider()),
                        WebFetchTool(SafeWebFetcher()),
                    ),
                )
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
            nextRunAt = now + current.intervalMinutes.coerceAtLeast(15) * 60_000L,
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
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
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
                val settings = FeatureSettingsStore(appContext).load()
                if (settings.scheduledTasksEnabled && !settings.liteMode) {
                    val now = System.currentTimeMillis()
                    val due = ChatStore(appContext).loadScheduledTasks()
                        // Jobs may fire up to the flex window early; without this the run would wait a whole extra period.
                        .filter { it.enabled && it.nextRunAt - ScheduledTaskScheduler.flexMillis(it.intervalMinutes) <= now }
                    for (task in due) {
                        ScheduledTaskRunner.runTask(appContext, task)
                    }
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        serviceScope.coroutineContext.cancelChildren()
        return true
    }
}
