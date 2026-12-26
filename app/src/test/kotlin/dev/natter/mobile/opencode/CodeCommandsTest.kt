package dev.natter.mobile.opencode

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeCommandsTest {

    @Test
    fun commandsAreFoundByTheirOtherNames() {
        assertEquals("new", appCommand("Clear")?.name)
        assertEquals("compact", appCommand("summarize")?.name)
        assertNull(appCommand("init"))
        val all = APP_COMMANDS + OpencodeCommand("init", "Write AGENTS.md")
        assertEquals("undo", matchingCommands(all, "und").first().name)
        assertTrue(matchingCommands(all, "resu").any { it.name == "sessions" })
        assertEquals(all.size, matchingCommands(all, "").size)
        assertEquals(APP_COMMANDS.size, APP_COMMANDS.distinctBy { it.name }.size)
    }

    @Test
    fun questionsAreReadAndAnsweredInTheirTypes() {
        val form = parseForm(
            JSONObject("""{"id":"f1","title":"Setup","fields":[{"key":"colour","type":"string","required":true,"custom":true,"options":[{"value":"red","label":"Red","description":"Warm"},{"value":"blue"}]},{"key":"parts","type":"multiselect","options":[{"value":"a"},{"value":"b"}]},{"key":"count","type":"integer"},{"key":"ok","type":"boolean"}]}"""),
            "s1",
        )!!
        assertEquals(listOf("red" to "Red: Warm", "blue" to "blue"), form.fields[0].options)
        assertNull(formAnswer(form, mapOf("count" to "2")))
        assertNull(formAnswer(form, mapOf("colour" to "red", "count" to "two")))
        assertEquals("""{"colour":"red","parts":["a","b"],"count":2,"ok":false}""".let(::JSONObject).toString(), formAnswer(form, mapOf("colour" to "red", "parts" to "a\nb", "count" to "2", "ok" to "false")).toString())
    }

    @Test
    fun aQuestionIsShownAsWords() =
        assertEquals("Which colour?", toolInputSummary("""{"questions":[{"question":"Which colour?","header":"Colour"}]}"""))

    @Test
    fun undoHidesTheMessageAndWhatFollows() {
        fun message(id: String, role: String, error: String = "", tokens: Int = 0) = OpencodeMessage(id, role, "text $id", error = error, tokens = tokens)
        val all = listOf(message("1", "user"), message("2", "assistant", tokens = 900), message("3", "user"), message("4", "assistant", "failed"), message("5", "idle", "failed"))
        assertEquals(listOf("1", "2"), all.before("3").map { it.id })
        assertEquals(5, all.before("").size)
        assertEquals(listOf("1", "2", "3", "4"), all.withoutRepeatedErrors().map { it.id })
        assertEquals(900, contextInUse(all))
        assertNull(contextInUse(all + message("6", "note")))
    }

    @Test
    fun sessionsAreNamedAfterTheirFirstMessage() {
        assertEquals("Fix the login bug", sessionTitle("\n# Fix the login bug\nmore"))
        val long = sessionTitle("Please build me a small web page about growing coffee at home in the city")
        assertTrue(long.length <= 49 && long.endsWith("…") && !long.contains(" …"))
        assertEquals("New session", sessionTitle("  "))
    }

    @Test
    fun configKeepsWhatItDoesNotKnow() {
        val root = JSONObject("""{"plugins":["./natter-tools",{"package":"other","options":{"a":1}}],"mcp":{"timeout":5},"providers":{"ollama":{"models":{"m":{"name":"M"}}}}}""")
        OpencodeConfig.addPlugin(root, "new-one")
        OpencodeConfig.addPlugin(root, "other")
        assertEquals(listOf("./natter-tools", "other", "new-one"), OpencodeConfig.plugins(root))
        OpencodeConfig.removePlugin(root, "new-one")
        assertEquals(1, root.getJSONArray("plugins").getJSONObject(1).getJSONObject("options").getInt("a"))
        OpencodeConfig.addServer(root, "docs", "https://example.com/mcp", " key ")
        OpencodeConfig.addServer(root, "local", "bun  x server", "")
        val servers = root.getJSONObject("mcp").getJSONObject("servers")
        assertEquals("Bearer key", servers.getJSONObject("docs").getJSONObject("headers").getString("Authorization"))
        assertEquals("""["bun","x","server"]""", servers.getJSONObject("local").getJSONArray("command").toString())
        OpencodeConfig.removeServer(root, "docs")
        assertEquals(5, root.getJSONObject("mcp").getInt("timeout"))
        assertTrue(OpencodeConfig.setOllamaContext(root, "m", 65_536))
        assertFalse(OpencodeConfig.setOllamaContext(root, "m", 65_536))
        assertEquals("M", root.getJSONObject("providers").getJSONObject("ollama").getJSONObject("models").getJSONObject("m").getString("name"))
    }

    @Test
    fun deletingStaysInsideTheFolder() {
        val base = Files.createTempDirectory("storage").toFile()
        try {
            val project = File(base, "project")
            File(project, "web/node_modules/a").mkdirs()
            File(project, "web/node_modules/a/x.js").writeText("12345")
            File(project, ".git/build").mkdirs()
            File(project, "main.kt").writeText("123")
            val outside = File(base, "outside").apply { mkdirs() }
            File(outside, "keep.txt").writeText("keep")
            // Windows only makes links for administrators; the rest of the test still counts there.
            runCatching { Files.createSymbolicLink(File(project, "web/node_modules/link").toPath(), outside.toPath()) }
            val generated = generatedFolders(project)
            assertEquals(listOf("node_modules"), generated.map { it.name })
            assertTrue(folderSize(project) >= 8)
            generated.forEach(::deleteInside)
            assertEquals(0, generated[0].list()!!.size)
            assertTrue(File(outside, "keep.txt").isFile && File(project, "main.kt").isFile)
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun reportsAreReadable() {
        assertEquals("No files changed in this session.", diffMarkdown(JSONObject("""{"data":[]}""")))
        val diff = diffMarkdown(JSONObject("""{"data":[{"file":"a.txt","patch":"diff --git a b\n--- a\n+++ b\n@@ -1 +1 @@\n-x\n+y","additions":1,"deletions":1}]}"""))
        assertTrue(diff.startsWith("**a.txt**") && "@@ -1 +1 @@\n-x\n+y" in diff && "diff --git" !in diff)
        val stats = statsMarkdown(JSONObject("""{"sessions":2,"prompts":3,"tokens":{"input":1000,"output":5,"cache":{"read":1}},"models":[{"model":{"id":"m"},"steps":4,"tokens":{"input":7}}]}"""))
        assertTrue("1,006" in stats && "| m | 4 | 7 |" in stats && "Cost" !in stats)
    }
}
