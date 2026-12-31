package dev.natter.mobile.ondevice

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolCall
import com.google.ai.edge.litertlm.tool
import dev.natter.mobile.BackendToolCall
import dev.natter.mobile.ChatTurn
import dev.natter.mobile.ContextUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** Runs one .litertlm model at a time. The library is only touched on [thread], by one caller at a time ([busy]). */
internal object LiteRtEngine {
    class Facts(val contextTokens: Int, val ownContext: Boolean, val thinking: Boolean, val tools: Boolean)
    private class Loaded(val path: String, val gpu: Boolean, val engine: Engine, val facts: Facts)
    private class Talk(val conversation: Conversation, val setup: String, var said: List<String>)

    private const val TAG = "NatterPhoneModel"
    // shortcut: 4K tokens for files that allow more, raise it by phone memory once measured on real phones.
    private const val CONTEXT_TOKENS = 4_096
    private const val IDLE_MILLIS = 30_000L

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "phone-model") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val busy = Mutex()
    private val known = mutableMapOf<String, Facts>()
    private var loaded: Loaded? = null
    private var talk: Talk? = null
    private var idle: Job? = null
    private var appVisible = true
    private var watchingMemory = false

    suspend fun facts(file: File): Facts = withContext(thread) { readFacts(file) }

    suspend fun warmUp(context: Context, file: File, gpu: Boolean) = busy.withLock {
        withContext(thread) {
            // A model that took the whole app down while loading is only loaded again when the user sends a message.
            if (crashMark(context).getString("loading", null) != file.name) load(context, file, gpu)
            freeWhenIdle()
        }
    }

    /** Frees the model soon after the app leaves the screen; a running reply finishes first. */
    fun setAppVisible(visible: Boolean) {
        scope.launch {
            appVisible = visible
            freeWhenIdle()
        }
    }

    suspend fun release() = busy.withLock { withContext(NonCancellable + thread) { unload() } }

    suspend fun reply(
        context: Context,
        file: File,
        gpu: Boolean,
        turns: List<ChatTurn>,
        tools: JSONArray,
        think: Boolean,
        onThinking: suspend (String) -> Unit,
        onToolCall: suspend (BackendToolCall) -> Unit,
        onToken: suspend (String) -> Unit,
    ): ContextUsage = busy.withLock {
        withContext(thread) {
            idle?.cancel()
            try {
                val model = load(context, file, gpu)
                val facts = model.facts
                // The tool loop knows this sentence and explains the tools in plain text instead.
                if (tools.length() > 0 && !facts.tools) throw IOException("This model does not support tools")
                val room = facts.contextTokens - facts.contextTokens / 4 - (if (tools.length() > 0) roughTokens(tools.toString()) else 0)
                val fitted = fitTurns(turns, room)
                val outputLimit = (facts.contextTokens - fitted.sumOf { roughTokens(it.content) }).coerceAtLeast(facts.contextTokens / 8)
                val answer = StringBuilder()
                val calls = mutableListOf<BackendToolCall>()
                val conversation = prepare(model, fitted, tools, think)
                stream(conversation, message(lastGroup(fitted)), outputLimit) { part ->
                    part.channels["thought"]?.takeIf(String::isNotEmpty)?.let { onThinking(it) }
                    part.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }.takeIf(String::isNotEmpty)?.let { answer.append(it); onToken(it) }
                    part.toolCalls.forEach { call ->
                        BackendToolCall("phone-${UUID.randomUUID()}", call.name, JSONObject(call.arguments).toString()).let { calls += it; onToolCall(it) }
                    }
                }
                talk?.let { it.said = fitted.map(::key) + key(ChatTurn("assistant", answer.toString(), toolCalls = calls)) }
                ContextUsage(conversation.getTokenCount(), facts.contextTokens)
            } catch (failure: Exception) {
                if (failure is CancellationException || failure is IOException) throw failure
                Log.w(TAG, "Reply failed", failure)
                throw IOException("The model stopped by mistake. Try again. (Code: RUN)", failure)
            } finally {
                freeWhenIdle()
            }
        }
    }

    private suspend fun stream(conversation: Conversation, message: Message, outputLimit: Int, onPart: suspend (Message) -> Unit) {
        val parts = Channel<Message>(Channel.UNLIMITED)
        val ended = CompletableDeferred<Unit>()
        var finished = false
        var started = false
        try {
            conversation.sendMessageStream(message, object : MessageCallback {
                override fun onMessage(message: Message) { parts.trySend(message) }
                override fun onDone() { parts.close(); ended.complete(Unit) }
                override fun onError(throwable: Throwable) { parts.close(throwable); ended.complete(Unit) }
            }, maxOutputToken = outputLimit)
            started = true
            for (part in parts) onPart(part)
            finished = true
        } finally {
            if (!finished) withContext(NonCancellable) {
                // Closing while the model still writes crashes the app, so wait for its last word.
                while (started && !ended.isCompleted) {
                    conversation.cancelProcess()
                    withTimeoutOrNull(100) { ended.await() }
                }
                closeTalk()
            }
        }
    }

    /** Goes on with the open conversation when the new messages only add to it, because reading a chat again is slow. */
    private fun prepare(model: Loaded, turns: List<ChatTurn>, tools: JSONArray, think: Boolean): Conversation {
        val setup = "$think\n$tools"
        val next = lastGroup(turns)
        talk?.takeIf { it.setup == setup && it.said == turns.dropLast(next.size).map(::key) }?.let { return it.conversation }
        closeTalk()
        val system = turns.filter { it.role == "system" }.joinToString("\n\n") { it.content }
        val conversation = model.engine.createConversation(
            ConversationConfig(
                systemInstruction = system.takeIf(String::isNotBlank)?.let { Contents.of(it) },
                initialMessages = groups(turns.dropLast(next.size)).map(::message),
                tools = (0 until tools.length()).map { tool(Described(tools.getJSONObject(it).getJSONObject("function").toString())) },
                automaticToolCalling = false,
                thinkingConfig = if (model.facts.thinking) ThinkingConfig(think, if (think) 512 else 0) else null,
            ),
        )
        talk = Talk(conversation, setup, emptyList())
        return conversation
    }

    /** The app's own tool loop runs the tools; the library only needs their descriptions. */
    private class Described(private val description: String) : OpenApiTool {
        override fun getToolDescriptionJsonString() = description
        override fun execute(paramsJsonString: String): String = error("Tools run in the app's own loop.")
    }

    /** Results of tools called together go back as one message. */
    private fun groups(turns: List<ChatTurn>): List<List<ChatTurn>> = turns.filter { it.role != "system" }.fold(mutableListOf<MutableList<ChatTurn>>()) { all, turn ->
        if (turn.role == "tool" && all.lastOrNull()?.last()?.role == "tool") all.last() += turn else all += mutableListOf(turn)
        all
    }

    private fun lastGroup(turns: List<ChatTurn>): List<ChatTurn> = groups(turns).last()

    private fun message(group: List<ChatTurn>): Message {
        val turn = group.first()
        return when (turn.role) {
            "tool" -> Message.tool(Contents.of(group.map { Content.ToolResponse(it.toolName.orEmpty(), it.content) }))
            "assistant" -> Message.model(Contents.of(turn.content), turn.toolCalls.map { ToolCall(it.name, arguments(it.arguments)) }, emptyMap())
            else -> Message.user(turn.content)
        }
    }

    private fun arguments(json: String): Map<String, Any> = runCatching { JSONObject(json) }.getOrDefault(JSONObject()).let { all ->
        all.keys().asSequence().associateWith { name -> all.get(name).let { if (it is JSONObject || it is JSONArray || it == JSONObject.NULL) it.toString() else it } }
    }

    private fun key(turn: ChatTurn): String = listOf(turn.role, turn.content.trim(), turn.toolCalls.joinToString { it.name + it.arguments }).joinToString("\u0000")

    private fun load(context: Context, file: File, gpu: Boolean): Loaded {
        loaded?.takeIf { it.path == file.path && it.gpu == gpu }?.let { return it }
        unload()
        watchMemory(context)
        val facts = readFacts(file)
        val mark = crashMark(context)
        // Written before loading, so it is still there if loading takes the app down.
        mark.edit().putString("loading", file.name).commit()
        try {
            val engine = Engine(
                EngineConfig(
                    modelPath = file.path,
                    backend = if (gpu) Backend.GPU() else Backend.CPU(),
                    maxNumTokens = facts.contextTokens.takeUnless { facts.ownContext },
                    cacheDir = PhoneModels.cache(context, file.name).apply { mkdirs() }.path,
                ),
            )
            engine.initialize()
            return Loaded(file.path, gpu, engine, facts).also { loaded = it }
        } catch (failure: Exception) {
            Log.w(TAG, "Could not load ${file.name}", failure)
            throw IOException(
                if (gpu) "This model didn't start on the graphics chip. Turn that setting off and try again. (Code: GPU)"
                else "This model didn't start. Close other apps, or try a smaller model. (Code: LOAD)",
                failure,
            )
        } finally {
            mark.edit().remove("loading").apply()
        }
    }

    private fun readFacts(file: File): Facts = known.getOrPut("${file.path}:${file.length()}") {
        try {
            ModelInfo.from(file.path).use { info ->
                val limit = info.maxContextTokens()
                val fixed = !info.isDynamicContext() && limit > 0
                val llm = info as? ModelInfo.Llm
                Facts(if (fixed) limit else if (limit > 0) minOf(limit, CONTEXT_TOKENS) else CONTEXT_TOKENS, fixed, llm?.supportsThinking() == true, llm?.supportsFunctionCalling() == true)
            }
        } catch (failure: Exception) {
            Log.w(TAG, "Could not read ${file.name}", failure)
            throw IOException("This model file can't be read. Delete it and download it again. (Code: READ)", failure)
        }
    }

    private fun unload() {
        closeTalk()
        loaded?.engine?.let { engine -> loaded = null; engine.close() }
    }

    private fun closeTalk() {
        talk?.conversation?.let { conversation -> talk = null; conversation.close() }
    }

    private fun freeWhenIdle() {
        idle?.cancel()
        if (!appVisible && loaded != null) idle = scope.launch { delay(IDLE_MILLIS); release() }
    }

    private fun watchMemory(context: Context) {
        if (watchingMemory) return
        watchingMemory = true
        onMemoryShortage(context) { if (!busy.isLocked) scope.launch { release() } }
    }
}

/** Holds the name of a model while it loads, so it is still there if loading takes the app down. */
internal fun crashMark(context: Context) = context.getSharedPreferences("phone_model", Context.MODE_PRIVATE)

internal fun onMemoryShortage(context: Context, free: () -> Unit) {
    context.applicationContext.registerComponentCallbacks(object : ComponentCallbacks2 {
        override fun onConfigurationChanged(configuration: Configuration) = Unit
        @Deprecated("Still sent by older Android versions")
        override fun onLowMemory() = free()
        @Suppress("DEPRECATION")
        override fun onTrimMemory(level: Int) {
            // Leaving the screen (UI_HIDDEN) is not a shortage; the idle timer covers it.
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) free()
        }
    })
}
