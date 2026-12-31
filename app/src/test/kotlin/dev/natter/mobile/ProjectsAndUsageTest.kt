package dev.natter.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ProjectsAndUsageTest {
    @Test
    fun folderNamesAreReadable() {
        assertEquals("Notes", folderName("primary:Documents/Notes"))
        assertEquals("Notes", folderName("tree/primary:Notes/"))
        assertEquals("Whole storage", folderName("primary:"))
        assertEquals("Whole storage", folderName(null))
    }

    @Test
    fun usageIsAddedUpPerLocalDay() {
        val zone = ZoneId.of("Asia/Kolkata")
        fun entry(hour: Int, day: Int, prompt: Int, chars: Int) =
            TokenUsageEntry(0, "c", "m", prompt, chars, ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli())
        // 01:00 in India is still the day before in UTC.
        val days = usageByDay(listOf(entry(1, 30, 100, 40), entry(23, 30, 0, 400), entry(1, 31, 5, 3)), zone)
        assertEquals(mapOf(LocalDate.of(2026, 12, 30) to 210L, LocalDate.of(2026, 12, 31) to 5L), days)
    }
}
