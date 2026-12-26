package dev.natter.mobile.integrations

import dev.natter.mobile.headingPattern
import java.util.Locale
import kotlin.math.abs

/** Colours shared by every file type, as RRGGBB. */
internal data class DocTheme(val name: String, val dark: String, val accent: String, val strong: String, val soft: String) {
    val series get() = listOf(accent, strong, "F2A33A", "2BB3A3", "E4576B", "7A5AF0")
}

internal val DOC_THEMES = listOf(
    DocTheme("blue", "10233A", "1D9BF0", "0B5CAD", "EAF4FD"),
    DocTheme("green", "10302A", "22A67A", "0F6B4F", "E8F6F0"),
    DocTheme("warm", "33201A", "D9803B", "9A4B1C", "FBF1E8"),
    DocTheme("purple", "231A3E", "8B5CF6", "5B34B8", "F1ECFD"),
    DocTheme("red", "34161C", "E0475B", "A32338", "FCECEE"),
    DocTheme("mono", "18191C", "5C6470", "2C3038", "F1F2F4"),
)

private val themeWords = mapOf(
    "green" to "nature|environment|climate|plant|garden|farm|forest|health|fitness|sustain|ecolog|recycl",
    "warm" to "coffee|tea|food|recipe|cook|bak|restaurant|travel|autumn|desert|history|chocolate",
    "purple" to "music|art|design|fashion|space|astronom|magic|beauty|game|gaming",
    "red" to "love|heart|emergency|fire|sport|football|cricket|festival|safety",
)
internal val themeLine = Regex("""^\s*<!--\s*theme:\s*(\w+)\s*-->\s*\n?""")

/** The theme named in the file, or one that suits its title, so a model that never picks one still gets a fitting look. */
internal fun docTheme(markdown: String): DocTheme {
    val named = themeLine.find(markdown)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
    DOC_THEMES.firstOrNull { it.name == named }?.let { return it }
    val title = markdown.lineSequence().firstOrNull { it.startsWith("#") }.orEmpty().lowercase(Locale.ROOT)
    val name = themeWords.entries.firstOrNull { Regex("""\b(?:${it.value})""").containsMatchIn(title) }?.key
    return DOC_THEMES.firstOrNull { it.name == name } ?: DOC_THEMES.first()
}

internal fun withTheme(markdown: String, theme: String): String {
    val name = theme.trim().lowercase(Locale.ROOT)
    val body = markdown.replace(themeLine, "")
    return if (DOC_THEMES.any { it.name == name }) "<!-- theme: $name -->\n$body" else markdown
}

internal data class DocChart(val type: String, val title: String, val labels: List<String>, val series: List<Pair<String, List<Double>>>)

private val chartNumber = Regex("""(?<![\w.])-?\d[\d,]*(?:\.\d+)?|(?<![\w.])-?\.\d+""")
private val chartScales = listOf("k|thousand" to 1e3, "m|mn|million" to 1e6, "b|bn|billion" to 1e9, "lakh|lakhs" to 1e5, "crore|crores" to 1e7)
    .map { (names, scale) -> Regex("""\s?(?:$names)\b.*""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)) to scale }

/** The first number in the text: "~5M tons" is 5000000. */
internal fun chartValue(text: String): Double? {
    val found = chartNumber.find(text) ?: return null
    val rest = text.substring(found.range.last + 1)
    return found.value.replace(",", "").toDoubleOrNull()?.times(chartScales.firstOrNull { it.first.matches(rest) }?.second ?: 1.0)
}

private val chartPicture = Regex("""^\s*!\[([^\]]*)]\(([^)]*)\)\s*$""")
private val chartWord = Regex("""chart|graph|plot""", RegexOption.IGNORE_CASE)
private val listedFigure = Regex("""^\s*(?:[-*•]|\d+[.)])\s+\**([^:*]{1,40}?)\**\s*[:–—-]\s*\**\s*(.+)$""")

/** Models that cannot draw link to a chart picture that does not exist. The figures listed beside it make the real chart. */
internal fun drawListedCharts(markdown: String, attached: (String) -> Boolean): String {
    val lines = markdown.lines()
    if (lines.none { chartPicture.matches(it) }) return markdown
    return lines.withIndex().joinToString("\n") { (index, line) ->
        val (alt, name) = chartPicture.matchEntire(line)?.destructured ?: return@joinToString line
        if (!chartWord.containsMatchIn("$alt $name") || attached(name)) return@joinToString line
        fun ends(text: String) = headingPattern.matches(text.trim()) || text.trim().matches(Regex("-{3,}"))
        val section = lines.subList(0, index).takeLastWhile { !ends(it) } + lines.drop(index + 1).takeWhile { !ends(it) }
        val figures = section.mapNotNull { text -> listedFigure.matchEntire(text)?.destructured?.let { (label, value) -> chartValue(value)?.let { label.trim() to it } } }
        if (figures.size < 2) return@joinToString line
        val type = Regex("pie|line|dough?nut").find(alt.lowercase(Locale.ROOT))?.value ?: "bar"
        "```chart\ntype: $type\ntitle: ${alt.trim()}\n" + figures.joinToString("\n") { (label, value) -> "$label: ${value.toBigDecimal().toPlainString()}" } + "\n```"
    }
}

/** Reads the lines of a ```chart block: optional type, title and series, then `Label: 12` or `Label: 12, 15`. */
internal fun parseChart(text: String): DocChart? {
    var type = "bar"
    var title = ""
    var names = emptyList<String>()
    val rows = mutableListOf<Pair<String, List<Double>>>()
    text.lines().forEach { raw ->
        val line = raw.trim().trimStart('-', '*', '|', ' ').trimEnd('|', ' ')
        val split = Regex("""\s*(?::|\||=)\s*""").find(line) ?: return@forEach
        val key = line.substring(0, split.range.first).trim().trim('"', '*')
        val value = line.substring(split.range.last + 1).trim()
        when (key.lowercase(Locale.ROOT)) {
            "type" -> type = value.lowercase(Locale.ROOT)
            "title" -> title = value.trim('"')
            "series" -> names = value.split(',').map { it.trim().trim('"') }
            else -> {
                val numbers = value.split(Regex(""",\s+|\s*\|\s*""")).map { chartValue(it) ?: return@forEach }
                if (key.isNotEmpty()) rows += key to numbers
            }
        }
    }
    if (rows.isEmpty()) return null
    val kind = when { "pie" in type || "dough" in type || "donut" in type -> "pie"; "line" in type || "area" in type -> "line"; else -> "bar" }
    val count = if (kind == "pie") 1 else rows.maxOf { it.second.size }
    return DocChart(kind, title, rows.map { it.first }, List(count) { index -> names.getOrElse(index) { if (count == 1) title.ifEmpty { "Value" } else "Series ${index + 1}" } to rows.map { it.second.getOrElse(index) { 0.0 } } })
}

/** Small models wrap, escape or number what they write. This puts it back into the Markdown the writers expect. */
internal fun cleanDocument(extension: String, content: String, attached: (String) -> Boolean = { false }): String {
    var text = content.replace("\r\n", "\n").trim('\n', ' ')
    if ('\n' !in text && "\\n" in text) text = text.replace("\\n", "\n").replace("\\t", "\t").replace("\\\"", "\"")
    Regex("""^```(?:markdown|md|html|csv|text)?[ \t]*\n([\s\S]*?)\n?```\s*$""").find(text)?.groupValues?.get(1)?.takeIf { "\n```" !in it }?.let { text = it }
    if (isBuilt(extension)) text = drawListedCharts(text, attached)
    if (extension != "pptx") return text
    val slideLine = Regex("""^\s*(#{1,6}\s*)?\**\s*slide\s+\d+\s*[:.\-–—]?\s*(.*?)\**\s*$""", RegexOption.IGNORE_CASE)
    var lines = text.lines()
    if (lines.count { slideLine.matches(it) } > 0) {
        // "Slide 2" alone, followed by a real heading, only repeats what the heading already does.
        lines = lines.mapIndexedNotNull { index, line ->
            val match = slideLine.matchEntire(line) ?: return@mapIndexedNotNull line
            val name = match.groupValues[2].trim().removePrefix("Title:").trim()
            when {
                name.isNotEmpty() -> (if (match.groupValues[1].trim() == "#") "# " else "## ") + name
                lines.drop(index + 1).firstOrNull { it.isNotBlank() }?.let { headingPattern.matches(it.trim()) } == true -> null
                else -> "---"
            }
        }
    }
    if (lines.none { headingPattern.matches(it.trim()) }) lines = lines.map { line -> Regex("""^\*\*([^*]+)\*\*:?$""").matchEntire(line.trim())?.let { "## ${it.groupValues[1]}" } ?: line }
    return lines.joinToString("\n")
}

/** The numbered pieces a model can replace: slides of a deck, or sections of a document. Only slides split at `---`. */
internal fun docParts(markdown: String, slides: Boolean): List<String> {
    val parts = mutableListOf(StringBuilder())
    var fenced = false
    var fresh = true // The last part holds nothing yet.
    markdown.replace(themeLine, "").lines().forEach { line ->
        if (line.trimStart().startsWith("```")) fenced = !fenced
        val rule = slides && !fenced && line.trim().matches(Regex("-{3,}"))
        val heading = !fenced && (line.startsWith("# ") || line.startsWith("## "))
        if ((heading || rule) && !fresh) {
            parts += StringBuilder()
            fresh = true
        }
        if (rule) return@forEach
        parts.last().append(line).append('\n')
        if (line.isNotBlank()) fresh = false
    }
    return parts.map { it.toString().trim('\n') }.filter(String::isNotBlank)
}

internal fun joinParts(parts: List<String>): String = parts.withIndex().joinToString("") { (index, part) ->
    (if (index == 0) "" else if (part.startsWith("# ") || part.startsWith("## ")) "\n\n" else "\n\n---\n\n") + part
}

/**
 * Replaces, removes (empty text) and adds numbered parts. Numbers are the ones in [markdown], whatever order the changes come in.
 * A replacement without a heading keeps the old one, since small models often send only the new text.
 */
internal fun changeParts(markdown: String, slides: Boolean, changes: List<Pair<Int, String>>, added: String = "", after: Int? = null): String {
    val parts = docParts(markdown, slides).map { listOf(it) }.toMutableList()
    changes.forEach { (number, text) ->
        require(number in 1..parts.size) { "There is no part $number. The file has ${parts.size}." }
        val old = docParts(markdown, slides)[number - 1].lineSequence().first()
        val body = text.trim('\n')
        parts[number - 1] = when {
            body.isBlank() -> emptyList()
            headingPattern.matches(old) && !headingPattern.matches(body.lineSequence().first()) -> listOf("$old\n$body")
            else -> listOf(body)
        }
    }
    if (added.isNotBlank()) {
        val place = after ?: parts.size
        require(place in 0..parts.size) { "There is no part $place. The file has ${parts.size}." }
        parts.add(place, listOf(added.trim('\n')))
    }
    require(parts.any { it.isNotEmpty() }) { "That would leave the file empty." }
    return themeNote(markdown) + joinParts(parts.flatten())
}

/** Puts one slide into a deck: in place of the slide with the same title, or at the end. */
internal fun mergeSlide(deck: String, slide: String): String {
    val same = docParts(deck, true).indexOfFirst { partTitle(it).equals(partTitle(slide), true) }
    val body = slide.replace(themeLine, "")
    return if (same >= 0) changeParts(deck, true, listOf(same + 1 to body)) else changeParts(deck, true, emptyList(), body)
}

internal fun themeNote(markdown: String): String = themeLine.find(markdown)?.value.orEmpty()

internal fun partTitle(part: String): String = part.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("<!--") && !it.startsWith("```") }
    ?.let { plainText(headingPattern.matchEntire(it)?.groupValues?.get(2) ?: it) }.orEmpty().take(60)

/** A short list of what is in a file, so the model can check its work without reading the file again. */
internal fun outline(extension: String, markdown: String): String {
    if (extension == "xlsx") {
        val tables = docBlocks(markdown).filterIsInstance<DocBlock.Table>()
        return if (tables.isEmpty()) "" else "${tables.size} sheet${if (tables.size == 1) "" else "s"}, rows: ${tables.joinToString { "${it.rows.size - 1}" }}"
    }
    if (extension !in setOf("pptx", "docx", "pdf")) return ""
    val parts = docParts(markdown, extension == "pptx")
    val noun = if (extension == "pptx") "slide" else "section"
    return "${parts.size} $noun${if (parts.size == 1) "" else "s"}: " + parts.take(40).withIndex().joinToString("; ") { (index, part) -> "${index + 1} ${partTitle(part)}" }
}

/** Card content found in ordinary bullets: a figure and what it means, a term and its explanation, or a few steps. */
internal data class DocCard(val head: String, val body: List<DocBlock>, val figure: Boolean = false)

private val termItem = Regex("""^(?:\*\*([^*]{1,44}?):?\*\*|([^:.!?*]{2,32}?):)\s*[:–—-]?\s+(.{3,})$""")

internal fun docCards(blocks: List<DocBlock>): List<DocCard>? {
    if (blocks.any { it is DocBlock.Table || it is DocBlock.Code || it is DocBlock.Image || it is DocBlock.Chart }) return null
    val headings = blocks.count { it is DocBlock.Heading }
    if (headings in 2..6 && blocks.first() is DocBlock.Heading) {
        val cards = mutableListOf<DocCard>()
        blocks.forEach { block ->
            if (block is DocBlock.Heading) cards += DocCard(plainText(block.text), emptyList())
            else cards[cards.lastIndex] = cards.last().let { it.copy(body = it.body + block) }
        }
        return cards.takeIf { found -> found.all { it.body.isNotEmpty() } }
    }
    val items = blocks.map { it as? DocBlock.Item ?: return null }
    if (items.size !in 2..6 || items.any { it.level > 0 }) return null
    if (items.all { it.number != null }) {
        return if (items.size !in 3..6 || items.any { plainText(it.text).length > 110 }) null
        else items.map { DocCard(it.number!!.dropLast(1), listOf(DocBlock.Body(it.text)), figure = true) }
    }
    val terms = items.map { termItem.matchEntire(it.text.trim()) ?: return null }
    val cards = terms.map { match -> DocCard((match.groupValues[1] + match.groupValues[2]).trim(), listOf(DocBlock.Body(match.groupValues[3]))) }
    val figures = cards.size <= 4 && cards.all { card -> card.head.length <= 12 && card.head.any(Char::isDigit) }
    return cards.map { it.copy(figure = figures) }
}

/** Width and height from the header of a PNG or JPEG, or null for anything else. */
internal fun imageSize(bytes: ByteArray): Pair<Int, Int>? {
    fun at(index: Int) = bytes[index].toInt() and 0xff
    fun pair(index: Int) = at(index) shl 8 or at(index + 1)
    if (bytes.size > 24 && at(0) == 0x89 && at(1) == 0x50) return (pair(16) shl 16 or pair(18)) to (pair(20) shl 16 or pair(22))
    if (bytes.size < 4 || pair(0) != 0xFFD8) return null
    var index = 2
    while (index + 9 < bytes.size) {
        if (at(index) != 0xFF) return null
        val marker = at(index + 1)
        if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) return pair(index + 7) to pair(index + 5)
        index += 2 + pair(index + 2)
    }
    return null
}

internal fun chartLabel(value: Double): String = when {
    abs(value) >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000)
    abs(value) >= 10_000 -> String.format(Locale.US, "%.0fK", value / 1_000)
    value % 1.0 == 0.0 -> value.toLong().toString()
    else -> String.format(Locale.US, "%.1f", value)
}

/** Markdown sent for an .html file becomes a styled page. A page the model wrote itself is kept as it is. */
internal fun htmlPage(content: String): String {
    if (Regex("""<(html|body|div|p|h1|table|!doctype)\b""", RegexOption.IGNORE_CASE).containsMatchIn(content)) return content
    val theme = docTheme(content)
    fun inline(text: String) = docRuns(text).joinToString("") { run ->
        val body = xmlEscape(run.text)
        when {
            run.link != null -> "<a href=\"${xmlEscape(run.link)}\">$body</a>"
            run.code -> "<code>$body</code>"
            run.bold -> "<b>$body</b>"
            run.italic -> "<i>$body</i>"
            run.strike -> "<s>$body</s>"
            else -> body
        }
    }
    val body = StringBuilder()
    var list = ""
    docBlocks(content).forEach { block ->
        val wanted = if (block !is DocBlock.Item) "" else if (block.number == null) "ul" else "ol"
        if (wanted != list) {
            if (list.isNotEmpty()) body.append("</$list>")
            if (wanted.isNotEmpty()) body.append("<$wanted>")
            list = wanted
        }
        body.append(
            when (block) {
                is DocBlock.Heading -> "<h${block.level}>${inline(block.text)}</h${block.level}>"
                is DocBlock.Body -> if (block.quote) "<blockquote>${inline(block.text)}</blockquote>" else "<p>${inline(block.text)}</p>"
                is DocBlock.Item -> "<li>${inline(block.text)}</li>"
                is DocBlock.Code -> "<pre>${xmlEscape(block.text)}</pre>"
                is DocBlock.Table -> "<table>" + block.rows.withIndex().joinToString("") { (index, row) -> "<tr>" + row.joinToString("") { if (index == 0) "<th>${inline(it)}</th>" else "<td>${inline(it)}</td>" } + "</tr>" } + "</table>"
                is DocBlock.Chart -> "<table>" + block.chart.labels.withIndex().joinToString("") { (index, label) -> "<tr><td>${xmlEscape(label)}</td>" + block.chart.series.joinToString("") { "<td>${chartLabel(it.second[index])}</td>" } + "</tr>" } + "</table>"
                is DocBlock.Image -> "<p><i>${xmlEscape(block.alt)}</i></p>"
                DocBlock.Break -> "<hr>"
            },
        )
    }
    if (list.isNotEmpty()) body.append("</$list>")
    return """<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${xmlEscape(partTitle(content))}</title><style>body{font:17px/1.6 system-ui,sans-serif;color:#1b2430;max-width:46rem;margin:3rem auto;padding:0 1.2rem}h1{font-size:2.2rem;line-height:1.2;color:#${theme.dark}}h2,h3{color:#${theme.strong};margin-top:2rem}a{color:#${theme.strong}}blockquote{border-left:4px solid #${theme.accent};margin:1.2rem 0;padding:.2rem 1rem;color:#4a5560}pre,code{background:#${theme.soft};border-radius:6px}pre{padding:1rem;overflow:auto}code{padding:.1rem .3rem}table{border-collapse:collapse;width:100%}th{background:#${theme.strong};color:#fff;text-align:left}td,th{padding:.6rem .8rem;border-bottom:1px solid #dfe4ea}</style></head><body>$body</body></html>"""
}
