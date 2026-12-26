package dev.natter.mobile.opencode

import android.net.Uri
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.natter.mobile.plainError
import dev.natter.mobile.ComposerField
import dev.natter.mobile.ActivityStepKind
import dev.natter.mobile.ActivityStepStatus
import dev.natter.mobile.ActivityWaitingRow
import dev.natter.mobile.ChatActivityStep
import dev.natter.mobile.MarkdownMessage
import dev.natter.mobile.NatterPanel
import dev.natter.mobile.PanelButton
import dev.natter.mobile.PanelButtonKind
import dev.natter.mobile.PanelButtonPair
import dev.natter.mobile.PanelGroup
import dev.natter.mobile.PanelLabel
import dev.natter.mobile.PanelNote
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import dev.natter.mobile.PanelChoices
import dev.natter.mobile.ContextUsage
import dev.natter.mobile.FloatingModelSettingsButton
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Storage
import dev.natter.mobile.PanelRow
import dev.natter.mobile.NatterHero
import dev.natter.mobile.NatterMark
import dev.natter.mobile.StatusDot
import dev.natter.mobile.TopCircleButton
import dev.natter.mobile.ReplyActivity
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Terminal
import dev.natter.mobile.ReplyPartVisibility
import dev.natter.mobile.rememberReplyReveal
import dev.natter.mobile.NatterMenu
import dev.natter.mobile.NatterMenuDivider
import dev.natter.mobile.NatterMenuItem
import dev.natter.mobile.formatCompletedActivityHeader
import dev.natter.mobile.toolLook
import dev.natter.mobile.natterShape
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File

internal val OpencodeModel.key: String get() = "$providerID|$id"

internal fun OpencodeModel.isNatterUsable(): Boolean =
    providerID == "ollama" || providerID.startsWith("natter-")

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
        n.contains("web") && n.contains("search") -> "web_search"
        n.contains("glob") || n.contains("list") || n.contains(" ls") || n == "ls" -> "list"
        n.contains("grep") || n.contains("search") || n.contains("find") -> "search"
        n.contains("fetch") || n.contains("web") -> "web"
        n.contains("todo") -> "tasks"
        n.contains("task") || n.contains("agent") -> "agent"
        else -> name.ifBlank { "tool" }
    }
}

internal fun toolProgressLabel(name: String): String = toolLook(toolDisplayTitle(name)).running

private fun isToolRunning(status: String): Boolean {
    if (status.isBlank()) return true
    return status !in setOf("completed", "error", "failed", "success", "cancelled", "canceled")
}

internal fun OpencodeMessagePart.isActiveTool(): Boolean = type == "tool" && isToolRunning(status)

internal fun toolInputSummary(raw: String): String {
    if (raw.isBlank()) return ""
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return raw.replace('\n', ' ').take(180)
    val keys = listOf("command", "filePath", "file_path", "path", "pattern", "query", "url", "description", "prompt", "name")
    val value = keys.firstNotNullOfOrNull { key ->
        obj.optString(key).takeIf { it.isNotBlank() }
    } ?: obj.optJSONArray("questions")?.optJSONObject(0)?.optString("question") ?: obj.toString()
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
    writing: Boolean = false,
    workspaceDir: File? = null,
    onCopy: () -> Unit,
    onCopyCode: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val muted = colors.onSurfaceVariant
    if (message.role == "note") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f), color = colors.outline)
            Text(message.text, style = MaterialTheme.typography.labelMedium, color = muted)
            HorizontalDivider(Modifier.weight(1f), color = colors.outline)
        }
        return
    }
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
    val reveal = rememberReplyReveal(message.id, message.text, active)
    val replySettled = !active && reveal.visible == message.text
    val waitingLabel = when {
        activeToolName != null -> toolProgressLabel(activeToolName)
        writing -> "Writing"
        else -> "Thinking"
    }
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
            ReplyPartVisibility(active || steps.isNotEmpty()) {
                ReplyActivity(
                    id = message.id,
                    label = if (active) waitingLabel else formatCompletedActivityHeader(thinkingElapsedSeconds, toolCount),
                    live = active,
                    steps = steps,
                    startOpen = true,
                )
            }
            if (message.text.isNotBlank()) {
                SelectionContainer {
                    MarkdownMessage(message.text, onCopyCode, reveal)
                }
            }
            if (message.error.isNotBlank()) {
                Text(
                    plainError(message.error),
                    color = colors.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (message.text.isBlank() && message.error.isBlank() && steps.isEmpty() && !active) {
                Text("…", style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            ReplyPartVisibility(message.text.isNotBlank() && replySettled) {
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

/** For a session saved with one of OpenCode's free models, which the app no longer offers. */
@Composable
internal fun FreeModelRow(current: String?, onChoose: () -> Unit) {
    PanelGroup {
        PanelRow(
            "This session's free model is no longer available",
            subtitle = if (current == null) "Choose a model to go on" else "Your next message uses $current",
            trailing = { TextButton(onClick = onChoose) { Text(if (current == null) "Choose" else "Change") } },
        )
    }
}

/** Shown while an undo can still be taken back. */
@Composable
internal fun UndoneRow(onRedo: () -> Unit) {
    PanelGroup {
        PanelRow("Later messages are undone", subtitle = "Send a message to go on from here", trailing = { TextButton(onClick = onRedo) { Text("Bring back") } })
    }
}

@Composable
internal fun PermissionCard(permission: OpencodePermission, onReply: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Allow this? ${permission.action}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        if (permission.message.isNotBlank()) Text(permission.message, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        if (permission.resources.isNotBlank()) {
            SelectionContainer {
                Text(
                    permission.resources,
                    Modifier.fillMaxWidth().clip(natterShape(12.dp)).background(colors.background).padding(horizontal = 14.dp, vertical = 11.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = colors.onSurface,
                )
            }
        }
        PanelButton("Allow once", { onReply("once") })
        PanelButtonPair(
            { PanelButton("Always allow", { onReply("always") }, it, PanelButtonKind.QUIET) },
            { PanelButton("Reject", { onReply("reject") }, it, PanelButtonKind.QUIET) },
        )
    }
}

@Composable
internal fun ErrorBanner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = natterShape(12.dp),
        // Solid, because messages scroll behind it.
        color = colors.error.copy(alpha = 0.10f).compositeOver(colors.background),
        border = BorderStroke(1.dp, colors.error.copy(alpha = 0.28f)),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                plainError(message),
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
internal fun RuntimeGate(runtime: OpencodeRuntimeState, stoppedByUser: Boolean, onStart: () -> Unit, onShowLog: () -> Unit, logo: Modifier = Modifier) {
    val failed = runtime.phase == OpencodeRuntimePhase.ERROR
    val waiting = !failed && !(stoppedByUser && runtime.phase == OpencodeRuntimePhase.STOPPED)
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        NatterHero(
            when {
                failed -> "NatterCode didn't start"
                waiting -> "Starting NatterCode"
                else -> "NatterCode is stopped"
            },
            subtitle = when {
                failed -> "Try again. If it keeps failing, the log shows why."
                waiting -> "The first start takes a little longer."
                else -> "Your sessions and files are safe."
            },
            mark = { NatterMark(84.dp, logo) },
        ) {
            Spacer(Modifier.height(6.dp))
            when {
                waiting -> LinearProgressIndicator(
                    Modifier.width(140.dp).height(4.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    gapSize = 0.dp,
                )
                failed -> Box(Modifier.widthIn(max = 300.dp)) {
                    PanelButtonPair(
                        { PanelButton("Show log", onShowLog, it, PanelButtonKind.QUIET) },
                        { PanelButton("Try again", onStart, it) },
                    )
                }
                else -> PanelButton("Start again", onStart, Modifier.width(200.dp))
            }
        }
    }
}

@Composable
internal fun CodeTopControls(
    modifier: Modifier = Modifier,
    onOpenDrawer: () -> Unit,
    runtime: OpencodeRuntimeState,
    canCreateSession: Boolean,
    usage: ContextUsage?,
    onContext: () -> Unit,
    onTools: () -> Unit,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onNewSession: () -> Unit,
    onFiles: () -> Unit,
    onAgent: () -> Unit,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
    onStopRuntime: () -> Unit,
    onStartRuntime: () -> Unit,
) {
    fun pick(action: () -> Unit): () -> Unit = { onMenuExpandedChange(false); action() }
    Row(
        modifier = modifier.fillMaxWidth()
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(MaterialTheme.colorScheme.background, Color.Transparent)))
            .height(56.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        TopCircleButton(Icons.Default.Menu, "Open menu", onOpenDrawer)
        Spacer(Modifier.weight(1f))
        FloatingModelSettingsButton(usage, onContext)
        Spacer(Modifier.width(10.dp))
        Box {
            TopCircleButton(Icons.Default.MoreVert, "NatterCode options") { onMenuExpandedChange(true) }
            NatterMenu(menuExpanded, { onMenuExpandedChange(false) }) {
                NatterMenuItem("New session", Icons.Default.Add, enabled = canCreateSession, onClick = pick(onNewSession))
                NatterMenuDivider()
                NatterMenuItem("Tools", Icons.Default.Handyman, onClick = pick(onTools))
                NatterMenuItem("Files", Icons.Default.Description, onClick = pick(onFiles))
                NatterMenuItem("Agent", Icons.Default.Code, onClick = pick(onAgent))
                NatterMenuItem("Settings", Icons.Default.Settings, onClick = pick(onSettings))
                NatterMenuDivider()
                NatterMenuItem("Refresh", Icons.Default.Refresh, onClick = pick(onRefresh))
                if (runtime.phase == OpencodeRuntimePhase.RUNNING || runtime.phase == OpencodeRuntimePhase.STARTING) {
                    NatterMenuItem("Stop runtime", Icons.Default.Stop, onClick = pick(onStopRuntime))
                } else {
                    NatterMenuItem("Start runtime", Icons.Default.PlayArrow, onClick = pick(onStartRuntime))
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
                        command.description.ifBlank { "Run command" },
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
    focus: FocusRequester,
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
    val Ink = MaterialTheme.colorScheme.surface
    val Panel = MaterialTheme.colorScheme.surface
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Outline = MaterialTheme.colorScheme.outline
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val composerShape = natterShape(28.dp)
    val hasDraft = value.isNotBlank()
    val focusManager = LocalFocusManager.current
    val canSend = !busy && enabled && modelAvailable && hasDraft
    val actionColor by animateColorAsState(
        targetValue = when {
            busy || canSend -> MaterialTheme.colorScheme.onSurface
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
            ComposerField(
                value, onValueChange,
                label = "Message NatterCode",
                hint = if (!enabled && !busy) "Connecting to the agent…" else "Message NatterCode",
                focus = focus,
                enabled = enabled || busy,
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
                                enabled && hasDraft -> {
                                    // Closes the keyboard, so the reply has the whole screen.
                                    focusManager.clearFocus()
                                    onSend()
                                }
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
internal fun RuntimePanel(
    runtime: OpencodeRuntimeState,
    infoLine: String,
    showLog: Boolean,
    logText: String,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
    onToggleLog: () -> Unit,
    onRefreshLog: () -> Unit,
    onStop: () -> Unit,
    onStart: () -> Unit,
) {
    val running = runtime.phase == OpencodeRuntimePhase.RUNNING || runtime.phase == OpencodeRuntimePhase.STARTING
    NatterPanel(
        "Runtime", onDismiss, onCloseAll = onCloseAll,
        footer = {
            if (running) PanelButton(if (runtime.phase == OpencodeRuntimePhase.STARTING) "Cancel" else "Stop runtime", onStop, kind = PanelButtonKind.QUIET)
            else PanelButton("Start again", onStart)
        },
    ) {
        PanelGroup {
            PanelRow(
                runtimeStatusLabel(runtime),
                subtitle = listOf(runtime.baseUrl.orEmpty(), infoLine).filter { running && it.isNotBlank() }.joinToString(" · "),
                trailing = { StatusDot(runtime.phase == OpencodeRuntimePhase.RUNNING, 10.dp) },
            )
            PanelRow(
                if (showLog) "Hide log" else "Show log",
                trailing = {
                    Icon(if (showLog) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                },
                onClick = onToggleLog,
            )
            if (showLog) PanelRow("Reload log", icon = Icons.Default.Refresh, onClick = onRefreshLog)
        }
        if (runtime.error.isNotBlank()) PanelNote(runtime.error, error = true)
        if (showLog) {
            SelectionContainer {
                Text(
                    logText.ifBlank { "Nothing in the log yet." },
                    Modifier.fillMaxWidth().clip(natterShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        PanelNote("It starts when you open NatterCode.")
    }
}

@Composable
internal fun CodeSettingsPanel(
    model: String,
    agent: String,
    project: String,
    runtime: OpencodeRuntimeState,
    ready: Boolean,
    busy: Boolean,
    onModels: () -> Unit,
    onAgent: () -> Unit,
    onProjects: () -> Unit,
    onFiles: () -> Unit,
    onRuntime: () -> Unit,
    onAddOns: () -> Unit,
    onStorage: () -> Unit,
    onContext: () -> Unit,
    onDismiss: () -> Unit,
) {
    NatterPanel("NatterCode settings", onDismiss) {
        PanelGroup {
            PanelRow("Models", subtitle = model, icon = Icons.Default.Memory, enabled = ready, opensPanel = true, onClick = onModels)
            PanelRow("Agent", subtitle = "$agent mode", icon = Icons.Default.Code, enabled = ready, opensPanel = true, onClick = onAgent)
            PanelRow("Context", subtitle = "How much the model still remembers", icon = Icons.Default.DataUsage, enabled = ready, opensPanel = true, onClick = onContext)
            PanelRow("Plugins and skills", subtitle = "Add abilities, MCP servers included", icon = Icons.Default.Extension, enabled = ready, opensPanel = true, onClick = onAddOns)
        }
        PanelGroup {
            PanelRow("Project", subtitle = project, icon = Icons.Default.Folder, enabled = !busy, opensPanel = true, onClick = onProjects)
            PanelRow("Files", subtitle = "Files in this project", icon = Icons.Default.Description, opensPanel = true, onClick = onFiles)
        }
        PanelGroup {
            PanelRow("Storage", subtitle = "See and free space", icon = Icons.Default.Storage, opensPanel = true, onClick = onStorage)
            PanelRow("Runtime", subtitle = runtimeStatusLabel(runtime), icon = Icons.Default.Terminal, opensPanel = true, onClick = onRuntime)
        }
    }
}

@Composable
internal fun AgentPanel(
    modes: List<OpencodeAgent>,
    selectedAgent: String,
    commands: List<OpencodeCommand>,
    thinkingLevels: List<String>,
    thinkingLevel: String,
    onThinkingLevel: (String) -> Unit,
    onSelectMode: (String) -> Unit,
    onInsertCommand: (OpencodeCommand) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    NatterPanel("Agent", onDismiss, onCloseAll = onCloseAll) {
        PanelLabel("Mode")
        PanelGroup {
            modes.forEach { agent ->
                PanelRow(
                    agentModeName(agent),
                    subtitle = when (agent.id.lowercase()) {
                        "plan" -> "Plans first, changes nothing"
                        "build" -> "Edits files and runs commands"
                        else -> agent.description
                    },
                    chosen = agent.id == selectedAgent,
                    onClick = { onSelectMode(agent.id) },
                )
            }
        }
        PanelLabel("Thinking")
        if (thinkingLevels.isEmpty()) PanelNote("This model has no thinking levels to choose from.")
        else PanelChoices(listOf("" to "Auto") + thinkingLevels.map { it to it.replaceFirstChar(Char::uppercase) }, thinkingLevel.takeIf { it in thinkingLevels }.orEmpty(), onSelect = onThinkingLevel)
        if (commands.isNotEmpty()) {
            PanelLabel("Commands")
            PanelGroup {
                commands.forEach { command ->
                    PanelRow(
                        "/${command.name}",
                        subtitle = command.description,
                        fontFamily = FontFamily.Monospace,
                        trailing = { Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) },
                        onClick = { onInsertCommand(command) },
                    )
                }
            }
            PanelNote("You can also type / in the message box.")
        }
    }
}

@Composable
internal fun ProjectsPanel(
    treeUri: Uri?,
    treeName: String,
    projects: List<CodeProject>,
    activeProject: CodeProject?,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
    onChooseFolder: () -> Unit,
    onNewProject: () -> Unit,
    onSwitchProject: (CodeProject) -> Unit,
) {
    val folder = treeName.ifBlank { "NatterLM" }
    NatterPanel("Projects", onDismiss, onCloseAll = onCloseAll) {
        PanelGroup {
            projects.forEach { project ->
                PanelRow(
                    project.name,
                    subtitle = if (project.isLocal) "Only on this phone" else "Documents/$folder/${project.name}",
                    icon = Icons.Default.Folder,
                    enabled = enabled,
                    chosen = project.slug == activeProject?.slug,
                    onClick = { onSwitchProject(project) },
                )
            }
        }
        PanelGroup {
            if (treeUri != null) PanelRow("New project", icon = Icons.Default.Add, enabled = enabled, onClick = onNewProject)
            PanelRow(
                if (treeUri == null) "Choose a Documents folder" else "Documents folder",
                subtitle = if (treeUri == null) "Needed once, to make projects you can see in Files" else folder,
                icon = Icons.Default.FolderOpen,
                enabled = enabled,
                opensPanel = true,
                onClick = onChooseFolder,
            )
        }
        PanelNote("Projects are copied back to your Documents folder. Generated folders such as .git, node_modules and build stay in the app.")
    }
}

@Composable
internal fun FilesPanel(project: CodeProject?, onDismiss: () -> Unit, onCloseAll: (() -> Unit)?, onOpenFile: (File) -> Unit) {
    val files = remember(project?.slug) { project?.let { NatterProjects.workspaceFiles(it) }.orEmpty() }
    val root = project?.directory ?: File("/")
    NatterPanel("Files", onDismiss, project?.name ?: "Local workspace", onCloseAll) {
        if (files.isEmpty()) PanelNote("No files yet. Ask NatterCode to make one, then open it from here.")
        else PanelGroup {
            files.forEach { file ->
                val relative = remember(file.path, root.path) { NatterProjects.relativePath(root, file) }
                PanelRow(file.name, subtitle = relative.takeIf { it != file.name }, icon = Icons.Default.Description, onClick = { onOpenFile(file) })
            }
        }
    }
}

