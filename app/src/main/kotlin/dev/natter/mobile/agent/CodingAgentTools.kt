package dev.natter.mobile.agent

import android.net.Uri
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Tracks per-session read fingerprints (stale-write protection) and undo history for SAF workspace mutations. */
class WorkspaceSessionState(
    val workspaceUri: Uri,
    private val workspace: SafWorkspace,
) {
    private val readHashes = ConcurrentHashMap<String, String>()
    private val undoStack = mutableListOf<WorkspaceUndoEntry>()

    fun recordRead(relativePath: String, sha256: String) {
        readHashes[relativePath] = sha256
    }

    fun checkStaleWrite(relativePath: String, currentSha256: String?) {
        val lastKnown = readHashes[relativePath]
        if (lastKnown != null && currentSha256 != null && lastKnown != currentSha256) {
            throw IOException("Stale-write guard: '$relativePath' changed externally since it was last read. Read it again first.")
        }
        if (lastKnown == null && currentSha256 != null) {
            throw IOException("Read '$relativePath' with workspace_read before modifying it.")
        }
    }

    fun recordUndo(entry: WorkspaceUndoEntry) {
        readHashes[entry.relativePath] = entry.resultingSha256
        synchronized(undoStack) { undoStack += entry }
    }

    fun canUndo(): Boolean = synchronized(undoStack) { undoStack.isNotEmpty() }

    fun undoCount(): Int = synchronized(undoStack) { undoStack.size }

    fun undoLast(): String {
        val entry = synchronized(undoStack) { undoStack.lastOrNull() }
            ?: throw IOException("Nothing to undo in this workspace session.")
        val current = workspace.readRawIfExists(workspaceUri, entry.relativePath)
        if (current != null && current.second != entry.resultingSha256) {
            throw IOException("'${entry.relativePath}' changed after the agent edited it, so undo would discard newer work.")
        }
        val msg = workspace.restoreUndo(workspaceUri, entry)
        synchronized(undoStack) { undoStack.remove(entry) }
        if (entry.existedBefore && entry.previousContent != null) {
            readHashes[entry.relativePath] = SafWorkspace.sha256(entry.previousContent)
        } else {
            readHashes.remove(entry.relativePath)
        }
        return msg
    }
}

class WorkspaceListTool(
    private val workspace: SafWorkspace,
    private val session: WorkspaceSessionState,
) : Tool {
    override val name = "workspace_list"
    override val description = "List files and folders inside the user-selected SAF workspace directory."
    override val permission = ToolPermission.ALLOW
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("path", JSONObject().put("type", "string").put("description", "Optional relative subfolder path")),
        )

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val subPath = arguments.optString("path").takeIf { !arguments.isNull("path") }.orEmpty()
        val entries = workspace.list(session.workspaceUri, subPath)
        if (entries.isEmpty()) return "Workspace folder is empty."
        return entries.joinToString("\n") { entry ->
            if (entry.isDirectory) "${entry.relativePath}/" else "${entry.relativePath} (${entry.sizeBytes} bytes)"
        }
    }
}

class WorkspaceReadTool(
    private val workspace: SafWorkspace,
    private val session: WorkspaceSessionState,
) : Tool {
    override val name = "workspace_read"
    override val description = "Read a text/code file from the workspace with line numbers. Supports start_line and max_lines."
    override val permission = ToolPermission.ALLOW
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("path", JSONObject().put("type", "string").put("description", "Relative file path"))
                .put("start_line", JSONObject().put("type", "integer").put("description", "1-based start line (default 1)"))
                .put("max_lines", JSONObject().put("type", "integer").put("description", "Max lines to read (default 200)")),
        )
        .put("required", JSONArray().put("path"))

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val path = arguments.getString("path")
        val start = arguments.optInt("start_line", 1)
        val maxLines = arguments.optInt("max_lines", 200)
        val read = workspace.readFile(session.workspaceUri, path, start, maxLines)
        session.recordRead(read.relativePath, read.sha256)
        return "File: ${read.relativePath} (lines ${read.startLine}-${read.endLine} of ${read.totalLines})\n\n${read.numberedContent}"
    }
}

class WorkspaceGrepTool(
    private val workspace: SafWorkspace,
    private val session: WorkspaceSessionState,
) : Tool {
    override val name = "workspace_grep"
    override val description = "Search for a text or regex pattern across files in the workspace."
    override val permission = ToolPermission.ALLOW
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("pattern", JSONObject().put("type", "string").put("description", "Text or regex pattern to search"))
                .put("path", JSONObject().put("type", "string").put("description", "Optional relative folder/file filter")),
        )
        .put("required", JSONArray().put("pattern"))

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val pattern = arguments.getString("pattern")
        val prefix = arguments.optString("path").takeIf { !arguments.isNull("path") }.orEmpty()
        val matches = workspace.grep(session.workspaceUri, pattern, prefix)
        if (matches.isEmpty()) return "No matches found for '$pattern'."
        return matches.joinToString("\n") { "${it.relativePath}:${it.lineNumber}: ${it.lineText}" }
    }
}

class WorkspaceWriteTool(
    private val workspace: SafWorkspace,
    private val session: WorkspaceSessionState,
) : Tool {
    override val name = "workspace_write"
    override val description = "Create a new file or replace a file's contents in the workspace. Prompts the user with a diff before writing."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("path", JSONObject().put("type", "string").put("description", "Relative file path"))
                .put("content", JSONObject().put("type", "string").put("description", "Full new file content")),
        )
        .put("required", JSONArray().put("path").put("content"))

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val path = SafWorkspace.normalizeRelativePath(arguments.getString("path"))
        val newContent = arguments.getString("content")
        val existing = workspace.readRawIfExists(session.workspaceUri, path)
        session.checkStaleWrite(path, existing?.second)
        val diff = SafWorkspace.buildDiffPreview(path, existing?.first, newContent)
        return ToolApprovalRequest(
            toolName = name,
            title = if (existing == null) "Create $path?" else "Overwrite $path?",
            summary = if (existing == null) "Create new file ($path)" else "Replace file contents ($path)",
            diffPreview = diff,
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val path = SafWorkspace.normalizeRelativePath(arguments.getString("path"))
        val newContent = arguments.getString("content")
        val existing = workspace.readRawIfExists(session.workspaceUri, path)
        session.checkStaleWrite(path, existing?.second)
        val undoEntry = workspace.writeTextFile(session.workspaceUri, path, newContent)
        session.recordUndo(undoEntry)
        return "Wrote ${newContent.lines().size} lines to '$path'."
    }
}

class WorkspaceEditTool(
    private val workspace: SafWorkspace,
    private val session: WorkspaceSessionState,
) : Tool {
    override val name = "workspace_edit"
    override val description = "Edit an existing workspace file by replacing an exact snippet. Read the file first; prompts the user with a diff."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("path", JSONObject().put("type", "string").put("description", "Relative file path"))
                .put("old_text", JSONObject().put("type", "string").put("description", "Exact existing text to replace"))
                .put("new_text", JSONObject().put("type", "string").put("description", "Replacement text")),
        )
        .put("required", JSONArray().put("path").put("old_text").put("new_text"))

    private fun computeUpdated(path: String, oldText: String, newText: String): Pair<String, String> {
        require(oldText.isNotEmpty()) { "old_text cannot be empty." }
        val existing = workspace.readRawIfExists(session.workspaceUri, path)
            ?: throw IOException("File '$path' does not exist.")
        session.checkStaleWrite(path, existing.second)
        val raw = existing.first
        val firstIdx = raw.indexOf(oldText)
        if (firstIdx < 0) throw IOException("old_text was not found in '$path'.")
        if (raw.indexOf(oldText, firstIdx + 1) >= 0) {
            throw IOException("old_text matched multiple locations in '$path'. Include more surrounding context.")
        }
        return raw to (raw.substring(0, firstIdx) + newText + raw.substring(firstIdx + oldText.length))
    }

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val path = SafWorkspace.normalizeRelativePath(arguments.getString("path"))
        val (before, after) = computeUpdated(path, arguments.getString("old_text"), arguments.getString("new_text"))
        return ToolApprovalRequest(
            toolName = name,
            title = "Edit $path?",
            summary = "Apply targeted edit to $path",
            diffPreview = SafWorkspace.buildDiffPreview(path, before, after),
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val path = SafWorkspace.normalizeRelativePath(arguments.getString("path"))
        val (_, after) = computeUpdated(path, arguments.getString("old_text"), arguments.getString("new_text"))
        val undoEntry = workspace.writeTextFile(session.workspaceUri, path, after)
        session.recordUndo(undoEntry)
        return "Edited '$path' successfully."
    }
}
