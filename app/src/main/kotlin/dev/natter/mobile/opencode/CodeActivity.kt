package dev.natter.mobile.opencode

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.natter.mobile.ApiProviderStore
import dev.natter.mobile.natterColorScheme
import dev.natter.mobile.natterShapes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class CodeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("natter_appearance", Context.MODE_PRIVATE)
        setContent {
            val savedTheme = prefs.getString("theme", null)
            val theme = when (savedTheme) {
                "Default", "Light", "Dark" -> savedTheme
                else -> when (prefs.getString("appearance", "System")) {
                    "Light" -> "Light"
                    "Dark" -> "Dark"
                    else -> "Default"
                }
            } ?: "Default"
            val isDark = when (theme) {
                "Light" -> false
                "Dark" -> true
                else -> isSystemInDarkTheme()
            }
            MaterialTheme(colorScheme = natterColorScheme(isDark, theme), shapes = natterShapes()) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CodeScreen(onBack = { finish() })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        OpencodeRuntimeService.setUiVisible(true)
    }

    override fun onStop() {
        super.onStop()
        OpencodeRuntimeService.setUiVisible(false)
        val appContext = applicationContext
        Thread {
            runCatching { NatterProjects.syncActiveUp(appContext) }
        }.apply {
            isDaemon = true
            name = "natter-project-sync"
            start()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CodeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val runtime by OpencodeRuntime.state.collectAsState()
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    var sessions by remember { mutableStateOf(emptyList<OpencodeSession>()) }
    var sessionId by rememberSaveable { mutableStateOf("") }
    var messages by remember { mutableStateOf(emptyList<OpencodeMessage>()) }
    var streamingText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var infoLine by remember { mutableStateOf("") }
    var agents by remember { mutableStateOf(emptyList<OpencodeAgent>()) }
    var selectedAgent by rememberSaveable { mutableStateOf("") }
    var pendingPermissions by remember { mutableStateOf(emptyList<OpencodePermission>()) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var logTick by remember { mutableStateOf(0) }
    var stoppedByUser by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(emptyList<OpencodeModel>()) }
    var selectedModelKey by rememberSaveable { mutableStateOf("") }
    var showModelPicker by remember { mutableStateOf(false) }
    var projects by remember { mutableStateOf(emptyList<CodeProject>()) }
    var activeProject by remember { mutableStateOf<CodeProject?>(null) }
    var showProjects by remember { mutableStateOf(false) }
    var showNewProject by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var projectSwitching by remember { mutableStateOf(false) }
    var bootstrapped by remember { mutableStateOf(false) }
    var uiActive by remember { mutableStateOf(true) }
    var treePickUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val providerNames = remember {
        runCatching {
            ApiProviderStore(context).load().associate { "natter-${it.id}" to it.name }
        }.getOrDefault(emptyMap())
    }
    val selectedModel = models.firstOrNull { it.key == selectedModelKey }

    val activeSessionId by rememberUpdatedState(sessionId)
    val client = remember(runtime.baseUrl, runtime.password) {
        runtime.baseUrl?.let { OpencodeClient(it, runtime.password) }
    }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            NatterProjects.setTreeUri(context, uri)
            treePickUri = uri
            showProjects = false
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> uiActive = true
                Lifecycle.Event.ON_STOP -> uiActive = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        OpencodeRuntime.init(context)
        val loadedProjects = withContext(Dispatchers.IO) {
            runCatching { NatterProjects.listProjects(context) }.getOrDefault(emptyList())
        }
        val active = withContext(Dispatchers.IO) { runCatching { NatterProjects.active(context) }.getOrNull() }
        projects = loadedProjects
        activeProject = active
        if (active?.folderUri != null) {
            withContext(Dispatchers.IO) {
                runCatching { NatterProjects.syncDown(context, active) }
            }
        }
        bootstrapped = true
    }

    LaunchedEffect(bootstrapped, uiActive, runtime.phase, stoppedByUser) {
        if (bootstrapped && uiActive && runtime.phase == OpencodeRuntimePhase.STOPPED && !stoppedByUser && !projectSwitching) {
            OpencodeRuntimeService.start(context)
        }
    }

    fun applyInfo(info: JSONObject) {
        val capabilities = info.optJSONObject("capabilities")?.toString().orEmpty()
        infoLine = "v${info.optString("version")} · pid ${info.optInt("pid")} · ${capabilities.ifBlank { "no capabilities" }}"
    }

    suspend fun loadMessages(c: OpencodeClient, id: String) {
        val loaded = c.messages(id)
        if (sessionId == id) messages = loaded
    }

    suspend fun loadPermissions(c: OpencodeClient, id: String) {
        val loaded = c.permissions(id)
        if (sessionId == id) pendingPermissions = loaded
    }

    fun syncProjectUp() {
        val project = activeProject
        if (project?.folderUri != null) {
            scope.launch(Dispatchers.IO) { runCatching { NatterProjects.syncUp(context, project) } }
        }
    }

    LaunchedEffect(showLog, runtime.phase, runtime.error, logTick) {
        if (showLog) logText = OpencodeRuntime.logTail(context)
    }

    LaunchedEffect(client) {
        val c = client
        if (c == null) {
            streamingText = ""
            busy = false
            pendingPermissions = emptyList()
            infoLine = ""
            models = emptyList()
            error = ""
            return@LaunchedEffect
        }
        streamingText = ""
        busy = false
        error = ""
        try {
            applyInfo(c.info())
            agents = runCatching { c.agents() }.getOrDefault(emptyList())
            if (selectedAgent.isBlank() || agents.none { it.id == selectedAgent }) {
                selectedAgent = agents.firstOrNull { it.mode != "subagent" }?.id
                    ?: agents.firstOrNull()?.id.orEmpty()
            }
            val loadedModels = runCatching { c.models() }.getOrDefault(emptyList())
                .filter { it.isNatterUsable() }
            models = loadedModels
            sessions = runCatching { c.sessions(activeProject?.directory?.canonicalPath) }.getOrDefault(emptyList())
            if (sessionId.isBlank() && sessions.isNotEmpty()) {
                sessionId = sessions.first().id
            }
            runCatching { c.defaultModel() }.getOrNull()?.takeIf { it.isNatterUsable() }?.let { fallback ->
                if (models.none { it.key == fallback.key }) models = models + fallback
            }
            val currentSessionModelKey = sessions.firstOrNull { it.id == sessionId }?.model?.toModelKey()
            val savedKey = context.getSharedPreferences("natter_code", Context.MODE_PRIVATE)
                .getString("selected_model", "").orEmpty()
            val preferred = listOf(currentSessionModelKey.orEmpty(), savedKey, defaultNatterModelKey(context))
                .firstOrNull { key -> key.isNotBlank() && models.any { it.key == key } }
            selectedModelKey = preferred
                ?: models.firstOrNull { it.providerID == "opencode" }?.key
                ?: models.firstOrNull()?.key.orEmpty()
            if (sessionId.isNotBlank()) {
                models.firstOrNull { it.key == selectedModelKey }?.let { chosen ->
                    runCatching { c.setModel(sessionId, chosen) }
                }
                runCatching { loadMessages(c, sessionId) }
                runCatching { loadPermissions(c, sessionId) }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            error = "Runtime is up, but /api/info failed: ${t.message ?: t.javaClass.simpleName}"
        }

        try {
            c.events().collect { event ->
                val type = event.data.optString("type").ifBlank { event.event }
                val payload = event.data.optJSONObject("data") ?: JSONObject()
                val sid = payload.optString("sessionID")
                when (type) {
                    "session.created", "session.renamed", "session.deleted", "session.model.selected", "session.agent.selected" -> {
                        sessions = runCatching { c.sessions(activeProject?.directory?.canonicalPath) }.getOrDefault(sessions)
                    }
                    "session.text.delta" -> {
                        if (sid == activeSessionId) streamingText += payload.optString("delta")
                    }
                    "session.text.ended" -> {
                        if (sid == activeSessionId) {
                            streamingText = ""
                            runCatching { loadMessages(c, sid) }.onFailure { error = it.message ?: "Refresh failed" }
                        }
                    }
                    "session.tool.called", "session.tool.success", "session.tool.failed" -> {
                        if (sid == activeSessionId) {
                            runCatching { loadMessages(c, sid) }.onFailure { error = it.message ?: "Refresh failed" }
                        }
                        if (type != "session.tool.called") syncProjectUp()
                    }
                    "session.execution.started" -> {
                        if (sid == activeSessionId) {
                            busy = true
                            streamingText = ""
                        }
                    }
                    "session.execution.succeeded", "session.execution.failed", "session.execution.interrupted" -> {
                        if (sid == activeSessionId) {
                            busy = false
                            streamingText = ""
                            if (type == "session.execution.failed") {
                                error = payload.opt("error")?.toString()?.takeIf { it != "null" } ?: "Agent execution failed"
                            }
                            runCatching { loadMessages(c, sid) }.onFailure { error = it.message ?: "Refresh failed" }
                            runCatching { loadPermissions(c, sid) }
                        }
                        syncProjectUp()
                    }
                    "permission.asked", "permission.replied" -> {
                        if (sid == activeSessionId) {
                            runCatching { loadPermissions(c, sid) }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            error = "Event stream disconnected: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    fun createNewSession() {
        val c = client ?: return
        scope.launch {
            error = ""
            try {
                val created = c.createSession(agent = selectedAgent.ifBlank { null }, model = selectedModel)
                sessionId = created.id
                messages = emptyList()
                streamingText = ""
                busy = false
                pendingPermissions = emptyList()
                sessions = runCatching { c.sessions(activeProject?.directory?.canonicalPath) }.getOrDefault(sessions)
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    fun selectSession(session: OpencodeSession) {
        val c = client ?: return
        sessionId = session.id
        session.model.toModelKey()?.takeIf { key -> models.any { it.key == key } }?.let { key ->
            selectedModelKey = key
        }
        messages = emptyList()
        streamingText = ""
        busy = false
        pendingPermissions = emptyList()
        error = ""
        scope.launch {
            runCatching { loadMessages(c, session.id) }.onFailure { error = it.message ?: "Failed to load messages" }
            runCatching { loadPermissions(c, session.id) }
        }
    }

    fun sendPrompt() {
        val c = client ?: return
        val text = prompt.trim()
        if (text.isBlank() || busy) return
        scope.launch {
            error = ""
            try {
                var id = sessionId
                if (id.isBlank()) {
                    val created = c.createSession(agent = selectedAgent.ifBlank { null }, model = selectedModel)
                    id = created.id
                    sessionId = id
                    pendingPermissions = emptyList()
                    sessions = runCatching { c.sessions(activeProject?.directory?.canonicalPath) }.getOrDefault(sessions)
                } else {
                    selectedModel?.let { runCatching { c.setModel(id, it) } }
                }
                prompt = ""
                busy = true
                streamingText = ""
                c.prompt(id, text)
                messages = c.messages(id)
            } catch (t: Throwable) {
                busy = false
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    fun replyPermission(permission: OpencodePermission, decision: String) {
        val c = client ?: return
        val sid = permission.sessionId.ifBlank { sessionId }
        if (sid.isBlank()) return
        scope.launch {
            error = ""
            try {
                c.replyPermission(sid, permission.id, decision)
                pendingPermissions = c.permissions(sid)
                if (sid == sessionId) messages = c.messages(sid)
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    fun refreshAll() {
        val c = client ?: return
        scope.launch {
            error = ""
            runCatching {
                applyInfo(c.info())
                agents = c.agents()
                if (selectedAgent.isBlank() || agents.none { it.id == selectedAgent }) {
                    selectedAgent = agents.firstOrNull { it.mode != "subagent" }?.id ?: agents.firstOrNull()?.id.orEmpty()
                }
                models = c.models().filter { it.isNatterUsable() }
                if (models.none { it.key == selectedModelKey }) {
                    selectedModelKey = models.firstOrNull { it.providerID == "opencode" }?.key ?: models.firstOrNull()?.key.orEmpty()
                }
                sessions = c.sessions(activeProject?.directory?.canonicalPath)
                if (sessionId.isNotBlank()) {
                    loadMessages(c, sessionId)
                    loadPermissions(c, sessionId)
                }
            }.onFailure { error = it.message ?: "Refresh failed" }
            logTick += 1
        }
    }

    fun pickModel(model: OpencodeModel) {
        selectedModelKey = model.key
        showModelPicker = false
        context.getSharedPreferences("natter_code", Context.MODE_PRIVATE)
            .edit().putString("selected_model", model.key).apply()
        val c = client ?: return
        val sid = sessionId
        if (sid.isBlank()) return
        scope.launch {
            runCatching { c.setModel(sid, model) }
                .onFailure { error = it.message ?: "Could not select model" }
        }
    }

    fun switchProject(project: CodeProject) {
        if (project.slug == activeProject?.slug) {
            showProjects = false
            return
        }
        if (projectSwitching || busy) return
        projectSwitching = true
        showProjects = false
        showModelPicker = false
        error = ""
        val previous = activeProject
        scope.launch {
            sessionId = ""
            messages = emptyList()
            streamingText = ""
            busy = false
            pendingPermissions = emptyList()
            models = emptyList()
            selectedModelKey = ""
            try {
                withContext(Dispatchers.IO) {
                    OpencodeRuntime.stop()
                    if (previous?.folderUri != null) {
                        runCatching { NatterProjects.syncUp(context, previous) }
                    }
                    if (project.folderUri != null) {
                        NatterProjects.syncDown(context, project)
                    }
                    NatterProjects.setActive(context, project.slug)
                }
                activeProject = project
                projects = withContext(Dispatchers.IO) {
                    runCatching { NatterProjects.listProjects(context) }.getOrDefault(projects)
                }
                stoppedByUser = false
                OpencodeRuntimeService.start(context)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.message ?: "Could not open project"
                activeProject = withContext(Dispatchers.IO) { runCatching { NatterProjects.active(context) }.getOrNull() }
                stoppedByUser = false
                OpencodeRuntimeService.start(context)
            } finally {
                projectSwitching = false
            }
        }
    }

    fun submitNewProject() {
        val name = newProjectName.trim()
        if (name.isBlank()) return
        scope.launch {
            error = ""
            try {
                val created = withContext(Dispatchers.IO) { NatterProjects.createProject(context, name) }
                showNewProject = false
                showProjects = false
                newProjectName = ""
                projects = withContext(Dispatchers.IO) {
                    runCatching { NatterProjects.listProjects(context) }.getOrDefault(projects)
                }
                switchProject(created)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.message ?: "Could not create project"
            }
        }
    }

    LaunchedEffect(treePickUri) {
        if (treePickUri == null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching { NatterProjects.listProjects(context) }.getOrDefault(emptyList())
        }
        val newActive = withContext(Dispatchers.IO) { runCatching { NatterProjects.active(context) }.getOrNull() }
        projects = loaded
        treePickUri = null
        if (newActive != null && newActive.slug != activeProject?.slug) {
            switchProject(newActive)
        } else if (loaded.none { !it.isLocal }) {
            showProjects = true
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 18.dp),
                ) {
                    Text(
                        "NatterLM",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                    Text(
                        "Code agent",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.primary,
                        modifier = Modifier.padding(start = 12.dp, top = 2.dp, bottom = 10.dp),
                    )
                    NavigationDrawerItem(
                        label = { Text("New session") },
                        selected = false,
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        onClick = {
                            scope.launch { drawerState.close() }
                            if (!busy) createNewSession()
                        },
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                    NavigationDrawerItem(
                        label = { Text("Projects") },
                        selected = false,
                        icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                        onClick = {
                            if (projectSwitching || busy) return@NavigationDrawerItem
                            scope.launch { drawerState.close() }
                            showModelPicker = false
                            showProjects = true
                        },
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                    NavigationDrawerItem(
                        label = { Text("Back to chat") },
                        selected = false,
                        icon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) },
                        onClick = { onBack() },
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                    HorizontalDivider(
                        color = colors.outline.copy(alpha = 0.4f),
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                    Text(
                        "Recent sessions",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                    )
                    if (sessions.isEmpty()) {
                        Text(
                            "No sessions yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                        )
                    }
                    sessions.take(20).forEach { session ->
                        NavigationDrawerItem(
                            label = {
                                Text(
                                    session.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            selected = session.id == sessionId,
                            onClick = {
                                selectSession(session)
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(vertical = 1.dp),
                        )
                    }
                }
            }
        },
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                Icon(Icons.Default.Menu, contentDescription = "Open chat sidebar", tint = colors.onSurface)
            }
            Column(Modifier.weight(1f)) {
                Text("NatterCode", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    runtimeStatusLabel(runtime),
                    style = MaterialTheme.typography.labelSmall,
                    color = when (runtime.phase) {
                        OpencodeRuntimePhase.RUNNING -> colors.primary
                        OpencodeRuntimePhase.ERROR -> colors.error
                        else -> colors.onSurfaceVariant
                    },
                )
            }
            when (runtime.phase) {
                OpencodeRuntimePhase.RUNNING, OpencodeRuntimePhase.STARTING -> OutlinedButton(
                    onClick = {
                        stoppedByUser = true
                        OpencodeRuntimeService.stop(context)
                    },
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (runtime.phase == OpencodeRuntimePhase.STARTING) "Cancel" else "Stop")
                }
                OpencodeRuntimePhase.ERROR -> Button(onClick = { OpencodeRuntimeService.start(context) }) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Retry")
                }
                OpencodeRuntimePhase.STOPPED -> if (stoppedByUser) {
                    TextButton(onClick = {
                        stoppedByUser = false
                        OpencodeRuntimeService.start(context)
                    }) {
                        Text("Resume")
                    }
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
        }

        StatusCard(
            runtime = runtime,
            infoLine = infoLine,
            showLog = showLog,
            logText = logText,
            onToggleLog = { showLog = !showLog },
            onRefreshLog = { logTick += 1 },
            onRefreshInfo = { refreshAll() },
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !projectSwitching && !busy) {
                        showProjects = true
                        showModelPicker = false
                    },
                shape = CircleShape,
                color = colors.surfaceVariant.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Folder,
                        contentDescription = "Project",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        activeProject?.name ?: "Local workspace",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (projectSwitching) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.Default.ExpandMore,
                            contentDescription = "Choose project",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        if (error.isNotBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(12.dp),
                color = colors.error.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, colors.error.copy(alpha = 0.28f)),
            ) {
                Row(Modifier.padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        error,
                        modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                        color = colors.error,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    IconButton(onClick = { error = "" }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss error", tint = colors.error, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (runtime.phase != OpencodeRuntimePhase.RUNNING) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (runtime.phase == OpencodeRuntimePhase.STARTING) {
                        CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                        Text("Launching the embedded OpenCode server…", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            "First start extracts the bundled git runtime, which can take a few seconds.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else if (runtime.phase == OpencodeRuntimePhase.ERROR) {
                        Text("The runtime did not start", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Review the error and log above, then tap Retry to try again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else if (stoppedByUser) {
                        Text("Agent stopped", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Tap Resume to launch the on-device agent again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        Text("Starting the on-device agent…", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "OpenCode v2 runs natively inside Natter — no Linux, no Termux, no remote server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            if (agents.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Agent", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    agents.forEach { agent ->
                        FilterChip(
                            selected = selectedAgent == agent.id,
                            onClick = { selectedAgent = agent.id },
                            label = { Text(agent.name, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { createNewSession() }, enabled = client != null) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New session")
                }
                val currentSession = sessions.firstOrNull { it.id == sessionId }
                val sessionSummary = buildString {
                    append(if (sessions.isEmpty()) "No saved sessions" else "${sessions.size} saved")
                    currentSession?.model?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                }
                Text(
                    sessionSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { refreshAll() }, enabled = client != null) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Refresh")
                }
            }

            if (sessions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    sessions.forEach { session ->
                        FilterChip(
                            selected = session.id == sessionId,
                            onClick = { selectSession(session) },
                            label = {
                                Text(
                                    session.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 190.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                        )
                    }
                }
            }

            val listState = rememberLazyListState()
            LaunchedEffect(listState) {
                var prevFirstId: String? = null
                var forceScroll = true
                snapshotFlow {
                    val info = listState.layoutInfo
                    listOf(
                        info.totalItemsCount,
                        info.visibleItemsInfo.lastOrNull()?.index ?: -1,
                        messages.size,
                        messages.firstOrNull()?.id,
                        messages.lastOrNull()?.id,
                        streamingText.length,
                        busy,
                        pendingPermissions.size,
                    )
                }.collect {
                    val info = listState.layoutInfo
                    val total = info.totalItemsCount
                    if (total <= 0) return@collect
                    val firstId = messages.firstOrNull()?.id
                    if (firstId != prevFirstId) {
                        prevFirstId = firstId
                        forceScroll = true
                    }
                    val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                    val nearBottom = lastVisible >= total - 3
                    if (forceScroll || nearBottom) {
                        runCatching { listState.scrollToItem(total - 1) }
                        if (!listState.canScrollForward) forceScroll = false
                    }
                }
            }

            if (messages.isEmpty() && streamingText.isEmpty() && pendingPermissions.isEmpty() && !busy) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Ready to code", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (sessionId.isBlank()) {
                                "Describe a task below to start a new session. The agent can inspect files, run shell commands, and edit code in its workspace."
                            } else {
                                "Send a message to continue this session, or start a fresh one."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(
                        items = messages,
                        key = { msg -> msg.id.ifBlank { "${msg.role}-${msg.created}-${msg.text.hashCode()}" } },
                    ) { message ->
                        MessageCard(message)
                    }
                    if (streamingText.isNotEmpty()) {
                        item(key = "streaming") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = colors.surfaceVariant.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.7f)),
                            ) {
                                Text(
                                    streamingText,
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                    if (busy && streamingText.isEmpty()) {
                        item(key = "working") {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Agent is working…", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                    items(items = pendingPermissions, key = { "permission-${it.id}" }) { permission ->
                        PermissionCard(permission = permission, onReply = { decision -> replyPermission(permission, decision) })
                    }
                    item(key = "bottom-anchor") {
                        Spacer(Modifier.heightIn(min = 1.dp))
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                shape = RoundedCornerShape(22.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outline),
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                    TextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                if (sessionId.isBlank()) "Describe a task to start a session" else "Message NatterCode…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurfaceVariant,
                            )
                        },
                        maxLines = 5,
                        enabled = client != null && !busy,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { sendPrompt() }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            cursorColor = colors.primary,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(CircleShape)
                                .clickable(enabled = client != null) { showModelPicker = true },
                            shape = CircleShape,
                            color = colors.surfaceVariant.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f)),
                        ) {
                            Row(
                                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    selectedModel?.displayName() ?: "Choose model",
                                    modifier = Modifier.weight(1f),
                                    color = if (selectedModel != null) colors.onSurface else colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Icon(
                                    Icons.Default.ExpandMore,
                                    contentDescription = "Choose model",
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        FilledIconButton(
                            onClick = {
                                if (busy) {
                                    val c = client ?: return@FilledIconButton
                                    if (sessionId.isNotBlank()) {
                                        scope.launch {
                                            runCatching { c.interrupt(sessionId) }.onFailure { error = it.message ?: "Interrupt failed" }
                                        }
                                    }
                                } else {
                                    sendPrompt()
                                }
                            },
                            enabled = if (busy) client != null && sessionId.isNotBlank() else client != null && prompt.isNotBlank(),
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                if (busy) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                                contentDescription = if (busy) "Stop agent" else "Send message",
                            )
                        }
                    }
                }
            }
        }
    }
    }

    if (showModelPicker) {
        ModalBottomSheet(
            onDismissRequest = { showModelPicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
            ) {
                Text("Choose model", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Use OpenCode free models or the same Ollama and API providers as Natter chat.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.height(8.dp))
                if (models.isEmpty()) {
                    Text(
                        "No models are available yet. Connect Ollama or add an API provider in Natter, then tap Refresh.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                val grouped = models.groupBy { it.providerID }
                val providerOrder = listOf("opencode", "ollama") +
                    grouped.keys.filter { it != "opencode" && it != "ollama" }.sorted()
                providerOrder.forEachIndexed { index, providerID ->
                    val providerModels = grouped[providerID] ?: return@forEachIndexed
                    Text(
                        providerTitle(providerID, providerNames),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                    )
                    providerModels.sortedBy { it.displayName().lowercase() }.forEach { model ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { pickModel(model) }
                                .padding(horizontal = 2.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = model.key == selectedModelKey,
                                onClick = { pickModel(model) },
                            )
                            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                                Text(
                                    model.displayName(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (model.name != model.id) {
                                    Text(
                                        model.id,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    if (index != providerOrder.lastIndex) {
                        HorizontalDivider(color = colors.outline.copy(alpha = 0.35f))
                    }
                }
            }
        }
    }

    if (showProjects) {
        val treeUri = NatterProjects.treeUri(context)
        ModalBottomSheet(
            onDismissRequest = { showProjects = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
            ) {
                Text("Projects", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Pick a folder in Documents/NatterLM. NatterCode keeps each project on-device and syncs changes back to Documents.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
                )
                if (treeUri == null) {
                    Button(
                        onClick = {
                            showProjects = false
                            treePicker.launch(null)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !projectSwitching && !busy,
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Documents folder", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            Text(
                                NatterProjects.treeName(context).ifBlank { "Selected folder" },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = {
                                showProjects = false
                                treePicker.launch(null)
                            },
                            enabled = !projectSwitching && !busy,
                        ) {
                            Text("Change")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            error = ""
                            showNewProject = true
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        enabled = !projectSwitching && !busy,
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
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !projectSwitching && !busy) { switchProject(project) }
                            .padding(horizontal = 2.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { switchProject(project) },
                            enabled = !projectSwitching && !busy,
                        )
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(
                                project.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (project.isLocal) "On-device workspace" else "Documents/${NatterProjects.treeName(context).ifBlank { "NatterLM" }}/${project.name}",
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
                        "No project folders yet. Tap New project to create one inside ${NatterProjects.treeName(context).ifBlank { "the selected folder" }}.",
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

    if (showNewProject) {
        AlertDialog(
            onDismissRequest = {
                showNewProject = false
                error = ""
            },
            title = { Text("New project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Creates a folder inside Documents/${NatterProjects.treeName(context).ifBlank { "NatterLM" }} and opens it as a NatterCode project.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    TextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it.take(60) },
                        placeholder = { Text("Project name") },
                        singleLine = true,
                    )
                    if (error.isNotBlank()) {
                        Text(error, style = MaterialTheme.typography.labelSmall, color = colors.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { submitNewProject() },
                    enabled = newProjectName.isNotBlank() && !projectSwitching,
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showNewProject = false
                        error = ""
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

private val OpencodeModel.key: String get() = "$providerID|$id"

private fun OpencodeModel.isNatterUsable(): Boolean =
    providerID == "opencode" || providerID == "ollama" || providerID.startsWith("natter-")

private fun OpencodeModel.displayName(): String =
    name.substringAfterLast("/").ifBlank { id }

private fun String.toModelKey(): String? {
    val slash = indexOf('/')
    if (slash <= 0 || slash >= length - 1) return null
    return "${substring(0, slash)}|${substring(slash + 1)}"
}

private fun defaultNatterModelKey(context: Context): String {
    val prefs = context.getSharedPreferences("natter", Context.MODE_PRIVATE)
    val activeProvider = prefs.getString("active_provider_id", "").orEmpty()
    val providerKey = activeProvider.ifBlank { "ollama" }
    val model = prefs.getString("model_$providerKey", null)?.takeIf { it.isNotBlank() }
        ?: prefs.getString("model", "").orEmpty()
    if (model.isBlank()) return ""
    val providerID = if (providerKey == "ollama") "ollama" else "natter-$providerKey"
    return "$providerID|$model"
}

private fun providerTitle(providerID: String, providerNames: Map<String, String>): String = when (providerID) {
    "opencode" -> "OpenCode · free models"
    "ollama" -> "Ollama · Natter chat server"
    else -> providerNames[providerID] ?: providerID.removePrefix("natter-")
}

private fun runtimeStatusLabel(state: OpencodeRuntimeState): String = when (state.phase) {
    OpencodeRuntimePhase.STOPPED -> "Stopped"
    OpencodeRuntimePhase.STARTING -> "Starting embedded server…"
    OpencodeRuntimePhase.RUNNING -> "Running on-device" + state.version.takeIf { it.isNotBlank() }?.let { " · v$it" }.orEmpty()
    OpencodeRuntimePhase.ERROR -> "Runtime error"
}

@Composable
private fun StatusCard(
    runtime: OpencodeRuntimeState,
    infoLine: String,
    showLog: Boolean,
    logText: String,
    onToggleLog: () -> Unit,
    onRefreshLog: () -> Unit,
    onRefreshInfo: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val statusColor = when (runtime.phase) {
        OpencodeRuntimePhase.RUNNING -> colors.primary
        OpencodeRuntimePhase.STARTING -> colors.tertiary
        OpencodeRuntimePhase.ERROR -> colors.error
        OpencodeRuntimePhase.STOPPED -> colors.onSurfaceVariant
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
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
                val details = listOfNotNull(
                    runtime.baseUrl,
                    infoLine.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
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
                    Icon(
                        if (showLog) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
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
                    shape = RoundedCornerShape(10.dp),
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

@Composable
private fun MessageCard(message: OpencodeMessage) {
    val colors = MaterialTheme.colorScheme
    if (message.role == "user") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(
                modifier = Modifier.widthIn(max = 340.dp),
                shape = RoundedCornerShape(16.dp),
                color = colors.primary.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.26f)),
            ) {
                Text(
                    message.text,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                )
            }
        }
        return
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.7f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (message.parts.isEmpty() && message.text.isNotBlank()) {
                Text(message.text, style = MaterialTheme.typography.bodyMedium)
            }
            message.parts.forEach { part ->
                when (part.type) {
                    "text" -> if (part.text.isNotBlank()) {
                        Text(part.text, style = MaterialTheme.typography.bodyMedium)
                    }
                    "reasoning" -> if (part.text.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Reasoning",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurfaceVariant,
                            )
                            Text(part.text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                    "tool" -> ToolPart(part)
                }
            }
            if (message.error.isNotBlank()) {
                Text(message.error, style = MaterialTheme.typography.labelSmall, color = colors.error)
            }
            if (message.parts.isEmpty() && message.text.isBlank() && message.error.isBlank()) {
                Text("…", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ToolPart(part: OpencodeMessagePart) {
    val colors = MaterialTheme.colorScheme
    val statusColor = when (part.status) {
        "completed" -> colors.primary
        "error", "failed" -> colors.error
        else -> colors.tertiary
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Build, contentDescription = null, tint = statusColor, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                part.name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                part.status.ifBlank { "running" },
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
            )
        }
        if (part.output.isNotBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = colors.background.copy(alpha = 0.55f),
            ) {
                Text(
                    part.output,
                    modifier = Modifier.padding(8.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PermissionCard(permission: OpencodePermission, onReply: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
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
