package dev.natter.mobile

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.natter.mobile.tools.ToolApprovalRequest
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

private val SheetShape12 = RoundedCornerShape(12.dp)
private val SheetShape14 = RoundedCornerShape(14.dp)
private val SheetShape16 = RoundedCornerShape(16.dp)

@Composable
fun ToolApprovalDialog(
    approval: ToolApprovalRequest,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDeny,
        title = {
            Column {
                Text(approval.toolName, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(2.dp))
                Text(approval.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(approval.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!approval.diffPreview.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = SheetShape12,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    ) {
                        Column(Modifier.padding(10.dp).horizontalScroll(rememberScrollState())) {
                            approval.diffPreview.lines().forEach { line ->
                                val color = when {
                                    line.startsWith("+") && !line.startsWith("+++") -> Color(0xFF4ADE80)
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
        },
        confirmButton = {
            Button(onClick = onApprove, shape = SheetShape12) { Text("Approve") }
        },
        dismissButton = {
            TextButton(onClick = onDeny) { Text("Deny") }
        },
    )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomiseSheet(
    settings: NatterFeatureSettings,
    onUpdate: (NatterFeatureSettings) -> Unit,
    onOpenSystemPrompt: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenScheduledTasks: () -> Unit,
    onDismiss: () -> Unit,
) {
    NatterBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        ) {
            Text("Customise & Personality", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Turn any NatterLM feature on or off, or enable Lite mode for raw low-context Ollama chat.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = SheetShape14,
                color = if (settings.liteMode) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, if (settings.liteMode) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
            ) {
                FeatureSwitchRow(
                    title = "Lite mode (raw minimal chat)",
                    subtitle = "Strips all system prompts, personality, memories, plugins, and tools to preserve small Ollama context windows.",
                    checked = settings.liteMode,
                    onCheckedChange = { onUpdate(settings.copy(liteMode = it)) },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text("Personality", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            FeatureSwitchRow(
                title = "Use personality preset",
                subtitle = "Shapes tone and conciseness when Lite mode is off",
                checked = settings.personalityEnabled,
                enabled = !settings.liteMode,
                onCheckedChange = { onUpdate(settings.copy(personalityEnabled = it)) },
            )
            AnimatedVisibility(visible = settings.personalityEnabled && !settings.liteMode) {
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PersonalityPreset.entries.forEach { preset ->
                        val selected = settings.personalityPreset == preset
                        Surface(
                            modifier = Modifier.fillMaxWidth().clip(SheetShape12).clickable { onUpdate(settings.copy(personalityPreset = preset)) },
                            shape = SheetShape12,
                            color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(preset.label, fontWeight = FontWeight.Medium)
                                    Text(preset.summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    TextButton(onClick = onOpenSystemPrompt) { Text("Edit custom instructions & web prompt") }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            Text("Feature toggles", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
            FeatureSwitchRow(
                title = "Coding Agent mode",
                subtitle = "Enable NatterCode-style SAF workspace reading & diff-approved edits",
                checked = settings.agentModeEnabled,
                enabled = !settings.liteMode,
                onCheckedChange = { onUpdate(settings.copy(agentModeEnabled = it)) },
            )
            FeatureSwitchRow(
                title = "Web search & page reading",
                subtitle = "Allow model-directed DuckDuckGo search & public page fetch",
                checked = settings.webSearchEnabled,
                enabled = !settings.liteMode,
                onCheckedChange = { onUpdate(settings.copy(webSearchEnabled = it)) },
            )
            FeatureSwitchRow(
                title = "Saved memories",
                subtitle = "Include approved phone memories in normal chats",
                checked = settings.memoriesEnabled,
                enabled = !settings.liteMode,
                onCheckedChange = { onUpdate(settings.copy(memoriesEnabled = it)) },
            )
            FeatureSwitchRow(
                title = "Plugins",
                subtitle = "Enable installed plugins such as GitHub",
                checked = settings.pluginsEnabled,
                enabled = !settings.liteMode,
                onCheckedChange = { onUpdate(settings.copy(pluginsEnabled = it)) },
            )
            FeatureSwitchRow(
                title = "Email, Calendar & Contacts",
                subtitle = "Allow on-device contact/calendar lookup and confirmed drafts",
                checked = settings.deviceIntegrationsEnabled,
                enabled = !settings.liteMode,
                onCheckedChange = { onUpdate(settings.copy(deviceIntegrationsEnabled = it)) },
            )
            FeatureSwitchRow(
                title = "Scheduled tasks",
                subtitle = "Background prompt runs & notifications",
                checked = settings.scheduledTasksEnabled,
                enabled = !settings.liteMode,
                onCheckedChange = { onUpdate(settings.copy(scheduledTasksEnabled = it)) },
            )
            FeatureSwitchRow(
                title = "Token usage heatmap",
                subtitle = "Track daily token activity in Context & Usage",
                checked = settings.tokenHeatmapEnabled,
                onCheckedChange = { onUpdate(settings.copy(tokenHeatmapEnabled = it)) },
            )
            FeatureSwitchRow(
                title = "Summarized errors",
                subtitle = "Explain connection, OOM, and tool errors in plain English",
                checked = settings.summarizedErrorsEnabled,
                onCheckedChange = { onUpdate(settings.copy(summarizedErrorsEnabled = it)) },
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenPlugins, modifier = Modifier.weight(1f), shape = SheetShape12) { Text("Plugins") }
                OutlinedButton(onClick = onOpenScheduledTasks, modifier = Modifier.weight(1f), shape = SheetShape12) { Text("Tasks") }
            }
        }
    }
}

@Composable
private fun FeatureSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontWeight = FontWeight.Medium, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange, colors = natterSwitchColors())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsSheet(
    settings: NatterFeatureSettings,
    onUpdateSettings: (NatterFeatureSettings) -> Unit,
    githubHasToken: Boolean,
    githubStatus: String?,
    githubTesting: Boolean,
    onSaveGitHubToken: (String) -> Unit,
    onTestGitHub: () -> Unit,
    onClearGitHubToken: () -> Unit,
    onPickAgentWorkspace: () -> Unit,
    canUndoWorkspace: Boolean,
    onUndoWorkspace: () -> Unit,
    onRequestContactsPermission: () -> Unit,
    onRequestCalendarPermission: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var patDraft by rememberSaveable { mutableStateOf("") }
    val contactsGranted = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    val calendarGranted = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    NatterBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        ) {
            Text("Plugins & Integrations", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Manage tool plugins, workspace folder access, GitHub credentials, and phone permissions.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )

            // 1. Coding Agent Workspace
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = SheetShape14,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
            ) {
                Column(Modifier.padding(14.dp)) {
                    FeatureSwitchRow(
                        title = "Coding Agent (SAF Workspace)",
                        subtitle = "Read, search, and diff-approved write/edit on a selected folder (no shell execution).",
                        checked = settings.agentModeEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(agentModeEnabled = it)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        settings.agentWorkspaceUri?.let { "Workspace: ${Uri.parse(it).lastPathSegment ?: it}" } ?: "No workspace folder selected",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onPickAgentWorkspace, shape = SheetShape12) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (settings.agentWorkspaceUri == null) "Choose folder" else "Change folder")
                        }
                        if (canUndoWorkspace) {
                            OutlinedButton(onClick = onUndoWorkspace, shape = SheetShape12) {
                                Text("Undo last edit")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 2. GitHub Plugin
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = SheetShape14,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
            ) {
                Column(Modifier.padding(14.dp)) {
                    FeatureSwitchRow(
                        title = "GitHub Plugin",
                        subtitle = "List repos, read files/issues, and create issues/comments with confirmation.",
                        checked = settings.pluginsEnabled && settings.githubPluginEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(
                                settings.copy(
                                    pluginsEnabled = if (enabled) true else settings.pluginsEnabled,
                                    githubPluginEnabled = enabled,
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = patDraft,
                        onValueChange = { patDraft = it.trim() },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (githubHasToken) "GitHub PAT saved (paste to replace)" else "GitHub Personal Access Token") },
                        placeholder = { Text("ghp_... or github_pat_...") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    if (!githubStatus.isNullOrBlank()) {
                        Text(
                            githubStatus,
                            modifier = Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onSaveGitHubToken(patDraft); patDraft = "" },
                            enabled = patDraft.isNotBlank(),
                            shape = SheetShape12,
                        ) { Text("Save token") }
                        OutlinedButton(onClick = onTestGitHub, enabled = githubHasToken && !githubTesting, shape = SheetShape12) {
                            if (githubTesting) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            else Text("Verify")
                        }
                        if (githubHasToken) {
                            TextButton(onClick = onClearGitHubToken) { Text("Clear", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 3. Email, Calendar & Contacts
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = SheetShape14,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
            ) {
                Column(Modifier.padding(14.dp)) {
                    FeatureSwitchRow(
                        title = "Email, Calendar & Contacts",
                        subtitle = "Search contacts, read upcoming events, and compose email/calendar drafts with approval.",
                        checked = settings.deviceIntegrationsEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(deviceIntegrationsEnabled = it)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRequestContactsPermission, enabled = !contactsGranted, shape = SheetShape12) {
                            Text(if (contactsGranted) "Contacts allowed" else "Allow Contacts")
                        }
                        OutlinedButton(onClick = onRequestCalendarPermission, enabled = !calendarGranted, shape = SheetShape12) {
                            Text(if (calendarGranted) "Calendar allowed" else "Allow Calendar")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduledTasksSheet(
    tasks: List<ScheduledTaskRecord>,
    selectedModel: String,
    runningTaskId: String?,
    onCreateTask: (title: String, prompt: String, intervalMinutes: Int, useWebSearch: Boolean) -> Unit,
    onToggleTask: (ScheduledTaskRecord, Boolean) -> Unit,
    onRunTaskNow: (ScheduledTaskRecord) -> Unit,
    onDeleteTask: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var titleDraft by rememberSaveable { mutableStateOf("") }
    var promptDraft by rememberSaveable { mutableStateOf("") }
    var intervalMinutes by rememberSaveable { mutableStateOf(60) }
    var useWeb by rememberSaveable { mutableStateOf(false) }
    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    NatterBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Scheduled tasks", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Run recurring prompts in the background via Android JobScheduler.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { adding = !adding }) {
                    Icon(if (adding) Icons.Default.Close else Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (adding) "Cancel" else "New")
                }
            }
            AnimatedVisibility(visible = adding) {
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = titleDraft,
                        onValueChange = { titleDraft = it.take(100) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Task title") },
                        placeholder = { Text("Morning tech digest") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = promptDraft,
                        onValueChange = { promptDraft = it.take(4_000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Prompt to run") },
                        minLines = 2,
                        maxLines = 5,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(15 to "15m", 60 to "1h", 360 to "6h", 1440 to "Daily").forEach { (mins, label) ->
                            val selected = intervalMinutes == mins
                            Surface(
                                modifier = Modifier.weight(1f).height(36.dp).clip(SheetShape12).clickable { intervalMinutes = mins },
                                shape = SheetShape12,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    FeatureSwitchRow(
                        title = "Allow web search",
                        subtitle = "Uses DuckDuckGo + web_fetch if needed",
                        checked = useWeb,
                        onCheckedChange = { useWeb = it },
                    )
                    Button(
                        onClick = {
                            if (titleDraft.isNotBlank() && promptDraft.isNotBlank()) {
                                onCreateTask(titleDraft.trim(), promptDraft.trim(), intervalMinutes, useWeb)
                                titleDraft = ""; promptDraft = ""; adding = false
                            }
                        },
                        enabled = titleDraft.isNotBlank() && promptDraft.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = SheetShape14,
                    ) {
                        Text(if (selectedModel.isBlank()) "Save task (uses active model)" else "Save for $selectedModel")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (tasks.isEmpty()) {
                Text("No scheduled tasks yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
            } else {
                tasks.forEach { task ->
                    var expanded by remember(task.id) { mutableStateOf(false) }
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        shape = SheetShape14,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { expanded = !expanded }) {
                                    Text(task.title, fontWeight = FontWeight.SemiBold)
                                    val runMeta = buildString {
                                        append("Every ${task.intervalMinutes}m")
                                        if (task.useWebSearch) append(" · Web")
                                        task.lastStatus?.let { append(" · $it") }
                                        task.lastRunAt?.let { append(" (${dateFmt.format(Date(it))})") }
                                    }
                                    Text(runMeta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { onRunTaskNow(task) }, enabled = runningTaskId == null) {
                                    if (runningTaskId == task.id) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    else Icon(Icons.Default.PlayArrow, contentDescription = "Run now", tint = MaterialTheme.colorScheme.primary)
                                }
                                Switch(checked = task.enabled, onCheckedChange = { onToggleTask(task, it) }, colors = natterSwitchColors())
                                IconButton(onClick = { onDeleteTask(task.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete task", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                            }
                            AnimatedVisibility(visible = expanded || !task.lastOutput.isNullOrBlank()) {
                                if (!task.lastOutput.isNullOrBlank()) {
                                    Text(
                                        task.lastOutput.take(400),
                                        modifier = Modifier.padding(top = 8.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = if (expanded) 16 else 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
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
