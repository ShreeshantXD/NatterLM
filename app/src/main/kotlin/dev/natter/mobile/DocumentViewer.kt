package dev.natter.mobile

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import dev.natter.mobile.integrations.DocumentFiles
import dev.natter.mobile.integrations.htmlPage
import dev.natter.mobile.integrations.officePage
import dev.natter.mobile.integrations.textPage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Shown {
    class Pages(val pdf: PdfPages) : Shown
    /** [live] pages are web pages, which may run their own scripts. */
    class Web(val html: String, val live: Boolean) : Shown
    class Failed(val message: String) : Shown
}

/** One PDF. Android's renderer takes one page at a time. */
private class PdfPages(file: File) {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try { PdfRenderer(descriptor) } catch (failure: Throwable) { descriptor.close(); throw failure }
    private var closed = false
    val shapes: List<Float> = List(renderer.pageCount) { index -> renderer.openPage(index).use { it.width.toFloat() / it.height.coerceAtLeast(1) } }

    @Synchronized
    fun draw(index: Int, width: Int): Bitmap? {
        if (closed) return null
        return renderer.openPage(index).use { page ->
            val height = (width / shapes[index]).toInt().coerceIn(1, 6_000)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.eraseColor(android.graphics.Color.WHITE); page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }
    }

    @Synchronized
    fun close() { if (!closed) { closed = true; renderer.close(); descriptor.close() } }
}

private const val MAX_TEXT_FILE = 2L * 1024 * 1024

private fun prepare(file: File, name: String): Shown = try {
    when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> Shown.Pages(PdfPages(file))
        "docx", "pptx", "xlsx", "csv" -> Shown.Web(officePage(file)!!, false)
        "html", "htm" -> Shown.Web(if (file.length() > MAX_TEXT_FILE * 4) textPage("This page is too large to show.") else htmlPage(file.readText()), true)
        "md", "markdown" -> Shown.Web(if (file.length() > MAX_TEXT_FILE) textPage(file.readText().take(200_000)) else htmlPage(file.readText()), false)
        else -> {
            val bytes = file.inputStream().use { input -> ByteArray(minOf(file.length(), MAX_TEXT_FILE).toInt()).also { input.read(it) } }
            if (bytes.any { it.toInt() == 0 }) Shown.Failed("Natter can't show this type of file.") else Shown.Web(textPage(bytes.toString(Charsets.UTF_8)), false)
        }
    }
} catch (_: SecurityException) {
    Shown.Failed("This PDF is locked with a password. Open it in another app.")
} catch (failure: Exception) {
    Shown.Failed("This file could not be shown. It may be damaged. (Code: ${failure.javaClass.simpleName.ifEmpty { "FILE" }})")
} catch (_: OutOfMemoryError) {
    Shown.Failed("This file is too large to show here. (Code: TOO-BIG)")
}

/** Shows a file full screen: PDF pages, Office files, web pages and text. */
@Composable
internal fun DocumentViewer(file: File, name: String = file.name, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shown by produceState<Shown?>(null, file.absolutePath, file.lastModified()) { value = withContext(Dispatchers.IO) { prepare(file, name) } }
    DisposableEffect(shown) { onDispose { (shown as? Shown.Pages)?.pdf?.close() } }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        LaunchedEffect(view, colors.background) {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                window.requestHighestRefreshRate()
                WindowCompat.getInsetsController(window, view).run {
                    isAppearanceLightStatusBars = colors.background.luminance() > 0.5f
                    isAppearanceLightNavigationBars = colors.background.luminance() > 0.5f
                }
            }
        }
        Column(Modifier.fillMaxSize().background(colors.background).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.onSurface) }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(name, color = colors.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    (shown as? Shown.Pages)?.let { pages -> Text("${pages.pdf.shapes.size} page${if (pages.pdf.shapes.size == 1) "" else "s"}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                }
                IconButton(onClick = { if (!shareLocalFile(context, file)) say(context, "Could not share $name") }) { Icon(Icons.Outlined.Share, contentDescription = "Share", tint = colors.onSurfaceVariant) }
                IconButton(onClick = { if (!openLocalFile(context, file.absolutePath, mimeTypeForName(name))) say(context, "No app found to open $name") }) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open in another app", tint = colors.onSurfaceVariant)
                }
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (val content = shown) {
                    null -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                    is Shown.Failed -> Text(content.message, Modifier.padding(32.dp), color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                    is Shown.Pages -> PdfView(content.pdf)
                    is Shown.Web -> WebPage(content, file)
                }
            }
        }
    }
}

private fun say(context: Context, message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

@Composable
private fun PdfView(pdf: PdfPages) {
    var zoom by remember { mutableFloatStateOf(1f) }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFFE9ECEF)).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // One finger scrolls the pages; only two fingers change their size.
                    if (event.changes.count { it.pressed } > 1) {
                        zoom = (zoom * event.calculateZoom()).coerceIn(1f, 4f)
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        },
    ) {
        val width = constraints.maxWidth
        LazyColumn(
            Modifier.horizontalScroll(rememberScrollState()).width(maxWidth * zoom),
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(pdf.shapes.size) { index ->
                // Sharper once zoomed in, in two steps so pinching does not draw the page again for every frame.
                val sharp = if (zoom > 1.5f) 2 else 1
                val picture by produceState<Bitmap?>(null, pdf, index, sharp) { value = withContext(Dispatchers.IO) { runCatching { pdf.draw(index, (width * sharp).coerceIn(1, 2_400)) }.getOrNull() } ?: value }
                Box(Modifier.fillMaxWidth().aspectRatio(pdf.shapes[index].coerceIn(0.05f, 20f)).background(Color.White)) {
                    picture?.let { Image(it.asImageBitmap(), contentDescription = "Page ${index + 1}", modifier = Modifier.fillMaxSize()) }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebPage(page: Shown.Web, file: File) {
    var stopped by remember { mutableStateOf(false) }
    if (stopped) {
        Text("This file is too large to show here. (Code: TOO-BIG)", Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        return
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = page.live
                settings.domStorageEnabled = page.live
                // Lets a page load its own CSS and images. Its scripts still cannot read app files.
                settings.allowFileAccess = page.live
                settings.allowContentAccess = false
                settings.blockNetworkLoads = !page.live
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.useWideViewPort = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.url.scheme !in setOf("http", "https", "mailto")) return !page.live
                        // Only a tap opens another app, never a script.
                        if (request.hasGesture()) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        return true
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        stopped = true
                        return true
                    }
                }
                loadDataWithBaseURL(if (page.live) file.parentFile?.toURI()?.toString() else null, page.html, "text/html", "utf-8", null)
            }
        },
        onRelease = WebView::destroy,
    )
}

/** Every file the chats made, newest first. */
@Composable
internal fun FilesPanel(onDismiss: () -> Unit, onCloseAll: (() -> Unit)?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val folder = remember { File(context.filesDir, DocumentFiles.DOCUMENTS_DIR) }
    var files by remember { mutableStateOf<List<File>?>(null) }
    var open by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<File?>(null) }
    suspend fun load() { files = withContext(Dispatchers.IO) { folder.listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() } } }
    LaunchedEffect(Unit) { load() }
    NatterPanel("Files", onDismiss, subtitle = "Made in your chats", onCloseAll = onCloseAll) {
        val found = files
        if (found != null && found.isEmpty()) PanelNote("No files yet. Ask for one in a chat, such as “make a PDF about solar energy”.")
        if (!found.isNullOrEmpty()) PanelGroup {
            found.forEach { file ->
                PanelRow(
                    file.name,
                    subtitle = "${android.text.format.Formatter.formatShortFileSize(context, file.length())} · ${android.text.format.DateUtils.getRelativeTimeSpanString(file.lastModified())}",
                    icon = toolLook("create_document", file.name).icon,
                    trailing = { IconButton(onClick = { deleting = file }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete ${file.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) } },
                    onClick = { open = file },
                )
            }
        }
    }
    open?.let { DocumentViewer(it) { open = null } }
    deleting?.let { file ->
        NatterDialog(
            "Delete this file?", { deleting = null }, "Delete",
            { deleting = null; scope.launch { withContext(Dispatchers.IO) { DocumentFiles.delete(context, file) }; load() } },
            "“${file.name}” will be removed from Natter, and its chat can't open it any more. The copy in Downloads stays.", destructive = true,
        )
    }
}
