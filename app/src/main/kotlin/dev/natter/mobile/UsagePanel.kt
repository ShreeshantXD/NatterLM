package dev.natter.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val WEEKS = 13

/** About 4 letters a token, because a service doesn't say how long its answer was. */
internal fun TokenUsageEntry.tokens(): Long = promptTokens.toLong() + outputChars / 4

internal fun usageByDay(entries: List<TokenUsageEntry>, zone: ZoneId): Map<LocalDate, Long> =
    entries.groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }.mapValues { (_, day) -> day.sumOf { it.tokens() } }

@Composable
internal fun UsagePanel(entries: List<TokenUsageEntry>, counting: Boolean, onCountingChange: (Boolean) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit, onCloseAll: (() -> Unit)?) {
    var clearing by remember { mutableStateOf(false) }
    val today = remember { LocalDate.now() }
    val days = remember(entries) { usageByDay(entries, ZoneId.systemDefault()) }
    val busiest = days.values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val colors = MaterialTheme.colorScheme
    NatterPanel("Usage", onDismiss, "What your chats used in the last 90 days", onCloseAll) {
        if (entries.isEmpty()) PanelNote(if (counting) "Nothing yet. It fills up as you chat." else "Counting is off.")
        else {
            PanelGroup {
                PanelRow("About ${"%,d".format(entries.sumOf { it.tokens() })} tokens", subtitle = "${"%,d".format(entries.size)} ${if (entries.size == 1) "reply" else "replies"} on ${days.size} day${if (days.size == 1) "" else "s"}")
            }
            // Oldest week left, today at the end of the last column. The numbers above say the same to a screen reader.
            Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Busiest day: about $busiest tokens" }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(WEEKS) { week ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(7) { day ->
                            val tokens = days[today.minusDays((WEEKS * 7 - 1 - week * 7 - day).toLong())] ?: 0
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(if (tokens == 0L) colors.surfaceContainer else colors.primary.copy(alpha = 0.3f + 0.7f * tokens / busiest), RoundedCornerShape(5.dp)))
                        }
                    }
                }
            }
            PanelLabel("Models")
            PanelGroup {
                entries.groupBy { it.model }.mapValues { (_, used) -> used.sumOf { it.tokens() } }.entries.sortedByDescending { it.value }.take(5)
                    .forEach { (model, tokens) -> PanelRow(model.substringAfterLast('/').ifBlank { "Unknown" }, subtitle = "About ${"%,d".format(tokens)} tokens") }
            }
        }
        PanelGroup { PanelSwitchRow("Count usage", "Kept only on this phone", counting, onCountingChange) }
        PanelNote("An estimate. Many online services don't say how much they read, so the real number there is higher. Incognito chats are never counted.")
        if (entries.isNotEmpty()) PanelButton("Clear usage", { clearing = true }, kind = PanelButtonKind.DANGER)
    }
    if (clearing) NatterDialog("Clear usage?", { clearing = false }, "Clear", { clearing = false; onClear() }, "The counts are removed. Your chats stay.", destructive = true)
}
