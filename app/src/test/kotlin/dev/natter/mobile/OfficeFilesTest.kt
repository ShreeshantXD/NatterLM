package dev.natter.mobile

import dev.natter.mobile.integrations.TextEdit
import dev.natter.mobile.integrations.changeParts
import dev.natter.mobile.integrations.cleanDocument
import dev.natter.mobile.integrations.docParts
import dev.natter.mobile.integrations.docTheme
import dev.natter.mobile.integrations.editOfficeText
import dev.natter.mobile.integrations.editText
import dev.natter.mobile.integrations.editXlsx
import dev.natter.mobile.integrations.joinParts
import dev.natter.mobile.integrations.looksSecret
import dev.natter.mobile.integrations.mergeSlide
import dev.natter.mobile.integrations.parseChart
import dev.natter.mobile.integrations.parseXml
import dev.natter.mobile.integrations.partTitle
import dev.natter.mobile.integrations.pickMemories
import dev.natter.mobile.integrations.readPptx
import dev.natter.mobile.integrations.readXlsx
import dev.natter.mobile.integrations.sameFact
import dev.natter.mobile.integrations.withTheme
import dev.natter.mobile.integrations.writeDocx
import dev.natter.mobile.integrations.writePptx
import dev.natter.mobile.integrations.writeXlsx
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Set OFFICE_OUT to a folder to keep the files and open them in Office. */
class OfficeFilesTest {
    private val folder = System.getenv("OFFICE_OUT")?.let(::File)?.apply { mkdirs() } ?: createTempDir()

    private fun createTempDir() = java.nio.file.Files.createTempDirectory("office").toFile().apply { deleteOnExit() }

    private fun file(name: String) = File(folder, name)

    private fun assertWellFormed(file: File) = ZipFile(file).use { zip ->
        zip.entries().asSequence().forEach { if (it.name.endsWith(".xml") || it.name.endsWith(".rels")) parseXml(zip.getInputStream(it).readBytes()) }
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

    private val coffee = """
        # Coffee
        From cherry to cup
        ## Why people love it
        - **2.25B** cups drunk every day
        - **70+** countries grow it
        - **95 mg** caffeine in a cup
        ## Main kinds
        - **Arabica**: Smooth and sweet, about 60% of the world's coffee
        - **Robusta**: Strong and bitter, with twice the caffeine
        - **Liberica**: Rare, smoky and floral
        ## From bean to cup
        1. Pick ripe cherries
        2. Dry and hull the beans
        3. Roast until brown
        4. Grind and brew
        ## Top growers
        Brazil has led for over 150 years.
        ```chart
        type: bar
        title: Million bags a year
        Brazil: 66
        Vietnam: 29
        Colombia: 12
        ```
        ## A picture
        ![A cup](cup.png)
        # Part two
        ## Brewing
        ### Espresso
        - 25 seconds
        - Strong
        ### Filter
        - 3 minutes
        - Clean
        ## Prices
        | Shop | Price |
        |---|---|
        | Home | $0.40 |
        | Cafe | $3.50 |
        ## In short
        > Coffee is a language in itself.
        Jackie Chan
    """.trimIndent()

    // The smallest valid PNG header is enough to place a picture.
    private val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAIAAAB7QOjdAAAADElEQVR42mNgaGAAAAEEAIFHBJLhAAAAAElFTkSuQmCC")

    @Test
    fun designedFilesAreWellFormed() {
        val pictures = dev.natter.mobile.integrations.DocPictures { name -> png.takeIf { name == "cup.png" } }
        file("coffee.pptx").let { writePptx(it, coffee, pictures); assertWellFormed(it) }
        file("coffee.docx").let { writeDocx(it, coffee, pictures); assertWellFormed(it) }
        ZipFile(file("coffee.pptx")).use { zip ->
            assertEquals(10, zip.entries().asSequence().count { it.name.matches(Regex("ppt/slides/slide\\d+\\.xml")) })
            assertTrue(zip.getEntry("ppt/charts/chart1.xml") != null && zip.entries().asSequence().any { it.name.startsWith("ppt/media/") })
        }
        val sales = file("sales.xlsx")
        writeXlsx(sales, "# Sales\n| Month | Income | Growth |\n|---|---|---|\n| Jan | $1,200 | 5% |\n| Feb | $1,450.50 | 12.5% |\n| Total | =SUM(B2:B3) | |\n```chart\ntype: line\nJan: 1200\nFeb: 1450.5\n```")
        assertWellFormed(sales)
        val text = readXlsx(sales, 9_000)
        assertTrue(text, text.contains("Jan\t1200\t0.05") && text.contains("Feb\t1450.50\t0.125"))
    }

    @Test
    fun partsAreReplacedAddedAndRemovedByTheirFirstNumbers() {
        val deck = "<!-- theme: warm -->\n# Coffee\nHi\n\n## Kinds\n- a\n\n## End\n- b"
        fun titles(text: String) = docParts(text, true).map(::partTitle)
        val changed = changeParts(deck, true, listOf(1 to "", 2 to "- robusta"), "## New\n- c", after = 2)
        assertEquals(listOf("Kinds", "New", "End"), titles(changed))
        assertTrue(changed, changed.startsWith("<!-- theme: warm -->") && "- robusta" in changed && "- a" !in changed)
        assertThrows(IllegalArgumentException::class.java) { changeParts(deck, true, listOf(9 to "x")) }
        assertThrows(IllegalArgumentException::class.java) { changeParts(deck, true, listOf(1 to "", 2 to "", 3 to "")) }
        assertEquals(listOf("Coffee", "Kinds", "End", "More"), titles(mergeSlide(deck, "## More\n- d")))
        assertTrue("- z" in mergeSlide(deck, "## Kinds\n- z") && titles(mergeSlide(deck, "## Kinds\n- z")).size == 3)
    }

    @Test
    fun messyModelOutputIsRepaired() {
        val clean = cleanDocument("pptx", "```markdown\nSlide 1: Coffee\n- a\n\n**Slide 2: Beans**\n- b\nSlide 3\n## Real\n- c\n```")
        assertEquals(listOf("Coffee", "Beans", "Real"), docParts(clean, true).map(::partTitle))
        assertEquals("# A\n- b", cleanDocument("docx", "# A\\n- b"))
        val deck = "# A\ntext\n---\nloose\n## B\n- x\n```\n# not a slide\n```\n## C"
        assertEquals(listOf("A", "loose", "B", "C"), docParts(deck, true).map(::partTitle))
        assertEquals(docParts(deck, true), docParts(joinParts(docParts(deck, true)), true))
        val chart = parseChart("type: pie\nBrazil: 37%\n- Vietnam: 1,700")!!
        assertEquals(listOf(37.0, 1700.0), chart.series.single().second)
        assertEquals("warm", docTheme("# All about coffee").name)
        assertEquals("green", docTheme(withTheme("# All about coffee", "Green")).name)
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

    @Test
    fun aDeckFromASmallModelStillLooksDesigned() {
        val written = "<!-- theme: green -->\n# Tea: The World's Most Popular Beverage\n**Origin • History • Types**\n- Drunk by billions daily\n- Comes from China\n- Grown in warm regions\n" +
            "## How Tea Began\n**The Legend & Discovery**\n> A prince discovered tea when leaves floated in his boiled water\n- Traders took tea seeds from China to Sri Lanka in the 12th century\n- Arab traders spread tea culture through the Middle East\n- It reached Britain in the 1600s and changed social customs\n" +
            "## Tea Production by Country\n- **India**: ~1.4M tons (second)\n- **China**: ~3.1 million tons\n- **Kenya**: 570,000 tons\n![Bar chart of tea by country](chart_data.jpg)\n## Next\n- One\n- Two"
        val clean = cleanDocument("pptx", written)
        assertTrue("China: 3100000" in clean && "Kenya: 570000" in clean && "chart_data" !in clean)
        assertTrue("chart_data" in cleanDocument("pptx", written) { true })
        assertEquals("![A graph](x.png)", cleanDocument("docx", "![A graph](x.png)"))
        val deck = file("tea.pptx")
        writePptx(deck, clean)
        assertWellFormed(deck)
        ZipFile(deck).use { zip ->
            assertTrue("slideLayout1" in zip.getInputStream(zip.getEntry("ppt/slides/_rels/slide1.xml.rels")).reader().readText())
            assertTrue(zip.getEntry("ppt/charts/chart1.xml") != null && zip.getEntry("ppt/slides/slide4.xml") != null && zip.getEntry("ppt/slides/slide5.xml") == null)
        }
    }
}
