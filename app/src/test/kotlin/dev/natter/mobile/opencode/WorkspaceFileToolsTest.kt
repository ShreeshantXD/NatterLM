package dev.natter.mobile.opencode

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class WorkspaceFileToolsTest {

    private fun input(vararg pairs: Pair<String, String>) = JSONObject().apply {
        pairs.forEach { (k, v) -> put(k, v) }
    }.toString()

    private fun part(name: String, input: String) =
        OpencodeMessagePart(type = "tool", name = name, status = "completed", input = input)

    @Test
    fun writeAndEditResolveFilesInsideWorkspace() {
        val root = File(System.getProperty("java.io.tmpdir"), "natter-ws-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val page = File(root, "index.html").apply { writeText("<h1>hi</h1>") }
            val nested = File(root, "src").apply { mkdirs() }
            val main = File(nested, "main.kt").apply { writeText("fun main() {}") }

            assertEquals(page.canonicalPath, toolFilePath(part("write", input("filePath" to page.absolutePath, "content" to "x")), root))
            assertEquals(main.canonicalPath, toolFilePath(part("edit", input("file_path" to "src/main.kt")), root))
            assertEquals(page.canonicalPath, toolFilePath(part("apply_patch", input("filePath" to "index.html")), root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsOtherToolsEscapesAndMissingFiles() {
        val root = File(System.getProperty("java.io.tmpdir"), "natter-ws-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val outside = File(root.parentFile, "natter-outside-${System.nanoTime()}.txt").apply { writeText("x") }
            File(root, "index.html").writeText("ok")
            try {
                assertNull(toolFilePath(part("write", input("filePath" to outside.absolutePath)), root))
                assertNull(toolFilePath(part("write", input("filePath" to "../${outside.name}")), root))
                assertNull(toolFilePath(part("write", input("filePath" to "missing.html")), root))
                assertNull(toolFilePath(part("read", input("filePath" to "index.html")), root))
                assertNull(toolFilePath(part("write", "not json"), root))
                assertNull(toolFilePath(part("write", input("filePath" to "index.html")), null))
            } finally {
                outside.delete()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun workspaceFilesSkipGeneratedFoldersAndReportRelativePaths() {
        val root = File(System.getProperty("java.io.tmpdir"), "natter-ws-list-${System.nanoTime()}").apply { mkdirs() }
        try {
            File(root, "index.html").writeText("ok")
            File(root, "src").mkdirs()
            File(root, "src/app.kt").writeText("ok")
            File(root, "node_modules/pkg").mkdirs()
            File(root, "node_modules/pkg/index.js").writeText("x")
            File(root, ".git").mkdirs()
            File(root, ".git/HEAD").writeText("x")
            val project = CodeProject("local", "Local workspace", null, root)

            val files = NatterProjects.workspaceFiles(project)

            assertEquals(listOf("index.html", "src/app.kt"), files.map { NatterProjects.relativePath(root, it) }.sorted())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun syncKeepsTheNewerFile() {
        assertEquals(false, NatterProjects.shouldReplace(targetLength = 5, targetModified = 200, sourceLength = 9, sourceModified = 100))
        assertEquals(true, NatterProjects.shouldReplace(targetLength = 5, targetModified = 100, sourceLength = 5, sourceModified = 200))
        assertEquals(true, NatterProjects.shouldReplace(targetLength = 5, targetModified = 100, sourceLength = 9, sourceModified = 100))
        assertEquals(false, NatterProjects.shouldReplace(targetLength = 5, targetModified = 0, sourceLength = 5, sourceModified = 100))
    }

    @Test
    fun onlyRealDeletionsReachDocuments() {
        val synced = setOf("a.txt", "src/b.kt", "src/c.kt")
        assertEquals(setOf("src/b.kt"), NatterProjects.deletedHere(synced, setOf("a.txt", "src/c.kt", "new.txt")))
        assertEquals(emptySet<String>(), NatterProjects.deletedHere(synced, synced))
        assertEquals(emptySet<String>(), NatterProjects.deletedHere(synced, setOf("A.txt", "src/b.kt", "src/c.kt")))
        // The copy was cleared, or never came down: the files in Documents are the only ones left.
        assertEquals(emptySet<String>(), NatterProjects.deletedHere(synced, emptySet()))
        assertEquals(emptySet<String>(), NatterProjects.deletedHere(synced, setOf("new.txt")))
        assertEquals(emptySet<String>(), NatterProjects.deletedHere(emptySet(), setOf("a.txt")))
    }

    @Test
    fun longToolInputStaysValidJson() {
        val state = JSONObject().put("input", JSONObject().put("filePath", "a.kt").put("content", "x".repeat(9_000)))
        val input = JSONObject(OpencodeClient("http://127.0.0.1", "").toolInput(state))
        assertEquals("a.kt", input.getString("filePath"))
        assertEquals(1_500, input.getString("content").length)
    }

    @Test
    fun credentialFilesAreNeverSyncedBetweenPhoneAndLaptop() {
        listOf(".env", ".env.local", "auth.json", "opencode.json", ".npmrc", ".netrc", ".pypirc", "server.pem", "tls.key", "id_rsa", "id_ed25519.pub")
            .forEach { assert(NatterProjects.isCredentialFile(it)) { "expected $it to be credential-like" } }
        listOf("index.html", "src/app.kt", "environment.md", "auth.json.example", "README.md")
            .forEach { assert(!NatterProjects.isCredentialFile(it)) { "expected $it to sync normally" } }
    }
}
