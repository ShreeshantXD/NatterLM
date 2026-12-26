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
    data class Chart(val chart: DocChart) : DocBlock
    data class Image(val alt: String, val name: String) : DocBlock
    data object Break : DocBlock
}

private val imagePattern = Regex("""^\s*!\[([^\]]*)]\((.+?)\)\s*$""")

/** A picture placed in a file, with its size in pixels. */
internal class DocPicture(val bytes: ByteArray, val width: Int, val height: Int) {
    val extension get() = if (bytes[0] == 0x89.toByte()) "png" else "jpeg"
}

/** Finds a picture by the name the model wrote. */
internal fun interface DocPictures { fun find(name: String): ByteArray? }

internal fun DocPictures.load(name: String): DocPicture? = find(name)?.let { bytes -> imageSize(bytes)?.takeIf { it.first > 0 && it.second > 0 }?.let { DocPicture(bytes, it.first, it.second) } }

internal data class DocRun(val text: String, val bold: Boolean = false, val italic: Boolean = false, val strike: Boolean = false, val code: Boolean = false, val link: String? = null)

internal fun docBlocks(markdown: String): List<DocBlock> = parseMarkdownParts(markdown.replace("\r\n", "\n").replace(themeLine, "")).mapNotNull { part ->
    when (part) {
        is MarkdownPart.Code -> (if (part.language.lowercase().startsWith("chart")) parseChart(part.value)?.let(DocBlock::Chart) else null) ?: DocBlock.Code(part.value)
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
                imagePattern.matches(line) -> imagePattern.matchEntire(line)!!.destructured.let { (alt, name) -> DocBlock.Image(alt, name.trim()) }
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

/** Text parts are XML; pictures and the sheets behind charts are bytes. */
private fun writePackage(file: File, parts: Map<String, Any>) = ZipOutputStream(file.outputStream().buffered()).use { zip ->
    parts.forEach { (name, body) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(body as? ByteArray ?: (XML + body).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }
}

private fun contentTypes(overrides: Map<String, String>) =
    """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Default Extension="jpeg" ContentType="image/jpeg"/><Default Extension="xlsx" ContentType="$OFFICE_TYPE.spreadsheetml.sheet"/>""" +
        overrides.entries.joinToString("") { """<Override PartName="/${it.key}" ContentType="$OFFICE_TYPE.${it.value}+xml"/>""" } + "</Types>"

/** Each entry is an id, a relationship type and a target. */
private fun relationships(vararg entries: Triple<String, String, String>) =
    """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        entries.joinToString("") { (id, type, target) -> """<Relationship Id="$id" Type="$RELS/$type" Target="$target"/>""" } + "</Relationships>"

// Word

private const val DRAWING = "http://schemas.openxmlformats.org/drawingml/2006"

internal fun writeDocx(file: File, markdown: String, pictures: DocPictures = DocPictures { null }) {
    val blocks = docBlocks(markdown)
    val theme = docTheme(markdown)
    val extras = linkedMapOf<String, Any>()
    val links = mutableListOf(Triple("rId1", "styles", "styles.xml"), Triple("rId2", "numbering", "numbering.xml"), Triple("rId3", "settings", "settings.xml"), Triple("rId4", "footer", "footer1.xml"))
    val overrides = linkedMapOf("word/document.xml" to "wordprocessingml.document.main", "word/styles.xml" to "wordprocessingml.styles", "word/numbering.xml" to "wordprocessingml.numbering", "word/settings.xml" to "wordprocessingml.settings", "word/footer1.xml" to "wordprocessingml.footer")
    fun drawing(name: String, width: Int, height: Int, kind: String, graphic: String): String {
        val id = links.size
        return """<w:p><w:pPr><w:keepNext/><w:spacing w:before="120" w:after="60"/><w:jc w:val="center"/></w:pPr><w:r><w:drawing><wp:inline xmlns:wp="$DRAWING/wordprocessingDrawing" distT="0" distB="0" distL="0" distR="0"><wp:extent cx="$width" cy="$height"/><wp:docPr id="$id" name="$kind $id" descr="${xmlEscape(name)}"/><a:graphic xmlns:a="$DRAWING/main"><a:graphicData uri="$DRAWING/$kind">$graphic</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"""
    }
    fun caption(text: String) = if (text.isBlank()) "" else """<w:p><w:pPr><w:pStyle w:val="Caption"/></w:pPr><w:r><w:t xml:space="preserve">${xmlEscape(text)}</w:t></w:r></w:p>"""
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
            is DocBlock.Table -> docxTable(block.rows, theme, ::paragraph)
            is DocBlock.Chart -> {
                val id = "rId${links.size + 1}"
                val number = addChart("word", block.chart, theme, extras, overrides)
                links += Triple(id, "chart", "charts/chart$number.xml")
                drawing(block.chart.title, 5_900_000, 3_100_000, "chart", """<c:chart xmlns:c="$DRAWING/chart" xmlns:r="$RELS" r:id="$id"/>""")
            }
            is DocBlock.Image -> pictures.load(block.name)?.let { picture ->
                val id = "rId${links.size + 1}"
                extras["word/media/image${links.size}.${picture.extension}"] = picture.bytes
                links += Triple(id, "image", "media/image${links.size}.${picture.extension}")
                val (width, height) = fit(picture, 5_900_000, 5_000_000)
                drawing(block.alt, width, height, "picture", """<pic:pic xmlns:pic="$DRAWING/picture"><pic:nvPicPr><pic:cNvPr id="0" name="Picture"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip xmlns:r="$RELS" r:embed="$id"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr>${frame("a:xfrm", 0, 0, width, height)}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>""") + caption(block.alt)
            } ?: caption(block.alt)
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
        style("Title", "Title", """<w:keepNext/><w:pBdr><w:bottom w:val="single" w:sz="18" w:space="8" w:color="${theme.accent}"/></w:pBdr><w:spacing w:after="280" w:line="240" w:lineRule="auto"/><w:outlineLvl w:val="0"/>""", """<w:b/><w:color w:val="${theme.dark}"/><w:sz w:val="52"/>""") +
        listOf(34, 28, 24, 22).withIndex().joinToString("") { (index, size) ->
            style("Heading${index + 1}", "heading ${index + 1}", """<w:keepNext/><w:keepLines/><w:spacing w:before="280" w:after="100"/><w:outlineLvl w:val="$index"/>""", """<w:b/><w:color w:val="${theme.strong}"/><w:sz w:val="$size"/>""")
        } +
        style("ListParagraph", "List Paragraph", """<w:spacing w:after="60"/>""", "") +
        style("Quote", "Quote", """<w:pBdr><w:left w:val="single" w:sz="18" w:space="10" w:color="${theme.accent}"/></w:pBdr><w:ind w:left="360"/>""", """<w:i/><w:color w:val="4A5560"/>""") +
        style("Code", "Code", """<w:shd w:val="clear" w:color="auto" w:fill="F2F4F7"/><w:spacing w:after="0" w:line="252" w:lineRule="auto"/>""", """<w:rFonts w:ascii="Consolas" w:hAnsi="Consolas" w:cs="Consolas"/><w:sz w:val="19"/>""") +
        style("Caption", "caption", """<w:spacing w:after="200"/><w:jc w:val="center"/>""", """<w:i/><w:color w:val="5A6672"/><w:sz w:val="19"/>""") +
        "</w:styles>"
    writePackage(
        file,
        linkedMapOf(
            "[Content_Types].xml" to contentTypes(overrides),
            "_rels/.rels" to relationships(Triple("rId1", "officeDocument", "word/document.xml")),
            "word/_rels/document.xml.rels" to relationships(*links.toTypedArray()),
            "word/document.xml" to """<w:document $w><w:body>$body<w:sectPr><w:footerReference xmlns:r="$RELS" w:type="default" r:id="rId4"/><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1300" w:right="1300" w:bottom="1300" w:left="1300" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""",
            "word/styles.xml" to styles,
            "word/numbering.xml" to numbering,
            // Without this, Word opens the file in its 2007 compatibility mode.
            "word/settings.xml" to """<w:settings $w><w:compat><w:compatSetting w:name="compatibilityMode" w:uri="http://schemas.microsoft.com/office/word" w:val="15"/></w:compat></w:settings>""",
            "word/footer1.xml" to """<w:ftr $w><w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:fldSimple w:instr=" PAGE "><w:r><w:rPr><w:color w:val="7A8490"/><w:sz w:val="18"/></w:rPr><w:t>1</w:t></w:r></w:fldSimple></w:p></w:ftr>""",
        ) + extras,
    )
}

private fun docxTable(rows: List<List<String>>, theme: DocTheme, paragraph: (String, String) -> String): String {
    val columns = rows.first().size
    val borders = listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { """<w:$it w:val="single" w:sz="4" w:space="0" w:color="C9D0D8"/>""" }
    return """<w:tbl><w:tblPr><w:tblW w:w="5000" w:type="pct"/><w:tblBorders>$borders</w:tblBorders><w:tblCellMar><w:left w:w="110" w:type="dxa"/><w:right w:w="110" w:type="dxa"/></w:tblCellMar></w:tblPr><w:tblGrid>${"""<w:gridCol w:w="${9306 / columns}"/>""".repeat(columns)}</w:tblGrid>""" +
        rows.withIndex().joinToString("") { (index, row) ->
            val header = index == 0
            "<w:tr><w:trPr><w:cantSplit/>${if (header) "<w:tblHeader/>" else ""}</w:trPr>" + row.joinToString("") { cell ->
                """<w:tc><w:tcPr><w:tcW w:w="${5000 / columns}" w:type="pct"/>${if (header || index % 2 == 0) """<w:shd w:val="clear" w:color="auto" w:fill="${if (header) theme.strong else theme.soft}"/>""" else ""}</w:tcPr>${if (header) """<w:p><w:pPr><w:spacing w:before="70" w:after="70"/></w:pPr><w:r><w:rPr><w:b/><w:color w:val="FFFFFF"/></w:rPr><w:t xml:space="preserve">${xmlEscape(plainText(cell))}</w:t></w:r></w:p>""" else paragraph(cell, """<w:spacing w:before="50" w:after="50"/>""")}</w:tc>"""
            } + "</w:tr>"
        } + """</w:tbl><w:p><w:pPr><w:spacing w:after="60"/></w:pPr></w:p>"""
}

// Excel

private class Sheet(val name: String, val rows: List<List<String>>, val charts: MutableList<DocChart> = mutableListOf())

/** The number formats a cell can take, by the way its text is written. */
private val numberFormats = listOf("General", "#,##0", "#,##0.00", "0%", "0.0%", "yyyy\\-mm\\-dd") + listOf("$", "€", "£", "₹").flatMap { listOf("\"$it\"#,##0", "\"$it\"#,##0.00") }
private val writtenNumber = Regex("""(-?)([$€£₹]?)\s?(\d{1,3}(?:,\d{2,3})+|\d{1,15})(\.\d+)?(%?)""")
private val writtenDate = Regex("""(\d{4})-(\d{2})-(\d{2})""")

/** "$1,200" becomes 1200 shown as money, so formulas can add it up. Null for text and plain numbers. */
internal fun excelNumber(value: String): Pair<String, Int>? {
    writtenDate.matchEntire(value)?.let { match ->
        val day = runCatching { java.time.LocalDate.of(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3].toInt()) }.getOrNull() ?: return null
        return (day.toEpochDay() + 25_569).toString() to 5
    }
    val (sign, money, whole, decimals, percent) = writtenNumber.matchEntire(value)?.destructured ?: return null
    if (money.isEmpty() && percent.isEmpty() && ',' !in whole) return null
    val number = sign + whole.replace(",", "") + decimals
    return when {
        percent.isNotEmpty() -> java.math.BigDecimal(number).movePointLeft(2).toPlainString() to if (decimals.isEmpty()) 3 else 4
        money.isNotEmpty() -> number to 6 + "$€£₹".indexOf(money) * 2 + if (decimals.isEmpty()) 0 else 1
        else -> number to if (decimals.isEmpty()) 1 else 2
    }
}

internal fun writeXlsx(file: File, content: String) {
    var heading = ""
    val theme = docTheme(content)
    val sheets = mutableListOf<Sheet>()
    docBlocks(content).forEach { block ->
        if (block is DocBlock.Heading) heading = plainText(block.text)
        if (block is DocBlock.Chart) sheets.lastOrNull()?.charts?.add(block.chart)
        if (block is DocBlock.Table) {
            sheets += Sheet(heading, block.rows.map { row -> row.map(::plainText) })
            heading = ""
        }
    }
    if (sheets.isEmpty()) sheets += Sheet("", parseCsv(content))
    val names = mutableListOf<String>()
    sheets.forEachIndexed { index, sheet ->
        // Excel allows 31 characters, forbids these signs, and compares names without case.
        val clean = sheet.name.replace(Regex("""[\[\]:*?/\\]"""), " ").trim(' ', '\'').take(28).trim().ifEmpty { "Sheet${index + 1}" }
        names += generateSequence(1) { it + 1 }.map { if (it == 1) clean else "$clean $it" }.first { candidate -> names.none { it.equals(candidate, true) } }
    }
    val main = """xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main""""
    val overrides = (mapOf("xl/workbook.xml" to "spreadsheetml.sheet.main", "xl/styles.xml" to "spreadsheetml.styles") + names.indices.associate { "xl/worksheets/sheet${it + 1}.xml" to "spreadsheetml.worksheet" }).toMutableMap()
    // Style 0 is plain and 1 the header; then plain, striped and total rows, each in every number format.
    val rowStyles = numberFormats.indices.joinToString("") { """<numFmt numFmtId="${164 + it}" formatCode="${xmlEscape(numberFormats[it])}"/>""" }
    val cells = listOf(0 to 0, 0 to 3, 2 to 0).joinToString("") { (font, fill) ->
        numberFormats.indices.joinToString("") { """<xf numFmtId="${164 + it}" fontId="$font" fillId="$fill" borderId="${if (font == 2) 1 else 0}" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1"/>""" }
    }
    val parts = linkedMapOf<String, Any>(
        "_rels/.rels" to relationships(Triple("rId1", "officeDocument", "xl/workbook.xml")),
        "xl/_rels/workbook.xml.rels" to relationships(Triple("styles", "styles", "styles.xml"), *names.indices.map { Triple("rId${it + 1}", "worksheet", "worksheets/sheet${it + 1}.xml") }.toTypedArray()),
        "xl/workbook.xml" to """<workbook $main xmlns:r="$RELS"><sheets>${names.withIndex().joinToString("") { (index, name) -> """<sheet name="${xmlEscape(name)}" sheetId="${index + 1}" r:id="rId${index + 1}"/>""" }}</sheets><calcPr calcId="191029" fullCalcOnLoad="1"/></workbook>""",
        "xl/styles.xml" to """<styleSheet $main><numFmts count="${numberFormats.size}">$rowStyles</numFmts><fonts count="3"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="4"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF${theme.strong}"/></patternFill></fill><fill><patternFill patternType="solid"><fgColor rgb="FF${theme.soft}"/></patternFill></fill></fills><borders count="2"><border><left/><right/><top/><bottom/><diagonal/></border><border><left/><right/><top style="thin"><color rgb="FF${theme.strong}"/></top><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="${2 + 3 * numberFormats.size}"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center"/></xf>$cells</cellXfs></styleSheet>""",
    )
    sheets.forEachIndexed { index, sheet ->
        val rows = sheet.rows
        val columns = rows.maxOf { it.size }.coerceAtLeast(1)
        val widths = (0 until columns).joinToString("") { column ->
            val width = rows.maxOf { row -> row.getOrElse(column) { "" }.takeUnless { it.startsWith("=") }?.length ?: 0 }.coerceIn(8, 60) + 3
            """<col min="${column + 1}" max="${column + 1}" width="$width" customWidth="1"/>"""
        }
        // A formula shows its result the way the numbers above it are written.
        val formats = (0 until columns).map { column -> rows.drop(1).mapNotNull { row -> excelNumber(row.getOrElse(column) { "" })?.second }.maxOrNull() ?: 0 }
        val data = rows.withIndex().joinToString("") { (row, values) ->
            val total = row == rows.lastIndex && row > 1 && values.first().trim().lowercase().let { it.startsWith("total") || it.startsWith("sum") || it.startsWith("grand total") }
            val height = if (row == 0) " ht=\"22\" customHeight=\"1\"" else ""
            """<row r="${row + 1}"$height>""" + values.withIndex().joinToString("") { (column, value) ->
                val number = excelNumber(value.trim())
                val format = number?.second ?: if (value.startsWith("=")) formats[column] else 0
                val style = if (row == 0) 1 else 2 + (if (total) 2 else (row + 1) % 2) * numberFormats.size + format
                cellXml("${columnName(column)}${row + 1}", if (row == 0) value else number?.first ?: value, " s=\"$style\"")
            } + "</row>"
        }
        val filter = if (rows.size > 3 && rows.first().size == columns) """<autoFilter ref="A1:${columnName(columns - 1)}${rows.size}"/>""" else ""
        val drawing = if (sheet.charts.isEmpty()) "" else """<drawing xmlns:r="$RELS" r:id="rId1"/>"""
        parts["xl/worksheets/sheet${index + 1}.xml"] = """<worksheet $main><sheetViews><sheetView workbookViewId="0"${if (index == 0) " tabSelected=\"1\"" else ""}><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>$widths</cols><sheetData>$data</sheetData>$filter$drawing</worksheet>"""
        if (sheet.charts.isNotEmpty()) {
            parts["xl/worksheets/_rels/sheet${index + 1}.xml.rels"] = relationships(Triple("rId1", "drawing", "../drawings/drawing${index + 1}.xml"))
            overrides["xl/drawings/drawing${index + 1}.xml"] = "drawing"
            val numbers = sheet.charts.map { addChart("xl", it, theme, parts, overrides) }
            parts["xl/drawings/_rels/drawing${index + 1}.xml.rels"] = relationships(*numbers.withIndex().map { (place, number) -> Triple("rId${place + 1}", "chart", "../charts/chart$number.xml") }.toTypedArray())
            parts["xl/drawings/drawing${index + 1}.xml"] = """<xdr:wsDr xmlns:xdr="$DRAWING/spreadsheetDrawing" xmlns:a="$DRAWING/main">""" + numbers.indices.joinToString("") { place ->
                """<xdr:oneCellAnchor><xdr:from><xdr:col>${columns + 1}</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>${1 + place * 18}</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:ext cx="5400000" cy="3100000"/><xdr:graphicFrame macro=""><xdr:nvGraphicFramePr><xdr:cNvPr id="${place + 2}" name="Chart ${place + 1}"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr>${frame("xdr:xfrm", 0, 0, 0, 0)}<a:graphic><a:graphicData uri="$DRAWING/chart"><c:chart xmlns:c="$DRAWING/chart" xmlns:r="$RELS" r:id="rId${place + 1}"/></a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/></xdr:oneCellAnchor>"""
            } + "</xdr:wsDr>"
        }
    }
    writePackage(file, linkedMapOf<String, Any>("[Content_Types].xml" to contentTypes(overrides)) + parts)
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

// Charts, the same for Word, Excel and PowerPoint

private fun fit(picture: DocPicture, width: Int, height: Int): Pair<Int, Int> {
    val scale = minOf(width.toDouble() / picture.width, height.toDouble() / picture.height)
    return (picture.width * scale).toInt() to (picture.height * scale).toInt()
}

/** Adds a chart and returns its number. Word and PowerPoint also get the sheet that "Edit data" opens; in Excel the chart holds its own numbers. */
private fun addChart(folder: String, chart: DocChart, theme: DocTheme, parts: MutableMap<String, Any>, overrides: MutableMap<String, String>, textSize: Int = 1000): Int {
    val number = parts.keys.count { it.startsWith("$folder/charts/chart") } + 1
    val inExcel = folder == "xl"
    val sheet = File.createTempFile("chart", ".xlsx")
    if (!inExcel) try {
        fun cell(text: String) = text.replace("|", "/").removePrefix("=")
        writeXlsx(sheet, "| Label | ${chart.series.joinToString(" | ") { cell(it.first) }} |\n|${"---|".repeat(chart.series.size + 1)}\n" + chart.labels.withIndex().joinToString("\n") { (index, label) -> "| ${cell(label)} | ${chart.series.joinToString(" | ") { java.math.BigDecimal(it.second[index]).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() }} |" })
        parts["$folder/embeddings/sheet$number.xlsx"] = sheet.readBytes()
    } finally {
        sheet.delete()
    }
    fun data(kind: String, formula: String, points: String) =
        if (inExcel) "<c:${kind}Lit>$points</c:${kind}Lit>" else "<c:${kind}Ref><c:f>Sheet1!$formula</c:f><c:${kind}Cache>$points</c:${kind}Cache></c:${kind}Ref>"
    val last = chart.labels.size + 1
    fun fill(color: String) = """<a:solidFill><a:srgbClr val="$color"/></a:solidFill>"""
    fun text(size: Int, color: String, bold: Boolean = false) = """<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz="$size" b="${if (bold) 1 else 0}">${fill(color)}</a:defRPr></a:pPr><a:endParaRPr lang="en-US"/></a:p></c:txPr>"""
    val numbers = """<c:numFmt formatCode="${xmlEscape("[>=1000000]0.0,,\"M\";[>=10000]#,##0;General")}" sourceLinked="0"/>"""
    val series = chart.series.withIndex().joinToString("") { (index, entry) ->
        val color = theme.series[index % theme.series.size]
        val column = columnName(index + 1)
        val shape = when (chart.type) {
            "pie" -> chart.labels.indices.joinToString("") { """<c:dPt><c:idx val="$it"/><c:bubble3D val="0"/><c:spPr>${fill(theme.series[it % theme.series.size])}<a:ln w="19050">${fill("FFFFFF")}</a:ln></c:spPr></c:dPt>""" }
            "line" -> """<c:spPr><a:ln w="34925" cap="rnd">${fill(color)}<a:round/></a:ln></c:spPr><c:marker><c:symbol val="circle"/><c:size val="7"/><c:spPr>${fill(color)}</c:spPr></c:marker>"""
            else -> """<c:spPr>${fill(color)}</c:spPr><c:invertIfNegative val="0"/>"""
        }
        val shown = chart.type == "pie" || chart.series.size == 1 && chart.labels.size <= 12
        val labels = """<c:dLbls>${if (chart.type == "pie") "" else numbers}${text(textSize, if (chart.type == "pie") "FFFFFF" else "3A4552", true)}${if (chart.type == "bar") """<c:dLblPos val="outEnd"/>""" else if (chart.type == "line") """<c:dLblPos val="t"/>""" else ""}<c:showLegendKey val="0"/><c:showVal val="${if (shown && chart.type != "pie") 1 else 0}"/><c:showCatName val="0"/><c:showSerName val="0"/><c:showPercent val="${if (chart.type == "pie") 1 else 0}"/><c:showBubbleSize val="0"/></c:dLbls>"""
        """<c:ser><c:idx val="$index"/><c:order val="$index"/><c:tx>${if (inExcel) "<c:v>${xmlEscape(entry.first)}</c:v>" else data("str", "${'$'}$column${'$'}1", """<c:ptCount val="1"/><c:pt idx="0"><c:v>${xmlEscape(entry.first)}</c:v></c:pt>""")}</c:tx>$shape$labels""" +
            "<c:cat>" + data("str", "${'$'}A${'$'}2:${'$'}A${'$'}$last", """<c:ptCount val="${chart.labels.size}"/>${chart.labels.withIndex().joinToString("") { (place, label) -> """<c:pt idx="$place"><c:v>${xmlEscape(label)}</c:v></c:pt>""" }}""") + "</c:cat>" +
            "<c:val>" + data("num", "${'$'}$column${'$'}2:${'$'}$column${'$'}$last", """<c:formatCode>General</c:formatCode><c:ptCount val="${chart.labels.size}"/>${entry.second.withIndex().joinToString("") { (place, value) -> """<c:pt idx="$place"><c:v>$value</c:v></c:pt>""" }}""") + """</c:val>${if (chart.type == "line") """<c:smooth val="0"/>""" else ""}</c:ser>"""
    }
    val plot = when (chart.type) {
        "pie" -> """<c:doughnutChart><c:varyColors val="1"/>$series<c:firstSliceAng val="0"/><c:holeSize val="52"/></c:doughnutChart>"""
        "line" -> """<c:lineChart><c:grouping val="standard"/><c:varyColors val="0"/>$series<c:marker val="1"/><c:axId val="1"/><c:axId val="2"/></c:lineChart>"""
        else -> """<c:barChart><c:barDir val="col"/><c:grouping val="clustered"/><c:varyColors val="0"/>$series<c:gapWidth val="60"/><c:overlap val="-8"/><c:axId val="1"/><c:axId val="2"/></c:barChart>"""
    }
    val none = """<c:spPr><a:ln><a:noFill/></a:ln></c:spPr>"""
    val axes = if (chart.type == "pie") "" else
        """<c:catAx><c:axId val="1"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:delete val="0"/><c:axPos val="b"/><c:numFmt formatCode="General" sourceLinked="0"/><c:majorTickMark val="none"/><c:minorTickMark val="none"/><c:tickLblPos val="low"/><c:spPr><a:ln w="9525">${fill("C9D0D8")}</a:ln></c:spPr>${text(textSize, "4A5560")}<c:crossAx val="2"/><c:crosses val="autoZero"/></c:catAx>""" +
            """<c:valAx><c:axId val="2"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:delete val="0"/><c:axPos val="l"/><c:majorGridlines><c:spPr><a:ln w="6350">${fill("E6EAEE")}</a:ln></c:spPr></c:majorGridlines>$numbers<c:majorTickMark val="none"/><c:minorTickMark val="none"/><c:tickLblPos val="nextTo"/>$none${text(textSize, "7A8490")}<c:crossAx val="1"/><c:crosses val="autoZero"/></c:valAx>"""
    val title = if (chart.title.isBlank()) """<c:autoTitleDeleted val="1"/>""" else """<c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz="${textSize + 300}" b="1">${fill(theme.dark)}</a:defRPr></a:pPr><a:r><a:rPr lang="en-US" sz="${textSize + 300}" b="1">${fill(theme.dark)}</a:rPr><a:t>${xmlEscape(chart.title)}</a:t></a:r></a:p></c:rich></c:tx><c:overlay val="0"/></c:title><c:autoTitleDeleted val="0"/>"""
    val legend = if (chart.type == "pie" || chart.series.size > 1) """<c:legend><c:legendPos val="${if (chart.type == "pie") "r" else "b"}"/><c:overlay val="0"/>${text(textSize, "4A5560")}</c:legend>""" else ""
    overrides["$folder/charts/chart$number.xml"] = "drawingml.chart"
    if (!inExcel) parts["$folder/charts/_rels/chart$number.xml.rels"] = relationships(Triple("rId1", "package", "../embeddings/sheet$number.xlsx"))
    parts["$folder/charts/chart$number.xml"] = """<c:chartSpace xmlns:c="$DRAWING/chart" xmlns:a="$DRAWING/main" xmlns:r="$RELS"><c:roundedCorners val="0"/><c:chart>$title<c:plotArea><c:layout/>$plot$axes</c:plotArea>$legend<c:plotVisOnly val="1"/><c:dispBlanksAs val="gap"/></c:chart><c:spPr><a:noFill/><a:ln><a:noFill/></a:ln></c:spPr>${if (inExcel) "" else """<c:externalData r:id="rId1"><c:autoUpdate val="0"/></c:externalData>"""}</c:chartSpace>"""
    return number
}

// PowerPoint

private const val SLIDE_WIDTH = 12_192_000
private const val SLIDE_HEIGHT = 6_858_000
private const val POINT = 12_700
private const val SLIDE_LEFT = 700_000
private const val BODY_WIDTH = SLIDE_WIDTH - 2 * SLIDE_LEFT
private const val BODY_TOP = 1_550_000
private const val BODY_HEIGHT = 4_750_000
private const val SIDE_HEIGHT = 4_300_000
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

/** One finished slide: its layout number, its shapes, and the pictures and charts they point to. */
private class Page(val layout: Int, val shapes: String, val links: List<Triple<String, String, String>> = emptyList())

internal fun writePptx(file: File, markdown: String, pictures: DocPictures = DocPictures { null }) {
    val theme = docTheme(markdown)
    val pages = mutableListOf<Page>()
    val extras = linkedMapOf<String, Any>()
    val overrides = linkedMapOf<String, String>()

    /** A picture or chart in the given box. Null when the picture cannot be found. */
    fun media(block: DocBlock, id: Int, left: Int, width: Int): Pair<String, Triple<String, String, String>>? {
        val link = "rId${id + 10}"
        if (block is DocBlock.Chart) {
            val number = addChart("ppt", block.chart, theme, extras, overrides, textSize = 1300)
            val shape = """<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="$id" name="Chart $id" descr="${xmlEscape(block.chart.title)}"/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr>${frame("p:xfrm", left, BODY_TOP, width, BODY_HEIGHT)}<a:graphic><a:graphicData uri="$DRAWING/chart"><c:chart xmlns:c="$DRAWING/chart" r:id="$link"/></a:graphicData></a:graphic></p:graphicFrame>"""
            return shape to Triple(link, "chart", "../charts/chart$number.xml")
        }
        val picture = pictures.load((block as DocBlock.Image).name) ?: return null
        val name = "image${extras.size + 1}.${picture.extension}"
        extras["ppt/media/$name"] = picture.bytes
        val (wide, high) = fit(picture, width, BODY_HEIGHT)
        val shape = """<p:pic><p:nvPicPr><p:cNvPr id="$id" name="Picture $id" descr="${xmlEscape(block.alt)}"/><p:cNvPicPr><a:picLocks noChangeAspect="1"/></p:cNvPicPr><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="$link"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr>${frame("a:xfrm", left + (width - wide) / 2, BODY_TOP + (BODY_HEIGHT - high) / 2, wide, high)}<a:prstGeom prst="roundRect"><a:avLst><a:gd name="adj" fmla="val 3000"/></a:avLst></a:prstGeom></p:spPr></p:pic>"""
        return shape to Triple(link, "image", "../media/$name")
    }

    slides(markdown).forEachIndexed { place, slide ->
        val title = if (slide.title.isBlank()) "" else placeholder(2, "title", slideTitle(slide.title))
        val lines = slide.blocks.filterNot { it is DocBlock.Table }
        // Small models put bullets on the title slide. It stays a title slide, with those as smaller lines.
        val plainCover = lines.size <= 2 && lines.all { it is DocBlock.Body } || place == 0 && lines.size <= 6 && lines.all { it is DocBlock.Body || it is DocBlock.Item }
        if (slide.cover && slide.blocks.size == lines.size && plainCover) {
            val subtitle = lines.withIndex().joinToString("") { (index, line) ->
                slideParagraph(if (line is DocBlock.Item) DocBlock.Body(line.text) else line, if (index == 0 || lines.size <= 2) null else 16)
            }
            pages += Page(if (place == 0) 1 else 3, placeholder(2, "ctrTitle", slideTitle(slide.title)) + if (subtitle.isEmpty()) "" else placeholder(3, "subTitle", subtitle, index = 1))
            return@forEachIndexed
        }
        val quote = slide.blocks.filterIsInstance<DocBlock.Body>().takeIf { it.size == slide.blocks.size && it.size in 1..2 && it.first().quote }
        if (quote != null) {
            val said = """<a:p><a:pPr marL="0" indent="0"><a:buNone/></a:pPr>${slideRuns("“${plainText(quote[0].text).trim('"', '“', '”')}”", if (plainText(quote[0].text).length < 140) 36 else 26, color = theme.dark)}</a:p>""" +
                quote.drop(1).joinToString("") { """<a:p><a:pPr marL="0" indent="0"><a:spcBef><a:spcPts val="1400"/></a:spcBef><a:buNone/></a:pPr>${slideRuns(plainText(it.text), 18, color = theme.strong, bold = true)}</a:p>""" }
            pages += Page(2, title + panel(3, SLIDE_LEFT, BODY_TOP + 700_000, 60_000, 2_700_000, theme.accent, "", "rect") + panel(4, SLIDE_LEFT + 300_000, BODY_TOP + 700_000, BODY_WIDTH - 300_000, 2_700_000, null, said, "rect", centered = true))
            return@forEachIndexed
        }
        // An opening line above cards stays as a line of text.
        val lead = slide.blocks.takeWhile { it is DocBlock.Body && !it.quote }.takeIf { it.size == 1 && slide.blocks.size > 2 && plainText((it[0] as DocBlock.Body).text).length < 160 }.orEmpty()
        val cards = docCards(slide.blocks.drop(lead.size))?.let { cardShapes(it, theme, if (lead.isEmpty()) BODY_TOP else BODY_TOP + 650_000) }
        if (cards != null) {
            val intro = lead.joinToString("") { placeholder(3, null, slideParagraph(it, 20), index = 1, top = BODY_TOP - 60_000, height = 560_000) }
            pages += Page(2, title + intro + cards)
            return@forEachIndexed
        }

        val pictureBlocks = slide.blocks.filter { it is DocBlock.Chart || it is DocBlock.Image }
        val words = slide.blocks - pictureBlocks.toSet()
        if (pictureBlocks.isNotEmpty()) {
            val narrow = BODY_WIDTH * 43 / 100
            val rows = words.flatMap { if (it is DocBlock.Code) it.text.split('\n').map(DocBlock::Code) else listOf(it) }
            val size = if (words.isEmpty() || words.any { it is DocBlock.Table }) null else listOf(22, 20, 18, 16, 14).firstOrNull { size -> rows.sumOf { slideHeight(it, size, narrow) } <= BODY_HEIGHT }
            val first = media(pictureBlocks[0], 4, if (size == null) SLIDE_LEFT else SLIDE_LEFT + narrow + 300_000, if (size == null) BODY_WIDTH else BODY_WIDTH - narrow - 300_000)
            if (first != null && (size != null || words.isEmpty())) {
                val text = if (size == null) "" else placeholder(3, null, rows.joinToString("") { slideParagraph(it, size) }, index = 1, top = BODY_TOP, height = BODY_HEIGHT, width = narrow)
                pages += Page(2, title + text + first.first, listOf(first.second))
            } else {
                if (words.isNotEmpty()) textPages(title, words, theme, pages)
                if (first != null) pages += Page(2, title + first.first, listOf(first.second))
                // A picture that is not on the phone leaves its caption, so the slide is not empty.
                else if (words.isEmpty()) textPages(title, listOf(DocBlock.Body((pictureBlocks[0] as DocBlock.Image).alt)), theme, pages)
            }
            pictureBlocks.drop(1).forEach { block -> media(block, 4, SLIDE_LEFT, BODY_WIDTH)?.let { pages += Page(2, title + it.first, listOf(it.second)) } }
            return@forEachIndexed
        }
        // An opening line or quote above bullets gets its own coloured side, so the slide is filled.
        val opening = slide.blocks.takeWhile { it is DocBlock.Body }
        val points = slide.blocks.drop(opening.size)
        val side = BODY_WIDTH * 36 / 100
        val pointWidth = BODY_WIDTH - side - 400_000
        val pointSize = listOf(24, 22, 20, 18).firstOrNull { size -> points.sumOf { slideHeight(it, size, pointWidth) } <= SIDE_HEIGHT }
        if (opening.size in 1..2 && opening.sumOf { plainText((it as DocBlock.Body).text).length } <= 220 && points.size in 2..7 && points.all { it is DocBlock.Item } && pointSize != null) {
            val said = opening.withIndex().joinToString("") { (index, line) ->
                """<a:p><a:pPr marL="0" indent="0"><a:spcBef><a:spcPts val="${if (index == 0) 0 else 1200}"/></a:spcBef><a:buNone/></a:pPr>${slideRuns(plainText((line as DocBlock.Body).text), if (index == 0) 26 else 18, bold = index == 0, color = "FFFFFF")}</a:p>"""
            }
            pages += Page(2, title + panel(4, SLIDE_LEFT, BODY_TOP + 100_000, side, SIDE_HEIGHT, theme.dark, said, "roundRect", 280_000, centered = true) +
                placeholder(3, null, points.joinToString("") { slideParagraph(it, pointSize) }, index = 1, top = BODY_TOP + 100_000, height = SIDE_HEIGHT, width = pointWidth, left = SLIDE_LEFT + side + 400_000, centered = true))
            return@forEachIndexed
        }
        textPages(title, slide.blocks, theme, pages)
    }
    writePackage(file, pptxParts(pages, theme, overrides) + extras)
}

/** Text and tables from top to bottom, on as many slides as they need. */
private fun textPages(title: String, blocks: List<DocBlock>, theme: DocTheme, pages: MutableList<Page>) {
    var shapes = StringBuilder()
    var used = 0
    var id = 3
    fun finish() {
        pages += Page(2, title + shapes)
        shapes = StringBuilder(); used = 0; id = 3
    }
    var index = 0
    while (index < blocks.size) {
        val block = blocks[index]
        if (block is DocBlock.Table) {
            val head = rowHeight(block.rows.first())
            var rows = block.rows.drop(1)
            do {
                if (used > 0 && BODY_HEIGHT - used < head + rows.take(3).sumOf(::rowHeight)) finish()
                var height = head
                val shown = rows.takeWhile { height += rowHeight(it); height <= BODY_HEIGHT - used }.ifEmpty { rows.take(1) }
                // A small table alone on its slide gets taller rows and larger text.
                val roomy = blocks.size == 1 && block.rows.size <= 6 && block.rows.all { rowHeight(it) == ROW_HEIGHT }
                shapes.append(slideTable(id++, listOf(block.rows.first()) + shown, BODY_TOP + used, theme, roomy))
                used += head + shown.sumOf(::rowHeight) + 200_000
                rows = rows.drop(shown.size)
            } while (rows.isNotEmpty())
            index++
        } else {
            val run = blocks.drop(index).takeWhile { it !is DocBlock.Table }
            index += run.size
            var rest = run.flatMap { if (it is DocBlock.Code) it.text.split('\n').map(DocBlock::Code) else listOf(it) }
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
    if (shapes.isNotEmpty() || blocks.isEmpty()) finish()
}

/** Two to six cards in a row or a grid, or null when their text would be too small to read. */
private fun cardShapes(cards: List<DocCard>, theme: DocTheme, top: Int): String? {
    val gap = 220_000
    val pad = 200_000
    val columns = if (cards.size == 4 && !cards.all { it.figure }) 2 else if (cards.size > 4) 3 else cards.size
    val rows = (cards.size + columns - 1) / columns
    val room = BODY_TOP + BODY_HEIGHT - top
    val width = (BODY_WIDTH - gap * (columns - 1)) / columns
    val height = (room - gap * (rows - 1)) / rows
    val text = width - 2 * pad
    fun head(card: DocCard) = DocBlock.Heading(card.head, 3)
    val headSize = if (cards.all { it.figure }) (if (cards.maxOf { it.head.length } > 5 && columns > 2) 40 else 54) else 24
    val size = listOf(24, 22, 20, 18, 16, 14, 13).firstOrNull { size ->
        cards.all { card -> slideHeight(head(card), headSize, text) + card.body.sumOf { slideHeight(it, size, text) } <= height - 2 * pad }
    } ?: return null
    // Cards end where their text does, instead of leaving large empty boxes.
    val needed = cards.maxOf { card -> slideHeight(head(card), headSize, text) + card.body.sumOf { slideHeight(it, size, text) } } + 2 * pad + 120_000
    val shown = needed.coerceIn(height.coerceAtMost(if (rows == 1) 2_500_000 else 1_700_000), height)
    val start = top + (room - shown * rows - gap * (rows - 1)) * 2 / 5
    return cards.withIndex().joinToString("") { (index, card) ->
        val x = SLIDE_LEFT + (index % columns) * (width + gap)
        val y = start + (index / columns) * (shown + gap)
        val paragraphs = """<a:p>${slideRuns(card.head, headSize, bold = true, color = if (card.figure) theme.accent else theme.strong)}</a:p>""" + card.body.joinToString("") { slideParagraph(it, size) }
        panel(10 + index * 2, x, y, width, shown, theme.soft, paragraphs, "roundRect", pad) + panel(11 + index * 2, x + pad, y, 560_000, 55_000, theme.accent, "", "rect")
    }
}

/** A plain shape with optional fill and text. */
private fun panel(id: Int, x: Int, y: Int, width: Int, height: Int, fill: String?, paragraphs: String, shape: String, inset: Int = 0, centered: Boolean = false): String {
    val corners = if (shape == "roundRect") """<a:gd name="adj" fmla="val 5000"/>""" else ""
    val paint = if (fill == null) "<a:noFill/>" else """<a:solidFill><a:srgbClr val="$fill"/></a:solidFill>"""
    return """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="Shape $id"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>${frame("a:xfrm", x, y, width, height)}<a:prstGeom prst="$shape"><a:avLst>$corners</a:avLst></a:prstGeom>$paint<a:ln><a:noFill/></a:ln></p:spPr><p:txBody><a:bodyPr wrap="square" lIns="$inset" tIns="$inset" rIns="$inset" bIns="$inset" anchor="${if (centered) "ctr" else "t"}"><a:normAutofit/></a:bodyPr><a:lstStyle><a:lvl1pPr><a:spcBef><a:spcPts val="500"/></a:spcBef></a:lvl1pPr></a:lstStyle>${paragraphs.ifEmpty { """<a:p><a:endParaRPr lang="en-US"/></a:p>""" }}</p:txBody></p:sp>"""
}

// shortcut: text width is estimated at half the font size per letter, measure it if slides start to overflow.
private fun slideHeight(block: DocBlock, size: Int, width: Int = BODY_WIDTH): Int {
    val length = when (block) {
        is DocBlock.Item -> plainText(block.text).length + 3 + block.level * 4
        is DocBlock.Body -> plainText(block.text).length
        is DocBlock.Heading -> plainText(block.text).length
        is DocBlock.Code -> block.text.length
        else -> 0
    }
    val lines = ceil(length * size * 0.5 * POINT / width).toInt().coerceAtLeast(1)
    return (lines * size * 1.2 + size * 0.45).toInt() * POINT
}

private fun slideTitle(text: String) = """<a:p><a:r><a:rPr lang="en-US"/><a:t>${xmlEscape(text)}</a:t></a:r></a:p>"""

private fun slideRuns(text: String, size: Int?, bold: Boolean = false, color: String? = null) = docRuns(text).joinToString("") { run ->
    val label = if (run.link != null && run.link != run.text) "${run.text} (${run.link})" else run.text
    val attributes = (size?.let { " sz=\"${it * 100}\"" }.orEmpty()) + (if (run.bold || bold) " b=\"1\"" else "") + (if (run.italic) " i=\"1\"" else "") + (if (run.strike) " strike=\"sngStrike\"" else "")
    """<a:r><a:rPr lang="en-US"$attributes>${color?.let { """<a:solidFill><a:srgbClr val="$it"/></a:solidFill>""" }.orEmpty()}${if (run.code) """<a:latin typeface="Consolas"/>""" else ""}</a:rPr><a:t>${xmlEscape(label)}</a:t></a:r>"""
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

private fun placeholder(id: Int, type: String?, paragraphs: String, index: Int? = null, top: Int? = null, height: Int = 0, width: Int = BODY_WIDTH, left: Int = SLIDE_LEFT, centered: Boolean = false): String {
    val position = if (top == null) "" else frame("a:xfrm", left, top, width, height)
    return """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="${if (type == null) "Content" else "Title"} $id"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr><p:ph${type?.let { " type=\"$it\"" }.orEmpty()}${index?.let { " idx=\"$it\"" }.orEmpty()}/></p:nvPr></p:nvSpPr><p:spPr>$position</p:spPr><p:txBody>${if (centered) """<a:bodyPr anchor="ctr"><a:normAutofit/></a:bodyPr>""" else "<a:bodyPr/>"}<a:lstStyle/>$paragraphs</p:txBody></p:sp>"""
}

private fun frame(tag: String, x: Int, y: Int, width: Int, height: Int) = """<$tag><a:off x="$x" y="$y"/><a:ext cx="$width" cy="$height"/></$tag>"""

private fun tableText(columns: Int) = if (columns > 5) 12 else 16

private fun rowHeight(row: List<String>): Int {
    val size = tableText(row.size)
    val lines = row.maxOf { ceil(plainText(it).length * size * 0.5 * POINT / (BODY_WIDTH / row.size - 180_000)).toInt() }
    return maxOf(ROW_HEIGHT, (lines * size * 1.2 * POINT).toInt() + 100_000)
}

private fun slideTable(id: Int, rows: List<List<String>>, top: Int, theme: DocTheme, roomy: Boolean): String {
    val columns = rows.first().size
    val size = tableText(columns) + if (roomy) 4 else 0
    fun tall(row: List<String>) = if (roomy) 620_000 else rowHeight(row)
    val line = """<a:lnL w="0"><a:noFill/></a:lnL><a:lnR w="0"><a:noFill/></a:lnR>""" + listOf("lnT", "lnB").joinToString("") { """<a:$it w="6350"><a:solidFill><a:srgbClr val="C9D0D8"/></a:solidFill></a:$it>""" }
    return """<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="$id" name="Table $id"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr>${frame("p:xfrm", SLIDE_LEFT, top, BODY_WIDTH, rows.sumOf(::tall))}<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table"><a:tbl><a:tblPr firstRow="1"/><a:tblGrid>${"""<a:gridCol w="${BODY_WIDTH / columns}"/>""".repeat(columns)}</a:tblGrid>""" +
        rows.withIndex().joinToString("") { (index, row) ->
            """<a:tr h="${tall(row)}">""" + row.joinToString("") { cell ->
                """<a:tc><a:txBody><a:bodyPr/><a:lstStyle/><a:p>${slideRuns(cell, size, bold = index == 0, color = if (index == 0) "FFFFFF" else null)}</a:p></a:txBody><a:tcPr anchor="ctr">$line<a:solidFill><a:srgbClr val="${if (index == 0) theme.strong else if (index % 2 == 0) theme.soft else "FFFFFF"}"/></a:solidFill></a:tcPr></a:tc>"""
            } + "</a:tr>"
        } + "</a:tbl></a:graphicData></a:graphic></p:graphicFrame>"
}

private fun pptxParts(pages: List<Page>, theme: DocTheme, overrides: Map<String, String>): Map<String, Any> {
    val spaces = """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="$RELS" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main""""
    fun tree(shapes: String) = """<p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>$shapes</p:spTree>"""
    fun box(id: Int, type: String, index: Int?, y: Int, height: Int, anchor: String, style: String) =
        """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="$type $id"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr><p:ph type="$type"${index?.let { " idx=\"$it\"" }.orEmpty()}/></p:nvPr></p:nvSpPr><p:spPr>${frame("a:xfrm", SLIDE_LEFT, y, BODY_WIDTH, height)}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr><p:txBody><a:bodyPr lIns="0" rIns="0" anchor="$anchor"><a:normAutofit/></a:bodyPr><a:lstStyle>$style</a:lstStyle><a:p><a:endParaRPr lang="en-US"/></a:p></p:txBody></p:sp>"""
    fun circle(id: Int, x: Int, y: Int, size: Int, alpha: Int) =
        """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="Circle $id"/><p:cNvSpPr/><p:nvPr userDrawn="1"/></p:nvSpPr><p:spPr>${frame("a:xfrm", x, y, size, size)}<a:prstGeom prst="ellipse"><a:avLst/></a:prstGeom><a:solidFill><a:schemeClr val="accent1"><a:alpha val="$alpha"/></a:schemeClr></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:endParaRPr lang="en-US"/></a:p></p:txBody></p:sp>"""
    // PowerPoint cuts off what lies outside the slide.
    val circles = circle(20, 8_900_000, -1_300_000, 4_900_000, 26_000) + circle(21, 10_300_000, 3_500_000, 3_100_000, 45_000)
    val pageNumber = """<p:sp><p:nvSpPr><p:cNvPr id="22" name="Slide number"/><p:cNvSpPr txBox="1"/><p:nvPr userDrawn="1"/></p:nvSpPr><p:spPr>${frame("a:xfrm", SLIDE_WIDTH - SLIDE_LEFT - 900_000, 6_400_000, 900_000, 280_000)}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr rIns="0" anchor="ctr"/><a:lstStyle/><a:p><a:pPr algn="r"/><a:fld id="{B6F15528-21DE-4FAA-801E-634DDDAF4B2B}" type="slidenum"><a:rPr lang="en-US" sz="1100"><a:solidFill><a:srgbClr val="8A939D"/></a:solidFill></a:rPr><a:t>‹#›</a:t></a:fld></a:p></p:txBody></p:sp>"""
    fun bar(y: Int, width: Int) =
        """<p:sp><p:nvSpPr><p:cNvPr id="9" name="Accent"/><p:cNvSpPr/><p:nvPr userDrawn="1"/></p:nvSpPr><p:spPr>${frame("a:xfrm", SLIDE_LEFT, y, width, 45_720)}<a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:solidFill><a:schemeClr val="accent1"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:endParaRPr lang="en-US"/></a:p></p:txBody></p:sp>"""
    fun plain(color: String, size: Int, bold: Boolean) = """<a:lvl1pPr marL="0" indent="0" algn="l"><a:buNone/><a:defRPr sz="${size * 100}"${if (bold) " b=\"1\"" else ""}><a:solidFill><a:schemeClr val="$color"/></a:solidFill></a:defRPr></a:lvl1pPr>"""
    fun background(color: String) = """<p:bg><p:bgPr><a:solidFill><a:schemeClr val="$color"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>"""
    fun layout(name: String, type: String, background: String, shapes: String) = """<p:sldLayout $spaces type="$type" preserve="1"><p:cSld name="$name">$background${tree(shapes)}</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"""
    val title = box(2, "title", null, 420_000, 900_000, "b", plain("tx1", 32, true))
    val content = box(3, "body", 1, BODY_TOP, BODY_HEIGHT, "t", "")
    val bodyLevels = (1..5).joinToString("") { """<a:lvl${it}pPr marL="${342_900 * it}" indent="-342900"><a:spcBef><a:spcPts val="700"/></a:spcBef><a:buFont typeface="Arial"/><a:buChar char="•"/><a:defRPr sz="2000"><a:solidFill><a:schemeClr val="tx1"/></a:solidFill><a:latin typeface="+mn-lt"/></a:defRPr></a:lvl${it}pPr>""" }
    val colors = listOf("dk1" to "14202E", "lt1" to "FFFFFF", "dk2" to theme.dark, "lt2" to theme.soft, "accent1" to theme.accent, "accent2" to theme.strong, "accent3" to "2BB3A3", "accent4" to "F2A33A", "accent5" to "E4576B", "accent6" to "7A5AF0", "hlink" to "0563C1", "folHlink" to "7A5AF0")
        .joinToString("") { (name, value) -> """<a:$name><a:srgbClr val="$value"/></a:$name>""" }
    val fill = """<a:solidFill><a:schemeClr val="phClr"/></a:solidFill>"""
    val font = """<a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/>"""
    val numbers = pages.indices.map { it + 1 }
    val parts = linkedMapOf<String, Any>(
        "[Content_Types].xml" to contentTypes(
            overrides + mapOf(
                "ppt/presentation.xml" to "presentationml.presentation.main", "ppt/slideMasters/slideMaster1.xml" to "presentationml.slideMaster",
                "ppt/slideLayouts/slideLayout1.xml" to "presentationml.slideLayout", "ppt/slideLayouts/slideLayout2.xml" to "presentationml.slideLayout", "ppt/slideLayouts/slideLayout3.xml" to "presentationml.slideLayout",
                "ppt/theme/theme1.xml" to "theme",
            ) + numbers.associate { "ppt/slides/slide$it.xml" to "presentationml.slide" },
        ),
        "_rels/.rels" to relationships(Triple("rId1", "officeDocument", "ppt/presentation.xml")),
        "ppt/_rels/presentation.xml.rels" to relationships(Triple("rId1", "slideMaster", "slideMasters/slideMaster1.xml"), *numbers.map { Triple("rId${it + 1}", "slide", "slides/slide$it.xml") }.toTypedArray()),
        "ppt/presentation.xml" to """<p:presentation $spaces><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>${numbers.joinToString("") { """<p:sldId id="${255 + it}" r:id="rId${it + 1}"/>""" }}</p:sldIdLst><p:sldSz cx="$SLIDE_WIDTH" cy="$SLIDE_HEIGHT"/><p:notesSz cx="$SLIDE_HEIGHT" cy="$SLIDE_WIDTH"/></p:presentation>""",
        "ppt/slideMasters/_rels/slideMaster1.xml.rels" to relationships(Triple("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"), Triple("rId2", "slideLayout", "../slideLayouts/slideLayout2.xml"), Triple("rId3", "theme", "../theme/theme1.xml"), Triple("rId4", "slideLayout", "../slideLayouts/slideLayout3.xml")),
        "ppt/slideMasters/slideMaster1.xml" to """<p:sldMaster $spaces><p:cSld>${background("bg1")}${tree(title + content)}</p:cSld><p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/><p:sldLayoutId id="2147483650" r:id="rId2"/><p:sldLayoutId id="2147483651" r:id="rId4"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle><a:lvl1pPr algn="l"><a:buNone/><a:defRPr sz="3200" b="1"><a:solidFill><a:schemeClr val="tx1"/></a:solidFill><a:latin typeface="+mj-lt"/></a:defRPr></a:lvl1pPr></p:titleStyle><p:bodyStyle>$bodyLevels</p:bodyStyle><p:otherStyle/></p:txStyles></p:sldMaster>""",
        "ppt/slideLayouts/slideLayout1.xml" to layout("Title slide", "title", background("tx2"), circles + box(2, "ctrTitle", null, 1_900_000, 1_700_000, "b", plain("bg1", 48, true)) + box(3, "subTitle", 1, 3_950_000, 2_100_000, "t", plain("bg2", 22, false)) + bar(3_730_000, 1_100_000)),
        "ppt/slideLayouts/slideLayout2.xml" to layout("Title and content", "obj", "", title + box(3, "body", 1, BODY_TOP, BODY_HEIGHT, "t", "").replace(""" type="body"""", "") + bar(1_360_000, 700_000) + pageNumber),
        "ppt/slideLayouts/slideLayout3.xml" to layout("Section", "secHead", background("tx2"), circle(20, -1_500_000, 3_900_000, 4_600_000, 26_000) + box(2, "ctrTitle", null, 2_200_000, 1_500_000, "b", plain("bg1", 40, true)) + box(3, "subTitle", 1, 4_050_000, 1_200_000, "t", plain("bg2", 20, false)) + bar(3_830_000, 900_000)),
        "ppt/theme/theme1.xml" to """<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Natter"><a:themeElements><a:clrScheme name="Natter">$colors</a:clrScheme><a:fontScheme name="Natter"><a:majorFont>$font</a:majorFont><a:minorFont>$font</a:minorFont></a:fontScheme><a:fmtScheme name="Natter"><a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${listOf(6350, 12700, 19050).joinToString("") { """<a:ln w="$it">$fill</a:ln>""" }}</a:lnStyleLst><a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>""",
    )
    (1..3).forEach { parts["ppt/slideLayouts/_rels/slideLayout$it.xml.rels"] = relationships(Triple("rId1", "slideMaster", "../slideMasters/slideMaster1.xml")) }
    pages.forEachIndexed { index, page ->
        parts["ppt/slides/slide${index + 1}.xml"] = """<p:sld $spaces><p:cSld>${tree(page.shapes)}</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"""
        parts["ppt/slides/_rels/slide${index + 1}.xml.rels"] = relationships(Triple("rId1", "slideLayout", "../slideLayouts/slideLayout${page.layout}.xml"), *page.links.toTypedArray())
    }
    return parts
}
