package dev.natter.mobile.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class SearchResult(val title: String, val url: String, val snippet: String)
data class SearchResponse(val query: String, val results: List<SearchResult>, val provider: String = "DuckDuckGo")

interface SearchProvider {
    val name: String
    suspend fun search(query: String, incognito: Boolean = false): SearchResponse
}

/** Best-effort HTML search. Never retries challenge/rate-limit responses or attempts CAPTCHA bypass. */
class DuckDuckGoHtmlSearchProvider(
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : SearchProvider {
    override val name: String = "DuckDuckGo"
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val cache = LinkedHashMap<String, CacheEntry>(24, 0.75f, true)

    override suspend fun search(query: String, incognito: Boolean): SearchResponse = withContext(Dispatchers.IO) {
        val clean = query.trim().take(240)
        require(clean.isNotBlank()) { "Enter a search query." }
        synchronized(cache) {
            cache.entries.removeAll { nowMillis() - it.value.createdAt >= CACHE_TTL_MS }
            if (!incognito) cache[clean.lowercase()]?.let { return@withContext it.response }
        }

        val request = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=" + java.net.URLEncoder.encode(clean, StandardCharsets.UTF_8))
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html")
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 202 || response.code == 403 || response.code == 429) {
                throw SearchUnavailableException("$name declined this search (HTTP ${response.code}). Try again later.")
            }
            if (!response.isSuccessful) throw SearchUnavailableException("$name search failed (HTTP ${response.code}).")
            val html = response.body?.string()?.take(MAX_HTML_BYTES)
                ?: throw SearchUnavailableException("$name returned an empty search page.")
            val document = Jsoup.parse(html)
            val title = document.title().lowercase()
            if (document.select("form#challenge-form, .anomaly-modal, #challenge").isNotEmpty() ||
                title.contains("captcha") || title.contains("unusual traffic")
            ) throw SearchUnavailableException("$name showed a challenge page. Search is paused; no challenge was bypassed.")

            val results = document.select(".result").mapNotNull { row ->
                val link = row.selectFirst("a.result__a") ?: return@mapNotNull null
                val url = unwrapResultUrl(link.attr("href")) ?: return@mapNotNull null
                if (URI(url).scheme !in setOf("http", "https")) return@mapNotNull null
                val resultTitle = link.text().trim().take(240)
                val snippet = row.selectFirst(".result__snippet")?.text()?.trim()?.take(600).orEmpty()
                if (resultTitle.isBlank() || snippet.isBlank()) null else SearchResult(resultTitle, url, snippet)
            }.distinctBy(SearchResult::url).take(MAX_RESULTS)
            if (results.isEmpty()) throw SearchUnavailableException("$name returned no readable results. Try a different query later.")
            val result = SearchResponse(clean, results)
            if (!incognito) synchronized(cache) { cache[clean.lowercase()] = CacheEntry(nowMillis(), result) }
            result
        }
    }

    private fun unwrapResultUrl(raw: String): String? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.host == "duckduckgo.com" || uri.host == "html.duckduckgo.com" || uri.host == null) {
            val encoded = uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("uddg=") }?.substringAfter('=')
                ?: return null
            return runCatching { URLDecoder.decode(encoded, StandardCharsets.UTF_8) }.getOrNull()
        }
        return uri.toString()
    }

    private data class CacheEntry(val createdAt: Long, val response: SearchResponse)

    private companion object {
        const val CACHE_TTL_MS = 15 * 60 * 1000L
        const val MAX_HTML_BYTES = 1_000_000
        const val MAX_RESULTS = 8
        const val USER_AGENT = "NatterLM/0.1 (Android; opt-in web search)"
    }
}

class SearchUnavailableException(message: String) : java.io.IOException(message)
