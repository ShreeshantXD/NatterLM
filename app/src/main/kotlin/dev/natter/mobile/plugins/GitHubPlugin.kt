package dev.natter.mobile.plugins

import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit

data class GitHubRepoSummary(
    val fullName: String,
    val description: String,
    val privateRepo: Boolean,
    val stars: Int,
    val defaultBranch: String,
    val htmlUrl: String,
)

class GitHubApiClient(
    private val tokenProvider: () -> String,
    private val baseUrl: String = "https://api.github.com",
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun verifyAccount(): String = withContext(Dispatchers.IO) {
        val token = tokenProvider().trim()
        require(token.isNotBlank()) { "Add a GitHub Personal Access Token first." }
        val json = getJson("$baseUrl/user")
        val login = json.optString("login").takeIf { !json.isNull("login") }.orEmpty()
        val name = json.optString("name").takeIf { !json.isNull("name") }.orEmpty()
        if (name.isNotBlank()) "$name (@$login)" else "@$login"
    }

    suspend fun listRepos(query: String = ""): List<GitHubRepoSummary> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        val token = tokenProvider().trim()
        val items = if (clean.isNotBlank()) {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val root = getJson("$baseUrl/search/repositories?q=$encoded&per_page=12")
            root.optJSONArray("items") ?: JSONArray()
        } else {
            require(token.isNotBlank()) { "Provide a search query or configure a GitHub token to list your repositories." }
            getJsonArray("$baseUrl/user/repos?sort=updated&per_page=15")
        }
        buildList {
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                add(
                    GitHubRepoSummary(
                        fullName = item.optString("full_name"),
                        description = if (item.isNull("description")) "" else item.optString("description"),
                        privateRepo = item.optBoolean("private", false),
                        stars = item.optInt("stargazers_count", 0),
                        defaultBranch = item.optString("default_branch").ifBlank { "main" },
                        htmlUrl = item.optString("html_url"),
                    ),
                )
            }
        }
    }

    suspend fun readRepoContent(repo: String, path: String = "", ref: String = ""): String = withContext(Dispatchers.IO) {
        val cleanRepo = validateRepoSlug(repo)
        val cleanPath = path.trim().trimStart('/')
        val encodedPath = cleanPath.split('/').filter { it.isNotEmpty() }
            .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val refQuery = ref.trim().takeIf { it.isNotEmpty() }?.let { "?ref=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
        val url = if (encodedPath.isEmpty()) "$baseUrl/repos/$cleanRepo/contents$refQuery"
        else "$baseUrl/repos/$cleanRepo/contents/$encodedPath$refQuery"

        val body = executeRequest(request(url).get().build())
        val trimmed = body.trim()
        if (trimmed.startsWith("[")) {
            val array = JSONArray(trimmed)
            return@withContext buildString {
                appendLine("Directory $cleanRepo/${cleanPath.ifEmpty { "" }}:")
                for (i in 0 until array.length()) {
                    val entry = array.optJSONObject(i) ?: continue
                    val type = entry.optString("type")
                    val entryPath = entry.optString("path")
                    appendLine(if (type == "dir") "- $entryPath/" else "- $entryPath (${entry.optInt("size")} bytes)")
                }
            }.trim()
        }
        val obj = JSONObject(trimmed)
        val encoding = obj.optString("encoding")
        val content = obj.optString("content").replace("\n", "")
        val decoded = if (encoding == "base64" && content.isNotBlank()) {
            String(Base64.getDecoder().decode(content), Charsets.UTF_8)
        } else {
            obj.optString("download_url")
        }
        "File: $cleanRepo/${obj.optString("path")}\n\n${decoded.take(24_000)}"
    }

    suspend fun listIssues(repo: String, state: String = "open"): String = withContext(Dispatchers.IO) {
        val cleanRepo = validateRepoSlug(repo)
        val cleanState = if (state.lowercase() in setOf("open", "closed", "all")) state.lowercase() else "open"
        val items = getJsonArray("$baseUrl/repos/$cleanRepo/issues?state=$cleanState&per_page=15")
        if (items.length() == 0) return@withContext "No $cleanState issues or PRs in $cleanRepo."
        buildString {
            for (i in 0 until items.length()) {
                val issue = items.optJSONObject(i) ?: continue
                val kind = if (issue.has("pull_request")) "PR" else "Issue"
                val number = issue.optInt("number")
                val title = issue.optString("title")
                val user = issue.optJSONObject("user")?.optString("login").orEmpty()
                val issueState = issue.optString("state")
                appendLine("#$number [$kind · $issueState] $title (by @$user)")
            }
        }.trim()
    }

    suspend fun createIssue(repo: String, title: String, body: String): String = withContext(Dispatchers.IO) {
        require(tokenProvider().isNotBlank()) { "GitHub token is required to create issues." }
        val cleanRepo = validateRepoSlug(repo)
        val payload = JSONObject().put("title", title.trim()).put("body", body.trim())
        val raw = executeRequest(
            request("$baseUrl/repos/$cleanRepo/issues")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build(),
        )
        val created = JSONObject(raw)
        "Created issue #${created.optInt("number")}: ${created.optString("html_url")}"
    }

    suspend fun commentIssue(repo: String, issueNumber: Int, body: String): String = withContext(Dispatchers.IO) {
        require(tokenProvider().isNotBlank()) { "GitHub token is required to post comments." }
        require(issueNumber > 0) { "Issue number must be positive." }
        val cleanRepo = validateRepoSlug(repo)
        val payload = JSONObject().put("body", body.trim())
        val raw = executeRequest(
            request("$baseUrl/repos/$cleanRepo/issues/$issueNumber/comments")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build(),
        )
        val created = JSONObject(raw)
        "Posted comment on #$issueNumber: ${created.optString("html_url")}"
    }

    private fun getJson(url: String): JSONObject = JSONObject(executeRequest(request(url).get().build()))

    private fun getJsonArray(url: String): JSONArray = JSONArray(executeRequest(request(url).get().build()))

    private fun request(url: String): Request.Builder {
        val token = tokenProvider().trim()
        return Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "NatterLM-Android")
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
    }

    private fun executeRequest(request: Request): String {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(body).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: "HTTP ${response.code}"
                throw IOException("GitHub API error (${response.code}): $message")
            }
            return body
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val REPO_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

        internal fun validateRepoSlug(raw: String): String {
            val clean = raw.trim().removePrefix("https://github.com/").trim('/')
            require(REPO_REGEX.matches(clean)) { "Repository must be in 'owner/repo' format." }
            return clean
        }
    }
}

class GitHubListReposTool(private val api: GitHubApiClient) : Tool {
    override val name = "github_list_repos"
    override val description = "List your GitHub repositories or search public GitHub repositories by query."
    override val permission = ToolPermission.ALLOW
    override val outsideContent = true
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "Optional search query; omit to list authenticated user's repos")),
        )

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val query = arguments.optString("query").takeIf { !arguments.isNull("query") }.orEmpty()
        val repos = api.listRepos(query)
        if (repos.isEmpty()) return "No repositories found."
        return repos.joinToString("\n") { repo ->
            val vis = if (repo.privateRepo) "private" else "public"
            "${repo.fullName} [$vis, ★${repo.stars}, branch:${repo.defaultBranch}] — ${repo.description.take(120)}\n${repo.htmlUrl}"
        }
    }
}

class GitHubReadFileTool(private val api: GitHubApiClient) : Tool {
    override val name = "github_read_file"
    override val description = "Read a file or list a directory in a GitHub repository (owner/repo)."
    override val permission = ToolPermission.ALLOW
    override val outsideContent = true
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("repo", JSONObject().put("type", "string").put("description", "Repository in owner/repo format"))
                .put("path", JSONObject().put("type", "string").put("description", "File or directory path inside repo (optional for root)"))
                .put("ref", JSONObject().put("type", "string").put("description", "Optional branch, tag, or SHA")),
        )
        .put("required", JSONArray().put("repo"))

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val repo = arguments.getString("repo")
        val path = arguments.optString("path").takeIf { !arguments.isNull("path") }.orEmpty()
        val ref = arguments.optString("ref").takeIf { !arguments.isNull("ref") }.orEmpty()
        return api.readRepoContent(repo, path, ref)
    }
}

class GitHubListIssuesTool(private val api: GitHubApiClient) : Tool {
    override val name = "github_list_issues"
    override val description = "List issues and pull requests in a GitHub repository (owner/repo)."
    override val permission = ToolPermission.ALLOW
    override val outsideContent = true
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("repo", JSONObject().put("type", "string").put("description", "Repository in owner/repo format"))
                .put("state", JSONObject().put("type", "string").put("description", "open, closed, or all (default open)")),
        )
        .put("required", JSONArray().put("repo"))

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val repo = arguments.getString("repo")
        val state = arguments.optString("state").takeIf { !arguments.isNull("state") } ?: "open"
        return api.listIssues(repo, state)
    }
}

class GitHubCreateIssueTool(private val api: GitHubApiClient) : Tool {
    override val name = "github_create_issue"
    override val description = "Create a new GitHub issue in owner/repo. Asks the user for confirmation before posting."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("repo", JSONObject().put("type", "string").put("description", "Repository in owner/repo format"))
                .put("title", JSONObject().put("type", "string").put("description", "Issue title"))
                .put("body", JSONObject().put("type", "string").put("description", "Issue description")),
        )
        .put("required", JSONArray().put("repo").put("title"))

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val repo = arguments.optString("repo")
        val title = arguments.optString("title")
        val body = arguments.optString("body").takeIf { !arguments.isNull("body") }.orEmpty()
        return ToolApprovalRequest(
            toolName = name,
            title = "Create GitHub issue in $repo?",
            summary = title,
            diffPreview = body.take(600).ifBlank { "(no body)" },
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val repo = arguments.getString("repo")
        val title = arguments.getString("title")
        val body = arguments.optString("body").takeIf { !arguments.isNull("body") }.orEmpty()
        return api.createIssue(repo, title, body)
    }
}

class GitHubCommentIssueTool(private val api: GitHubApiClient) : Tool {
    override val name = "github_comment_issue"
    override val description = "Post a comment on a GitHub issue or pull request. Asks the user for confirmation first."
    override val permission = ToolPermission.ASK
    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("repo", JSONObject().put("type", "string").put("description", "Repository in owner/repo format"))
                .put("issue_number", JSONObject().put("type", "integer").put("description", "Issue or PR number"))
                .put("body", JSONObject().put("type", "string").put("description", "Comment markdown text")),
        )
        .put("required", JSONArray().put("repo").put("issue_number").put("body"))

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest {
        val repo = arguments.optString("repo")
        val num = arguments.optInt("issue_number")
        val body = arguments.optString("body")
        return ToolApprovalRequest(
            toolName = name,
            title = "Comment on $repo #$num?",
            summary = "Post comment to GitHub",
            diffPreview = body.take(600),
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String =
        api.commentIssue(arguments.getString("repo"), arguments.getInt("issue_number"), arguments.getString("body"))
}

const val GITHUB_TOOLS_GUIDE: String =
    "GitHub tools are enabled (github_list_repos, github_read_file, github_list_issues, github_create_issue, github_comment_issue). Read-only calls run automatically; issue creation and comments ask user confirmation."
