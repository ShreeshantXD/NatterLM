package dev.natter.mobile.opencode

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** One line of the storage panel. Without an [action] it only shows its size. */
internal data class StorageItem(val id: String, val title: String, val detail: String, val bytes: Long, val action: String? = null, val warning: String = "")

/** Links are counted and removed as links, so nothing outside the folder is touched. */
internal fun folderSize(root: File): Long {
    var total = 0L
    if (root.exists()) Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
            total += attributes.size()
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, failure: IOException) = FileVisitResult.CONTINUE
    })
    return total
}

internal fun deleteInside(root: File) {
    if (!root.isDirectory) return
    Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
            Files.delete(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(folder: Path, failure: IOException?): FileVisitResult {
            if (failure != null) throw failure
            if (folder != root.toPath()) Files.delete(folder)
            return FileVisitResult.CONTINUE
        }
    })
}

/** Folders that tools make again, such as node_modules, at any depth of a project. */
internal fun generatedFolders(root: File): List<File> {
    val found = mutableListOf<File>()
    if (root.isDirectory) Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(folder: Path, attributes: BasicFileAttributes): FileVisitResult {
            val name = folder.fileName.toString()
            if (name == ".git") return FileVisitResult.SKIP_SUBTREE
            if (folder == root.toPath() || name !in NatterProjects.SKIP_DIRS) return FileVisitResult.CONTINUE
            found += folder.toFile()
            return FileVisitResult.SKIP_SUBTREE
        }

        override fun visitFileFailed(file: Path, failure: IOException) = FileVisitResult.CONTINUE
    })
    return found
}

internal object OpencodeStorage {
    const val SESSIONS = "sessions"
    private const val TEMPORARY = "temporary"

    private fun home(context: Context) = OpencodeRuntime.homeDir(context.applicationContext)
    private fun data(home: File) = File(home, ".local/share/opencode")
    private fun temporary(home: File) = listOf(File(home, "tmp"), File(home, ".cache/bun"), File(data(home), "log"), File(data(home), "tool-output"), File(data(home), "shell"))

    fun items(context: Context): List<StorageItem> {
        val home = home(context)
        val active = NatterProjects.active(context)
        val projects = NatterProjects.listProjects(context)
        val folder = NatterProjects.treeName(context).ifBlank { "NatterLM" }
        val left = projects.map { it.directory.name }.toSet().let { known ->
            File(home, "projects").listFiles().orEmpty().filter { it.isDirectory && it.name !in known }
        }
        return buildList {
            projects.forEach { project ->
                val size = folderSize(project.directory)
                if (size == 0L && project.slug != active.slug) return@forEach
                add(
                    when {
                        project.slug == active.slug -> StorageItem("project:${project.slug}", project.name, "Open now", size)
                        project.isLocal -> StorageItem("project:${project.slug}", project.name, "Only on this phone", size, "Delete files", "These files are only on this phone. You can't undo this.")
                        else -> StorageItem(
                            "project:${project.slug}", project.name, "Copy of Documents/$folder/${project.name}", size, "Remove copy",
                            "Your files are saved to Documents first and stay there. Git history, installed packages and key files such as .env are only in this copy and will be gone.",
                        )
                    },
                )
                val made = generatedFolders(project.directory)
                val bytes = made.sumOf(::folderSize)
                if (bytes > 0) add(
                    StorageItem(
                        "generated:${project.slug}", "Generated folders in ${project.name}", made.take(4).joinToString { NatterProjects.relativePath(project.directory, it) } + if (made.size > 4) " and ${made.size - 4} more" else "",
                        bytes, "Delete", "Installing or building makes these again:\n" + made.joinToString("\n") { NatterProjects.relativePath(project.directory, it) },
                    ),
                )
            }
            left.forEach { add(StorageItem("left:${it.name}", it.name.removePrefix("saf-").substringBeforeLast('-'), "Not found in Documents", folderSize(it), "Delete", "This project was not found in Documents, so this may be the only copy. You can't undo this.")) }
            add(StorageItem(SESSIONS, "Sessions", "Messages and tool results", data(home).listFiles().orEmpty().filter { it.name.startsWith("opencode.db") }.sumOf { it.length() }, "Choose sessions"))
            add(StorageItem(TEMPORARY, "Temporary files and logs", "Left behind by commands and the agent", temporary(home).sumOf(::folderSize), "Clear", "NatterCode restarts for this. Sessions and projects stay."))
            add(StorageItem("addons", "Plugins and skills", "", folderSize(File(home, ".config/opencode")) + folderSize(File(home, ".cache/opencode"))))
            add(StorageItem("runtime", "Git and tools", "NatterCode needs these", folderSize(File(home.parentFile, "usr"))))
        }
    }

    /** Deletes what the item stands for. Clearing temporary files needs a stopped runtime. */
    fun clear(context: Context, id: String) {
        val home = home(context)
        val name = id.substringAfter(':')
        when (id.substringBefore(':')) {
            TEMPORARY -> temporary(home).forEach(::deleteInside)
            "left" -> {
                val target = File(home, "projects").listFiles().orEmpty().firstOrNull { it.name == name } ?: return
                deleteInside(target)
                target.delete()
            }
            "generated" -> generatedFolders(project(context, name).directory).forEach { deleteInside(it); it.delete() }
            "project" -> {
                val project = project(context, name)
                check(project.slug != NatterProjects.active(context).slug) { "Open another project first." }
                // Work that has not reached Documents yet is saved there, and nothing is deleted when that fails.
                if (!project.isLocal) {
                    NatterProjects.syncUp(context, project)
                    NatterProjects.forgetSync(project)
                }
                deleteInside(project.directory)
            }
        }
    }

    fun needsStop(id: String) = id == TEMPORARY

    private fun project(context: Context, slug: String) =
        NatterProjects.listProjects(context).firstOrNull { it.slug == slug } ?: throw IOException("This project is no longer there.")
}
