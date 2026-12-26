package dev.natter.mobile

import dev.natter.mobile.opencode.OpencodeLiveText
import dev.natter.mobile.opencode.OpencodeMessage
import dev.natter.mobile.opencode.OpencodeMessagePart
import dev.natter.mobile.opencode.withLiveText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyMotionTest {
    private val frame = 1f / 60f

    private fun chunks(text: String): List<String> = buildList {
        var at = 0
        while (at < text.length) {
            val end = nextRevealEnd(text, at, text.length)
            assertTrue("no progress at $at in $text", end > at)
            add(text.substring(at, end))
            at = end
        }
    }

    @Test
    fun wordsAppearWholeAndMarkersNeverAlone() {
        assertEquals(listOf("Hello ", "there ", "you"), chunks("Hello there you"))
        assertEquals(listOf("# Big ", "title\n", "- one\n", "1. two"), chunks("# Big title\n- one\n1. two"))
        assertEquals(listOf("```kotlin\n", "val ", "x\n", "```"), chunks("```kotlin\nval x\n```"))
        assertEquals(listOf("|a|b|\n|--|--|\n", "|1 x|2|\n"), chunks("|a|b|\n|--|--|\n|1 x|2|\n"))
    }

    @Test
    fun textWithoutSpacesStillFlowsAndEmojiStayWhole() {
        assertEquals(listOf("你", "好", "吗"), chunks("你好吗"))
        assertTrue(chunks("x".repeat(100)).all { it.length <= 24 })
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(listOf("x".repeat(23) + family), chunks("x".repeat(23) + family))
    }

    @Test
    fun unfinishedEndIsHeldBack() {
        fun shown(text: String) = text.substring(0, revealLimit(text))
        assertEquals("Hello ", shown("Hello wor"))
        assertEquals("Hi\n", shown("Hi\n- "))
        assertEquals("Hi\n", shown("Hi\n```kot"))
        assertEquals("Hi\n", shown("Hi\n| a | b |\n"))
        assertEquals("Hi\n", shown("Hi\n| a | b |\n|--"))
        assertEquals("Hi\n| a |\n|---|\n", shown("Hi\n| a |\n|---|\n| 1"))
    }

    @Test
    fun openMarkdownIsDrawnAsIfClosed() {
        assertEquals("a **bold te** ", closeOpenMarkdown("a **bold te "))
        assertEquals("a **bold**", closeOpenMarkdown("a **bold*"))
        assertEquals("**done** and `co`", closeOpenMarkdown("**done** and `co"))
        assertEquals("a ", closeOpenMarkdown("a **"))
        assertEquals("see docs", closeOpenMarkdown("see [docs](https://exa"))
        assertEquals("2 * 3 and 4*5", closeOpenMarkdown("2 * 3 and 4*5"))
        assertEquals("[a](https://b.c) x", closeOpenMarkdown("[a](https://b.c) x"))
    }

    @Test
    fun burstsBecomeASteadyFlowAndEverythingArrives() {
        val text = "word ".repeat(400)
        val pacer = RevealPacer()
        var shown = 0
        val perTenth = mutableListOf<Int>()
        var atLastTenth = 0
        // A burst of 60 characters every 400 ms is 150 characters per second.
        for (tick in 0 until 60 * 10) {
            val received = minOf(text.length, (tick / 24 + 1) * 60)
            shown = pacer.advance(text, shown, received, live = true, seconds = frame)
            assertTrue(shown <= received)
            if (tick % 6 == 5) {
                perTenth += shown - atLastTenth
                atLastTenth = shown
            }
        }
        val settled = perTenth.drop(20)
        assertTrue("uneven: $settled", settled.min() >= 5 && settled.max() <= 30)

        var ticks = 0
        while (shown < text.length) {
            shown = pacer.advance(text, shown, text.length, live = false, seconds = frame)
            ticks++
        }
        assertTrue("finishing took $ticks frames", ticks < 60 * 2)
    }

    @Test
    fun followingGlidesToTheEndWithoutOvershoot() {
        val spring = FollowSpring()
        var distance = 60f
        var previousStep = 0f
        repeat(90) { tick ->
            val step = spring.step(distance, frame)
            assertTrue(step >= 0f && step <= distance)
            if (tick < 3) assertTrue("starts gently", step >= previousStep && step < 6f)
            previousStep = step
            distance -= step
        }
        assertTrue(distance < 0.5f)
    }

    @Test
    fun liveTextTurnsIntoTheSavedMessageWithoutChanging() {
        val user = OpencodeMessage("u", "user", "hi")
        val live = OpencodeLiveText("a", "All done.")
        val tool = OpencodeMessagePart(type = "tool", name = "bash")
        val first = OpencodeMessagePart(type = "text", text = "Let me look.\n")
        fun text(vararg parts: OpencodeMessagePart) = listOf(
            user,
            OpencodeMessage("a", "assistant", "", parts.toList()),
        ).withLiveText(live).last().text

        assertEquals("All done.", listOf(user).withLiveText(live).last().text)
        assertEquals("Let me look.\n\nAll done.", text(first, tool))
        assertEquals("Let me look.\n\nAll done.", text(first, tool, OpencodeMessagePart(type = "text")))
        assertEquals("Let me look.\n\nAll done.", text(first, tool, OpencodeMessagePart(type = "text", text = "All done.")))
    }
}
