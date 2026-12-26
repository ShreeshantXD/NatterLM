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

    @Test
    fun replySummaryFitsOnOneLine() {
        fun step(kind: ActivityStepKind, title: String) = ChatActivityStep(kind = kind, title = title)
        val thought = step(ActivityStepKind.THINKING, "Thinking")
        val search = step(ActivityStepKind.TOOL, "web_search")
        val fetch = step(ActivityStepKind.TOOL, "web_fetch")
        assertEquals("Thought for 8s · 2 searches · 1 tool", formatReplySummary(8, listOf(thought, search, search, fetch)))
        assertEquals("Thought · 1 search", formatReplySummary(0, listOf(thought, search)))
        assertEquals("1 tool", formatReplySummary(0, listOf(fetch)))
        assertEquals("Finished", formatReplySummary(0, emptyList()))
    }

    @Test
    fun historyIsGroupedByCalendarDay() {
        val zone = java.time.ZoneOffset.UTC
        fun at(text: String) = java.time.Instant.parse(text).toEpochMilli()
        fun entry(id: String, time: String) = HistoryEntry(id, id, id, at(time))
        val groups = historyGroups(
            listOf(
                entry("old", "2026-12-19T23:00:00Z"),
                entry("late last night", "2026-12-25T23:59:00Z"),
                entry("this morning", "2026-12-26T00:01:00Z"),
                entry("week", "2026-12-20T00:00:00Z"),
            ),
            now = at("2026-12-26T08:00:00Z"),
            zone = zone,
        )
        assertEquals(
            listOf("Today" to listOf("this morning"), "Yesterday" to listOf("late last night"), "Last 7 days" to listOf("week"), "Earlier" to listOf("old")),
            groups.map { (name, rows) -> name to rows.map { it.id } },
        )
    }

    @Test
    fun finishedDocumentStepsNameTheirFile() {
        fun step(title: String, note: String, status: ActivityStepStatus = ActivityStepStatus.DONE) = ChatActivityStep(kind = ActivityStepKind.TOOL, title = title, note = note, status = status)
        assertEquals("plan (1).pdf", savedDocumentName(step("create_document", "Saved plan (1).pdf (85 KB) in Downloads/Natter.")))
        assertEquals("old.md", savedDocumentName(step("create_document", "Created old.md (120 bytes). Saved to Downloads/Natter/old.md.")))
        assertEquals(null, savedDocumentName(step("edit_document", "Permission denied by user.", ActivityStepStatus.ERROR)))
        assertEquals("Thought for 3s · 1 tool · Memory updated", formatReplySummary(3, listOf(step("create_document", ""), step("memory", ""))))
    }
}
