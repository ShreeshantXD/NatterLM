package dev.natter.mobile.ondevice

import android.content.Context
import android.os.Build
import android.util.Log
import dev.natter.mobile.BackendToolCall
import dev.natter.mobile.ChatTurn
import dev.natter.mobile.ContextUsage
import dev.natter.mobile.OpenAiCompatibleBackend
import dev.natter.mobile.opencode.OpencodeRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Runs one .gguf model at a time with llama.cpp's own server. It is a separate process, so a bad model file can't take
 * the app down, and it answers only on this phone, to a password that is new for every start.
 */
internal object LlamaServer {
    private class Running(val path: String, val process: Process, val port: Int, val key: String, val contextTokens: Int)

    private const val TAG = "NatterPhoneModel"
    private const val BINARY = "libllama-server.so"
    // shortcut: 4K tokens for every model, raise it by phone memory once measured on real phones.
    private const val CONTEXT_TOKENS = 4_096
    private const val IDLE_MILLIS = 30_000L
    private const val START_MILLIS = 180_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = Mutex()
    private var running: Running? = null
    private var idle: Job? = null
    private var failed: String? = null
    @Volatile private var appVisible = true
    private var watchingMemory = false

    /** False on Android 8, which the engine can't run on, and in builds made without scripts/fetch-llama-runtime.mjs. */
    fun available(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && File(context.applicationInfo.nativeLibraryDir, BINARY).isFile

    fun contextTokens(info: GgufInfo): Int = if (info.contextLength > 0) minOf(info.contextLength, CONTEXT_TOKENS) else CONTEXT_TOKENS

    suspend fun warmUp(context: Context, file: File) = busy.withLock {
        // A model that failed or took the app down is only tried again when the user sends a message.
        if (failed != file.path && crashMark(context).getString("loading", null) != file.name) withContext(Dispatchers.IO) { start(context, file) }
        freeWhenIdle()
    }

    /** Stops the server soon after the app leaves the screen; a running reply finishes first. */
    fun setAppVisible(visible: Boolean) {
        appVisible = visible
        scope.launch { busy.withLock { freeWhenIdle() } }
    }

    suspend fun release() = busy.withLock { withContext(NonCancellable + Dispatchers.IO) { stop() } }

    suspend fun reply(
        context: Context,
        file: File,
        turns: List<ChatTurn>,
        tools: JSONArray,
        think: Boolean,
        onThinking: suspend (String) -> Unit,
        onToolCall: suspend (BackendToolCall) -> Unit,
        onToken: suspend (String) -> Unit,
    ): ContextUsage? = busy.withLock {
        idle?.cancel()
        try {
            val server = withContext(Dispatchers.IO) { start(context, file) }
            val limit = server.contextTokens
            val toolTokens = if (tools.length() > 0) roughTokens(tools.toString()) else 0
            val fitted = fitTurns(turns, limit - limit / 4 - toolTokens)
            val extra = JSONObject()
                .put("max_tokens", (limit - toolTokens - fitted.sumOf { roughTokens(it.content) }).coerceAtLeast(limit / 8))
                .put("chat_template_kwargs", JSONObject().put("enable_thinking", think))
            try {
                OpenAiCompatibleBackend("http://127.0.0.1:${server.port}/v1", server.key, contextLength = limit, extraFields = extra)
                    .streamChat(file.name, fitted, null, onThinking, tools, onToolCall, onToken)
            } catch (failure: IOException) {
                if (server.process.isAlive) throw failure
                Log.w(TAG, "The server ended during a reply:\n${logTail(context)}", failure)
                throw IOException("The model stopped by mistake, maybe because memory ran out. Try again, or use a smaller model. (Code: RUN)", failure)
            }
        } finally {
            freeWhenIdle()
        }
    }

    private suspend fun start(context: Context, file: File): Running {
        running?.takeIf { it.path == file.path && it.process.isAlive }?.let { return it }
        stop()
        val info = readGguf(file)
        ggufProblem(info.architecture)?.let { throw IOException(it) }
        if (!watchingMemory) {
            watchingMemory = true
            onMemoryShortage(context) { if (!busy.isLocked) scope.launch { release() } }
        }
        OpencodeRuntime.stopStaleServers(BINARY)
        val libraries = context.applicationInfo.nativeLibraryDir
        val port = OpencodeRuntime.findFreePort()
        val key = OpencodeRuntime.randomPassword()
        val contextTokens = contextTokens(info)
        // shortcut: at most 4 threads, about the number of fast cores in a phone, count those cores if speeds disappoint.
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val mark = crashMark(context)
        mark.edit().putString("loading", file.name).commit()
        try {
            val process = ProcessBuilder(
                File(libraries, BINARY).path, "--model", file.path, "--host", "127.0.0.1", "--port", "$port",
                "--ctx-size", "$contextTokens", "--parallel", "1", "--threads", "$threads",
                // Both keep old prompts in memory, up to 8 GB by default.
                "--cache-ram", "0", "--ctx-checkpoints", "2",
                "--offline", "--no-ui", "--no-slots",
            ).directory(context.cacheDir).redirectErrorStream(true).redirectOutput(log(context)).apply {
                environment()["LD_LIBRARY_PATH"] = libraries
                environment()["LLAMA_CACHE"] = context.cacheDir.path
                environment()["TMPDIR"] = context.cacheDir.path
                // Not on the command line, where it is easier to see.
                environment()["LLAMA_API_KEY"] = key
            }.start()
            val server = Running(file.path, process, port, key, contextTokens)
            running = server
            waitUntilReady(context, server)
            failed = null
            return server
        } catch (failure: Exception) {
            withContext(NonCancellable) { stop() }
            if (failure is CancellationException) throw failure
            failed = file.path
            if (failure is IOException && "(Code: " in failure.message.orEmpty()) throw failure
            Log.w(TAG, "Could not start ${file.name}", failure)
            throw IOException("This model didn't start. Close other apps, or try a smaller model. (Code: LOAD)", failure)
        } finally {
            mark.edit().remove("loading").apply()
        }
    }

    private suspend fun waitUntilReady(context: Context, server: Running) {
        repeat((START_MILLIS / 200).toInt()) {
            if (!server.process.isAlive) {
                val log = logTail(context)
                Log.w(TAG, "The server ended while loading (${server.process.exitValue()}):\n$log")
                if ("unknown model architecture" in log) throw IOException("This app doesn't know this kind of model yet. (Code: MODEL-TYPE)")
                throw IOException("This model didn't start. Close other apps, or try a smaller model. (Code: LOAD)")
            }
            if (isReady(server.port)) return
            delay(200)
        }
        throw IOException("This model took too long to start. Try a smaller one. (Code: SLOW)")
    }

    private fun isReady(port: Int): Boolean = runCatching {
        val connection = URL("http://127.0.0.1:$port/health").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        connection.connectTimeout = 1_000
        connection.readTimeout = 2_000
        try { connection.responseCode == 200 } finally { connection.disconnect() }
    }.getOrDefault(false)

    private fun stop() {
        val process = running?.process ?: return
        running = null
        process.destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
    }

    private fun freeWhenIdle() {
        idle?.cancel()
        if (!appVisible && running != null) idle = scope.launch { delay(IDLE_MILLIS); release() }
    }

    private fun log(context: Context) = File(context.cacheDir, "phone-model.log")
    private fun logTail(context: Context) = runCatching { log(context).readLines().takeLast(30).joinToString("\n") }.getOrDefault("")
}
