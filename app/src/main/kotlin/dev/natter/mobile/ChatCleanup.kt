package dev.natter.mobile

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

internal data class CleanupPick(val id: String, val title: String, val reason: String)

private const val CLEANUP_BATCH = 30
private val throwaway = Regex("""(hi+|hey+|hello+|yo+|test(ing)?|ok(ay)?|thanks?|thank you|bye|sup|asdf\w*|.{0,2})[\s!.?]*""", RegexOption.IGNORE_CASE)

/** Chats nobody needs a model to judge: no answer was ever given, or nothing was said beyond a greeting. */
internal fun plainlyUseless(chat: LocalConversation): String? {
    val asked = chat.messages.filter { it.role == "user" }
    return when {
        chat.messages.any { it.attachments.isNotEmpty() || it.activitySteps.any { step -> savedDocumentName(step) != null } } -> null
        asked.isNotEmpty() && asked.all { throwaway.matches(it.content.trim()) } -> "Only a greeting or a test"
        chat.messages.none { it.role == "assistant" && it.content.isNotBlank() } -> "Never got an answer"
        else -> null
    }
}

internal fun cleanupPrompt(chats: List<LocalConversation>): String = buildString {
    appendLine("Below are old chats between a person and an assistant. Pick the ones that are useless to keep: tests, greetings, one quick question whose answer nobody needs again, or gibberish.")
    appendLine("Keep anything with personal details, plans, work, study, code, writing, or a longer talk. When unsure, keep it.")
    appendLine("Reply with one line for each useless chat and nothing else, as: number: reason in at most 6 words. If all are worth keeping, reply NONE.")
    appendLine()
    chats.forEachIndexed { index, chat ->
        fun short(text: String?) = text.orEmpty().replace(Regex("\\s+"), " ").trim().take(140)
        val asked = chat.messages.filter { it.role == "user" }
        appendLine("${index + 1}. \"${short(chat.title)}\" (${asked.size} question${if (asked.size == 1) "" else "s"}) First: ${short(asked.firstOrNull()?.content)}" + if (asked.size > 1) " Last: ${short(asked.last().content)}" else "")
    }
}

/** Reads "3: reason" lines. Numbers that were not in the list are ignored. */
internal fun cleanupPicks(reply: String, chats: List<LocalConversation>): List<CleanupPick> =
    Regex("""^[\s*\-#]*(?:chat\s*)?(\d{1,3})\s*[:.)\-–]+\s*(.*)$""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)).findAll(reply).mapNotNull { match ->
        val chat = chats.getOrNull(match.groupValues[1].toInt() - 1) ?: return@mapNotNull null
        val reason = match.groupValues[2].trim(' ', '*', '"', '.').take(60)
        if (Regex("""\b(keep|worth keeping|not useless)\b""", RegexOption.IGNORE_CASE).containsMatchIn(reason)) null
        else CleanupPick(chat.id, chat.title, reason.replaceFirstChar(Char::uppercase).ifEmpty { "Not worth keeping" })
    }.distinctBy { it.id }.toList()

/** Suggests useless chats. Nothing is deleted before the user has seen the list and agreed. */
@Composable
internal fun ChatCleanupPanel(
    chats: List<LocalConversation>,
    backend: InferenceBackend?,
    model: String,
    onDelete: (List<String>) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    // Taken once, so a reply arriving meanwhile does not start the search again.
    val candidates = remember { chats }
    var picks by remember { mutableStateOf(emptyList<CleanupPick>()) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var checked by remember { mutableStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    val searching = checked < candidates.size && problem == null

    LaunchedEffect(Unit) {
        fun add(found: List<CleanupPick>) { picks = picks + found; chosen = chosen + found.map { it.id } }
        val plain = candidates.mapNotNull { chat -> plainlyUseless(chat)?.let { CleanupPick(chat.id, chat.title, it) } }
        add(plain)
        val rest = candidates.filter { chat -> plain.none { it.id == chat.id } }
        checked = plain.size
        if (rest.isEmpty()) return@LaunchedEffect
        if (backend == null || model.isBlank()) {
            problem = "Connect to a model to check the other ${rest.size} chats."
            return@LaunchedEffect
        }
        try {
            rest.chunked(CLEANUP_BATCH).forEach { batch ->
                val reply = StringBuilder()
                backend.streamChat(model, listOf(ChatTurn("user", cleanupPrompt(batch))), onToken = { reply.append(it) })
                add(cleanupPicks(reply.toString(), batch))
                checked += batch.size
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            problem = "Stopped after $checked of ${candidates.size} chats: ${failure.message ?: "the model did not answer"}"
        }
    }

    val count = "${chosen.size} chat${if (chosen.size == 1) "" else "s"}"
    NatterPanel(
        "Clean up chats", onDismiss, "Nothing is deleted until you say so", onCloseAll,
        footer = { PanelButton(if (chosen.isEmpty()) "Choose chats to delete" else "Delete $count", { confirming = true }, kind = PanelButtonKind.DANGER, enabled = chosen.isNotEmpty()) },
    ) {
        if (searching) Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            ThinkingMatrix()
            Spacer(Modifier.width(10.dp))
            ActiveShimmerLabel("Looking through ${candidates.size} chats")
        }
        problem?.let { PanelNote(it, error = true) }
        if (picks.isNotEmpty()) PanelGroup {
            picks.forEach { pick ->
                val marked = pick.id in chosen
                PanelRow(
                    pick.title, Modifier.semantics { selected = marked }, subtitle = pick.reason,
                    trailing = {
                        Icon(
                            if (marked) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = if (marked) "Will be deleted" else "Will be kept",
                            tint = if (marked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    onClick = { chosen = if (marked) chosen - pick.id else chosen + pick.id },
                )
            }
        } else if (!searching && problem == null) PanelNote("All your chats look worth keeping.")
        PanelNote("Tap a chat to keep it. The open chat and chats from the last hour are never suggested. The model you chat with reads the titles and a line or two of each chat.")
    }
    if (confirming) NatterDialog(
        "Delete $count?", { confirming = false }, "Delete", { confirming = false; onDelete(chosen.toList()); onDismiss() },
        "They will be removed from this phone. You can't undo this.", destructive = true,
    )
}
