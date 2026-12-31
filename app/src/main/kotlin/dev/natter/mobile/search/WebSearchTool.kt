package dev.natter.mobile.search

import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import org.json.JSONObject

/** Adapter lets agent/runtime use the same search provider used by normal-chat search. */
class WebSearchTool(
    private val provider: SearchProvider,
    private val onSource: suspend (title: String, url: String) -> Unit = { _, _ -> },
) : Tool {
    override val name = "web_search"
    override val description = "Search the public web for recent or live information. Search terms are sent to ${provider.name}."
    override val permission = ToolPermission.ALLOW
    override val outsideContent = true
    override val sendsOut = true

    override fun describeApproval(context: ToolContext, arguments: JSONObject) =
        ToolApprovalRequest(name, "Search the web for this?", "Natter asks because this reply also read your private information.", arguments.optString("query"))

    override val inputSchema = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("query", JSONObject().put("type", "string").put("description", "A concise search query")))
        .put("required", org.json.JSONArray().put("query"))

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val response = provider.search(arguments.getString("query"), incognito = context.incognito)
        response.results.forEach { result -> onSource(result.title, result.url) }
        return response.results.mapIndexed { index, result ->
            "${index + 1}. ${result.title}\n${result.url}\n${result.snippet}"
        }.joinToString("\n\n")
    }
}
