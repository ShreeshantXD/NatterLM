package dev.natter.mobile.integrations

import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.w3c.dom.Element
import org.w3c.dom.Node

// Turns Office files into web pages without scripts, so the app can show them itself.

private const val MAX_PICTURE_BYTES = 6L * 1024 * 1024
private const val MAX_PICTURES_BYTES = 40L * 1024 * 1024
private const val EMU_POINT = 12_700.0
private const val STYLE = "*{box-sizing:border-box}html{-webkit-text-size-adjust:100%}body{margin:0;background:#e9ecef;color:#1b2430;font-family:Carlito,Calibri,Roboto,sans-serif}img,svg{max-width:100%}"

/** The file as a page, or null for a type this cannot show. */
internal fun officePage(file: File): String? = when (file.extension.lowercase(Locale.ROOT)) {
    "docx" -> ZipFile(file).use { DocxPage(Package(it)).html() }
    "pptx" -> ZipFile(file).use { PptxPage(Package(it)).html() }
    "xlsx" -> ZipFile(file).use { xlsxPage(Package(it)) }
    "csv" -> page("", TABLE_STYLE, grid(parseCsv(file.readText().take(MAX_TEXT)).map { row -> row.map { Cell(it) } }))
    else -> null
}

internal fun textPage(text: String): String =
    page("", "body{background:#fff}pre{margin:0;padding:18px;white-space:pre-wrap;overflow-wrap:anywhere;font:14px/1.55 ui-monospace,monospace}", "<pre>${xmlEscape(text.take(MAX_TEXT))}</pre>")

private const val MAX_TEXT = 400_000

private fun page(head: String, style: String, body: String) =
    """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">$head<style>$STYLE$style</style></head><body>$body</body></html>"""

/** An Office file with the links between its parts. */
private class Package(val zip: ZipFile) {
    private val links = mutableMapOf<String, Map<String, String>>()
    private var pictureBytes = 0L

    /** Where a part's link leads: another part, or a web address. */
    fun target(part: String, id: String): String? = links.getOrPut(part) {
        val folder = part.substringBeforeLast('/', "")
        zip.xml("$folder/_rels/${part.substringAfterLast('/')}.rels")?.elements("Relationship").orEmpty().associate { link ->
            val to = link.getAttribute("Target")
            link.getAttribute("Id") to if (link.getAttribute("TargetMode") == "External") to else resolve(folder, to)
        }
    }[id]

    fun targets(part: String, kind: String): List<String> {
        target(part, "")
        return links.getValue(part).values.filter { kind in it }
    }

    private fun resolve(folder: String, to: String): String {
        if (to.startsWith("/")) return to.drop(1)
        val path = folder.split('/').toMutableList()
        to.split('/').forEach { if (it == "..") path.removeLastOrNull() else if (it != ".") path += it }
        return path.joinToString("/")
    }

    fun picture(part: String, id: String): String? {
        val entry = target(part, id)?.let(zip::getEntry) ?: return null
        val type = when (entry.name.substringAfterLast('.').lowercase(Locale.ROOT)) {
            "png" -> "png"; "jpg", "jpeg" -> "jpeg"; "gif" -> "gif"; "webp" -> "webp"; "bmp" -> "bmp"; else -> return null
        }
        // The size in the file's list can be wrong, so what is really read counts.
        val bytes = zip.getInputStream(entry).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            while (out.size() <= MAX_PICTURE_BYTES) { val count = input.read(buffer); if (count < 0) break; out.write(buffer, 0, count) }
            out.toByteArray()
        }
        pictureBytes += bytes.size
        if (bytes.size > MAX_PICTURE_BYTES || pictureBytes > MAX_PICTURES_BYTES) return null
        return "data:image/$type;base64,${Base64.getEncoder().encodeToString(bytes)}"
    }

    fun chart(part: String, series: List<String>): String? = runCatching { zip.xml(part)?.documentElement?.let(::readChart)?.let { chartSvg(it, series) } }.getOrNull()
}

private fun Element.attr(name: String): String? = getAttribute(name).ifEmpty { null }
private fun Node.path(vararg tags: String): Element? = tags.fold(this as Node?) { node, tag -> node?.child(tag) } as Element?

private fun readChart(root: Element): DocChart? {
    val plot = root.elements("c:plotArea").firstOrNull() ?: return null
    val kind = plot.children().filterIsInstance<Element>().firstOrNull { it.tagName.endsWith("Chart") || it.tagName.endsWith("3DChart") } ?: return null
    fun points(node: Element?): Map<Int, String> = node?.elements("c:pt").orEmpty().associate { (it.attr("idx")?.toIntOrNull() ?: 0) to it.child("c:v")?.textContent.orEmpty() }
    val series = kind.children().filterIsInstance<Element>().filter { it.tagName == "c:ser" }
    val names = points(series.firstOrNull()?.child("c:cat"))
    val count = series.maxOfOrNull { (points(it.child("c:val")).keys.maxOrNull() ?: -1) + 1 }?.coerceAtMost(60) ?: 0
    if (count == 0) return null
    val type = when { "ie" in kind.tagName || "oughnut" in kind.tagName -> "pie"; "ine" in kind.tagName || "rea" in kind.tagName || "catter" in kind.tagName -> "line"; else -> "bar" }
    val title = root.elements("c:title").firstOrNull()?.takeIf { it.parentNode.nodeName == "c:chart" }?.elements("a:t")?.joinToString("") { it.textContent }.orEmpty()
    return DocChart(type, title, List(count) { names[it] ?: "${it + 1}" }, series.map { one ->
        val values = points(one.child("c:val"))
        one.child("c:tx")?.elements("c:v")?.firstOrNull()?.textContent.orEmpty() to List(count) { values[it]?.toDoubleOrNull() ?: 0.0 }
    })
}

/** shortcut: bars always stand upright and areas show as lines, draw those kinds if people miss them. */
internal fun chartSvg(chart: DocChart, colors: List<String>): String {
    val svg = StringBuilder("""<svg viewBox="0 0 640 380" role="img" aria-label="${xmlEscape(chart.title)}" style="width:100%;height:100%;font-family:inherit">""")
    fun text(x: Double, y: Double, words: String, size: Int = 13, color: String = "4A5560", anchor: String = "start", extra: String = "") =
        svg.append("""<text x="${num(x)}" y="${num(y)}" font-size="$size" fill="#$color" text-anchor="$anchor"$extra>${xmlEscape(words)}</text>""")
    fun color(index: Int) = colors[index % colors.size]
    if (chart.title.isNotBlank()) text(320.0, 24.0, chart.title.take(70), 17, "1B2430", "middle", " font-weight=\"700\"")
    if (chart.type == "pie") {
        val values = chart.series[0].second.map { it.coerceAtLeast(0.0) }
        val total = values.sum().takeIf { it > 0 } ?: 1.0
        var angle = -Math.PI / 2
        values.forEachIndexed { index, value ->
            val sweep = (value / total * 2 * Math.PI).coerceAtMost(2 * Math.PI - 0.0001)
            fun at(radius: Int, turn: Double) = "${num(200 + radius * cos(turn))} ${num(205 + radius * sin(turn))}"
            val large = if (sweep > Math.PI) 1 else 0
            if (sweep > 0) svg.append("""<path d="M${at(150, angle)}A150 150 0 $large 1 ${at(150, angle + sweep)}L${at(80, angle + sweep)}A80 80 0 $large 0 ${at(80, angle)}Z" fill="#${color(index)}" stroke="#fff" stroke-width="2"/>""")
            angle += sweep
            if (index < 12) {
                val y = 205 - minOf(values.size, 12) * 12 + index * 24.0
                svg.append("""<rect x="390" y="${num(y)}" width="12" height="12" rx="3" fill="#${color(index)}"/>""")
                text(410.0, y + 11, "${chart.labels[index].take(22)}  ${Math.round(value / total * 100)}%")
            }
        }
        return svg.append("</svg>").toString()
    }
    val all = chart.series.flatMap { it.second }
    val low = minOf(0.0, all.min())
    val high = maxOf(0.0, all.max()).let { if (it == low) low + 1 else it }
    val floor = if (chart.series.size > 1) 315.0 else 340.0
    fun up(value: Double) = floor - (value - low) / (high - low) * (floor - 55)
    (0..4).map { low + (high - low) * it / 4 }.forEach {
        svg.append("""<line x1="60" x2="630" y1="${num(up(it))}" y2="${num(up(it))}" stroke="#E2E7EC"/>""")
        text(52.0, up(it) + 4, chartLabel(it), 12, "7A8490", "end")
    }
    val step = 570.0 / chart.labels.size
    val every = (chart.labels.size + 11) / 12
    chart.labels.forEachIndexed { index, label -> if (index % every == 0) text(60 + step * (index + 0.5), floor + 20, label.take((step * every / 7).toInt().coerceAtLeast(3)), 12, anchor = "middle") }
    chart.series.forEachIndexed { place, (name, values) ->
        if (chart.type == "line") {
            svg.append("""<polyline fill="none" stroke="#${color(place)}" stroke-width="3" stroke-linejoin="round" points="${values.withIndex().joinToString(" ") { "${num(60 + step * (it.index + 0.5))},${num(up(it.value))}" }}"/>""")
            values.forEachIndexed { index, value -> svg.append("""<circle cx="${num(60 + step * (index + 0.5))}" cy="${num(up(value))}" r="4" fill="#${color(place)}"/>""") }
        } else {
            val thick = step * 0.7 / chart.series.size
            values.forEachIndexed { index, value ->
                val x = 60 + step * (index + 0.15) + thick * place
                svg.append("""<rect x="${num(x)}" y="${num(minOf(up(value), up(0.0)))}" width="${num(thick * 0.92)}" height="${num(abs(up(value) - up(0.0)))}" rx="2" fill="#${color(place)}"/>""")
                if (chart.series.size == 1 && chart.labels.size <= 12) text(x + thick * 0.46, minOf(up(value), up(0.0)) - 5, chartLabel(value), 12, "3A4552", "middle")
            }
        }
        if (chart.series.size > 1 && place < 4) {
            svg.append("""<rect x="${60 + place * 145}" y="354" width="12" height="12" rx="3" fill="#${color(place)}"/>""")
            text(78.0 + place * 145, 365.0, name.take(17))
        }
    }
    return svg.append("</svg>").toString()
}

private fun num(value: Double): String = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')

// Word

private class DocxPage(private val files: Package) {
    private val part = "word/document.xml"
    private val styles = files.zip.xml("word/styles.xml")?.elements("w:style").orEmpty().associateBy { it.getAttribute("w:styleId") }
    private val defaults = files.zip.xml("word/styles.xml")?.elements("w:docDefaults")?.firstOrNull()
    private val normal = styles.values.firstOrNull { it.getAttribute("w:type") == "paragraph" && it.getAttribute("w:default") == "1" }?.getAttribute("w:styleId")
    private val lists: Map<String, Pair<Element, Element>> = files.zip.xml("word/numbering.xml")?.let { root ->
        val kinds = root.elements("w:abstractNum").associateBy { it.getAttribute("w:abstractNumId") }
        root.elements("w:num").mapNotNull { number -> kinds[number.child("w:abstractNumId")?.getAttribute("w:val")]?.let { number.getAttribute("w:numId") to (number to it) } }.toMap()
    }.orEmpty()
    private val counts = mutableMapOf<String, IntArray>()

    fun html(): String {
        val body = files.zip.xml(part)?.documentElement?.child("w:body") ?: throw IOException("This file is not a valid .docx document.")
        return page("", "body{padding:12px}main{background:#fff;border-radius:6px;padding:26px 22px;max-width:820px;margin:auto;line-height:1.4;overflow-wrap:anywhere}p{margin:0;white-space:pre-wrap}table{border-collapse:collapse;width:100%;margin:6px 0}td{border:1px solid #c9d0d8;padding:5px 8px;vertical-align:top}.w{overflow-x:auto}.c{margin:10px 0;aspect-ratio:640/380}", "<main>${blocks(body)}</main>")
    }

    /** The style and the ones it is based on, nearest first. */
    private fun chain(id: String?): List<Element> = generateSequence(styles[id]) { styles[it.child("w:basedOn")?.getAttribute("w:val")] }.take(12).toList()

    private fun blocks(parent: Element): String = parent.children().filterIsInstance<Element>().joinToString("") { node ->
        when (node.tagName) {
            "w:p" -> paragraph(node)
            "w:tbl" -> table(node)
            "w:sdt" -> node.child("w:sdtContent")?.let(::blocks).orEmpty()
            else -> ""
        }
    }

    private fun paragraph(node: Element): String {
        val own = node.child("w:pPr")
        val chain = chain(own?.child("w:pStyle")?.getAttribute("w:val") ?: normal)
        val sources = listOfNotNull(own) + chain.mapNotNull { it.child("w:pPr") } + listOfNotNull(defaults?.path("w:pPrDefault", "w:pPr"))
        fun value(tag: String, attribute: String) = sources.firstNotNullOfOrNull { it.child(tag)?.attr(attribute) }
        val number = sources.firstNotNullOfOrNull { it.child("w:numPr") }
        val level = number?.child("w:ilvl")?.getAttribute("w:val")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
        val list = number?.child("w:numId")?.getAttribute("w:val")?.let(lists::get)
        val listLevel = list?.second?.elements("w:lvl")?.firstOrNull { it.getAttribute("w:ilvl") == "$level" }
        fun indent(name: String) = sources.firstNotNullOfOrNull { it.child("w:ind")?.attr(name) } ?: listLevel?.path("w:pPr", "w:ind")?.attr(name)
        val style = StringBuilder()
        fun twips(name: String, value: String?) { value?.toIntOrNull()?.let { style.append("$name:${num((it / 20.0).coerceIn(-60.0, 120.0))}pt;") } }
        when (value("w:jc", "w:val")) { "center" -> style.append("text-align:center;"); "right", "end" -> style.append("text-align:right;"); "both" -> style.append("text-align:justify;") }
        twips("margin-top", value("w:spacing", "w:before"))
        twips("margin-bottom", value("w:spacing", "w:after"))
        twips("margin-left", indent("w:left") ?: indent("w:start"))
        if (list == null) twips("text-indent", indent("w:firstLine") ?: indent("w:hanging")?.let { "-$it" })
        value("w:shd", "w:fill")?.takeIf(::isColor)?.let { style.append("background:#$it;padding:0 6px;") }
        sources.firstNotNullOfOrNull { it.child("w:pBdr") }?.children()?.filterIsInstance<Element>()?.forEach { border ->
            val side = border.tagName.removePrefix("w:")
            if (side in setOf("top", "bottom", "left", "right") && border.getAttribute("w:val") !in setOf("nil", "none")) {
                val color = border.attr("w:color")?.takeIf(::isColor) ?: "8A939D"
                style.append("border-$side:${num(((border.attr("w:sz")?.toDoubleOrNull() ?: 4.0) / 8).coerceIn(0.5, 6.0))}pt solid #$color;padding-$side:${border.attr("w:space")?.toIntOrNull()?.coerceIn(0, 20) ?: 1}pt;")
            }
        }
        val marker = if (listLevel == null) "" else {
            val hang = (indent("w:hanging")?.toIntOrNull() ?: 360) / 20.0
            """<span style="display:inline-block;margin-left:-${num(hang)}pt;min-width:${num(hang)}pt">${xmlEscape(marker(number.child("w:numId")!!.getAttribute("w:val"), level, list, listLevel))}</span>"""
        }
        val content = runs(node, chain)
        return "<p style=\"$style\">$marker${content.ifEmpty { "<br>" }}</p>"
    }

    private fun marker(id: String, level: Int, list: Pair<Element, Element>, definition: Element): String {
        val at = counts.getOrPut(id) { IntArray(9) { -1 } }
        fun start(of: Int) = list.first.elements("w:lvlOverride").firstOrNull { it.getAttribute("w:ilvl") == "$of" }?.child("w:startOverride")?.getAttribute("w:val")?.toIntOrNull()
            ?: list.second.elements("w:lvl").firstOrNull { it.getAttribute("w:ilvl") == "$of" }?.child("w:start")?.getAttribute("w:val")?.toIntOrNull() ?: 1
        at[level] = if (at[level] < 0) start(level) else at[level] + 1
        for (deeper in level + 1..8) at[deeper] = -1
        val text = definition.child("w:lvlText")?.getAttribute("w:val").orEmpty()
        val format = definition.child("w:numFmt")?.getAttribute("w:val")
        // Word's own bullets are letters of the Symbol font, which phones do not have.
        if (format == "bullet") return text.map { if (it.code in 0xF000..0xF0FF || it == 'o') '•' else it }.joinToString("").ifEmpty { "•" }
        return Regex("%([1-9])").replace(text) { match ->
            val of = match.groupValues[1].toInt() - 1
            val shown = at[of].let { if (it < 0) start(of) else it }
            val kind = list.second.elements("w:lvl").firstOrNull { it.getAttribute("w:ilvl") == "$of" }?.child("w:numFmt")?.getAttribute("w:val")
            numeral(shown, kind.orEmpty())
        }
    }

    private fun runs(node: Element, chain: List<Element>): String = node.children().filterIsInstance<Element>().joinToString("") { child ->
        when (child.tagName) {
            "w:r" -> run(child, chain)
            "w:hyperlink" -> {
                val to = child.attr("r:id")?.let { files.target(part, it) }?.takeIf(::isWebLink)
                if (to == null) runs(child, chain) else "<a href=\"${xmlEscape(to)}\">${runs(child, chain)}</a>"
            }
            "w:ins", "w:smartTag", "w:fldSimple" -> runs(child, chain)
            "w:sdt" -> child.child("w:sdtContent")?.let { runs(it, chain) }.orEmpty()
            else -> ""
        }
    }

    private fun run(node: Element, paragraphs: List<Element>): String {
        val own = node.child("w:rPr")
        val sources = listOfNotNull(own) + (chain(own?.child("w:rStyle")?.getAttribute("w:val")) + paragraphs).mapNotNull { it.child("w:rPr") } + listOfNotNull(defaults?.path("w:rPrDefault", "w:rPr"))
        fun value(tag: String, attribute: String = "w:val") = sources.firstNotNullOfOrNull { it.child(tag)?.attr(attribute) }
        fun on(tag: String) = sources.firstNotNullOfOrNull { it.child(tag) }?.let { it.getAttribute("w:val") !in setOf("0", "false", "none") } ?: false
        if (on("w:vanish")) return ""
        val style = StringBuilder()
        value("w:sz")?.toDoubleOrNull()?.let { style.append("font-size:${num((it / 2).coerceIn(5.0, 60.0))}pt;") }
        if (on("w:b")) style.append("font-weight:700;")
        if (on("w:i")) style.append("font-style:italic;")
        val lines = listOfNotNull("underline".takeIf { on("w:u") }, "line-through".takeIf { on("w:strike") })
        if (lines.isNotEmpty()) style.append("text-decoration:${lines.joinToString(" ")};")
        value("w:color")?.takeIf(::isColor)?.let { style.append("color:#$it;") }
        value("w:shd", "w:fill")?.takeIf(::isColor)?.let { style.append("background:#$it;") }
        value("w:highlight")?.takeIf { name -> name != "none" && name.all(Char::isLetter) }?.let { style.append("background:${it.lowercase(Locale.ROOT)};") }
        if (on("w:caps")) style.append("text-transform:uppercase;")
        value("w:rFonts", "w:ascii")?.takeIf { font -> listOf("Consolas", "Courier", "Mono").any { it in font } }?.let { style.append("font-family:monospace;") }
        when (value("w:vertAlign")) { "superscript" -> style.append("vertical-align:super;font-size:70%;"); "subscript" -> style.append("vertical-align:sub;font-size:70%;") }
        val content = node.children().filterIsInstance<Element>().joinToString("") { child ->
            when (child.tagName) {
                "w:t" -> xmlEscape(child.textContent)
                "w:tab" -> "&emsp;"
                "w:noBreakHyphen" -> "-"
                "w:br", "w:cr" -> if (child.getAttribute("w:type") == "page") "<span style=\"display:block;border-top:1px dashed #c9d0d8;margin:14px 0\"></span>" else "<br>"
                "w:drawing" -> drawing(child)
                "mc:AlternateContent" -> child.child("mc:Choice")?.elements("w:drawing")?.joinToString("", transform = ::drawing).orEmpty()
                else -> ""
            }
        }
        return if (content.isEmpty() || style.isEmpty()) content else "<span style=\"$style\">$content</span>"
    }

    private fun drawing(node: Element): String {
        node.elements("a:blip").firstOrNull()?.attr("r:embed")?.let { files.picture(part, it) }?.let { data ->
            val width = node.elements("wp:extent").firstOrNull()?.attr("cx")?.toDoubleOrNull()?.div(EMU_POINT)
            val name = node.elements("wp:docPr").firstOrNull()?.getAttribute("descr").orEmpty()
            return "<img src=\"$data\" alt=\"${xmlEscape(name)}\"${width?.let { " style=\"width:${num(it)}pt\"" }.orEmpty()}>"
        }
        node.elements("c:chart").firstOrNull()?.attr("r:id")?.let { files.target(part, it) }?.let { files.chart(it, DOC_THEMES[0].series) }?.let { return "<span class=\"c\" style=\"display:block\">$it</span>" }
        return node.elements("w:txbxContent").firstOrNull()?.let { box -> box.elements("w:p").joinToString("<br>") { runs(it, chain(normal)) } }.orEmpty()
    }

    private fun table(node: Element): String {
        val rows = node.children().filterIsInstance<Element>().filter { it.tagName == "w:tr" }
        return "<div class=\"w\"><table>" + rows.joinToString("") { row ->
            "<tr>" + row.children().filterIsInstance<Element>().flatMap { if (it.tagName == "w:sdt") it.elements("w:tc") else listOf(it) }.filter { it.tagName == "w:tc" }.joinToString("") { cell ->
                val look = cell.child("w:tcPr")
                val span = look?.child("w:gridSpan")?.getAttribute("w:val")?.toIntOrNull()?.coerceIn(1, 60) ?: 1
                // shortcut: cells merged downwards show as separate empty cells, join them if people miss it.
                val joined = look?.child("w:vMerge")?.let { it.getAttribute("w:val") != "restart" } == true
                val fill = look?.child("w:shd")?.attr("w:fill")?.takeIf(::isColor)
                val style = listOfNotNull(fill?.let { "background:#$it" }, "border-top:0".takeIf { joined }).joinToString(";")
                "<td${if (span > 1) " colspan=\"$span\"" else ""}${if (style.isEmpty()) "" else " style=\"$style\""}>${if (joined) "" else blocks(cell)}</td>"
            } + "</tr>"
        } + "</table></div>"
    }
}

private fun isColor(text: String) = text.length == 6 && text.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
private fun isWebLink(address: String) = address.startsWith("https://") || address.startsWith("http://") || address.startsWith("mailto:")

private fun numeral(value: Int, kind: String): String = when (kind) {
    "lowerLetter", "alphaLcPeriod", "alphaLcParenR" -> columnName((value - 1).coerceAtLeast(0)).lowercase(Locale.ROOT)
    "upperLetter", "alphaUcPeriod", "alphaUcParenR" -> columnName((value - 1).coerceAtLeast(0))
    "lowerRoman", "romanLcPeriod" -> roman(value).lowercase(Locale.ROOT)
    "upperRoman", "romanUcPeriod" -> roman(value)
    else -> "$value"
}

private fun roman(value: Int): String {
    var left = value.coerceIn(0, 3999)
    return listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
        .joinToString("") { (worth, sign) -> sign.repeat(left / worth).also { left %= worth } }
}

// PowerPoint

private class PptxPage(private val files: Package) {
    private val show = "ppt/presentation.xml"
    private val root = files.zip.xml(show)?.documentElement ?: throw IOException("This file is not a valid .pptx presentation.")
    private val wide = root.child("p:sldSz")?.attr("cx")?.toDoubleOrNull()?.takeIf { it > 0 } ?: 12_192_000.0
    private val high = root.child("p:sldSz")?.attr("cy")?.toDoubleOrNull()?.takeIf { it > 0 } ?: 6_858_000.0
    private val themes = mutableMapOf<String, Map<String, String>>()

    /** Where a group puts its shapes: its own coordinates are moved and scaled into the slide's. */
    private class Place(val x: Double = 0.0, val y: Double = 0.0, val sx: Double = 1.0, val sy: Double = 1.0)

    /** One slide with the layout and master it takes its look from. */
    private inner class Look(val part: String) {
        val layoutPart = files.targets(part, "/slideLayouts/").firstOrNull()
        val masterPart = layoutPart?.let { files.targets(it, "/slideMasters/").firstOrNull() }
        val slide = files.zip.xml(part)!!.documentElement
        val layout = layoutPart?.let { files.zip.xml(it)?.documentElement }
        val master = masterPart?.let { files.zip.xml(it)?.documentElement }
        val theme = masterPart?.let { files.targets(it, "/theme/").firstOrNull() }?.let { name ->
            themes.getOrPut(name) {
                files.zip.xml(name)?.elements("a:clrScheme")?.firstOrNull()?.children()?.filterIsInstance<Element>().orEmpty().associate { entry ->
                    val color = entry.children().filterIsInstance<Element>().firstOrNull()
                    entry.tagName.removePrefix("a:") to (color?.attr("lastClr") ?: color?.attr("val")).orEmpty()
                }
            }
        }.orEmpty()
        val names = (slide.path("p:clrMapOvr", "a:overrideClrMapping") ?: layout?.path("p:clrMapOvr", "a:overrideClrMapping") ?: master?.child("p:clrMap"))

        fun color(fill: Element?, own: String = "000000"): String? {
            val node = fill?.children()?.filterIsInstance<Element>()?.firstOrNull() ?: return null
            val base = when (node.tagName) {
                "a:srgbClr" -> node.getAttribute("val")
                "a:sysClr" -> node.attr("lastClr") ?: "000000"
                "a:schemeClr" -> node.getAttribute("val").let { name -> if (name == "phClr") own else theme[names?.attr(name) ?: name] }.orEmpty()
                "a:prstClr" -> mapOf("white" to "FFFFFF", "red" to "FF0000", "blue" to "0000FF", "green" to "008000", "yellow" to "FFFF00", "gray" to "808080")[node.getAttribute("val")] ?: "000000"
                else -> "808080"
            }.takeIf(::isColor) ?: return null
            var parts = listOf(0, 2, 4).map { base.substring(it, it + 2).toInt(16).toDouble() }
            var alpha = 1.0
            node.children().filterIsInstance<Element>().forEach { change ->
                val amount = (change.attr("val")?.toDoubleOrNull() ?: 100_000.0) / 100_000
                parts = when (change.tagName) {
                    "a:lumMod", "a:shade" -> parts.map { it * amount }
                    "a:lumOff" -> parts.map { it + 255 * amount }
                    "a:tint" -> parts.map { it * amount + 255 * (1 - amount) }
                    else -> parts
                }
                if (change.tagName == "a:alpha") alpha = amount
            }
            return "rgba(${parts.joinToString(",") { it.toInt().coerceIn(0, 255).toString() }},${num(alpha.coerceIn(0.0, 1.0))})"
        }

        fun paint(holder: Element?, part: String): String? {
            holder?.child("a:solidFill")?.let { return color(it) }
            holder?.child("a:gradFill")?.let { gradient ->
                val stops = gradient.elements("a:gs").sortedBy { it.attr("pos")?.toIntOrNull() ?: 0 }.mapNotNull { stop -> color(stop)?.let { "$it ${(stop.attr("pos")?.toIntOrNull() ?: 0) / 1000}%" } }
                val angle = (gradient.child("a:lin")?.attr("ang")?.toDoubleOrNull() ?: 5_400_000.0) / 60_000 + 90
                return if (stops.size < 2) null else "linear-gradient(${num(angle)}deg,${stops.joinToString(",")})"
            }
            return holder?.child("a:blipFill")?.child("a:blip")?.attr("r:embed")?.let { files.picture(part, it) }?.let { "url($it) center/cover" }
        }

        /** The box in the layout or master that a slide's box takes its place and text style from. */
        fun parents(shape: Element): List<Element> {
            val holder = shape.child("p:nvSpPr")?.path("p:nvPr", "p:ph") ?: shape.children().filterIsInstance<Element>().firstNotNullOfOrNull { it.path("p:nvPr", "p:ph") } ?: return emptyList()
            val type = holder.attr("type") ?: "body"
            fun same(kind: String?) = if (kind == "ctrTitle") "title" else if (kind == null || kind == "obj" || kind == "subTitle") "body" else kind
            fun find(tree: Element?, byIndex: Boolean): Element? {
                val boxes = tree?.elements("p:sp").orEmpty().mapNotNull { box -> box.path("p:nvSpPr", "p:nvPr", "p:ph")?.let { box to it } }
                return ((if (byIndex) holder.attr("idx")?.let { index -> boxes.firstOrNull { it.second.attr("idx") == index } } else null) ?: boxes.firstOrNull { it.second.attr("type") == type }
                    ?: boxes.firstOrNull { same(it.second.attr("type")) == same(type) })?.first
            }
            return listOfNotNull(find(layout, true), find(master, false))
        }
    }

    fun html(): String {
        val slides = root.child("p:sldIdLst")?.elements("p:sldId").orEmpty().mapNotNull { files.target(show, it.getAttribute("r:id")) }.filter { files.zip.getEntry(it) != null }
        if (slides.isEmpty()) throw IOException("This presentation has no slides.")
        val body = slides.withIndex().joinToString("") { (index, part) ->
            // One slide that cannot be shown should not hide the others.
            val content = runCatching { slide(Look(part), index + 1) }.getOrElse { "<div class=\"s\" style=\"background:#fff\"><p style=\"padding:5%\">This slide could not be shown.</p></div>" }
            "<section>$content<small>${index + 1} of ${slides.size}</small></section>"
        }
        return page("", "body{padding:12px}section{max-width:960px;margin:0 auto 14px}small{display:block;text-align:center;color:#66717d;padding-top:6px;font-size:12px}.s{position:relative;width:100%;aspect-ratio:${num(wide)}/${num(high)};container-type:inline-size;overflow:hidden;border-radius:8px;box-shadow:0 1px 5px #0002}.b{position:absolute;display:flex;flex-direction:column}.b p{margin:0;line-height:1.2;white-space:pre-wrap;overflow-wrap:break-word}.b table{border-collapse:collapse;width:100%;height:100%;table-layout:fixed}.b td{border:1px solid #c9d0d8;padding:.4cqw .8cqw;overflow-wrap:break-word}", body)
    }

    private fun slide(look: Look, number: Int): String {
        val background = listOf(look.slide to look.part, look.layout to look.layoutPart, look.master to look.masterPart).firstNotNullOfOrNull { (node, part) ->
            node?.child("p:cSld")?.child("p:bg")?.let { bg -> bg.child("p:bgPr")?.let { look.paint(it, part!!) } ?: bg.child("p:bgRef")?.let { look.color(it) } }
        } ?: "#fff"
        val out = StringBuilder("<div class=\"s\" style=\"background:$background\">")
        val withLayout = look.slide.getAttribute("showMasterSp") != "0"
        if (withLayout && look.layout?.getAttribute("showMasterSp") != "0") look.master?.let { tree(it)?.let { shapes -> out.append(shapes(shapes, look, look.masterPart!!, number, fixed = true)) } }
        if (withLayout) look.layout?.let { tree(it)?.let { shapes -> out.append(shapes(shapes, look, look.layoutPart!!, number, fixed = true)) } }
        tree(look.slide)?.let { out.append(shapes(it, look, look.part, number)) }
        return out.append("</div>").toString()
    }

    private fun tree(node: Element) = node.path("p:cSld", "p:spTree")

    /** [fixed] shapes belong to the layout; its placeholders only say where the slide's own text goes. */
    private fun shapes(parent: Element, look: Look, part: String, number: Int, fixed: Boolean = false, place: Place = Place()): String = parent.children().filterIsInstance<Element>().joinToString("") { node ->
        when (node.tagName) {
            "p:sp", "p:cxnSp" -> if (fixed && node.elements("p:ph").isNotEmpty()) "" else shape(node, look, part, number, place)
            "p:pic" -> box(node.path("p:spPr", "a:xfrm") ?: look.parents(node).firstNotNullOfOrNull { it.path("p:spPr", "a:xfrm") }, place)?.let { at ->
                val round = if (node.path("p:spPr", "a:prstGeom")?.getAttribute("prst") in setOf("roundRect", "ellipse")) ";border-radius:${if (node.path("p:spPr", "a:prstGeom")?.getAttribute("prst") == "ellipse") "50%" else "1.2cqw"}" else ""
                node.path("p:blipFill", "a:blip")?.attr("r:embed")?.let { files.picture(part, it) }?.let { "<img class=\"b\" alt=\"${xmlEscape(node.path("p:nvPicPr", "p:cNvPr")?.getAttribute("descr").orEmpty())}\" src=\"$it\" style=\"$at$round;object-fit:cover\">" }
            }.orEmpty()
            "p:graphicFrame" -> box(node.child("p:xfrm"), place)?.let { at ->
                val chart = node.elements("c:chart").firstOrNull()?.attr("r:id")?.let { files.target(part, it) }?.let { files.chart(it, (1..6).mapNotNull { index -> look.theme["accent$index"]?.takeIf(::isColor) }.ifEmpty { DOC_THEMES[0].series }) }
                "<div class=\"b\" style=\"$at\">${chart ?: node.elements("a:tbl").firstOrNull()?.let { table(it, look, number) }.orEmpty()}</div>"
            }.orEmpty()
            "p:grpSp" -> {
                val frame = node.path("p:grpSpPr", "a:xfrm")
                fun value(tag: String, name: String) = frame?.child(tag)?.attr(name)?.toDoubleOrNull()
                val sx = (value("a:ext", "cx") ?: 1.0) / (value("a:chExt", "cx")?.takeIf { it > 0 } ?: value("a:ext", "cx")?.takeIf { it > 0 } ?: 1.0)
                val sy = (value("a:ext", "cy") ?: 1.0) / (value("a:chExt", "cy")?.takeIf { it > 0 } ?: value("a:ext", "cy")?.takeIf { it > 0 } ?: 1.0)
                val inner = if (frame == null) place else Place(
                    place.x + place.sx * ((value("a:off", "x") ?: 0.0) - (value("a:chOff", "x") ?: 0.0) * sx),
                    place.y + place.sy * ((value("a:off", "y") ?: 0.0) - (value("a:chOff", "y") ?: 0.0) * sy), place.sx * sx, place.sy * sy,
                )
                shapes(node, look, part, number, fixed, inner)
            }
            "mc:AlternateContent" -> node.child("mc:Choice")?.let { shapes(it, look, part, number, fixed, place) }.orEmpty()
            else -> ""
        }
    }

    private fun box(frame: Element?, place: Place): String? {
        fun value(tag: String, name: String) = frame?.child(tag)?.attr(name)?.toDoubleOrNull()
        val x = value("a:off", "x") ?: return null
        val y = value("a:off", "y") ?: return null
        val width = (value("a:ext", "cx") ?: return null) * place.sx
        val height = (value("a:ext", "cy") ?: return null) * place.sy
        val turn = (frame?.attr("rot")?.toDoubleOrNull() ?: 0.0) / 60_000
        return "left:${num((place.x + x * place.sx) / wide * 100)}%;top:${num((place.y + y * place.sy) / high * 100)}%;width:${num(width / wide * 100)}%;height:${num(height / high * 100)}%" + if (turn != 0.0) ";transform:rotate(${num(turn)}deg)" else ""
    }

    private fun units(emu: Double) = "${num(emu / wide * 100)}cqw"

    private fun shape(node: Element, look: Look, part: String, number: Int, place: Place): String {
        val parents = look.parents(node)
        val looks = (listOf(node) + parents).mapNotNull { it.child("p:spPr") }
        val frame = looks.firstNotNullOfOrNull { it.child("a:xfrm") }
        val style = StringBuilder(box(frame, place) ?: return "")
        val own = looks.first()
        val quick = node.child("p:style")
        val fill = if (looks.any { it.child("a:noFill") != null }) null else looks.firstNotNullOfOrNull { look.paint(it, part) } ?: quick?.child("a:fillRef")?.takeIf { it.attr("idx") != "0" }?.let { look.color(it) }
        val line = own.child("a:ln")
        val lineColor = if (line?.child("a:noFill") != null) null else look.color(line?.child("a:solidFill")) ?: quick?.child("a:lnRef")?.takeIf { it.attr("idx") != "0" }?.let { look.color(it) }
        val thick = (line?.attr("w")?.toDoubleOrNull() ?: 9_525.0)
        if (node.tagName == "p:cxnSp" || own.child("a:prstGeom")?.getAttribute("prst") == "line") {
            // shortcut: slanted lines show as their longer side, draw them if decks look wrong.
            val flat = (frame?.child("a:ext")?.attr("cx")?.toDoubleOrNull() ?: 0.0) >= (frame?.child("a:ext")?.attr("cy")?.toDoubleOrNull() ?: 0.0)
            return "<div class=\"b\" style=\"$style;border-${if (flat) "top" else "left"}:${units(thick)} solid ${lineColor ?: "#8A939D"}\"></div>"
        }
        if (fill != null) style.append(";background:$fill")
        if (lineColor != null) style.append(";border:${units(thick)} solid $lineColor")
        val shape = own.child("a:prstGeom")
        when (shape?.getAttribute("prst")) {
            "ellipse" -> style.append(";border-radius:50%")
            "roundRect" -> {
                val amount = (shape.elements("a:gd").firstOrNull()?.attr("fmla")?.removePrefix("val ")?.toDoubleOrNull() ?: 16_667.0) / 100_000
                val side = minOf(frame?.child("a:ext")?.attr("cx")?.toDoubleOrNull() ?: 0.0, frame?.child("a:ext")?.attr("cy")?.toDoubleOrNull() ?: 0.0)
                style.append(";border-radius:${units(side * amount)}")
            }
        }
        val text = node.child("p:txBody") ?: return "<div class=\"b\" style=\"$style\"></div>"
        val bodies = (listOf(node) + parents).mapNotNull { it.path("p:txBody", "a:bodyPr") }
        fun setting(name: String) = bodies.firstNotNullOfOrNull { it.attr(name) }
        fun inset(name: String, usual: Double) = units(setting(name)?.toDoubleOrNull() ?: usual)
        style.append(";padding:${inset("tIns", 45_720.0)} ${inset("rIns", 91_440.0)} ${inset("bIns", 45_720.0)} ${inset("lIns", 91_440.0)}")
        when (setting("anchor")) { "ctr" -> style.append(";justify-content:center"); "b" -> style.append(";justify-content:flex-end") }
        val scale = (bodies.first().child("a:normAutofit")?.attr("fontScale")?.toDoubleOrNull() ?: 100_000.0) / 100_000
        val type = node.path("p:nvSpPr", "p:nvPr", "p:ph")?.let { it.attr("type") ?: "body" }
        val masterStyle = look.master?.child("p:txStyles")?.child(if (type == null) "p:otherStyle" else if (type == "title" || type == "ctrTitle") "p:titleStyle" else "p:bodyStyle")
        val styles = (listOf(node) + parents).mapNotNull { it.path("p:txBody", "a:lstStyle") } + listOfNotNull(masterStyle, root.child("p:defaultTextStyle"))
        val usual = quick?.child("a:fontRef")?.let { look.color(it) }
        return "<div class=\"b\" style=\"$style\">${paragraphs(text, look, styles, scale, usual, number)}</div>"
    }

    private fun paragraphs(text: Element, look: Look, styles: List<Element>, scale: Double, usual: String?, slide: Int): String {
        val counts = IntArray(9)
        return text.children().filterIsInstance<Element>().filter { it.tagName == "a:p" }.joinToString("") { paragraph ->
            val own = paragraph.child("a:pPr")
            val level = own?.attr("lvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
            val sources = listOfNotNull(own) + styles.mapNotNull { it.child("a:lvl${level + 1}pPr") }
            fun setting(name: String) = sources.firstNotNullOfOrNull { it.attr(name) }
            val runDefaults = sources.mapNotNull { it.child("a:defRPr") }
            val size = (paragraph.elements("a:rPr").firstNotNullOfOrNull { it.attr("sz") } ?: runDefaults.firstNotNullOfOrNull { it.attr("sz") })?.toDoubleOrNull() ?: 1800.0
            val style = StringBuilder("font-size:${units(size / 100 * scale * EMU_POINT)};")
            when (setting("algn")) { "ctr" -> style.append("text-align:center;"); "r" -> style.append("text-align:right;"); "just" -> style.append("text-align:justify;") }
            val left = setting("marL")?.toDoubleOrNull() ?: 0.0
            val hang = setting("indent")?.toDoubleOrNull() ?: 0.0
            if (left != 0.0) style.append("margin-left:${units(left)};")
            sources.firstNotNullOfOrNull { it.path("a:spcBef", "a:spcPts")?.attr("val") }?.toDoubleOrNull()?.let { style.append("padding-top:${units(it / 100 * EMU_POINT)};") }
            val bullet = sources.firstNotNullOfOrNull { source -> source.children().filterIsInstance<Element>().firstOrNull { it.tagName in setOf("a:buNone", "a:buChar", "a:buAutoNum") } }
            val empty = paragraph.elements("a:t").all { it.textContent.isBlank() }
            for (deeper in level + 1..8) counts[deeper] = 0
            if (bullet?.tagName != "a:buAutoNum" && !empty) counts[level] = 0
            val mark = if (empty) null else when (bullet?.tagName) {
                "a:buChar" -> bullet.getAttribute("char").map { if (it.code in 0xF000..0xF0FF || it == '§') '•' else it }.joinToString("")
                "a:buAutoNum" -> numeral((bullet.attr("startAt")?.toIntOrNull() ?: 1) + counts[level]++, bullet.getAttribute("type")) + if (bullet.getAttribute("type").endsWith("ParenR")) ")" else "."
                else -> null
            }
            if (mark == null && hang != 0.0) style.append("text-indent:${units(hang)};")
            val marker = if (mark == null) "" else """<span style="display:inline-block;margin-left:${units(minOf(hang, 0.0))};min-width:${units(abs(hang))}">${xmlEscape(mark)}</span>"""
            val runs = paragraph.children().filterIsInstance<Element>().joinToString("") { run ->
                when (run.tagName) {
                    "a:br" -> "<br>"
                    "a:r", "a:fld" -> {
                        val looks = listOfNotNull(run.child("a:rPr")) + runDefaults
                        fun value(name: String) = looks.firstNotNullOfOrNull { it.attr(name) }
                        val css = StringBuilder()
                        value("sz")?.toDoubleOrNull()?.takeIf { it != size }?.let { css.append("font-size:${units(it / 100 * scale * EMU_POINT)};") }
                        if (value("b") in setOf("1", "true")) css.append("font-weight:700;")
                        if (value("i") in setOf("1", "true")) css.append("font-style:italic;")
                        val lines = listOfNotNull("underline".takeIf { value("u") !in setOf(null, "none") }, "line-through".takeIf { value("strike") !in setOf(null, "noStrike") })
                        if (lines.isNotEmpty()) css.append("text-decoration:${lines.joinToString(" ")};")
                        val color = run.child("a:rPr")?.child("a:solidFill")?.let { look.color(it) } ?: usual ?: runDefaults.firstNotNullOfOrNull { look.color(it.child("a:solidFill")) }
                        color?.let { css.append("color:$it;") }
                        if (looks.firstNotNullOfOrNull { it.child("a:latin")?.attr("typeface") }?.let { "Consolas" in it || "Courier" in it || "Mono" in it } == true) css.append("font-family:monospace;")
                        val words = if (run.tagName == "a:fld" && run.getAttribute("type") == "slidenum") "$slide" else run.child("a:t")?.textContent.orEmpty()
                        "<span style=\"$css\">${xmlEscape(words)}</span>"
                    }
                    else -> ""
                }
            }
            "<p style=\"$style\">$marker${runs.ifEmpty { "<br>" }}</p>"
        }
    }

    private fun table(node: Element, look: Look, slide: Int): String {
        val widths = node.child("a:tblGrid")?.elements("a:gridCol").orEmpty().map { it.attr("w")?.toDoubleOrNull() ?: 1.0 }
        val total = widths.sum().takeIf { it > 0 } ?: 1.0
        val styles = listOfNotNull(root.child("p:defaultTextStyle"))
        return "<table><colgroup>" + widths.joinToString("") { "<col style=\"width:${num(it / total * 100)}%\">" } + "</colgroup>" + node.children().filterIsInstance<Element>().filter { it.tagName == "a:tr" }.joinToString("") { row ->
            "<tr>" + row.children().filterIsInstance<Element>().filter { it.tagName == "a:tc" && it.attr("hMerge") == null && it.attr("vMerge") == null }.joinToString("") { cell ->
                val spans = listOf("gridSpan" to "colspan", "rowSpan" to "rowspan").joinToString("") { (from, to) -> cell.attr(from)?.toIntOrNull()?.takeIf { it in 2..100 }?.let { " $to=\"$it\"" }.orEmpty() }
                val fill = cell.child("a:tcPr")?.child("a:solidFill")?.let { look.color(it) }
                "<td$spans${fill?.let { " style=\"background:$it\"" }.orEmpty()}>${cell.child("a:txBody")?.let { paragraphs(it, look, styles, 1.0, null, slide) }.orEmpty()}</td>"
            } + "</tr>"
        } + "</table>"
    }
}

// Excel

private const val MAX_ROWS = 1_000
private const val MAX_COLUMNS = 60
private const val TABLE_STYLE = "body{background:#fff}h2{font-size:16px;margin:0;padding:14px 12px 8px}.w{overflow-x:auto}table{border-collapse:collapse;font-size:14px}td,th{border:1px solid #dde2e7;padding:5px 9px;white-space:nowrap;text-align:left;max-width:360px;overflow:hidden;text-overflow:ellipsis}th{background:#f1f3f5;color:#66717d;font-weight:500;text-align:center}.n{text-align:right}p{padding:8px 12px;margin:0;color:#66717d;font-size:13px}.c{max-width:640px;padding:12px;aspect-ratio:640/380}"

private class Cell(val text: String, val number: Boolean = false, val style: String = "")

private fun grid(rows: List<List<Cell>>): String {
    val shown = rows.take(MAX_ROWS)
    val columns = shown.maxOfOrNull { it.size }?.coerceAtMost(MAX_COLUMNS) ?: 0
    return "<div class=\"w\"><table><tr><th></th>" + (0 until columns).joinToString("") { "<th>${columnName(it)}</th>" } + "</tr>" + shown.withIndex().joinToString("") { (index, row) ->
        "<tr><th>${index + 1}</th>" + (0 until columns).joinToString("") { column ->
            val cell = row.getOrNull(column)
            "<td${if (cell?.number == true) " class=\"n\"" else ""}${if (cell?.style.isNullOrEmpty()) "" else " style=\"${cell.style}\""}>${xmlEscape(cell?.text.orEmpty())}</td>"
        } + "</tr>"
    } + "</table></div>" + if (rows.size > MAX_ROWS || rows.any { it.size > MAX_COLUMNS }) "<p>Only the first $MAX_ROWS rows and $MAX_COLUMNS columns are shown.</p>" else ""
}

private fun xlsxPage(files: Package): String {
    val sheets = Sheets(files.zip)
    val styles = files.zip.xml("xl/styles.xml")
    val formats = styles?.elements("numFmt").orEmpty().associate { it.getAttribute("numFmtId") to it.getAttribute("formatCode") }
    val fonts = styles?.documentElement?.child("fonts")?.elements("font").orEmpty()
    val fills = styles?.documentElement?.child("fills")?.elements("fill").orEmpty()
    val looks = styles?.documentElement?.child("cellXfs")?.elements("xf").orEmpty()
    fun rgb(node: Element?) = node?.attr("rgb")?.takeLast(6)?.takeIf(::isColor)
    val calculator = Calculator(sheets)
    val body = sheets.parts.joinToString("") { (name, part) ->
        val cells = calculator.cells(name)
        val rows = (cells.keys.maxOfOrNull { it.first } ?: 0).coerceAtMost(MAX_ROWS + 1)
        val columns = (cells.keys.maxOfOrNull { it.second } ?: 0).coerceAtMost(MAX_COLUMNS + 1)
        val table = List(rows) { row ->
            List(columns) { column ->
                val cell = cells[row + 1 to column + 1] ?: return@List Cell("")
                val look = looks.getOrNull(cell.attr("s")?.toIntOrNull() ?: 0)
                val font = fonts.getOrNull(look?.attr("fontId")?.toIntOrNull() ?: 0)
                val fill = rgb(fills.getOrNull(look?.attr("fillId")?.toIntOrNull() ?: 0)?.path("patternFill", "fgColor"))
                val css = listOfNotNull(fill?.let { "background:#$it" }, "font-weight:700".takeIf { font?.child("b") != null }, rgb(font?.child("color"))?.let { "color:#$it" }).joinToString(";")
                val id = look?.attr("numFmtId").orEmpty()
                val value = calculator.value(name, row + 1, column + 1)
                Cell(if (value is Double) showNumber(value, formats[id] ?: usualFormats[id].orEmpty()) else value?.toString().orEmpty(), value is Double, css)
            }
        }
        val charts = files.targets(part, "/drawings/").flatMap { files.targets(it, "/charts/") }.mapNotNull { files.chart(it, DOC_THEMES[0].series) }
        "<h2>${xmlEscape(name)}</h2>" + grid(table) + charts.joinToString("") { "<div class=\"c\">$it</div>" }
    }
    return page("", TABLE_STYLE, body)
}

private val usualFormats = mapOf("1" to "0", "2" to "0.00", "3" to "#,##0", "4" to "#,##0.00", "9" to "0%", "10" to "0.00%") + (14..17).associate { "$it" to "yyyy-mm-dd" } + ("22" to "yyyy-mm-dd")
private val excelDayZero = java.time.LocalDate.of(1899, 12, 30)

internal fun showNumber(value: Double, format: String): String {
    val code = format.substringBefore(';').replace(Regex("""\[[^\]]*]|\\"""), "")
    val signs = code.replace(Regex("\"[^\"]*\""), "")
    if (signs.any { it in "yd" } && value in 1.0..2_900_000.0) return excelDayZero.plusDays(value.toLong()).toString()
    val places = signs.substringAfter('.', "").takeWhile { it == '0' }.length
    if ('%' in signs) return String.format(Locale.US, "%.${places}f%%", value * 100)
    val money = Regex("[$€£₹¥]").find(code)?.value.orEmpty()
    val plain = java.math.BigDecimal(value).setScale(if (signs.any { it in "0#" }) places else 10, java.math.RoundingMode.HALF_UP)
    val text = if (',' in signs) String.format(Locale.US, "%,.${places}f", plain) else if (signs.any { it in "0#" }) plain.toPlainString() else plain.stripTrailingZeros().toPlainString()
    return if (text.startsWith("-")) "-$money${text.drop(1)}" else money + text
}

/** Works out simple formulas, because files made in the app hold no results until Excel opens them. */
internal class Calculator(private val sheets: Sheets) {
    private val tables = mutableMapOf<String, Map<Pair<Int, Int>, Element>>()
    private val known = mutableMapOf<Triple<String, Int, Int>, Any?>()
    private val working = mutableSetOf<Triple<String, Int, Int>>()

    fun cells(sheet: String): Map<Pair<Int, Int>, Element> = tables.getOrPut(sheet) {
        val part = sheets.parts.firstOrNull { it.first.equals(sheet, true) }?.second ?: return@getOrPut emptyMap()
        var row = 0
        sheets.zip.xml(part)?.elements("row").orEmpty().flatMap { line ->
            row = line.attr("r")?.toIntOrNull() ?: (row + 1)
            var column = 0
            line.elements("c").map { cell ->
                column = cellReference.matchEntire(cell.getAttribute("r"))?.let { columnIndex(it.groupValues[2]) } ?: (column + 1)
                (row to column) to cell
            }
        }.toMap()
    }

    /** A Double, a text, or null for an empty cell. */
    fun value(sheet: String, row: Int, column: Int): Any? {
        val key = Triple(sheet.lowercase(Locale.ROOT), row, column)
        if (key in known) return known[key]
        val cell = cells(sheet)[row to column] ?: return null
        val raw = cell.child("v")?.textContent.orEmpty()
        val formula = cell.child("f")?.textContent.orEmpty()
        val result: Any? = when {
            raw.isEmpty() && formula.isNotEmpty() -> {
                // A formula that needs itself, or one this cannot work out, shows as it is written.
                if (!working.add(key)) throw IllegalArgumentException("circular")
                try { runCatching { Formula(formula, sheet).result() }.getOrDefault("=$formula") } finally { working.remove(key) }
            }
            formula.isEmpty() && cell.getAttribute("t") in setOf("s", "inlineStr", "b") -> sheets.value(cell)
            else -> raw.toDoubleOrNull() ?: raw.ifEmpty { null }
        }
        known[key] = result
        return result
    }

    private inner class Formula(private val text: String, private val sheet: String) {
        private var at = 0
        private fun skip() { while (text.getOrNull(at)?.isWhitespace() == true) at++ }
        private fun take(sign: String): Boolean { skip(); return text.startsWith(sign, at).also { if (it) at += sign.length } }
        private fun number(value: Any?): Double = when (value) { null -> 0.0; is Double -> value; else -> throw IllegalArgumentException("text") }

        fun result(): Double = sum().also { skip(); require(at == text.length && it.isFinite()) }

        private fun sum(): Double { var left = product(); while (true) left = if (take("+")) left + product() else if (take("-")) left - product() else return left }
        private fun product(): Double { var left = power(); while (true) left = if (take("*")) left * power() else if (take("/")) left / power() else return left }
        private fun power(): Double { var left = single(); while (take("^")) left = Math.pow(left, single()); return left }
        private fun single(): Double {
            if (take("-")) return -single()
            if (take("+")) return single()
            var value = when {
                take("(") -> sum().also { require(take(")")) }
                text.getOrNull(at.also { skip() })?.let { it.isDigit() || it == '.' } == true -> Regex("""[\d.]+""").matchAt(text, at)!!.value.also { at += it.length }.toDouble()
                else -> call() ?: range().single().let(::number)
            }
            while (take("%")) value /= 100
            return value
        }

        private fun call(): Double? {
            val name = Regex("""([A-Za-z]+)\s*\(""").matchAt(text, at) ?: return null
            at += name.value.length
            val groups = mutableListOf<List<Any?>>()
            if (!take(")")) {
                do groups += if (reference.matchAt(text, at.let { skip(); at })?.let { found -> text.drop(found.range.last + 1).trimStart().firstOrNull() in setOf(',', ')') } == true) range() else listOf(sum()) while (take(","))
                require(take(")"))
            }
            val numbers = groups.flatten().filterIsInstance<Double>()
            return when (name.groupValues[1].uppercase(Locale.ROOT)) {
                "SUM" -> numbers.sum()
                "AVERAGE" -> numbers.average()
                "MIN" -> numbers.minOrNull() ?: 0.0
                "MAX" -> numbers.maxOrNull() ?: 0.0
                "COUNT" -> numbers.size.toDouble()
                "COUNTA" -> groups.flatten().count { it != null }.toDouble()
                "PRODUCT" -> numbers.fold(1.0) { all, one -> all * one }
                "ABS" -> abs(numbers.single())
                "ROUND" -> java.math.BigDecimal(numbers[0]).setScale(numbers.getOrElse(1) { 0.0 }.toInt(), java.math.RoundingMode.HALF_UP).toDouble()
                else -> throw IllegalArgumentException("unknown")
            }
        }

        private fun range(): List<Any?> {
            skip()
            val match = requireNotNull(reference.matchAt(text, at))
            at += match.value.length
            val (quoted, plain, column, row, lastColumn, lastRow) = match.destructured
            val from = quoted.ifEmpty { plain }.ifEmpty { sheet }
            val columns = columnIndex(column)..(if (lastColumn.isEmpty()) columnIndex(column) else columnIndex(lastColumn))
            val rows = row.toInt()..(if (lastRow.isEmpty()) row.toInt() else lastRow.toInt())
            require((columns.last - columns.first + 1L) * (rows.last - rows.first + 1L) <= 100_000)
            return rows.flatMap { line -> columns.map { value(from, line, it) } }
                // A text that starts with = is a formula without a result, so nothing built on it is right.
                .onEach { require(!(it is String && it.startsWith("="))) }
        }
    }

    private companion object {
        val reference = Regex("""(?:'([^']+)'!|([A-Za-z_][\w.]*)!)?\$?([A-Za-z]{1,3})\$?([1-9]\d{0,6})(?::\$?([A-Za-z]{1,3})\$?([1-9]\d{0,6}))?""")
    }
}
