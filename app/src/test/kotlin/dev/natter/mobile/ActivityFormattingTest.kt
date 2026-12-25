package dev.natter.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class ActivityFormattingTest {

    @Test
    fun elapsedUsesSecondsUnderAMinute() {
        assertEquals("0s", formatActivityElapsed(0))
        assertEquals("1s", formatActivityElapsed(1))
        assertEquals("59s", formatActivityElapsed(59))
    }

    @Test
    fun elapsedUsesMinutesAndSecondsFromOneMinute() {
        assertEquals("1m 0s", formatActivityElapsed(60))
        assertEquals("1m 30s", formatActivityElapsed(90))
        assertEquals("2m 5s", formatActivityElapsed(125))
        assertEquals("10m 0s", formatActivityElapsed(600))
    }

    @Test
    fun completedHeaderFormatsMinutesWhenOverAMinute() {
        assertEquals("Worked for 1m 30s · 2 tools", formatCompletedActivityHeader(90, 2))
        assertEquals("Worked for 45s · 1 tool", formatCompletedActivityHeader(45, 1))
    }

    @Test
    fun completedHeaderHandlesZeroElapsedAndToolCounts() {
        assertEquals("Worked for 1m 0s", formatCompletedActivityHeader(60, 0))
        assertEquals("Used 1 tool", formatCompletedActivityHeader(0, 1))
        assertEquals("Used 3 tools", formatCompletedActivityHeader(0, 3))
        assertEquals("Finished", formatCompletedActivityHeader(0, 0))
    }

    @Test
    fun savedChatKeepsTheModelThatAnswered() {
        val answered = listOf(ChatMessage("user", "hi"), ChatMessage("assistant", "hello", model = "gemini"))
        assertEquals("gemini", savedChatModel(answered, "qwen"))
        assertEquals("qwen", savedChatModel(answered.take(1), "qwen"))
    }
}
