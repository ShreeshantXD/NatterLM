package dev.natter.mobile.opencode

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class CodeProject(
    val slug: String,
    val name: String,
    val folderUri: Uri?,
    val directory: File,
) {
    val isLocal: Boolean get() = folderUri == null
}

object NatterProjects {
    private const val PREFS = "natter_code_projects"
    private const val KEY_TREE = "tree_uri"
    private const val KEY_ACTIVE = "active_slug"
    private const val LOCAL_SLUG = "local"
    private const val MAX_SYNC_FILES = 5_000
    private const val MAX_SYNC_BYTES = 250L * 1024L * 1024L
    private val SKIP_DIRS = setOf(
        ".git",
        "node_modules",
        ".gradle",
        "build",
        ".idea",
        ".cxx",
        "__pycache__",
        ".dart_tool",
        "target",
        ".venv",
        "venv",
    )

    /** Credential-bearing files are never mirrored between Documents and the phone, so phone and laptop keep separate keys. */
    internal fun isCredentialFile(name: String): Boolean {
        val lower = name.lowercase()
        if (lower == ".env" || lower.startsWith(".env.")) return true
        if (lower in setOf("auth.json", "opencode.json", ".npmrc", ".netrc", ".pypirc")) return true
        if (lower.endsWith(".pem") || lower.endsWith(".key") || lower.endsWith(".p12")) return true
        return lower.startsWith("id_rsa") || lower.startsWith("id_ed25519")
    }

    fun treeUri(context: Context): Uri? =
        prefs(context).getString(KEY_TREE, null)?.takeIf { it.isNotBlank() }?.let(Uri::parse)

    fun setTreeUri(context: Context, uri: Uri?) {
        val ctx = context.applicationContext
        val editor = prefs(ctx).edit()
        if (uri == null) {
            treeUri(ctx)?.let { old ->
                runCatching {
                    ctx.contentResolver.releasePersistableUriPermission(
                        old,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
            }
            editor.remove(KEY_TREE).remove(KEY_ACTIVE).apply()
            return
        }
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        editor.putString(KEY_TREE, uri.toString()).remove(KEY_ACTIVE).apply()
    }

    fun treeName(context: Context): String {
        val uri = treeUri(context) ?: return ""
        return runCatching { DocumentFile.fromTreeUri(context.applicationContext, uri)?.name }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/').orEmpty()
    }

    @Synchronized
    fun listProjects(context: Context): List<CodeProject> {
        val ctx = context.applicationContext
        val projects = mutableListOf(localProject(ctx))
        val tree = treeUri(ctx) ?: return projects
        val root = runCatching { DocumentFile.fromTreeUri(ctx, tree) }.getOrNull() ?: return projects
        if (!root.exists() || !root.canRead()) return projects
        val folders = runCatching { root.listFiles() }.getOrNull() ?: return projects
        folders
            .filter { it.isDirectory && !it.name.isNullOrBlank() }
            .sortedBy { it.name.orEmpty().lowercase() }
            .forEach { folder ->
                val name = folder.name ?: return@forEach
                projects += safProject(ctx, name, folder.uri)
            }
        return projects
    }

    @Synchronized
    fun active(context: Context): CodeProject {
        val ctx = context.applicationContext
        val projects = listProjects(ctx)
        val savedSlug = prefs(ctx).getString(KEY_ACTIVE, null)
        projects.firstOrNull { it.slug == savedSlug }?.let { return it }
        return projects.firstOrNull { !it.isLocal } ?: projects.first()
    }

    fun setActive(context: Context, slug: String) {
        val ctx = context.applicationContext
        prefs(ctx).edit().putString(KEY_ACTIVE, slug).apply()
        active(ctx).directory.mkdirs()
    }

    @Synchronized
    fun createProject(context: Context, rawName: String): CodeProject {
        val ctx = context.applicationContext
        val name = rawName.trim()
        require(name.isNotBlank()) { "Enter a project name." }
        require(name.length <= 60) { "Project names can be at most 60 characters." }
        require(name.none { it in "/\\:*?\"<>|" } && name != "." && name != "..") {
            "Project names cannot contain / \\ : * ? \" < > |"
        }
        val tree = treeUri(ctx) ?: throw IOException("Choose the Documents/NatterLM folder first.")
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: throw IOException("Cannot open the Documents folder.")
        if (!root.canWrite()) throw IOException("Natter cannot write to the selected Documents folder.")
        if (root.findFile(name) != null) throw IOException("A project named \"$name\" already exists.")
        val created = root.createDirectory(name) ?: throw IOException("Could not create the project folder.")
        return safProject(ctx, name, created.uri)
    }

    @Synchronized
    fun syncDown(context: Context, project: CodeProject) {
        val folderUri = project.folderUri ?: return
        val ctx = context.applicationContext
        val tree = treeUri(ctx) ?: throw IOException("Documents folder access was removed. Choose the folder again.")
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: throw IOException("Cannot open the Documents folder.")
        val folder = root.findFile(project.name)?.takeIf { it.isDirectory }
            ?: throw IOException("\"${project.name}\" is no longer in ${treeName(ctx).ifBlank { "Documents" }}.")
        if (!folder.canRead()) throw IOException("Natter cannot read \"${project.name}\".")
        project.directory.mkdirs()
        syncDirDown(ctx, folder, project.directory, SyncBudget())
    }

    @Synchronized
    fun syncUp(context: Context, project: CodeProject) {
        if (project.folderUri == null) return
        val ctx = context.applicationContext
        if (!project.directory.isDirectory) return
        val tree = treeUri(ctx) ?: throw IOException("Documents folder access was removed. Choose the folder again.")
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: throw IOException("Cannot open the Documents folder.")
        if (!root.canWrite()) throw IOException("Natter cannot write to the selected Documents folder.")
        val folder = root.findFile(project.name)?.takeIf { it.isDirectory }
            ?: root.createDirectory(project.name)
            ?: throw IOException("Could not recreate the \"${project.name}\" folder in Documents.")
        syncDirUp(ctx, project.directory, folder, SyncBudget())
    }

    /** Lists workspace files (newest listing is cheap enough for the in-app workspace browser). */
    fun workspaceFiles(project: CodeProject, limit: Int = 500): List<File> {
        val out = mutableListOf<File>()
        fun walk(dir: File) {
            if (out.size >= limit) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (child in children.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))) {
                if (out.size >= limit) return
                if (child.name in SKIP_DIRS || child.name.endsWith(".natter-tmp")) continue
                if (child.isDirectory) walk(child) else if (child.isFile) out += child
            }
        }
        if (project.directory.isDirectory) walk(project.directory)
        return out
    }

    fun relativePath(root: File, file: File): String = runCatching {
        file.canonicalFile.relativeTo(root.canonicalFile).path.replace('\\', '/')
    }.getOrDefault(file.name)

    fun syncActiveUp(context: Context) {
        val project = active(context)
        if (project.folderUri != null) syncUp(context, project)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun localProject(ctx: Context): CodeProject {
        val dir = File(homeDir(ctx), "workspace").apply { mkdirs() }
        return CodeProject(LOCAL_SLUG, "Local workspace", null, dir)
    }

    private fun safProject(ctx: Context, name: String, folderUri: Uri): CodeProject {
        val slug = slugFor(name)
        val dir = File(projectsDir(ctx), slug).apply { mkdirs() }
        return CodeProject(slug, name, folderUri, dir)
    }

    private fun homeDir(ctx: Context): File = File(ctx.filesDir, "opencode/home")
    private fun projectsDir(ctx: Context): File = File(homeDir(ctx), "projects").apply { mkdirs() }

    private fun slugFor(name: String): String {
        val clean = name.lowercase()
            .map { ch -> if (ch.isLetterOrDigit() && ch.code < 128 || ch == '-' || ch == '_') ch else '-' }
            .joinToString("")
            .trim('-')
            .take(24)
            .ifBlank { "project" }
        val digest = MessageDigest.getInstance("SHA-256").digest(name.toByteArray(Charsets.UTF_8))
        val hash = digest.take(4).joinToString("") { "%02x".format(it) }
        return "saf-$clean-$hash"
    }

    private fun safeName(name: String?): String? {
        if (name.isNullOrBlank()) return null
        if (name == "." || name == ".." || name.contains('/') || name.contains('\\')) return null
        return name
    }

    private fun syncDirDown(ctx: Context, docDir: DocumentFile, destDir: File, budget: SyncBudget) {
        val children = runCatching { docDir.listFiles() }.getOrElse {
            throw IOException("Cannot list a folder in Documents: ${it.message ?: "permission denied"}")
        }
        val keep = mutableSetOf<String>()
        for (doc in children) {
            val name = safeName(doc.name) ?: continue
            if (isCredentialFile(name)) continue
            if (doc.isDirectory) {
                if (name in SKIP_DIRS) continue
                keep += name
                val subDir = File(destDir, name)
                if (!subDir.isDirectory && subDir.exists()) subDir.delete()
                subDir.mkdirs()
                syncDirDown(ctx, doc, subDir, budget)
            } else if (doc.isFile) {
                keep += name
                budget.addFile(doc.length())
                copyDocToFile(ctx, doc, File(destDir, name))
            }
        }
        destDir.listFiles()?.forEach { local ->
            if (local.name !in keep && local.name !in SKIP_DIRS) local.deleteRecursively()
        }
        budget.check()
    }

    private fun copyDocToFile(ctx: Context, doc: DocumentFile, dest: File) {
        val docLength = doc.length()
        val docModified = doc.lastModified()
        if (dest.isFile && docLength >= 0 && dest.length() == docLength &&
            (docModified <= 0 || dest.lastModified() >= docModified)
        ) {
            return
        }
        val parent = dest.parentFile ?: return
        val tmp = File(parent, ".${dest.name}.natter-tmp")
        val input = ctx.contentResolver.openInputStream(doc.uri)
            ?: throw IOException("Cannot read ${doc.name} from Documents.")
        input.use { src ->
            tmp.outputStream().use { dst -> src.copyTo(dst, 64 * 1024) }
        }
        if (dest.exists() && !dest.delete()) {
            tmp.delete()
            throw IOException("Could not replace ${dest.name}.")
        }
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
        if (docModified > 0) dest.setLastModified(docModified)
    }

    private fun syncDirUp(ctx: Context, localDir: File, docDir: DocumentFile, budget: SyncBudget) {
        val entries = localDir.listFiles()?.sortedBy { it.name } ?: return
        for (local in entries) {
            val name = safeName(local.name) ?: continue
            if (name in SKIP_DIRS || name.endsWith(".natter-tmp") || isCredentialFile(name)) continue
            if (local.isDirectory) {
                val subDoc = docDir.findFile(name)?.takeIf { it.isDirectory }
                    ?: docDir.createDirectory(name)
                    ?: throw IOException("Could not create folder $name in Documents.")
                syncDirUp(ctx, local, subDoc, budget)
            } else if (local.isFile) {
                budget.addFile(local.length())
                var doc = docDir.findFile(name)?.takeIf { it.isFile }
                if (doc == null || doc.name != name) {
                    if (doc != null) runCatching { doc.delete() }
                    doc = createNamedFile(ctx, docDir, name)
                        ?: throw IOException("Could not create $name in Documents.")
                }
                val localModified = local.lastModified()
                val docModified = doc.lastModified()
                val same = doc.length() == local.length() &&
                    (localModified <= 0 || docModified <= 0 || docModified >= localModified)
                if (!same) writeFileToDoc(ctx, doc, local)
                budget.check()
            }
        }
    }

    private fun createNamedFile(ctx: Context, parent: DocumentFile, name: String): DocumentFile? {
        var doc = parent.createFile(mimeFor(name), name) ?: return null
        if (doc.name != name) {
            val renamed = runCatching { doc.renameTo(name) }.getOrDefault(false)
            if (!renamed) {
                val newUri = runCatching {
                    DocumentsContract.renameDocument(ctx.contentResolver, doc.uri, name)
                }.getOrNull()
                if (newUri != null) doc = DocumentFile.fromSingleUri(ctx, newUri) ?: doc
            }
        }
        return doc
    }

    private fun writeFileToDoc(ctx: Context, doc: DocumentFile, local: File) {
        val output = runCatching { ctx.contentResolver.openOutputStream(doc.uri, "wt") }.getOrNull()
            ?: runCatching { ctx.contentResolver.openOutputStream(doc.uri, "w") }.getOrNull()
            ?: throw IOException("Cannot write ${local.name} to Documents.")
        output.use { dst ->
            local.inputStream().use { src -> src.copyTo(dst, 64 * 1024) }
        }
        val writtenModified = runCatching { doc.lastModified() }.getOrDefault(0L)
        if (writtenModified > 0) local.setLastModified(writtenModified)
    }

    private fun mimeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private class SyncBudget {
        private var files = 0
        private var bytes = 0L

        fun addFile(length: Long) {
            files += 1
            if (length > 0) bytes += length
            check()
        }

        fun check() {
            if (files > MAX_SYNC_FILES) {
                throw IOException("This project has more than $MAX_SYNC_FILES files; syncing was paused.")
            }
            if (bytes > MAX_SYNC_BYTES) {
                throw IOException("This project is larger than ${MAX_SYNC_BYTES / (1024 * 1024)} MB; syncing was paused.")
            }
        }
    }
}
