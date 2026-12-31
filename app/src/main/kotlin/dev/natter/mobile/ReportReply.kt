package dev.natter.mobile

import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.natter.mobile.online.onlineHost
import dev.natter.mobile.online.openLink
import java.net.URLEncoder

/** Where reports go. Nothing is sent until the person submits the page there. */
private const val REPORT_TARGET = "https://github.com/ShreeshantXD/NatterLM/issues/new"
private const val REPORT_URL_LIMIT = 6_000
private val REPORT_REASONS = listOf("Harmful or offensive", "Wrong or misleading", "Something else")

/** What answered, without the address of anything on the user's own network. */
internal fun reportService(onPhone: Boolean, endpoint: String?): String = when {
    onPhone -> "phone"
    endpoint == null -> "Ollama"
    else -> onlineHost(endpoint)?.let { "online ($it)" } ?: "local server"
}

/** [reply] is null unless the person chose to include it. */
internal fun reportUrl(reason: String, model: String, service: String, version: String, reply: String?): String {
    fun url(text: String?): String {
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        val body = "Reason: $reason\nModel: ${model.take(120)}\nService: $service\nApp version: $version" + text?.let { "\n\nReply:\n$it" }.orEmpty()
        return "$REPORT_TARGET?title=${encode("Reply report: $reason")}&body=${encode(body)}"
    }
    val full = url(reply)
    if (reply == null || full.length <= REPORT_URL_LIMIT) return full
    var length = minOf(reply.length, REPORT_URL_LIMIT)
    while (true) {
        var cut = reply.take(length)
        if (cut.lastOrNull()?.isHighSurrogate() == true) cut = cut.dropLast(1)
        val shortened = url("$cut\n(shortened)")
        if (shortened.length <= REPORT_URL_LIMIT || length == 0) return shortened
        length = length * 9 / 10
    }
}

@Composable
internal fun ReportButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(Icons.Outlined.Flag, contentDescription = "Report reply", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun ReportReplyDialog(reply: String, model: String, service: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var reason by rememberSaveable { mutableStateOf(REPORT_REASONS.first()) }
    var includeReply by rememberSaveable { mutableStateOf(false) }
    NatterDialog(
        "Report reply", onDismiss, "Open GitHub",
        {
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
            val url = reportUrl(reason, model, service, version, reply.takeIf { includeReply })
            if (!openLink(context, url)) android.widget.Toast.makeText(context, "No browser was found on this phone. (Code: BROWSER)", android.widget.Toast.LENGTH_LONG).show()
            onDismiss()
        },
    ) {
        PanelGroup { REPORT_REASONS.forEach { PanelRow(it, chosen = it == reason, onClick = { reason = it }) } }
        PanelGroup { PanelSwitchRow("Include the reply", "Off unless you turn it on", includeReply) { includeReply = it } }
        PanelNote("Reports are public on GitHub, so don't put anything private in them. Nothing is sent until you submit it there.")
    }
}
