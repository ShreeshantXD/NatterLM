package dev.natter.mobile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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

    fun start(backend: InferenceBackend, chatId: String, messageId: String, model: String, turns: List<ChatTurn>) {
        requestJob?.cancel()
        val id = ++requestId
        mutableReply.value = ReplyProgress(
            chatId = chatId,
            messageId = messageId,
            model = model,
            requestId = id,
        )
        requestJob = viewModelScope.launch {
            try {
                val usage = backend.streamChat(model, turns) { token ->
                    mutableReply.update { current ->
                        if (current?.requestId == id && current.active) {
                            current.copy(content = current.content + token, status = MessageStatus.STREAMING)
                        } else current
                    }
                }
                mutableReply.update { current ->
                    if (current?.requestId == id && current.active) {
                        current.copy(status = MessageStatus.COMPLETE, active = false, contextUsage = usage)
                    } else current
                }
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
    }
}
