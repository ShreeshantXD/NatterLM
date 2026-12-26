package dev.natter.mobile.opencode

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.natter.mobile.requestHighestRefreshRate
import dev.natter.mobile.ApiProviderProfile
import dev.natter.mobile.ApiProviderStore
import dev.natter.mobile.FilePreviewDialog
import dev.natter.mobile.followEnd
import dev.natter.mobile.natterColorScheme
import dev.natter.mobile.NATTER_FONT_DEFAULT
import dev.natter.mobile.NATTER_FONT_OPTIONS
import dev.natter.mobile.natterFontFamily
import dev.natter.mobile.natterShapes
import dev.natter.mobile.natterTypography
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.natter.mobile.Starter
import dev.natter.mobile.NatterDrawer
import dev.natter.mobile.HistoryEntry
import dev.natter.mobile.EmptyChat
import dev.natter.mobile.NatterHero
import dev.natter.mobile.ModelPanel
import dev.natter.mobile.ModelSource
import dev.natter.mobile.OLLAMA_SOURCE
import dev.natter.mobile.asModelSources
import dev.natter.mobile.ApiProviderPanel
import dev.natter.mobile.NatterDialog
import dev.natter.mobile.PanelField
import dev.natter.mobile.PanelNote
import dev.natter.mobile.natterTextScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

class CodeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.requestHighestRefreshRate()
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
            val font = prefs.getString("font", NATTER_FONT_DEFAULT)?.takeIf { it in NATTER_FONT_OPTIONS } ?: NATTER_FONT_DEFAULT
            MaterialTheme(
                colorScheme = natterColorScheme(isDark, theme),
                shapes = natterShapes(),
                typography = natterTypography(font),
            ) {
                CompositionLocalProvider(
                    LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = natterFontFamily(font)),
                    LocalDensity provides Density(LocalDensity.current.density, LocalDensity.current.fontScale * natterTextScale(prefs.getString("textSize", null).orEmpty())),
                ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CodeScreen(onBack = { finish() })
                }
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

private val CODE_STARTERS = listOf(
    Starter("Build a small web page", "Build a small web page about ", Icons.Default.Public),
    Starter("Explain this project", "Explain what this project does and how it is organised.", Icons.Default.Search),
    Starter("Find and fix a bug", "Find and fix this bug: ", Icons.Default.BugReport),
)

private const val STREAM_LOST = "Event stream disconnected:"

@Composable
private fun CodeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val runtime by OpencodeRuntime.state.collectAsState()
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()

    var sessions by remember { mutableStateOf(emptyList<OpencodeSession>()) }
    var sessionId by rememberSaveable { mutableStateOf("") }
    var messages by remember { mutableStateOf(emptyList<OpencodeMessage>()) }
    var liveText by remember { mutableStateOf<OpencodeLiveText?>(null) }
    val shownMessages by remember { derivedStateOf { messages.withLiveText(liveText) } }
    var followLatest by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var infoLine by remember { mutableStateOf("") }
    var agents by remember { mutableStateOf(emptyList<OpencodeAgent>()) }
    var selectedAgent by rememberSaveable { mutableStateOf("") }
    var commands by remember { mutableStateOf(emptyList<OpencodeCommand>()) }
    var pendingPermissions by remember { mutableStateOf(emptyList<OpencodePermission>()) }
    var prompt by rememberSaveable { mutableStateOf("") }
    val composerFocus = remember { FocusRequester() }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var logTick by remember { mutableStateOf(0) }
    var stoppedByUser by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(emptyList<OpencodeModel>()) }
    var selectedModelKey by rememberSaveable { mutableStateOf("") }
    var activeProviderId by rememberSaveable {
        mutableStateOf(
            context.getSharedPreferences("natter_code", Context.MODE_PRIVATE)
                .getString("provider_source", null) ?: defaultNatterSourceId(context),
        )
    }
    var showModelPicker by remember { mutableStateOf(false) }
    var showApiProviderSheet by remember { mutableStateOf(false) }
    var apiProviderError by remember { mutableStateOf<String?>(null) }
    var projects by remember { mutableStateOf(emptyList<CodeProject>()) }
    var activeProject by remember { mutableStateOf<CodeProject?>(null) }
    var showProjects by remember { mutableStateOf(false) }
    var showNewProject by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var projectSwitching by remember { mutableStateOf(false) }
    var bootstrapped by remember { mutableStateOf(false) }
    var uiActive by remember { mutableStateOf(true) }
    var treePickUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var showAgentSettings by remember { mutableStateOf(false) }
    var showRuntimeSheet by remember { mutableStateOf(false) }
    var showWorkspace by remember { mutableStateOf(false) }
    var showSettingsHub by remember { mutableStateOf(false) }
    var workspacePreview by remember { mutableStateOf<java.io.File?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var refreshingModels by remember { mutableStateOf(false) }
    val apiProviderStore = remember { ApiProviderStore(context) }
    val codePrefs = remember { context.getSharedPreferences("natter_code", Context.MODE_PRIVATE) }
    var apiProviders by remember {
        mutableStateOf(runCatching { apiProviderStore.load() }.getOrDefault(emptyList()))
    }
    val visibleModels = remember(models, activeProviderId) {
        when {
            activeProviderId == "opencode" -> models.filter { it.providerID == "opencode" }
            activeProviderId.isBlank() -> models.filter { it.providerID == "ollama" }
            else -> models.filter { it.providerID == "natter-$activeProviderId" }
        }
    }
    val visibleModelOptions = remember(visibleModels) {
        val counts = visibleModels.groupingBy { it.displayName() }.eachCount()
        visibleModels.map { model ->
            val label = model.displayName()
            model.key to if (counts.getValue(label) > 1) "${label} · ${model.id}" else label
        }
    }
    val selectedModel = visibleModels.firstOrNull { it.key == selectedModelKey }
    val selectedModelLabel = visibleModelOptions.firstOrNull { it.first == selectedModel?.key }?.second.orEmpty()
    val modeList = remember(agents) { opencodeModeAgents(agents) }
    val selectedMode = modeList.firstOrNull { it.id == selectedAgent } ?: modeList.firstOrNull()
    val allCommands = remember(commands) {
        val local = listOf(OpencodeCommand("new", "Start a new session"))
        local + commands.filter { cmd -> local.none { it.name.equals(cmd.name, ignoreCase = true) } }
    }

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
        bootstrapped = true
        // Never hold runtime startup behind Documents sync: a slow SAF copy or a sync still finishing from onStop used to block reopening.
        if (active?.folderUri != null) {
            launch(Dispatchers.IO) { runCatching { NatterProjects.syncDown(context, active) } }
        }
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

    suspend fun loadBusy(c: OpencodeClient, id: String) {
        val active = id in c.activeSessions()
        if (sessionId == id) busy = active
    }

    fun syncProjectUp() {
        val project = activeProject
        if (project?.folderUri != null) {
            scope.launch(Dispatchers.IO) { runCatching { NatterProjects.syncUp(context, project) } }
        }
    }

    suspend fun loadModelSnapshot(c: OpencodeClient): List<OpencodeModel> {
        val loaded = c.models().filter { it.isNatterUsable() }.toMutableList()
        runCatching { c.defaultModel() }.getOrNull()?.takeIf { it.isNatterUsable() }?.let { fallback ->
            if (loaded.none { it.key == fallback.key }) loaded += fallback
        }
        return loaded
    }

    fun persistModelSelection() {
        codePrefs.edit()
            .putString("selected_model", selectedModelKey)
            .putString("provider_source", activeProviderId)
            .putString("model_${codeSourcePreferenceKey(activeProviderId)}", selectedModelKey)
            .apply()
    }

    fun reloadApiProviders() {
        apiProviders = runCatching { apiProviderStore.load() }.getOrDefault(emptyList())
    }

    fun applyModelSnapshot(loaded: List<OpencodeModel>, sessionModelKey: String? = null) {
        models = loaded
        val sourceKnown = when (activeProviderId) {
            "opencode", "" -> true
            else -> apiProviders.any { it.id == activeProviderId }
        }
        if (!sourceKnown) {
            activeProviderId = "opencode"
            codePrefs.edit().putString("provider_source", activeProviderId).apply()
        }
        val sourceModels = loaded.filter { it.providerID == providerIDForSource(activeProviderId) }
        if (sourceModels.isEmpty()) {
            // Provider discovery runs asynchronously on the runtime (and can fail while offline),
            // so keep the chosen source and preferred model instead of switching to NatterCode defaults.
            if (selectedModelKey.isBlank()) {
                selectedModelKey = codePrefs.getString("model_${codeSourcePreferenceKey(activeProviderId)}", "").orEmpty()
                    .ifBlank { codePrefs.getString("selected_model", "").orEmpty() }
            }
            return
        }
        if (sourceModels.any { it.key == selectedModelKey }) return
        val sourceKey = codePrefs.getString("model_${codeSourcePreferenceKey(activeProviderId)}", "").orEmpty()
        val savedKey = codePrefs.getString("selected_model", "").orEmpty()
        val chosen = listOf(sessionModelKey.orEmpty(), selectedModelKey, sourceKey, savedKey, defaultNatterModelKey(context))
            .firstOrNull { key -> key.isNotBlank() && sourceModels.any { it.key == key } }
            ?: sourceModels.first().key
        selectedModelKey = chosen
        persistModelSelection()
    }

    suspend fun loadModelsSettled(c: OpencodeClient, timeoutMs: Long = 12_000L): List<OpencodeModel> {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var snapshot = loadModelSnapshot(c)
        while (SystemClock.elapsedRealtime() < deadline &&
            snapshot.none { it.providerID == providerIDForSource(activeProviderId) }
        ) {
            delay(600)
            snapshot = runCatching { loadModelSnapshot(c) }.getOrNull() ?: break
        }
        return snapshot
    }

    LaunchedEffect(showModelPicker) {
        if (showModelPicker) {
            apiProviders = runCatching { apiProviderStore.load() }.getOrDefault(emptyList())
        }
    }

    LaunchedEffect(showLog, runtime.phase, runtime.error, logTick) {
        if (showLog) logText = OpencodeRuntime.logTail(context)
    }

    LaunchedEffect(listState) {
        launch {
            listState.interactionSource.interactions.collect { interaction ->
                if (interaction is DragInteraction.Start) followLatest = false
            }
        }
        launch {
            // Scrolling back to the end picks the newest line up again.
            snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }.collect { (scrolling, more) ->
                if (!scrolling && !more) followLatest = true
            }
        }
        launch {
            // A session opens at its end instead of travelling there.
            snapshotFlow { sessionId to shownMessages.isEmpty() }.collect {
                followLatest = true
                listState.requestScrollToItem(shownMessages.size)
            }
        }
        listState.followEnd { followLatest }
    }

    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        if (commands.isNotEmpty()) return@LaunchedEffect
        delay(1_500)
        if (commands.isEmpty()) {
            commands = runCatching { c.commands() }.getOrDefault(emptyList())
        }
    }

    LaunchedEffect(client) {
        val c = client
        if (c == null) {
            liveText = null
            busy = false
            pendingPermissions = emptyList()
            infoLine = ""
            models = emptyList()
            commands = emptyList()
            error = ""
            return@LaunchedEffect
        }
        liveText = null
        busy = false
        error = ""
        try {
            applyInfo(c.info())
            agents = runCatching { c.agents() }.getOrDefault(emptyList())
            commands = runCatching { c.commands() }.getOrDefault(emptyList())
            sessions = runCatching { c.sessions(activeProject?.directory?.canonicalPath) }.getOrDefault(emptyList())
            if (sessionId.isBlank() && sessions.isNotEmpty()) {
                sessionId = sessions.first().id
            }
            val validModes = opencodeModeAgents(agents).map { it.id }
            val currentSessionAgent = sessions.firstOrNull { it.id == sessionId }?.agent
            selectedAgent = when {
                currentSessionAgent != null && currentSessionAgent in validModes -> currentSessionAgent
                selectedAgent in validModes -> selectedAgent
                else -> defaultModeAgentId(agents)
            }
            val currentSessionModelKey = sessions.firstOrNull { it.id == sessionId }?.model?.toModelKey()
            val snapshot = runCatching { loadModelSnapshot(c) }.getOrDefault(emptyList())
            applyModelSnapshot(snapshot, currentSessionModelKey)
            if (sessionId.isNotBlank()) {
                models.firstOrNull { it.key == selectedModelKey }?.let { chosen ->
                    runCatching { c.setModel(sessionId, chosen) }
                }
                runCatching { loadMessages(c, sessionId) }
                runCatching { loadPermissions(c, sessionId) }
                runCatching { loadBusy(c, sessionId) }
            }
            if (models.none { it.providerID == providerIDForSource(activeProviderId) }) {
                launch {
                    val settled = runCatching { loadModelsSettled(c) }.getOrNull() ?: return@launch
                    applyModelSnapshot(settled, currentSessionModelKey)
                    val sid = sessionId
                    if (sid.isNotBlank()) {
                        models.firstOrNull { it.key == selectedModelKey }?.let { chosen ->
                            runCatching { c.setModel(sid, chosen) }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            error = "Runtime is up, but /api/info failed: ${t.message ?: t.javaClass.simpleName}"
        }

        while (true) {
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
                            if (sid == activeSessionId) {
                                val id = payload.optString("assistantMessageID").ifBlank { "live" }
                                val written = liveText?.takeIf { it.messageId == id }?.text.orEmpty()
                                liveText = OpencodeLiveText(id, written + payload.optString("delta"))
                            }
                        }
                        "session.text.ended" -> {
                            if (sid == activeSessionId) {
                                // Cleared only once the saved text is there, so the reply never blinks.
                                runCatching { loadMessages(c, sid) }
                                    .onSuccess { liveText = null }
                                    .onFailure { error = it.message ?: "Refresh failed" }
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
                                liveText = null
                            }
                        }
                        "session.execution.succeeded", "session.execution.failed", "session.execution.interrupted" -> {
                            if (sid == activeSessionId) {
                                busy = false
                                if (type == "session.execution.failed") {
                                    error = payload.opt("error")?.toString()?.takeIf { it != "null" } ?: "Agent execution failed"
                                }
                                runCatching { loadMessages(c, sid) }
                                    .onSuccess { liveText = null }
                                    .onFailure { error = it.message ?: "Refresh failed" }
                                runCatching { loadPermissions(c, sid) }
                            }
                            syncProjectUp()
                        }
                        "permission.asked", "permission.replied" -> {
                            if (sid == activeSessionId) {
                                runCatching { loadPermissions(c, sid) }
                            }
                        }
                        "model.updated", "config.updated" -> {
                            runCatching { loadModelSnapshot(c) }.getOrNull()?.let { applyModelSnapshot(it) }
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = "$STREAM_LOST ${t.message ?: t.javaClass.simpleName}"
            }
            // Reconnect, and catch up on whatever happened while disconnected.
            delay(1_500)
            liveText = null
            val sid = sessionId
            runCatching {
                if (sid.isNotBlank()) {
                    loadMessages(c, sid)
                    loadPermissions(c, sid)
                    loadBusy(c, sid)
                }
            }.onSuccess { if (error.startsWith(STREAM_LOST)) error = "" }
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
                liveText = null
                busy = false
                pendingPermissions = emptyList()
                sessions = runCatching { c.sessions(activeProject?.directory?.canonicalPath) }.getOrDefault(sessions)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    fun selectSession(session: OpencodeSession) {
        val c = client ?: return
        sessionId = session.id
        if (modeList.any { it.id == session.agent }) selectedAgent = session.agent
        session.model.toModelKey()?.takeIf { key -> models.any { it.key == key } }?.let { key ->
            selectedModelKey = key
            activeProviderId = providerSourceId(models.firstOrNull { it.key == key }?.providerID.orEmpty())
            val sourcePreferenceKey = codeSourcePreferenceKey(activeProviderId)
            codePrefs.edit()
                .putString("selected_model", key)
                .putString("provider_source", activeProviderId)
                .putString("model_$sourcePreferenceKey", key)
                .apply()
        }
        messages = emptyList()
        liveText = null
        busy = false
        pendingPermissions = emptyList()
        error = ""
        scope.launch {
            runCatching { loadMessages(c, session.id) }.onFailure { error = it.message ?: "Failed to load messages" }
            runCatching { loadPermissions(c, session.id) }
            runCatching { loadBusy(c, session.id) }
        }
    }

    fun pickAgent(agentId: String) {
        showAgentSettings = false
        if (agentId.isBlank() || agentId == selectedAgent) return
        val previous = selectedAgent
        selectedAgent = agentId
        val c = client ?: return
        val sid = sessionId
        if (sid.isBlank()) return
        scope.launch {
            try {
                c.setAgent(sid, agentId)
                sessions = runCatching { c.sessions(activeProject?.directory?.canonicalPath) }.getOrDefault(sessions)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                selectedAgent = previous
                error = t.message ?: "Could not switch mode"
            }
        }
    }

    fun insertCommand(command: OpencodeCommand) {
        prompt = if (command.name.equals("new", true)) "/${command.name}" else "/${command.name} "
        showAgentSettings = false
        showSettingsHub = false
    }

    fun sendPrompt() {
        val c = client ?: return
        val text = prompt.trim()
        if (text.isBlank() || busy) return
        val command = if (text.startsWith("/")) {
            val slashName = text.removePrefix("/").substringBefore(" ").trim()
            if (slashName.equals("new", true)) {
                prompt = ""
                createNewSession()
                return
            }
            commands.firstOrNull { it.name.equals(slashName, ignoreCase = true) } ?: run {
                error = "Unknown slash command /$slashName"
                return
            }
        } else null
        // Set before the first network call, so a second tap cannot send twice.
        prompt = ""
        busy = true
        liveText = null
        followLatest = true
        error = ""
        scope.launch {
            var id = sessionId
            try {
                if (id.isBlank()) {
                    id = c.createSession(agent = selectedAgent.ifBlank { null }, model = selectedModel).id
                    sessionId = id
                    pendingPermissions = emptyList()
                    sessions = runCatching { c.sessions(activeProject?.directory?.canonicalPath) }.getOrDefault(sessions)
                } else {
                    selectedModel?.let { runCatching { c.setModel(id, it) } }
                }
                if (command != null) c.runCommand(id, command.name, text.substringAfter(" ", "").trim()) else c.prompt(id, text)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (sessionId == id) busy = false
                if (prompt.isBlank()) prompt = text
                error = t.message ?: t.javaClass.simpleName
                return@launch
            }
            runCatching { loadMessages(c, id) }.onFailure { error = it.message ?: "Refresh failed" }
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
                loadPermissions(c, sid)
                loadMessages(c, sid)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.message ?: t.javaClass.simpleName
            }
        }
    }

    fun refreshAll() {
        val c = client ?: return
        scope.launch {
            error = ""
            runCatching {
                reloadApiProviders()
                withContext(Dispatchers.IO) { OpencodeRuntime.syncConfig(context) }
                applyInfo(c.info())
                agents = c.agents()
                commands = runCatching { c.commands() }.getOrDefault(commands)
                if (selectedAgent.isBlank() || opencodeModeAgents(agents).none { it.id == selectedAgent }) {
                    selectedAgent = defaultModeAgentId(agents)
                }
                applyModelSnapshot(loadModelSnapshot(c))
                sessions = c.sessions(activeProject?.directory?.canonicalPath)
                if (sessionId.isNotBlank()) {
                    loadMessages(c, sessionId)
                    loadPermissions(c, sessionId)
                }
            }.onFailure { error = it.message ?: "Refresh failed" }
            if (models.none { it.providerID == providerIDForSource(activeProviderId) }) {
                scope.launch {
                    val settled = runCatching { loadModelsSettled(c) }.getOrNull() ?: return@launch
                    applyModelSnapshot(settled)
                }
            }
            logTick += 1
        }
    }

    fun refreshModels() {
        if (refreshingModels || projectSwitching || busy) return
        refreshingModels = true
        error = ""
        scope.launch {
            try {
                reloadApiProviders()
                stoppedByUser = false
                withContext(Dispatchers.IO) {
                    val profiles = runCatching { apiProviderStore.load() }.getOrDefault(emptyList())
                    OpencodeModelCatalog.refresh(context, profiles)
                    OpencodeRuntime.syncConfig(context)
                    OpencodeRuntime.stop()
                }
                OpencodeRuntimeService.start(context)
                val next = withTimeoutOrNull(65_000L) {
                    OpencodeRuntime.state.first {
                        it.phase == OpencodeRuntimePhase.RUNNING || it.phase == OpencodeRuntimePhase.ERROR
                    }
                }
                when {
                    next == null -> error = "Refreshing models timed out while restarting the runtime."
                    next.phase == OpencodeRuntimePhase.ERROR -> {
                        error = next.error.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }
                            ?: "Could not restart the runtime to refresh models."
                    }
                    else -> {
                        val c = next.baseUrl?.let { OpencodeClient(it, next.password) }
                            ?: throw IllegalStateException("Runtime is not ready.")
                        commands = runCatching { c.commands() }.getOrDefault(commands)
                        applyModelSnapshot(loadModelsSettled(c))
                        val sid = sessionId
                        if (sid.isNotBlank()) {
                            models.firstOrNull { it.key == selectedModelKey }?.let { chosen ->
                                runCatching { c.setModel(sid, chosen) }
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                error = t.message ?: "Refresh failed"
            } finally {
                refreshingModels = false
            }
        }
    }

    fun selectModelSource(sourceId: String) {
        if (busy || projectSwitching) return
        activeProviderId = sourceId
        codePrefs.edit().putString("provider_source", sourceId).apply()
        val candidates = models.filter { it.providerID == providerIDForSource(sourceId) }
        val sourcePreferenceKey = codeSourcePreferenceKey(sourceId)
        val preferredKey = codePrefs.getString("model_$sourcePreferenceKey", "").orEmpty()
        val chosen = candidates.firstOrNull { it.key == preferredKey }
            ?: candidates.firstOrNull { it.key == selectedModelKey }
            ?: candidates.firstOrNull()
        if (chosen == null) {
            selectedModelKey = ""
            codePrefs.edit().putString("selected_model", "").apply()
            if (!refreshingModels) refreshModels()
        } else {
            selectedModelKey = chosen.key
            codePrefs.edit()
                .putString("selected_model", chosen.key)
                .putString("model_$sourcePreferenceKey", chosen.key)
                .apply()
            val c = client ?: return
            val sid = sessionId
            if (sid.isNotBlank()) {
                scope.launch {
                    runCatching { c.setModel(sid, chosen) }
                        .onFailure { error = it.message ?: "Could not select model" }
                }
            }
        }
    }

    fun pickModel(model: OpencodeModel) {
        selectedModelKey = model.key
        activeProviderId = providerSourceId(model.providerID)
        val sourcePreferenceKey = codeSourcePreferenceKey(activeProviderId)
        showModelPicker = false
        codePrefs.edit()
            .putString("selected_model", model.key)
            .putString("model_$sourcePreferenceKey", model.key)
            .putString("provider_source", activeProviderId)
            .apply()
        val c = client ?: return
        val sid = sessionId
        if (sid.isBlank()) return
        scope.launch {
            runCatching { c.setModel(sid, model) }
                .onFailure { error = it.message ?: "Could not select model" }
        }
    }

    fun restartRuntimeForConfig() {
        stoppedByUser = false
        scope.launch {
            withContext(Dispatchers.IO) { OpencodeRuntime.stop() }
            OpencodeRuntimeService.start(context)
        }
    }

    fun saveCodeApiProvider(name: String, endpoint: String, apiKey: String, supportsReasoningEffort: Boolean) {
        if (busy || projectSwitching) {
            apiProviderError = "Wait for the current task to finish before changing providers."
            return
        }
        try {
            require(OpencodeConfig.normalizeEndpoint(endpoint) != null) {
                "Enter a valid API base URL. Use HTTPS, or HTTP only for a local/private-network server."
            }
            val saved = apiProviderStore.save(name, endpoint, apiKey, supportsReasoningEffort)
            reloadApiProviders()
            activeProviderId = saved.id
            codePrefs.edit()
                .putString("provider_source", saved.id)
                .apply()
            apiProviderError = null
            error = ""
            showApiProviderSheet = false
            showModelPicker = true
            refreshModels()
        } catch (t: Throwable) {
            apiProviderError = t.message ?: "Could not save this provider."
        }
    }

    fun deleteCodeApiProvider(profile: ApiProviderProfile) {
        if (busy || projectSwitching) return
        apiProviderStore.delete(profile.id)
        OpencodeModelCatalog.forget(context, profile.id)
        reloadApiProviders()
        if (activeProviderId == profile.id) {
            activeProviderId = "opencode"
            selectedModelKey = ""
            codePrefs.edit()
                .putString("provider_source", activeProviderId)
                .putString("selected_model", "")
                .apply()
        }
        error = ""
        showModelPicker = true
        restartRuntimeForConfig()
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
            liveText = null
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

    val activeToolName = messages.lastOrNull { it.role == "assistant" }
        ?.parts
        ?.lastOrNull { it.isActiveTool() }
        ?.name
    val slashQuery = if (prompt.startsWith("/") && !prompt.contains(" ") && !prompt.contains("\n")) prompt.drop(1) else null
    val slashSuggestions = remember(slashQuery, allCommands) {
        if (slashQuery == null) emptyList()
        else allCommands.filter { it.name.startsWith(slashQuery, ignoreCase = true) }
    }

    LaunchedEffect(client, slashQuery, showAgentSettings) {
        val c = client ?: return@LaunchedEffect
        if ((slashQuery != null || showAgentSettings) && commands.isEmpty()) {
            commands = runCatching { c.commands() }.getOrDefault(commands)
        }
    }

    fun openProjects() {
        if (!projectSwitching && !busy) showProjects = true
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            NatterDrawer(
                isCode = true,
                entries = remember(sessions) { sessions.map { HistoryEntry(it.id, it.title, "${it.title} ${it.model} ${it.agent}", it.updated) } },
                selectedId = sessionId,
                onSwitchApp = onBack,
                onClose = { scope.launch { drawerState.close() } },
                newLabel = "New session",
                onNew = {
                    scope.launch { drawerState.close() }
                    if (!busy && client != null) createNewSession()
                },
                sideIcon = Icons.Default.Folder,
                sideLabel = "Projects",
                onSide = { scope.launch { drawerState.close() }; openProjects() },
                onOpen = { id ->
                    sessions.firstOrNull { it.id == id }?.let { selectSession(it) }
                    scope.launch { drawerState.close() }
                },
                statusIcon = Icons.Default.Folder,
                statusTitle = activeProject?.name ?: "Local workspace",
                statusText = when (runtime.phase) {
                    OpencodeRuntimePhase.RUNNING -> "Agent running"
                    OpencodeRuntimePhase.STARTING -> "Agent starting"
                    else -> "Agent stopped"
                },
                statusOn = runtime.phase == OpencodeRuntimePhase.RUNNING,
                onStatus = { scope.launch { drawerState.close() }; openProjects() },
                onSettings = { scope.launch { drawerState.close() }; showSettingsHub = true },
            )
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding(),
        ) {
            Column(Modifier.fillMaxSize()) {
                if (runtime.phase == OpencodeRuntimePhase.RUNNING) {
                    val hasConversationContent = shownMessages.isNotEmpty() || pendingPermissions.isNotEmpty() || busy
                    if (!hasConversationContent) {
                        EmptyChat(CODE_STARTERS, { prompt = it; composerFocus.requestFocus() }, Modifier.weight(1f)) {
                            NatterHero("What should we build?") {
                                Row(
                                    Modifier.clip(CircleShape).background(colors.surfaceVariant).clickable(onClick = ::openProjects).heightIn(min = 44.dp).padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Default.Folder, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(17.dp))
                                    Text(activeProject?.name ?: "Local workspace", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                                    Icon(Icons.Default.ExpandMore, contentDescription = "Change project", tint = colors.onSurfaceVariant, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    } else {
                        val lastAssistantId = shownMessages.lastOrNull()?.takeIf { it.role == "assistant" }?.id
                        val lastMessage = shownMessages.lastOrNull()
                        val assistantShowsActivity = lastMessage?.role == "assistant" &&
                            (lastMessage.parts.isNotEmpty() || lastMessage.text.isNotBlank())
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 12.dp, top = 62.dp, end = 12.dp, bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(
                                items = shownMessages,
                                key = { _, msg -> msg.id.ifBlank { "${msg.role}-${msg.created}-${msg.text.hashCode()}" } },
                            ) { _, message ->
                                CodeMessageCard(
                                    message = message,
                                    active = busy && message.id == lastAssistantId,
                                    writing = message.id == liveText?.messageId,
                                    workspaceDir = activeProject?.directory,
                                    onCopy = {
                                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("NatterCode message", message.text))
                                    },
                                    onCopyCode = { code ->
                                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("NatterCode code", code))
                                    },
                                )
                            }
                            if (busy && !assistantShowsActivity) {
                                item(key = "working") {
                                    CodeWaitingRow(label = activeToolName?.let { toolProgressLabel(it) } ?: "Thinking...")
                                }
                            }
                            items(items = pendingPermissions, key = { "permission-${it.id}" }) { permission ->
                                PermissionCard(permission = permission, onReply = { decision -> replyPermission(permission, decision) })
                            }
                            item(key = "bottom-anchor") {
                                Spacer(Modifier.height(1.dp))
                            }
                        }
                    }
                    if (error.isNotBlank()) {
                        ErrorBanner(
                            message = error,
                            onDismiss = { error = "" },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    if (sliceShowingSlashSuggestions(slashSuggestions, client)) {
                        SlashCommandSuggestions(
                            commands = slashSuggestions,
                            onPick = { command ->
                                prompt = if (command.name.equals("new", true)) "/${command.name}" else "/${command.name} "
                            },
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    CodeComposer(
                        focus = composerFocus,
                        value = prompt,
                        onValueChange = { prompt = it },
                        busy = busy,
                        enabled = client != null && !projectSwitching,
                        modelLabel = selectedModel?.displayName() ?: "Choose model",
                        modelAvailable = selectedModel != null,
                        agent = selectedMode,
                        onOpenModelPicker = { if (client != null) showModelPicker = true },
                        onOpenAgentSettings = { if (client != null) showAgentSettings = true },
                        onSend = { sendPrompt() },
                        onStop = {
                            if (busy && sessionId.isNotBlank()) {
                                scope.launch {
                                    runCatching { client?.interrupt(sessionId) }
                                        .onFailure { error = it.message ?: "Interrupt failed" }
                                }
                            }
                        },
                    )
                } else {
                    RuntimeGate(
                        runtime = runtime,
                        stoppedByUser = stoppedByUser,
                        onStart = {
                            stoppedByUser = false
                            OpencodeRuntimeService.start(context)
                        },
                        onShowLog = { showLog = true; logTick += 1; showRuntimeSheet = true },
                    )
                }
            }
            CodeTopControls(
                modifier = Modifier.align(Alignment.TopCenter),
                onOpenDrawer = { scope.launch { drawerState.open() } },
                runtime = runtime,
                canCreateSession = client != null && !busy,
                menuExpanded = menuExpanded,
                onMenuExpandedChange = { menuExpanded = it },
                onNewSession = { if (!busy) createNewSession() },
                onFiles = { if (!projectSwitching) showWorkspace = true },
                onAgent = { showAgentSettings = true },
                onSettings = { showSettingsHub = true },
                onRefresh = { refreshAll() },
                onStopRuntime = {
                    stoppedByUser = true
                    OpencodeRuntimeService.stop(context)
                },
                onStartRuntime = {
                    stoppedByUser = false
                    OpencodeRuntimeService.start(context)
                },
            )
        }
    }

    // A panel opened from Settings sits on top of it, so going back lands on Settings again.
    val closeAll: (() -> Unit)? = if (!showSettingsHub) null else {
        {
            showSettingsHub = false; showModelPicker = false; showApiProviderSheet = false; showProjects = false
            showWorkspace = false; showAgentSettings = false; showRuntimeSheet = false
        }
    }
    if (showSettingsHub) {
        CodeSettingsPanel(
            model = selectedModel?.displayName() ?: "Choose a model",
            agent = agentModeName(selectedMode),
            project = activeProject?.name ?: "Local workspace",
            runtime = runtime,
            ready = client != null,
            busy = busy || projectSwitching,
            onModels = { showModelPicker = true },
            onAgent = { showAgentSettings = true },
            onProjects = ::openProjects,
            onFiles = { showWorkspace = true },
            onRuntime = { logTick += 1; showRuntimeSheet = true },
            onDismiss = { showSettingsHub = false },
        )
    }

    if (showModelPicker) {
        ModelPanel(
            models = visibleModelOptions.map { it.second },
            selectedModel = selectedModelLabel,
            refreshing = refreshingModels,
            canRefresh = client != null && !projectSwitching && !refreshingModels && !busy,
            onRefresh = { refreshModels() },
            onSelect = { label ->
                visibleModelOptions.firstOrNull { it.second == label }?.first
                    ?.let { key -> visibleModels.firstOrNull { it.key == key } }
                    ?.let { pickModel(it) }
            },
            sources = listOf(ModelSource("opencode", "NatterCode free models", "No laptop needed"), OLLAMA_SOURCE) + apiProviders.asModelSources(),
            activeSourceId = activeProviderId,
            sourcesEnabled = client != null && !busy && !projectSwitching,
            error = error.takeIf { it.isNotBlank() },
            onSelectSource = { sourceId -> selectModelSource(sourceId) },
            onAddProvider = {
                error = ""
                apiProviderError = null
                showApiProviderSheet = true
            },
            onDeleteProvider = { profile -> deleteCodeApiProvider(profile) },
            onDismiss = { showModelPicker = false },
            onCloseAll = closeAll,
        )
    }

    if (showApiProviderSheet) {
        ApiProviderPanel(
            errorMessage = apiProviderError,
            onDismiss = {
                apiProviderError = null
                showApiProviderSheet = false
            },
            onCloseAll = closeAll ?: { showApiProviderSheet = false; showModelPicker = false },
            onSave = { name, endpoint, apiKey, supportsReasoningEffort ->
                saveCodeApiProvider(name, endpoint, apiKey, supportsReasoningEffort)
            },
        )
    }

    if (showProjects) {
        ProjectsPanel(
            treeUri = NatterProjects.treeUri(context),
            treeName = NatterProjects.treeName(context),
            projects = projects,
            activeProject = activeProject,
            enabled = !projectSwitching && !busy,
            onDismiss = { showProjects = false },
            onCloseAll = closeAll,
            onChooseFolder = {
                showProjects = false
                treePicker.launch(null)
            },
            onNewProject = {
                error = ""
                showNewProject = true
            },
            onSwitchProject = { project -> switchProject(project) },
        )
    }

    if (showWorkspace) {
        FilesPanel(
            project = activeProject,
            onDismiss = { showWorkspace = false },
            onCloseAll = closeAll,
            onOpenFile = { file ->
                workspacePreview = file
            },
        )
    }

    workspacePreview?.let { file ->
        FilePreviewDialog(file = file, onDismiss = { workspacePreview = null })
    }

    if (showNewProject) {
        val close = { showNewProject = false; error = "" }
        NatterDialog(
            "New project", close, "Create", { submitNewProject() },
            "Makes a folder in Documents/${NatterProjects.treeName(context).ifBlank { "NatterLM" }} and opens it here.",
            confirmEnabled = newProjectName.isNotBlank() && !projectSwitching,
        ) {
            PanelField(newProjectName, { newProjectName = it.take(60) }, "Name", "My project", onDone = { if (newProjectName.isNotBlank() && !projectSwitching) submitNewProject() })
            if (error.isNotBlank()) PanelNote(error, error = true)
        }
    }

    if (showAgentSettings) {
        AgentPanel(
            modes = modeList,
            selectedAgent = selectedAgent,
            commands = allCommands,
            onSelectMode = { agentId -> pickAgent(agentId) },
            onInsertCommand = { command -> insertCommand(command) },
            onDismiss = { showAgentSettings = false },
            onCloseAll = closeAll,
        )
    }

    if (showRuntimeSheet) {
        RuntimePanel(
            runtime = runtime,
            infoLine = infoLine,
            showLog = showLog,
            logText = logText,
            onDismiss = { showRuntimeSheet = false },
            onCloseAll = closeAll,
            onToggleLog = { showLog = !showLog },
            onRefreshLog = { logTick += 1 },
            onStop = {
                stoppedByUser = true
                OpencodeRuntimeService.stop(context)
            },
            onStart = {
                stoppedByUser = false
                OpencodeRuntimeService.start(context)
            },
        )
    }
}

private fun sliceShowingSlashSuggestions(commands: List<OpencodeCommand>, client: OpencodeClient?): Boolean =
    client != null && commands.isNotEmpty()

private fun providerSourceId(providerID: String): String = when {
    providerID == "ollama" -> ""
    providerID == "opencode" -> "opencode"
    providerID.startsWith("natter-") -> providerID.removePrefix("natter-")
    else -> providerID
}

private fun providerIDForSource(sourceId: String): String = when (sourceId) {
    "opencode" -> "opencode"
    "" -> "ollama"
    else -> "natter-$sourceId"
}

private fun codeSourcePreferenceKey(sourceId: String): String = sourceId.ifBlank { "ollama" }

private fun defaultNatterSourceId(context: Context): String =
    context.getSharedPreferences("natter", Context.MODE_PRIVATE).getString("active_provider_id", "").orEmpty()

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
