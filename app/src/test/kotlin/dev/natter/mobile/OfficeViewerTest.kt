package dev.natter.mobile

import dev.natter.mobile.integrations.htmlPage
import dev.natter.mobile.integrations.officePage
import dev.natter.mobile.integrations.showNumber
import dev.natter.mobile.integrations.writeDocx
import dev.natter.mobile.integrations.writePptx
import dev.natter.mobile.integrations.writeXlsx
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Set OFFICE_OUT to a folder to keep the pages and look at them in a browser. */
class OfficeViewerTest {
    private val folder = System.getenv("OFFICE_OUT")?.let(::File)?.apply { mkdirs() } ?: java.nio.file.Files.createTempDirectory("viewer").toFile()

    private fun shown(name: String, write: (File) -> Unit): String {
        val file = File(folder, name).also(write)
        return officePage(file)!!.also { File(folder, "$name.html").writeText(it) }
    }

    private val chart = "```chart\ntype: bar\ntitle: Sales\nJan: 12\nFeb: 15\nMar: 9\n```"

    @Test
    fun slidesKeepTheirTextAndNothingInThemRuns() {
        val html = shown("deck.pptx") {
            writePptx(it, "# Coffee <script>alert(1)</script>\nA short history\n## Origins\n- **Ethiopia**: first plants\n- **Yemen**: first trade\n- **Europe**: first cafés\n## Sales\nGrowing every year\n\n$chart\n## Numbers\n- **70%** of adults\n- **2.5B** cups a day\n## Steps\nBrew it well\n1. Grind\n2. Pour\n3. Wait\n## Prices\n| Drink | Price |\n|---|---|\n| Latte | 4.50 |\n| Tea | 3 |")
        }
        assertEquals(6, Regex("<section>").findAll(html).count())
        assertTrue(listOf("Ethiopia", "first cafés", "Latte", "<svg", "2.5B", "Grind").all(html::contains))
        assertFalse(html.contains("<script"))
    }

    @Test
    fun wordFileShowsListsTablesAndCharts() {
        val html = shown("report.docx") {
            writeDocx(it, "# Trip & plan\nIntro with **bold** and [a link](https://example.com).\n## Steps\n1. First\n2. Second\n\n- dot\n\n> A quote\n\n| Item | Cost |\n|---|---|\n| Tea | 20 |\n\n$chart\n\n```\nval x = 1 < 2\n```")
        }
        assertTrue(listOf("Trip &amp; plan", ">1.</span>", ">2.</span>", "•", "font-weight:700", "Tea", "<svg", "1 &lt; 2").all(html::contains))
    }

    @Test
    fun spreadsheetWorksOutItsFormulas() {
        val html = shown("budget.xlsx") {
            writeXlsx(it, "# Budget\n| Item | Cost | Share |\n|---|---|---|\n| Rent | $1,200 | =B2/B4 |\n| Food | $300.50 | =B3/B4 |\n| Total | =SUM(B2:B3) | =VLOOKUP(1,A1:B2,2) |\n\n$chart\n# Next\n| Name | Value |\n|---|---|\n| Double | =(Budget!B4+1)*2 |\n| Itself | =B3 |")
        }
        assertTrue(listOf("$1,500.50", ">3003<", "=VLOOKUP(1,A1:B2,2)", "=B3", "<svg").all(html::contains))
        assertEquals("2026-12-27", showNumber(46_383.0, "yyyy\\-mm\\-dd"))
        assertEquals("12.5%", showNumber(0.125, "0.0%"))
        assertEquals("-$1,200", showNumber(-1200.0, "\"$\"#,##0"))
    }

    @Test
    fun webPagesDrawTheirCharts() = assertTrue(htmlPage("# Report\n\n$chart").contains("<svg"))
}
