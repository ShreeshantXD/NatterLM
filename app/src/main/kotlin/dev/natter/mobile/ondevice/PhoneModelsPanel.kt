package dev.natter.mobile.ondevice

import android.app.ActivityManager
import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.natter.mobile.NatterDialog
import dev.natter.mobile.NatterPanel
import dev.natter.mobile.PanelGroup
import dev.natter.mobile.PanelLabel
import dev.natter.mobile.PanelNote
import dev.natter.mobile.PanelRow
import dev.natter.mobile.PanelSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android reports a bit less memory than the phone is sold with. */
internal fun hasMemoryFor(ramGb: Int, totalBytes: Long): Boolean = totalBytes >= ramGb * 0.85 * (1L shl 30)

@Composable
internal fun PhoneModelsPanel(
    activeModel: String?,
    busy: Boolean,
    gpu: Boolean,
    onGpuChange: (Boolean) -> Unit,
    onUse: (String) -> Unit,
    onDownload: () -> Unit,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads by ModelDownloads.states.collectAsState()
    var installed by remember { mutableStateOf(emptyList<Pair<String, Long>>()) }
    var known by remember { mutableStateOf(emptyMap<String, PhoneModel>()) }
    var used by remember { mutableStateOf(0L) }
    var changes by remember { mutableStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var askMobileData by remember { mutableStateOf<PhoneModel?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var finding by remember { mutableStateOf(false) }
    val starters = remember { PhoneModels.starters(context) }
    val memory = remember { ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem }
    LaunchedEffect(downloads.keys, changes) {
        withContext(Dispatchers.IO) {
            ModelDownloads.restore(context)
            installed = PhoneModels.installed(context).map { it to PhoneModels.file(context, it).length() }
            known = PhoneModels.known(context)
            used = PhoneModels.bytesUsed(context)
        }
    }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    fun name(file: String) = known[file]?.name ?: modelName(file)
    fun start(model: PhoneModel, mobileDataAllowed: Boolean = false) {
        problem = ModelDownloads.spaceProblem(context, model)
        if (problem != null) return
        if (!mobileDataAllowed && ModelDownloads.onMobileData(context)) askMobileData = model
        else {
            onDownload()
            ModelDownloads.start(context, model, mobileDataAllowed)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            onDownload()
            problem = ModelDownloads.add(context, uri)
        }
    }

    NatterPanel("Models on this phone", onDismiss, "Private, and work without internet", onCloseAll) {
        problem?.let { PanelNote(it, error = true) }
        if (installed.isNotEmpty()) {
            PanelLabel("My models")
            PanelGroup {
                installed.forEach { (file, bytes) ->
                    PanelRow(
                        name(file),
                        subtitle = (if (file == activeModel) "In use" else "Ready. Tap to use") + " · ${size(bytes)}" +
                            known[file]?.licence?.let { " · $it" }.orEmpty() + if (PhoneModels.takesTools(context, file)) "" else " · Chat only, no tools",
                        chosen = file == activeModel,
                        trailing = { ModelAction(Icons.Default.Delete, "Delete ${name(file)}", !busy) { deleting = file } },
                        onClick = if (!busy) ({ onUse(file) }) else null,
                    )
                }
            }
        }
        val ready = installed.map { it.first }.toSet()
        val loading = downloads.filterKeys { it !in ready }
        if (loading.isNotEmpty()) {
            PanelLabel("Getting ready")
            PanelGroup {
                loading.forEach { (file, state) ->
                    PanelRow(
                        name(file),
                        subtitle = downloadText(context, state),
                        trailing = {
                            Row {
                                if (!state.local) {
                                    if (state.active) ModelAction(Icons.Default.Pause, "Pause ${name(file)}", state.phase != DownloadPhase.CHECKING) { ModelDownloads.pause(context, file) }
                                    else ModelAction(Icons.Default.PlayArrow, "Resume ${name(file)}", file in known) { known[file]?.let { start(it) } }
                                }
                                ModelAction(Icons.Default.Close, "Cancel ${name(file)}") { ModelDownloads.cancel(context, file) }
                            }
                        },
                    )
                    LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth(), gapSize = 0.dp, drawStopIndicator = {})
                }
            }
        }
        val offered = starters.filter { it.file !in ready && it.file !in downloads }
        if (offered.isNotEmpty()) {
            PanelLabel("Good ones to start with")
            PanelGroup {
                offered.forEach { model ->
                    PanelRow(
                        model.name,
                        subtitle = (if (hasMemoryFor(model.ramGb, memory)) model.note else "Needs ${model.ramGb} GB memory, may not run here") + "\n${size(model.bytes)} · ${model.licence}",
                        trailing = { ModelAction(Icons.Default.Download, "Download ${model.name}") { start(model) } },
                    )
                }
            }
        }
        PanelGroup {
            PanelRow("Find more models", subtitle = "Search Hugging Face or paste a link", icon = Icons.Default.Search, opensPanel = true, onClick = { problem = null; finding = true })
            PanelRow("Add a file from this phone", subtitle = ".gguf or .litertlm", icon = Icons.Default.Add, onClick = { problem = null; picker.launch(arrayOf("*/*")) })
        }
        if (used > 0) PanelNote("Models use ${size(used)} on this phone.")
        PanelLabel("Speed")
        PanelGroup { PanelSwitchRow("Use the graphics chip", "Experimental. Can be faster, but some phones then write nonsense", gpu, onGpuChange) }
        PanelNote("Chats with these models stay on this phone. Web search, when it is on, still uses the internet. Models are downloaded from Hugging Face.")
    }
    if (finding) FindModelsPanel(memory, problem, { start(it) }, { finding = false; problem = null }, onCloseAll ?: onDismiss)
    askMobileData?.let { model ->
        NatterDialog(
            "Use mobile data?", { askMobileData = null }, "Download", { askMobileData = null; start(model, mobileDataAllowed = true) },
            "${model.name} is ${size(model.bytes)}. You aren't on Wi-Fi, so this may cost money.",
        )
    }
    deleting?.let { file ->
        NatterDialog(
            "Delete this model?", { deleting = null }, "Delete",
            { deleting = null; scope.launch { withContext(Dispatchers.IO) { PhoneModels.delete(context, file) }; changes++; onChanged() } },
            "${name(file)} will be removed from this phone. Your chats stay. You can get it again later.", destructive = true,
        )
    }
}

@Composable
internal fun ModelAction(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(40.dp)) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** For screens that only need to know whether there is anything to chat with. */
internal fun hasPhoneModel(context: Context): Boolean = PhoneModels.files(context).isNotEmpty()
