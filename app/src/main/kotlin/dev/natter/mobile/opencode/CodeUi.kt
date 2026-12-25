package dev.natter.mobile.opencode

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.natter.mobile.ActiveShimmerLabel
import dev.natter.mobile.ActivityStepsColumn
import dev.natter.mobile.ActivityStepKind
import dev.natter.mobile.ActivityStepStatus
import dev.natter.mobile.ActivityWaitingRow
import dev.natter.mobile.ApiProviderProfile
import dev.natter.mobile.ChatActivityStep
import dev.natter.mobile.MarkdownMessage
import dev.natter.mobile.MessageStatus
import dev.natter.mobile.NatterMenuDivider
import dev.natter.mobile.NatterMenuItem
import dev.natter.mobile.ThinkingControls
import dev.natter.mobile.ThinkingStatusIndicator
import dev.natter.mobile.formatCompletedActivityHeader
import dev.natter.mobile.natterMotionDuration
import dev.natter.mobile.natterShape
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File

internal val OpencodeModel.key: String get() = "$providerID|$id"

internal fun OpencodeModel.isNatterUsable(): Boolean =
    providerID == "opencode" || providerID == "ollama" || providerID.startsWith("natter-")

internal fun OpencodeModel.displayName(): String =
    name.substringAfterLast("/").ifBlank { id }

internal fun opencodeModeAgents(all: List<OpencodeAgent>): List<OpencodeAgent> {
    val byId = all.associateBy { it.id.lowercase() }
    val preferred = listOf("build", "plan").mapNotNull { byId[it] }
    if (preferred.isNotEmpty()) return preferred
    return all.filter { it.mode != "subagent" }.distinctBy { it.id }.take(2)
}

internal fun defaultModeAgentId(all: List<OpencodeAgent>): String {
    val modes = opencodeModeAgents(all)
    return modes.firstOrNull { it.id.equals("build", true) }?.id ?: modes.firstOrNull()?.id.orEmpty()
}

internal fun agentModeName(agent: OpencodeAgent?): String = when {
    agent == null -> "Build"
    agent.id.equals("build", true) -> "Build"
    agent.id.equals("plan", true) -> "Plan"
    else -> agent.name.ifBlank { agent.id }.replaceFirstChar { it.uppercase() }
}

internal fun runtimeStatusLabel(state: OpencodeRuntimeState): String = when (state.phase) {
    OpencodeRuntimePhase.STOPPED -> "Stopped"
    OpencodeRuntimePhase.STARTING -> "Starting embedded server…"
    OpencodeRuntimePhase.RUNNING -> "Running on-device" + state.version.takeIf { it.isNotBlank() }?.let { " · v$it" }.orEmpty()
    OpencodeRuntimePhase.ERROR -> "Runtime error"
}

private fun normalizedToolName(name: String): String = name.trim().lowercase()

private fun toolDisplayTitle(name: String): String {
    val n = normalizedToolName(name)
    return when {
        n.contains("bash") || n.contains("shell") || n.contains("command") || n.contains("exec") -> "shell"
        n == "read" || n.startsWith("read_") || n.contains("readfile") -> "read"
        n == "write" || n.startsWith("write_") || n.contains("writefile") -> "write"
        n == "edit" || n.startsWith("edit_") || n.contains("patch") -> "edit"
        n.contains("glob") || n.contains("list") || n.contains(" ls") || n == "ls" -> "list"
        n.contains("grep") || n.contains("search") || n.contains("find") -> "search"
        n.contains("fetch") || n.contains("web") -> "web"
        n.contains("todo") -> "tasks"
        n.contains("task") || n.contains("agent") -> "agent"
        else -> name.ifBlank { "tool" }
    }
}

internal fun toolProgressLabel(name: String): String {
    val n = normalizedToolName(name)
    return when {
        n.contains("bash") || n.contains("shell") || n.contains("command") || n.contains("exec") -> "Running a command..."
        n == "read" || n.startsWith("read_") || n.contains("readfile") -> "Reading files..."
        n == "write" || n.startsWith("write_") || n.contains("writefile") -> "Writing files..."
        n == "edit" || n.startsWith("edit_") || n.contains("patch") -> "Editing files..."
        n.contains("glob") || n.contains("list") || n == "ls" -> "Listing files..."
        n.contains("grep") || n.contains("search") || n.contains("find") -> "Searching the workspace..."
        n.contains("fetch") || n.contains("web") -> "Browsing the web..."
        n.contains("todo") -> "Updating tasks..."
        n.contains("task") || n.contains("agent") -> "Delegating a task..."
        else -> "Running ${toolDisplayTitle(name)}..."
    }
}

private fun isToolRunning(status: String): Boolean {
    if (status.isBlank()) return true
    return status !in setOf("completed", "error", "failed", "success", "cancelled", "canceled")
}

internal fun OpencodeMessagePart.isActiveTool(): Boolean = type == "tool" && isToolRunning(status)

private fun toolInputSummary(raw: String): String {
    if (raw.isBlank()) return ""
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return raw.replace('\n', ' ').take(180)
    val keys = listOf("command", "filePath", "file_path", "path", "pattern", "query", "url", "description", "prompt", "name")
    val value = keys.firstNotNullOfOrNull { key ->
        obj.optString(key).takeIf { it.isNotBlank() }
    } ?: obj.toString()
    return value.lineSequence().joinToString(" ").trim().take(180)
}

private fun compactOutput(raw: String): String =
    raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ").take(260)

/** Resolves the edited file path for write/edit tool calls, only when it is inside the workspace. */
internal fun toolFilePath(part: OpencodeMessagePart, workspaceDir: File?): String? {
    if (part.type != "tool") return null
    val title = toolDisplayTitle(part.name)
    if (title != "write" && title != "edit") return null
    val obj = runCatching { JSONObject(part.input) }.getOrNull() ?: return null
    val raw = listOf("filePath", "file_path", "path").firstNotNullOfOrNull { key ->
        obj.optString(key).trim().takeIf { it.isNotBlank() }
    } ?: return null
    val root = workspaceDir?.let { runCatching { it.canonicalFile }.getOrNull() } ?: return null
    val candidate = File(raw).let { if (it.isAbsolute) it else File(root, raw) }
    val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
    if (!canonical.path.startsWith(root.path + File.separator)) return null
    return canonical.takeIf { it.isFile }?.path
}

internal fun OpencodeMessage.toActivitySteps(active: Boolean, workspaceDir: File? = null): List<ChatActivityStep> =
    parts.mapIndexedNotNull { index, part ->
        when (part.type) {
            "reasoning" -> if (part.text.isBlank()) {
                null
            } else {
                ChatActivityStep(
                    id = "$id-reasoning-$index",
                    kind = ActivityStepKind.THINKING,
                    title = "Thinking",
                    detail = part.text,
                    status = ActivityStepStatus.DONE,
                )
            }
            "tool" -> ChatActivityStep(
                id = "$id-tool-$index",
                kind = ActivityStepKind.TOOL,
                title = toolDisplayTitle(part.name),
                detail = toolInputSummary(part.input),
                note = compactOutput(part.output),
                status = when {
                    part.status.equals("error", true) || part.status.equals("failed", true) -> ActivityStepStatus.ERROR
                    active && isToolRunning(part.status) -> ActivityStepStatus.RUNNING
                    else -> ActivityStepStatus.DONE
                },
                filePath = toolFilePath(part, workspaceDir),
            )
            else -> null
        }
    }

@Composable
internal fun CodeWaitingRow(label: String, modifier: Modifier = Modifier) {
    ActivityWaitingRow(label = label, modifier = modifier.padding(horizontal = 2.dp))
}

@Composable
internal fun CodeMessageCard(
    message: OpencodeMessage,
    active: Boolean,
    showAuthorLabel: Boolean = true,
    workspaceDir: File? = null,
    onCopy: () -> Unit,
    onCopyCode: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val muted = colors.onSurfaceVariant
    if (message.role == "user") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(Modifier.fillMaxWidth(0.96f)) {
                Surface(
                    color = colors.surfaceVariant,
                    shape = natterShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier
                            .padding(horizontal = 15.dp, vertical = 12.dp)
                            .animateContentSize(animationSpec = spring(stiffness = 900f)),
                    ) {
                        SelectionContainer {
                            MarkdownMessage(message.text, onCopyCode)
                        }
                    }
                }
                if (message.text.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 2.dp, top = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy message", tint = muted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        return
    }

    val steps = remember(message.id, message.parts, active, workspaceDir?.path) {
        message.toActivitySteps(active, workspaceDir)
    }
    val toolCount = steps.count { it.kind == ActivityStepKind.TOOL }
    val activeToolName = message.parts.lastOrNull { it.isActiveTool() }?.name?.takeIf { active }
    val waitingLabel = activeToolName?.let { toolProgressLabel(it) } ?: "Thinking..."
    var thinkingStartedAt by remember(message.id) { mutableStateOf<Long?>(null) }
    var thinkingElapsedSeconds by remember(message.id) { mutableStateOf(0L) }

    LaunchedEffect(active) {
        if (active) {
            if (thinkingStartedAt == null) thinkingStartedAt = System.currentTimeMillis()
            val startedAt = thinkingStartedAt ?: System.currentTimeMillis()
            while (true) {
                thinkingElapsedSeconds = ((System.currentTimeMillis() - startedAt) / 1_000L).coerceAtLeast(0L)
                delay(1_000)
            }
        } else {
            thinkingStartedAt?.let { startedAt ->
                thinkingElapsedSeconds = ((System.currentTimeMillis() - startedAt) / 1_000L).coerceAtLeast(0L)
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(Modifier.fillMaxWidth()) {
            if (showAuthorLabel) {
                Text(
                    "NatterCode",
                    color = muted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 2.dp, bottom = 5.dp),
                )
            }
            if (active && steps.isEmpty()) {
                ActivityWaitingRow(label = waitingLabel)
            }
            if (steps.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (message.text.isNotBlank()) 10.dp else 0.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThinkingStatusIndicator(
                            status = if (active) MessageStatus.STREAMING else MessageStatus.COMPLETE,
                            thinking = active,
                        )
                        Spacer(Modifier.width(8.dp))
                        if (active) {
                            ActiveShimmerLabel(waitingLabel, Modifier.weight(1f))
                        } else {
                            Text(
                                formatCompletedActivityHeader(thinkingElapsedSeconds, toolCount),
                                modifier = Modifier.weight(1f),
                                color = muted,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    ActivityStepsColumn(
                        steps = steps,
                        modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 8.dp),
                    )
                }
            }
            if (message.text.isNotBlank()) {
                SelectionContainer {
                    MarkdownMessage(message.text, onCopyCode)
                }
            }
            if (message.error.isNotBlank()) {
                Text(
                    message.error,
                    color = colors.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (message.text.isBlank() && message.error.isBlank() && steps.isEmpty() && !active) {
                Text("…", style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            if (message.text.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 2.dp, top = 2.dp),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy message", tint = muted, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun CodeStreamingCard(
    text: String,
    activeToolName: String?,
    showAuthorLabel: Boolean = true,
    onCopyCode: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val muted = colors.onSurfaceVariant
    val label = when {
        activeToolName != null -> toolProgressLabel(activeToolName)
        text.isNotBlank() -> "Writing..."
        else -> "Thinking..."
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(Modifier.fillMaxWidth()) {
            if (showAuthorLabel) {
                Text(
                    "NatterCode",
                    color = muted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 2.dp, bottom = 5.dp),
                )
            }
            ActivityWaitingRow(label = label)
            if (text.isNotBlank()) {
                SelectionContainer {
                    MarkdownMessage(text, onCopyCode)
                }
            }
        }
    }
}

@Composable
internal fun PermissionCard(permission: OpencodePermission, onReply: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = natterShape(16.dp),
        color = colors.tertiary.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, colors.tertiary.copy(alpha = 0.35f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Permission requested: ${permission.action}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            if (permission.resources.isNotBlank()) {
                Text(
                    permission.resources,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = colors.onSurfaceVariant,
                )
            }
            if (permission.message.isNotBlank()) {
                Text(permission.message, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onReply("once") }) { Text("Allow once") }
                TextButton(onClick = { onReply("always") }) { Text("Always") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onReply("reject") }) { Text("Reject", color = colors.error) }
            }
        }
    }
}

@Composable
internal fun ErrorBanner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = natterShape(12.dp),
        color = colors.error.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, colors.error.copy(alpha = 0.28f)),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                message,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                color = colors.error,
                style = MaterialTheme.typography.labelSmall,
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Dismiss error", tint = colors.error, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
internal fun RuntimeGate(
    runtime: OpencodeRuntimeState,
    stoppedByUser: Boolean,
    onStart: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                runtime.phase == OpencodeRuntimePhase.STARTING -> {
                    CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                    Text("Launching the embedded NatterCode server…", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "First start extracts the bundled git runtime, which can take a few seconds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                runtime.phase == OpencodeRuntimePhase.ERROR -> {
                    Text("The runtime did not start", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Open Runtime info from the ⋮ menu for details and logs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Button(onClick = onRetry, shape = natterShape(14.dp)) { Text("Retry") }
                }
                stoppedByUser -> {
                    Text("Agent stopped", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Tap Resume to launch the on-device agent again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Button(onClick = onStart, shape = natterShape(14.dp)) { Text("Resume") }
                }
                else -> {
                    Text("Starting the on-device agent…", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "NatterCode runs natively inside Natter - no Linux, no Termux, no remote server.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CodeTopControls(
    modifier: Modifier = Modifier,
    onOpenDrawer: () -> Unit,
    sessionTitle: String,
    runtime: OpencodeRuntimeState,
    canCreateSession: Boolean,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onNewSession: () -> Unit,
    onProjects: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onAgentSettings: () -> Unit,
    onRuntimeInfo: () -> Unit,
    onRefresh: () -> Unit,
    onStopRuntime: () -> Unit,
    onStartRuntime: () -> Unit,
    onBackToChat: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Surface(
            modifier = Modifier.size(42.dp).clip(CircleShape).clickable(onClick = onOpenDrawer),
            shape = CircleShape,
            color = colors.surfaceVariant,
            border = BorderStroke(1.dp, colors.outline),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Menu, contentDescription = "Open sidebar", tint = colors.onSurfaceVariant, modifier = Modifier.size(21.dp))
            }
        }
        Box {
            Surface(
                modifier = Modifier.size(42.dp).clip(CircleShape).clickable { onMenuExpandedChange(true) },
                shape = CircleShape,
                color = colors.surfaceVariant,
                border = BorderStroke(1.dp, colors.outline),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Agent options", tint = colors.onSurfaceVariant, modifier = Modifier.size(21.dp))
                }
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { onMenuExpandedChange(false) },
                modifier = Modifier
                    .widthIn(min = 256.dp, max = 288.dp)
                    .clip(natterShape(22.dp))
                    .border(BorderStroke(1.dp, colors.outline), natterShape(22.dp)),
                shape = natterShape(24.dp),
                containerColor = colors.surface,
                tonalElevation = 2.dp,
            ) {
                Text(
                    sessionTitle.ifBlank { "NatterCode" },
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 7.dp),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                NatterMenuItem("New session", Icons.Default.Add, enabled = canCreateSession) {
                    onMenuExpandedChange(false)
                    onNewSession()
                }
                NatterMenuItem("Projects", Icons.Default.Folder) {
                    onMenuExpandedChange(false)
                    onProjects()
                }
                NatterMenuItem("Open workspace", Icons.Default.FolderOpen) {
                    onMenuExpandedChange(false)
                    onOpenWorkspace()
                }
                NatterMenuDivider()
                NatterMenuItem("Agent settings", Icons.Default.Tune) {
                    onMenuExpandedChange(false)
                    onAgentSettings()
                }
                NatterMenuItem("Runtime info", Icons.Default.Settings) {
                    onMenuExpandedChange(false)
                    onRuntimeInfo()
                }
                NatterMenuItem("Refresh", Icons.Default.Refresh) {
                    onMenuExpandedChange(false)
                    onRefresh()
                }
                NatterMenuDivider()
                when (runtime.phase) {
                    OpencodeRuntimePhase.RUNNING, OpencodeRuntimePhase.STARTING -> NatterMenuItem(
                        label = if (runtime.phase == OpencodeRuntimePhase.STARTING) "Cancel starting" else "Stop runtime",
                        icon = Icons.Default.Stop,
                        destructive = true,
                    ) {
                        onMenuExpandedChange(false)
                        onStopRuntime()
                    }
                    OpencodeRuntimePhase.ERROR, OpencodeRuntimePhase.STOPPED -> NatterMenuItem("Start runtime", Icons.Default.PlayArrow) {
                        onMenuExpandedChange(false)
                        onStartRuntime()
                    }
                }
                NatterMenuDivider()
                NatterMenuItem("Back to chat", Icons.AutoMirrored.Filled.ArrowBack) {
                    onMenuExpandedChange(false)
                    onBackToChat()
                }
            }
        }
    }
}

@Composable
internal fun SlashCommandSuggestions(
    commands: List<OpencodeCommand>,
    onPick: (OpencodeCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = natterShape(16.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outline),
        tonalElevation = 2.dp,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState())
                .padding(6.dp),
        ) {
            commands.forEach { command ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(natterShape(12.dp))
                        .clickable { onPick(command) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "/${command.name}",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        command.description.ifBlank { if (command.name == "new") "Start a new session" else "Run command" },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CodeComposer(
    value: String,
    onValueChange: (String) -> Unit,
    busy: Boolean,
    enabled: Boolean,
    modelLabel: String,
    modelAvailable: Boolean,
    agent: OpencodeAgent?,
    onOpenModelPicker: () -> Unit,
    onOpenAgentSettings: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val Ink = MaterialTheme.colorScheme.onPrimary
    val Panel = MaterialTheme.colorScheme.surface
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Outline = MaterialTheme.colorScheme.outline
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val composerShape = natterShape(28.dp)
    val hasDraft = value.isNotBlank()
    val canSend = !busy && enabled && modelAvailable && hasDraft
    val actionColor by animateColorAsState(
        targetValue = when {
            busy || canSend -> Mint
            else -> SoftPanel
        },
        animationSpec = tween(180),
        label = "composer action color",
    )
    val isPlan = agent?.id.equals("plan", true)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .animateContentSize(animationSpec = spring(dampingRatio = 0.86f, stiffness = 520f)),
        shape = composerShape,
        color = Panel,
        border = BorderStroke(1.dp, Outline),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .defaultMinSize(minHeight = 30.dp)
                    .semantics { contentDescription = "Message NatterCode" },
                enabled = enabled || busy,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(Mint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                maxLines = 5,
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                if (!enabled && !busy) "Connecting to the agent…" else "Message NatterCode…",
                                color = Muted,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = enabled) { onOpenAgentSettings() }
                        .semantics { contentDescription = "Agent settings. ${agentModeName(agent)} mode" },
                    shape = CircleShape,
                    color = SoftPanel,
                    border = BorderStroke(1.dp, Outline.copy(alpha = 0.55f)),
                ) {
                    Row(Modifier.fillMaxHeight().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (isPlan) Icons.Default.Tune else Icons.Default.Build,
                            contentDescription = null,
                            tint = if (isPlan) Mint else Muted,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(agentModeName(agent), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = enabled) { onOpenModelPicker() },
                    shape = CircleShape,
                    color = SoftPanel,
                    border = BorderStroke(1.dp, Outline.copy(alpha = 0.55f)),
                ) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            modelLabel,
                            modifier = Modifier.weight(1f),
                            color = if (modelAvailable) MaterialTheme.colorScheme.onSurface else Muted,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Default.ExpandMore, contentDescription = "Choose model", tint = Muted, modifier = Modifier.size(18.dp))
                    }
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = if (busy) "Stop agent" else "Send message" }
                        .clickable(enabled = busy || (enabled && hasDraft)) {
                            when {
                                busy -> onStop()
                                enabled && !modelAvailable -> onOpenModelPicker()
                                enabled && hasDraft -> onSend()
                            }
                        }
                        .padding(4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(actionColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedContent(targetState = busy, label = "composer action icon") { isBusy ->
                            if (isBusy) {
                                Icon(Icons.Default.Stop, contentDescription = null, tint = Ink, modifier = Modifier.size(19.dp))
                            } else {
                                Icon(
                                    Icons.AutoMirrored.Filled.Send,
                                    contentDescription = null,
                                    tint = if (canSend) Ink else Muted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CodeDrawer(
    sessions: List<OpencodeSession>,
    selectedId: String,
    activeProject: CodeProject?,
    onClose: () -> Unit,
    onNewSession: () -> Unit,
    onOpenSession: (OpencodeSession) -> Unit,
    onProjects: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onModels: () -> Unit,
    onRuntime: () -> Unit,
    onBackToChat: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val visibleSessions = remember(sessions, searchQuery) {
        if (searchQuery.isBlank()) sessions
        else sessions.filter {
            it.title.contains(searchQuery.trim(), ignoreCase = true) ||
                it.model.contains(searchQuery.trim(), ignoreCase = true) ||
                it.agent.contains(searchQuery.trim(), ignoreCase = true)
        }
    }
    val selectedContainer = colors.primary.copy(alpha = 0.11f)
    val selectedBorder = colors.primary.copy(alpha = 0.24f)
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("NatterLM", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.35).sp)
                Text("Code agent", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close sidebar", tint = colors.onSurfaceVariant)
            }
        }
        Button(
            onClick = onNewSession,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = natterShape(16.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(10.dp))
            Text("New session", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
        }
        NavigationDrawerItem(
            label = { Text("Projects", style = MaterialTheme.typography.bodyMedium) },
            selected = false,
            onClick = onProjects,
            icon = { Icon(Icons.Default.Folder, contentDescription = null) },
            shape = natterShape(16.dp),
            colors = NavigationDrawerItemDefaults.colors(
                unselectedContainerColor = Color.Transparent,
                unselectedTextColor = colors.onSurfaceVariant,
                unselectedIconColor = colors.onSurfaceVariant,
            ),
        )
        NavigationDrawerItem(
            label = { Text("Back to chat", style = MaterialTheme.typography.bodyMedium) },
            selected = false,
            onClick = onBackToChat,
            icon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
            shape = natterShape(16.dp),
            colors = NavigationDrawerItemDefaults.colors(
                unselectedContainerColor = Color.Transparent,
                unselectedTextColor = colors.onSurfaceVariant,
                unselectedIconColor = colors.onSurfaceVariant,
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 6.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Sessions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("${visibleSessions.size}", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
        Surface(
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = natterShape(14.dp),
            color = colors.surfaceVariant.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.72f)),
        ) {
            Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(9.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (searchQuery.isBlank()) {
                        Text("Search sessions", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                        cursorBrush = SolidColor(colors.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (searchQuery.isNotBlank()) {
                    IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Clear session search", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        if (sessions.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                shape = natterShape(16.dp),
                color = colors.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.45f)),
            ) {
                Text("Saved sessions will appear here.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(14.dp))
            }
            Spacer(Modifier.weight(1f))
        } else if (visibleSessions.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 18.dp)) {
                Text("No matching sessions", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text("Try another title or model name.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                items(visibleSessions, key = { it.id }) { session ->
                    val selected = session.id == selectedId
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = natterShape(13.dp),
                        color = if (selected) selectedContainer else Color.Transparent,
                        border = BorderStroke(1.dp, if (selected) selectedBorder else Color.Transparent),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(natterShape(13.dp))
                                .clickable { onOpenSession(session) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            Text(
                                session.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                            Text(
                                session.model.ifBlank { "No model selected" },
                                maxLines = 1,
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = colors.outline.copy(alpha = 0.55f), modifier = Modifier.padding(top = 7.dp, bottom = 10.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = natterShape(15.dp),
            color = colors.surfaceVariant.copy(alpha = 0.66f),
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.72f)),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).clip(natterShape(12.dp)).clickable(onClick = onProjects).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(activeProject?.name ?: "Local workspace", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                        Text(
                            if (activeProject == null || activeProject.isLocal) "On-device workspace · tap to switch" else "Synced with Documents · tap to switch",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                TextButton(
                    onClick = onOpenWorkspace,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Open", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavigationDrawerItem(
                label = { Text("Models", style = MaterialTheme.typography.labelMedium) },
                selected = false,
                onClick = onModels,
                icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                modifier = Modifier.weight(1f),
                shape = natterShape(15.dp),
                colors = NavigationDrawerItemDefaults.colors(
                    unselectedContainerColor = Color.Transparent,
                    unselectedTextColor = colors.onSurfaceVariant,
                    unselectedIconColor = colors.onSurfaceVariant,
                ),
            )
            NavigationDrawerItem(
                label = { Text("Runtime", style = MaterialTheme.typography.labelMedium) },
                selected = false,
                onClick = onRuntime,
                icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                modifier = Modifier.weight(1f),
                shape = natterShape(15.dp),
                colors = NavigationDrawerItemDefaults.colors(
                    unselectedContainerColor = Color.Transparent,
                    unselectedTextColor = colors.onSurfaceVariant,
                    unselectedIconColor = colors.onSurfaceVariant,
                ),
            )
        }
    }
}

@Composable
internal fun RuntimeStatusCard(
    runtime: OpencodeRuntimeState,
    infoLine: String,
    showLog: Boolean,
    logText: String,
    onToggleLog: () -> Unit,
    onRefreshLog: () -> Unit,
    onRefreshInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val statusColor = when (runtime.phase) {
        OpencodeRuntimePhase.RUNNING -> colors.primary
        OpencodeRuntimePhase.STARTING -> colors.tertiary
        OpencodeRuntimePhase.ERROR -> colors.error
        OpencodeRuntimePhase.STOPPED -> colors.onSurfaceVariant
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = natterShape(14.dp),
        color = colors.surfaceVariant.copy(alpha = 0.6f),
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.75f)),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(statusColor, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(
                    runtimeStatusLabel(runtime),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
                if (runtime.phase == OpencodeRuntimePhase.RUNNING) {
                    IconButton(onClick = onRefreshInfo, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh runtime info", tint = colors.onSurfaceVariant, modifier = Modifier.size(17.dp))
                    }
                }
            }
            if (runtime.phase == OpencodeRuntimePhase.RUNNING) {
                val details = listOfNotNull(runtime.baseUrl, infoLine.takeIf { it.isNotBlank() }).joinToString(" · ")
                Text(
                    details,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                    color = colors.onSurfaceVariant,
                )
            }
            if (runtime.error.isNotBlank()) {
                Text(
                    runtime.error,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                    color = colors.error,
                    maxLines = if (showLog) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onToggleLog) {
                    Icon(if (showLog) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (showLog) "Hide log" else "Show log", style = MaterialTheme.typography.labelMedium)
                }
                if (showLog) {
                    TextButton(onClick = onRefreshLog) {
                        Text("Reload log", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (showLog) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = natterShape(10.dp),
                    color = colors.background.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.6f)),
                ) {
                    Text(
                        logText.ifBlank { "No log output yet." },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 190.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuntimeSheet(
    runtime: OpencodeRuntimeState,
    infoLine: String,
    showLog: Boolean,
    logText: String,
    stoppedByUser: Boolean,
    onDismiss: () -> Unit,
    onToggleLog: () -> Unit,
    onRefreshLog: () -> Unit,
    onRefreshInfo: () -> Unit,
    onStop: () -> Unit,
    onStart: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(top = 12.dp, bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Runtime", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(runtimeStatusLabel(runtime), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close runtime info") }
            }
            Spacer(Modifier.height(10.dp))
            RuntimeStatusCard(
                runtime = runtime,
                infoLine = infoLine,
                showLog = showLog,
                logText = logText,
                onToggleLog = onToggleLog,
                onRefreshLog = onRefreshLog,
                onRefreshInfo = onRefreshInfo,
            )
            Spacer(Modifier.height(12.dp))
            when (runtime.phase) {
                OpencodeRuntimePhase.RUNNING, OpencodeRuntimePhase.STARTING -> OutlinedButton(
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth(),
                    shape = natterShape(14.dp),
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (runtime.phase == OpencodeRuntimePhase.STARTING) "Cancel starting" else "Stop runtime")
                }
                OpencodeRuntimePhase.ERROR -> Button(
                    onClick = onStart,
                    modifier = Modifier.fillMaxWidth(),
                    shape = natterShape(14.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Retry runtime")
                }
                OpencodeRuntimePhase.STOPPED -> if (stoppedByUser) {
                    Button(
                        onClick = onStart,
                        modifier = Modifier.fillMaxWidth(),
                        shape = natterShape(14.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Resume runtime")
                    }
                } else {
                    Text(
                        "The agent starts automatically when NatterCode is open.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSettingsSheet(
    modes: List<OpencodeAgent>,
    selectedAgent: String,
    commands: List<OpencodeCommand>,
    onSelectMode: (String) -> Unit,
    onInsertCommand: (OpencodeCommand) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(top = 12.dp, bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Agent settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("Choose a mode or pick a slash command", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close agent settings") }
            }
            Spacer(Modifier.height(10.dp))
            Text("MODE", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            modes.forEach { agent: OpencodeAgent ->
                val selected = agent.id == selectedAgent
                val isPlan = agent.id.equals("plan", true)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(natterShape(16.dp))
                        .clickable { onSelectMode(agent.id) },
                    shape = natterShape(16.dp),
                    color = if (selected) colors.primary.copy(alpha = 0.12f) else Color.Transparent,
                    border = BorderStroke(
                        1.dp,
                        if (selected) colors.primary.copy(alpha = 0.32f) else colors.outline.copy(alpha = 0.55f),
                    ),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (isPlan) Icons.Default.Tune else Icons.Default.Build,
                            contentDescription = null,
                            tint = if (selected) colors.primary else colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                agentModeName(agent),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                            Text(
                                agent.description.ifBlank {
                                    if (isPlan) "Plan changes before editing files" else "Make changes and run commands"
                                },
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (selected) {
                            Icon(Icons.Default.Check, contentDescription = "Selected", tint = colors.primary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.outline.copy(alpha = 0.65f), modifier = Modifier.padding(top = 12.dp, bottom = 10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SLASH COMMANDS", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text("Tap to insert", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
            Text(
                "Type / in the message box to see these commands.",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            if (commands.isEmpty()) {
                Text("No slash commands are available.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            commands.forEach { command ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(natterShape(14.dp))
                        .clickable { onInsertCommand(command) },
                    shape = natterShape(14.dp),
                    color = colors.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "/${command.name}",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            command.description.ifBlank { if (command.name == "new") "Start a new session" else "Run command" },
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CodeModelPickerSheet(
    models: List<String>,
    selectedModel: String,
    refreshing: Boolean,
    canRefresh: Boolean,
    onRefresh: () -> Unit,
    onSelect: (String) -> Unit,
    apiProviders: List<ApiProviderProfile>,
    activeProviderId: String,
    connected: Boolean,
    providerError: String?,
    providersEnabled: Boolean,
    onSelectProvider: (String) -> Unit,
    onAddProvider: () -> Unit,
    onDeleteProvider: (ApiProviderProfile) -> Unit,
    thinkingControls: ThinkingControls,
    thinkingControlsLoading: Boolean,
    thinkingEffort: String?,
    onThinkingEffortChange: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var pendingDeletion by remember { mutableStateOf<ApiProviderProfile?>(null) }
    var thinkingMenuExpanded by remember(activeProviderId, selectedModel) { mutableStateOf(false) }
    var modelQuery by rememberSaveable(activeProviderId) { mutableStateOf("") }
    val filteredModels = remember(models, modelQuery) {
        val query = modelQuery.trim()
        if (query.isEmpty()) models else models.filter { it.contains(query, ignoreCase = true) }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(top = 12.dp, bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Choose a model", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Choose a model, or switch source below",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close model picker") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "MODELS",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        when (activeProviderId) {
                            "opencode" -> "From NatterCode free models"
                            "" -> "From your laptop"
                            else -> "From the selected provider"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                IconButton(onClick = onRefresh, enabled = canRefresh) {
                    if (refreshing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Refresh, contentDescription = "Refresh models")
                }
            }
            if (providerError != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    shape = natterShape(12.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.09f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.24f)),
                ) {
                    Text(
                        providerError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
            )
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "THINKING EFFORT",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Use the selected model's supported controls",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (thinkingControlsLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                Spacer(Modifier.height(7.dp))
                if (thinkingControls.supported) {
                    Box {
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable { thinkingMenuExpanded = true },
                            shape = natterShape(13.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.58f)),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    thinkingEffort?.let { selected -> thinkingControls.options.firstOrNull { it.value == selected }?.label }
                                        ?: thinkingControls.defaultLabel,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Icon(
                                    Icons.Default.ExpandMore,
                                    contentDescription = "Choose thinking effort",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        DropdownMenu(expanded = thinkingMenuExpanded, onDismissRequest = { thinkingMenuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text(thinkingControls.defaultLabel) },
                                onClick = { onThinkingEffortChange(null); thinkingMenuExpanded = false },
                                trailingIcon = if (thinkingEffort == null) ({ Icon(Icons.Default.Check, contentDescription = "Selected") }) else null,
                            )
                            thinkingControls.options.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = { onThinkingEffortChange(option.value); thinkingMenuExpanded = false },
                                    trailingIcon = if (thinkingEffort == option.value) ({ Icon(Icons.Default.Check, contentDescription = "Selected") }) else null,
                                )
                            }
                        }
                    }
                    Text(
                        if (activeProviderId.isBlank()) {
                            "Choices come from Ollama's model metadata. The model default is used unless you choose a level."
                        } else {
                            "The chosen level is sent as reasoning_effort. Provider and model support can vary; Default omits this field."
                        },
                        modifier = Modifier.padding(top = 6.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                } else {
                    Text(
                        when {
                            selectedModel.isBlank() -> "Choose a model to check its thinking controls."
                            thinkingControlsLoading -> "Checking support for this model…"
                            !connected -> "Connect to this provider to check the model's thinking controls."
                            activeProviderId.isBlank() -> "This model does not advertise a thinking-effort control. It may still think automatically."
                            else -> "This provider has reasoning_effort disabled. Enable it when adding the provider if its API supports the field."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    )
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                modifier = Modifier.padding(top = 10.dp, bottom = 7.dp),
            )
            if (models.isEmpty()) {
                Text(
                    when {
                        refreshing -> "Reloading models from your providers…"
                        activeProviderId == "opencode" -> "NatterCode free models are not available yet. Tap refresh to try again."
                        activeProviderId.isBlank() -> "Connect to Ollama, or add an API provider below to load its models."
                        else -> "No models were found for this provider. Tap refresh to try again."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                )
            } else {
                OutlinedTextField(
                    value = modelQuery,
                    onValueChange = { modelQuery = it.take(120) },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    label = { Text("Search models") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (modelQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { modelQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear model search")
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = natterShape(14.dp),
                )
            }
            if (models.isNotEmpty() && filteredModels.isEmpty() && modelQuery.isNotBlank()) {
                Text(
                    "No models match “${modelQuery.trim()}”.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 250.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                items(filteredModels, key = { it }) { item ->
                    val selected = item == selectedModel
                    Surface(
                        modifier = Modifier.fillMaxWidth().clip(natterShape(16.dp)).clickable { onSelect(item) },
                        shape = natterShape(16.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.32f) else Color.Transparent,
                        ),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                item,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (selected) Icon(
                                Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
            )
            Text(
                "SOURCES",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            CodeProviderChoiceRow(
                name = "NatterCode free models",
                details = "Runs on-device · no model host needed",
                selected = activeProviderId == "opencode",
                enabled = providersEnabled,
                onClick = { onSelectProvider("opencode") },
            )
            CodeProviderChoiceRow(
                name = "Ollama on laptop",
                details = "Local network · no internet needed",
                selected = activeProviderId.isBlank(),
                enabled = providersEnabled,
                onClick = { onSelectProvider("") },
            )
            apiProviders.forEach { provider ->
                CodeProviderChoiceRow(
                    name = provider.name,
                    details = provider.endpoint,
                    selected = provider.id == activeProviderId,
                    enabled = providersEnabled,
                    onClick = { onSelectProvider(provider.id) },
                    onDelete = { pendingDeletion = provider },
                )
            }
            TextButton(onClick = onAddProvider, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(7.dp))
                Text("Add API provider")
            }
        }
    }
    pendingDeletion?.let { provider ->
        AlertDialog(
            onDismissRequest = { pendingDeletion = null },
            title = { Text("Remove ${provider.name}?") },
            text = { Text("This removes the saved endpoint and encrypted API key from this phone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteProvider(provider)
                        pendingDeletion = null
                    },
                ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDeletion = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CodeProviderChoiceRow(
    name: String,
    details: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        shape = natterShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else Color.Transparent,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f).clickable(enabled = enabled, onClick = onClick)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        details,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (selected) Icon(
                    Icons.Default.Check,
                    contentDescription = "Active provider",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp).size(18.dp),
                )
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete, enabled = enabled, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Remove $name",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CodeApiProviderSheet(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (name: String, endpoint: String, apiKey: String, supportsReasoningEffort: Boolean) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var endpoint by rememberSaveable { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var supportsReasoningEffort by rememberSaveable { mutableStateOf(false) }
    val canSave = name.isNotBlank() && endpoint.isNotBlank()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 26.dp),
        ) {
            Text("Add API provider", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "Connect a service that supports the OpenAI-compatible /v1/models and /v1/chat/completions APIs.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 5.dp, bottom = 14.dp),
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Provider name") },
                placeholder = { Text("OpenAI, OpenRouter, LM Studio…") },
                singleLine = true,
                shape = natterShape(14.dp),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it.take(400) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API base URL") },
                placeholder = { Text("https://api.openai.com/v1") },
                supportingText = { Text("Use the base URL, without /models or /chat/completions") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                shape = natterShape(14.dp),
            )
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it.take(500) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API key (optional for local servers)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                shape = natterShape(14.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = supportsReasoningEffort,
                    onCheckedChange = { supportsReasoningEffort = it },
                )
                Column(Modifier.weight(1f)) {
                    Text("Provider accepts reasoning_effort", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "Enable only if this API supports the OpenAI field. Default omits it.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                shape = natterShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
            ) {
                Text(
                    "Messages and attached files are sent to this provider when you use it. Use a provider you trust. API keys stay on this phone (encrypted with Android Keystore) and are never synced to your laptop — use a separate phone key so this phone's usage doesn't share your laptop's quota.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
            if (errorMessage != null) {
                Text(
                    errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            Button(
                onClick = { onSave(name, endpoint, apiKey, supportsReasoningEffort) },
                enabled = canSave,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(50.dp),
                shape = natterShape(16.dp),
            ) {
                Text("Save and load models")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CodeProjectsSheet(
    treeUri: Uri?,
    treeName: String,
    projects: List<CodeProject>,
    activeProject: CodeProject?,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onChooseFolder: () -> Unit,
    onNewProject: () -> Unit,
    onSwitchProject: (CodeProject) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(top = 12.dp, bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Projects", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("Pick a folder in Documents/NatterLM", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close projects") }
            }
            Text(
                "NatterCode keeps each project on-device and syncs changes back to Documents.",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
            )
            if (treeUri == null) {
                Button(
                    onClick = onChooseFolder,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    shape = natterShape(14.dp),
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Choose Documents/NatterLM folder")
                }
                Text(
                    "Android requires a one-time folder grant so Natter can read and write your Documents without broad storage access.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Documents folder", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        Text(
                            treeName.ifBlank { "Selected folder" },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = onChooseFolder, enabled = enabled) { Text("Change") }
                }
                OutlinedButton(
                    onClick = onNewProject,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    enabled = enabled,
                    shape = natterShape(14.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New project")
                }
            }
            Spacer(Modifier.height(8.dp))
            projects.forEach { project ->
                val selected = project.slug == activeProject?.slug
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(natterShape(12.dp))
                        .clickable(enabled = enabled) { onSwitchProject(project) }
                        .padding(horizontal = 2.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = { onSwitchProject(project) },
                        enabled = enabled,
                    )
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(
                            project.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (project.isLocal) "On-device workspace" else "Documents/${treeName.ifBlank { "NatterLM" }}/${project.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (treeUri != null && projects.none { !it.isLocal }) {
                Text(
                    "No project folders yet. Tap New project to create one inside ${treeName.ifBlank { "the selected folder" }}.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Text(
                "Generated folders such as .git, node_modules and build stay on-device and are not synced.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CodeWorkspaceSheet(
    project: CodeProject?,
    onDismiss: () -> Unit,
    onOpenFile: (File) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val files = remember(project?.slug) {
        project?.let { NatterProjects.workspaceFiles(it) }.orEmpty()
    }
    val root = project?.directory ?: File("/")
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(top = 12.dp, bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Workspace", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${project?.name ?: "Local workspace"} · ${files.size} file${if (files.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close workspace") }
            }
            Spacer(Modifier.height(8.dp))
            if (files.isEmpty()) {
                Text(
                    "No files here yet. Ask NatterCode to create or edit a file, then open it from here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                files.forEach { file ->
                    val relative = remember(file.absolutePath, root.absolutePath) { NatterProjects.relativePath(root, file) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(natterShape(12.dp))
                            .clickable { onOpenFile(file) }
                            .padding(horizontal = 6.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (relative != file.name) {
                                Text(
                                    relative,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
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
