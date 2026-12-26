package dev.natter.mobile.opencode

import org.json.JSONObject

/** Commands the app runs itself: the phone versions of what the NatterCode terminal offers. The runtime adds its own, such as /init. */
internal val APP_COMMANDS = listOf(
    OpencodeCommand("new", "Start a new session", instant = true),
    OpencodeCommand("sessions", "Open another session", instant = true),
    OpencodeCommand("undo", "Take back the last message and its file changes", instant = true),
    OpencodeCommand("redo", "Bring back what you undid", instant = true),
    OpencodeCommand("timeline", "Go back to an earlier message", instant = true),
    OpencodeCommand("fork", "Copy this session and continue in the copy", instant = true),
    OpencodeCommand("compact", "Summarise older messages to free context", instant = true),
    OpencodeCommand("context", "See how much context is used", instant = true),
    OpencodeCommand("diff", "See what changed in the files", instant = true),
    OpencodeCommand("btw", "Ask a side question that stays out of the session"),
    OpencodeCommand("terminal", "Run a command yourself, for example /terminal ls"),
    OpencodeCommand("rename", "Rename this session"),
    OpencodeCommand("copy", "Copy the whole session", instant = true),
    OpencodeCommand("export", "Share the session as a file", instant = true),
    OpencodeCommand("editor", "Write in a large text box", instant = true),
    OpencodeCommand("models", "Choose a model", instant = true),
    OpencodeCommand("thinking", "Choose how long the model thinks", instant = true),
    OpencodeCommand("agents", "Switch between Build and Plan", instant = true),
    OpencodeCommand("connect", "Add an API provider", instant = true),
    OpencodeCommand("plugins", "Add and remove plugins", instant = true),
    OpencodeCommand("mcps", "Connect MCP servers", instant = true),
    OpencodeCommand("skills", "Use a skill", instant = true),
    OpencodeCommand("open", "Open another project", instant = true),
    OpencodeCommand("files", "See the files in this project", instant = true),
    OpencodeCommand("storage", "See and free storage", instant = true),
    OpencodeCommand("stats", "Tokens and sessions so far", instant = true),
    OpencodeCommand("status", "What is running and connected", instant = true),
    OpencodeCommand("settings", "NatterCode settings", instant = true),
    OpencodeCommand("reload", "Read models, plugins and settings again", instant = true),
    OpencodeCommand("restart", "Restart the runtime", instant = true),
    OpencodeCommand("debug", "Show the runtime log", instant = true),
    OpencodeCommand("help", "All commands", instant = true),
    OpencodeCommand("exit", "Back to Chat", instant = true),
)

private val OTHER_NAMES = mapOf(
    "clear" to "new", "resume" to "sessions", "continue" to "sessions", "usage" to "stats", "variants" to "thinking", "effort" to "thinking", "summarize" to "compact",
    "projects" to "open", "project" to "open", "cd" to "open", "mcp" to "mcps", "model" to "models", "agent" to "agents", "plugin" to "plugins", "skill" to "skills", "shell" to "terminal",
    "quit" to "exit", "q" to "exit", "share" to "export", "logs" to "debug", "commands" to "help",
)

/** Terminal commands that have no meaning on a phone, and what to do instead. */
internal val DESKTOP_COMMANDS = mapOf(
    "themes" to "NatterCode follows the look you choose in Chat, under Settings and Appearance.",
    "update" to "The runtime is part of NatterLM and is updated with the app.",
    "pair" to "Pairing connects a computer's terminal. On the phone, NatterCode already runs here.",
    "web" to "NatterCode already runs in this app, so there is no web page to open.",
    "highlights" to "Release highlights are only in the desktop version.",
    "worktrees" to "Ask the agent to make a Git worktree, or use /terminal git worktree list.",
)

internal fun appCommand(name: String): OpencodeCommand? {
    val wanted = name.lowercase().let { OTHER_NAMES[it] ?: it }
    return APP_COMMANDS.firstOrNull { it.name == wanted }
}

/** Commands that fit what was typed: names first, then other names people know, then descriptions. */
internal fun matchingCommands(all: List<OpencodeCommand>, typed: String): List<OpencodeCommand> {
    val query = typed.lowercase()
    val other = OTHER_NAMES.filterKeys { it.startsWith(query) }.values.toSet()
    return (all.filter { it.name.startsWith(query, true) } + all.filter { it.name in other } + if (query.length < 3) emptyList() else all.filter { it.description.contains(query, true) }).distinctBy { it.name }
}

/** The session as Markdown, for copying and sharing. */
internal fun sessionMarkdown(title: String, messages: List<OpencodeMessage>): String = buildString {
    append("# ").append(title).append('\n')
    messages.forEach { message ->
        val tools = message.parts.filter { it.type == "tool" }
        if (message.text.isBlank() && tools.isEmpty() && message.error.isBlank()) return@forEach
        append(if (message.role == "user") "\n## You\n\n" else if (message.role == "note") "\n" else "\n## NatterCode\n\n")
        tools.forEach { append("- ").append(it.name).append(": `").append(toolInputSummary(it.input).replace('`', '\'')).append("`\n") }
        if (tools.isNotEmpty() && message.text.isNotBlank()) append('\n')
        if (message.text.isNotBlank()) append(message.text).append('\n')
        if (message.error.isNotBlank()) append("Error: ").append(message.error).append('\n')
    }
}

/** A name for a session, taken from its first message. */
internal fun sessionTitle(prompt: String): String {
    val line = prompt.lineSequence().map { it.trim().trimStart('#', '-', '*', ' ') }.firstOrNull { it.isNotEmpty() } ?: return "New session"
    if (line.length <= 48) return line
    return line.take(48).substringBeforeLast(' ').trimEnd(',', '.', ':', ';') + "…"
}

/** Tokens in use, taken from the last reply. Null before the first one and right after a summary, when nobody knows yet. */
internal fun contextInUse(messages: List<OpencodeMessage>): Int? =
    messages.lastOrNull { it.tokens > 0 || it.role == "note" }?.tokens?.takeIf { it > 0 }

internal fun diffMarkdown(reply: JSONObject): String {
    val files = reply.optJSONArray("data").objects()
    if (files.isEmpty()) return "No files changed in this session."
    return files.joinToString("\n\n") { file ->
        val patch = file.optString("patch").lines().dropWhile { !it.startsWith("@@") }
        "**${file.optString("file")}**  +${file.optInt("additions")} −${file.optInt("deletions")}\n```diff\n" + patch.take(200).joinToString("\n") + (if (patch.size > 200) "\n… ${patch.size - 200} more lines" else "") + "\n```"
    }
}

internal fun statsMarkdown(stats: JSONObject): String {
    fun number(value: Int) = "%,d".format(value)
    val models = stats.optJSONArray("models").objects().sortedByDescending { messageTokens(it.optJSONObject("tokens")) }
    val cost = stats.optDouble("cost", 0.0)
    return buildString {
        append("- **Sessions:** ").append(number(stats.optInt("sessions"))).append("\n- **Messages sent:** ").append(number(stats.optInt("prompts")))
        append("\n- **Tokens:** ").append(number(messageTokens(stats.optJSONObject("tokens")))).append("\n- **Active days:** ").append(stats.optInt("activeDays"))
        append(" (").append(stats.optInt("streak")).append(" in a row)")
        if (cost > 0) append("\n- **Cost:** $").append("%.2f".format(cost))
        if (models.isNotEmpty()) append("\n\n| Model | Steps | Tokens |\n|---|---|---|\n").append(
            models.take(12).joinToString("\n") { "| ${it.optJSONObject("model")?.optString("id")} | ${number(it.optInt("steps"))} | ${number(messageTokens(it.optJSONObject("tokens")))} |" },
        )
    }
}
