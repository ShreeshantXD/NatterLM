package dev.natter.mobile

import org.json.JSONObject
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal data class GenerationFailureMessage(val message: String, val details: String?)

internal object ErrorSummarizer {
    fun summarize(
        exception: Exception,
        model: String,
        summarizedEnabled: Boolean = true,
    ): GenerationFailureMessage {
        if (exception is OllamaHttpException) {
            return formatOllamaHttpFailure(exception.statusCode, exception.responseBody, model, summarizedEnabled)
        }
        val rawDetails = exception.message?.take(4_000)
        if (!summarizedEnabled) {
            return GenerationFailureMessage(
                message = rawDetails?.take(240) ?: exception.javaClass.simpleName,
                details = rawDetails,
            )
        }

        val normalized = rawDetails.orEmpty().lowercase()
        val summary = when {
            isMemoryError(normalized) ->
                "Out of memory loading $model. Try a smaller model/quantization or lower Context length."
            exception is ConnectException || normalized.contains("failed to connect") || normalized.contains("connection refused") ->
                "Could not reach the model server. Check that Ollama or your provider is running on the same Wi-Fi."
            exception is SocketTimeoutException || normalized.contains("timeout") ->
                "The request timed out waiting for $model. Retry or use a smaller prompt/model."
            exception is UnknownHostException || normalized.contains("unable to resolve host") ->
                "Host address could not be resolved. Check your Wi-Fi connection or server URL."
            exception is SSLException || normalized.contains("ssl") || normalized.contains("certificate") ->
                "Secure HTTPS connection failed. Verify the provider URL and TLS certificate."
            normalized.contains("401") || normalized.contains("unauthorized") || normalized.contains("invalid api key") ->
                "Authentication failed (HTTP 401). Check your API key in Model sources."
            normalized.contains("429") || normalized.contains("rate limit") ->
                "Rate limited by the provider (HTTP 429). Wait a moment and retry."
            normalized.contains("does not support tools") || normalized.contains("tools is not supported") ->
                "$model does not support native tool calls. Turn on Lite mode or switch to a tool-capable model."
            normalized.contains("does not support vision") || normalized.contains("image") && normalized.contains("not support") ->
                "$model cannot read image attachments. Remove the image or pick a vision model."
            else ->
                rawDetails?.take(220) ?: "The model couldn't complete this reply. Retry or open server details."
        }
        return GenerationFailureMessage(summary, rawDetails)
    }

    fun formatOllamaHttp(
        statusCode: Int,
        responseBody: String,
        model: String,
        summarizedEnabled: Boolean = true,
    ): GenerationFailureMessage {
        val raw = responseBody.take(4_000)
        val details = "HTTP $statusCode\n$raw".take(4_100)
        val bodyMessage = runCatching { JSONObject(raw).optString("error") }.getOrNull()?.takeIf(String::isNotBlank)
        if (!summarizedEnabled) {
            return GenerationFailureMessage(bodyMessage?.take(220) ?: "HTTP $statusCode", details)
        }
        val normalized = raw.lowercase()
        val friendly = when {
            isMemoryError(normalized) ->
                "Ollama ran out of memory for $model. Try a smaller model/quantization or reduce Context length."
            statusCode == 404 || normalized.contains("not found") ->
                "Model '$model' was not found on the server. Refresh the model list or pull it in Ollama."
            statusCode == 400 && (normalized.contains("does not support tools") || normalized.contains("tools")) ->
                "$model does not support tool calling. Turn off tools/agent or choose a tool-capable model."
            statusCode == 400 && normalized.contains("vision") ->
                "$model does not support image input. Remove attached images or switch to a vision model."
            statusCode == 401 || statusCode == 403 ->
                "Server rejected the request (HTTP $statusCode). Check credentials or firewall permissions."
            statusCode == 429 ->
                "Too many requests (HTTP 429). Wait briefly and retry."
            statusCode >= 500 ->
                "Server error (HTTP $statusCode) while running $model. Check server logs in details."
            else -> bodyMessage?.takeIf { it.length <= 180 }
                ?.let { "Model server error: $it" }
                ?: "Ollama returned HTTP $statusCode. Open server details for more information."
        }
        return GenerationFailureMessage(friendly, details)
    }

    private fun isMemoryError(normalized: String): Boolean = listOf(
        "out-of-memory",
        "out of memory",
        "unable to allocate",
        "failed to allocate",
        "cuda_host buffer",
        "allocation failed",
        "not enough memory",
    ).any(normalized::contains)
}
