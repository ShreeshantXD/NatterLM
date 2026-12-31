package dev.natter.mobile.ondevice

import dev.natter.mobile.ChatTurn
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Headers.Companion.headersOf
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class PhoneModelsTest {
    @Test
    fun starterListIsCompleteAndUsable() {
        val models = parseStarterModels(File("src/main/assets/starter-models.json").readText())
        assertEquals(4, models.size)
        models.forEach {
            assertEquals(PhoneEngine.LITERT, PhoneEngine.forFile(it.file))
            assertTrue(isHuggingFaceHost(it.url.toHttpUrl()))
            assertEquals(40, it.commit.length)
            assertEquals(64, it.sha256.length)
            assertTrue(it.bytes > 100_000_000)
        }
    }

    @Test
    fun engineIsChosenByFileType() {
        assertEquals(PhoneEngine.LITERT, PhoneEngine.forFile("Model.LiteRTLM"))
        assertNull(PhoneEngine.forFile("model.litertlm.part"))
        assertEquals(PhoneEngine.GGUF, PhoneEngine.forFile("model.Q4_K_M.gguf"))
        assertNull(PhoneEngine.forFile("model.gguf.part"))
    }

    @Test
    fun onlyHuggingFaceHostsAreAllowed() {
        listOf("https://huggingface.co/a", "https://us.aws.cdn.hf.co/a", "https://cdn-lfs.huggingface.co/a").forEach { assertTrue(it, isHuggingFaceHost(it.toHttpUrl())) }
        listOf("http://huggingface.co/a", "https://huggingface.co.evil.com/a", "https://evilhf.co/a", "https://127.0.0.1/a").forEach { assertFalse(it, isHuggingFaceHost(it.toHttpUrl())) }
    }

    @Test
    fun memoryLabelAllowsForWhatAndroidKeeps() {
        val gib = 1L shl 30
        assertTrue(hasMemoryFor(8, (7.3 * gib).toLong()))
        assertFalse(hasMemoryFor(8, (5.6 * gib).toLong()))
    }

    @Test
    fun downloadContinuesWhereItStoppedAndIsChecked() {
        val whole = ByteArray(300_000) { (it % 251).toByte() }
        val ranges = mutableListOf<String?>()
        val client = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val request = chain.request()
            fun reply(code: Int, body: ByteArray, vararg header: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("x").headers(headersOf(*header)).body(body.toResponseBody()).build()
            when (request.url.encodedPath) {
                "/go" -> reply(302, ByteArray(0), "Location", "https://cdn.hf.co/file")
                "/elsewhere" -> reply(302, ByteArray(0), "Location", "https://example.com/file")
                "/file" -> {
                    val from = request.header("Range").also(ranges::add)?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
                    if (from == null) reply(200, whole)
                    else reply(206, whole.copyOfRange(from, whole.size), "Content-Range", "bytes $from-${whole.lastIndex}/${whole.size}")
                }
                "/ignores-range" -> reply(200, whole)
                else -> reply(404, ByteArray(0))
            }
        }.build()
        val part = File.createTempFile("model", ".part")
        try {
            fun fetch(path: String, total: Long = whole.size.toLong()) = runBlocking { fetchRest(client, "https://huggingface.co$path", part, total) {} }
            part.writeBytes(whole.copyOf(120_000))
            fetch("/go")
            assertEquals(listOf<String?>("bytes=120000-"), ranges)
            assertArrayEquals(whole, part.readBytes())
            val sha = MessageDigest.getInstance("SHA-256").digest(whole).joinToString("") { "%02x".format(it) }
            assertTrue(isIntact(part, whole.size.toLong(), sha))
            assertFalse(isIntact(part, whole.size.toLong(), "0".repeat(64)))
            assertFalse(isIntact(part, whole.size + 1L, null))
            part.writeBytes(ByteArray(50_000))
            fetch("/ignores-range")
            assertArrayEquals(whole, part.readBytes())
            part.writeBytes(ByteArray(0))
            assertThrows(DownloadRefused::class.java) { fetch("/file", total = 1_000) }
            assertThrows(DownloadRefused::class.java) { fetch("/elsewhere") }
            assertThrows(DownloadRefused::class.java) { fetch("/missing") }
        } finally {
            part.delete()
        }
    }

    @Test
    fun oldMessagesAreLeftOutButTheQuestionStays() {
        fun words(count: Int) = "word ".repeat(count)
        val turns = listOf(
            ChatTurn("system", "Be brief."), ChatTurn("user", words(400)), ChatTurn("assistant", words(400)),
            ChatTurn("user", "Second question"), ChatTurn("assistant", "Second answer"), ChatTurn("user", "Last question"),
        )
        assertEquals(turns, fitTurns(turns, 10_000))
        assertEquals(listOf("Be brief.", "Second question", "Second answer", "Last question"), fitTurns(turns, 500).map { it.content })
        val long = fitTurns(listOf(ChatTurn("system", "Be brief."), ChatTurn("user", "START " + words(5_000) + " END")), 1_000)
        assertTrue(long.sumOf { roughTokens(it.content) } <= 1_000)
        assertTrue(long.last().content.startsWith("START") && long.last().content.endsWith("END"))
        assertEquals("Be brief.", long.first().content)
    }
}
