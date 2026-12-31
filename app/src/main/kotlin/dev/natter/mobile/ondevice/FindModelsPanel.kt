package dev.natter.mobile.ondevice

import android.text.format.Formatter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.natter.mobile.NatterPanel
import dev.natter.mobile.PanelGroup
import dev.natter.mobile.PanelLabel
import dev.natter.mobile.PanelNote
import dev.natter.mobile.PanelRow
import dev.natter.mobile.PanelSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Search Hugging Face, or open one repository from a pasted link, and pick a file. */
@Composable
internal fun FindModelsPanel(
    memory: Long,
    downloadProblem: String?,
    onDownload: (PhoneModel) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: () -> Unit,
) {
    val context = LocalContext.current
    val downloads by ModelDownloads.states.collectAsState()
    var query by remember { mutableStateOf("") }
    var opened by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<HubRepo>?>(null) }
    var repo by remember { mutableStateOf<HubModel?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableStateOf(0) }

    // A change cancels the question still running, so an outdated answer is never shown.
    LaunchedEffect(query, opened, tries) {
        error = null
        results = null
        repo = null
        if (opened == null && query.isNotBlank()) delay(400)
        val link = opened ?: parseRepoLink(query)
        if (link == null && looksLikeLink(query)) {
            error = "Paste a https://huggingface.co link to a model, or its owner/name. (Code: LINK)"
            return@LaunchedEffect
        }
        try {
            if (link != null) repo = HuggingFace.repo(link) else results = HuggingFace.search(query)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = hubError(failure)
        }
    }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    NatterPanel("Find models", onDismiss, "From Hugging Face, most downloaded first", onCloseAll) {
        PanelSearch(query, { query = it; opened = null }, "Search or paste a link")
        downloadProblem?.let { PanelNote(it, error = true) }
        if (opened != null) PanelGroup { PanelRow("Back to the list", icon = Icons.AutoMirrored.Filled.ArrowBack, onClick = { opened = null }) }
        error?.let {
            PanelNote(it, error = true)
            PanelGroup { PanelRow("Try again", icon = Icons.Default.Refresh, onClick = { tries++ }) }
        }
        val shown = repo
        if (shown != null) {
            PanelLabel(shown.id)
            PanelNote(shown.licence?.let { "Licence: $it" } ?: "No licence given")
            val models = remember(shown, downloads.keys) { hubModels(PhoneModels.known(context), PhoneModels.files(context), downloads.keys, shown) }
            val problems = shown.files.map { hubProblem(shown, it.path, PhoneEngine.runsHere(context, it.path)) }
            problems.filterNotNull().distinct().forEach { PanelNote(it, error = true) }
            if (models.isEmpty()) PanelNote("There is no file here that this app can use. (Code: NO-FILE)")
            else PanelGroup {
                models.forEachIndexed { index, model ->
                    val state = downloads[model.file]
                    val installed = PhoneModels.file(context, model.file).exists()
                    val usable = problems[index] == null
                    PanelRow(
                        model.path.substringAfterLast('/'),
                        subtitle = listOfNotNull(quantisation(model.path), size(model.bytes), shown.licence ?: "No licence given").joinToString(" · ") + "\n" + when {
                            installed -> "Already on this phone"
                            state != null -> downloadText(context, state)
                            !usable -> "Can't be used here"
                            else -> fitFor(model.bytes, memory).label
                        },
                        trailing = { if (usable && !installed && state == null) ModelAction(Icons.Default.Download, "Download ${model.name}") { onDownload(model) } },
                    )
                }
            }
        } else {
            val list = results
            when {
                list == null -> if (error == null) PanelNote("Looking…")
                list.isEmpty() -> PanelNote("Nothing found. Try other words.")
                else -> PanelGroup {
                    list.forEach {
                        PanelRow(
                            it.id,
                            subtitle = "${compact(it.downloads)} downloads · ${it.licence ?: "No licence given"}" + if (it.gated) "\nNeeds an account, can't be downloaded here" else "",
                            opensPanel = true,
                            onClick = { opened = it.id },
                        )
                    }
                }
            }
        }
        PanelNote("Only your search words are sent to Hugging Face. Anyone can upload there, so pick names you trust.")
    }
}

private fun compact(count: Long): String = when {
    count >= 1_000_000 -> "${count / 1_000_000}M"
    count >= 1_000 -> "${count / 1_000}K"
    else -> count.toString()
}

/** The files of a repository as models, each with its name on this phone. The same file keeps the name it already has. */
internal fun hubModels(known: Map<String, PhoneModel>, installed: List<String>, busy: Set<String>, repo: HubModel): List<PhoneModel> {
    // Starters hold their names too, or another file would be taken for one.
    val taken = (installed + busy + known.keys).toMutableSet()
    return repo.files.map { file ->
        val local = known.values.firstOrNull { it.sha256.equals(file.sha256, true) && PhoneEngine.forFile(it.file) == PhoneEngine.forFile(file.path) }?.file
            ?: uniqueName(cleanName(file.path), repo.id.substringBefore('/')) { it in taken }
        taken += local
        PhoneModel(modelName(local), "", true, 0, repo.licence ?: "No licence given", repo.id, repo.commit, local, file.bytes, file.sha256, file.path)
    }
}
