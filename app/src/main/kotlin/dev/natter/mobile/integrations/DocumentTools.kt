package dev.natter.mobile.integrations

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

const val DOCUMENT_TOOLS_GUIDE: String =
    "Document tools are enabled (create_document). Use create_document whenever the user asks for notes, a document, report, letter, resume, HTML page, or PDF. Provide the complete content in one call; the file is saved to Downloads/Natter and the user gets an Open button on the tool row."

/** Creates Markdown, text, HTML, or PDF files on the phone and publishes them to Downloads/Natter. */
class CreateDocumentTool(private val context: Context) : Tool {
    private val appContext = context.applicationContext
    override val name = "create_document"
    override val description =
        "Create a file on the phone saved to Downloads/Natter. Formats: md (Markdown), txt (plain text), html (complete web page), pdf (PDF document). Use this when the user asks for a document, notes, report, letter, resume, or PDF."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("filename", JSONObject().put("type", "string").put("description", "File name, e.g. 'study-notes' or 'resume.pdf'"))
                .put(
                    "format",
                    JSONObject()
                        .put("type", "string")
                        .put("enum", JSONArray().put("md").put("txt").put("html").put("pdf"))
                        .put("description", "Output format"),
                )
                .put("content", JSONObject().put("type", "string").put("description", "Full file contents")),
        )
        .put("required", JSONArray().put("filename").put("format").put("content"))

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val format = normalizeFormat(arguments.optString("format"))
        val filename = safeFileName(arguments.optString("filename"), format)
        return ToolApprovalRequest(
            toolName = name,
            title = "Create $filename?",
            summary = "Saves to Downloads/Natter (opens from this chat)",
            diffPreview = arguments.optString("content").take(600),
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val format = normalizeFormat(arguments.optString("format"))
        val requested = safeFileName(arguments.getString("filename"), format)
        val content = arguments.getString("content")
        if (content.length > MAX_DOCUMENT_CHARS) throw IOException("Document is too large (${content.length} characters). Keep it under $MAX_DOCUMENT_CHARS.")
        val directory = File(appContext.filesDir, DOCUMENTS_DIR)
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Could not prepare the documents folder.")
        // Earlier chats open their document by name, so never overwrite one.
        val filename = generateSequence(1) { it + 1 }
            .map { if (it == 1) requested else "${requested.substringBeforeLast('.')}-$it.$format" }
            .first { !File(directory, it).exists() }
        val file = File(directory, filename)
        if (format == "pdf") writePdf(file, content) else file.writeText(content, Charsets.UTF_8)
        val published = runCatching { publishToDownloads(filename, mimeFor(format), file) }.getOrNull()
        return if (published != null) {
            "Created $filename (${file.length()} bytes). Saved to Downloads/Natter/$filename."
        } else {
            "Created $filename (${file.length()} bytes). Tap Open on this tool row to view or share it."
        }
    }

    private fun normalizeFormat(raw: String): String {
        val format = raw.trim().lowercase(Locale.ROOT).removePrefix(".")
        val normalized = when (format) {
            "markdown" -> "md"
            "htm" -> "html"
            "text" -> "txt"
            else -> format
        }
        require(normalized in setOf("md", "txt", "html", "pdf")) { "Unsupported format '$raw'. Use md, txt, html, or pdf." }
        return normalized
    }

    private fun safeFileName(raw: String, format: String): String {
        val base = raw.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "_")
            .map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' || it == '.') it else '_' }
            .joinToString("")
            .trim('.', ' ')
            .ifBlank { "document" }
        val withoutExt = if (base.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("md", "txt", "html", "htm", "pdf")) {
            base.substringBeforeLast('.')
        } else {
            base
        }
        return "${withoutExt.take(70).trim('.', ' ').ifBlank { "document" }}.$format"
    }

    private fun mimeFor(format: String): String = when (format) {
        "md" -> "text/markdown"
        "txt" -> "text/plain"
        "html" -> "text/html"
        "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }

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

    private fun writePdf(file: File, content: String) {
        val document = PdfDocument()
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.NORMAL)
        }
        val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 16f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
        val width = 595
        val height = 842
        val margin = 40f
        val lineHeight = 15f
        var pageNumber = 1
        var page = document.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
        var y = margin + 12f

        fun newPage() {
            document.finishPage(page)
            pageNumber += 1
            page = document.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
            y = margin + 12f
        }

        fun drawWrapped(text: String, paint: Paint, step: Float) {
            val maxWidth = width - margin * 2
            val words = text.split(' ')
            val line = StringBuilder()
            fun flushLine() {
                if (y > height - margin) newPage()
                page.canvas.drawText(line.toString(), margin, y, paint)
                y += step
                line.setLength(0)
            }
            for (word in words) {
                val candidate = if (line.isEmpty()) word else "${line} $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    line.setLength(0)
                    line.append(candidate)
                } else {
                    if (line.isNotEmpty()) flushLine()
                    // Break single very long words across lines.
                    var chunk = word
                    while (paint.measureText(chunk) > maxWidth && chunk.length > 1) {
                        var cut = chunk.length - 1
                        while (cut > 1 && paint.measureText(chunk.substring(0, cut)) > maxWidth) cut--
                        line.append(chunk.substring(0, cut))
                        flushLine()
                        chunk = chunk.substring(cut)
                    }
                    line.append(chunk)
                }
            }
            if (line.isNotEmpty()) flushLine()
        }

        for (rawLine in content.lines()) {
            val line = rawLine.trimEnd()
            if (line.isBlank()) {
                y += lineHeight
                if (y > height - margin) newPage()
                continue
            }
            if (line.startsWith("#")) {
                drawWrapped(line.trimStart('#').trim(), heading, 20f)
            } else {
                drawWrapped(line, body, lineHeight)
            }
        }
        document.finishPage(page)
        try {
            FileOutputStream(file).use { output -> document.writeTo(output) }
        } finally {
            document.close()
        }
    }

    companion object {
        const val DOCUMENTS_DIR = "documents"
        private const val MAX_DOCUMENT_CHARS = 200_000
    }
}
