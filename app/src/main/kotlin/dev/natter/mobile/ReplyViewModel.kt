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

data class ReplyProgress(
    val chatId: String,
    val messageId: String,
    val model: String,
    val content: String = "",
    val status: MessageStatus = MessageStatus.WAITING,
    val active: Boolean = true,
    val error: String? = null,
    val contextUsage: ContextUsage? = null,
    internal val requestId: Long = 0,
)

class ReplyViewModel : ViewModel() {
    private val mutableReply = MutableStateFlow<ReplyProgress?>(null)
    val reply: StateFlow<ReplyProgress?> = mutableReply

    private var requestId = 0L
    private var requestJob: Job? = null
    private var notificationContext: Context? = null
    // Keep the stream alive if the Activity is finished while the foreground service is active.
    private val replyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun start(context: Context, backend: InferenceBackend, chatId: String, messageId: String, model: String, turns: List<ChatTurn>) {
        requestJob?.cancel()
        val appContext = context.applicationContext
        notificationContext = appContext
        runCatching { ReplyNotifications.start(appContext) }
        val id = ++requestId
        mutableReply.value = ReplyProgress(
            chatId = chatId,
            messageId = messageId,
            model = model,
            requestId = id,
        )
        requestJob = replyScope.launch {
            var receivedCharacters = 0
            var lastProgressNotification = 0
            try {
                val usage = backend.streamChat(model, turns) { token ->
                    receivedCharacters += token.length
                    mutableReply.update { current ->
                        if (current?.requestId == id && current.active) {
                            current.copy(content = current.content + token, status = MessageStatus.STREAMING)
                        } else current
                    }
                    if (receivedCharacters - lastProgressNotification >= 500) {
                        lastProgressNotification = receivedCharacters
                        runCatching { ReplyNotifications.progress(appContext, receivedCharacters) }
                    }
                }
                mutableReply.update { current ->
                    if (current?.requestId == id && current.active) {
                        current.copy(status = MessageStatus.COMPLETE, active = false, contextUsage = usage)
                    } else current
                }
                if (mutableReply.value?.requestId == id) runCatching { ReplyNotifications.complete(appContext, succeeded = true) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (exception: Exception) {
                mutableReply.update { current ->
                    if (current?.requestId == id && current.active) {
                        current.copy(
                            status = MessageStatus.FAILED,
                            active = false,
                            error = exception.message ?: "The reply stopped unexpectedly.",
                        )
                    } else current
                }
                if (mutableReply.value?.requestId == id) runCatching { ReplyNotifications.complete(appContext, succeeded = false) }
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
    }
}
