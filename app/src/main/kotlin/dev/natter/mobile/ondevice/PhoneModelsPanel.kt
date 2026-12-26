package dev.natter.mobile.ondevice

import android.app.ActivityManager
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
    var installed by remember { mutableStateOf(emptyList<String>()) }
    var used by remember { mutableStateOf(0L) }
    var changes by remember { mutableStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var askMobileData by remember { mutableStateOf<PhoneModel?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val starters = remember { PhoneModels.starters(context) }
    val memory = remember { ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem }
    LaunchedEffect(downloads.keys, changes) {
        withContext(Dispatchers.IO) {
            ModelDownloads.restore(context)
            installed = PhoneModels.installed(context)
            used = PhoneModels.bytesUsed(context)
        }
    }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    fun start(model: PhoneModel, mobileDataAllowed: Boolean = false) {
        problem = ModelDownloads.spaceProblem(context, model)
        if (problem != null) return
        if (!mobileDataAllowed && ModelDownloads.onMobileData(context)) askMobileData = model
        else {
            onDownload()
            ModelDownloads.start(context, model, mobileDataAllowed)
        }
    }

    NatterPanel("Models on this phone", onDismiss, "Private, and work without internet", onCloseAll) {
        problem?.let { PanelNote(it, error = true) }
        PanelGroup {
            starters.forEach { model ->
                val state = downloads[model.file]
                val ready = model.file in installed
                PanelRow(
                    model.name,
                    subtitle = when {
                        ready -> if (model.file == activeModel) "In use · ${size(model.bytes)}" else "Ready. Tap to use · ${size(model.bytes)}"
                        state != null -> downloadText(context, state)
                        else -> (if (hasMemoryFor(model.ramGb, memory)) model.note else "Needs ${model.ramGb} GB memory, may not run here") + "\n${size(model.bytes)} · ${model.licence}"
                    },
                    chosen = if (ready) model.file == activeModel else null,
                    trailing = {
                        Row {
                            when {
                                ready -> Action(Icons.Default.Delete, "Delete ${model.name}", !busy) { deleting = model.file }
                                state == null -> Action(Icons.Default.Download, "Download ${model.name}") { start(model) }
                                else -> {
                                    if (state.active) Action(Icons.Default.Pause, "Pause ${model.name}", state.phase != DownloadPhase.CHECKING) { ModelDownloads.pause(context, model) }
                                    else Action(Icons.Default.PlayArrow, "Resume ${model.name}") { start(model) }
                                    Action(Icons.Default.Close, "Cancel ${model.name}") { ModelDownloads.cancel(context, model) }
                                }
                            }
                        }
                    },
                    onClick = if (ready && !busy) ({ onUse(model.file) }) else null,
                )
                if (state != null && !ready) LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth(), gapSize = 0.dp, drawStopIndicator = {})
            }
        }
        if (used > 0) PanelNote("Models use ${size(used)} on this phone.")
        PanelLabel("Speed")
        PanelGroup { PanelSwitchRow("Use the graphics chip", "Experimental. Can be faster, but some phones then write nonsense", gpu, onGpuChange) }
        PanelNote("Chats with these models stay on this phone. Web search, when it is on, still uses the internet. Models are downloaded from Hugging Face.")
    }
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
            "${starters.firstOrNull { it.file == file }?.name ?: file} will be removed from this phone. Your chats stay. You can download it again.", destructive = true,
        )
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(40.dp)) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** For screens that only need to know whether there is anything to chat with. */
internal fun hasPhoneModel(context: Context): Boolean = PhoneModels.installed(context).isNotEmpty()
