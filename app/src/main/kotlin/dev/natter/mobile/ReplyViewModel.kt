package dev.natter.mobile

import android.content.Context
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

data class ReplyProgress(
    val chatId: String,
    val messageId: String,
    val model: String,
    val content: String = "",
    val thinkingContent: String = "",
    val status: MessageStatus = MessageStatus.WAITING,
    val active: Boolean = true,
    val error: String? = null,
    val errorDetails: String? = null,
    val contextUsage: ContextUsage? = null,
    internal val requestId: Long = 0,
)

class ReplyViewModel : ViewModel() {
    private val mutableReply = MutableStateFlow<ReplyProgress?>(null)
    val reply: StateFlow<ReplyProgress?> = mutableReply

    private var requestId = 0L
    private var requestJob: Job? = null
    private var notificationContext: Context? = null
    private var appVisible = false
    private var visibleChatId: String? = null
    private var notificationShown = false
    // Keep the stream alive if the Activity is finished while the foreground service is active.
    private val replyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun start(
        context: Context,
        backend: InferenceBackend,
        chatId: String,
        messageId: String,
        model: String,
        thinkingEffort: String?,
        turns: List<ChatTurn>,
    ) {
        requestJob?.cancel()
        val appContext = context.applicationContext
        notificationContext = appContext
        val id = ++requestId
        mutableReply.value = ReplyProgress(
            chatId = chatId,
            messageId = messageId,
            model = model,
            requestId = id,
        )
        refreshNotification()
        requestJob = replyScope.launch {
            var receivedCharacters = 0
            var lastProgressNotification = 0
            try {
                val usage = backend.streamChat(
                    model = model,
                    turns = turns,
                    thinkingEffort = thinkingEffort,
                    onThinking = { part ->
                        mutableReply.update { current ->
                            if (current?.requestId == id && current.active) {
                                current.copy(
                                    thinkingContent = appendThinkingContent(current.thinkingContent, part),
                                    status = MessageStatus.STREAMING,
                                )
                            } else current
                        }
                    },
                ) { token ->
                    receivedCharacters += token.length
                    mutableReply.update { current ->
                        if (current?.requestId == id && current.active) {
                            current.copy(content = current.content + token, status = MessageStatus.STREAMING)
                        } else current
                    }
                    if (receivedCharacters - lastProgressNotification >= 500) {
                        lastProgressNotification = receivedCharacters
                        if (notificationShown) runCatching { ReplyNotifications.progress(appContext, receivedCharacters) }
                    }
                }
                mutableReply.update { current ->
                    if (current?.requestId == id && current.active) {
                        current.copy(status = MessageStatus.COMPLETE, active = false, contextUsage = usage)
                    } else current
                }
                if (mutableReply.value?.requestId == id) finishNotification(succeeded = true)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (exception: Exception) {
                mutableReply.update { current ->
                    if (current?.requestId == id && current.active) {
                        val failure = formatGenerationFailure(exception, model)
                        current.copy(
                            status = MessageStatus.FAILED,
                            active = false,
                            error = failure.message,
                            errorDetails = failure.details,
                        )
                    } else current
                }
                if (mutableReply.value?.requestId == id) finishNotification(succeeded = false)
            }
        }
    }

    fun stop() {
        val current = mutableReply.value ?: return
        if (!current.active) return
        requestId += 1
        mutableReply.value = current.copy(status = MessageStatus.STOPPED, active = false, error = null)
        requestJob?.cancel()
        requestJob = null
        notificationContext?.let { appContext -> runCatching { ReplyNotifications.cancel(appContext) } }
        notificationShown = false
    }

    fun setAppVisible(visible: Boolean) {
        appVisible = visible
        refreshNotification()
    }

    fun setVisibleChat(chatId: String?) {
        visibleChatId = chatId
        refreshNotification()
    }

    private fun shouldNotify(reply: ReplyProgress): Boolean = !appVisible || visibleChatId != reply.chatId

    private fun refreshNotification() {
        val current = mutableReply.value?.takeIf { it.active } ?: return
        val appContext = notificationContext ?: return
        val shouldShow = shouldNotify(current)
        if (shouldShow && !notificationShown) {
            runCatching { ReplyNotifications.start(appContext) }
            notificationShown = true
        } else if (!shouldShow && notificationShown) {
            runCatching { ReplyNotifications.cancel(appContext) }
            notificationShown = false
        }
    }

    private fun finishNotification(succeeded: Boolean) {
        val appContext = notificationContext ?: return
        val finished = mutableReply.value ?: return
        if (shouldNotify(finished)) runCatching { ReplyNotifications.complete(appContext, succeeded) }
        else runCatching { ReplyNotifications.cancel(appContext) }
        notificationShown = false
    }
}

private fun appendThinkingContent(current: String, part: String): String {
    val combined = current + part
    return if (combined.length <= 32_000) combined else combined.takeLast(32_000)
}

internal data class GenerationFailureMessage(val message: String, val details: String?)

internal fun formatOllamaHttpFailure(statusCode: Int, responseBody: String, model: String): GenerationFailureMessage {
    val raw = responseBody.take(4_000)
    val normalized = raw.lowercase()
    val memoryFailure = listOf(
        "out-of-memory",
        "out of memory",
        "unable to allocate",
        "failed to allocate",
        "cuda_host buffer",
        "allocation failed",
    ).any(normalized::contains)
    val bodyMessage = runCatching { JSONObject(raw).optString("error") }.getOrNull()?.takeIf(String::isNotBlank)
    val friendly = when {
        memoryFailure -> "Ollama couldn't load $model because the laptop ran out of available memory. Try a smaller model or quantization, or reduce the model's context size on the laptop, then retry."
        else -> bodyMessage?.takeIf { it.length <= 180 }
            ?.let { "Ollama couldn't complete the request: $it" }
            ?: "Ollama returned HTTP $statusCode. Open server details for more information."
    }
    return GenerationFailureMessage(friendly, "HTTP $statusCode\n$raw".take(4_100))
}

private fun formatGenerationFailure(exception: Exception, model: String): GenerationFailureMessage {
    (exception as? OllamaHttpException)?.let {
        return formatOllamaHttpFailure(it.statusCode, it.responseBody, model)
    }
    val details = exception.message?.take(4_000)
    val normalized = details.orEmpty().lowercase()
    val memoryFailure = listOf("out-of-memory", "out of memory", "unable to allocate", "failed to allocate", "cuda_host buffer", "allocation failed")
        .any(normalized::contains)
    val message = if (memoryFailure) {
        "Ollama couldn't load $model because the laptop ran out of available memory. Try a smaller model or quantization, or reduce the model's context size on the laptop, then retry."
    } else {
        exception.message?.take(240) ?: "The model couldn't complete this reply. Retry, or open server details."
    }
    return GenerationFailureMessage(message, details)
}
