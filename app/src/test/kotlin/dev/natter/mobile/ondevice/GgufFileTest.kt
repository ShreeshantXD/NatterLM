package dev.natter.mobile.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GgufFileTest {
    private class Writer {
        val out = ByteArrayOutputStream()
        fun int(value: Int) = apply { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()) }
        fun long(value: Long) = apply { out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()) }
        fun text(value: String) = apply { long(value.length.toLong()); out.write(value.toByteArray()) }
    }

    private fun header(entries: Long) = Writer().int(0x46554747).int(3).long(0).long(entries)

    private fun read(writer: Writer): GgufInfo {
        val file = File.createTempFile("model", ".gguf")
        try {
            file.writeBytes(writer.out.toByteArray())
            return readGguf(file)
        } finally {
            file.delete()
        }
    }

    @Test
    fun readsWhatTheAppNeedsAndSkipsTheRest() {
        val info = read(
            header(5).text("general.architecture").int(8).text("qwen3")
                .text("tokenizer.ggml.tokens").int(9).int(8).long(2).text("a").text("bc")
                .text("tokenizer.ggml.scores").int(9).int(6).long(3).int(1).int(2).int(3)
                .text("qwen3.context_length").int(4).int(40_960)
                .text("tokenizer.chat_template").int(8).text("{% if enable_thinking %}"),
        )
        assertEquals("qwen3", info.architecture)
        assertEquals(40_960, info.contextLength)
        assertTrue(info.thinking)
        assertEquals(4_096, LlamaServer.contextTokens(info))
    }

    @Test
    fun brokenFilesAreRefusedWithoutReadingTooMuch() {
        listOf(
            Writer().text("not a model"),
            Writer().int(0x46554747),
            header(Long.MAX_VALUE),
            header(1).long(Long.MAX_VALUE),
            header(1).text("k").int(9).int(8).long(Long.MAX_VALUE),
            header(1).text("k").int(9).int(9).long(1),
            header(1).text("k").int(8).long(-5),
            header(1).text("k").int(4).int(1),
        ).forEach { assertThrows(IOException::class.java) { read(it) } }
    }

    @Test
    fun onlyChatModelsAreOffered() {
        assertNull(ggufProblem("gemma4"))
        listOf("clip", "nomic-bert", "gemma-embedding", "something-new").forEach { assertNotNull(it, ggufProblem(it)) }
    }
}
