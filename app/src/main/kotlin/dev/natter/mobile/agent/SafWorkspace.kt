package dev.natter.mobile.agent

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest

data class WorkspaceEntry(
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
)

data class WorkspaceReadResult(
    val relativePath: String,
    val totalLines: Int,
    val startLine: Int,
    val endLine: Int,
    val numberedContent: String,
    val rawContent: String,
    val sha256: String,
)

data class WorkspaceGrepMatch(
    val relativePath: String,
    val lineNumber: Int,
    val lineText: String,
)

data class WorkspaceUndoEntry(
    val relativePath: String,
    val existedBefore: Boolean,
    val previousContent: String?,
    val resultingSha256: String,
    val timestamp: Long = System.currentTimeMillis(),
)

/**
 * Pure Kotlin SAF workspace accessor backed by Android DocumentsContract.
 * Performs no shell or process execution and enforces relative path normalization.
 */
class SafWorkspace(private val context: Context) {
    private val resolver = context.applicationContext.contentResolver

    fun list(treeUri: Uri, subPath: String = "", maxEntries: Int = 200): List<WorkspaceEntry> {
        val cleanSub = if (subPath.isBlank()) "" else normalizeRelativePath(subPath)
        val startDocId = if (cleanSub.isEmpty()) {
            DocumentsContract.getTreeDocumentId(treeUri)
        } else {
            val target = resolveDocument(treeUri, cleanSub)
                ?: throw IOException("Path '$cleanSub' does not exist in workspace.")
            if (!target.isDirectory) return listOf(WorkspaceEntry(cleanSub, false, target.sizeBytes, target.lastModified))
            target.documentId
        }
        val results = mutableListOf<WorkspaceEntry>()
        walkTree(treeUri, startDocId, cleanSub, results, maxEntries, depth = 0)
        return results
    }

    fun readFile(treeUri: Uri, relativePath: String, startLine: Int = 1, maxLines: Int = 200): WorkspaceReadResult {
        val cleanPath = normalizeRelativePath(relativePath)
        val node = resolveDocument(treeUri, cleanPath)
            ?: throw IOException("File '$cleanPath' not found in workspace.")
        if (node.isDirectory) throw IOException("'$cleanPath' is a directory, not a file.")
        val raw = readTextFromUri(node.uri)
        val sha = sha256(raw)
        val allLines = raw.lines()
        val safeStart = startLine.coerceIn(1, maxOf(1, allLines.size))
        val safeLimit = maxLines.coerceIn(1, 400)
        val endExclusive = (safeStart - 1 + safeLimit).coerceAtMost(allLines.size)
        val slice = if (allLines.isEmpty()) emptyList() else allLines.subList(safeStart - 1, endExclusive)
        val numbered = slice.mapIndexed { idx, line -> "${safeStart + idx}: $line" }.joinToString("\n")
        return WorkspaceReadResult(
            relativePath = cleanPath,
            totalLines = allLines.size,
            startLine = safeStart,
            endLine = endExclusive,
            numberedContent = numbered,
            rawContent = raw,
            sha256 = sha,
        )
    }

    fun readRawIfExists(treeUri: Uri, relativePath: String): Pair<String, String>? {
        val cleanPath = normalizeRelativePath(relativePath)
        val node = resolveDocument(treeUri, cleanPath) ?: return null
        if (node.isDirectory) throw IOException("'$cleanPath' is a directory, not a file.")
        val raw = readTextFromUri(node.uri)
        return raw to sha256(raw)
    }

    fun grep(treeUri: Uri, pattern: String, pathPrefix: String = "", maxMatches: Int = 60): List<WorkspaceGrepMatch> {
        require(pattern.isNotBlank()) { "Search pattern cannot be empty." }
        val regex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
        val entries = list(treeUri, pathPrefix, maxEntries = 300).filter { !it.isDirectory && it.sizeBytes <= MAX_READ_BYTES }
        val matches = mutableListOf<WorkspaceGrepMatch>()
        for (entry in entries) {
            if (matches.size >= maxMatches) break
            if (isLikelyBinaryPath(entry.relativePath)) continue
            val node = resolveDocument(treeUri, entry.relativePath) ?: continue
            val raw = runCatching { readTextFromUri(node.uri) }.getOrNull() ?: continue
            if (raw.contains('\u0000')) continue
            raw.lineSequence().forEachIndexed { index, line ->
                if (matches.size >= maxMatches) return@forEachIndexed
                val matched = regex?.containsMatchIn(line) ?: line.contains(pattern, ignoreCase = true)
                if (matched) {
                    matches += WorkspaceGrepMatch(entry.relativePath, index + 1, line.trim().take(240))
                }
            }
        }
        return matches
    }

    fun writeTextFile(treeUri: Uri, relativePath: String, newContent: String): WorkspaceUndoEntry {
        val cleanPath = normalizeRelativePath(relativePath)
        val existing = resolveDocument(treeUri, cleanPath)
        if (existing != null && existing.isDirectory) {
            throw IOException("Cannot overwrite directory '$cleanPath'.")
        }
        val previous = existing?.let { runCatching { readTextFromUri(it.uri) }.getOrNull() }
        val targetUri = existing?.uri ?: createFileWithParents(treeUri, cleanPath)
        resolver.openOutputStream(targetUri, "wt")?.use { output ->
            output.write(newContent.toByteArray(Charsets.UTF_8))
        } ?: throw IOException("Could not open '$cleanPath' for writing.")
        return WorkspaceUndoEntry(
            relativePath = cleanPath,
            existedBefore = existing != null,
            previousContent = previous,
            resultingSha256 = sha256(newContent),
        )
    }

    fun restoreUndo(treeUri: Uri, entry: WorkspaceUndoEntry): String {
        val existing = resolveDocument(treeUri, entry.relativePath)
        if (!entry.existedBefore) {
            if (existing != null) {
                if (!DocumentsContract.deleteDocument(resolver, existing.uri)) {
                    throw IOException("Could not delete '${entry.relativePath}' during undo.")
                }
            }
            return "Removed created file '${entry.relativePath}'."
        }
        val prior = entry.previousContent ?: ""
        val targetUri = existing?.uri ?: createFileWithParents(treeUri, entry.relativePath)
        resolver.openOutputStream(targetUri, "wt")?.use { output ->
            output.write(prior.toByteArray(Charsets.UTF_8))
        } ?: throw IOException("Could not restore '${entry.relativePath}'.")
        return "Restored '${entry.relativePath}'."
    }

    private fun walkTree(
        treeUri: Uri,
        parentDocId: String,
        prefix: String,
        out: MutableList<WorkspaceEntry>,
        maxEntries: Int,
        depth: Int,
    ) {
        if (out.size >= maxEntries || depth > MAX_DEPTH) return
        val children = listChildren(treeUri, parentDocId)
            .sortedWith(compareBy<DocNode>({ !it.isDirectory }, { it.name.lowercase() }))
        for (child in children) {
            if (out.size >= maxEntries) break
            if (child.name in SKIP_DIRS) continue
            val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
            out += WorkspaceEntry(rel, child.isDirectory, child.sizeBytes, child.lastModified)
            if (child.isDirectory) {
                walkTree(treeUri, child.documentId, rel, out, maxEntries, depth + 1)
            }
        }
    }

    private fun resolveDocument(treeUri: Uri, relativePath: String): DocNode? {
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        var currentNode: DocNode? = null
        for (segment in segments) {
            val match = listChildren(treeUri, currentDocId).firstOrNull { it.name == segment } ?: return null
            currentDocId = match.documentId
            currentNode = match
        }
        return currentNode
    }

    private fun createFileWithParents(treeUri: Uri, relativePath: String): Uri {
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        require(segments.isNotEmpty()) { "Invalid file path." }
        var parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        for (dirName in segments.dropLast(1)) {
            val existingDir = listChildren(treeUri, parentDocId).firstOrNull { it.name == dirName }
            parentDocId = when {
                existingDir == null -> {
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                    val created = DocumentsContract.createDocument(
                        resolver,
                        parentUri,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        dirName,
                    ) ?: throw IOException("Could not create folder '$dirName'.")
                    DocumentsContract.getDocumentId(created)
                }
                existingDir.isDirectory -> existingDir.documentId
                else -> throw IOException("'$dirName' is a file, not a directory.")
            }
        }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val fileName = segments.last()
        return DocumentsContract.createDocument(resolver, parentUri, mimeForFileName(fileName), fileName)
            ?: throw IOException("Could not create file '$relativePath'.")
    }

    private fun listChildren(treeUri: Uri, parentDocId: String): List<DocNode> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val nodes = mutableListOf<DocNode>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2).orEmpty()
                val size = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                val modified = if (cursor.isNull(4)) 0L else cursor.getLong(4)
                nodes += DocNode(
                    documentId = docId,
                    uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                    name = name,
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    sizeBytes = size,
                    lastModified = modified,
                )
            }
        }
        return nodes
    }

    private fun readTextFromUri(uri: Uri): String {
        val stream = resolver.openInputStream(uri) ?: throw IOException("Could not open workspace file.")
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        stream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (total + read > MAX_READ_BYTES) {
                    throw IOException("File exceeds ${MAX_READ_BYTES / 1024} KB workspace read limit.")
                }
                out.write(buffer, 0, read)
                total += read
            }
        }
        val text = out.toString(Charsets.UTF_8.name())
        if (text.contains('\u0000')) throw IOException("Binary file cannot be read as text.")
        return text
    }

    private data class DocNode(
        val documentId: String,
        val uri: Uri,
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModified: Long,
    )

    companion object {
        private const val MAX_READ_BYTES = 512 * 1024
        private const val MAX_DEPTH = 6
        private val SKIP_DIRS = setOf(".git", ".gradle", "build", "node_modules", ".idea", ".kotlin")
        private val BINARY_EXTENSIONS = setOf(
            "png", "jpg", "jpeg", "webp", "gif", "ico", "pdf", "zip", "jar", "apk", "so", "class", "dex", "ttf", "otf",
        )

        internal fun normalizeRelativePath(raw: String): String {
            val cleaned = raw.trim().replace('\\', '/').trimStart('/')
            require(cleaned.isNotBlank()) { "Path cannot be empty." }
            val segments = cleaned.split('/')
            require(segments.none { it.isEmpty() || it == "." || it == ".." }) {
                "Invalid workspace path '$raw'. Relative paths cannot use '..' or empty segments."
            }
            return segments.joinToString("/")
        }

        internal fun sha256(content: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(content.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        internal fun buildDiffPreview(relativePath: String, before: String?, after: String, maxLines: Int = 80): String {
            val oldLines = before?.lines().orEmpty()
            val newLines = after.lines()
            var prefix = 0
            while (prefix < oldLines.size && prefix < newLines.size && oldLines[prefix] == newLines[prefix]) prefix++
            var oldEnd = oldLines.size
            var newEnd = newLines.size
            while (oldEnd > prefix && newEnd > prefix && oldLines[oldEnd - 1] == newLines[newEnd - 1]) {
                oldEnd--; newEnd--
            }
            val contextBefore = (prefix - 2).coerceAtLeast(0)
            val contextAfterCount = minOf(2, oldLines.size - oldEnd)
            val header = if (before == null) "+++ $relativePath (new file)" else "--- $relativePath\n+++ $relativePath"
            val body = buildList {
                add(header)
                add("@@ -${contextBefore + 1},${oldEnd - contextBefore + contextAfterCount} +${contextBefore + 1},${newEnd - contextBefore + contextAfterCount} @@")
                for (i in contextBefore until prefix) add(" ${oldLines[i]}")
                for (i in prefix until oldEnd) add("-${oldLines[i]}")
                for (i in prefix until newEnd) add("+${newLines[i]}")
                for (i in 0 until contextAfterCount) add(" ${oldLines[oldEnd + i]}")
            }
            return if (body.size <= maxLines) body.joinToString("\n")
            else body.take(maxLines).joinToString("\n") + "\n... (${body.size - maxLines} more diff lines)"
        }

        private fun isLikelyBinaryPath(path: String): Boolean =
            path.substringAfterLast('.', "").lowercase() in BINARY_EXTENSIONS

        private fun mimeForFileName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "json" -> "application/json"
            "md", "markdown" -> "text/markdown"
            "html", "htm" -> "text/html"
            "xml" -> "application/xml"
            else -> "text/plain"
        }
    }
}
