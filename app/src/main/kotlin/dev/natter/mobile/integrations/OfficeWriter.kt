package dev.natter.mobile.integrations

import dev.natter.mobile.MarkdownPart
import dev.natter.mobile.bulletPattern
import dev.natter.mobile.headingPattern
import dev.natter.mobile.inlineMarkdownPattern
import dev.natter.mobile.numberPattern
import dev.natter.mobile.parseMarkdownParts
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil

/** One piece of a document, read from the Markdown the model writes. */
internal sealed interface DocBlock {
    data class Heading(val text: String, val level: Int) : DocBlock
    data class Body(val text: String, val quote: Boolean = false) : DocBlock
    data class Item(val text: String, val level: Int, val number: String? = null) : DocBlock
    data class Code(val text: String) : DocBlock
    data class Table(val rows: List<List<String>>) : DocBlock
    data object Break : DocBlock
}

internal data class DocRun(val text: String, val bold: Boolean = false, val italic: Boolean = false, val strike: Boolean = false, val code: Boolean = false, val link: String? = null)

internal fun docBlocks(markdown: String): List<DocBlock> = parseMarkdownParts(markdown.replace("\r\n", "\n")).mapNotNull { part ->
    when (part) {
        is MarkdownPart.Code -> DocBlock.Code(part.value)
        is MarkdownPart.Table -> DocBlock.Table((listOf(part.header) + part.rows).map { row -> List(part.header.size) { row.getOrElse(it) { "" } } })
        MarkdownPart.Divider -> DocBlock.Break
        is MarkdownPart.TextLine -> {
            val line = part.value.trimEnd()
            val level = (line.takeWhile { it == ' ' || it == '\t' }.sumOf { if (it == '\t') 4 else 1 } / 2).coerceAtMost(3)
            val heading = headingPattern.matchEntire(line)
            val bullet = bulletPattern.matchEntire(line)
            val number = numberPattern.matchEntire(line)
            when {
                line.isBlank() -> null
                heading != null -> DocBlock.Heading(heading.groupValues[2].trim().trimEnd('#').trimEnd(), heading.groupValues[1].length)
                bullet != null -> DocBlock.Item(bullet.groupValues[1], level)
                number != null -> DocBlock.Item(number.groupValues[2], level, number.groupValues[1])
                line.trimStart().startsWith(">") -> DocBlock.Body(line.trimStart().removePrefix(">").trim(), quote = true)
                else -> DocBlock.Body(line.trim())
            }
        }
    }
}

internal fun docRuns(text: String): List<DocRun> = buildList {
    var start = 0
    inlineMarkdownPattern.findAll(text).forEach { match ->
        if (match.range.first > start) add(DocRun(text.substring(start, match.range.first)))
        val (_, label, url, stars, underscores, strike, code, star) = match.destructured
        add(
            when {
                url.isNotEmpty() -> DocRun(label, link = url)
                stars.isNotEmpty() || underscores.isNotEmpty() -> DocRun(stars + underscores, bold = true)
                strike.isNotEmpty() -> DocRun(strike, strike = true)
                code.isNotEmpty() -> DocRun(code, code = true)
                else -> DocRun(star, italic = true)
            },
        )
        start = match.range.last + 1
    }
    if (start < text.length) add(DocRun(text.substring(start)))
}

internal fun plainText(markdown: String): String = docRuns(markdown).joinToString("") { it.text }

/** XML 1.0 forbids most control characters, and Office refuses a file that holds one. */
internal fun xmlEscape(text: String): String = buildString(text.length) {
    text.forEach {
        when {
            it == '&' -> append("&amp;")
            it == '<' -> append("&lt;")
            it == '>' -> append("&gt;")
            it == '"' -> append("&quot;")
            it < ' ' && it != '\t' && it != '\n' && it != '\r' || it == '\uFFFE' || it == '\uFFFF' -> Unit
            else -> append(it)
        }
    }
}

private const val XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>"""
private const val RELS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val OFFICE_TYPE = "application/vnd.openxmlformats-officedocument"

private fun writePackage(file: File, parts: Map<String, String>) = ZipOutputStream(file.outputStream().buffered()).use { zip ->
    parts.forEach { (name, body) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write((XML + body).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }
}

private fun contentTypes(overrides: Map<String, String>) =
    """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>""" +
        overrides.entries.joinToString("") { """<Override PartName="/${it.key}" ContentType="$OFFICE_TYPE.${it.value}+xml"/>""" } + "</Types>"

/** Each entry is an id, a relationship type and a target. */
private fun relationships(vararg entries: Triple<String, String, String>) =
    """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        entries.joinToString("") { (id, type, target) -> """<Relationship Id="$id" Type="$RELS/$type" Target="$target"/>""" } + "</Relationships>"

// Word

internal fun writeDocx(file: File, markdown: String) {
    val blocks = docBlocks(markdown)
    // Numbering 1 is bullets; every numbered list gets its own so it restarts at its first number.
    val listStarts = mutableListOf<Int>()
    var inNumberedList = false
    var titled = false

    fun run(run: DocRun): String {
        val style = buildString {
            if (run.code) append("""<w:rFonts w:ascii="Consolas" w:hAnsi="Consolas" w:cs="Consolas"/>""")
            if (run.bold) append("<w:b/>")
            if (run.italic) append("<w:i/>")
            if (run.strike) append("<w:strike/>")
            if (run.link != null) append("""<w:color w:val="0563C1"/><w:u w:val="single"/>""")
        }
        val body = """<w:r><w:rPr>$style</w:rPr><w:t xml:space="preserve">${xmlEscape(run.text)}</w:t></w:r>"""
        return if (run.link == null) body else """<w:fldSimple w:instr=" HYPERLINK &quot;${xmlEscape(run.link)}&quot; ">$body</w:fldSimple>"""
    }
    fun paragraph(text: String, properties: String = "") = "<w:p><w:pPr>$properties</w:pPr>${docRuns(text).joinToString("", transform = ::run)}</w:p>"

    val body = blocks.joinToString("") { block ->
        val numbered = block is DocBlock.Item && block.number != null
        // A nested bullet does not end the numbered list around it.
        if (!numbered && !(block is DocBlock.Item && block.level > 0)) inNumberedList = false
        when (block) {
            is DocBlock.Heading -> {
                val style = if (block.level == 1 && !titled) "Title" else "Heading${block.level.coerceAtMost(4)}"
                titled = true
                paragraph(block.text, """<w:pStyle w:val="$style"/>""")
            }
            is DocBlock.Body -> paragraph(block.text, if (block.quote) """<w:pStyle w:val="Quote"/>""" else "")
            is DocBlock.Item -> {
                if (block.number != null && !inNumberedList) {
                    listStarts += block.number.dropLast(1).toIntOrNull() ?: 1
                    inNumberedList = true
                }
                val list = if (block.number == null) 1 else listStarts.size + 1
                paragraph(block.text, """<w:pStyle w:val="ListParagraph"/><w:numPr><w:ilvl w:val="${block.level}"/><w:numId w:val="$list"/></w:numPr>""")
            }
            is DocBlock.Code -> block.text.split('\n').joinToString("") { line ->
                """<w:p><w:pPr><w:pStyle w:val="Code"/></w:pPr><w:r><w:t xml:space="preserve">${xmlEscape(line)}</w:t></w:r></w:p>"""
            }
            is DocBlock.Table -> docxTable(block.rows, ::paragraph)
            DocBlock.Break -> """<w:p><w:pPr><w:pBdr><w:bottom w:val="single" w:sz="6" w:space="1" w:color="BFC5CC"/></w:pBdr></w:pPr></w:p>"""
        }
    }
    val w = """xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main""""
    fun levels(format: (Int) -> String) = (0..3).joinToString("") { """<w:lvl w:ilvl="$it"><w:start w:val="1"/>${format(it)}<w:lvlJc w:val="left"/><w:pPr><w:ind w:left="${720 + it * 360}" w:hanging="360"/></w:pPr></w:lvl>""" }
    val numbering = """<w:numbering $w>""" +
        """<w:abstractNum w:abstractNumId="0"><w:multiLevelType w:val="hybridMultilevel"/>${levels { """<w:numFmt w:val="bullet"/><w:lvlText w:val="${if (it % 2 == 0) "•" else "◦"}"/>""" }}</w:abstractNum>""" +
        """<w:abstractNum w:abstractNumId="1"><w:multiLevelType w:val="hybridMultilevel"/>${levels { """<w:numFmt w:val="${if (it % 2 == 0) "decimal" else "lowerLetter"}"/><w:lvlText w:val="%${it + 1}."/>""" }}</w:abstractNum>""" +
        """<w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>""" +
        listStarts.withIndex().joinToString("") { (index, start) -> """<w:num w:numId="${index + 2}"><w:abstractNumId w:val="1"/><w:lvlOverride w:ilvl="0"><w:startOverride w:val="$start"/></w:lvlOverride></w:num>""" } +
        "</w:numbering>"
    fun style(id: String, name: String, paragraph: String, run: String) =
        """<w:style w:type="paragraph" w:styleId="$id"><w:name w:val="$name"/><w:basedOn w:val="Normal"/>${if (id.startsWith("Heading") || id == "Title") """<w:next w:val="Normal"/>""" else ""}<w:qFormat/><w:pPr>$paragraph</w:pPr><w:rPr>$run</w:rPr></w:style>"""
    val styles = """<w:styles $w><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Calibri" w:cs="Calibri"/><w:sz w:val="22"/><w:szCs w:val="22"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="140" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>""" +
        """<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style>""" +
        style("Title", "Title", """<w:keepNext/><w:spacing w:after="240" w:line="240" w:lineRule="auto"/><w:outlineLvl w:val="0"/>""", """<w:b/><w:color w:val="14202E"/><w:sz w:val="48"/>""") +
        listOf(34, 28, 24, 22).withIndex().joinToString("") { (index, size) ->
            style("Heading${index + 1}", "heading ${index + 1}", """<w:keepNext/><w:keepLines/><w:spacing w:before="280" w:after="100"/><w:outlineLvl w:val="$index"/>""", """<w:b/><w:color w:val="0B5CAD"/><w:sz w:val="$size"/>""")
        } +
        style("ListParagraph", "List Paragraph", """<w:spacing w:after="60"/>""", "") +
        style("Quote", "Quote", """<w:pBdr><w:left w:val="single" w:sz="18" w:space="10" w:color="0B5CAD"/></w:pBdr><w:ind w:left="360"/>""", """<w:i/><w:color w:val="4A5560"/>""") +
        style("Code", "Code", """<w:shd w:val="clear" w:color="auto" w:fill="F2F4F7"/><w:spacing w:after="0" w:line="252" w:lineRule="auto"/>""", """<w:rFonts w:ascii="Consolas" w:hAnsi="Consolas" w:cs="Consolas"/><w:sz w:val="19"/>""") +
        "</w:styles>"
    writePackage(
        file,
        linkedMapOf(
            "[Content_Types].xml" to contentTypes(mapOf("word/document.xml" to "wordprocessingml.document.main", "word/styles.xml" to "wordprocessingml.styles", "word/numbering.xml" to "wordprocessingml.numbering", "word/settings.xml" to "wordprocessingml.settings")),
            "_rels/.rels" to relationships(Triple("rId1", "officeDocument", "word/document.xml")),
            "word/_rels/document.xml.rels" to relationships(Triple("rId1", "styles", "styles.xml"), Triple("rId2", "numbering", "numbering.xml"), Triple("rId3", "settings", "settings.xml")),
            "word/document.xml" to """<w:document $w><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1300" w:right="1300" w:bottom="1300" w:left="1300" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""",
            "word/styles.xml" to styles,
            "word/numbering.xml" to numbering,
            // Without this, Word opens the file in its 2007 compatibility mode.
            "word/settings.xml" to """<w:settings $w><w:compat><w:compatSetting w:name="compatibilityMode" w:uri="http://schemas.microsoft.com/office/word" w:val="15"/></w:compat></w:settings>""",
        ),
    )
}

private fun docxTable(rows: List<List<String>>, paragraph: (String, String) -> String): String {
    val columns = rows.first().size
    val borders = listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { """<w:$it w:val="single" w:sz="4" w:space="0" w:color="C9D0D8"/>""" }
    return """<w:tbl><w:tblPr><w:tblW w:w="5000" w:type="pct"/><w:tblBorders>$borders</w:tblBorders><w:tblCellMar><w:left w:w="110" w:type="dxa"/><w:right w:w="110" w:type="dxa"/></w:tblCellMar></w:tblPr><w:tblGrid>${"""<w:gridCol w:w="${9306 / columns}"/>""".repeat(columns)}</w:tblGrid>""" +
        rows.withIndex().joinToString("") { (index, row) ->
            val header = index == 0
            "<w:tr><w:trPr><w:cantSplit/>${if (header) "<w:tblHeader/>" else ""}</w:trPr>" + row.joinToString("") { cell ->
                val text = if (header) "**${plainText(cell)}**".takeIf { plainText(cell).isNotBlank() }.orEmpty() else cell
                """<w:tc><w:tcPr><w:tcW w:w="${5000 / columns}" w:type="pct"/>${if (header) """<w:shd w:val="clear" w:color="auto" w:fill="E8F1FA"/>""" else ""}</w:tcPr>${paragraph(text, """<w:spacing w:before="50" w:after="50"/>""")}</w:tc>"""
            } + "</w:tr>"
        } + """</w:tbl><w:p><w:pPr><w:spacing w:after="60"/></w:pPr></w:p>"""
}

// Excel

internal fun writeXlsx(file: File, content: String) {
    var heading = ""
    val sheets = mutableListOf<Pair<String, List<List<String>>>>()
    docBlocks(content).forEach { block ->
        if (block is DocBlock.Heading) heading = plainText(block.text)
        if (block is DocBlock.Table) {
            sheets += heading to block.rows.map { row -> row.map(::plainText) }
            heading = ""
        }
    }
    if (sheets.isEmpty()) sheets += "" to parseCsv(content)
    val names = mutableListOf<String>()
    sheets.forEachIndexed { index, (name, _) ->
        // Excel allows 31 characters, forbids these signs, and compares names without case.
        val clean = name.replace(Regex("""[\[\]:*?/\\]"""), " ").trim(' ', '\'').take(28).trim().ifEmpty { "Sheet${index + 1}" }
        names += generateSequence(1) { it + 1 }.map { if (it == 1) clean else "$clean $it" }.first { candidate -> names.none { it.equals(candidate, true) } }
    }
    val main = """xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main""""
    val parts = linkedMapOf(
        "[Content_Types].xml" to contentTypes(mapOf("xl/workbook.xml" to "spreadsheetml.sheet.main", "xl/styles.xml" to "spreadsheetml.styles") + names.indices.associate { "xl/worksheets/sheet${it + 1}.xml" to "spreadsheetml.worksheet" }),
        "_rels/.rels" to relationships(Triple("rId1", "officeDocument", "xl/workbook.xml")),
        "xl/_rels/workbook.xml.rels" to relationships(Triple("styles", "styles", "styles.xml"), *names.indices.map { Triple("rId${it + 1}", "worksheet", "worksheets/sheet${it + 1}.xml") }.toTypedArray()),
        "xl/workbook.xml" to """<workbook $main xmlns:r="$RELS"><sheets>${names.withIndex().joinToString("") { (index, name) -> """<sheet name="${xmlEscape(name)}" sheetId="${index + 1}" r:id="rId${index + 1}"/>""" }}</sheets><calcPr calcId="191029" fullCalcOnLoad="1"/></workbook>""",
        "xl/styles.xml" to """<styleSheet $main><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFE8F1FA"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/></cellXfs></styleSheet>""",
    )
    sheets.forEachIndexed { index, (_, rows) ->
        val columns = rows.maxOf { it.size }.coerceAtLeast(1)
        val widths = (0 until columns).joinToString("") { column ->
            val width = rows.maxOf { row -> row.getOrElse(column) { "" }.takeUnless { it.startsWith("=") }?.length ?: 0 }.coerceIn(8, 60) + 3
            """<col min="${column + 1}" max="${column + 1}" width="$width" customWidth="1"/>"""
        }
        val data = rows.withIndex().joinToString("") { (row, cells) ->
            """<row r="${row + 1}">""" + cells.withIndex().joinToString("") { (column, value) -> cellXml("${columnName(column)}${row + 1}", value, if (row == 0) " s=\"1\"" else "") } + "</row>"
        }
        parts["xl/worksheets/sheet${index + 1}.xml"] = """<worksheet $main><sheetViews><sheetView workbookViewId="0"${if (index == 0) " tabSelected=\"1\"" else ""}><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>$widths</cols><sheetData>$data</sheetData></worksheet>"""
    }
    writePackage(file, parts)
}

/** Only plain numbers become numbers, so phone numbers and codes keep their leading zeros. */
private val plainNumber = Regex("""-?(0|[1-9]\d{0,14})(\.\d+)?""")

internal fun cellXml(reference: String, value: String, attributes: String): String = when {
    value.isEmpty() -> """<c r="$reference"$attributes/>"""
    value.length > 1 && value.startsWith("=") -> """<c r="$reference"$attributes><f>${xmlEscape(value.drop(1))}</f></c>"""
    value.matches(plainNumber) -> """<c r="$reference"$attributes><v>$value</v></c>"""
    else -> """<c r="$reference"$attributes t="inlineStr"><is><t xml:space="preserve">${xmlEscape(value.take(32_767))}</t></is></c>"""
}

internal fun columnName(index: Int): String = if (index < 26) "${'A' + index}" else columnName(index / 26 - 1) + ('A' + index % 26)

internal fun parseCsv(content: String): List<List<String>> {
    val rows = mutableListOf(mutableListOf<String>())
    val cell = StringBuilder()
    var quoted = false
    var index = 0
    val text = content.trim('\n', '\r', '\uFEFF').replace("\r\n", "\n")
    while (index < text.length) {
        val char = text[index]
        when {
            quoted && char == '"' && text.getOrNull(index + 1) == '"' -> { cell.append('"'); index++ }
            char == '"' && (quoted || cell.isBlank()) -> { quoted = !quoted; if (quoted) cell.setLength(0) }
            quoted -> cell.append(char)
            char == ',' -> { rows.last() += cell.toString().trim(); cell.setLength(0) }
            char == '\n' -> { rows.last() += cell.toString().trim(); cell.setLength(0); rows += mutableListOf<String>() }
            else -> cell.append(char)
        }
        index++
    }
    rows.last() += cell.toString().trim()
    return rows
}

// PowerPoint

private const val SLIDE_WIDTH = 12_192_000
private const val SLIDE_HEIGHT = 6_858_000
private const val POINT = 12_700
private const val SLIDE_LEFT = 700_000
private const val BODY_WIDTH = SLIDE_WIDTH - 2 * SLIDE_LEFT
private const val BODY_TOP = 1_550_000
private const val BODY_HEIGHT = 4_750_000
private const val ROW_HEIGHT = 400_000

private class Slide(val title: String, val cover: Boolean) { val blocks = mutableListOf<DocBlock>() }

/** A `#` or `##` heading, or a `---`, starts a slide. What does not fit goes on to another slide with the same title. */
private fun slides(markdown: String): List<Slide> {
    val slides = mutableListOf<Slide>()
    var open = false
    docBlocks(markdown).forEach { block ->
        when {
            block is DocBlock.Break -> open = false
            block is DocBlock.Heading && (block.level <= 2 || !open) -> { slides += Slide(plainText(block.text), block.level == 1); open = true }
            else -> {
                if (!open) { slides += Slide("", false); open = true }
                slides.last().blocks += block
            }
        }
    }
    return slides.ifEmpty { listOf(Slide("Presentation", true)) }
}

internal fun writePptx(file: File, markdown: String) {
    val pages = mutableListOf<Pair<Int, String>>() // layout number and shapes
    slides(markdown).forEach { slide ->
        val lines = slide.blocks.filterNot { it is DocBlock.Table }
        if (slide.cover && slide.blocks.size == lines.size && lines.size <= 2 && lines.all { it is DocBlock.Body }) {
            val subtitle = lines.joinToString("") { slideParagraph(it, null) }
            pages += 1 to placeholder(2, "ctrTitle", slideTitle(slide.title)) + if (subtitle.isEmpty()) "" else placeholder(3, "subTitle", subtitle, index = 1)
            return@forEach
        }
        var shapes = StringBuilder()
        var used = 0
        var id = 3
        fun finish() {
            pages += 2 to (if (slide.title.isBlank()) "" else placeholder(2, "title", slideTitle(slide.title))) + shapes
            shapes = StringBuilder(); used = 0; id = 3
        }
        var index = 0
        while (index < slide.blocks.size) {
            val block = slide.blocks[index]
            if (block is DocBlock.Table) {
                var rows = block.rows.drop(1)
                do {
                    if (used > 0 && BODY_HEIGHT - used < ROW_HEIGHT * (2 + rows.size.coerceAtMost(3))) finish()
                    val fitting = ((BODY_HEIGHT - used) / ROW_HEIGHT - 1).coerceAtLeast(1)
                    val shown = listOf(block.rows.first()) + rows.take(fitting)
                    shapes.append(slideTable(id++, shown, BODY_TOP + used))
                    used += shown.size * ROW_HEIGHT + 200_000
                    rows = rows.drop(fitting)
                } while (rows.isNotEmpty())
                index++
            } else {
                val text = slide.blocks.drop(index).takeWhile { it !is DocBlock.Table }.flatMap { if (it is DocBlock.Code) it.text.split('\n').map(DocBlock::Code) else listOf(it) }
                index += slide.blocks.drop(index).takeWhile { it !is DocBlock.Table }.size
                var rest = text
                while (rest.isNotEmpty()) {
                    val room = BODY_HEIGHT - used
                    val size = listOf(24, 20, 18).firstOrNull { size -> rest.sumOf { slideHeight(it, size) } <= room } ?: 16
                    var height = 0
                    val shown = rest.takeWhile { height += slideHeight(it, size); height <= room }.ifEmpty { if (used == 0) rest.take(1) else emptyList() }
                    if (shown.isNotEmpty()) {
                        val shownHeight = shown.sumOf { slideHeight(it, size) }.coerceAtMost(room)
                        shapes.append(placeholder(id++, null, shown.joinToString("") { slideParagraph(it, size) }, index = 1, top = BODY_TOP + used, height = shownHeight))
                        used += shownHeight + 100_000
                    }
                    rest = rest.drop(shown.size)
                    if (rest.isNotEmpty()) finish()
                }
            }
        }
        if (shapes.isNotEmpty() || slide.blocks.isEmpty()) finish()
    }
    writePackage(file, pptxParts(pages))
}

// shortcut: text width is estimated at half the font size per letter, measure it if slides start to overflow.
private fun slideHeight(block: DocBlock, size: Int): Int {
    val length = when (block) {
        is DocBlock.Item -> plainText(block.text).length + 3 + block.level * 4
        is DocBlock.Body -> plainText(block.text).length
        is DocBlock.Heading -> plainText(block.text).length
        is DocBlock.Code -> block.text.length
        else -> 0
    }
    val lines = ceil(length * size * 0.5 * POINT / BODY_WIDTH).toInt().coerceAtLeast(1)
    return (lines * size * 1.2 + size * 0.45).toInt() * POINT
}

private fun slideTitle(text: String) = """<a:p><a:r><a:rPr lang="en-US"/><a:t>${xmlEscape(text)}</a:t></a:r></a:p>"""

private fun slideRuns(text: String, size: Int?, bold: Boolean = false) = docRuns(text).joinToString("") { run ->
    val label = if (run.link != null && run.link != run.text) "${run.text} (${run.link})" else run.text
    val attributes = (size?.let { " sz=\"${it * 100}\"" }.orEmpty()) + (if (run.bold || bold) " b=\"1\"" else "") + (if (run.italic) " i=\"1\"" else "") + (if (run.strike) " strike=\"sngStrike\"" else "")
    """<a:r><a:rPr lang="en-US"$attributes>${if (run.code) """<a:latin typeface="Consolas"/>""" else ""}</a:rPr><a:t>${xmlEscape(label)}</a:t></a:r>"""
}

private fun slideParagraph(block: DocBlock, size: Int?): String = when (block) {
    is DocBlock.Item -> {
        val indent = 342_900 + block.level * 400_000
        val marker = if (block.number == null) """<a:buFont typeface="Arial"/><a:buChar char="•"/>""" else """<a:buFont typeface="+mj-lt"/><a:buAutoNum type="arabicPeriod" startAt="${(block.number.dropLast(1).toIntOrNull() ?: 1).coerceIn(1, 32_767)}"/>"""
        """<a:p><a:pPr marL="$indent" indent="-342900" lvl="${block.level}">$marker</a:pPr>${slideRuns(block.text, size)}</a:p>"""
    }
    is DocBlock.Heading -> """<a:p><a:pPr marL="0" indent="0"><a:buNone/></a:pPr>${slideRuns(block.text, size, bold = true)}</a:p>"""
    is DocBlock.Body -> """<a:p><a:pPr marL="0" indent="0"><a:buNone/></a:pPr>${slideRuns(if (block.quote) "*${plainText(block.text)}*" else block.text, size)}</a:p>"""
    is DocBlock.Code -> """<a:p><a:pPr marL="0" indent="0"><a:buNone/></a:pPr><a:r><a:rPr lang="en-US"${size?.let { " sz=\"${it * 100}\"" }.orEmpty()}><a:latin typeface="Consolas"/></a:rPr><a:t>${xmlEscape(block.text)}</a:t></a:r></a:p>"""
    else -> ""
}

private fun placeholder(id: Int, type: String?, paragraphs: String, index: Int? = null, top: Int? = null, height: Int = 0): String {
    val position = if (top == null) "" else frame("a:xfrm", SLIDE_LEFT, top, BODY_WIDTH, height)
    return """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="${if (type == null) "Content" else "Title"} $id"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr><p:ph${type?.let { " type=\"$it\"" }.orEmpty()}${index?.let { " idx=\"$it\"" }.orEmpty()}/></p:nvPr></p:nvSpPr><p:spPr>$position</p:spPr><p:txBody><a:bodyPr/><a:lstStyle/>$paragraphs</p:txBody></p:sp>"""
}

private fun frame(tag: String, x: Int, y: Int, width: Int, height: Int) = """<$tag><a:off x="$x" y="$y"/><a:ext cx="$width" cy="$height"/></$tag>"""

private fun slideTable(id: Int, rows: List<List<String>>, top: Int): String {
    val columns = rows.first().size
    val size = if (columns > 5) 12 else 16
    val line = listOf("lnL", "lnR", "lnT", "lnB").joinToString("") { """<a:$it w="6350"><a:solidFill><a:srgbClr val="C9D0D8"/></a:solidFill></a:$it>""" }
    return """<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="$id" name="Table $id"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr>${frame("p:xfrm", SLIDE_LEFT, top, BODY_WIDTH, rows.size * ROW_HEIGHT)}<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table"><a:tbl><a:tblPr firstRow="1"/><a:tblGrid>${"""<a:gridCol w="${BODY_WIDTH / columns}"/>""".repeat(columns)}</a:tblGrid>""" +
        rows.withIndex().joinToString("") { (index, row) ->
            """<a:tr h="$ROW_HEIGHT">""" + row.joinToString("") { cell ->
                """<a:tc><a:txBody><a:bodyPr/><a:lstStyle/><a:p>${slideRuns(cell, size, bold = index == 0)}</a:p></a:txBody><a:tcPr anchor="ctr">$line${if (index == 0) """<a:solidFill><a:srgbClr val="E8F1FA"/></a:solidFill>""" else "<a:noFill/>"}</a:tcPr></a:tc>"""
            } + "</a:tr>"
        } + "</a:tbl></a:graphicData></a:graphic></p:graphicFrame>"
}

private fun pptxParts(pages: List<Pair<Int, String>>): Map<String, String> {
    val spaces = """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="$RELS" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main""""
    fun tree(shapes: String) = """<p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>$shapes</p:spTree>"""
    fun box(id: Int, type: String, index: Int?, y: Int, height: Int, anchor: String, style: String) =
        """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="$type $id"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr><p:ph type="$type"${index?.let { " idx=\"$it\"" }.orEmpty()}/></p:nvPr></p:nvSpPr><p:spPr>${frame("a:xfrm", SLIDE_LEFT, y, BODY_WIDTH, height)}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr><p:txBody><a:bodyPr lIns="0" rIns="0" anchor="$anchor"><a:normAutofit/></a:bodyPr><a:lstStyle>$style</a:lstStyle><a:p><a:endParaRPr lang="en-US"/></a:p></p:txBody></p:sp>"""
    fun bar(y: Int, width: Int) =
        """<p:sp><p:nvSpPr><p:cNvPr id="9" name="Accent"/><p:cNvSpPr/><p:nvPr userDrawn="1"/></p:nvSpPr><p:spPr>${frame("a:xfrm", SLIDE_LEFT, y, width, 45_720)}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:solidFill><a:schemeClr val="accent1"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:endParaRPr lang="en-US"/></a:p></p:txBody></p:sp>"""
    fun plain(color: String, size: Int, bold: Boolean) = """<a:lvl1pPr marL="0" indent="0" algn="l"><a:buNone/><a:defRPr sz="${size * 100}"${if (bold) " b=\"1\"" else ""}><a:solidFill><a:schemeClr val="$color"/></a:solidFill></a:defRPr></a:lvl1pPr>"""
    fun background(color: String) = """<p:bg><p:bgPr><a:solidFill><a:schemeClr val="$color"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>"""
    fun layout(name: String, type: String, background: String, shapes: String) = """<p:sldLayout $spaces type="$type" preserve="1"><p:cSld name="$name">$background${tree(shapes)}</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"""
    val title = box(2, "title", null, 420_000, 900_000, "b", plain("tx1", 32, true))
    val content = box(3, "body", 1, BODY_TOP, BODY_HEIGHT, "t", "")
    val bodyLevels = (1..5).joinToString("") { """<a:lvl${it}pPr marL="${342_900 * it}" indent="-342900"><a:spcBef><a:spcPts val="700"/></a:spcBef><a:buFont typeface="Arial"/><a:buChar char="•"/><a:defRPr sz="2000"><a:solidFill><a:schemeClr val="tx1"/></a:solidFill><a:latin typeface="+mn-lt"/></a:defRPr></a:lvl${it}pPr>""" }
    val colors = listOf("dk1" to "14202E", "lt1" to "FFFFFF", "dk2" to "10233A", "lt2" to "F2F4F7", "accent1" to "1D9BF0", "accent2" to "0B5CAD", "accent3" to "2BB3A3", "accent4" to "F2A33A", "accent5" to "E4576B", "accent6" to "7A5AF0", "hlink" to "0563C1", "folHlink" to "7A5AF0")
        .joinToString("") { (name, value) -> """<a:$name><a:srgbClr val="$value"/></a:$name>""" }
    val fill = """<a:solidFill><a:schemeClr val="phClr"/></a:solidFill>"""
    val font = """<a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/>"""
    val numbers = pages.indices.map { it + 1 }
    val parts = linkedMapOf(
        "[Content_Types].xml" to contentTypes(
            mapOf(
                "ppt/presentation.xml" to "presentationml.presentation.main", "ppt/slideMasters/slideMaster1.xml" to "presentationml.slideMaster",
                "ppt/slideLayouts/slideLayout1.xml" to "presentationml.slideLayout", "ppt/slideLayouts/slideLayout2.xml" to "presentationml.slideLayout",
                "ppt/theme/theme1.xml" to "theme",
            ) + numbers.associate { "ppt/slides/slide$it.xml" to "presentationml.slide" },
        ),
        "_rels/.rels" to relationships(Triple("rId1", "officeDocument", "ppt/presentation.xml")),
        "ppt/_rels/presentation.xml.rels" to relationships(Triple("rId1", "slideMaster", "slideMasters/slideMaster1.xml"), *numbers.map { Triple("rId${it + 1}", "slide", "slides/slide$it.xml") }.toTypedArray()),
        "ppt/presentation.xml" to """<p:presentation $spaces><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>${numbers.joinToString("") { """<p:sldId id="${255 + it}" r:id="rId${it + 1}"/>""" }}</p:sldIdLst><p:sldSz cx="$SLIDE_WIDTH" cy="$SLIDE_HEIGHT"/><p:notesSz cx="$SLIDE_HEIGHT" cy="$SLIDE_WIDTH"/></p:presentation>""",
        "ppt/slideMasters/_rels/slideMaster1.xml.rels" to relationships(Triple("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"), Triple("rId2", "slideLayout", "../slideLayouts/slideLayout2.xml"), Triple("rId3", "theme", "../theme/theme1.xml")),
        "ppt/slideMasters/slideMaster1.xml" to """<p:sldMaster $spaces><p:cSld>${background("bg1")}${tree(title + content)}</p:cSld><p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/><p:sldLayoutId id="2147483650" r:id="rId2"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle><a:lvl1pPr algn="l"><a:buNone/><a:defRPr sz="3200" b="1"><a:solidFill><a:schemeClr val="tx1"/></a:solidFill><a:latin typeface="+mj-lt"/></a:defRPr></a:lvl1pPr></p:titleStyle><p:bodyStyle>$bodyLevels</p:bodyStyle><p:otherStyle/></p:txStyles></p:sldMaster>""",
        "ppt/slideLayouts/slideLayout1.xml" to layout("Title slide", "title", background("tx2"), box(2, "ctrTitle", null, 1_900_000, 1_700_000, "b", plain("bg1", 48, true)) + box(3, "subTitle", 1, 3_950_000, 1_300_000, "t", plain("bg2", 22, false)) + bar(3_730_000, 1_100_000)),
        "ppt/slideLayouts/slideLayout2.xml" to layout("Title and content", "obj", "", title + box(3, "body", 1, BODY_TOP, BODY_HEIGHT, "t", "").replace(""" type="body"""", "") + bar(1_360_000, 700_000)),
        "ppt/theme/theme1.xml" to """<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Natter"><a:themeElements><a:clrScheme name="Natter">$colors</a:clrScheme><a:fontScheme name="Natter"><a:majorFont>$font</a:majorFont><a:minorFont>$font</a:minorFont></a:fontScheme><a:fmtScheme name="Natter"><a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${listOf(6350, 12700, 19050).joinToString("") { """<a:ln w="$it">$fill</a:ln>""" }}</a:lnStyleLst><a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>""",
    )
    (1..2).forEach { parts["ppt/slideLayouts/_rels/slideLayout$it.xml.rels"] = relationships(Triple("rId1", "slideMaster", "../slideMasters/slideMaster1.xml")) }
    pages.forEachIndexed { index, (layout, shapes) ->
        parts["ppt/slides/slide${index + 1}.xml"] = """<p:sld $spaces><p:cSld>${tree(shapes)}</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"""
        parts["ppt/slides/_rels/slide${index + 1}.xml.rels"] = relationships(Triple("rId1", "slideLayout", "../slideLayouts/slideLayout$layout.xml"))
    }
    return parts
}
