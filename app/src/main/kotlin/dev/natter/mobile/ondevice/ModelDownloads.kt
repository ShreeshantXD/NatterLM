package dev.natter.mobile.ondevice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.format.Formatter
import dev.natter.mobile.MainActivity
import dev.natter.mobile.plainError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal enum class DownloadPhase { QUEUED, RUNNING, WAITING, CHECKING, PAUSED, FAILED }

internal data class DownloadState(
    val phase: DownloadPhase,
    val done: Long,
    val total: Long,
    val bytesPerSecond: Long = 0,
    val error: String? = null,
    /** A file being copied from this phone. It can be cancelled but not paused. */
    val local: Boolean = false,
) {
    val active get() = phase != DownloadPhase.PAUSED && phase != DownloadPhase.FAILED
}

/** An answer that trying again won't change. */
internal class DownloadRefused(message: String) : IOException(message)

/** Hugging Face itself and the hosts it sends downloads to. */
internal fun isHuggingFaceHost(url: HttpUrl): Boolean =
    url.isHttps && (url.host == "huggingface.co" || url.host.endsWith(".huggingface.co") || url.host.endsWith(".hf.co"))

/** Adds the missing end of [part] to it. A server that can't continue sends the whole file, which then starts over. */
internal suspend fun fetchRest(
    client: OkHttpClient,
    url: String,
    part: File,
    total: Long,
    allowed: (HttpUrl) -> Boolean = ::isHuggingFaceHost,
    onProgress: (Long) -> Unit,
) = withContext(Dispatchers.IO) {
    var address = url.toHttpUrl()
    repeat(6) {
        if (!allowed(address)) throw DownloadRefused("This download leads to an unknown site, so it was stopped. (Code: SITE)")
        val start = part.length()
        val call = client.newCall(Request.Builder().url(address).header("Accept-Encoding", "identity").apply { if (start > 0) header("Range", "bytes=$start-") }.build())
        val next = coroutineScope {
            // Pausing must not wait for a read that hangs.
            val stopper = launch { try { awaitCancellation() } finally { call.cancel() } }
            try {
                call.execute().use { response ->
                    if (response.isRedirect) return@use response.header("Location")?.let(address::resolve) ?: throw IOException("Bad redirect")
                    if (response.code == 416) part.delete()
                    if (response.code in 400..499 && response.code !in setOf(408, 416, 429)) throw DownloadRefused(plainError("", response.code))
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val goesOn = response.code == 206 && response.header("Content-Range")?.startsWith("bytes $start-") == true
                    if (response.code == 206 && !goesOn) throw IOException("Wrong part of the file")
                    var done = if (goesOn) start else 0
                    FileOutputStream(part, goesOn).use { output ->
                        val input = response.body.byteStream()
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            done += count
                            if (done > total) throw DownloadRefused("This file isn't the one that was expected. (Code: SIZE)")
                            output.write(buffer, 0, count)
                            onProgress(done)
                        }
                    }
                    null
                }
            } finally {
                stopper.cancel()
            }
        } ?: return@withContext
        address = next
    }
    throw IOException("Too many redirects")
}

/** Whether a finished file is complete and, where a SHA-256 is known, exactly the published one. */
internal fun isIntact(file: File, bytes: Long, sha256: String?): Boolean {
    if (file.length() != bytes) return false
    if (sha256 == null) return true
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 20)
        while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }.equals(sha256, ignoreCase = true)
}

/** Downloads models one after another. A download keeps its temporary name until it has passed the checks. */
internal object ModelDownloads {
    private const val SPARE_BYTES = 500L * 1024 * 1024
    private const val IMPORT = ".import.part"
    private const val SAVE_FAILED = "The model couldn't be saved. Try again. (Code: SAVE)"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()
    private val jobs = mutableMapOf<String, Job>()
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private val mutableStates = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val states: StateFlow<Map<String, DownloadState>> = mutableStates

    private fun part(context: Context, file: String) = File(PhoneModels.folder(context), "$file.part")
    private fun importPart(context: Context, file: String) = File(PhoneModels.folder(context), "$file$IMPORT")
    private fun set(file: String, state: DownloadState?) = mutableStates.update { if (state == null) it - file else it + (file to state) }

    /** Shows downloads that were cut off when the app was closed as paused, and clears copies that were cut off. */
    @Synchronized
    fun restore(context: Context) {
        PhoneModels.folder(context).listFiles().orEmpty()
            .filter { it.name.endsWith(IMPORT) && jobs[it.name.removeSuffix(IMPORT)]?.isActive != true }.forEach { it.delete() }
        val starters = PhoneModels.starters(context).map { it.file }.toSet()
        PhoneModels.known(context).values.forEach { model ->
            val done = part(context, model.file).length()
            // A starter has its own row anyway; any other model would be lost without one, even with nothing fetched yet.
            if ((done > 0 || model.file !in starters) && !PhoneModels.file(context, model.file).exists()) {
                mutableStates.update { if (model.file in it) it else it + (model.file to DownloadState(DownloadPhase.PAUSED, done, model.bytes)) }
            }
        }
    }

    private fun shortOfSpace(context: Context, bytes: Long): String? {
        val missing = bytes + SPARE_BYTES - PhoneModels.folder(context).usableSpace
        return if (missing <= 0) null else "Not enough space. Free up ${Formatter.formatShortFileSize(context, missing)} and try again. (Code: SPACE)"
    }

    /** Null when there is room, otherwise what to tell the user. */
    fun spaceProblem(context: Context, model: PhoneModel): String? = shortOfSpace(context, model.bytes - part(context, model.file).length())

    fun onMobileData(context: Context): Boolean = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    @Synchronized
    fun start(context: Context, model: PhoneModel, mobileDataAllowed: Boolean) {
        val app = context.applicationContext
        if (jobs[model.file]?.isActive == true) return
        if (runCatching { PhoneModels.saveRecord(app, model) }.isFailure) {
            set(model.file, DownloadState(DownloadPhase.FAILED, 0, model.bytes, error = SAVE_FAILED))
            return
        }
        set(model.file, DownloadState(DownloadPhase.QUEUED, part(app, model.file).length(), model.bytes))
        jobs[model.file] = scope.launch {
            try {
                turn.withLock { download(app, model, mobileDataAllowed) }
                set(model.file, null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                set(model.file, DownloadState(DownloadPhase.FAILED, part(app, model.file).length(), model.bytes, error = plainError(failure)))
            }
        }
        startService(app)
    }

    private fun startService(context: Context) {
        runCatching { context.startForegroundService(Intent(context, ModelDownloadService::class.java)) }
    }

    /** Copies a picked file in. Returns why it can't, or null once the copy is under way. */
    suspend fun add(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        try {
            var shown = ""
            var size = -1L
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    shown = it.getString(0).orEmpty()
                    if (!it.isNull(1)) size = it.getLong(1)
                }
            }
            val wanted = cleanName(shown)
            when {
                PhoneEngine.forFile(wanted) == null -> "Pick a file whose name ends in .gguf or .litertlm. (Code: FILE-TYPE)"
                !PhoneEngine.runsHere(app, wanted) -> "This app can't run this kind of file on your phone. (Code: FILE-TYPE)"
                size <= 0 -> "This file's size can't be read. Copy it to your Downloads folder and try again. (Code: SIZE)"
                else -> shortOfSpace(app, size) ?: run {
                    copy(app, wanted, size, app.contentResolver.openInputStream(uri) ?: throw IOException("No file"))
                    null
                }
            }
        } catch (_: Exception) {
            "This file couldn't be opened. Try again. (Code: OPEN)"
        }
    }

    @Synchronized
    private fun copy(context: Context, wanted: String, size: Long, input: InputStream) {
        val starters = PhoneModels.starters(context)
        val name = uniqueName(wanted, "added") { name ->
            PhoneModels.file(context, name).exists() || PhoneModels.recordFile(context, name).exists() || part(context, name).exists() ||
                name in states.value || starters.any { it.file == name && it.bytes != size }
        }
        val part = importPart(context, name)
        fun state(phase: DownloadPhase, done: Long, speed: Long = 0, error: String? = null) =
            set(name, DownloadState(phase, done, size, speed, error, local = true))
        state(DownloadPhase.RUNNING, 0)
        val job = scope.launch {
            // Cancelling must not wait for a read that hangs.
            val stopper = launch { try { awaitCancellation() } finally { runCatching { input.close() } } }
            try {
                var done = 0L
                var shown = SystemClock.elapsedRealtime()
                part.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        done += count
                        if (done > size) break
                        output.write(buffer, 0, count)
                        if (SystemClock.elapsedRealtime() - shown >= 700) {
                            shown = SystemClock.elapsedRealtime()
                            state(DownloadPhase.RUNNING, done)
                        }
                    }
                }
                ensureActive()
                if (done != size) throw IOException("The file didn't copy completely. Try again. (Code: SIZE)")
                state(DownloadPhase.CHECKING, size)
                modelProblem(part, name)?.let { throw IOException(it) }
                if (!part.renameTo(PhoneModels.file(context, name))) throw IOException(SAVE_FAILED)
                PhoneModels.takesTools(context, name)
                set(name, null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                val message = failure.message.orEmpty().takeIf { "(Code: " in it } ?: "The file couldn't be copied. Try again. (Code: COPY)"
                state(DownloadPhase.FAILED, 0, error = message)
            } finally {
                stopper.cancel()
                part.delete()
            }
        }
        job.invokeOnCompletion { runCatching { input.close() } }
        jobs[name] = job
        startService(context)
    }

    fun pause(context: Context, file: String) = stop(context, file, keep = true)
    fun cancel(context: Context, file: String) = stop(context, file, keep = false)

    @Synchronized
    private fun stop(context: Context, file: String, keep: Boolean) {
        val app = context.applicationContext
        val job = jobs.remove(file)
        scope.launch {
            job?.cancelAndJoin()
            // It may have finished just before the tap.
            val finished = PhoneModels.file(app, file).exists()
            if (!keep) {
                part(app, file).delete()
                if (!finished) PhoneModels.recordFile(app, file).delete()
            }
            val total = states.value[file]?.total
            set(file, if (keep && !finished && total != null) DownloadState(DownloadPhase.PAUSED, part(app, file).length(), total) else null)
        }
    }

    fun pauseAll(context: Context) = states.value.filterValues { it.active && !it.local }.keys.forEach { pause(context, it) }

    private suspend fun download(context: Context, model: PhoneModel, mobileDataAllowed: Boolean) {
        val part = part(context, model.file)
        val network = context.getSystemService(ConnectivityManager::class.java)
        var failures = 0
        while (part.length() < model.bytes) {
            spaceProblem(context, model)?.let { throw IOException(it) }
            // Checked before every try, so losing Wi-Fi doesn't quietly go on over mobile data.
            while (network.activeNetwork == null || !mobileDataAllowed && network.isActiveNetworkMetered) {
                set(model.file, DownloadState(DownloadPhase.WAITING, part.length(), model.bytes))
                delay(2_000)
            }
            val before = part.length()
            var since = SystemClock.elapsedRealtime()
            var counted = before
            var speed = 0L
            set(model.file, DownloadState(DownloadPhase.RUNNING, before, model.bytes))
            try {
                fetchRest(client, model.url, part, model.bytes) { done ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - since >= 700) {
                        val latest = (done - counted).coerceAtLeast(0) * 1_000 / (now - since)
                        speed = if (speed == 0L) latest else (speed * 2 + latest) / 3
                        since = now
                        counted = done
                        set(model.file, DownloadState(DownloadPhase.RUNNING, done, model.bytes, speed))
                    }
                }
            } catch (refused: DownloadRefused) {
                throw refused
            } catch (failure: IOException) {
                currentCoroutineEnsureActive()
                failures = if (part.length() > before) 0 else failures + 1
                if (failures >= 8 && network.activeNetwork != null) throw failure
                set(model.file, DownloadState(DownloadPhase.WAITING, part.length(), model.bytes))
                delay(minOf(30_000L, 1_000L shl failures))
            }
        }
        set(model.file, DownloadState(DownloadPhase.CHECKING, model.bytes, model.bytes))
        if (!isIntact(part, model.bytes, model.sha256)) {
            part.delete()
            throw IOException("The download was damaged. Start it again. (Code: CHECK)")
        }
        modelProblem(part, model.file)?.let {
            part.delete()
            throw IOException(it)
        }
        if (!part.renameTo(PhoneModels.file(context, model.file))) throw IOException(SAVE_FAILED)
        PhoneModels.takesTools(context, model.file)
    }

    private suspend fun currentCoroutineEnsureActive() = kotlin.coroutines.coroutineContext.ensureActive()
}

/** Keeps downloads going, with a notification, while the app is in the background. */
class ModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Model downloads", NotificationManager.IMPORTANCE_LOW))
        scope.launch {
            ModelDownloads.states.collect { states ->
                if (states.values.any { it.active }) manager.notify(NOTIFICATION_ID, notification(states))
                else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = notification(ModelDownloads.states.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIFICATION_ID, notification)
        if (intent?.action == ACTION_PAUSE) ModelDownloads.pauseAll(this)
        // A pause can empty the list before this start arrives.
        if (ModelDownloads.states.value.values.none { it.active }) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android allows six hours a day for this kind of work. */
    override fun onTimeout(startId: Int, foregroundServiceType: Int) {
        ModelDownloads.pauseAll(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(states: Map<String, DownloadState>): Notification {
        val state = states.values.filter { it.active }.minByOrNull { it.phase == DownloadPhase.QUEUED }
        val file = states.entries.firstOrNull { it.value === state }?.key
        val name = file?.let { PhoneModels.known(this)[it]?.name ?: modelName(it) } ?: "a model"
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getService(this, 1, Intent(this, ModelDownloadService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (state?.local == true) "Adding $name" else "Downloading $name")
            .setContentText(state?.let { downloadText(this, it) }.orEmpty())
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(1_000, state?.let { (it.done * 1_000 / it.total).toInt() } ?: 0, state == null || state.phase == DownloadPhase.CHECKING)
            .apply { if (state?.local != true) addAction(Notification.Action.Builder(null, "Pause", pause).build()) }
            .build()
    }

    private companion object {
        const val CHANNEL = "model_downloads"
        const val ACTION_PAUSE = "dev.natter.mobile.download.PAUSE"
        const val NOTIFICATION_ID = 1103
    }
}

internal fun downloadText(context: Context, state: DownloadState): String {
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val amount = "${size(state.done)} of ${size(state.total)}"
    return when (state.phase) {
        DownloadPhase.QUEUED -> "Waiting for its turn"
        DownloadPhase.RUNNING -> if (state.bytesPerSecond > 0) "$amount · ${size(state.bytesPerSecond)}/s" else amount
        DownloadPhase.WAITING -> "$amount · Waiting for the connection"
        DownloadPhase.CHECKING -> "Checking the file"
        DownloadPhase.PAUSED -> "Paused · $amount"
        DownloadPhase.FAILED -> state.error ?: "The download stopped."
    }
}
