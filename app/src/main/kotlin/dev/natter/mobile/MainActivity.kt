package dev.natter.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF111416)
private val Panel = Color(0xFF1B2022)
private val SoftPanel = Color(0xFF242B2D)
private val Mint = Color(0xFF9BE7C3)
private val Muted = Color(0xFFA5B0AD)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Mint,
                    onPrimary = Ink,
                    background = Ink,
                    surface = Panel,
                    onSurface = Color(0xFFEAF0EE),
                    secondary = Muted,
                    error = Color(0xFFFF8F83),
                ),
            ) {
                NatterScreen()
            }
        }
    }
}

private data class Message(val role: String, val content: String)

@Composable
private fun NatterScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val preferences = remember { context.getSharedPreferences("natter", android.content.Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<Message>() }
    val listState = rememberLazyListState()

    var endpoint by rememberSaveable { mutableStateOf(preferences.getString("endpoint", "") ?: "") }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var backend by remember { mutableStateOf<InferenceBackend?>(null) }
    var selectedModel by rememberSaveable { mutableStateOf("") }
    var connected by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    var discoveredServers by remember { mutableStateOf(emptyList<DiscoveredOllama>()) }
    var generating by remember { mutableStateOf(false) }
    var generationJob by remember { mutableStateOf<Job?>(null) }
    var activeGenerationId by remember { mutableStateOf(0) }
    var messageText by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(true) }
    var modelMenu by remember { mutableStateOf(false) }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    fun stopGeneration() {
        activeGenerationId += 1
        generationJob?.cancel()
        generationJob = null
        generating = false
        if (messages.lastOrNull()?.let { it.role == "assistant" && it.content.isBlank() } == true) {
            messages.removeAt(messages.lastIndex)
        }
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
                    error = "Ollama is reachable, but it has no models yet. Install one on your laptop first."
                } else {
                    models = found
                    backend = connection
                    selectedModel = found.firstOrNull { it == selectedModel } ?: found.first()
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
        if (prompt.isEmpty() || !connected || generating) return
        messages.add(Message("user", prompt))
        messages.add(Message("assistant", ""))
        messageText = ""
        generating = true
        error = null
        val turns = messages.dropLast(1).map { ChatTurn(it.role, it.content) }
        val requestId = activeGenerationId + 1
        activeGenerationId = requestId
        generationJob = scope.launch {
            try {
                backend?.streamChat(selectedModel, turns) { token ->
                    withContext(Dispatchers.Main.immediate) {
                        if (requestId == activeGenerationId && connected && messages.isNotEmpty()) {
                            val last = messages.lastIndex
                            if (messages[last].role == "assistant") {
                                messages[last] = messages[last].copy(content = messages[last].content + token)
                            }
                        }
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                if (requestId == activeGenerationId) {
                    error = exception.message ?: "The reply stopped unexpectedly."
                    if (messages.lastOrNull()?.let { it.role == "assistant" && it.content.isBlank() } == true) {
                        messages.removeAt(messages.lastIndex)
                    }
                }
            } finally {
                if (requestId == activeGenerationId) {
                    generating = false
                    generationJob = null
                }
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(WindowInsets.navigationBars.asPaddingValues()),
        ) {
            TopBar(
                connected = connected,
                model = selectedModel,
                models = models,
                modelMenu = modelMenu,
                onModelMenu = { modelMenu = it },
                onSelectModel = { stopGeneration(); selectedModel = it; modelMenu = false },
                onSettings = { showSettings = !showSettings },
                onDisconnect = {
                    stopGeneration()
                    connected = false
                    models = emptyList()
                    backend = null
                    messages.clear()
                    showSettings = true
                },
            )

            if (showSettings || !connected) {
                ConnectionPanel(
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

            if (connected && !showSettings) {
                if (messages.isEmpty()) {
                    EmptyConversation(model = selectedModel, modifier = Modifier.weight(1f))
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        state = listState,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        itemsIndexed(messages) { _, message -> MessageBubble(message) }
                        if (generating) item { Text("Thinking…", color = Muted, style = MaterialTheme.typography.labelMedium) }
                    }
                }
                Composer(
                    value = messageText,
                    generating = generating,
                    onValueChange = { messageText = it },
                    onSend = ::sendMessage,
                    onStop = ::stopGeneration,
                )
            } else if (!connected) {
                EmptyConversation(model = "", modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TopBar(
    connected: Boolean,
    model: String,
    models: List<String>,
    modelMenu: Boolean,
    onModelMenu: (Boolean) -> Unit,
    onSelectModel: (String) -> Unit,
    onSettings: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(Mint), contentAlignment = Alignment.Center) {
                Text("n", color = Ink, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(11.dp))
            Column {
                Text("Natter", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (connected) Mint else Muted))
                    Spacer(Modifier.width(6.dp))
                    Text(if (connected) "LOCAL CONNECTION" else "PRIVATE MODEL CHAT", color = Muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (connected) {
                Box {
                    TextButton(onClick = { onModelMenu(true) }) {
                        Text(model.substringAfterLast("/").substringBefore(":"), color = Mint, maxLines = 1)
                    }
                    DropdownMenu(expanded = modelMenu, onDismissRequest = { onModelMenu(false) }) {
                        models.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { onSelectModel(item) }) }
                    }
                }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Connection settings", tint = Muted) }
                IconButton(onClick = onDisconnect) { Icon(Icons.Default.Close, contentDescription = "Disconnect", tint = Muted) }
            }
        }
    }
}

@Composable
private fun ConnectionPanel(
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
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Panel),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(if (connected) "Connection" else "Connect to your laptop", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Your model stays on Ollama. Natter sends chats over your local Wi-Fi; it does not use a cloud service.",
                color = Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(18.dp))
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
            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onConnect,
                enabled = endpoint.isNotBlank() && !connecting,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
            ) {
                if (connecting) CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp, color = Ink)
                else Icon(if (connected) Icons.Default.Refresh else Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (connecting) "Checking…" else if (connected) "Refresh models" else "Connect")
            }
            TextButton(onClick = onDiscover, enabled = !discovering && !connecting, modifier = Modifier.fillMaxWidth()) {
                if (discovering) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp, color = Mint)
                else Text("Find Ollama on this Wi-Fi", color = Mint)
                if (discovering) {
                    Spacer(Modifier.width(8.dp))
                    Text("Searching…", color = Mint)
                }
            }
            discoveredServers.forEach { server ->
                TextButton(onClick = { onUseServer(server) }, modifier = Modifier.fillMaxWidth()) {
                    Text("${server.endpoint} · ${server.modelCount} models", color = Mint, maxLines = 1)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Keep both devices on the same Wi-Fi. No internet is needed for chats.", color = Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun EmptyConversation(model: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(58.dp).clip(RoundedCornerShape(20.dp)).background(SoftPanel), contentAlignment = Alignment.Center) {
            Text("✳", color = Mint, style = MaterialTheme.typography.headlineMedium)
        }
        Spacer(Modifier.height(20.dp))
        Text(if (model.isBlank()) "Your model stays yours." else "Start a conversation", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(
            if (model.isBlank()) "Connect to Ollama on your laptop over local Wi-Fi."
            else "Chatting with $model on your local network.",
            color = Muted,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun MessageBubble(message: Message) {
    val isUser = message.role == "user"
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Surface(
            color = if (isUser) SoftPanel else Panel,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = if (isUser) 6.dp else 20.dp, bottomStart = if (isUser) 20.dp else 6.dp),
            modifier = Modifier.fillMaxWidth(if (isUser) 0.86f else 0.94f),
        ) {
            Text(
                text = message.content.ifBlank { "…" },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun Composer(
    value: String,
    generating: Boolean,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text("Message your model…", color = Muted) },
            maxLines = 5,
            enabled = !generating,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
            shape = RoundedCornerShape(22.dp),
        )
        Spacer(Modifier.width(8.dp))
        val canSend = !generating && value.isNotBlank()
        IconButton(
            onClick = if (generating) onStop else onSend,
            enabled = generating || canSend,
            modifier = Modifier.size(52.dp).clip(CircleShape).background(if (generating || canSend) Mint else SoftPanel),
        ) {
            if (generating) {
                Icon(Icons.Default.Stop, contentDescription = "Stop reply", tint = Ink)
            } else {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message", tint = if (canSend) Ink else Muted)
            }
        }
    }
}
