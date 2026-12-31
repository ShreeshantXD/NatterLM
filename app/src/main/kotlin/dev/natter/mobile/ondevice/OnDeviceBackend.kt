package dev.natter.mobile.ondevice

import android.content.Context
import dev.natter.mobile.BackendToolCall
import dev.natter.mobile.ChatTurn
import dev.natter.mobile.ContextUsage
import dev.natter.mobile.InferenceBackend
import dev.natter.mobile.ThinkingControls
import dev.natter.mobile.ThinkingOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException

internal const val GPU_PREFERENCE = "on_device_gpu"

/** Models that run on the phone itself. Every failure ends in an error, never in another source. */
internal class OnDeviceBackend(context: Context) : InferenceBackend {
    private val context = context.applicationContext
    private val preferences = this.context.getSharedPreferences("natter", Context.MODE_PRIVATE)

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) { PhoneModels.installed(context) }

    override suspend fun thinkingControls(model: String): ThinkingControls =
        if (!thinks(open(model))) ThinkingControls()
        else ThinkingControls(true, listOf(ThinkingOption("true", "On"), ThinkingOption("false", "Off")), "false", "Off, because it is slow on a phone")

    override suspend fun contextTokens(model: String): Int = open(model).let { if (isGguf(it)) LlamaServer.contextTokens(gguf(it)) else LiteRtEngine.facts(it).contextTokens }

    override suspend fun warmUp(model: String) {
        val file = open(model)
        if (isGguf(file)) {
            LiteRtEngine.release()
            LlamaServer.warmUp(context, file)
        } else {
            LlamaServer.release()
            LiteRtEngine.warmUp(context, file, gpu())
        }
    }

    override suspend fun streamChat(
        model: String,
        turns: List<ChatTurn>,
        thinkingEffort: String?,
        onThinking: suspend (String) -> Unit,
        toolDefinitions: JSONArray,
        onToolCall: suspend (BackendToolCall) -> Unit,
        onToken: suspend (String) -> Unit,
    ): ContextUsage? {
        if (turns.lastOrNull { it.role == "user" }?.imagePaths?.isNotEmpty() == true) {
            throw IOException("Models on this phone can't see pictures yet. Remove them to go on. (Code: PICTURE)")
        }
        val file = open(model)
        // Two models at once don't fit in a phone's memory.
        if (isGguf(file)) {
            LiteRtEngine.release()
            return LlamaServer.reply(context, file, turns, toolDefinitions, thinkingEffort == "true", onThinking, onToolCall, onToken)
        }
        LlamaServer.release()
        return LiteRtEngine.reply(context, file, gpu(), turns, toolDefinitions, thinkingEffort == "true", onThinking, onToolCall, onToken)
    }

    private fun gpu() = preferences.getBoolean(GPU_PREFERENCE, false)

    private fun open(model: String): File {
        val file = PhoneModels.file(context, File(model).name)
        if (!file.isFile) throw IOException("This model isn't on your phone. Download it or pick another. (Code: MISSING)")
        if (!PhoneEngine.runsHere(context, file.name)) throw IOException("This app can't run this kind of file on your phone. (Code: FILE-TYPE)")
        return file
    }

    private fun isGguf(file: File) = PhoneEngine.forFile(file.name) == PhoneEngine.GGUF

    private suspend fun gguf(file: File) = withContext(Dispatchers.IO) { readGguf(file) }

    private suspend fun thinks(file: File) = if (isGguf(file)) gguf(file).thinking else LiteRtEngine.facts(file).thinking
}
