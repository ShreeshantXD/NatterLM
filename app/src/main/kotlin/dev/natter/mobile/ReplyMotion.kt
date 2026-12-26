package dev.natter.mobile

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.exp

// How a reply appears, in both chats: the network delivers text in uneven bursts, RevealPacer turns
// them into a steady flow of whole words, GlyphFade lets each word surface softly, and followEnd
// glides the list along. Only drawing runs every frame; text is laid out again once per new word.

private const val FADE_NANOS = 420_000_000L
private const val MAX_STAGGER_NANOS = 120_000_000L

/** A model that goes quiet mid-word, for example to run a tool, must not leave the last word hidden. */
private const val HOLD_NANOS = 250_000_000L
private const val MAX_CHUNK = 24

/** Decides how much of the received text is on screen. Speed follows the backlog, but never jumps. */
internal class RevealPacer {
    private var position = 0f

    /** Characters per second. */
    var speed = START_SPEED
        private set

    /** Returns the new end of the visible text, given what is [shown] now and may be shown up to [limit]. */
    fun advance(text: String, shown: Int, limit: Int, live: Boolean, seconds: Float): Int {
        // A long chunk can be ahead of the pace; the next one then waits its turn.
        position = position.coerceAtLeast(shown - MAX_LEAD)
        val backlog = (limit - position).coerceAtLeast(0f)
        // Staying about half a second behind hides the gaps between bursts.
        val wanted = if (live) {
            minOf(backlog / 0.6f, maxOf(700f, backlog / 3f))
        } else {
            minOf(backlog / 0.35f, maxOf(1_100f, backlog / 1.2f))
        }.coerceAtLeast(MIN_SPEED)
        speed += (wanted - speed) * (1f - exp(-seconds / 0.18f))
        position = (position + speed * seconds).coerceAtMost(limit.toFloat())
        var end = shown
        while (end < limit && position >= end) end = nextRevealEnd(text, end, limit)
        return end
    }

    fun reset(shown: Int) {
        position = shown.toFloat()
        speed = START_SPEED
    }

    private companion object {
        const val START_SPEED = 60f
        const val MIN_SPEED = 28f
        const val MAX_LEAD = 120f
    }
}

private val markerOnlyLine = Regex("^\\s*(#{1,6}|[-*+_]+|\\d+[.)]?|>|`{1,2})\\s*$")
private val tableSeparatorStart = Regex("^\\s*\\|?[\\s:|-]*$")

private fun isCjk(char: Char) = Character.isIdeographic(char.code) || char in '\u3040'..'\u30ff'

/** Never cut between the halves of an emoji or before an accent. */
private fun wholeCharacterEnd(text: String, end: Int, limit: Int): Int {
    var index = end
    while (index in 1 until limit) {
        val next = text[index]
        val joined = next.isLowSurrogate() || next == '\u200d' || next in '\ufe00'..'\ufe0f' ||
            Character.getType(next) == Character.NON_SPACING_MARK.toInt() || text[index - 1] == '\u200d'
        if (!joined) break
        index++
    }
    return index
}

private fun lineEnd(text: String, from: Int, limit: Int): Int =
    text.indexOf('\n', from).let { if (it < 0 || it >= limit) limit else it + 1 }

/** The next piece to show: a word, or a whole line where half a line would be drawn as something else. */
internal fun nextRevealEnd(text: String, from: Int, limit: Int): Int {
    val lineStart = text.lastIndexOf('\n', from - 1) + 1
    if (text.substring(lineStart, from).isBlank()) {
        val content = (from until limit).firstOrNull { !text[it].isWhitespace() } ?: return limit
        if (text.startsWith("```", content)) return lineEnd(text, content, limit)
        if (text[content] == '|') {
            val header = lineEnd(text, content, limit)
            val second = lineEnd(text, header, limit)
            val isSeparator = header < limit && text.substring(header, second).let { '-' in it && tableSeparatorStart.matches(it.trimEnd()) }
            return if (isSeparator) second else header
        }
    }
    var end = from
    do {
        val start = end
        while (end < limit && text[end].isWhitespace()) end++
        while (end < limit && !text[end].isWhitespace() && end - start < MAX_CHUNK) {
            if (isCjk(text[end++])) break
        }
        end = wholeCharacterEnd(text, end, limit)
        while (end < limit && text[end].isWhitespace()) end++
        val line = text.lastIndexOf('\n', end - 1) + 1
    } while (end < limit && markerOnlyLine.matches(text.substring(line, end)))
    return end
}

/** While more text is coming, the end of the received text that is certain to keep its shape. */
internal fun revealLimit(text: String): Int {
    var end = text.length
    while (end > 0 && !text[end - 1].isWhitespace() && !isCjk(text[end - 1])) {
        if (text.length - end >= MAX_CHUNK) {
            end = text.length
            break
        }
        end--
    }
    val lineStart = text.lastIndexOf('\n', end - 1) + 1
    val line = text.substring(lineStart, end)
    val start = line.trimStart()
    if (start.startsWith("```") || start.startsWith("|") || markerOnlyLine.matches(line)) end = lineStart
    // A table's first line looks like plain text until the line under it has arrived.
    if (lineStart > 0 && (end == lineStart || line.isBlank() || tableSeparatorStart.matches(line))) {
        val previousStart = text.lastIndexOf('\n', lineStart - 2) + 1
        val isRow = text.startsWith("|", previousStart)
        val afterRow = previousStart > 0 && text.startsWith("|", text.lastIndexOf('\n', previousStart - 2) + 1)
        if (isRow && !afterRow) end = previousStart
    }
    return end
}

private val completeInline = Regex("""\[[^\]]+\]\(https?://[^ )]+\)|\*\*.+?\*\*|__.+?__|~~.+?~~|`[^`]+`|(?<![\w*])\*(?![\s*]).+?(?<!\s)\*""")
private val openLink = Regex("""\[([^\[\]]*)(?:\]\([^)\s]*)?$""")
private val openInline = Regex("""`|\*\*|__|~~|(?<![\w*])\*(?![\s*])""")

/** Draws `**bold te` as bold already, so symbols never flash up and vanish when the closing pair arrives. */
internal fun closeOpenMarkdown(line: String): String {
    val from = completeInline.findAll(line).lastOrNull()?.range?.last?.plus(1) ?: 0
    var tail = line.substring(from)
    openLink.find(tail)?.let { tail = tail.substring(0, it.range.first) + it.groupValues[1] }
    val opener = openInline.find(tail) ?: return line.substring(0, from) + tail
    val mark = opener.value
    val before = tail.substring(0, opener.range.first)
    val inside = tail.substring(opener.range.last + 1)
    val body = inside.trimEnd().let { if (mark.length == 2) it.removeSuffix(mark.take(1)) else it }
    if (body.isBlank()) return line.substring(0, from) + before
    return line.substring(0, from) + before + mark + body + mark + inside.takeLastWhile(Char::isWhitespace)
}

/** The part of a reply that is on screen. Text already there when it is first shown does not animate. */
@Stable
internal class ReplyReveal(text: String, live: Boolean) {
    var visible by mutableStateOf(if (live && text.length <= 240) "" else text)
        private set

    /** Time of the current frame. Read it only while drawing. */
    var frame by mutableLongStateOf(0L)
        private set

    /** The same time, for layout, which must not run again every frame. */
    var now = 0L
        private set

    /** False until something new appears, so an opened chat is simply there. */
    var animating = false
        private set

    private var target by mutableStateOf(text)
    private var live = live
    private var targetChanged = true
    private var targetChangedAt = 0L
    private var fadingUntil = 0L
    private var showAllNext = false
    private val pacer = RevealPacer().apply { reset(visible.length) }

    val characterNanos: Long get() = (1_000_000_000f / pacer.speed).toLong()

    fun update(text: String, live: Boolean) {
        this.live = live
        if (showAllNext) {
            showAllNext = false
            showAll(text)
        }
        if (text == target) return
        target = text
        targetChanged = true
        if (!text.startsWith(visible)) {
            visible = if (live) visible.commonPrefixWith(text) else text
            pacer.reset(visible.length)
        }
    }

    /** Whatever arrives while the app is in the background is there on return, not replayed. */
    fun showAllOnReturn() {
        showAllNext = true
    }

    private fun showAll(text: String) {
        target = text
        visible = text
        animating = false
        pacer.reset(text.length)
    }

    suspend fun run() {
        val animationsOff = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
        while (true) {
            snapshotFlow { visible != target }.first { it }
            if (animationsOff) {
                showAll(target)
                continue
            }
            var last = 0L
            while (visible != target || now < fadingUntil) {
                withFrameNanos { time ->
                    step(time, if (last == 0L) 0f else ((time - last) / 1e9f).coerceAtMost(0.05f))
                    last = time
                }
            }
        }
    }

    private fun step(time: Long, seconds: Float) {
        now = time
        frame = time
        if (targetChanged) {
            targetChanged = false
            targetChangedAt = time
        }
        val text = target
        val waiting = live && time - targetChangedAt < HOLD_NANOS
        val limit = (if (waiting) revealLimit(text) else text.length).coerceAtLeast(visible.length)
        val end = pacer.advance(text, visible.length, limit, live, seconds)
        if (end > visible.length) {
            animating = true
            fadingUntil = time + MAX_STAGGER_NANOS + FADE_NANOS
            visible = text.substring(0, end)
        }
    }
}

@Composable
internal fun rememberReplyReveal(id: Any?, text: String, live: Boolean): ReplyReveal {
    val reveal = remember(id) { ReplyReveal(text, live) }
    SideEffect { reveal.update(text, live) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { reveal.showAllOnReturn() }
    LaunchedEffect(reveal) { reveal.run() }
    return reveal
}

private fun fadeAlpha(age: Long): Float {
    val progress = (age.toFloat() / FADE_NANOS).coerceIn(0f, 1f)
    return progress * progress * (3f - 2f * progress)
}

/** Fades newly added characters of one text block, by erasing what should not be seen yet. */
internal class GlyphFade(private val reveal: ReplyReveal) {
    private var layout: TextLayoutResult? = null
    private var births = LongArray(0)
    private var length = 0
    private var firstFading = 0

    init {
        if (!reveal.animating) length = Int.MAX_VALUE
    }

    fun onTextLayout(result: TextLayoutResult) {
        layout = result
        val newLength = result.layoutInput.text.length
        // The block was already there: keep all of it, and fade only what is added from now on.
        if (length == Int.MAX_VALUE) {
            births = LongArray(newLength)
            length = newLength
            firstFading = newLength
            return
        }
        if (newLength > births.size) births = births.copyOf(maxOf(newLength, births.size * 2))
        for (index in length until newLength) {
            births[index] = if (reveal.animating) {
                reveal.now + minOf((index - length) * reveal.characterNanos, MAX_STAGGER_NANOS)
            } else 0L
        }
        length = newLength
        firstFading = minOf(firstFading, newLength)
    }

    fun ContentDrawScope.draw() {
        val result = layout
        // Reading the clock only while something fades is what lets finished text rest.
        if (result == null || firstFading >= length) {
            drawContent()
            return
        }
        val time = reveal.frame
        while (firstFading < length && time - births[firstFading] >= FADE_NANOS) firstFading++
        if (firstFading >= length) {
            drawContent()
            return
        }
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size).inflate(8.dp.toPx()), Paint())
            drawContent()
            eraseUnborn(result, time)
            canvas.restore()
        }
    }

    private fun ContentDrawScope.eraseUnborn(result: TextLayoutResult, time: Long) {
        val text = result.layoutInput.text.text
        var index = firstFading
        while (index < length) {
            if (text[index].isWhitespace()) {
                index++
                continue
            }
            val line = result.getLineForOffset(index)
            var end = index + 1
            while (end < length && !text[end].isWhitespace() && result.getLineForOffset(end) == line) end++
            val first = result.getBoundingBox(index)
            val last = result.getBoundingBox(end - 1)
            var left = minOf(first.left, last.left)
            var right = maxOf(first.right, last.right)
            // Take in the gap up to the next word, where an underline or code background may show.
            val next = (end until length).firstOrNull { !text[it].isWhitespace() }
            if (next != null && result.getLineForOffset(next) == line) {
                val box = result.getBoundingBox(next)
                if (box.left >= right) right = box.left else if (box.right <= left) left = box.right
            } else {
                right += 3.dp.toPx()
            }
            val startErase = Color.Black.copy(alpha = 1f - fadeAlpha(time - births[index]))
            val endErase = Color.Black.copy(alpha = 1f - fadeAlpha(time - births[end - 1]))
            val leftToRight = first.left <= last.left
            drawRect(
                brush = Brush.horizontalGradient(
                    listOf(if (leftToRight) startErase else endErase, if (leftToRight) endErase else startErase),
                    startX = left,
                    endX = right,
                ),
                topLeft = Offset(left, result.getLineTop(line)),
                size = Size(right - left, result.getLineBottom(line) - result.getLineTop(line)),
                blendMode = BlendMode.DstOut,
            )
            index = end
        }
    }
}

@Composable
internal fun rememberGlyphFade(reveal: ReplyReveal?): GlyphFade? =
    remember(reveal) { reveal?.let(::GlyphFade) }

internal fun Modifier.glyphFade(fade: GlyphFade?): Modifier =
    if (fade == null) this else drawWithContent { with(fade) { draw() } }

/** Fades in a whole block, such as a code panel or table row, that joins a reply being written. */
@Composable
internal fun Modifier.blockFade(reveal: ReplyReveal?): Modifier {
    val birth = remember(reveal) { reveal?.takeIf { it.animating }?.now }
    if (reveal == null || birth == null) return this
    val done = remember(reveal) { booleanArrayOf(false) }
    return graphicsLayer {
        if (!done[0]) {
            alpha = fadeAlpha(reveal.frame - birth)
            done[0] = alpha >= 1f
        }
    }
}

/** A critically damped spring: starts gently, never overshoots, and keeps its speed when the end moves on. */
internal class FollowSpring {
    private var velocity = 0f

    fun step(distance: Float, seconds: Float): Float {
        val decay = exp(-STIFFNESS * seconds)
        val drift = (STIFFNESS * distance - velocity) * seconds
        val remaining = (distance + drift) * decay
        velocity = (velocity + STIFFNESS * drift) * decay
        return distance - remaining
    }

    private companion object {
        const val STIFFNESS = 8.5f
    }
}

/** Keeps the newest line in view while [following], gliding instead of jumping from line to line. */
internal suspend fun LazyListState.followEnd(following: () -> Boolean) {
    val animationsOff = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
    snapshotFlow { following() && canScrollForward }.collectLatest { needed ->
        if (!needed) return@collectLatest
        val lastIndex = layoutInfo.totalItemsCount - 1
        val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@collectLatest
        if (animationsOff) scrollToItem(lastIndex) else if (lastIndex - lastVisible > 5) animateScrollToItem(lastIndex)
        val spring = FollowSpring()
        var last = 0L
        while (true) {
            withFrameNanos { time ->
                val seconds = if (last == 0L) 0f else ((time - last) / 1e9f).coerceAtMost(0.05f)
                last = time
                val distance = distanceToEnd()
                // Raw, so a finger on the list always wins and taps are not swallowed as "stop scrolling".
                if (distance <= 1f) dispatchRawDelta(1f) else dispatchRawDelta(spring.step(distance, seconds))
            }
        }
    }
}

private fun LazyListState.distanceToEnd(): Float {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return 0f
    val overhang = last.offset + last.size - (info.viewportEndOffset - info.afterContentPadding)
    // Items below the screen are not measured yet, so guess; the guess is replaced as they come in.
    val hidden = info.totalItemsCount - 1 - last.index
    val guess = if (hidden == 0) 0f else info.mainAxisItemSpacing + (hidden - 1) * info.viewportSize.height * 0.12f
    return overhang + guess
}
