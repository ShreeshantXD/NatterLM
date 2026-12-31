package dev.natter.mobile.ondevice

import dev.natter.mobile.ChatTurn
import dev.natter.mobile.tools.Tool
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A short prompt, because a phone reads every word slowly. Only the date, so the text stays the same between messages. */
internal fun phoneSystemPrompt(tools: Boolean, extras: List<String>, today: LocalDate = LocalDate.now()): String = buildString {
    append("You are NatterLM, an assistant on the user's phone. Reply clearly and briefly. Today is ")
    append(today.format(DateTimeFormatter.ofPattern("EEEE, yyyy-MM-dd", Locale.ENGLISH))).append('.')
    if (tools) append(" Answer questions and write texts yourself. Use a tool only when the message needs one, and say something is done only if the tool result says so.")
    extras.filter(String::isNotBlank).forEach { append("\n\n").append(it.trim()) }
}

/** Small models handle a few tools with one or two inputs well, and tools with more inputs badly. */
internal fun simpleTools(tools: List<Tool>): List<Tool> =
    tools.filter { (it.inputSchema.optJSONObject("properties")?.length() ?: 0) <= 2 }.take(4)

/** On the high side, so a trimmed chat really fits: about 3 letters a token, and one token for each sign outside English. */
internal fun roughTokens(text: String): Int {
    val plain = text.count { it.code < 128 }
    return plain / 3 + (text.length - plain) + 8
}

private fun roughTokens(turn: ChatTurn) = roughTokens(turn.content) + turn.toolCalls.sumOf { roughTokens(it.name + it.arguments) }

/**
 * Leaves out the oldest messages until the rest fits [budget] tokens. The system text and everything from the last
 * user message on always stay; if those alone are too long, the longest of them are shortened in the middle.
 */
internal fun fitTurns(turns: List<ChatTurn>, budget: Int): List<ChatTurn> {
    val system = turns.filter { it.role == "system" }
    val talk = turns.filter { it.role != "system" }
    val current = talk.subList(talk.indexOfLast { it.role == "user" }.coerceAtLeast(0), talk.size)
    val must = (system + current).toMutableList()
    var spare = budget - must.sumOf(::roughTokens)
    while (spare < 0) {
        val longest = must.indices.maxBy { roughTokens(must[it].content) }
        val text = must[longest].content
        if (text.length < 200) break
        val keep = maxOf(100, minOf(text.length * 3 / 4, text.length + spare))
        must[longest] = must[longest].copy(content = text.take(keep * 2 / 3) + "\n[…]\n" + text.takeLast(keep / 3))
        spare = budget - must.sumOf(::roughTokens)
    }
    val older = talk.dropLast(current.size).takeLastWhile { turn -> (spare - roughTokens(turn)).also { if (it >= 0) spare = it } >= 0 }
        // A chat has to start with the user, not with half an exchange.
        .dropWhile { it.role != "user" }
    return must.take(system.size) + older + must.drop(system.size)
}
