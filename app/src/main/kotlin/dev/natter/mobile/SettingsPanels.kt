package dev.natter.mobile

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.natter.mobile.agent.DEFAULT_WEB_TOOLS_PROMPT
import dev.natter.mobile.ondevice.ON_DEVICE_ID
import dev.natter.mobile.online.FreeLimitNote
import dev.natter.mobile.online.SERVICE_PRESETS
import dev.natter.mobile.online.openLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SettingsPanel(
    model: String,
    ollamaStatus: String,
    memoryStatus: String,
    canDisconnect: Boolean,
    onModels: () -> Unit,
    onOllama: () -> Unit,
    onPhoneModels: () -> Unit,
    onAppearance: () -> Unit,
    onMemory: () -> Unit,
    instructionsStatus: String,
    onInstructions: () -> Unit,
    onUsage: () -> Unit,
    chatCount: Int,
    onPlugins: () -> Unit,
    onTasks: () -> Unit,
    onFiles: () -> Unit,
    onCleanup: () -> Unit,
    onAbout: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    NatterPanel("Settings", onDismiss) {
        PanelGroup {
            PanelRow("Models", subtitle = model.ifBlank { "Choose a model" }, icon = Icons.Default.Memory, opensPanel = true, onClick = onModels)
            PanelRow("Models on this phone", subtitle = "Download, use and delete", icon = Icons.Default.PhoneAndroid, opensPanel = true, onClick = onPhoneModels)
            PanelRow("Ollama", subtitle = ollamaStatus, icon = Icons.Default.Laptop, opensPanel = true, onClick = onOllama)
        }
        PanelGroup {
            PanelRow("Plugins", subtitle = "Alarms, calendar, email, contacts and GitHub", icon = Icons.Outlined.Extension, opensPanel = true, onClick = onPlugins)
            PanelRow("Scheduled tasks", subtitle = "What the AI does by itself", icon = Icons.Outlined.Schedule, opensPanel = true, onClick = onTasks)
            PanelRow("Files", subtitle = "Slides, PDFs and more from your chats", icon = Icons.Outlined.Folder, opensPanel = true, onClick = onFiles)
        }
        PanelGroup {
            PanelRow("Appearance", subtitle = "Theme, text and font", icon = Icons.Default.Palette, opensPanel = true, onClick = onAppearance)
            PanelRow("Memory", subtitle = memoryStatus, icon = Icons.Default.Bookmark, opensPanel = true, onClick = onMemory)
            PanelRow("Instructions", subtitle = instructionsStatus, icon = Icons.Default.Tune, opensPanel = true, onClick = onInstructions)
            PanelRow("Usage", subtitle = "How much your chats used", icon = Icons.Outlined.BarChart, opensPanel = true, onClick = onUsage)
        }
        if (chatCount > 0) PanelGroup {
            PanelRow("Clean up chats", subtitle = "Let AI find chats you don't need", icon = Icons.Outlined.CleaningServices, opensPanel = true, onClick = onCleanup)
        }
        PanelGroup {
            PanelRow("About", subtitle = "AI limits, licences and source code", icon = Icons.Default.Info, opensPanel = true, onClick = onAbout)
        }
        if (canDisconnect) PanelGroup {
            PanelRow("Disconnect", icon = Icons.Default.PowerSettingsNew, destructive = true, onClick = onDisconnect)
        }
    }
}

@Composable
internal fun OllamaPanel(
    endpoint: String,
    onEndpointChange: (String) -> Unit,
    connecting: Boolean,
    discovering: Boolean,
    discoveredServers: List<DiscoveredOllama>,
    error: String?,
    connected: Boolean,
    modelCount: Int,
    onConnect: () -> Unit,
    onDiscover: () -> Unit,
    onUseServer: (DiscoveredOllama) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    val context = LocalContext.current
    NatterPanel(
        "Ollama", onDismiss, "Models running on your laptop", onCloseAll,
        footer = { PanelButton(if (connected) "Refresh models" else "Connect", onConnect, enabled = endpoint.isNotBlank(), loading = connecting) },
    ) {
        PanelGroup {
            PanelRow(
                if (connecting) "Connecting…" else if (connected) "Connected" else "Not connected",
                subtitle = if (connected) "$modelCount model${if (modelCount == 1) "" else "s"} ready" else "Enter the address, or search this Wi-Fi",
                trailing = { StatusDot(connected, 10.dp) },
            )
        }
        if (error != null) PanelNote(error, error = true)
        PanelField(
            endpoint, onEndpointChange, "Laptop address", "http://192.168.1.20:11434",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            onDone = onConnect,
        )
        PanelLabel("On this Wi-Fi")
        PanelGroup {
            discoveredServers.forEach { server ->
                PanelRow(server.endpoint, subtitle = "${server.modelCount} models installed", icon = Icons.Default.Laptop, enabled = !connecting, onClick = { onUseServer(server) })
            }
            PanelRow(
                if (discovering) "Searching…" else "Find my laptop",
                icon = Icons.Default.Wifi,
                enabled = !discovering && !connecting,
                trailing = { if (discovering) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) },
                onClick = onDiscover,
            )
        }
        val address = remember { phoneWifiAddress(context) }
        PanelNote("Keep your phone and laptop on the same Wi-Fi. Chats never leave your network." + address?.let { " This phone's address is $it." }.orEmpty())
    }
}

/** Shown instead of an empty chat until there is a model to talk to. */
@Composable
internal fun SetupScreen(onOllama: () -> Unit, onApiKey: () -> Unit, modifier: Modifier = Modifier, onPhone: (() -> Unit)? = null, onFreeModels: () -> Unit, mark: @Composable () -> Unit) {
    EmptyChat(emptyList(), {}, modifier) {
        NatterHero("Connect a model", subtitle = "Natter works with the models you choose.", mark = mark) {
            PanelGroup {
                if (onPhone != null) PanelRow("Run one on this phone", subtitle = "Free and private, works without internet", icon = Icons.Default.PhoneAndroid, opensPanel = true, onClick = onPhone)
                PanelRow("Free online models", subtitle = "Sign in with OpenRouter, no key to type", icon = Icons.Default.Public, opensPanel = true, onClick = onFreeModels)
                PanelRow("Add an API key", subtitle = "From any OpenAI-compatible provider", icon = Icons.Default.Cloud, opensPanel = true, onClick = onApiKey)
                PanelRow("Use Ollama", subtitle = "Free and private, on your Wi-Fi", icon = Icons.Default.Laptop, opensPanel = true, onClick = onOllama)
            }
            PanelNote("AI can make mistakes. Replies come from the model you choose, not from NatterLM.")
        }
    }
}

/** The Ollama panel with its own connection, for screens outside the chat. Saves the address once it works. */
@Composable
internal fun OllamaSetupPanel(onConnected: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var endpoint by rememberSaveable { mutableStateOf("") }
    var connecting by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    var servers by remember { mutableStateOf(emptyList<DiscoveredOllama>()) }
    var error by remember { mutableStateOf<String?>(null) }
    fun connect(address: String) {
        if (connecting) return
        connecting = true
        error = null
        scope.launch {
            try {
                if (OllamaBackend(address).listModels().isEmpty()) error = "Ollama is reachable, but it has no models yet. Install one on your laptop first."
                else {
                    context.getSharedPreferences("natter", Context.MODE_PRIVATE).edit().putString("endpoint", address.trim().trimEnd('/')).apply()
                    onConnected()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                error = plainError(exception)
            } finally {
                connecting = false
            }
        }
    }
    OllamaPanel(
        endpoint, { endpoint = it }, connecting, discovering, servers, error, connected = false, modelCount = 0,
        onConnect = { connect(endpoint) },
        onDiscover = {
            discovering = true
            error = null
            scope.launch {
                try {
                    servers = discoverOllamaOnWifi(context)
                    if (servers.isEmpty()) error = "No Ollama server found on this Wi-Fi. Make sure it is running, or enter the laptop address manually."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    error = exception.message ?: "Could not search this Wi-Fi network. Enter the laptop address manually."
                } finally {
                    discovering = false
                }
            }
        },
        onUseServer = { endpoint = it.endpoint; connect(it.endpoint) },
        onDismiss = onDismiss,
        onCloseAll = null,
    )
}

@Composable
internal fun AppearancePanel(
    preferences: NatterUiPreferences,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
    onChange: (NatterUiPreferences) -> Unit,
) {
    NatterPanel("Appearance", onDismiss, onCloseAll = onCloseAll) {
        PanelLabel("Theme")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemeTile("Auto", Color.Black, Color(0xFF2A2F35), preferences.theme == "Default") { onChange(preferences.copy(theme = "Default")) }
            ThemeTile("Light", Color.White, Color(0xFFDDE3E8), preferences.theme == "Light") { onChange(preferences.copy(theme = "Light")) }
            ThemeTile("Dark", Color(0xFF191A1D), Color(0xFF43474E), preferences.theme == "Dark") { onChange(preferences.copy(theme = "Dark")) }
        }
        PanelNote("Auto follows your phone's light or dark setting.")
        PanelLabel("Text size")
        PanelChoices(listOf("Small", "Default", "Large").map { it to it }, preferences.textSize) { onChange(preferences.copy(textSize = it)) }
        PanelLabel("Message spacing")
        PanelChoices(listOf("Compact", "Comfortable").map { it to it }, preferences.spacing) { onChange(preferences.copy(spacing = it)) }
        PanelLabel("Font")
        PanelGroup {
            NATTER_FONT_OPTIONS.forEach { font ->
                PanelRow(font, chosen = font == preferences.font, fontFamily = natterFontFamily(font), onClick = { onChange(preferences.copy(font = font)) })
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.ThemeTile(label: String, page: Color, bar: Color, chosen: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.weight(1f).clip(shape).clickable(role = Role.RadioButton, onClick = onClick).semantics { selected = chosen },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.fillMaxWidth().height(84.dp).clip(shape).background(page).border(2.dp, if (chosen) colors.primary else colors.outline, shape).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(Modifier.align(Alignment.End).fillMaxWidth(0.55f).height(9.dp).background(Color(0xFF1D9BF0), RoundedCornerShape(5.dp)))
            Box(Modifier.fillMaxWidth().height(9.dp).background(bar, RoundedCornerShape(5.dp)))
            Box(Modifier.fillMaxWidth(0.7f).height(9.dp).background(bar, RoundedCornerShape(5.dp)))
        }
        Text(
            label,
            Modifier.padding(vertical = 8.dp),
            color = if (chosen) colors.onSurface else colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
internal fun MemoryPanel(
    memories: List<LocalMemory>,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onAdd: (String) -> Unit,
    onEdit: (LocalMemory, String) -> Unit,
    onDelete: (LocalMemory) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    var editing by remember { mutableStateOf<LocalMemory?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    NatterPanel(
        "Memory", onDismiss, onCloseAll = onCloseAll,
        footer = { PanelButton("Save memory", { onAdd(draft); draft = "" }, enabled = draft.isNotBlank()) },
    ) {
        PanelGroup { PanelSwitchRow("Use memories", "Natter remembers lasting facts by itself, never in incognito", enabled, onEnabledChange) }
        PanelField(draft, { draft = it.take(500) }, "Add a memory", "I prefer short answers", minLines = 2, maxLines = 4)
        PanelLabel("Saved")
        if (memories.isEmpty()) {
            PanelNote("Nothing saved yet. Tell Natter something about you, or tap the bookmark under a message.")
        } else PanelGroup {
            memories.forEach { memory ->
                PanelRow(memory.content.take(300), trailing = {
                    IconButton(onClick = { onDelete(memory) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete memory", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }, onClick = { editing = memory })
            }
        }
        PanelNote("Memories are stored on this phone. Tap one to change it. The ones that may help are sent to the model you chat with.")
    }
    editing?.let { memory ->
        var text by rememberSaveable(memory.id) { mutableStateOf(memory.content) }
        NatterDialog(
            "Edit memory", { editing = null }, "Save", { onEdit(memory, text); editing = null },
            confirmEnabled = text.isNotBlank() && text.trim() != memory.content,
        ) { PanelField(text, { text = it.take(500) }, "Memory", minLines = 2, maxLines = 6) }
    }
}

@Composable
internal fun InstructionsPanel(
    customPrompt: String,
    webToolsEnabled: Boolean,
    webToolsPromptOverride: String,
    style: PersonalityPreset,
    liteMode: Boolean,
    onSave: (String, String, PersonalityPreset, Boolean) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    var customDraft by rememberSaveable(customPrompt) { mutableStateOf(customPrompt) }
    var webDraft by rememberSaveable(webToolsPromptOverride) { mutableStateOf(webToolsPromptOverride.ifBlank { DEFAULT_WEB_TOOLS_PROMPT }) }
    var styleDraft by rememberSaveable(style) { mutableStateOf(style) }
    var liteDraft by rememberSaveable(liteMode) { mutableStateOf(liteMode) }
    var showWebPrompt by remember { mutableStateOf(false) }
    val builtInWebPrompt = webDraft.trim() == DEFAULT_WEB_TOOLS_PROMPT.trim()
    NatterPanel(
        "Instructions", onDismiss, "Sent to the model with every chat", onCloseAll,
        footer = {
            PanelButtonPair(
                { PanelButton("Clear", { customDraft = ""; webDraft = DEFAULT_WEB_TOOLS_PROMPT }, it, PanelButtonKind.QUIET) },
                { PanelButton("Save", { onSave(customDraft, if (builtInWebPrompt) "" else webDraft.trim(), styleDraft, liteDraft) }, it) },
            )
        },
    ) {
        PanelField(customDraft, { customDraft = it.take(4_000) }, "Your instructions", "Be concise and explain trade-offs.", minLines = 4, maxLines = 8)
        PanelLabel("Reply style")
        PanelGroup { PersonalityPreset.entries.forEach { PanelRow(it.label, subtitle = it.summary, chosen = it == styleDraft, onClick = { styleDraft = it }) } }
        PanelGroup { PanelSwitchRow("Lite mode", "Sends only your messages: no instructions, memories, web search or tools", liteDraft) { liteDraft = it } }
        PanelGroup {
            PanelRow(
                "Web search prompt",
                subtitle = if (builtInWebPrompt) "Using the built-in prompt" else "Using your own prompt",
                icon = Icons.Default.Public,
                trailing = {
                    Icon(
                        if (showWebPrompt) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (showWebPrompt) "Hide prompt" else "Show prompt",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                onClick = { showWebPrompt = !showWebPrompt },
            )
        }
        if (showWebPrompt) {
            PanelField(webDraft, { webDraft = it.take(6_000) }, "Web search prompt", minLines = 5, maxLines = 12)
            if (!builtInWebPrompt) PanelButton("Use the built-in prompt", { webDraft = DEFAULT_WEB_TOOLS_PROMPT }, kind = PanelButtonKind.QUIET)
        }
        PanelNote(
            if (webToolsEnabled) "Web search is on, so today's date and the web search prompt are sent too."
            else "Web search is off, so its prompt isn't sent.",
        )
    }
}

internal data class ModelSource(val id: String, val name: String, val detail: String, val profile: ApiProviderProfile? = null)

internal val OLLAMA_SOURCE = ModelSource("", "Ollama on laptop", "Private, on your Wi-Fi")

internal val PHONE_SOURCE = ModelSource(ON_DEVICE_ID, "On this phone", "Private, works without internet")

internal fun List<ApiProviderProfile>.asModelSources() = map { ModelSource(it.id, it.name, it.endpoint, it) }

@Composable
internal fun ModelPanel(
    models: List<String>,
    selectedModel: String,
    refreshing: Boolean,
    canRefresh: Boolean,
    onRefresh: () -> Unit,
    onSelect: (String) -> Unit,
    sources: List<ModelSource>,
    activeSourceId: String,
    sourcesEnabled: Boolean,
    error: String?,
    onSelectSource: (String) -> Unit,
    onAddProvider: () -> Unit,
    onSignIn: () -> Unit,
    onDeleteProvider: (ApiProviderProfile) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
    onPhoneModels: (() -> Unit)? = null,
    thinking: @Composable () -> Unit = {},
) {
    var pendingDeletion by remember { mutableStateOf<ApiProviderProfile?>(null) }
    var query by rememberSaveable(activeSourceId) { mutableStateOf("") }
    val shown = remember(models, query) { models.filter { it.contains(query.trim(), ignoreCase = true) } }
    NatterPanel(
        "Models", onDismiss, onCloseAll = onCloseAll,
        action = {
            IconButton(onClick = onRefresh, enabled = canRefresh) {
                if (refreshing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Refresh, contentDescription = "Refresh models", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) {
        if (error != null) PanelNote(error, error = true)
        if (models.size > 5) PanelSearch(query, { query = it }, "Search models")
        when {
            models.isEmpty() -> PanelNote(if (refreshing) "Loading models…" else "No models yet. Pick a source below, or tap refresh.")
            shown.isEmpty() -> PanelNote("Nothing matches. Try another word.")
            else -> PanelGroup {
                // A provider can list hundreds of models, so only the visible rows are built.
                LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    items(shown, key = { it }) { model -> PanelRow(model, chosen = model == selectedModel, onClick = { onSelect(model) }) }
                }
            }
        }
        if (onPhoneModels != null && activeSourceId == ON_DEVICE_ID) PanelGroup {
            PanelRow("Get more models", icon = Icons.Default.Add, opensPanel = true, onClick = onPhoneModels)
        }
        sources.firstOrNull { it.id == activeSourceId }?.profile?.takeIf { it.freeOnly }?.let { FreeLimitNote(it) }
        thinking()
        PanelLabel("Source")
        PanelGroup {
            sources.forEach { source ->
                PanelRow(
                    source.name,
                    subtitle = source.detail,
                    icon = when {
                        source.profile != null -> Icons.Default.Cloud
                        source.id == ON_DEVICE_ID -> Icons.Default.PhoneAndroid
                        else -> Icons.Default.Laptop
                    },
                    enabled = sourcesEnabled,
                    chosen = source.id == activeSourceId,
                    trailing = {
                        source.profile?.let { profile ->
                            IconButton(onClick = { pendingDeletion = profile }, enabled = sourcesEnabled) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove ${source.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            }
                        }
                    },
                    onClick = { onSelectSource(source.id) },
                )
            }
            PanelRow("Add API provider", icon = Icons.Default.Add, enabled = sourcesEnabled, onClick = onAddProvider)
            PanelRow("Sign in with OpenRouter", subtitle = "Free online models", icon = Icons.Default.Public, enabled = sourcesEnabled, opensPanel = true, onClick = onSignIn)
        }
    }
    pendingDeletion?.let { provider ->
        NatterDialog(
            "Remove ${provider.name}?", { pendingDeletion = null }, "Remove",
            { onDeleteProvider(provider); pendingDeletion = null },
            "This deletes its address and API key from this phone.", destructive = true,
        )
    }
}

@Composable
internal fun ThinkingSection(controls: ThinkingControls, loading: Boolean, effort: String?, onChange: (String?) -> Unit) {
    if (!controls.supported && !loading) return
    PanelLabel("Thinking")
    if (loading) {
        PanelNote("Checking what this model supports…")
        return
    }
    PanelChoices(listOf<Pair<String?, String>>(null to "Default") + controls.options.map { it.value to it.label }, effort, onSelect = onChange)
    PanelNote("How long the model reasons before it replies. Default means: ${controls.defaultLabel.replaceFirstChar(Char::lowercase)}.")
}

@Composable
internal fun ApiProviderPanel(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
    onSave: (name: String, endpoint: String, apiKey: String, supportsReasoningEffort: Boolean) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var endpoint by rememberSaveable { mutableStateOf("") }
    // Not saveable: the key must not be written into the saved screen state.
    var apiKey by remember { mutableStateOf("") }
    var supportsReasoningEffort by rememberSaveable { mutableStateOf(false) }
    var presetName by rememberSaveable { mutableStateOf("Other") }
    val preset = SERVICE_PRESETS.firstOrNull { it.name == presetName }
    val context = LocalContext.current
    NatterPanel(
        "Add API provider", onDismiss, "Works with any OpenAI-compatible service", onCloseAll,
        footer = {
            PanelButton("Save and load models", { onSave(name, endpoint, apiKey, supportsReasoningEffort) }, enabled = name.isNotBlank() && endpoint.isNotBlank())
        },
    ) {
        PanelChoices((SERVICE_PRESETS.map { it.name } + "Other").map { it to it }, presetName) { chosen ->
            presetName = chosen
            val picked = SERVICE_PRESETS.firstOrNull { it.name == chosen }
            name = picked?.name.orEmpty()
            endpoint = picked?.endpoint.orEmpty()
            // A key typed for one service must not be saved for another.
            apiKey = ""
        }
        if (preset != null) PanelGroup { PanelRow("Get a key", subtitle = "Opens ${preset.name} in your browser", icon = Icons.Default.Public, onClick = { openLink(context, preset.keysUrl) }) }
        PanelField(name, { name = it.take(60) }, "Name", "OpenRouter", keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
        PanelField(
            endpoint, { endpoint = it.take(400) }, "Base URL", "https://api.example.com/v1",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
        )
        PanelField(
            apiKey, { apiKey = it.take(500) }, "API key", "Optional for local servers", password = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        )
        PanelGroup {
            PanelSwitchRow("Supports thinking levels", "Turn on only if the service accepts reasoning_effort", supportsReasoningEffort) { supportsReasoningEffort = it }
        }
        if (errorMessage != null) PanelNote(errorMessage, error = true)
        PanelNote("Your messages and files go to this provider when you use it. The key stays encrypted on this phone.")
    }
}

private val CONTEXT_CHOICES = listOf(0 to "Auto") + listOf(2, 4, 8, 16, 32, 64).map { it * 1_024 to "${it}K" }

@Composable
internal fun ContextPanel(
    model: String,
    usage: ContextUsage?,
    contextWindow: Int,
    onContextWindowChange: (Int) -> Unit,
    compactedMessageCount: Int,
    compacting: Boolean,
    compactionError: String?,
    canCompact: Boolean,
    contextTrackingSupported: Boolean,
    onCompact: () -> Unit,
    onDismiss: () -> Unit,
) {
    NatterPanel(
        "Context", onDismiss, model.ifBlank { "No model chosen" },
        footer = if (!contextTrackingSupported) null else {
            { PanelButton(if (compacting) "Summarising…" else "Summarise older messages now", onCompact, enabled = canCompact, loading = compacting) }
        },
    ) {
        if (!contextTrackingSupported) {
            PanelNote("Natter can't show or change the context of this model. In a long chat it may no longer see your oldest messages.")
            return@NatterPanel
        }
        ContextMeter(usage)
        PanelLabel("Context length")
        PanelChoices(CONTEXT_CHOICES, contextWindow, onSelect = onContextWindowChange)
        PanelNote("Longer context remembers more of the chat but uses more laptop memory.")
        PanelNote("At ${(AUTO_COMPACTION_THRESHOLD * 100).toInt()}% Natter summarises older messages for the model. You still see them all.")
        if (compactedMessageCount > 0) PanelNote("$compactedMessageCount earlier messages are summarised.")
        if (compactionError != null) PanelNote(compactionError, error = true)
    }
}

@Composable
internal fun ContextMeter(usage: ContextUsage?) {
    val colors = MaterialTheme.colorScheme
    val fraction = usage?.let { (it.promptTokens.toFloat() / it.contextLength).coerceIn(0f, 1f) }
    PanelGroup {
        Column(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(fraction?.let { "${(it * 100).toInt()}%" } ?: "–", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
            LinearProgressIndicator(
                progress = { fraction ?: 0f },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = if ((fraction ?: 0f) >= AUTO_COMPACTION_THRESHOLD) colors.tertiary else colors.primary,
                trackColor = colors.surfaceContainerHighest,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            Text(
                usage?.let { "%,d of %,d tokens used in this chat".format(it.promptTokens, it.contextLength) } ?: "Shown after the next reply",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
