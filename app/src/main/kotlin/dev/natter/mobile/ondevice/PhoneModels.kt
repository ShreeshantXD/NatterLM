package dev.natter.mobile.ondevice

import android.content.Context
import org.json.JSONArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The fixed id of the "On this phone" source. Blank means Ollama, so this must never be blank. */
internal const val ON_DEVICE_ID = "on-device"

internal data class PhoneModel(
    val name: String,
    val note: String,
    val tools: Boolean,
    val ramGb: Int,
    val licence: String,
    val repo: String,
    val commit: String,
    val file: String,
    val bytes: Long,
    val sha256: String,
    /** Where the file is in the repository. [file] is its name on this phone. */
    val path: String = file,
) {
    // Pinned to a commit, so the file always matches the size and SHA-256 in the list.
    val url get() = "https://huggingface.co/$repo/resolve/$commit".toHttpUrl().newBuilder()
        .apply { path.split('/').forEach(::addPathSegment) }.build().toString()
}

internal fun modelName(file: String): String = file.substringBeforeLast('.')

/** What is kept about a model that isn't a starter, so its download survives a restart. */
internal fun recordJson(model: PhoneModel): String = JSONObject().put("name", model.name).put("repo", model.repo).put("commit", model.commit)
    .put("file", model.path).put("localFile", model.file).put("bytes", model.bytes).put("sha256", model.sha256).put("licence", model.licence).toString()

/** Null for anything that isn't a whole, sensible record. */
internal fun parseRecord(json: String): PhoneModel? = runCatching {
    val item = JSONObject(json)
    PhoneModel(
        item.getString("name"), "", true, 0, item.getString("licence"), item.getString("repo"), item.getString("commit"),
        item.getString("localFile"), item.getLong("bytes"), item.getString("sha256"), item.getString("file"),
    ).takeIf { it.file == cleanName(it.file) && PhoneEngine.forFile(it.file) != null && isRepoId(it.repo) && isCommit(it.commit) && isSha256(it.sha256) && it.bytes > 0 }
}.getOrNull()

/** Null when the file really is a model this app can chat with, otherwise why not. [name] says which kind it should be. */
internal fun modelProblem(file: File, name: String): String? = runCatching {
    if (PhoneEngine.forFile(name) == PhoneEngine.GGUF) ggufProblem(readGguf(file).architecture)
    else {
        val start = ByteArray(8)
        file.inputStream().use { java.io.DataInputStream(it).readFully(start) }
        if (String(start, Charsets.US_ASCII) == "LITERTLM") null else "This isn't a model file, so it can't be used. (Code: READ)"
    }
}.getOrElse { "This model file can't be read, so it can't be used. (Code: READ)" }

internal enum class PhoneEngine {
    LITERT, GGUF;

    companion object {
        /** The engine that can run a file, or null when the app has none for it. */
        fun forFile(name: String): PhoneEngine? = when {
            name.endsWith(".litertlm", ignoreCase = true) -> LITERT
            name.endsWith(".gguf", ignoreCase = true) -> GGUF
            else -> null
        }

        /** Whether that engine is in this build and runs on this Android version. */
        fun runsHere(context: Context, name: String): Boolean = when (forFile(name)) {
            LITERT -> true
            GGUF -> LlamaServer.available(context)
            null -> false
        }
    }
}

internal fun parseStarterModels(json: String): List<PhoneModel> {
    val list = JSONArray(json)
    return (0 until list.length()).map { index ->
        val item = list.getJSONObject(index)
        PhoneModel(
            item.getString("name"), item.getString("note"), item.getBoolean("tools"), item.getInt("ramGb"), item.getString("licence"),
            item.getString("repo"), item.getString("commit"), item.getString("file"), item.getLong("bytes"), item.getString("sha256"),
        )
    }
}

internal object PhoneModels {
    @Volatile private var starters: List<PhoneModel>? = null

    fun starters(context: Context): List<PhoneModel> = starters ?: parseStarterModels(
        context.assets.open("starter-models.json").bufferedReader().use { it.readText() },
    ).also { starters = it }

    fun folder(context: Context): File = File(context.filesDir, "models").apply { mkdirs() }

    fun file(context: Context, name: String): File = File(folder(context), name)

    /** What the engine prepares for a faster second start. Android may clear it when space is short. */
    fun cache(context: Context, name: String): File = File(context.cacheDir, "models/$name")

    fun files(context: Context): List<String> = folder(context).list().orEmpty().filter { PhoneEngine.runsHere(context, it) }.sorted()

    /** [files], with what [takesTools] needs read ahead. Call it away from the main thread. */
    fun installed(context: Context): List<String> = files(context).onEach { takesTools(context, it) }

    private val templateTools = ConcurrentHashMap<String, Boolean>()

    fun takesTools(context: Context, name: String): Boolean {
        starters(context).firstOrNull { it.file == name }?.let { return it.tools }
        val file = file(context, name)
        // Measured with Qwen3 0.6B: given tools, a model this small answers "I can't name three fruits".
        if (file.length() < 1_000_000_000) return false
        if (PhoneEngine.forFile(name) != PhoneEngine.GGUF) return true
        return templateTools.getOrPut("${file.path}:${file.length()}") { runCatching { readGguf(file).chatTemplate?.contains("tools") == true }.getOrDefault(false) }
    }

    fun recordFile(context: Context, name: String): File = File(folder(context), "$name.json")

    fun saveRecord(context: Context, model: PhoneModel) {
        if (starters(context).none { it.file == model.file }) recordFile(context, model.file).writeText(recordJson(model))
    }

    /** Every model the app has details of, by its name on this phone. */
    fun known(context: Context): Map<String, PhoneModel> = (
        folder(context).listFiles().orEmpty().filter { it.name.endsWith(".json") && it.length() < 10_000 }
            .mapNotNull { record -> runCatching { parseRecord(record.readText()) }.getOrNull()?.takeIf { "${it.file}.json" == record.name } } +
            starters(context)
        ).associateBy { it.file }

    fun bytesUsed(context: Context): Long = listOf(folder(context), File(context.cacheDir, "models"))
        .sumOf { root -> root.walkTopDown().filter(File::isFile).sumOf(File::length) }

    fun setAppVisible(visible: Boolean) {
        LiteRtEngine.setAppVisible(visible)
        LlamaServer.setAppVisible(visible)
    }

    /** Frees the memory of the loaded model, after the reply it is writing. */
    suspend fun release() {
        LiteRtEngine.release()
        LlamaServer.release()
    }

    suspend fun delete(context: Context, name: String) {
        release()
        file(context, name).delete()
        recordFile(context, name).delete()
        cache(context, name).deleteRecursively()
    }
}
