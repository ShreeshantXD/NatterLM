package dev.natter.mobile

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DISCLAIMERS = listOf(
    "AI can make mistakes" to "Replies can be wrong, out of date or unsuitable, even when they sound sure. Check anything important, and don't rely on them alone for medical, legal, financial or safety decisions.",
    "NatterLM is the app, not the model" to "You choose the model. Its replies come from that model or its provider, not from NatterLM, which doesn't write or check them. The provider's own terms, prices and privacy rules apply.",
    "NatterCode acts on your files" to "It can change files and run commands in your project. Look at its changes before you use them, and keep a copy of work you can't lose.",
    "No guarantee" to "NatterLM is free, open-source software. It is provided as it is, without warranty, as far as the law allows. The terms are in the Apache License 2.0.",
    "Independent" to "NatterLM is not made, reviewed or endorsed by OpenCode, Ollama or any model provider. Their names belong to them.",
)

/** Titles and the files in the app's assets. The texts come from scripts/collect-licences.mjs. */
internal val LICENCES = listOf(
    Triple("Source code", "How to get the source of Git and other parts", "licences/source-code.txt"),
    Triple("Android libraries", "AndroidX, Kotlin, OkHttp, PdfBox, jsoup, Jakarta Mail, Bouncy Castle", "licences/android.txt"),
    Triple("LiteRT-LM", "Apache-2.0. Runs models on the phone", "licences/litert.txt"),
    Triple("llama.cpp", "MIT. Runs GGUF models on the phone", "licences/llama.txt"),
    Triple("OpenCode", "MIT. Runs NatterCode", "licences/opencode.txt"),
    Triple("Packages in OpenCode", "Several licences", "licences/opencode-packages.txt"),
    Triple("Git", "GPL-2.0", "licences/git.txt"),
    Triple("Libraries for Git", "curl, OpenSSL, libiconv and others", "licences/git-libraries.txt"),
    Triple("Bun", "MIT, with LGPL parts", "licences/bun.txt"),
    Triple("ripgrep", "MIT or Unlicense", "licences/ripgrep.txt"),
    Triple("Mono icons", "GPL-3.0. Most of the icons", "licences/mono-icons.txt"),
    Triple("DM Sans", "Open Font License 1.1", "font_licenses/dm_sans.txt"),
    Triple("Geist", "Open Font License 1.1", "font_licenses/geist.txt"),
    Triple("Hanken Grotesk", "Open Font License 1.1", "font_licenses/hanken_grotesk.txt"),
    Triple("Inter", "Open Font License 1.1", "font_licenses/inter.txt"),
    Triple("Manrope", "Open Font License 1.1", "font_licenses/manrope.txt"),
    Triple("Plus Jakarta Sans", "Open Font License 1.1", "font_licenses/plus_jakarta_sans.txt"),
)

@Composable
internal fun AboutPanel(onDismiss: () -> Unit, onCloseAll: (() -> Unit)?) {
    val context = LocalContext.current
    var reading by rememberSaveable { mutableStateOf<String?>(null) }
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() }
    NatterPanel("About NatterLM", onDismiss, version?.let { "Version $it" }, onCloseAll) {
        DISCLAIMERS.forEach { (title, text) ->
            PanelLabel(title)
            PanelNote(text)
        }
        PanelLabel("Open-source licences")
        PanelGroup {
            LICENCES.forEach { (title, detail, file) -> PanelRow(title, subtitle = detail, opensPanel = true, onClick = { reading = file }) }
        }
    }
    LICENCES.firstOrNull { it.third == reading }?.let { (title, _, file) ->
        val lines by produceState<List<String>?>(null, file) {
            value = withContext(Dispatchers.IO) { runCatching { readLicence(context, file) }.getOrDefault(listOf("This text could not be opened. It is also in the app's repository.")) }
        }
        NatterPanel(title, { reading = null }, onCloseAll = onCloseAll) {
            SelectionContainer {
                // Some of these texts have thousands of lines, so only the visible ones are built.
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.75f).dp)) {
                    items(lines ?: listOf("Loading…")) { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

private fun readLicence(context: Context, file: String): List<String> = context.assets.open(file).bufferedReader().use { it.readLines() }

/** Below the last reply, once it is finished. */
@Composable
internal fun MistakesNote(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelSmall,
        textAlign = TextAlign.Center,
    )
}
