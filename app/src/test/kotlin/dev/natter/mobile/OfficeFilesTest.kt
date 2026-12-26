package dev.natter.mobile

import dev.natter.mobile.integrations.TextEdit
import dev.natter.mobile.integrations.editOfficeText
import dev.natter.mobile.integrations.editText
import dev.natter.mobile.integrations.editXlsx
import dev.natter.mobile.integrations.looksSecret
import dev.natter.mobile.integrations.parseXml
import dev.natter.mobile.integrations.pickMemories
import dev.natter.mobile.integrations.readPptx
import dev.natter.mobile.integrations.readXlsx
import dev.natter.mobile.integrations.sameFact
import dev.natter.mobile.integrations.writeDocx
import dev.natter.mobile.integrations.writePptx
import dev.natter.mobile.integrations.writeXlsx
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Set OFFICE_OUT to a folder to keep the files and open them in Office. */
class OfficeFilesTest {
    private val folder = System.getenv("OFFICE_OUT")?.let(::File)?.apply { mkdirs() } ?: createTempDir()

    @Suppress("DEPRECATION")
    private fun createTempDir() = kotlin.io.createTempDir().apply { deleteOnExit() }

    private fun file(name: String) = File(folder, name)

    private fun assertWellFormed(file: File) = ZipFile(file).use { zip ->
        zip.entries().asSequence().forEach { parseXml(zip.getInputStream(it).readBytes()) }
    }

    private val report = """
        # Café & <Bar> report
        Intro with **bold**, *italic*, `code` and [a link](https://example.com/?a=1&b=2).
        ## Steps
        1. First
        2. Second
           - nested point
        3. Third

        Text between lists.

        1. Restarts at one
        > A quote
        | Item | Cost |
        |---|---|
        | Tea | 20 |
        | Cake | 45.5 |
        ```
        val x = 1 < 2
        ```
        ---
        ### हिन्दी शीर्षक
        Last paragraph.
    """.trimIndent()

    @Test
    fun wordFileIsReadBackAndEditedInPlace() {
        val made = file("report.docx").also { writeDocx(it, report) }
        assertWellFormed(made)
        val text = made.inputStream().use(::extractDocxText)
        assertTrue(text.contains("Café & <Bar> report") && text.contains("हिन्दी शीर्षक") && text.contains("val x = 1 < 2"))

        val changed = file("report-2.docx")
        // The first edit crosses from plain into bold text; the second adds paragraphs.
        editOfficeText(made, changed, listOf(TextEdit("Intro with bold", "Opening with strong"), TextEdit("Last paragraph.", "New last.\nAnd one more & done.")))
        assertWellFormed(changed)
        val result = changed.inputStream().use(::extractDocxText)
        assertTrue(result.contains("Opening with strong, italic"))
        assertTrue(result.endsWith("New last.\nAnd one more & done."))
    }

    @Test
    fun slidesSplitWhenTheyOverflow() {
        val made = file("deck.pptx")
        val long = (1..30).joinToString("\n") { "- Point number $it with a few more words to read" }
        writePptx(made, "# Big plan\nA short subtitle\n\n## Costs\nWhat we pay:\n| Item | Cost |\n|---|---|\n| Tea | 20 |\n\n## Many points\n$long\n---\n### Loose slide\n1. One\n2. Two **bold**\n`code`")
        assertWellFormed(made)
        val slides = readPptx(made).split("\n\n")
        assertTrue(slides[0].contains("Big plan\nA short subtitle"))
        assertTrue(slides[1].contains("What we pay:\nItem\nCost\nTea\n20"))
        assertTrue(slides.count { it.contains("Many points") } in 2..4)
        assertEquals(30, Regex("Point number").findAll(slides.joinToString()).count())

        val changed = file("deck-2.pptx")
        editOfficeText(made, changed, listOf(TextEdit("A short subtitle", "A better one")))
        assertWellFormed(changed)
        assertTrue(readPptx(changed).contains("Big plan\nA better one"))
    }

    @Test
    fun spreadsheetKeepsCodesAndEditsCells() {
        val made = file("budget.xlsx")
        writeXlsx(made, "# Budget: May/June\n| Item | Cost | Code |\n|---|---|---|\n| Tea | 20 | 007 |\n| Cake | 45.5 | 12 |\n| Total | =SUM(B2:B3) | |\n\n# People\n| Name |\n|---|\n| Zoë |")
        assertWellFormed(made)
        val text = readXlsx(made, 80_000)
        assertTrue(text, text.contains("Sheet: Budget  May June") || text.contains("Sheet: Budget"))
        assertTrue(text, text.contains("2\tTea\t20\t007") && text.contains("{=SUM(B2:B3)}") && text.contains("Sheet: People"))

        val changed = file("budget-2.xlsx")
        editXlsx(made, changed, listOf(TextEdit("B2", "30"), TextEdit("People!B2", "new & cell"), TextEdit("A9", "late row")))
        assertWellFormed(changed)
        val result = readXlsx(changed, 80_000)
        assertTrue(result, result.contains("2\tTea\t30\t007") && result.contains("2\tZoë\tnew & cell") && result.contains("9\tlate row"))
        writeXlsx(file("list.xlsx"), "Name,Note\n\"Smith, J\",\"said \"\"hi\"\"\"")
        assertTrue(readXlsx(file("list.xlsx"), 80_000).contains("2\tSmith, J\tsaid \"hi\""))
    }

    @Test
    fun unclearEditsChangeNothing() {
        assertEquals("say \u201Chello\u201D now", editText("say \u201Chi\u201D now", listOf(TextEdit("\"hi\"", "\u201Chello\u201D"))))
        listOf("a" to "appears 2 times", "zzz" to "Not found", "" to "empty").forEach { (old, message) ->
            val error = runCatching { editText("a b a", listOf(TextEdit(old, "x"))) }.exceptionOrNull()
            assertTrue(error!!.message!!.contains(message))
        }
    }

    @Test
    fun memoriesAreMatchedAndSecretsRefused() {
        assertTrue(sameFact("The user likes metric units", "Likes metric units."))
        assertFalse(sameFact("Likes coffee", "Does not like coffee"))
        assertFalse(sameFact("Has a sister in Pune", "Has a sister in Delhi"))
        listOf("My password is hunter2", "Card 4111 1111 1111 1111", "key sk-abcdefghijkl").forEach { assertTrue(it, looksSecret(it)) }
        listOf("Uses a password manager", "Phone is 98765 43210", "Studying for exams in 2027").forEach { assertFalse(it, looksSecret(it)) }
        val memories = (1L..60L).map { LocalMemory(it, if (it == 3L) "Is allergic to peanuts" else "Filler fact number $it ".padEnd(100, '.'), it) }
        val picked = pickMemories(memories, "Can I eat a cake with peanuts?")
        assertEquals(3L, picked.first().id)
        assertTrue(picked.sumOf { it.content.length } <= 3_000 && picked[1].id == 60L)
    }
}
