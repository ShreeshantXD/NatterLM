package dev.natter.mobile

import org.json.JSONObject
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal data class GenerationFailureMessage(val message: String, val details: String?)

/** One plain sentence, and a short code to search for or report. */
internal fun plainError(error: Throwable): String = when {
    error is OllamaHttpException -> plainError(error.responseBody, error.statusCode)
    error is ConnectException || error is UnknownHostException -> OFFLINE
    error is SocketTimeoutException -> TIMEOUT
    error is SSLException -> INSECURE
    else -> plainError(error.message.orEmpty())
}

private const val OFFLINE = "Can't reach the model. Check your connection. (Code: OFFLINE)"
private const val TIMEOUT = "The model took too long to answer. Try again. (Code: TIMEOUT)"
private const val INSECURE = "Couldn't make a safe connection. Check the address. (Code: SECURE)"
private val httpStatus = Regex("""(?i)\b(?:http|status|status code)[ :]+([45]\d\d)\b""")

/** [text] is whatever a server or library said. It is shown only when it is already short and readable. */
internal fun plainError(text: String, status: Int? = httpStatus.find(text)?.groupValues?.get(1)?.toInt()): String {
    val lower = text.lowercase()
    fun has(vararg words: String) = words.any(lower::contains)
    val code = status?.toString()
    return when {
        "(Code: " in text -> text
        has("out of memory", "out-of-memory", "unable to allocate", "failed to allocate", "allocation failed", "cuda_host buffer", "not enough memory", "more system memory") ->
            "Not enough memory for this model. Try a smaller one. (Code: ${code ?: "MEMORY"})"
        has("support tools", "tools is not supported", "tools are not supported", "tool use is not supported") ->
            "This model can't use tools. Turn on Lite mode or pick another model. (Code: ${code ?: "TOOLS"})"
        has("support vision", "vision is not supported") || has("image") && has("not support") ->
            "This model can't see pictures. Remove them or pick another model. (Code: ${code ?: "PICTURE"})"
        has("context length", "context window", "prompt is too long", "maximum context") || status == 413 ->
            "This chat is too long for the model. Start a new chat. (Code: ${code ?: "TOO-LONG"})"
        status == 401 || status == 403 || has("invalid api key", "unauthorized") -> "The service said no. Check your API key. (Code: ${code ?: "KEY"})"
        status == 402 -> "Your account with this service is out of credit. (Code: 402)"
        status == 404 -> "This model or address wasn't found. Refresh the list and pick again. (Code: 404)"
        status == 429 || has("rate limit") -> "Too many messages for now. Wait a bit, then try again. (Code: ${code ?: "429"})"
        status != null && status >= 500 -> "The model's server has a problem. Try again soon. (Code: $status)"
        status != null -> "The service couldn't read this request. Try again or pick another model. (Code: $status)"
        has("failed to connect", "connection refused", "unable to resolve host", "connection reset", "connection abort", "unexpected end of stream") -> OFFLINE
        has("timeout", "timed out") -> TIMEOUT
        has("ssl", "certificate") -> INSECURE
        text.isBlank() || text.length > 160 || '\n' in text.trim() || has("{", "exception", "null", "/data/") ->
            "Something went wrong. Try again. (Code: UNKNOWN)"
        else -> text.trim()
    }
}

internal object ErrorSummarizer {
    /** With [summarizedEnabled] off (a setting for finding faults) the server's own words are kept. */
    fun summarize(exception: Exception, model: String, summarizedEnabled: Boolean = true): GenerationFailureMessage {
        if (summarizedEnabled) return GenerationFailureMessage(plainError(exception), null)
        val http = exception as? OllamaHttpException
        val raw = (http?.let { "HTTP ${it.statusCode}\n${it.responseBody}" } ?: exception.message)?.take(4_000)
        val said = http?.let { runCatching { JSONObject(it.responseBody).optString("error") }.getOrNull() }?.takeIf(String::isNotBlank)
        return GenerationFailureMessage((said ?: raw)?.take(240) ?: exception.javaClass.simpleName, raw)
    }
}
