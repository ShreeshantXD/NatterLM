package dev.natter.mobile

import dev.natter.mobile.integrations.MailAccounts
import dev.natter.mobile.integrations.mailAddresses
import dev.natter.mobile.integrations.mailText
import dev.natter.mobile.integrations.parseClock
import dev.natter.mobile.integrations.parseEventStart
import dev.natter.mobile.integrations.showEventTime
import dev.natter.mobile.tasks.firstRun
import dev.natter.mobile.tasks.nextRun
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolCall
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import dev.natter.mobile.tools.ToolRuntime
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Properties
import javax.mail.Session
import javax.mail.internet.MimeMessage
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginsTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(berlin)
    private fun millis(text: String) = at(text).toInstant().toEpochMilli()

    @Test
    fun clockTimesAreRead() {
        assertEquals(7 to 5, parseClock("7:05"))
        assertEquals(19 to 30, parseClock("7:30 pm"))
        assertEquals(0 to 0, parseClock("12 am"))
        listOf("25:00", "7:61", "13 pm", "7", "soon").forEach { assertNull(it, parseClock(it)) }
    }

    @Test
    fun tasksKeepTheirTimeOfDay() {
        assertEquals(millis("2026-12-28T08:00"), firstRun(LocalTime.of(8, 0), null, at("2026-12-27T09:00")))
        assertEquals(millis("2026-12-27T08:00"), firstRun(LocalTime.of(8, 0), null, at("2026-12-27T07:00")))
        // Clocks go forward on 28 March 2027 in Berlin.
        assertEquals(millis("2027-03-28T08:00"), nextRun(millis("2027-03-27T08:00"), 1_440, millis("2027-03-27T08:03"), berlin))
        assertEquals(millis("2027-01-04T08:00"), nextRun(millis("2026-12-21T08:00"), 10_080, millis("2026-12-28T09:00"), berlin))
        assertEquals(millis("2026-12-27T12:30"), nextRun(millis("2026-12-27T08:30"), 60, millis("2026-12-27T11:45"), berlin))
        // Tried out early: the planned time stays.
        assertEquals(millis("2026-12-28T08:00"), nextRun(millis("2026-12-28T08:00"), 1_440, millis("2026-12-27T09:00"), berlin))
    }

    @Test
    fun eventTimes() {
        assertEquals("Sat 2026-12-19 14:30", showEventTime(parseEventStart("2026-12-19T14:30", berlin).millis, false, berlin))
        val day = parseEventStart("2026-12-19", berlin)
        assertEquals("Sat 2026-12-19 (all day)", showEventTime(day.millis, day.allDay, berlin))
        assertThrows(java.io.IOException::class.java) { parseEventStart("tomorrow", berlin) }
    }

    @Test
    fun mailAddressesAreChecked() {
        assertEquals(listOf("a@b.com", "c.d@e.co.in"), mailAddresses("Ann <a@b.com>, c.d@e.co.in; a@b.com"))
        listOf("ann", "a@b", "a@b.com\nBcc: x@y.com", "a b@c.com").forEach { assertThrows(it, java.io.IOException::class.java) { mailAddresses(it) } }
        assertEquals("imap.gmail.com" to "smtp.gmail.com", MailAccounts.servers("me@Gmail.com"))
        assertNull(MailAccounts.servers("me@outlook.com"))
    }

    @Test
    fun mailTextIsReadFromItsParts() {
        val raw = listOf(
            "From: a@b.com", "Subject: =?UTF-8?Q?Caf=C3=A9?=", "MIME-Version: 1.0", "Content-Type: multipart/mixed; boundary=X", "", "--X",
            "Content-Type: multipart/alternative; boundary=Y", "", "--Y", "Content-Type: text/html; charset=utf-8", "Content-Transfer-Encoding: quoted-printable", "",
            "<style>p{}</style><p>Hello caf=C3=A9</p><p>Second</p>", "--Y--", "--X", "Content-Type: application/pdf; name=\"bill.pdf\"", "Content-Disposition: attachment; filename=\"bill.pdf\"", "", "x", "--X--", "",
        ).joinToString("\r\n")
        val message = MimeMessage(Session.getInstance(Properties()), raw.byteInputStream())
        val (text, files) = mailText(message)
        assertEquals("Café", message.subject)
        assertEquals("Hello café\nSecond", text.replace("\n\n", "\n"))
        assertEquals(listOf("bill.pdf"), files)
    }

    private class Fake(override val name: String, override val privateContent: Boolean = false, override val outsideContent: Boolean = false, override val sendsOut: Boolean = false) : Tool {
        override val description = ""
        override val inputSchema = JSONObject("""{"type":"object","properties":{}}""")
        override val permission = ToolPermission.ALLOW
        override suspend fun execute(context: ToolContext, arguments: JSONObject) = "ok"
    }

    @Test
    fun nothingPrivateLeavesWithoutAskingAfterReadingAnEmail() = runBlocking {
        val asked = mutableListOf<String>()
        val runtime = ToolRuntime(listOf(Fake("email_read", privateContent = true, outsideContent = true), Fake("web_fetch", outsideContent = true, sendsOut = true)), { tool, _, _ -> asked += tool.name; false })
        suspend fun call(name: String) = runtime.execute(ToolContext("test"), ToolCall("1", name, "{}")).isError
        assertFalse(call("web_fetch"))
        assertFalse(call("web_fetch"))
        assertFalse(call("email_read"))
        assertTrue(call("web_fetch"))
        assertEquals(listOf("web_fetch"), asked)
    }
}
