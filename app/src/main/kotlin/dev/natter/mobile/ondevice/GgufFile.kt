package dev.natter.mobile.ondevice

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream

/** What the start of a .gguf file says about the model. */
internal class GgufInfo(val architecture: String, val contextLength: Int, val chatTemplate: String?) {
    val thinking get() = chatTemplate?.contains("enable_thinking") == true
}

private const val BROKEN = "This model file can't be read. Delete it and download it again. (Code: READ)"

/** llama.cpp knows these too, but they turn text into numbers, sound or pictures, so there is nothing to chat with. */
private val NOT_FOR_CHAT = setOf("clip", "wavtokenizer-dec", "t5encoder", "qwen3tts", "pockettts", "moshi", "zonos3", "kokoro", "cohere_asr_v2", "maincoder", "dflash", "gemma4-assistant", "llama-embed")

/** The model families of the llama.cpp release in scripts/fetch-llama-runtime.mjs. Update both together. */
private val LLAMA_ARCHITECTURES = (
    "llama llama4 deci falcon grok gpt2 gptj gptneox mpt baichuan starcoder refact bloom stablelm qwen qwen2 qwen2moe qwen2vl qwen3 qwen3moe qwen3next qwen3vl qwen3vlmoe " +
        "qwen35 qwen35moe qwen4exp phi2 phi3 phimoe plamo plamo2 plamo3 codeshell orion internlm2 minicpm minicpm3 minicpm5_moe gemma gemma2 gemma3 gemma3n gemma4 " +
        "starcoder2 mamba mamba2 maple jamba falcon-h1 xverse command-r cohere2 cohere2moe dbrx olmo olmo2 olmoe muse-glimmer muse-spark openelm arctic deepseek deepseek2 " +
        "deepseek32 deepseek4 deepseek41 chatglm glm4 glm4moe glm-dsa glm5-next bitnet jais jais2 nemotron nemotron_h nemotron_h_moe exaone exaone4 exaone-moe rwkv6 rwkv6qwen2 rwkv7 arwkv7 " +
        "granite granitemoe granitehybrid chameleon plm bailingmoe bailingmoe2 bailingmoe3 dots1 arcee afmoe laguna ernie4_5 ernie4_5-moe hunyuan-moe hunyuan-dense " +
        "smollm3 gpt-oss lfm2 lfm2moe lfm3 smallthinker seed_oss grovemoe apertus minimax-01 minimax-m2 minimax-m3 cogvlm pangu-embedded mistral3 mistral4 mistral-large4 mimo2 " +
        "step35 kimi-linear kimi-k3 kimi-k31 mellum nanbeige flint"
    ).split(' ').toSet()

/** Null when this app can chat with this kind of model, otherwise why not. */
internal fun ggufProblem(architecture: String): String? = when {
    architecture in LLAMA_ARCHITECTURES -> null
    architecture in NOT_FOR_CHAT || "bert" in architecture || "embed" in architecture -> "This isn't a chat model, so it can't be used here. (Code: NOT-CHAT)"
    else -> "This app doesn't know this kind of model yet. (Code: MODEL-TYPE)"
}

/** Reads only the description at the start. The file comes from a stranger, so every length is checked before it is used. */
internal fun readGguf(file: File): GgufInfo = try {
    file.inputStream().buffered(1 shl 16).use { readGguf(it, file.length()) }
} catch (_: EOFException) {
    throw IOException(BROKEN)
}

internal fun readGguf(stream: InputStream, size: Long): GgufInfo {
    val input = DataInputStream(stream)
    var left = size
    fun broken(): Nothing = throw IOException(BROKEN)
    fun take(count: Long) { if (count < 0 || count > left) broken(); left -= count }
    fun int(): Int { take(4); return Integer.reverseBytes(input.readInt()) }
    fun long(): Long { take(8); return java.lang.Long.reverseBytes(input.readLong()) }
    fun skip(count: Long) {
        take(count)
        var rest = count
        while (rest > 0) {
            val skipped = input.skip(rest)
            if (skipped > 0) rest -= skipped else { input.readByte(); rest-- }
        }
    }
    fun text(limit: Int): String? {
        val length = long()
        if (length !in 0..limit) { skip(length); return null }
        take(length)
        return ByteArray(length.toInt()).also(input::readFully).toString(Charsets.UTF_8)
    }
    fun width(type: Int): Long = when (type) { 0, 1, 7 -> 1; 2, 3 -> 2; 4, 5, 6 -> 4; 10, 11, 12 -> 8; else -> broken() }

    if (int() != 0x46554747 || int() !in 2..3) broken()
    long() // number of tensors
    val entries = long()
    if (entries !in 1..100_000) broken()
    val texts = mutableMapOf<String, String>()
    val lengths = mutableMapOf<String, Long>()
    for (entry in 0 until entries) {
        val key = text(65_535) ?: broken()
        when (val type = int()) {
            8 -> text(1 shl 20)?.let { if (key == "general.architecture" || key == "tokenizer.chat_template") texts[key] = it }
            9 -> {
                val inner = int()
                val count = long()
                if (count < 0 || count > left) broken()
                if (inner == 8) repeat(count.toInt()) { skip(long()) } else skip(count * width(inner))
            }
            4, 5 -> int().let { if (key.endsWith(".context_length")) lengths[key] = it.toLong() }
            10, 11 -> long().let { if (key.endsWith(".context_length")) lengths[key] = it }
            else -> skip(width(type))
        }
    }
    val architecture = texts["general.architecture"] ?: broken()
    return GgufInfo(architecture, (lengths["$architecture.context_length"] ?: 0).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), texts["tokenizer.chat_template"])
}
