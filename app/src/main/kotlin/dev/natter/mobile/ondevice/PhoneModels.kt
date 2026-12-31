package dev.natter.mobile.ondevice

import android.content.Context
import org.json.JSONArray
import java.io.File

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
) {
    // Pinned to a commit, so the file always matches the size and SHA-256 in the list.
    val url get() = "https://huggingface.co/$repo/resolve/$commit/$file"
}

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

    fun installed(context: Context): List<String> = folder(context).list().orEmpty().filter { PhoneEngine.runsHere(context, it) }.sorted()

    fun takesTools(context: Context, name: String): Boolean = starters(context).firstOrNull { it.file == name }?.tools != false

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
        cache(context, name).deleteRecursively()
    }
}
