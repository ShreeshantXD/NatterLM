package dev.natter.mobile.opencode

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ForkRight
import androidx.compose.material.icons.outlined.QuestionAnswer
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.natter.mobile.plainError
import dev.natter.mobile.ActiveShimmerLabel
import dev.natter.mobile.ContextMeter
import dev.natter.mobile.ContextUsage
import dev.natter.mobile.MarkdownMessage
import dev.natter.mobile.NatterDialog
import dev.natter.mobile.NatterPanel
import dev.natter.mobile.PanelButton
import dev.natter.mobile.PanelButtonKind
import dev.natter.mobile.PanelButtonPair
import dev.natter.mobile.PanelField
import dev.natter.mobile.PanelGroup
import dev.natter.mobile.PanelLabel
import dev.natter.mobile.PanelNote
import dev.natter.mobile.PanelRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
private fun WorkingRow(label: String) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        ActiveShimmerLabel(label)
    }
}

private class CodeTool(val command: String, val title: String, val icon: ImageVector, val needsSession: Boolean = false)

/** The commands worth finding without knowing them, under names that say what they do. */
private val CODE_TOOLS = listOf(
    "This session" to listOf(
        CodeTool("undo", "Undo", Icons.AutoMirrored.Outlined.Undo, true),
        CodeTool("redo", "Redo", Icons.AutoMirrored.Outlined.Redo, true),
        CodeTool("timeline", "Timeline", Icons.Outlined.History, true),
        CodeTool("diff", "File changes", Icons.Outlined.Difference, true),
        CodeTool("compact", "Free up context", Icons.Outlined.Compress, true),
        CodeTool("btw", "Side question", Icons.Outlined.QuestionAnswer, true),
        CodeTool("fork", "Make a copy", Icons.Outlined.ForkRight, true),
        CodeTool("export", "Share session", Icons.Outlined.Share, true),
    ),
    "Project" to listOf(
        CodeTool("terminal", "Run a command", Icons.Outlined.Terminal),
        CodeTool("files", "Files", Icons.Outlined.FolderOpen),
        CodeTool("open", "Switch project", Icons.Outlined.Workspaces),
    ),
    "NatterCode" to listOf(
        CodeTool("plugins", "Plugins and skills", Icons.Outlined.Extension),
        CodeTool("connect", "API providers", Icons.Outlined.Cloud),
        CodeTool("storage", "Storage", Icons.Outlined.Storage),
        CodeTool("stats", "Your usage", Icons.Outlined.BarChart),
        CodeTool("status", "Status", Icons.Outlined.MonitorHeart),
        CodeTool("debug", "Runtime log", Icons.Outlined.BugReport),
    ),
)

@Composable
internal fun ToolsPanel(sessionOpen: Boolean, canRedo: Boolean, onPick: (OpencodeCommand) -> Unit, onDismiss: () -> Unit) {
    NatterPanel("Tools", onDismiss, "Or type / in the message box") {
        CODE_TOOLS.forEach { (group, tools) ->
            PanelLabel(group)
            PanelGroup {
                tools.forEach { tool ->
                    val command = appCommand(tool.command)!!
                    PanelRow(
                        tool.title, subtitle = command.description.substringBefore(", for example"), icon = tool.icon,
                        enabled = if (tool.command == "redo") canRedo else sessionOpen || !tool.needsSession,
                        trailing = { Text("/${command.name}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium) },
                        onClick = { onDismiss(); onPick(command) },
                    )
                }
            }
        }
    }
}

/** The mark at the end of a row that can be picked, together with others. */
@Composable
private fun PickMark(picked: Boolean, danger: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Icon(
        if (picked) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
        contentDescription = null,
        tint = if (!picked) colors.onSurfaceVariant else if (danger) colors.error else colors.primary,
        modifier = Modifier.size(22.dp),
    )
}

/** Questions of the agent. It waits until they are answered or skipped. */
@Composable
internal fun FormCard(form: OpencodeForm, onReply: (JSONObject?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val values = remember(form.id) { mutableStateMapOf<String, String>().apply { form.fields.forEach { put(it.key, it.default) } } }
    val written = remember(form.id) { mutableStateMapOf<String, String>() }
    // Text typed into a list of choices counts as one more choice.
    val answers = form.fields.associate { field ->
        val own = written[field.key].orEmpty().trim()
        val chosen = values[field.key].orEmpty()
        field.key to if (own.isEmpty()) chosen else if (field.type == "multiselect") listOf(chosen, own).filter(String::isNotEmpty).joinToString("\n") else own
    }
    val answer = formAnswer(form, answers)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(form.title.ifBlank { "NatterCode has a question" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        form.fields.forEach { field ->
            val options = if (field.type == "boolean") listOf("true" to "Yes", "false" to "No") else field.options
            if (options.isEmpty()) {
                PanelField(values[field.key].orEmpty(), { values[field.key] = it }, field.description.ifBlank { field.title }, minLines = 1, maxLines = 4)
                return@forEach
            }
            Text(field.description.ifBlank { field.title }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
            PanelGroup {
                options.forEach { (value, label) ->
                    val chosen = values[field.key].orEmpty().lines()
                    val picked = value in chosen
                    PanelRow(
                        label, Modifier.semantics { selected = picked }, trailing = { PickMark(picked) },
                        onClick = {
                            values[field.key] = if (field.type == "multiselect") (if (picked) chosen - value else chosen + value).filter(String::isNotEmpty).joinToString("\n") else value
                            if (field.type != "multiselect") written.remove(field.key)
                        },
                    )
                }
            }
            if (field.custom) PanelField(written[field.key].orEmpty(), { written[field.key] = it }, "Something else", "Type your own answer", maxLines = 3)
        }
        PanelButtonPair(
            { PanelButton("Skip", { onReply(null) }, it, PanelButtonKind.QUIET) },
            { PanelButton("Answer", { onReply(answer) }, it, enabled = answer != null && answer.length() > 0) },
        )
    }
}

@Composable
internal fun CodeContextPanel(
    model: OpencodeModel?,
    used: Int?,
    compacting: Boolean,
    canCompact: Boolean,
    onCompact: () -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    val limit = model?.context ?: 0
    NatterPanel(
        "Context", onDismiss, model?.displayName() ?: "No model chosen", onCloseAll,
        footer = { PanelButton(if (compacting) "Summarising…" else "Summarise older messages now", onCompact, enabled = canCompact, loading = compacting) },
    ) {
        if (limit > 0) ContextMeter(used?.let { ContextUsage(it, limit) })
        else PanelNote("This provider doesn't share its context limit.")
        PanelNote("NatterCode summarises older messages by itself when the context is nearly full. You still see them all.")
        if (model?.providerID == "ollama") {
            if (limit in 1 until 16_000) PanelNote("Ollama gives this model only %,d tokens, which is little for coding. Raise the context length in Ollama's settings on your laptop to 16k or more.".format(limit), error = true)
            else PanelNote("The length is set in Ollama's settings on your laptop. Longer context uses more laptop memory and can make replies slower.")
        }
    }
}

/** Text the app fetched for a command, such as /diff or /stats. Null while it is on its way. */
@Composable
internal fun ReportPanel(title: String, text: String?, onCopy: (String) -> Unit, onDismiss: () -> Unit) {
    NatterPanel(title, onDismiss, footer = { PanelButton("Copy", { text?.let(onCopy) }, kind = PanelButtonKind.QUIET, enabled = !text.isNullOrBlank()) }) {
        if (text == null) WorkingRow("One moment") else SelectionContainer { MarkdownMessage(text, onCopy) }
    }
}

/** Every message the user sent, to go back to or to branch off from. */
@Composable
internal fun TimelinePanel(messages: List<OpencodeMessage>, onGoBack: (OpencodeMessage) -> Unit, onFork: (OpencodeMessage) -> Unit, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf<OpencodeMessage?>(null) }
    NatterPanel("Timeline", onDismiss, "Tap a message to go back to it") {
        val sent = messages.filter { it.role == "user" }.asReversed()
        if (sent.isEmpty()) PanelNote("Your messages will appear here.")
        else PanelGroup {
            sent.forEach { message ->
                PanelRow(
                    sessionTitle(message.text), subtitle = if (message.created > 0) DateUtils.getRelativeTimeSpanString(message.created).toString() else null,
                    opensPanel = true, onClick = { picked = message },
                )
            }
        }
    }
    picked?.let { message ->
        NatterDialog(
            "Go back to this message?", { picked = null }, "Go back", { picked = null; onDismiss(); onGoBack(message) },
            "“${sessionTitle(message.text)}”\n\nIt and everything after it is taken back, file changes included. /redo brings it back until you send something new.",
        ) {
            PanelButton("Continue in a copy instead", { picked = null; onDismiss(); onFork(message) }, kind = PanelButtonKind.QUIET)
        }
    }
}

/** A large box for a long message. */
@Composable
internal fun EditorDialog(text: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf(text) }
    NatterDialog("Write a message", onDismiss, "Done", { onDone(draft) }) { PanelField(draft, { draft = it }, "Message", minLines = 10, maxLines = 16) }
}

private class AddOns(val plugins: List<Entry>, val servers: List<Entry>, val skills: List<OpencodeCommand>) {
    class Entry(val name: String, val state: String, val failed: Boolean, val inConfig: Boolean, val server: Boolean)
}

private suspend fun loadAddOns(context: Context, client: OpencodeClient): AddOns = withContext(Dispatchers.IO) {
    val config = OpencodeRuntime.config(context)
    val loaded = client.call("GET", "plugin").optJSONArray("data").objects().filter { it.optJSONObject("source")?.optString("type") != "builtin" && it.optString("id") != "natter.tools" }
    fun source(item: JSONObject) = item.optJSONObject("source")?.let { it.optString("target").ifBlank { it.optString("path") } }.orEmpty().ifBlank { item.optString("id") }
    fun plugin(name: String, item: JSONObject?, inConfig: Boolean): AddOns.Entry {
        val state = item?.optJSONObject("state")
        val failed = state?.optString("status") == "failed"
        val version = item?.optJSONObject("source")?.optString("version").orEmpty()
        return AddOns.Entry(name, if (failed) state?.optString("error").orEmpty().ifBlank { "Could not load" } else if (item == null) "Not loaded yet" else listOf("On", version).filter(String::isNotBlank).joinToString(" · "), failed, inConfig, false)
    }
    val wanted = OpencodeConfig.plugins(config).filter { it != OpencodeConfig.OWN_PLUGIN }
    val matched = wanted.associateWith { name -> loaded.firstOrNull { source(it) == name || source(it).endsWith(name.removePrefix("./")) } }
    val states = client.call("GET", "mcp").optJSONArray("data").objects().associateBy { it.optString("name") }
    val servers = config.optJSONObject("mcp")?.optJSONObject("servers")?.keys()?.asSequence()?.toSet().orEmpty()
    AddOns(
        matched.map { (name, item) -> plugin(name, item, true) } + (loaded - matched.values.filterNotNull().toSet()).map { plugin(source(it).substringAfterLast('/'), it, false) },
        (servers + states.keys).map { name ->
            val status = states[name]?.optJSONObject("status")
            val state = status?.optString("status").orEmpty()
            AddOns.Entry(
                name,
                when (state) {
                    "connected" -> "Connected"
                    "needs_auth", "needs_client_registration" -> "Needs an access key"
                    "disabled" -> "Off"
                    "failed" -> status?.optString("error").orEmpty().ifBlank { "Could not connect" }
                    else -> "Connecting"
                },
                state == "failed" || state.startsWith("needs"), name in servers, true,
            )
        },
        client.call("GET", "skill").optJSONArray("data").objects().map { OpencodeCommand(it.optString("id"), it.optString("description")) }.filter { it.name.isNotBlank() }.sortedBy { it.name },
    )
}

/** Plugins, MCP servers and skills: see their state, add and remove them. */
@Composable
internal fun AddOnsPanel(client: OpencodeClient, onUseSkill: (String) -> Unit, onDismiss: () -> Unit, onCloseAll: (() -> Unit)?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var addOns by remember { mutableStateOf<AddOns?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<AddOns.Entry?>(null) }
    var allSkills by remember { mutableStateOf(false) }

    fun run(work: suspend () -> Unit) {
        if (working) return
        working = true
        problem = null
        scope.launch {
            try {
                work()
                addOns = loadAddOns(context, client)
                // Servers and packages need a moment to connect or download.
                repeat(6) {
                    if (addOns?.let { found -> (found.plugins + found.servers).any { it.state == "Connecting" || it.state == "Not loaded yet" } } != true) return@repeat
                    delay(1_500)
                    addOns = loadAddOns(context, client)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = plainError(failure.message ?: "That did not work.")
            } finally {
                working = false
            }
        }
    }

    fun change(edit: (JSONObject) -> Unit) = run {
        withContext(Dispatchers.IO) { OpencodeRuntime.changeConfig(context, edit) }
        client.call("POST", "location/reload")
    }
    LaunchedEffect(client) { run {} }

    NatterPanel("Plugins and skills", onDismiss, "Give the agent more abilities", onCloseAll) {
        if (working) WorkingRow("Checking")
        problem?.let { PanelNote(it, error = true) }
        @Composable
        fun rows(entries: List<AddOns.Entry>) = entries.forEach { entry -> PanelRow(entry.name, subtitle = entry.state, opensPanel = true, onClick = { opened = entry }) }
        PanelLabel("Plugins")
        PanelGroup {
            rows(addOns?.plugins.orEmpty())
            PanelRow("Add a plugin", icon = Icons.Default.Add, enabled = !working, onClick = { adding = "plugin" })
        }
        PanelLabel("MCP servers")
        PanelGroup {
            rows(addOns?.servers.orEmpty())
            PanelRow("Add an MCP server", icon = Icons.Default.Add, enabled = !working, onClick = { adding = "server" })
        }
        val skills = addOns?.skills.orEmpty()
        if (skills.isNotEmpty()) {
            PanelLabel("Skills")
            PanelGroup {
                skills.take(if (allSkills) skills.size else 6).forEach { skill -> PanelRow(skill.name, subtitle = skill.description.take(110), onClick = { onUseSkill(skill.name) }) }
                if (!allSkills && skills.size > 6) PanelRow("Show all ${skills.size}", onClick = { allSkills = true })
            }
            PanelNote("Tap a skill to use it in this session. The agent also picks skills by itself. To make one, ask NatterCode for it.")
        }
    }

    when (adding) {
        "plugin" -> {
            var name by rememberSaveable { mutableStateOf("") }
            NatterDialog(
                "Add a plugin", { adding = null }, "Add", { adding = null; change { OpencodeConfig.addPlugin(it, name.trim()) } },
                "A plugin runs its own code with NatterCode's access, including your project files and API keys. Only add plugins you trust.",
                confirmEnabled = name.isNotBlank() && name.trim().none(Char::isWhitespace),
            ) { PanelField(name, { name = it }, "npm package or folder", "opencode-example") }
        }
        "server" -> {
            var name by rememberSaveable { mutableStateOf("") }
            var address by rememberSaveable { mutableStateOf("") }
            // Not saved: a key must not end up in the saved state of the screen.
            var key by remember { mutableStateOf("") }
            val remote = address.trim().startsWith("http")
            NatterDialog(
                "Add an MCP server", { adding = null }, "Add", { adding = null; change { OpencodeConfig.addServer(it, name.trim(), address.trim(), key) } },
                "The agent can use everything the server offers, and the server sees what the agent sends it.",
                confirmEnabled = name.trim().matches(Regex("[A-Za-z0-9_-]{1,40}")) && address.isNotBlank(),
            ) {
                PanelField(name, { name = it }, "Name", "docs")
                PanelField(address, { address = it }, "Web address or command", "https://example.com/mcp")
                if (remote) PanelField(key, { key = it }, "Access key (optional)", password = true)
            }
        }
    }
    opened?.let { entry ->
        val path = java.net.URLEncoder.encode(entry.name, "UTF-8").replace("+", "%20")
        NatterDialog(
            entry.name, { opened = null }, "Remove",
            { opened = null; change { if (entry.server) OpencodeConfig.removeServer(it, entry.name) else OpencodeConfig.removePlugin(it, entry.name) } },
            if (entry.inConfig) entry.state else "${entry.state}\n\nThis comes with the project, so remove it from the project's files.",
            confirmEnabled = entry.inConfig && !working, destructive = true,
        ) {
            when {
                entry.server && entry.state == "Connected" -> PanelButton("Disconnect", { opened = null; run { client.call("POST", "experimental/mcp/$path/disconnect") } }, kind = PanelButtonKind.QUIET)
                entry.server -> PanelButton("Connect", { opened = null; run { client.call("POST", "experimental/mcp/$path/connect") } }, kind = PanelButtonKind.QUIET)
                entry.inConfig && !entry.name.startsWith(".") && !entry.name.startsWith("/") -> PanelButton(
                    "Update", { opened = null; run { client.call("POST", "plugin/update", JSONObject().put("targets", org.json.JSONArray().put(entry.name))) } }, kind = PanelButtonKind.QUIET,
                )
            }
        }
    }
}

/** What NatterCode keeps on the phone, with a way to delete each part. */
@Composable
internal fun StoragePanel(
    client: OpencodeClient?,
    openSession: String,
    busy: Boolean,
    /** Runs the work with the runtime stopped and starts it again. */
    whileStopped: suspend (suspend () -> Unit) -> Unit,
    onSessionsDeleted: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<StorageItem>?>(null) }
    var asking by remember { mutableStateOf<StorageItem?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    suspend fun measure() { items = withContext(Dispatchers.IO) { OpencodeStorage.items(context) } }
    fun run(work: suspend () -> Unit) {
        working = true
        problem = null
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = plainError(failure.message ?: "That did not work.")
            } finally {
                runCatching { measure() }
                working = false
            }
        }
    }
    LaunchedEffect(Unit) { run {} }

    NatterPanel("Storage", onDismiss, items?.let { "${size(it.sumOf(StorageItem::bytes))} used by NatterCode" }, onCloseAll) {
        if (working) WorkingRow(if (items == null) "Measuring" else "Working")
        problem?.let { PanelNote(it, error = true) }
        val shown = items.orEmpty()
        val total = shown.sumOf { it.bytes }.coerceAtLeast(1)
        if (shown.isNotEmpty()) PanelGroup {
            shown.sortedByDescending { it.bytes }.forEach { item ->
                PanelRow(
                    item.title,
                    subtitle = listOf("${(item.bytes * 100 / total).toInt()}%", item.detail).filter(String::isNotBlank).joinToString(" · "),
                    trailing = { Text(size(item.bytes), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    opensPanel = item.action != null,
                    enabled = item.action == null || !working && !busy,
                    onClick = if (item.action == null) null else {
                        { if (item.id == OpencodeStorage.SESSIONS) choosing = true else asking = item }
                    },
                )
            }
        }
        if (busy) PanelNote("Wait for the agent to finish before you delete something.")
        PanelNote("Tap a line to delete it. Your files in Documents are never deleted from here.")
    }
    asking?.let { item ->
        NatterDialog(
            "${item.action}: ${item.title}?", { asking = null }, "Delete ${size(item.bytes)}",
            {
                asking = null
                run {
                    val clear: suspend () -> Unit = { withContext(Dispatchers.IO) { OpencodeStorage.clear(context, item.id) } }
                    if (OpencodeStorage.needsStop(item.id)) whileStopped(clear) else clear()
                }
            },
            item.warning, destructive = true,
        )
    }
    if (choosing && client != null) SessionCleanupPanel(client, openSession, { choosing = false }) { chosen ->
        choosing = false
        run {
            val deleted = mutableSetOf<String>()
            try {
                chosen.forEach { client.delete(it); deleted += it }
            } finally {
                onSessionsDeleted(deleted)
            }
            withContext(Dispatchers.IO) { OpencodeRuntime.shrinkDatabase(context) }
        }
    }
}

@Composable
private fun SessionCleanupPanel(client: OpencodeClient, openSession: String, onDismiss: () -> Unit, onDelete: (Set<String>) -> Unit) {
    var sessions by remember { mutableStateOf<List<OpencodeSession>?>(null) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var confirming by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { client.sessions(limit = 500) }.onSuccess { found -> sessions = found.filter { it.id != openSession } }.onFailure { problem = it.message }
    }
    val count = "${chosen.size} session${if (chosen.size == 1) "" else "s"}"
    NatterPanel(
        "Delete sessions", onDismiss, "From all projects. The open one is not listed.",
        footer = { PanelButton(if (chosen.isEmpty()) "Choose sessions to delete" else "Delete $count", { confirming = true }, kind = PanelButtonKind.DANGER, enabled = chosen.isNotEmpty()) },
    ) {
        problem?.let { PanelNote(it, error = true) }
        val listed = sessions
        if (listed == null) { if (problem == null) WorkingRow("Loading sessions") }
        else if (listed.isEmpty()) PanelNote("There are no other sessions.")
        else {
            val old = remember(listed) { listed.filter { System.currentTimeMillis() - it.updated > 30 * DateUtils.DAY_IN_MILLIS }.map { it.id }.toSet() }
            PanelButtonPair(
                { PanelButton("Older than 30 days", { chosen = old }, it, PanelButtonKind.QUIET, enabled = old.isNotEmpty()) },
                { PanelButton(if (chosen.size == listed.size) "Clear choice" else "Choose all", { chosen = if (chosen.size == listed.size) emptySet() else listed.map { it.id }.toSet() }, it, PanelButtonKind.QUIET) },
            )
            PanelGroup {
                listed.forEach { session ->
                    val picked = session.id in chosen
                    PanelRow(
                        session.title, Modifier.semantics { selected = picked }, subtitle = DateUtils.getRelativeTimeSpanString(session.updated).toString(),
                        trailing = { PickMark(picked, danger = true) }, onClick = { chosen = if (picked) chosen - session.id else chosen + session.id },
                    )
                }
            }
        }
    }
    if (confirming) NatterDialog(
        "Delete $count?", { confirming = false }, "Delete", { confirming = false; onDelete(chosen) },
        "Their messages are removed from this phone. Files in your projects stay. You can't undo this.", destructive = true,
    )
}
