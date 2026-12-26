package dev.natter.mobile.integrations

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.CharacterData
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

private const val MAX_XML_BYTES = 8 * 1024 * 1024

internal data class TextEdit(val oldText: String, val newText: String)

internal fun parseXml(bytes: ByteArray): Document = DocumentBuilderFactory.newInstance().apply {
    isNamespaceAware = false
    isExpandEntityReferences = false
    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
}.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

// Android and desktop Java write XML differently; this keeps names and prefixes exactly as they were read.
private fun writeXml(node: Node, out: StringBuilder) {
    when (node) {
        is Element -> {
            out.append('<').append(node.tagName)
            for (index in 0 until node.attributes.length) node.attributes.item(index).let {
                out.append(' ').append(it.nodeName).append("=\"").append(xmlEscape(it.nodeValue).replace("\n", "&#10;").replace("\t", "&#9;")).append('"')
            }
            if (node.firstChild == null) out.append("/>") else {
                out.append('>')
                node.children().forEach { writeXml(it, out) }
                out.append("</").append(node.tagName).append('>')
            }
        }
        is CharacterData -> if (node.nodeType != Node.COMMENT_NODE) out.append(xmlEscape(node.data))
    }
}

internal fun Node.children(): List<Node> = generateSequence(firstChild) { it.nextSibling }.toList()
internal fun Node.elements(tag: String): List<Element> = children().filterIsInstance<Element>().flatMap { child -> (if (child.tagName == tag) listOf(child) else emptyList()) + child.elements(tag) }
internal fun Node.child(tag: String): Element? = children().filterIsInstance<Element>().firstOrNull { it.tagName == tag }

internal fun ZipFile.xml(name: String): Document? = getEntry(name)?.let { entry ->
    val bytes = getInputStream(entry).use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
            if (out.size() > MAX_XML_BYTES) throw IOException("This document is too large to read.")
        }
        out.toByteArray()
    }
    parseXml(bytes)
}

private fun ZipFile.names(pattern: Regex): List<String> = entries().asSequence().map { it.name }.filter(pattern::matches)
    .sortedWith(compareBy({ it.filter(Char::isDigit).toIntOrNull() ?: 0 }, { it })).toList()

private val slidePart = Regex("""ppt/slides/slide\d+\.xml""")
private val wordPart = Regex("""word/(document|header\d*|footer\d*|footnotes)\.xml""")

/** Copies [source] with some XML parts replaced or, when null, left out. Everything else, pictures and styles included, is untouched. */
private fun rewrite(source: ZipFile, target: File, parts: Map<String, Document?>) = ZipOutputStream(target.outputStream().buffered()).use { zip ->
    source.entries().asSequence().filterNot { it.isDirectory }.forEach { entry ->
        if (entry.name in parts && parts[entry.name] == null) return@forEach
        zip.putNextEntry(ZipEntry(entry.name))
        val changed = parts[entry.name]
        if (changed == null) source.getInputStream(entry).use { it.copyTo(zip) } else {
            val out = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            writeXml(changed.documentElement, out)
            zip.write(out.toString().toByteArray(Charsets.UTF_8))
        }
        zip.closeEntry()
    }
}

// Same length on both sides, so a position found in the simplified text is right in the original too.
private fun simplify(text: String) = buildString(text.length) {
    text.forEach { append(when (it) { '\u2018', '\u2019' -> '\''; '\u201C', '\u201D' -> '"'; '\u2013', '\u2014' -> '-'; '\u00A0', '\t' -> ' '; else -> it }) }
}

/** Where [old] is, as an index into [texts] and a position. An edit that could mean two places is refused, not guessed. */
internal fun findOnce(texts: List<String>, old: String): Pair<Int, Int> {
    require(old.isNotEmpty()) { "old_text is empty. Give the exact text to replace." }
    fun matches(change: (String) -> String): List<Pair<Int, Int>> {
        val wanted = change(old)
        return texts.flatMapIndexed { index, text ->
            val inText = change(text)
            generateSequence(inText.indexOf(wanted)) { inText.indexOf(wanted, it + wanted.length) }.takeWhile { it >= 0 }.map { index to it }.toList()
        }
    }
    val found = matches { it }.ifEmpty { matches(::simplify) }
    val shown = old.take(80).replace('\n', ' ')
    require(found.isNotEmpty()) { "Not found: \"$shown\". Nothing was changed. Use read_document and copy the exact text, within one paragraph." }
    require(found.size == 1) { "\"$shown\" appears ${found.size} times. Nothing was changed. Include more of the text around it." }
    return found.single()
}

internal fun editText(text: String, edits: List<TextEdit>): String = edits.fold(text) { current, edit ->
    val (_, at) = findOnce(listOf(current), edit.oldText)
    current.replaceRange(at, at + edit.oldText.length, edit.newText)
}

/** Replaces text in a Word or PowerPoint file and keeps its design. */
internal fun editOfficeText(source: File, target: File, edits: List<TextEdit>) = ZipFile(source).use { zip ->
    val word = source.extension.equals("docx", true)
    val (paragraphTag, textTag) = if (word) "w:p" to "w:t" else "a:p" to "a:t"
    val parts = zip.names(if (word) wordPart else slidePart).associateWith { zip.xml(it)!! }
    edits.forEach { edit ->
        val paragraphs = parts.values.flatMap { it.elements(paragraphTag) }
        val pieces = paragraphs.map { paragraph -> paragraph.elements(textTag).filter { it.nearest(paragraphTag) === paragraph } }
        val (index, at) = findOnce(pieces.map { list -> list.joinToString("") { it.textContent } }, edit.oldText)
        val end = at + edit.oldText.length
        val whole = pieces[index].sumOf { it.textContent.length }
        val lines = edit.newText.trimEnd('\n').split('\n')
        // Extra lines become extra paragraphs, which only works from the end of this one.
        val splits = lines.size > 1 && end == whole
        var replacement: String? = if (splits) lines.first() else lines.joinToString(" ")
        var start = 0
        pieces[index].forEach { piece ->
            val text = piece.textContent
            val from = (at - start).coerceIn(0, text.length)
            val to = (end - start).coerceIn(0, text.length)
            start += text.length
            if (from >= to) return@forEach
            piece.textContent = text.take(from) + replacement.orEmpty() + text.drop(to)
            replacement = ""
            if (word) piece.setAttribute("xml:space", "preserve")
        }
        if (splits) lines.drop(1).asReversed().forEach { line -> paragraphs[index].let { it.parentNode.insertBefore(copyWithText(it, line, paragraphTag, textTag), it.nextSibling) } }
    }
    rewrite(zip, target, parts)
}

internal fun Node.nearest(tag: String): Node? = generateSequence(parentNode) { it.parentNode }.firstOrNull { it is Element && it.tagName == tag }

private fun copyWithText(paragraph: Element, text: String, paragraphTag: String, textTag: String): Element {
    val copy = paragraph.cloneNode(true) as Element
    listOf("w14:paraId", "w14:textId").forEach(copy::removeAttribute)
    val run = copy.children().filterIsInstance<Element>().firstOrNull { it.tagName != "${paragraphTag}Pr" && it.elements(textTag).isNotEmpty() }
    copy.children().filter { it !== run && (it as? Element)?.tagName != "${paragraphTag}Pr" }.forEach(copy::removeChild)
    // A section break belongs to the original paragraph only.
    copy.child("w:pPr")?.let { properties -> properties.child("w:sectPr")?.let(properties::removeChild) }
    run?.elements(textTag)?.forEachIndexed { index, piece -> piece.textContent = if (index == 0) text else "" }
    return copy
}

internal fun readPptx(file: File): String = ZipFile(file).use { zip ->
    zip.names(slidePart).ifEmpty { throw IOException("This file is not a valid .pptx presentation.") }.withIndex().joinToString("\n\n") { (index, name) ->
        "Slide ${index + 1}\n" + zip.xml(name)!!.elements("a:p").map { paragraph -> paragraph.elements("a:t").joinToString("") { it.textContent } }.filter { it.isNotBlank() }.joinToString("\n")
    }
}

internal class Sheets(val zip: ZipFile) {
    val workbook = zip.xml("xl/workbook.xml") ?: throw IOException("This file is not a valid .xlsx workbook.")
    val strings = zip.xml("xl/sharedStrings.xml")?.elements("si").orEmpty().map(::richText)

    /** Sheet names with the file that holds each one. */
    val parts: List<Pair<String, String>> = run {
        val targets = zip.xml("xl/_rels/workbook.xml.rels")?.elements("Relationship").orEmpty().associate { it.getAttribute("Id") to it.getAttribute("Target") }
        workbook.elements("sheet").mapNotNull { sheet ->
            val target = targets[sheet.getAttribute("r:id")] ?: return@mapNotNull null
            val part = if (target.startsWith("/")) target.drop(1) else "xl/$target"
            (sheet.getAttribute("name") to part).takeIf { zip.getEntry(part) != null }
        }
    }

    // shortcut: dates show as Excel's day numbers, read the cell formats if people ask about dates.
    fun value(cell: Element): String {
        val raw = cell.child("v")?.textContent.orEmpty()
        val value = when (cell.getAttribute("t")) {
            "s" -> strings.getOrNull(raw.toIntOrNull() ?: -1).orEmpty()
            "inlineStr" -> cell.child("is")?.let(::richText).orEmpty()
            "b" -> if (raw == "1") "TRUE" else "FALSE"
            else -> raw
        }
        val formula = cell.child("f")?.textContent.orEmpty()
        return listOf(value, if (formula.isEmpty()) "" else "{=$formula}").filter { it.isNotEmpty() }.joinToString(" ").replace('\n', ' ')
    }
}

/** Text without the pronunciation hints some languages store beside it. */
internal fun richText(item: Element) = item.elements("t").filter { it.nearest("rPh") == null }.joinToString("") { it.textContent }

internal val cellReference = Regex("""(?:'?(.+?)'?!)?\$?([A-Za-z]{1,3})\$?([1-9]\d{0,6})""")
internal fun columnIndex(letters: String) = letters.uppercase().fold(0) { total, letter -> total * 26 + (letter - 'A' + 1) }

/** Rows with their numbers under column letters, so the model can name a cell to change. */
internal fun readXlsx(file: File, maxCharacters: Int): String = ZipFile(file).use { zip ->
    val sheets = Sheets(zip)
    buildString {
        for ((name, part) in sheets.parts) {
            val rows = zip.xml(part)!!.elements("row").map { row ->
                var column = 0
                row.getAttribute("r") to row.elements("c").map { cell ->
                    column = cellReference.matchEntire(cell.getAttribute("r"))?.let { columnIndex(it.groupValues[2]) } ?: (column + 1)
                    column to sheets.value(cell)
                }.filter { it.second.isNotEmpty() }
            }.filter { it.second.isNotEmpty() }
            appendLine("Sheet: $name")
            appendLine((1..(rows.maxOfOrNull { row -> row.second.last().first } ?: 0)).joinToString("") { "\t" + columnName(it - 1) })
            for ((number, cells) in rows) {
                append(number)
                var column = 0
                cells.forEach { (at, value) -> append("\t".repeat((at - column).coerceAtLeast(1))).append(value); column = at }
                appendLine()
                if (length > maxCharacters) return@use toString()
            }
            appendLine()
        }
    }.trimEnd()
}

/** Sets cells named like `B4` or `Budget!B4`. Formats stay, and Excel recalculates when the file opens. */
internal fun editXlsx(source: File, target: File, edits: List<TextEdit>) = ZipFile(source).use { zip ->
    val sheets = Sheets(zip)
    val changed = mutableMapOf<String, Document?>()
    edits.forEach { edit ->
        val match = requireNotNull(cellReference.matchEntire(edit.oldText.trim())) { "For a spreadsheet, old_text must be a cell such as \"B4\" or \"${sheets.parts.first().first}!B4\", and new_text its new value." }
        val (sheet, letters, rowNumber) = match.destructured
        val part = requireNotNull(if (sheet.isEmpty()) sheets.parts.first().second else sheets.parts.firstOrNull { it.first.equals(sheet, true) }?.second) {
            "No sheet named \"$sheet\". Sheets: ${sheets.parts.joinToString { it.first }}."
        }
        val document = changed.getOrPut(part) { zip.xml(part)!! }!!
        val data = requireNotNull(document.documentElement.child("sheetData")) { "This sheet cannot be edited." }
        val row = data.childAt("row", "r", rowNumber) { it.toIntOrNull() ?: 0 }
        val cell = row.childAt("c", "r", letters.uppercase() + rowNumber) { reference -> columnIndex(reference.takeWhile(Char::isLetter)) }
        // Other cells may take their formula from this one, so replacing it would break them.
        require(cell.child("f")?.hasAttribute("ref") != true) { "${edit.oldText} holds a formula shared with other cells and cannot be changed here." }
        val style = cell.getAttribute("s").let { if (it.isEmpty()) "" else " s=\"${xmlEscape(it)}\"" }
        val fresh = document.importNode(parseXml(cellXml(cell.getAttribute("r"), edit.newText, style).toByteArray()).documentElement, true)
        row.replaceChild(fresh, cell)
    }
    // The calculation chain lists formula cells; a stale one makes Excel report damage, and Excel rebuilds a missing one.
    if (zip.getEntry("xl/calcChain.xml") != null) {
        changed["xl/calcChain.xml"] = null
        listOf("[Content_Types].xml" to "PartName", "xl/_rels/workbook.xml.rels" to "Target").forEach { (part, attribute) ->
            changed[part] = zip.xml(part)?.also { document ->
                document.documentElement.children().filterIsInstance<Element>().filter { it.getAttribute(attribute).endsWith("calcChain.xml") }.forEach(document.documentElement::removeChild)
            }
        }
    }
    val workbook = sheets.workbook.documentElement
    (workbook.child("calcPr") ?: sheets.workbook.createElement("calcPr").also { added ->
        workbook.insertBefore(added, (workbook.child("definedNames") ?: workbook.child("externalReferences") ?: workbook.child("sheets"))?.nextSibling)
    }).setAttribute("fullCalcOnLoad", "1")
    changed["xl/workbook.xml"] = sheets.workbook
    rewrite(zip, target, changed)
}

/** The child with this reference, added in its sorted place if the sheet does not have it yet. */
private fun Element.childAt(tag: String, attribute: String, reference: String, order: (String) -> Int): Element {
    val siblings = children().filterIsInstance<Element>().filter { it.tagName == tag }
    require(siblings.all { it.hasAttribute(attribute) }) { "This spreadsheet does not name its cells, so it cannot be edited. Create a new one instead." }
    siblings.firstOrNull { it.getAttribute(attribute) == reference }?.let { return it }
    return ownerDocument.createElement(tag).also { added ->
        added.setAttribute(attribute, reference)
        insertBefore(added, siblings.firstOrNull { order(it.getAttribute(attribute)) > order(reference) })
    }
}
