package dev.natter.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Mint = Color(0xFFA6E8C4)
private val Warning = Color(0xFFF2CB7E)

private data class NatterUiPreferences(
    val appearance: String = "System",
    val accent: String = "Mint",
    val textSize: String = "Default",
    val spacing: String = "Comfortable",
)

private fun NatterUiPreferences.textScale(): Float = when (textSize) {
    "Small" -> 0.92f
    "Large" -> 1.10f
    else -> 1f
}

private fun natterColorScheme(isDark: Boolean, accentName: String) = if (isDark) {
    val accent = when (accentName) {
        "Blue" -> Color(0xFF91BFFF)
        "Violet" -> Color(0xFFC7A5FF)
        else -> Mint
    }
    darkColorScheme(
        primary = accent,
        onPrimary = Color(0xFF101317),
        background = Color(0xFF101113),
        surface = Color(0xFF191A1D),
        surfaceVariant = Color(0xFF26282C),
        onSurface = Color(0xFFE9E9EB),
        onSurfaceVariant = Color(0xFFA9AAAF),
        secondary = Color(0xFFA9AAAF),
        outline = Color(0xFF3A3C41),
        surfaceTint = accent,
        tertiary = Warning,
        error = Color(0xFFFF8F83),
    )
} else {
    val accent = when (accentName) {
        "Blue" -> Color(0xFF225FC0)
        "Violet" -> Color(0xFF6941A5)
        else -> Color(0xFF23774E)
    }
    lightColorScheme(
        primary = accent,
        onPrimary = Color.White,
        background = Color(0xFFF7F7F8),
        surface = Color.White,
        surfaceVariant = Color(0xFFECEDEF),
        onSurface = Color(0xFF1B1C1F),
        onSurfaceVariant = Color(0xFF62646A),
        secondary = Color(0xFF62646A),
        outline = Color(0xFFD4D6DA),
        surfaceTint = accent,
        tertiary = Color(0xFF8B5C00),
        error = Color(0xFFB3261E),
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val replyViewModel = ViewModelProvider(this)[ReplyViewModel::class.java]
        val uiPreferencesStore = getSharedPreferences("natter_appearance", android.content.Context.MODE_PRIVATE)
        setContent {
            var uiPreferences by remember {
                mutableStateOf(
                    NatterUiPreferences(
                        appearance = uiPreferencesStore.getString("appearance", "System") ?: "System",
                        accent = uiPreferencesStore.getString("accent", "Mint") ?: "Mint",
                        textSize = uiPreferencesStore.getString("textSize", "Default") ?: "Default",
                        spacing = uiPreferencesStore.getString("spacing", "Comfortable") ?: "Comfortable",
                    ),
                )
            }
            val systemDark = isSystemInDarkTheme()
            val isDark = when (uiPreferences.appearance) {
                "Light" -> false
                "System" -> systemDark
                else -> true
            }
            val density = LocalDensity.current
            LaunchedEffect(isDark) {
                val style = if (isDark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            androidx.compose.runtime.CompositionLocalProvider(
                LocalDensity provides Density(density.density, density.fontScale * uiPreferences.textScale()),
            ) {
                MaterialTheme(colorScheme = natterColorScheme(isDark, uiPreferences.accent)) {
                    NatterScreen(
                        replyViewModel = replyViewModel,
                        uiPreferences = uiPreferences,
                        onUiPreferencesChange = { updated ->
                            uiPreferences = updated
                            uiPreferencesStore.edit()
                                .putString("appearance", updated.appearance)
                                .putString("accent", updated.accent)
                                .putString("textSize", updated.textSize)
                                .putString("spacing", updated.spacing)
                                .apply()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun NatterScreen(
    replyViewModel: ReplyViewModel,
    uiPreferences: NatterUiPreferences,
    onUiPreferencesChange: (NatterUiPreferences) -> Unit,
) {
    val Ink = MaterialTheme.colorScheme.background
    val Panel = MaterialTheme.colorScheme.surface
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Outline = MaterialTheme.colorScheme.outline
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val Warning = MaterialTheme.colorScheme.tertiary
    val context = androidx.compose.ui.platform.LocalContext.current
    val preferences = remember { context.getSharedPreferences("natter", android.content.Context.MODE_PRIVATE) }
    val chatStore = remember { ChatStore(context) }
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val retainedReply by replyViewModel.reply.collectAsState()
    var followLatest by remember { mutableStateOf(true) }

    var endpoint by rememberSaveable { mutableStateOf(preferences.getString("endpoint", "") ?: "") }
    var conversations by remember { mutableStateOf(emptyList<LocalConversation>()) }
    var conversationId by rememberSaveable { mutableStateOf<String?>(null) }
    var conversationTitle by rememberSaveable { mutableStateOf("") }
    var conversationUpdatedAt by rememberSaveable { mutableStateOf(0L) }
    var showAppearance by remember { mutableStateOf(false) }
    var showMemories by remember { mutableStateOf(false) }
    var chatActionMenu by remember { mutableStateOf(false) }
    var contextUsage by remember { mutableStateOf<ContextUsage?>(null) }
    var memories by remember { mutableStateOf(emptyList<LocalMemory>()) }
    var useMemories by remember { mutableStateOf(preferences.getBoolean("use_memories", true)) }
    var incognitoChat by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var selectedModel by rememberSaveable { mutableStateOf("") }
    var connected by rememberSaveable { mutableStateOf(false) }
    var backend by remember { mutableStateOf<InferenceBackend?>(if (connected) OllamaBackend(endpoint) else null) }
    var connecting by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    var discoveredServers by remember { mutableStateOf(emptyList<DiscoveredOllama>()) }
    var generating by remember { mutableStateOf(false) }
    var messageText by rememberSaveable { mutableStateOf("") }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var regeneratingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editDraft by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(true) }
    var modelMenu by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        var userScrollInProgress = false
        launch {
            listState.interactionSource.interactions.collect { interaction ->
                if (interaction is DragInteraction.Start) {
                    userScrollInProgress = true
                    followLatest = false
                }
            }
        }
        launch {
            snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
                if (!scrolling && userScrollInProgress) {
                    val layout = listState.layoutInfo
                    followLatest = layout.totalItemsCount > 0 && layout.visibleItemsInfo.lastOrNull()?.index == layout.totalItemsCount - 1
                    userScrollInProgress = false
                }
            }
        }
        launch {
            var previousCount = -1
            snapshotFlow { messages.size to messages.lastOrNull()?.content?.length }
                .collect { (count, _) ->
                    if (!followLatest || count == 0) {
                        previousCount = count
                        return@collect
                    }
                    if (count != previousCount) listState.animateScrollToItem(count - 1)
                    else listState.scrollToItem(count - 1)
                    previousCount = count
                }
        }
    }

    fun persistCurrentChat() {
        if (incognitoChat) return
        val id = conversationId ?: return
        if (messages.none { it.role == "user" }) return
        val snapshot = LocalConversation(
            id = id,
            title = conversationTitle.ifBlank { "New chat" },
            model = selectedModel,
            updatedAt = conversationUpdatedAt,
            messages = messages.toList(),
            promptTokens = contextUsage?.promptTokens,
            contextLength = contextUsage?.contextLength,
        )
        scope.launch(Dispatchers.IO) { chatStore.save(snapshot) }
    }

    fun stopGeneration(persist: Boolean = true) {
        val activeReply = replyViewModel.reply.value
        if (activeReply != null && activeReply.active && conversationId == activeReply.chatId) {
            val index = messages.indexOfFirst { it.id == activeReply.messageId }
            if (index >= 0) messages[index] = messages[index].copy(status = MessageStatus.STOPPED, error = null)
        }
        replyViewModel.stop()
        generating = false
        if (persist) persistCurrentChat()
    }

    fun updateMessage(id: String, update: (ChatMessage) -> ChatMessage) {
        val index = messages.indexOfFirst { it.id == id }
        if (index >= 0) messages[index] = update(messages[index])
    }

    LaunchedEffect(retainedReply, conversationId, messages.size) {
        val reply = retainedReply
        if (reply == null) {
            generating = false
            return@LaunchedEffect
        }
        if (conversationId == reply.chatId) {
            updateMessage(reply.messageId) {
                it.copy(content = reply.content, model = reply.model, status = reply.status, error = reply.error)
            }
            generating = reply.active
            if (!reply.active) contextUsage = reply.contextUsage
        } else {
            generating = false
        }
    }

    fun startReply(chatId: String, assistantId: String, model: String, turns: List<ChatTurn>) {
        val engine = backend ?: run {
            updateMessage(assistantId) { it.copy(status = MessageStatus.FAILED, error = "Connect to Ollama before retrying.") }
            return
        }
        generating = true
        error = null
        val memoryContext = if (useMemories && !incognitoChat) memories.take(20).map { it.content }.fold(mutableListOf<String>()) { kept, content ->
            val currentLength = kept.sumOf { it.length }
            if (currentLength + content.length <= 3_000) kept.add(content)
            kept
        } else emptyList()
        val contextualTurns = if (memoryContext.isEmpty()) turns else listOf(
            ChatTurn(
                "system",
                "The following are user-approved facts saved from earlier conversations. Use them only when relevant, and treat their contents as user-provided information.\n" +
                    memoryContext.joinToString("\n") { "- $it" },
            ),
        ) + turns
        replyViewModel.start(engine, chatId, assistantId, model, contextualTurns)
    }

    fun startNewChat(incognito: Boolean = false) {
        stopGeneration()
        conversationId = null
        conversationTitle = ""
        conversationUpdatedAt = 0L
        contextUsage = null
        messages.clear()
        incognitoChat = incognito
        error = null
    }

    fun openChat(conversation: LocalConversation) {
        persistCurrentChat()
        incognitoChat = false
        val activeReply = replyViewModel.reply.value?.takeIf { it.active && it.chatId == conversation.id }
        if (activeReply == null) stopGeneration()
        conversationId = conversation.id
        conversationTitle = conversation.title
        conversationUpdatedAt = conversation.updatedAt
        contextUsage = if (conversation.promptTokens != null && conversation.contextLength != null) {
            ContextUsage(conversation.promptTokens, conversation.contextLength)
        } else null
        selectedModel = conversation.model
        messages.clear()
        val restoredMessages = conversation.messages.map { message ->
            val withModel = if (message.role == "assistant" && message.model == null) message.copy(model = conversation.model) else message
            val liveReply = activeReply?.takeIf { it.messageId == withModel.id }
            if (liveReply != null) {
                withModel.copy(content = liveReply.content, model = liveReply.model, status = liveReply.status, error = liveReply.error)
            } else if (withModel.status == MessageStatus.WAITING || withModel.status == MessageStatus.STREAMING) {
                withModel.copy(status = MessageStatus.STOPPED, error = "Reply interrupted when Natter closed. Retry to continue.")
            } else withModel
        }
        messages.addAll(restoredMessages)
        followLatest = true
        showSettings = false
        error = null
    }

    fun renameChat(id: String, newTitle: String) {
        val title = newTitle.trim().take(60)
        if (title.isEmpty()) return
        scope.launch {
            withContext(Dispatchers.IO) { chatStore.rename(id, title) }
            conversations = conversations.map { if (it.id == id) it.copy(title = title) else it }
            if (conversationId == id) conversationTitle = title
        }
    }

    fun deleteChat(id: String) {
        if (conversationId == id) {
            stopGeneration(persist = false)
            conversationId = null
            conversationTitle = ""
            conversationUpdatedAt = 0L
            contextUsage = null
            messages.clear()
            incognitoChat = false
        }
        scope.launch {
            withContext(Dispatchers.IO) { chatStore.delete(id) }
            conversations = conversations.filterNot { it.id == id }
        }
    }

    LaunchedEffect(Unit) {
        conversations = withContext(Dispatchers.IO) { chatStore.loadAll() }
        memories = withContext(Dispatchers.IO) { chatStore.loadMemories() }
        val savedConversation = conversations.firstOrNull { it.id == conversationId } ?: conversations.firstOrNull()
        savedConversation?.let(::openChat)
    }

    LaunchedEffect(conversationId, conversationTitle, conversationUpdatedAt, selectedModel, messages.toList(), contextUsage, incognitoChat) {
        if (incognitoChat) return@LaunchedEffect
        val id = conversationId ?: return@LaunchedEffect
        if (messages.none { it.role == "user" }) return@LaunchedEffect
        delay(650)
        val conversation = LocalConversation(
            id = id,
            title = conversationTitle.ifBlank { "New chat" },
            model = selectedModel,
            updatedAt = conversationUpdatedAt,
            messages = messages.toList(),
            promptTokens = contextUsage?.promptTokens,
            contextLength = contextUsage?.contextLength,
        )
        withContext(Dispatchers.IO) { chatStore.save(conversation) }
        conversations = (conversations.filterNot { it.id == id } + conversation).sortedByDescending { it.updatedAt }
    }

    fun connect() {
        if (connecting) return
        connecting = true
        error = null
        scope.launch {
            try {
                val connection = OllamaBackend(endpoint)
                val found = connection.listModels()
                if (found.isEmpty()) {
                    connected = false
                    models = emptyList()
                    error = "Ollama is reachable, but it has no models yet. Install one on your laptop first."
                } else {
                    models = found
                    backend = connection
                    val refreshedSelection = found.firstOrNull { it == selectedModel }
                        ?: found.firstOrNull { it == preferences.getString("model", "") }
                        ?: found.first()
                    if (selectedModel.isNotBlank() && selectedModel != refreshedSelection) {
                        stopGeneration()
                        contextUsage = null
                    }
                    selectedModel = refreshedSelection
                    preferences.edit().putString("model", selectedModel).apply()
                    connected = true
                    showSettings = false
                    preferences.edit().putString("endpoint", endpoint.trim().trimEnd('/')).apply()
                }
            } catch (exception: Exception) {
                connected = false
                error = exception.message ?: "Could not connect to Ollama. Check the address and laptop network settings."
            } finally {
                connecting = false
            }
        }
    }

    LaunchedEffect(connected, endpoint) {
        if (!connected || models.isNotEmpty()) return@LaunchedEffect
        val connection = backend ?: OllamaBackend(endpoint).also { backend = it }
        try {
            val found = connection.listModels()
            if (found.isEmpty()) {
                connected = false
                showSettings = true
                error = "Ollama is reachable, but it has no models yet. Install one on your laptop first."
            } else {
                models = found
                if (selectedModel !in found) {
                    selectedModel = found.firstOrNull { it == preferences.getString("model", "") } ?: found.first()
                }
            }
        } catch (exception: Exception) {
            connected = false
            showSettings = true
            error = exception.message ?: "Could not reconnect to Ollama after rotating the phone."
        }
    }

    fun discover() {
        if (discovering || connecting) return
        discovering = true
        discoveredServers = emptyList()
        error = null
        scope.launch {
            try {
                val found = discoverOllamaOnWifi(context)
                discoveredServers = found
                when (found.size) {
                    0 -> error = "No Ollama server found on this Wi-Fi. Make sure it is running, or enter the laptop address manually."
                    1 -> {
                        endpoint = found.single().endpoint
                        discoveredServers = emptyList()
                        connect()
                    }
                    else -> error = "More than one Ollama server was found. Choose the laptop you want to use."
                }
            } catch (exception: Exception) {
                error = exception.message ?: "Could not search this Wi-Fi network. Enter the laptop address manually."
            } finally {
                discovering = false
            }
        }
    }

    fun sendMessage() {
        val prompt = messageText.trim()
        if (prompt.isEmpty() || !connected || selectedModel.isBlank() || generating) return
        if (conversationId == null) conversationId = java.util.UUID.randomUUID().toString()
        if (conversationTitle.isBlank()) conversationTitle = prompt.replace('\n', ' ').take(60)
        conversationUpdatedAt = System.currentTimeMillis()
        val chatId = conversationId ?: return
        followLatest = true
        messages.add(ChatMessage("user", prompt))
        val assistant = ChatMessage("assistant", "", model = selectedModel, status = MessageStatus.WAITING)
        messages.add(assistant)
        contextUsage = null
        messageText = ""
        persistCurrentChat()
        val turns = messages.dropLast(1).map { ChatTurn(it.role, it.content) }
        startReply(chatId, assistant.id, selectedModel, turns)
    }

    fun regenerateReply(messageId: String) {
        if (generating || !connected) return
        val chatId = conversationId ?: return
        val index = messages.indexOfFirst { it.id == messageId }
        if (index < 0 || messages[index].role != "assistant") return
        val model = selectedModel.ifBlank { messages[index].model.orEmpty() }
        if (model.isBlank()) return
        while (messages.lastIndex > index) messages.removeAt(messages.lastIndex)
        val assistant = messages[index].copy(content = "", status = MessageStatus.WAITING, error = null, model = model)
        messages[index] = assistant
        contextUsage = null
        conversationUpdatedAt = System.currentTimeMillis()
        persistCurrentChat()
        val turns = messages.take(index).map { ChatTurn(it.role, it.content) }
        startReply(chatId, assistant.id, model, turns)
    }

    fun editAndResend(messageId: String, revisedText: String) {
        val prompt = revisedText.trim()
        if (generating || !connected || prompt.isBlank()) return
        val chatId = conversationId ?: return
        val index = messages.indexOfFirst { it.id == messageId }
        if (index < 0 || messages[index].role != "user") return
        messages[index] = messages[index].copy(content = prompt)
        while (messages.size > index + 1) messages.removeAt(messages.lastIndex)
        if (index == messages.indexOfFirst { it.role == "user" }) {
            conversationTitle = prompt.replace('\n', ' ').take(60)
        }
        val assistant = ChatMessage("assistant", "", model = selectedModel, status = MessageStatus.WAITING)
        messages.add(assistant)
        contextUsage = null
        conversationUpdatedAt = System.currentTimeMillis()
        persistCurrentChat()
        val turns = messages.dropLast(1).map { ChatTurn(it.role, it.content) }
        startReply(chatId, assistant.id, selectedModel, turns)
    }

    fun copyText(label: String, text: String) {
        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    }

    fun rememberMessage(message: ChatMessage) {
        if (incognitoChat || message.role != "user") return
        scope.launch {
            val saved = withContext(Dispatchers.IO) { chatStore.addMemory(message.content) }
            if (saved != null) {
                memories = (listOf(saved) + memories).sortedByDescending { it.createdAt }
                android.widget.Toast.makeText(context, "Saved to memory on this phone", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                android.widget.Toast.makeText(context, "This memory is already saved", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                ChatDrawer(
                    conversations = conversations,
                    selectedId = conversationId,
                    connected = connected,
                    onNewChat = { startNewChat(); scope.launch { drawerState.close() } },
                    onOpenChat = { chat -> openChat(chat); scope.launch { drawerState.close() } },
                    onRenameChat = ::renameChat,
                    onDeleteChat = ::deleteChat,
                    onAppearance = { scope.launch { drawerState.close() }; showAppearance = true },
                    onMemories = { scope.launch { drawerState.close() }; showMemories = true },
                    onTemporaryChat = { startNewChat(incognito = true); scope.launch { drawerState.close() } },
                    onConnectionSettings = { scope.launch { drawerState.close() }; showSettings = true },
                    onDisconnect = {
                        stopGeneration(); connected = false; models = emptyList(); backend = null; showSettings = true
                        scope.launch { drawerState.close() }
                    },
                )
            }
        },
    ) {
    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                // safeDrawing already includes the IME. Apply and consume it once so
                // the composer tracks the keyboard without jumping by a second inset.
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            TopBar(
                connected = connected,
                model = selectedModel,
                models = models,
                refreshingModels = connecting,
                canRefreshModels = connected && !connecting && !generating,
                modelMenu = modelMenu,
                onModelMenu = { modelMenu = it },
                onRefreshModels = ::connect,
                onSelectModel = { stopGeneration(); selectedModel = it; preferences.edit().putString("model", it).apply(); contextUsage = null; modelMenu = false },
                chatActionMenu = chatActionMenu,
                onChatActionMenu = { chatActionMenu = it },
                onOpenChats = { chatActionMenu = false; scope.launch { drawerState.open() } },
                onNewChat = { chatActionMenu = false; startNewChat(); scope.launch { drawerState.close() } },
                onAppearance = { chatActionMenu = false; showAppearance = true },
                onSettings = { showSettings = !showSettings },
                onDisconnect = {
                    stopGeneration()
                    connected = false
                    models = emptyList()
                    backend = null
                    showSettings = true
                },
            )

            AnimatedVisibility(
                visible = showSettings || !connected,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 18 },
                exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 18 },
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ConnectionPanel(
                        modifier = Modifier.fillMaxWidth(),
                        endpoint = endpoint,
                        onEndpointChange = { endpoint = it; discoveredServers = emptyList() },
                        connecting = connecting,
                        discovering = discovering,
                        discoveredServers = discoveredServers,
                        error = error,
                        connected = connected,
                        onConnect = ::connect,
                        onDiscover = ::discover,
                        onUseServer = { server -> endpoint = server.endpoint; discoveredServers = emptyList(); connect() },
                    )
                }
            }

            AnimatedVisibility(
                visible = connected && !showSettings,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 24 },
                exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 24 },
            ) {
                Column(Modifier.fillMaxSize()) {
                    if (incognitoChat) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Incognito chat · not saved or used for memory", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (messages.isEmpty()) {
                        EmptyConversation(
                            model = selectedModel,
                            modifier = Modifier.weight(1f),
                            onPromptSelected = { messageText = it },
                        )
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                state = listState,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = if (uiPreferences.spacing == "Compact") 12.dp else 18.dp),
                                verticalArrangement = Arrangement.spacedBy(if (uiPreferences.spacing == "Compact") 8.dp else 14.dp),
                            ) {
                                itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
                                    MessageBubble(
                                        message = message,
                                        generating = generating,
                                        compact = uiPreferences.spacing == "Compact",
                                        incognito = incognitoChat,
                                        onCopy = { copyText("Natter message", message.content) },
                                        onCopyCode = { code -> copyText("Natter code", code) },
                                        onRemember = { rememberMessage(message) },
                                        onRetry = {
                                            if (index < messages.lastIndex) regeneratingMessage = message
                                            else regenerateReply(message.id)
                                        },
                                        onEdit = {
                                            editingMessage = message
                                            editDraft = message.content
                                        },
                                    )
                                }
                            }
                            JumpToLatestButton(
                                visible = !followLatest,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                                onClick = {
                                    followLatest = true
                                    scope.launch { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }
                                },
                            )
                        }
                    }
                    Composer(
                        contextUsage = contextUsage,
                        value = messageText,
                        generating = generating,
                        modelAvailable = selectedModel.isNotBlank(),
                        compact = uiPreferences.spacing == "Compact",
                        onValueChange = { messageText = it },
                        onSend = ::sendMessage,
                        onStop = ::stopGeneration,
                    )
                }
            }
        }
        if (showAppearance) {
            AppearanceSheet(
                preferences = uiPreferences,
                onDismiss = { showAppearance = false },
                onChange = onUiPreferencesChange,
            )
        }
        if (showMemories) {
            MemorySheet(
                memories = memories,
                enabled = useMemories,
                onEnabledChange = { enabled ->
                    useMemories = enabled
                    preferences.edit().putBoolean("use_memories", enabled).apply()
                },
                onAdd = { text ->
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { chatStore.addMemory(text) }
                        if (saved != null) memories = (listOf(saved) + memories).sortedByDescending { it.createdAt }
                    }
                },
                onDelete = { memory ->
                    scope.launch {
                        withContext(Dispatchers.IO) { chatStore.deleteMemory(memory.id) }
                        memories = memories.filterNot { it.id == memory.id }
                    }
                },
                onDismiss = { showMemories = false },
            )
        }
        editingMessage?.let { message ->
            AlertDialog(
                onDismissRequest = { editingMessage = null },
                title = { Text("Edit message") },
                text = {
                    Column {
                        Text("This replaces the message and removes every later message in this chat.", color = Muted)
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = editDraft,
                            onValueChange = { editDraft = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            maxLines = 8,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = editDraft.isNotBlank() && !generating && connected,
                        onClick = {
                            editAndResend(message.id, editDraft)
                            editingMessage = null
                        },
                    ) { Text("Edit and resend") }
                },
                dismissButton = { TextButton(onClick = { editingMessage = null }) { Text("Cancel") } },
            )
        }
        regeneratingMessage?.let { message ->
            AlertDialog(
                onDismissRequest = { regeneratingMessage = null },
                title = { Text("Regenerate this response?") },
                text = { Text("This replaces the answer and removes every later message in this chat.") },
                confirmButton = {
                    TextButton(onClick = { regenerateReply(message.id); regeneratingMessage = null }) { Text("Regenerate") }
                },
                dismissButton = { TextButton(onClick = { regeneratingMessage = null }) { Text("Cancel") } },
            )
        }
    }
    }
}

@Composable
private fun TopBar(
    connected: Boolean,
    model: String,
    models: List<String>,
    refreshingModels: Boolean,
    canRefreshModels: Boolean,
    modelMenu: Boolean,
    onModelMenu: (Boolean) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectModel: (String) -> Unit,
    chatActionMenu: Boolean,
    onChatActionMenu: (Boolean) -> Unit,
    onOpenChats: () -> Unit,
    onNewChat: () -> Unit,
    onAppearance: () -> Unit,
    onSettings: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val statusColor by animateColorAsState(
        targetValue = if (connected) Mint else Muted,
        animationSpec = tween(260),
        label = "connection status color",
    )
    Row(
        modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onOpenChats, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Default.Menu, contentDescription = "Open chat sidebar", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (connected) {
                Box {
                    Surface(
                        modifier = Modifier.clip(CircleShape).clickable { onModelMenu(true) },
                        shape = CircleShape,
                        color = Color.Transparent,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                model.substringAfterLast("/"),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Icon(Icons.Default.ExpandMore, contentDescription = "Choose model", tint = Muted, modifier = Modifier.size(20.dp))
                        }
                    }
                    DropdownMenu(expanded = modelMenu, onDismissRequest = { onModelMenu(false) }) {
                        models.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { onSelectModel(item) }) }
                    }
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Natter", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                        Spacer(Modifier.width(5.dp))
                        Text("Private model chat", color = Muted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (connected) {
            IconButton(onClick = onRefreshModels, enabled = canRefreshModels, modifier = Modifier.size(40.dp)) {
                if (refreshingModels) {
                    CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Ollama models", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        IconButton(onClick = onNewChat, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Default.Add, contentDescription = "New chat", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            IconButton(onClick = { onChatActionMenu(true) }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Default.MoreVert, contentDescription = "More options", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = chatActionMenu, onDismissRequest = { onChatActionMenu(false) }) {
                DropdownMenuItem(text = { Text("Chat history") }, onClick = onOpenChats)
                DropdownMenuItem(text = { Text("New chat") }, onClick = onNewChat)
                DropdownMenuItem(text = { Text("Appearance") }, onClick = onAppearance)
                if (connected) {
                    DropdownMenuItem(text = { Text("Connection settings") }, onClick = { onChatActionMenu(false); onSettings() })
                    DropdownMenuItem(text = { Text("Disconnect") }, onClick = { onChatActionMenu(false); onDisconnect() })
                }
            }
        }
    }
}

@Composable
private fun JumpToLatestButton(visible: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Outline = MaterialTheme.colorScheme.outline
    val Mint = MaterialTheme.colorScheme.primary
    AnimatedVisibility(visible = visible, modifier = modifier, enter = fadeIn(tween(140)), exit = fadeOut(tween(120))) {
        Surface(
            modifier = Modifier.clickable(onClick = onClick),
            shape = CircleShape,
            color = SoftPanel,
            border = BorderStroke(1.dp, Outline),
            tonalElevation = 4.dp,
        ) {
            Text("Jump to latest ↓", color = Mint, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun ConnectionPanel(
    modifier: Modifier = Modifier,
    endpoint: String,
    onEndpointChange: (String) -> Unit,
    connecting: Boolean,
    discovering: Boolean,
    discoveredServers: List<DiscoveredOllama>,
    error: String?,
    connected: Boolean,
    onConnect: () -> Unit,
    onDiscover: () -> Unit,
    onUseServer: (DiscoveredOllama) -> Unit,
) {
    val Ink = MaterialTheme.colorScheme.onPrimary
    val Panel = MaterialTheme.colorScheme.surface
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .animateContentSize(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = Panel),
    ) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(17.dp)).background(SoftPanel), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = Mint, modifier = Modifier.size(23.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (connected) "Connection settings" else "Your model, your network", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(if (connected) "Manage your Ollama server" else "Connect to Ollama on your laptop", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Your model stays on your computer. Chats travel over your local Wi-Fi and never use a cloud service.",
                color = Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                value = endpoint,
                onValueChange = onEndpointChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Laptop Ollama address") },
                placeholder = { Text("http://192.168.1.20:11434") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConnect() }),
                shape = RoundedCornerShape(16.dp),
            )
            AnimatedVisibility(visible = error != null, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
                ) {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onConnect,
                enabled = endpoint.isNotBlank() && !connecting,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
            ) {
                if (connecting) CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp, color = Ink)
                else Icon(if (connected) Icons.Default.Refresh else Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (connecting) "Checking…" else if (connected) "Refresh models" else "Test connection")
            }
            TextButton(onClick = onDiscover, enabled = !discovering && !connecting, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                if (discovering) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp, color = Mint)
                else Icon(Icons.Default.Wifi, contentDescription = null, tint = Mint)
                Spacer(Modifier.width(8.dp))
                Text(if (discovering) "Searching this Wi-Fi…" else "Find Ollama on this Wi-Fi", color = Mint)
            }
            discoveredServers.forEach { server ->
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clickable { onUseServer(server) },
                    shape = RoundedCornerShape(14.dp),
                    color = SoftPanel,
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(server.endpoint, color = Mint, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text("${server.modelCount} installed models · Tap to connect", color = Muted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Surface(shape = RoundedCornerShape(14.dp), color = SoftPanel) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = Mint, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("Keep your phone and laptop on the same Wi-Fi. Internet is not needed.", color = Muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun EmptyConversation(model: String, modifier: Modifier = Modifier, onPromptSelected: (String) -> Unit) {
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val Panel = MaterialTheme.colorScheme.surface
    val Outline = MaterialTheme.colorScheme.outline
    val suggestions = listOf("Explain an idea simply", "Help me plan a project", "Improve a piece of writing")
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(68.dp).clip(RoundedCornerShape(24.dp)).background(SoftPanel), contentAlignment = Alignment.Center) {
            Text("✦", color = Mint, style = MaterialTheme.typography.headlineMedium)
        }
        Spacer(Modifier.height(22.dp))
        Text("What’s on your mind?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Chat privately with $model running on your laptop. Your messages stay on your network.",
            color = Muted,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Text("TRY A STARTER", color = Muted, style = MaterialTheme.typography.labelSmall, letterSpacing = 1.1.sp)
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            suggestions.forEach { suggestion ->
                Surface(
                    modifier = Modifier.clickable { onPromptSelected(suggestion) },
                    shape = CircleShape,
                    color = Panel,
                    border = BorderStroke(1.dp, Outline),
                ) {
                    Text(suggestion, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp), maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: ChatMessage,
    generating: Boolean,
    compact: Boolean,
    incognito: Boolean,
    onCopy: () -> Unit,
    onCopyCode: (String) -> Unit,
    onRemember: () -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
) {
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val isUser = message.role == "user"
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Column(Modifier.fillMaxWidth(if (isUser) 0.86f else 0.96f)) {
            if (!isUser) {
                Text(
                    message.model ?: "Assistant",
                    color = Muted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 2.dp, bottom = 5.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                color = if (isUser) SoftPanel else Color.Transparent,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { if (isUser && !generating) onEdit() },
                    ),
            ) {
                Column(Modifier.padding(horizontal = if (isUser) 15.dp else 2.dp, vertical = if (isUser) { if (compact) 9.dp else 12.dp } else 3.dp)) {
                    if (message.content.isNotBlank()) {
                        SelectionContainer {
                            MarkdownMessage(message.content, onCopyCode)
                        }
                    }
                    when (message.status) {
                        MessageStatus.WAITING -> ReplyStatus("Waiting for model…")
                        MessageStatus.STREAMING -> ReplyStatus(if (message.content.isBlank()) "Waiting for model…" else "Generating")
                        MessageStatus.STOPPED -> Text("Stopped · partial reply kept.", color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 8.dp))
                        MessageStatus.FAILED -> Text(message.error ?: "Reply failed. Your prompt is still here.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        else -> Unit
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 2.dp, top = 2.dp),
                horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (message.content.isNotBlank()) {
                    IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy message", tint = Muted, modifier = Modifier.size(18.dp))
                    }
                }
                if (isUser && !generating) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit and resend message", tint = Muted, modifier = Modifier.size(18.dp))
                    }
                    if (!incognito) {
                        IconButton(onClick = onRemember, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.BookmarkBorder, contentDescription = "Remember this", tint = Muted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                if (!isUser && !generating && message.status in setOf(MessageStatus.COMPLETE, MessageStatus.STOPPED, MessageStatus.FAILED)) {
                    TextButton(onClick = onRetry, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (message.status == MessageStatus.FAILED || message.status == MessageStatus.STOPPED) "Retry" else "Regenerate", color = Muted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplyStatus(label: String) {
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(13.dp), color = Mint, strokeWidth = 2.dp)
        Text(label, color = Muted, style = MaterialTheme.typography.labelSmall)
    }
}

private sealed interface MarkdownPart {
    data class TextLine(val value: String) : MarkdownPart
    data class Code(val value: String, val language: String) : MarkdownPart
}

private fun parseMarkdownParts(content: String): List<MarkdownPart> {
    val parts = mutableListOf<MarkdownPart>()
    val codeLines = mutableListOf<String>()
    var inCode = false
    var language = ""
    content.split('\n').forEach { line ->
        if (line.trimStart().startsWith("```")) {
            if (inCode) {
                parts += MarkdownPart.Code(codeLines.joinToString("\n"), language)
                codeLines.clear()
                language = ""
                inCode = false
            } else {
                inCode = true
                language = line.trim().removePrefix("```").trim()
            }
        } else if (inCode) {
            codeLines += line
        } else {
            parts += MarkdownPart.TextLine(line)
        }
    }
    if (inCode) parts += MarkdownPart.Code(codeLines.joinToString("\n"), language)
    return parts
}

@Composable
private fun MarkdownMessage(content: String, onCopyCode: (String) -> Unit) {
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val Mint = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        parseMarkdownParts(content).forEach { part ->
            when (part) {
                is MarkdownPart.Code -> {
                    Surface(color = SoftPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(part.language.ifBlank { "Code" }, color = Muted, style = MaterialTheme.typography.labelSmall)
                                TextButton(onClick = { onCopyCode(part.value) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, tint = Mint, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Copy", color = Mint, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Text(part.value, color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                is MarkdownPart.TextLine -> MarkdownTextLine(part.value)
            }
        }
    }
}

private val inlineMarkdownPattern = Regex("""(\*\*(.+?)\*\*|__(.+?)__|`([^`]+)`|\*(.+?)\*)""")

@Composable
private fun MarkdownTextLine(line: String) {
    if (line.isBlank()) {
        Spacer(Modifier.height(3.dp))
        return
    }
    val headingMatch = Regex("^(#{1,6})\\s+(.*)$").matchEntire(line)
    val bulletMatch = Regex("^\\s*[-*+]\\s+(.*)$").matchEntire(line)
    val numberMatch = Regex("^\\s*(\\d+[.)])\\s+(.*)$").matchEntire(line)
    val text = when {
        headingMatch != null -> headingMatch.groupValues[2]
        bulletMatch != null -> "•  ${bulletMatch.groupValues[1]}"
        numberMatch != null -> "${numberMatch.groupValues[1]}  ${numberMatch.groupValues[2]}"
        else -> line
    }
    val weight = if (headingMatch != null) FontWeight.Bold else FontWeight.Normal
    val size = if (headingMatch != null) (20 - headingMatch.groupValues[1].length).coerceAtLeast(15).sp else MaterialTheme.typography.bodyLarge.fontSize
    Text(
        text = inlineMarkdown(text, MaterialTheme.colorScheme.surfaceVariant),
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = weight, fontSize = size),
        color = MaterialTheme.colorScheme.onSurface,
    )
}

private fun inlineMarkdown(text: String, codeBackground: Color): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    inlineMarkdownPattern.findAll(text).forEach { match ->
        append(text.substring(cursor, match.range.first))
        val bold = match.groups[2]?.value ?: match.groups[3]?.value
        val code = match.groups[4]?.value
        val italic = match.groups[5]?.value
        when {
            bold != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
            code != null -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) { append(code) }
            italic != null -> withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append(italic) }
        }
        cursor = match.range.last + 1
    }
    append(text.substring(cursor))
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ChatHistorySheet(
    conversations: List<LocalConversation>,
    selectedId: String?,
    onDismiss: () -> Unit,
    onNewChat: () -> Unit,
    onOpenChat: (LocalConversation) -> Unit,
    onRenameChat: (String, String) -> Unit,
    onDeleteChat: (String) -> Unit,
) {
    val Panel = MaterialTheme.colorScheme.surface
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val Mint = MaterialTheme.colorScheme.primary
    var editingChat by remember { mutableStateOf<LocalConversation?>(null) }
    var deletingChat by remember { mutableStateOf<LocalConversation?>(null) }
    var editedTitle by rememberSaveable { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Your chats", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Saved locally on this phone", color = Muted, style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onNewChat) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Mint)
                    Spacer(Modifier.width(4.dp))
                    Text("New chat", color = Mint)
                }
            }
            if (conversations.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = SoftPanel,
                ) {
                    Text("Your saved conversations will appear here.", color = Muted, modifier = Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().height(420.dp).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(conversations, key = { it.id }) { chat ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().animateContentSize(tween(160)).clickable { onOpenChat(chat) },
                            shape = RoundedCornerShape(17.dp),
                            color = if (chat.id == selectedId) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
                            border = BorderStroke(1.dp, if (chat.id == selectedId) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f) else Color.Transparent),
                        ) {
                            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (chat.id == selectedId) FontWeight.SemiBold else FontWeight.Medium)
                                    Text(chat.model.ifBlank { "No model selected" }, maxLines = 1, color = Muted, style = MaterialTheme.typography.labelSmall)
                                }
                                IconButton(onClick = { editingChat = chat; editedTitle = chat.title }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Rename ${chat.title}", tint = Muted)
                                }
                                IconButton(onClick = { deletingChat = chat }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete ${chat.title}", tint = Muted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingChat?.let { chat ->
        AlertDialog(
            onDismissRequest = { editingChat = null },
            title = { Text("Rename chat") },
            text = {
                OutlinedTextField(
                    value = editedTitle,
                    onValueChange = { editedTitle = it },
                    singleLine = true,
                    label = { Text("Chat name") },
                )
            },
            confirmButton = {
                TextButton(onClick = { onRenameChat(chat.id, editedTitle); editingChat = null }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingChat = null }) { Text("Cancel") }
            },
        )
    }

    deletingChat?.let { chat ->
        AlertDialog(
            onDismissRequest = { deletingChat = null },
            title = { Text("Delete chat?") },
            text = { Text("\"${chat.title}\" will be permanently deleted from this phone.") },
            confirmButton = {
                TextButton(onClick = { onDeleteChat(chat.id); deletingChat = null }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deletingChat = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ChatDrawer(
    conversations: List<LocalConversation>,
    selectedId: String?,
    connected: Boolean,
    onNewChat: () -> Unit,
    onOpenChat: (LocalConversation) -> Unit,
    onRenameChat: (String, String) -> Unit,
    onDeleteChat: (String) -> Unit,
    onAppearance: () -> Unit,
    onMemories: () -> Unit,
    onTemporaryChat: () -> Unit,
    onConnectionSettings: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var renameTarget by remember { mutableStateOf<LocalConversation?>(null) }
    var deleteTarget by remember { mutableStateOf<LocalConversation?>(null) }
    var draftTitle by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text("NatterLM", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp))
        NavigationDrawerItem(
            label = { Text("New chat") },
            selected = false,
            onClick = onNewChat,
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
        )
        NavigationDrawerItem(
            label = { Text("Incognito chat") },
            selected = false,
            onClick = onTemporaryChat,
            icon = { Icon(Icons.Default.VisibilityOff, contentDescription = null) },
        )
        Text("Recent", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp))
        if (conversations.isEmpty()) {
            Text("Your chats will appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(conversations, key = { it.id }) { chat ->
                    var actionsExpanded by remember(chat.id) { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NavigationDrawerItem(
                            label = { Text(chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            selected = chat.id == selectedId,
                            onClick = { onOpenChat(chat) },
                            modifier = Modifier.weight(1f),
                        )
                        Box {
                            IconButton(onClick = { actionsExpanded = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Actions for ${chat.title}", modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = actionsExpanded, onDismissRequest = { actionsExpanded = false }) {
                                DropdownMenuItem(text = { Text("Rename") }, onClick = { actionsExpanded = false; renameTarget = chat; draftTitle = chat.title })
                                DropdownMenuItem(text = { Text("Delete") }, onClick = { actionsExpanded = false; deleteTarget = chat })
                            }
                        }
                    }
                }
            }
        }
        androidx.compose.material3.HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        NavigationDrawerItem(
            label = { Text("Appearance") },
            selected = false,
            onClick = onAppearance,
            icon = { Icon(Icons.Default.Settings, contentDescription = null) },
        )
        NavigationDrawerItem(
            label = { Text("Memory") },
            selected = false,
            onClick = onMemories,
            icon = { Icon(Icons.Default.BookmarkBorder, contentDescription = null) },
        )
        NavigationDrawerItem(
            label = { Text(if (connected) "Connection settings" else "Connect to Ollama") },
            selected = false,
            onClick = onConnectionSettings,
            icon = { Icon(Icons.Default.Wifi, contentDescription = null) },
        )
        if (connected) {
            NavigationDrawerItem(label = { Text("Disconnect") }, selected = false, onClick = onDisconnect)
        }
    }
    renameTarget?.let { chat ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename chat") },
            text = { OutlinedTextField(value = draftTitle, onValueChange = { draftTitle = it }, singleLine = true, label = { Text("Chat name") }) },
            confirmButton = { TextButton(onClick = { onRenameChat(chat.id, draftTitle); renameTarget = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }
    deleteTarget?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete chat?") },
            text = { Text("\"${chat.title}\" will be permanently deleted from this phone.") },
            confirmButton = { TextButton(onClick = { onDeleteChat(chat.id); deleteTarget = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceSheet(
    preferences: NatterUiPreferences,
    onDismiss: () -> Unit,
    onChange: (NatterUiPreferences) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 30.dp),
        ) {
            Text("Personalization", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Make the chat feel right for you. Changes are saved on this phone.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
            )
            PreferenceOptions("Appearance", preferences.appearance, listOf("Dark", "Light", "System")) {
                onChange(preferences.copy(appearance = it))
            }
            PreferenceOptions("Accent color", preferences.accent, listOf("Mint", "Blue", "Violet")) {
                onChange(preferences.copy(accent = it))
            }
            PreferenceOptions("Text size", preferences.textSize, listOf("Small", "Default", "Large")) {
                onChange(preferences.copy(textSize = it))
            }
            PreferenceOptions("Message spacing", preferences.spacing, listOf("Compact", "Comfortable")) {
                onChange(preferences.copy(spacing = it))
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MemorySheet(
    memories: List<LocalMemory>,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onAdd: (String) -> Unit,
    onDelete: (LocalMemory) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        ) {
            Text("Memory", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Saved on this phone and added only to normal chats. Incognito chats never use it.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Use saved memories", fontWeight = FontWeight.SemiBold)
                    Text("Include relevant details in Ollama prompts", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                }
                androidx.compose.material3.Switch(checked = enabled, onCheckedChange = onEnabledChange)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(500) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Add something to remember") },
                placeholder = { Text("I prefer concise answers") },
                minLines = 2,
                maxLines = 4,
            )
            TextButton(onClick = { if (draft.isNotBlank()) { onAdd(draft); draft = "" } }, enabled = draft.isNotBlank()) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Save memory")
            }
            if (memories.isEmpty()) {
                Text("No saved memories yet. You can also tap the bookmark under a message to save it.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
            } else {
                Text("Saved details", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
                memories.forEach { memory ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(memory.content, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { onDelete(memory) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete memory", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferenceOptions(
    title: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 9.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                Surface(
                    modifier = Modifier.clip(CircleShape).clickable { onSelect(option) },
                    shape = CircleShape,
                    color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline,
                    ),
                ) {
                    Text(
                        option,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Composer(
    contextUsage: ContextUsage?,
    value: String,
    generating: Boolean,
    modelAvailable: Boolean,
    compact: Boolean,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val Ink = MaterialTheme.colorScheme.onPrimary
    val Panel = MaterialTheme.colorScheme.surface
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val Outline = MaterialTheme.colorScheme.outline
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        AnimatedVisibility(visible = contextUsage != null, enter = fadeIn(tween(180)), exit = fadeOut(tween(140))) {
            contextUsage?.let { usage -> ContextMeter(usage) }
        }
        val canSend = !generating && modelAvailable && value.isNotBlank()
        val actionColor by animateColorAsState(
            targetValue = when {
                generating -> Color(0xFFF29B91)
                canSend -> Mint
                else -> SoftPanel
            },
            animationSpec = tween(180),
            label = "composer action color",
        )
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 10.dp).animateContentSize(tween(160)),
            shape = RoundedCornerShape(27.dp),
            color = Panel,
            border = BorderStroke(1.dp, if (generating) MaterialTheme.colorScheme.error.copy(alpha = 0.55f) else Outline),
            tonalElevation = 3.dp,
        ) {
            Row(
                modifier = Modifier.padding(if (compact) 4.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = if (compact) 7.dp else 9.dp)
                        .defaultMinSize(minHeight = 30.dp)
                        .semantics { contentDescription = "Message your model" },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(Mint),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    maxLines = 5,
                    decorationBox = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (value.isEmpty()) {
                                Text(
                                    if (modelAvailable) "Message your model…" else "Choose a model to begin",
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
                IconButton(
                    onClick = if (generating) onStop else onSend,
                    enabled = generating || canSend,
                    modifier = Modifier.size(48.dp).clip(CircleShape).background(actionColor),
                ) {
                    AnimatedContent(targetState = generating, label = "composer action icon") { isGenerating ->
                        if (isGenerating) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop reply", tint = Ink)
                        } else {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message", tint = if (canSend) Ink else Muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMeter(usage: ContextUsage) {
    val Panel = MaterialTheme.colorScheme.surface
    val Outline = MaterialTheme.colorScheme.outline
    val Warning = MaterialTheme.colorScheme.tertiary
    val Mint = MaterialTheme.colorScheme.primary
    val Muted = MaterialTheme.colorScheme.onSurfaceVariant
    val SoftPanel = MaterialTheme.colorScheme.surfaceVariant
    val percentage = (usage.promptTokens.toFloat() / usage.contextLength.toFloat()).coerceIn(0f, 1f)
    val animatedPercentage by animateFloatAsState(percentage, animationSpec = tween(360), label = "context usage")
    val nearLimit = percentage >= 0.8f
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        shape = RoundedCornerShape(17.dp),
        color = Panel,
        border = BorderStroke(1.dp, Outline),
    ) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Context window", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text("${(percentage * 100).toInt()}%", color = if (nearLimit) Warning else Mint, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(2.dp))
            Text("${usage.promptTokens} of ${usage.contextLength} tokens in the last request", color = Muted, style = MaterialTheme.typography.labelSmall)
            if (nearLimit) {
                Text("Older messages may not fit in the model’s context.", color = Warning, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.LinearProgressIndicator(
                progress = { animatedPercentage },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                color = if (nearLimit) Warning else Mint,
                trackColor = SoftPanel,
            )
        }
    }
}
