package dev.natter.mobile.integrations

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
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
class DocumentFiles(context: Context, private val attachments: List<ChatAttachment> = emptyList()) {
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, DOCUMENTS_DIR)
    // The Markdown behind each made document. Edits change it and build the file again.
    private val sources = File(directory, ".source")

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

    fun save(requested: String, markdown: String?, write: (File) -> Unit): String {
        if (!sources.exists() && !sources.mkdirs()) throw IOException("Could not prepare the documents folder.")
        val name = freeName(requested)
        val file = File(directory, name)
        try {
            write(file)
            markdown?.let { File(sources, name).writeText(it) }
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
        val published = runCatching { publishToDownloads(name, documentMime(file.extension), file) }.getOrNull()
        val size = if (file.length() < 1024) "${file.length()} bytes" else "${file.length() / 1024} KB"
        return "Saved $name ($size) " + if (published != null) "in Downloads/Natter." else "in the app; the user can open it from this chat."
    }

    fun write(file: File, content: String) = when (file.extension.lowercase(Locale.ROOT)) {
        "pdf" -> writePdf(file, content)
        "docx" -> writeDocx(file, content)
        "pptx" -> writePptx(file, content)
        "xlsx" -> writeXlsx(file, content)
        else -> file.writeText(content)
    }

    fun text(file: File): String = source(file) ?: readDocumentText(appContext, file)

    fun displayName(file: File): String = attachments.firstOrNull { it.localPath == file.absolutePath }?.name ?: file.name

    private fun publishToDownloads(filename: String, mimeType: String, source: File): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = appContext.contentResolver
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

class CreateDocumentTool(private val files: DocumentFiles) : Tool {
    override val name = "create_document"
    override val description =
        "Make a new file and save it to Downloads/Natter. The ending picks the type: .pdf .docx .pptx .xlsx .md .txt .csv .html. Use it when the user wants a file; to change an existing one use edit_document."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{
        "filename":{"type":"string","description":"Name with its ending, e.g. trip-plan.pptx"},
        "content":{"type":"string","description":"The complete content in Markdown, with no placeholders. pptx: each # or ## heading starts a slide, 3-6 short bullets each. xlsx: one Markdown table per sheet under a heading that names it; row 1 is the header and the first column is A; write totals as formulas, e.g. =SUM(B2:B5); text outside tables is dropped. html: a full page. csv, txt: plain text."}},
        "required":["filename","content"]}""",
    )

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest = ToolApprovalRequest(
        toolName = name,
        title = "Create ${fileName(arguments)}?",
        summary = "Saves to Downloads/Natter (opens from this chat)",
        diffPreview = arguments.optString("content").take(600),
    )

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val content = arguments.getString("content")
        require(content.isNotBlank()) { "content is empty. Send the complete document." }
        require(content.length <= MAX_DOCUMENT_CHARS) { "Document is too large (${content.length} characters). Keep it under $MAX_DOCUMENT_CHARS." }
        val name = fileName(arguments)
        return files.save(name, content.takeIf { name.substringAfterLast('.') in DOCUMENT_MIMES }) { files.write(it, content) }
    }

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
        val text = files.text(files.find(name))
        val start = arguments.optInt("start", 0).coerceIn(0, text.length)
        val end = (start + READ_PAGE).coerceAtMost(text.length)
        return text.substring(start, end) + if (end < text.length) "\n[Characters $start-$end of ${text.length}. Continue with start=$end.]" else ""
    }
}

class EditDocumentTool(private val files: DocumentFiles) : Tool {
    override val name = "edit_document"
    override val description =
        "Change parts of an attached or earlier file and save it as a new copy; the original stays. Put all changes in one call. Attached Word and PowerPoint files keep their design. An attached Excel file is changed by cell. An attached PDF cannot be edited: read it, then use create_document."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"filename":{"type":"string"},
        "edits":{"type":"array","items":{"type":"object","properties":{
        "old_text":{"type":"string","description":"Exact text that appears once, copied from the file, inside one paragraph. Attached Excel: a cell such as Budget!B4"},
        "new_text":{"type":"string"}},"required":["old_text","new_text"]}}},"required":["filename","edits"]}""",
    )

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val file = files.find(arguments.getString("filename"))
        return ToolApprovalRequest(name, "Edit ${files.displayName(file)}?", "Saves a changed copy. The original stays.", changes(edits(arguments)).take(1_500))
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val file = files.find(arguments.getString("filename"))
        val edits = edits(arguments)
        val target = DocumentFiles.safeFileName(files.displayName(file), file.extension)
        val source = files.source(file)
        val saved = when {
            source != null -> editText(source, edits).let { changed -> files.save(target, changed) { files.write(it, changed) } }
            file.extension == "pdf" -> throw IOException("A PDF cannot be edited in place. Read it with read_document, then make a corrected one with create_document.")
            file.extension == "xlsx" -> files.save(target, null) { editXlsx(file, it, edits) }
            file.extension in DOCUMENT_MIMES -> files.save(target, null) { editOfficeText(file, it, edits) }
            else -> {
                if (file.length() > MAX_DOCUMENT_CHARS * 4L) throw IOException("This file is too large to edit.")
                editText(file.readText(), edits).let { changed -> files.save(target, null) { it.writeText(changed) } }
            }
        }
        // Showing the change saves the model from reading the file again to check it.
        return "$saved\nChanged:\n${changes(edits).take(3_000)}"
    }

    private fun edits(arguments: JSONObject): List<TextEdit> {
        val list = arguments.getJSONArray("edits")
        require(list.length() > 0) { "edits is empty. Send at least one {old_text, new_text}." }
        return List(list.length()) { index ->
            val edit = requireNotNull(list.optJSONObject(index)) { "Each edit must be an object with old_text and new_text." }
            TextEdit(edit.getString("old_text"), edit.getString("new_text"))
        }
    }

    private fun changes(edits: List<TextEdit>) = edits.joinToString("\n") { edit ->
        (edit.oldText.lines().map { "- $it" } + edit.newText.lines().map { "+ $it" }).joinToString("\n")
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

private fun writePdf(file: File, markdown: String) {
    val width = 595
    val height = 842
    val margin = 52f
    val room = width - margin * 2
    val bottom = height - margin
    val document = PdfDocument()
    val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 9f; textAlign = Paint.Align.CENTER }
    val fill = Paint()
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
            .setLineSpacing(0f, 1.18f).setIncludePad(false).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build()
    }
    /** Draws a block line by line, so a long one carries on across pages. */
    fun draw(block: StaticLayout, x: Float, after: Float, marker: StaticLayout? = null, background: Int? = null) {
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
            val cells = texts[index].mapIndexed { column, text -> layout(text, size, widths[column] - 12) }
            // shortcut: a row taller than a page is cut off, split rows if people put whole texts in cells.
            val tall = cells.maxOf { it.height } + 10f
            if (page != null && y + tall > bottom && y > margin) {
                endPage()
                if (index > 0) row(0)
            }
            val canvas = canvas()
            if (index == 0) { fill.color = Color.rgb(232, 241, 250); canvas.drawRect(margin, y, width - margin, y + tall, fill) }
            var x = margin
            cells.forEachIndexed { column, cell ->
                canvas.save(); canvas.translate(x + 6, y + 5); cell.draw(canvas); canvas.restore()
                canvas.drawLine(x, y, x, y + tall, line)
                x += widths[column]
            }
            canvas.drawLine(x, y, x, y + tall, line)
            canvas.drawLine(margin, y, x, y, line)
            canvas.drawLine(margin, y + tall, x, y + tall, line)
            y += tall
        }
        texts.indices.forEach(::row)
        y += 12
    }

    try {
        docBlocks(markdown).forEach { block ->
            when (block) {
                is DocBlock.Heading -> {
                    val size = listOf(23f, 17f, 14f, 12f)[(block.level - 1).coerceIn(0, 3)]
                    val text = layout(pdfText(block.text, bold = true), size, room, if (block.level == 1) Color.rgb(20, 32, 46) else Color.rgb(11, 92, 173))
                    if (page != null && y > margin) {
                        y += 8
                        // A heading stays with the text under it.
                        if (y + text.height + 45 > bottom) endPage()
                    }
                    draw(text, margin, if (block.level == 1) 12f else 6f)
                }
                is DocBlock.Body -> {
                    if (block.quote) draw(layout(pdfText("*${plainText(block.text)}*"), 11f, room - 16, Color.rgb(74, 85, 96)), margin + 16, 8f)
                    else draw(layout(pdfText(block.text), 11f, room), margin, 8f)
                }
                is DocBlock.Item -> {
                    val x = margin + 20 + block.level * 16
                    draw(layout(pdfText(block.text), 11f, width - margin - x), x, 4f, marker = layout(block.number ?: "•", 11f, 20f))
                }
                is DocBlock.Code -> draw(layout(block.text, 9f, room - 12, font = Typeface.MONOSPACE), margin + 6, 10f, background = Color.rgb(242, 244, 247))
                is DocBlock.Table -> table(block.rows)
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
