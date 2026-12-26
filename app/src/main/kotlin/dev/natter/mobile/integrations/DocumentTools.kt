package dev.natter.mobile.integrations

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import dev.natter.mobile.ChatAttachment
import dev.natter.mobile.DOCUMENT_MIMES
import dev.natter.mobile.TEXT_EXTENSIONS
import dev.natter.mobile.documentMime
import dev.natter.mobile.readDocumentText
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/** The documents a chat can work on: files made by the document tools, and files attached to this chat. */
class DocumentFiles(context: Context, private val attachments: List<ChatAttachment> = emptyList(), made: Collection<String> = emptyList()) {
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, DOCUMENTS_DIR)
    // The Markdown behind each made document. Edits change it and build the file again.
    private val sources = File(directory, ".source")
    // The version before the last change, so a bad edit can be taken back.
    private val previous = File(directory, ".previous")
    private val madeHere = made.toMutableSet()
    private val madeNow = linkedSetOf<String>()

    /** A file this chat made. It is changed in place; everything else gets a copy. */
    fun isOwn(file: File) = file.parentFile == directory && file.name in madeHere && file.isFile
    fun own(name: String): File? = File(directory, name).takeIf(::isOwn)
    fun madeInThisReply(extension: String): List<File> = madeNow.map { File(directory, it) }.filter { it.extension == extension && it.isFile }

    private val images = attachments.filter { it.localPath != null && it.mimeType.startsWith("image/") }
    private val pictures = DocPictures { wanted -> image(wanted)?.let { runCatching { File(it.localPath!!).readBytes() }.getOrNull() } }
    private fun image(wanted: String) = wanted.substringAfterLast('/').let { name -> images.lastOrNull { it.name.equals(name, true) } ?: images.lastOrNull { it.name.substringBeforeLast('.').equals(name.substringBeforeLast('.'), true) } }

    fun hasImage(name: String) = image(name) != null

    /** Tells the model about pictures that were left out, or an empty text. */
    fun missingPictures(markdown: String): String {
        val missing = docBlocks(markdown).filterIsInstance<DocBlock.Image>().map { it.name }.filter { image(it) == null }
        return if (missing.isEmpty()) "" else " Left out pictures that are not attached: ${missing.joinToString()}. Attached pictures: ${images.joinToString { it.name }.ifEmpty { "none" }}."
    }

    fun source(file: File): String? = File(sources, file.name).takeIf { file.parentFile == directory && it.isFile }?.readText()

    fun find(name: String): File {
        val wanted = name.trim().substringAfterLast('/')
        attachments.lastOrNull { it.name.equals(wanted, true) && it.localPath != null && !it.mimeType.startsWith("image/") }?.let { attachment ->
            return File(attachment.localPath!!).takeIf { it.isFile } ?: throw IOException("$wanted is no longer on the phone. Ask the user to attach it again.")
        }
        return File(directory, safeFileName(wanted)).takeIf { it.isFile } ?: throw IOException("No document named \"$wanted\". ${list()}")
    }

    fun list(): String {
        val attached = attachments.filter { it.localPath != null && !it.mimeType.startsWith("image/") }.map { it.name }
        val made = directory.listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }.take(20).map { it.name }
        return if (attached.isEmpty() && made.isEmpty()) "There are no documents yet."
        else "Attached to this chat: ${attached.joinToString().ifEmpty { "none" }}\nMade earlier, newest first: ${made.joinToString().ifEmpty { "none" }}"
    }

    /** Earlier chats open their documents by name, so a taken name gets a number instead of being overwritten. */
    fun freeName(requested: String): String {
        val extension = requested.substringAfterLast('.')
        val base = requested.substringBeforeLast('.')
        fun taken(name: String) = File(directory, name).exists() || attachments.any { it.name.equals(name, true) }
        // "report-2" edited again is "report-3", but "Q4-2026" is a name of its own.
        val root = base.replace(Regex("-\\d+$"), "").takeIf { it != base && taken("$it.$extension") } ?: base
        return generateSequence(1) { it + 1 }.map { if (it == 1) requested else "$root-$it.$extension" }.first { !taken(it) }
    }

    /** Saves a new file, or a new version of [replace]. */
    fun save(requested: String, markdown: String?, replace: File? = null, write: (File) -> Unit): String {
        if (listOf(sources, previous).any { !it.exists() && !it.mkdirs() }) throw IOException("Could not prepare the documents folder.")
        val name = replace?.name ?: freeName(requested)
        val file = File(directory, name)
        // Written aside first, so a failure never damages the version the user has.
        val fresh = File(previous, "new.${file.extension}")
        try {
            write(fresh)
            if (replace != null) {
                file.copyTo(File(previous, name), overwrite = true)
                File(previous, "$name.source").let { old -> source(file)?.let(old::writeText) ?: old.delete() }
            }
            fresh.copyTo(file, overwrite = true)
            File(sources, name).let { kept -> markdown?.let(kept::writeText) ?: kept.delete() }
        } finally {
            fresh.delete()
        }
        return saved(file)
    }

    /** Swaps the file with the version before its last change, so undoing twice brings the change back. */
    fun undo(file: File): String {
        val old = File(previous, file.name).takeIf { isOwn(file) && it.isFile } ?: throw IOException("There is no earlier version of ${file.name}.")
        val markdown = File(previous, "${file.name}.source").takeIf { it.isFile }?.readText()
        val bytes = old.readBytes()
        return save(file.name, markdown, replace = file) { it.writeBytes(bytes) }
    }

    private fun saved(file: File): String {
        madeHere += file.name
        madeNow += file.name
        val published = runCatching { publishToDownloads(file.name, documentMime(file.extension), file) }.getOrNull()
        return "Saved ${file.name} (${sizeOf(file)}) " + if (published != null) "in Downloads/Natter." else "in the app; the user can open it from this chat."
    }

    fun sizeOf(file: File) = if (file.length() < 1024) "${file.length()} bytes" else "${file.length() / 1024} KB"

    fun write(file: File, content: String) = when (file.extension.lowercase(Locale.ROOT)) {
        "pdf" -> writePdf(file, content, pictures)
        "docx" -> writeDocx(file, content, pictures)
        "pptx" -> writePptx(file, content, pictures)
        "xlsx" -> writeXlsx(file, content)
        "html" -> file.writeText(htmlPage(content))
        else -> file.writeText(content)
    }

    fun text(file: File): String = source(file) ?: readDocumentText(appContext, file)

    fun displayName(file: File): String = attachments.firstOrNull { it.localPath == file.absolutePath }?.name ?: file.name

    private fun publishToDownloads(filename: String, mimeType: String, source: File): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = appContext.contentResolver
        // A new version goes into the copy that is already in Downloads. Android only shows the app its own files here.
        val where = "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?"
        val existing = resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID), where, arrayOf(filename, "${Environment.DIRECTORY_DOWNLOADS}/Natter/"), null)
            ?.use { if (it.moveToFirst()) ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, it.getLong(0)) else null }
        if (existing != null && runCatching { resolver.openOutputStream(existing, "wt")!!.use { dst -> source.inputStream().use { it.copyTo(dst) } } }.isSuccess) return existing
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, filename)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Natter")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("Could not open Downloads.")
            output.use { dst -> source.inputStream().use { src -> src.copyTo(dst) } }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (failure: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw failure
        }
    }

    companion object {
        const val DOCUMENTS_DIR = "documents"

        /** Removes a made file with its source and earlier version. The copy in Downloads belongs to the user. */
        fun delete(context: Context, file: File) {
            val directory = File(context.filesDir, DOCUMENTS_DIR)
            if (file.parentFile != directory) return
            listOf(file, File(directory, ".source/${file.name}"), File(directory, ".previous/${file.name}"), File(directory, ".previous/${file.name}.source")).forEach(File::delete)
        }

        fun safeFileName(raw: String, format: String = ""): String {
            val base = raw.trim()
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace("..", "_")
                .map { if (it.isLetterOrDigit() || it in " -_.()") it else '_' }
                .joinToString("")
                .trim('.', ' ')
                .ifBlank { "document" }
            fun known(extension: String) = when (val clean = extension.trim().lowercase(Locale.ROOT).removePrefix(".")) {
                "markdown" -> "md"
                "htm" -> "html"
                "text" -> "txt"
                "doc", "ppt", "xls" -> "${clean}x"
                else -> clean.takeIf { it in TEXT_EXTENSIONS || it in DOCUMENT_MIMES }
            }
            val named = known(base.substringAfterLast('.', ""))
            val stem = if (named != null) base.substringBeforeLast('.') else base
            return "${stem.take(70).trim('.', ' ').ifBlank { "document" }}.${named ?: known(format) ?: "md"}"
        }
    }
}

private const val MAX_DOCUMENT_CHARS = 200_000
private const val READ_PAGE = 6_000

/** Types built from Markdown, which is kept so the file can be changed later. */
internal fun isBuilt(extension: String) = extension in DOCUMENT_MIMES || extension == "html"

private const val DONE_NOTE = "The file is finished and the user sees it. Do not create it again. Tell the user in one or two sentences, without listing what is in it."

class CreateDocumentTool(private val files: DocumentFiles) : Tool {
    override val name = "create_document"
    override val description =
        "Make one complete file and save it to Downloads/Natter. The ending picks the type: .pptx .docx .pdf .xlsx .html .md .txt .csv. Call it once per file: a deck with 5 slides is one call. The app does the design. To change a file, use edit_document."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{
        "filename":{"type":"string","description":"Name with its ending, e.g. trip-plan.pptx"},
        "content":{"type":"string","description":"The whole file in Markdown, with real content and no placeholders. pptx: # title slide with one line under it, then ## for each slide with 3-5 short bullets. The title slide counts, so 5 slides are one # and four ##. '- **Term**: explanation' bullets become cards, '- **70%** meaning' big figures, '1.' steps, '>' a quote slide. xlsx: one table per sheet under a # heading that names it; the first column is A, row 1 the header; totals as formulas, e.g. =SUM(B2:B5). Real numbers as a chart, any type: ```chart, then lines type: bar (or line, pie), title: Sales, Jan: 12, Feb: 15, then ```. An attached picture: ![caption](its file name). csv, txt: plain text."},
        "theme":{"type":"string","description":"blue, green, warm, purple, red or mono. Left out, it follows the topic"},
        "separate_file":{"type":"boolean","description":"true only when the user asked for several files"}},
        "required":["filename","content"]}""",
    )

    // The user agreed to the file when it was first made, and the version before stays.
    override fun needsApproval(arguments: JSONObject) = target(arguments) == null
    override val askAfterOutsideContent = true

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val name = fileName(arguments)
        val content = content(arguments)
        return ToolApprovalRequest(
            toolName = this.name,
            title = "${if (target(arguments) == null) "Create" else "Update"} $name?",
            summary = listOf(outline(name.substringAfterLast('.'), content).substringBefore(':'), "Saves to Downloads/Natter").filter(String::isNotEmpty).joinToString(" · "),
            diffPreview = content.replace(themeLine, "").take(600),
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val name = fileName(arguments)
        val extension = name.substringAfterLast('.')
        var content = content(arguments)
        require(content.isNotBlank()) { "content is empty. Send the complete document." }
        require(content.length <= MAX_DOCUMENT_CHARS) { "Document is too large (${content.length} characters). Keep it under $MAX_DOCUMENT_CHARS." }
        files.madeInThisReply(extension).firstOrNull { files.text(it) == content && !arguments.optBoolean("separate_file") }?.let {
            return "Saved ${it.name} (${files.sizeOf(it)}) before, with exactly this content. The file is finished. Do not create it again; reply to the user now."
        }
        val target = target(arguments)
        if (target != null && isLoneSlide(extension, content)) files.source(target)?.let { content = mergeSlide(it, content) }
        val saved = files.save(name, content.takeIf { isBuilt(extension) }, target) { files.write(it, content) }
        return listOf(saved + files.missingPictures(content), outline(extension, content), DONE_NOTE).filter(String::isNotEmpty).joinToString("\n")
    }

    private fun isLoneSlide(extension: String, content: String) = extension == "pptx" && files.madeInThisReply("pptx").isNotEmpty() && docParts(content, true).size == 1

    /** The file this call changes. Some models send a deck slide by slide; those slides belong in one file. */
    private fun target(arguments: JSONObject): File? {
        if (arguments.optBoolean("separate_file")) return null
        val name = fileName(arguments)
        return files.own(name) ?: if (isLoneSlide(name.substringAfterLast('.'), content(arguments))) files.madeInThisReply("pptx").last() else null
    }

    private fun content(arguments: JSONObject): String =
        cleanDocument(fileName(arguments).substringAfterLast('.'), arguments.getString("content"), files::hasImage).let { if (isBuilt(fileName(arguments).substringAfterLast('.'))) withTheme(it, arguments.optString("theme")) else it }

    // Older prompts and some models send the type on its own.
    private fun fileName(arguments: JSONObject) = DocumentFiles.safeFileName(arguments.getString("filename"), arguments.optString("format"))
}

class ReadDocumentTool(private val files: DocumentFiles) : Tool {
    override val name = "read_document"
    override val description = "Read a file attached to this chat or made earlier. Without a filename it lists them."
    override val permission = ToolPermission.ALLOW
    override val outsideContent = true
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"filename":{"type":"string"},"start":{"type":"integer","description":"Character to continue from, for a long file"}}}""",
    )

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val name = arguments.optString("filename").ifBlank { return files.list() }
        val file = files.find(name)
        val text = files.text(file)
        val start = arguments.optInt("start", 0).coerceIn(0, text.length)
        val end = (start + READ_PAGE).coerceAtMost(text.length)
        val contents = if (start == 0 && files.source(file) != null) outline(file.extension, text).let { if (it.isEmpty()) "" else "$it\n\n" } else ""
        return contents + text.substring(start, end) + if (end < text.length) "\n[Characters $start-$end of ${text.length}. Continue with start=$end.]" else ""
    }
}

class EditDocumentTool(private val files: DocumentFiles) : Tool {
    override val name = "edit_document"
    override val description =
        "Change a file made in this chat (in place), or an attached one (as a copy). Put all changes in one call. Attached Word, PowerPoint and Excel files keep their design and take only old_text and new_text. An attached PDF cannot be edited: read it, then use create_document."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"filename":{"type":"string"},
        "edits":{"type":"array","items":{"type":"object","properties":{
        "old_text":{"type":"string","description":"Exact text that appears once, copied from the file, inside one paragraph. Attached Excel: a cell such as Budget!B4"},
        "part":{"type":"integer","description":"Instead of old_text: the number of a whole slide or section to replace"},
        "new_text":{"type":"string","description":"Empty removes it"}},"required":["new_text"]}},
        "append":{"type":"string","description":"New slides or sections in Markdown"},
        "after":{"type":"integer","description":"Put append after this slide or section instead of at the end"},
        "theme":{"type":"string","description":"blue, green, warm, purple, red or mono"},
        "undo":{"type":"boolean","description":"Go back to the version before the last change"}},"required":["filename"]}""",
    )

    override fun needsApproval(arguments: JSONObject) = !files.isOwn(files.find(arguments.getString("filename")))
    override val askAfterOutsideContent = true

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val file = files.find(arguments.getString("filename"))
        val summary = if (files.isOwn(file)) "The version before stays, so this can be undone." else "Saves a changed copy. The original stays."
        return ToolApprovalRequest(name, "Edit ${files.displayName(file)}?", summary, changes(arguments).take(1_500))
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val file = files.find(arguments.getString("filename"))
        if (arguments.optBoolean("undo")) return files.undo(file) + " This is the version before the last change.\n" + outline(file.extension, files.source(file).orEmpty())
        val edits = edits(arguments)
        val texts = edits.filter { it.first == null }.map { it.second }
        val append = arguments.optString("append")
        val theme = arguments.optString("theme")
        require(edits.isNotEmpty() || append.isNotBlank() || theme.isNotBlank()) { "Nothing to change. Send edits, append, theme or undo." }
        val target = DocumentFiles.safeFileName(files.displayName(file), file.extension)
        val replace = file.takeIf(files::isOwn)
        val source = files.source(file)
        val onlyText = append.isBlank() && theme.isBlank() && texts.size == edits.size
        if (source == null && file.extension in DOCUMENT_MIMES) {
            if (file.extension == "pdf") throw IOException("A PDF cannot be edited in place. Read it with read_document, then make a corrected one with create_document.")
            require(onlyText) { "This file was not made here, so it only takes old_text and new_text. For bigger changes read it and make a new one with create_document." }
            val saved = files.save(target, null, replace) { if (file.extension == "xlsx") editXlsx(file, it, texts) else editOfficeText(file, it, texts) }
            return "$saved\nChanged:\n${changes(arguments).take(3_000)}"
        }
        if (source == null && file.length() > MAX_DOCUMENT_CHARS * 4L) throw IOException("This file is too large to edit.")
        var changed = source ?: file.readText()
        val numbered = edits.mapNotNull { (part, edit) -> part?.let { it to cleanDocument(file.extension, edit.newText, files::hasImage) } }
        val added = cleanDocument(file.extension, append, files::hasImage)
        changed = when {
            numbered.isNotEmpty() || added.isNotBlank() && source != null -> changeParts(changed, file.extension == "pptx", numbered, added, arguments.optInt("after", -1).takeIf { it >= 0 })
            added.isBlank() -> changed
            "</body>" in changed -> changed.substringBeforeLast("</body>") + added + "</body>" + changed.substringAfterLast("</body>")
            else -> changed.trimEnd('\n') + "\n" + added
        }
        if (texts.isNotEmpty()) changed = try {
            editText(changed, texts)
        } catch (failure: IllegalArgumentException) {
            if (source == null) throw failure
            throw IllegalArgumentException("${failure.message} Or replace a whole one by its number: edits [{\"part\": 3, \"new_text\": \"## Title\\n- ...\"}]. ${outline(file.extension, changed)}")
        }
        if (theme.isNotBlank() && source != null) changed = withTheme(changed, theme)
        require(changed.length <= MAX_DOCUMENT_CHARS) { "The file would be too large. Keep it under $MAX_DOCUMENT_CHARS characters." }
        val saved = files.save(target, changed.takeIf { source != null }, replace) { files.write(it, changed) }
        // Showing the change saves the model from reading the file again to check it.
        return listOf(saved + files.missingPictures(changed), outline(file.extension, changed), "Changed:", changes(arguments).take(3_000)).filter(String::isNotEmpty).joinToString("\n")
    }

    private fun edits(arguments: JSONObject): List<Pair<Int?, TextEdit>> {
        val list = arguments.optJSONArray("edits") ?: return emptyList()
        return List(list.length()) { index ->
            val edit = requireNotNull(list.optJSONObject(index)) { "Each edit must be an object with old_text and new_text." }
            val part = edit.optInt("part", 0).takeIf { it > 0 }
            val old = edit.optString("old_text")
            require(part != null || old.isNotEmpty()) { "Edit ${index + 1} does not say what to replace. Give old_text, or part with a slide or section number. To rewrite everything, use create_document with the same filename." }
            // Both given: the exact text is the smaller, safer change.
            (if (old.isEmpty()) part else null) to TextEdit(old, edit.optString("new_text"))
        }
    }

    private fun changes(arguments: JSONObject): String {
        val edits = edits(arguments).map { (part, edit) -> (if (part != null) listOf("- part $part") else edit.oldText.lines().map { "- $it" }) + edit.newText.lines().filter { part == null || it.isNotBlank() }.map { "+ $it" } }
        val append = arguments.optString("append").takeIf(String::isNotBlank)?.lines()?.map { "+ $it" }.orEmpty()
        val theme = arguments.optString("theme").takeIf(String::isNotBlank)?.let { listOf("+ theme: $it") }.orEmpty()
        return if (arguments.optBoolean("undo")) "Back to the version before the last change" else (edits.flatten() + append + theme).joinToString("\n")
    }
}

private fun pdfText(markdown: String, bold: Boolean = false): CharSequence = SpannableStringBuilder().apply {
    docRuns(markdown).forEach { run ->
        val start = length
        append(run.text)
        fun span(what: Any) = setSpan(what, start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (run.bold || bold) span(StyleSpan(Typeface.BOLD))
        if (run.italic) span(StyleSpan(Typeface.ITALIC))
        if (run.strike) span(StrikethroughSpan())
        if (run.code) span(TypefaceSpan("monospace"))
        if (run.link != null) {
            if (run.link != run.text) append(" (${run.link})")
            span(ForegroundColorSpan(Color.rgb(5, 99, 193)))
        }
    }
}

private fun writePdf(file: File, markdown: String, pictures: DocPictures) {
    val theme = docTheme(markdown)
    fun tint(rgb: String) = Color.parseColor("#$rgb")
    val width = 595
    val height = 842
    val margin = 52f
    val room = width - margin * 2
    val bottom = height - margin
    val document = PdfDocument()
    val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 9f; textAlign = Paint.Align.CENTER }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val line = Paint().apply { color = Color.rgb(201, 208, 216); strokeWidth = 0.7f }
    var number = 0
    var page: PdfDocument.Page? = null
    var y = margin

    fun endPage() {
        page?.let {
            it.canvas.drawText("$number", width / 2f, height - 24f, footer)
            document.finishPage(it)
        }
        page = null
    }
    fun canvas() = (page ?: document.startPage(PdfDocument.PageInfo.Builder(width, height, ++number).create()).also { page = it; y = margin }).canvas
    fun layout(text: CharSequence, size: Float, space: Float, color: Int = Color.rgb(20, 32, 46), font: Typeface = Typeface.DEFAULT): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = font }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, space.toInt().coerceAtLeast(8))
            .setLineSpacing(0f, 1.18f).setIncludePad(false).build()
    }
    /** Draws a block line by line, so a long one carries on across pages. */
    fun draw(block: StaticLayout, x: Float, after: Float, marker: StaticLayout? = null, background: Int? = null, bar: Int? = null) {
        var from = 0
        while (from < block.lineCount) {
            canvas()
            var to = from
            while (to < block.lineCount && y + block.getLineBottom(to) - block.getLineTop(from) <= bottom) to++
            if (to == from) {
                if (y > margin) { endPage(); continue }
                to = from + 1
            }
            val used = (block.getLineBottom(to - 1) - block.getLineTop(from)).toFloat()
            val canvas = canvas()
            background?.let { fill.color = it; canvas.drawRect(margin, y - 2, width - margin, y + used + 2, fill) }
            bar?.let { fill.color = it; canvas.drawRect(margin, y - 1, margin + 3, y + used + 1, fill) }
            if (from == 0) marker?.let { canvas.save(); canvas.translate(x - 20f, y); it.draw(canvas); canvas.restore() }
            canvas.save()
            canvas.translate(x, y - block.getLineTop(from))
            canvas.clipRect(-1f, block.getLineTop(from).toFloat(), room + 1, block.getLineBottom(to - 1).toFloat())
            block.draw(canvas)
            canvas.restore()
            y += used
            from = to
            if (from < block.lineCount) endPage()
        }
        y += after
    }
    fun table(rows: List<List<String>>) {
        val texts = rows.mapIndexed { index, row -> row.map { pdfText(it, bold = index == 0) } }
        // Wider text gets a wider column, but no column is squeezed out.
        val weights = rows.first().indices.map { column -> texts.maxOf { it[column].length }.coerceIn(6, 40).toFloat() }
        val widths = weights.map { room * it / weights.sum() }
        val size = if (widths.size > 5) 8.5f else 10f
        fun row(index: Int) {
            val cells = texts[index].mapIndexed { column, text -> layout(text, size, widths[column] - 12, if (index == 0) Color.WHITE else Color.rgb(20, 32, 46)) }
            // shortcut: a row taller than a page is cut off, split rows if people put whole texts in cells.
            val tall = cells.maxOf { it.height } + 10f
            if (page != null && y + tall > bottom && y > margin) {
                endPage()
                if (index > 0) row(0)
            }
            val canvas = canvas()
            if (index % 2 == 0) { fill.color = tint(if (index == 0) theme.strong else theme.soft); canvas.drawRect(margin, y, width - margin, y + tall, fill) }
            var x = margin
            cells.forEachIndexed { column, cell ->
                canvas.save(); canvas.translate(x + 6, y + 5); cell.draw(canvas); canvas.restore()
                x += widths[column]
            }
            canvas.drawLine(margin, y + tall, x, y + tall, line)
            y += tall
        }
        texts.indices.forEach(::row)
        y += 12
    }

    /** Room for something that cannot be split, on this page or the next. */
    fun place(tall: Float): android.graphics.Canvas {
        if (page != null && y + tall > bottom && y > margin) endPage()
        return canvas()
    }
    fun chart(chart: DocChart) {
        val tall = 200f
        val canvas = place(tall + 60)
        if (chart.title.isNotBlank()) draw(layout(pdfText(chart.title, bold = true), 12f, room, tint(theme.dark)), margin, 8f)
        val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8.5f; color = Color.rgb(74, 85, 96) }
        fun color(index: Int) = tint(theme.series[index % theme.series.size])
        fun legend(names: List<String>, x: Float, top: Float) = names.forEachIndexed { index, name ->
            fill.color = color(index); canvas.drawRoundRect(x, top + index * 16, x + 9, top + index * 16 + 9, 2f, 2f, fill)
            canvas.drawText(TextUtils.ellipsize(name, small, 190f, TextUtils.TruncateAt.END).toString(), x + 15, top + index * 16 + 8, small)
        }
        if (chart.type == "pie") {
            val values = chart.series[0].second.map { it.coerceAtLeast(0.0) }
            val total = values.sum().takeIf { it > 0 } ?: 1.0
            val box = RectF(margin + 40, y, margin + 40 + tall, y + tall)
            var angle = -90f
            values.forEachIndexed { index, value ->
                val sweep = (value / total * 360).toFloat()
                fill.color = color(index); canvas.drawArc(box, angle, sweep, true, fill)
                angle += sweep
            }
            fill.color = Color.WHITE; canvas.drawCircle(box.centerX(), box.centerY(), tall * 0.27f, fill)
            legend(chart.labels.mapIndexed { index, label -> "$label  ${Math.round(values[index] / total * 100)}%" }, margin + tall + 80, y + tall / 2 - chart.labels.size * 8)
        } else {
            val all = chart.series.flatMap { it.second }
            val low = minOf(0.0, all.min())
            val high = maxOf(0.0, all.max()).let { if (it == low) low + 1 else it }
            val left = margin + 40
            val floor = y + tall - 18
            fun up(value: Double) = floor - ((value - low) / (high - low) * (tall - 34)).toFloat()
            small.textAlign = Paint.Align.RIGHT
            (0..4).map { low + (high - low) * it / 4 }.forEach { canvas.drawLine(left, up(it), width - margin, up(it), line); canvas.drawText(chartLabel(it), left - 6, up(it) + 3, small) }
            small.textAlign = Paint.Align.CENTER
            val step = (width - margin - left) / chart.labels.size
            chart.labels.forEachIndexed { index, label -> canvas.drawText(TextUtils.ellipsize(label, small, step - 3, TextUtils.TruncateAt.END).toString(), left + step * (index + 0.5f), y + tall - 4, small) }
            chart.series.forEachIndexed { place, (_, values) ->
                fill.color = color(place)
                if (chart.type == "line") {
                    val path = Path()
                    values.forEachIndexed { index, value ->
                        val x = left + step * (index + 0.5f)
                        if (index == 0) path.moveTo(x, up(value)) else path.lineTo(x, up(value))
                        canvas.drawCircle(x, up(value), 3f, fill)
                    }
                    canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color(place); style = Paint.Style.STROKE; strokeWidth = 2f; strokeJoin = Paint.Join.ROUND })
                } else {
                    val thick = step * 0.66f / chart.series.size
                    values.forEachIndexed { index, value ->
                        val x = left + step * (index + 0.17f) + thick * place
                        canvas.drawRect(x, minOf(up(value), up(0.0)), x + thick * 0.92f, maxOf(up(value), up(0.0)), fill)
                        if (chart.series.size == 1) canvas.drawText(chartLabel(value), x + thick / 2, minOf(up(value), up(0.0)) - 4, small)
                    }
                }
            }
            small.textAlign = Paint.Align.LEFT
            if (chart.series.size > 1) { y += tall + 6; place(chart.series.size * 16f); legend(chart.series.map { it.first }, left, y); y += chart.series.size * 16f - tall }
        }
        y += tall + 16
    }
    fun picture(block: DocBlock.Image) {
        val bitmap = pictures.load(block.name)?.let { BitmapFactory.decodeByteArray(it.bytes, 0, it.bytes.size) }
        if (bitmap != null) {
            val scale = minOf(room / bitmap.width, 380f / bitmap.height)
            val canvas = place(bitmap.height * scale + 30)
            val left = (width - bitmap.width * scale) / 2
            canvas.drawBitmap(bitmap, null, RectF(left, y, left + bitmap.width * scale, y + bitmap.height * scale), Paint(Paint.FILTER_BITMAP_FLAG))
            y += bitmap.height * scale + 6
        }
        if (block.alt.isNotBlank()) draw(layout(pdfText("*${plainText(block.alt)}*"), 9.5f, room, Color.rgb(90, 102, 114)), margin, 12f)
    }

    try {
        docBlocks(markdown).forEach { block ->
            when (block) {
                is DocBlock.Heading -> {
                    val size = listOf(23f, 17f, 14f, 12f)[(block.level - 1).coerceIn(0, 3)]
                    val text = layout(pdfText(block.text, bold = true), size, room, tint(if (block.level == 1) theme.dark else theme.strong))
                    if (page != null && y > margin) {
                        y += 8
                        // A heading stays with the text under it.
                        if (y + text.height + 45 > bottom) endPage()
                    }
                    draw(text, margin, 6f)
                    if (block.level == 1) { fill.color = tint(theme.accent); canvas().drawRect(margin, y, margin + 56, y + 3, fill); y += 14 }
                }
                is DocBlock.Body -> {
                    if (block.quote) draw(layout(pdfText("*${plainText(block.text)}*"), 11f, room - 16, Color.rgb(74, 85, 96)), margin + 16, 8f, bar = tint(theme.accent))
                    else draw(layout(pdfText(block.text), 11f, room), margin, 8f)
                }
                is DocBlock.Item -> {
                    val x = margin + 20 + block.level * 16
                    draw(layout(pdfText(block.text), 11f, width - margin - x), x, 4f, marker = layout(block.number ?: "•", 11f, 20f))
                }
                is DocBlock.Code -> draw(layout(block.text, 9f, room - 12, font = Typeface.MONOSPACE), margin + 6, 10f, background = Color.rgb(242, 244, 247))
                is DocBlock.Table -> table(block.rows)
                is DocBlock.Chart -> chart(block.chart)
                is DocBlock.Image -> picture(block)
                DocBlock.Break -> { canvas().drawLine(margin, y + 4, width - margin, y + 4, line); y += 14 }
            }
        }
        canvas()
        endPage()
        FileOutputStream(file).use(document::writeTo)
    } finally {
        document.close()
    }
}
