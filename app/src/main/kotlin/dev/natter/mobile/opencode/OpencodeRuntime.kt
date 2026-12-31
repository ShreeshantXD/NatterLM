package dev.natter.mobile.opencode

import android.content.Context
import android.content.Intent
import android.system.Os
import android.util.Base64
import android.util.Log
import dev.natter.mobile.ApiProviderStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

enum class OpencodeRuntimePhase { STOPPED, STARTING, RUNNING, ERROR }

data class OpencodeRuntimeState(
    val phase: OpencodeRuntimePhase = OpencodeRuntimePhase.STOPPED,
    val port: Int = 0,
    val password: String = "",
    val version: String = "",
    val error: String = "",
    val pid: Long = 0L,
) {
    val baseUrl: String? get() = if (phase == OpencodeRuntimePhase.RUNNING && port > 0) "http://127.0.0.1:$port" else null
    val authHeader: String? get() = if (phase == OpencodeRuntimePhase.RUNNING && password.isNotEmpty()) basicAuth("opencode", password) else null
}

internal fun basicAuth(user: String, password: String): String =
    "Basic " + Base64.encodeToString("$user:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

object OpencodeRuntime {
    const val ACTION_RUNTIME_EXITED = "dev.natter.mobile.opencode.RUNTIME_EXITED"

    private const val TAG = "OpencodeRuntime"
    private const val START_TIMEOUT_MS = 60_000L
    private const val GIT_RUNTIME_VERSION = "termux-git-2.55.0"
    private const val AUTH_USER = "opencode"

    private val lock = Any()
    private val _state = MutableStateFlow(OpencodeRuntimeState())
    val state: StateFlow<OpencodeRuntimeState> = _state.asStateFlow()

    private lateinit var appContext: Context
    private var process: java.lang.Process? = null
    @Volatile private var generation = 0
    @Volatile private var cancelStart = false

    private val tools = mapOf(
        "rg" to "librg.so",
        "git" to "libgit.so",
        "bun" to "libbun.so",
        "node" to "libbun.so",
    )

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        synchronized(this) {
            if (!::appContext.isInitialized) appContext = context.applicationContext
        }
    }

    fun isRunning(): Boolean = synchronized(lock) { process?.isAlive == true }

    fun start() {
        check(::appContext.isInitialized) { "OpencodeRuntime.init() must be called first" }
        val ctx = appContext
        val nativeDir = File(ctx.applicationInfo.nativeLibraryDir)
        val binary = File(nativeDir, "libopencode.so")
        if (_state.value.phase == OpencodeRuntimePhase.RUNNING || _state.value.phase == OpencodeRuntimePhase.STARTING) return
        val requestedGen = generation
        // Fetch `/models` for providers that have no cached list yet before writing opencode.json.
        // Runs outside the runtime lock so stop() is never blocked on network I/O.
        runCatching {
            val profiles = ApiProviderStore(ctx).load()
            OpencodeModelCatalog.refreshMissing(ctx, profiles)
        }

        var child: java.lang.Process? = null
        var port = 0
        var password = ""
        val myGen: Int
        synchronized(lock) {
            val phase = _state.value.phase
            if (phase == OpencodeRuntimePhase.RUNNING || phase == OpencodeRuntimePhase.STARTING) return
            // stop() was called while the provider lists were loading.
            if (generation != requestedGen) return
            generation += 1
            myGen = generation
            cancelStart = false
            if (!binary.isFile) {
                _state.value = OpencodeRuntimeState(
                    phase = OpencodeRuntimePhase.ERROR,
                    error = "Bundled NatterCode runtime is missing at ${binary.absolutePath}. Run scripts/fetch-opencode-runtime.ps1 and rebuild.",
                )
                return
            }
            _state.value = OpencodeRuntimeState(phase = OpencodeRuntimePhase.STARTING)
            try {
                prepareFilesystem(ctx)
                prepareTools(ctx, nativeDir)
                installGitRuntime(ctx, nativeDir)
                stopStaleServers("libopencode.so")
                password = randomPassword()
                port = findFreePort()
                val log = logFile(ctx).apply {
                    parentFile?.mkdirs()
                    writeText("")
                }
                val builder = ProcessBuilder(
                    binary.absolutePath,
                    "serve",
                    "--hostname=127.0.0.1",
                    "--port=$port",
                )
                builder.directory(workspaceDir(ctx))
                builder.environment().putAll(environment(ctx, nativeDir, password))
                builder.redirectErrorStream(true)
                builder.redirectOutput(log)
                Log.i(TAG, "starting opencode v2 runtime on 127.0.0.1:$port")
                val started = builder.start()
                process = started
                child = started
                _state.value = OpencodeRuntimeState(
                    phase = OpencodeRuntimePhase.STARTING,
                    port = port,
                    password = password,
                    pid = processPid(started),
                )
            } catch (t: Throwable) {
                Log.e(TAG, "failed to start runtime", t)
                process = null
                _state.value = OpencodeRuntimeState(
                    phase = OpencodeRuntimePhase.ERROR,
                    error = "Failed to start NatterCode: ${t.message ?: t.javaClass.simpleName}",
                )
                return
            }
        }

        val started = child ?: return
        val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
        var version: String? = null
        var failure: String? = null
        while (System.currentTimeMillis() < deadline) {
            if (generation != myGen || cancelStart) return
            if (!started.isAlive) {
                val code = runCatching { started.exitValue() }.getOrNull()
                failure = "NatterCode exited during startup (exit code ${code ?: -1})"
                break
            }
            val healthyVersion = runCatching { fetchInfoVersion(port, password) }.getOrNull()
            if (healthyVersion != null) {
                version = healthyVersion
                break
            }
            Thread.sleep(250)
        }

        var ready = false
        synchronized(lock) {
            if (generation != myGen) return
            if (version != null) {
                _state.value = _state.value.copy(
                    phase = OpencodeRuntimePhase.RUNNING,
                    version = version,
                    error = "",
                )
                ready = true
            } else {
                process = null
                _state.value = OpencodeRuntimeState(
                    phase = OpencodeRuntimePhase.ERROR,
                    error = (failure ?: "NatterCode did not become ready within ${START_TIMEOUT_MS / 1000}s") +
                        "\n\n" + readLogTail(logFile(ctx)),
                )
            }
        }
        if (ready) {
            watchProcess(ctx, started, myGen)
        } else {
            runCatching {
                started.destroy()
                if (!started.waitFor(2, TimeUnit.SECONDS)) started.destroyForcibly()
            }
        }
    }

    fun stop() {
        val child: java.lang.Process?
        synchronized(lock) {
            generation += 1
            cancelStart = true
            child = process
            process = null
            _state.value = OpencodeRuntimeState(phase = OpencodeRuntimePhase.STOPPED)
        }
        if (child != null) {
            runCatching {
                child.destroy()
                if (!child.waitFor(3, TimeUnit.SECONDS)) child.destroyForcibly()
            }
        }
    }

    fun logTail(context: Context, lines: Int = 80): String =
        readLogTail(logFile(context.applicationContext), maxLines = lines)

    /** Regenerates `opencode.json` from the current Natter provider settings; true when providers/key/endpoint changed. */
    fun syncConfig(context: Context): Boolean =
        OpencodeConfig.write(context.applicationContext, homeDir(context.applicationContext))

    fun config(context: Context): JSONObject = JSONObject(File(homeDir(context.applicationContext), ".config/opencode/opencode.json").readText())

    /** Changes the settings the runtime reads; [edit] gets the whole config. */
    fun changeConfig(context: Context, edit: (JSONObject) -> Unit) = OpencodeConfig.change(homeDir(context.applicationContext), edit)

    /** Gives the space of deleted sessions back to the phone. The database keeps it otherwise. */
    fun shrinkDatabase(context: Context) {
        val ctx = context.applicationContext
        val nativeDir = File(ctx.applicationInfo.nativeLibraryDir)
        val database = File(homeDir(ctx), ".local/share/opencode/opencode.db")
        if (!database.isFile) return
        val script = "const d=new (require('bun:sqlite').Database)(process.argv[1]);d.run('PRAGMA busy_timeout=8000');d.run('VACUUM');d.run('PRAGMA wal_checkpoint(TRUNCATE)')"
        val builder = ProcessBuilder(File(nativeDir, "libbun.so").absolutePath, "-e", script, database.absolutePath).redirectErrorStream(true)
        builder.environment().putAll(environment(ctx, nativeDir, ""))
        val shrink = builder.start()
        val output = shrink.inputStream.bufferedReader().use { it.readText() }
        if (shrink.waitFor() != 0) Log.w(TAG, "could not shrink the database: ${output.take(300)}")
    }

    private fun watchProcess(ctx: Context, child: java.lang.Process, myGen: Int) {
        Thread {
            val code = runCatching { child.waitFor() }.getOrDefault(-1)
            var notifyExit = false
            synchronized(lock) {
                if (generation == myGen && process === child) {
                    process = null
                    if (_state.value.phase == OpencodeRuntimePhase.RUNNING) {
                        _state.value = OpencodeRuntimeState(
                            phase = OpencodeRuntimePhase.ERROR,
                            error = "NatterCode stopped unexpectedly (exit code $code)\n\n${readLogTail(logFile(ctx))}",
                        )
                        notifyExit = true
                    }
                }
            }
            if (notifyExit) {
                runCatching {
                    ctx.sendBroadcast(Intent(ACTION_RUNTIME_EXITED).setPackage(ctx.packageName))
                }
            }
        }.apply {
            isDaemon = true
            name = "opencode-watch"
            start()
        }
    }

    private fun fetchInfoVersion(port: Int, password: String): String? {
        val connection = URL("http://127.0.0.1:$port/api/info").openConnection() as HttpURLConnection
        connection.connectTimeout = 1_500
        connection.readTimeout = 2_000
        connection.setRequestProperty("Authorization", basicAuth(AUTH_USER, password))
        connection.setRequestProperty("Accept", "application/json")
        return try {
            if (connection.responseCode != 200) return null
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(text).optString("version", "unknown").ifBlank { "unknown" }
        } finally {
            connection.disconnect()
        }
    }

    private fun prepareFilesystem(ctx: Context) {
        val home = homeDir(ctx)
        listOf(
            "",
            "workspace",
            "tmp",
            ".config/opencode",
            ".local/share",
            ".local/state",
            ".cache",
        ).forEach { File(home, it).mkdirs() }

        OpencodeConfig.write(ctx, home)

        val gitConfig = File(home, ".gitconfig")
        if (!gitConfig.isFile) {
            gitConfig.writeText(
                """
                [user]
                	name = Natter Agent
                	email = agent@natter.local
                [init]
                	defaultBranch = main
                """.trimIndent() + "\n",
            )
        }
    }

    private fun prepareTools(ctx: Context, nativeDir: File) {
        val bin = binDir(ctx)
        bin.listFiles()?.forEach { it.delete() }
        for ((name, library) in tools) {
            val target = File(nativeDir, library)
            if (!target.isFile) continue
            val link = File(bin, name)
            runCatching { Os.symlink(target.absolutePath, link.absolutePath) }
                .onFailure { Log.w(TAG, "symlink failed for $name: ${it.message}") }
        }
    }

    private fun installGitRuntime(ctx: Context, nativeDir: File) {
        val usr = usrDir(ctx)
        val marker = File(usr, ".runtime-version")
        val current = marker.isFile && marker.readText().trim() == GIT_RUNTIME_VERSION
        if (!current) {
            usr.deleteRecursively()
            usr.mkdirs()
            ctx.assets.open("git-runtime.zip").use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val out = File(usr, entry.name)
                        if (entry.isDirectory) {
                            out.mkdirs()
                            continue
                        }
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { zip.copyTo(it) }
                        out.setExecutable(true, true)
                        zip.closeEntry()
                    }
                }
            }
            marker.writeText(GIT_RUNTIME_VERSION)
            Log.i(TAG, "installed git runtime $GIT_RUNTIME_VERSION")
        }

        linkHelper(usr, nativeDir, "git-remote-http", "libgit-remote-http.so")
        linkHelper(usr, nativeDir, "git-remote-https", "libgit-remote-http.so")
    }

    private fun linkHelper(usr: File, nativeDir: File, name: String, library: String) {
        val target = File(nativeDir, library)
        if (!target.isFile) return
        val link = File(usr, "libexec/git-core/$name")
        link.parentFile?.mkdirs()
        link.delete()
        runCatching { Os.symlink(target.absolutePath, link.absolutePath) }
            .onFailure { Log.w(TAG, "git helper symlink failed for $name: ${it.message}") }
    }

    /** Servers left over from a time when the app was killed. */
    internal fun stopStaleServers(binary: String) {
        val myUid = android.os.Process.myUid()
        val myPid = android.os.Process.myPid()
        runCatching {
            File("/proc").listFiles()?.forEach { dir ->
                val pid = dir.name.toIntOrNull() ?: return@forEach
                if (pid == myPid) return@forEach
                val cmdline = runCatching { File(dir, "cmdline").readText() }.getOrNull() ?: return@forEach
                if (!cmdline.contains(binary)) return@forEach
                val uid = runCatching {
                    File(dir, "status")
                        .readLines()
                        .firstOrNull { it.startsWith("Uid:") }
                        ?.split(Regex("\\s+"))
                        ?.getOrNull(1)
                        ?.toIntOrNull()
                }.getOrNull()
                if (uid != myUid) return@forEach
                Log.i(TAG, "stopping stale $binary process $pid")
                runCatching { android.os.Process.killProcess(pid) }
            }
        }
        runCatching { Thread.sleep(200) }
    }

    private fun environment(ctx: Context, nativeDir: File, password: String): Map<String, String> {
        val home = homeDir(ctx).absolutePath
        val usr = usrDir(ctx)
        val caBundle = listOf(
            File(usr, "etc/tls/cert.pem"),
            File(usr, "etc/ssl/certs/ca-bundle.crt"),
        ).firstOrNull { it.isFile }?.absolutePath.orEmpty()
        val env = mutableMapOf(
            "HOME" to home,
            "TMPDIR" to File(home, "tmp").absolutePath,
            "SHELL" to "/system/bin/sh",
            "PATH" to "${nativeDir.absolutePath}:${binDir(ctx).absolutePath}:/system/bin:/system/xbin",
            "LD_LIBRARY_PATH" to "${nativeDir.absolutePath}:${File(usr, "lib").absolutePath}",
            "GIT_EXEC_PATH" to File(usr, "libexec/git-core").absolutePath,
            "GIT_TEMPLATE_DIR" to File(usr, "share/git-core/templates").absolutePath,
            "GIT_CONFIG_NOSYSTEM" to "1",
            "GIT_ATTR_NOSYSTEM" to "1",
            "XDG_CONFIG_HOME" to File(home, ".config").absolutePath,
            "XDG_DATA_HOME" to File(home, ".local/share").absolutePath,
            "XDG_CACHE_HOME" to File(home, ".cache").absolutePath,
            "XDG_STATE_HOME" to File(home, ".local/state").absolutePath,
            "OPENCODE_DISABLE_FFF" to "true",
            "OPENCODE_DISABLE_AUTOUPDATE" to "true",
            // A project's own config can change the provider policies, but not this.
            "OPENCODE_DISABLE_FREE_MODELS" to "1",
            "OPENCODE_PASSWORD" to password,
            "NO_PROXY" to "127.0.0.1,localhost,::1",
            "no_proxy" to "127.0.0.1,localhost,::1",
        )
        if (caBundle.isNotEmpty()) {
            env["GIT_SSL_CAINFO"] = caBundle
            env["SSL_CERT_FILE"] = caBundle
            env["CURL_CA_BUNDLE"] = caBundle
        }
        return env
    }

    internal fun randomPassword(): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        return bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    internal fun findFreePort(): Int =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun readLogTail(file: File, maxBytes: Int = 32_000, maxLines: Int = 80): String = runCatching {
        if (!file.isFile) return@runCatching "no server log"
        val length = file.length()
        val start = (length - maxBytes).coerceAtLeast(0)
        FileInputStream(file).use { input ->
            input.channel.position(start)
            val text = String(input.readBytes(), Charsets.UTF_8)
            text.lines().takeLast(maxLines).joinToString("\n")
        }
    }.getOrDefault("no server log")

    private fun processPid(process: java.lang.Process): Long =
        runCatching { process.javaClass.getMethod("pid").invoke(process) as? Long }.getOrNull() ?: 0L

    private fun canonical(file: File): File = runCatching { file.canonicalFile }.getOrDefault(file)

    internal fun homeDir(ctx: Context): File = canonical(File(ctx.filesDir, "opencode/home"))
    private fun usrDir(ctx: Context): File = canonical(File(ctx.filesDir, "opencode/usr"))
    private fun binDir(ctx: Context): File = canonical(File(ctx.filesDir, "opencode/bin").apply { mkdirs() })
    private fun workspaceDir(ctx: Context): File = canonical(NatterProjects.active(ctx).directory.apply { mkdirs() })
    private fun logFile(ctx: Context): File = canonical(File(homeDir(ctx), "server.log"))
}
