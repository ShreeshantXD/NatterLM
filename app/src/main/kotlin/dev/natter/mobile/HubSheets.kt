package dev.natter.mobile

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.natter.mobile.tools.ToolApprovalRequest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val SheetShape12 = RoundedCornerShape(12.dp)
private val SheetShape14 = RoundedCornerShape(14.dp)
private val SheetShape16 = RoundedCornerShape(16.dp)

@Composable
fun ToolApprovalDialog(
    approval: ToolApprovalRequest,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    NatterDialog(approval.title, onDeny, "Approve", onApprove, dismissLabel = "Deny") {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(toolLook(approval.toolName, approval.title.trimEnd('?')).icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(approval.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!approval.diffPreview.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = SheetShape12,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    ) {
                        // A new file is shown as it reads; only changes are shown as added and removed lines.
                        if (approval.toolName.startsWith("email_") || approval.toolName == "schedule_task") Text(approval.diffPreview, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
                        else if (approval.toolName == "create_document") Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { MarkdownMessage(approval.diffPreview, onCopyCode = {}) }
                        else Column(Modifier.padding(10.dp).horizontalScroll(rememberScrollState())) {
                            approval.diffPreview.lines().forEach { line ->
                                val color = when {
                                    line.startsWith("+") && !line.startsWith("+++") -> if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF15803D) else Color(0xFF4ADE80)
                                    line.startsWith("-") && !line.startsWith("---") -> MaterialTheme.colorScheme.error
                                    line.startsWith("@@") -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                                Text(
                                    line,
                                    color = color,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                                )
                            }
                        }
                    }
                }
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsSheet(
    projects: List<LocalProject>,
    activeProjectId: String?,
    conversations: List<LocalConversation>,
    onSelectProject: (String?) -> Unit,
    onSaveProject: (LocalProject) -> Unit,
    onDeleteProject: (String) -> Unit,
    onPickProjectFolder: ((String) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var draftId by rememberSaveable { mutableStateOf("") }
    var draftName by rememberSaveable { mutableStateOf("") }
    var draftDesc by rememberSaveable { mutableStateOf("") }
    var draftInstructions by rememberSaveable { mutableStateOf("") }
    var draftWorkspace by rememberSaveable { mutableStateOf<String?>(null) }

    NatterBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Projects", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "Group chats with shared instructions and an optional workspace folder.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = {
                    draftId = java.util.UUID.randomUUID().toString()
                    draftName = ""
                    draftDesc = ""
                    draftInstructions = ""
                    draftWorkspace = null
                    editing = !editing
                }) {
                    Icon(if (editing) Icons.Default.Close else Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (editing) "Cancel" else "New")
                }
            }
            AnimatedVisibility(visible = editing) {
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it.take(80) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Project name") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = draftDesc,
                        onValueChange = { draftDesc = it.take(240) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Short description (optional)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = draftInstructions,
                        onValueChange = { draftInstructions = it.take(4_000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Project instructions (sent when not in Lite mode)") },
                        minLines = 2,
                        maxLines = 5,
                    )
                    OutlinedButton(
                        onClick = { onPickProjectFolder { uri -> draftWorkspace = uri } },
                        modifier = Modifier.fillMaxWidth(),
                        shape = SheetShape12,
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            draftWorkspace?.let { "Folder: ${Uri.parse(it).lastPathSegment ?: it}" } ?: "Link workspace folder (optional)",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Button(
                        onClick = {
                            if (draftName.isNotBlank()) {
                                onSaveProject(
                                    LocalProject(
                                        id = draftId.ifBlank { java.util.UUID.randomUUID().toString() },
                                        name = draftName.trim(),
                                        description = draftDesc.trim(),
                                        instructions = draftInstructions.trim(),
                                        workspaceUri = draftWorkspace,
                                    ),
                                )
                                editing = false
                            }
                        },
                        enabled = draftName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = SheetShape14,
                    ) {
                        Text("Save project")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth().clip(SheetShape14).clickable { onSelectProject(null) },
                shape = SheetShape14,
                color = if (activeProjectId == null) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, if (activeProjectId == null) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("All chats (no active project)", fontWeight = FontWeight.Medium)
                        Text("${conversations.size} total chats", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (activeProjectId == null) Icon(Icons.Default.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (projects.isEmpty()) {
                Text(
                    "No projects yet. Create one to organize chats and shared instructions.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                projects.forEach { project ->
                    val selected = project.id == activeProjectId
                    val chatCount = conversations.count { it.projectId == project.id }
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(SheetShape14).clickable { onSelectProject(project.id) },
                        shape = SheetShape14,
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    ) {
                        Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(project.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val meta = buildString {
                                    append("$chatCount chat${if (chatCount == 1) "" else "s"}")
                                    if (project.description.isNotBlank()) append(" · ${project.description}")
                                }
                                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (selected) Icon(Icons.Default.Check, contentDescription = "Active", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 4.dp))
                            IconButton(onClick = { onDeleteProject(project.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete project", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibrarySheet(
    conversations: List<LocalConversation>,
    onOpenChat: (LocalConversation) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(0) } // 0 = Files & Images, 1 = Saved Sources
    val attachments = remember(conversations) {
        conversations.flatMap { chat ->
            chat.messages.flatMap { msg -> msg.attachments.map { Triple(chat, msg, it) } }
        }
    }
    val sources = remember(conversations) {
        conversations.flatMap { chat ->
            chat.messages.flatMap { msg -> msg.sources.map { chat to it } }
        }.distinctBy { it.second.url }
    }

    NatterBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        ) {
            Text("Library", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Attachments and web sources collected across your saved chats.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Files (${attachments.size})", "Sources (${sources.size})").forEachIndexed { idx, label ->
                    val selected = tab == idx
                    Surface(
                        modifier = Modifier.weight(1f).height(40.dp).clip(SheetShape12).clickable { tab = idx },
                        shape = SheetShape12,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (tab == 0) {
                if (attachments.isEmpty()) {
                    Text("No saved attachments yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
                } else {
                    attachments.take(50).forEach { (chat, _, attachment) ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(SheetShape12).clickable { onOpenChat(chat) },
                            shape = SheetShape12,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(attachment.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${attachment.mimeType} · from ${chat.title}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            } else {
                if (sources.isEmpty()) {
                    Text("No saved web sources yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
                } else {
                    sources.take(60).forEach { (chat, source) ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(SheetShape12).clickable { onOpenUrl(source.url) },
                            shape = SheetShape12,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(source.title.ifBlank { source.url }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${source.url} · ${chat.title}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TokenHeatmapSection(
    entries: List<TokenUsageEntry>,
    onClearHistory: () -> Unit,
) {
    val today = remember { LocalDate.now() }
    val zone = remember { ZoneId.systemDefault() }
    val dailyTotals = remember(entries) {
        entries.groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }
            .mapValues { (_, list) -> list.sumOf { it.promptTokens + (it.outputChars / 4) } }
    }
    val maxDayTokens = remember(dailyTotals) { dailyTotals.values.maxOrNull()?.coerceAtLeast(1) ?: 1 }
    val totalPromptTokens = remember(entries) { entries.sumOf { it.promptTokens.toLong() } }
    val totalTurns = entries.size
    val topModels = remember(entries) {
        entries.groupBy { it.model.ifBlank { "unknown" } }
            .mapValues { (_, list) -> list.sumOf { it.promptTokens } }
            .entries.sortedByDescending { it.value }.take(3)
    }
    val weeks = 12
    val startDay = remember(today) { today.minusDays((weeks * 7 - 1).toLong()) }
    val primary = MaterialTheme.colorScheme.primary
    val baseCell = MaterialTheme.colorScheme.surfaceVariant

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Token usage heatmap (12 weeks)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "$totalTurns replies · ${totalPromptTokens} prompt tokens logged",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (entries.isNotEmpty()) {
                TextButton(onClick = onClearHistory) { Text("Clear") }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (week in 0 until weeks) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (dayOfWeek in 0 until 7) {
                        val date = startDay.plusDays((week * 7 + dayOfWeek).toLong())
                        val tokens = dailyTotals[date] ?: 0
                        val intensity = if (tokens == 0) 0f else (tokens.toFloat() / maxDayTokens.toFloat()).coerceIn(0.2f, 1f)
                        val cellColor = if (tokens == 0) baseCell else primary.copy(alpha = 0.25f + intensity * 0.75f)
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(cellColor)
                                .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(3.dp)),
                        )
                    }
                }
            }
        }
        if (topModels.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            topModels.forEach { (modelName, tokens) ->
                Text(
                    "• ${modelName.substringAfterLast('/')}: $tokens prompt tokens",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
