package dev.natter.mobile.search

import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

data class WebPage(val url: String, val title: String, val text: String)

interface WebFetcher {
    suspend fun fetch(url: String, incognito: Boolean = false): WebPage
}

/**
 * SSRF-safe public web page fetcher.
 * Disables automatic redirects, validates every hop and resolved IP address against private/reserved ranges,
 * pins the validated DNS result per request to prevent DNS rebinding, and never bypasses CAPTCHAs.
 */
class SafeWebFetcher(
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val resolveDns: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() },
) : WebFetcher {
    private val baseClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val cache = LinkedHashMap<String, CacheEntry>(16, 0.75f, true)

    override suspend fun fetch(url: String, incognito: Boolean): WebPage = withContext(Dispatchers.IO) {
        val initialUri = validatePublicHttpUri(url)
        val cacheKey = initialUri.toString()
        if (!incognito) {
            synchronized(cache) {
                cache.entries.removeAll { nowMillis() - it.value.createdAt >= CACHE_TTL_MS }
                cache[cacheKey]?.let { return@withContext it.page }
            }
        }

        var currentUri = initialUri
        for (hop in 0..MAX_REDIRECTS) {
            val host = currentUri.host?.removePrefix("[")?.removeSuffix("]")
                ?: throw WebFetchException("URL does not include a valid host.")
            val pinnedAddresses = resolveAndValidatePublicAddresses(host)
            val hopClient = baseClient.newBuilder()
                .dns(PinnedDns(host, pinnedAddresses))
                .build()

            val request = Request.Builder()
                .url(currentUri.toString())
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,text/plain,application/json;q=0.9,*/*;q=0.5")
                .build()

            hopClient.newCall(request).execute().use { response ->
                if (response.code in setOf(301, 302, 303, 307, 308)) {
                    if (hop == MAX_REDIRECTS) throw WebFetchException("Too many redirects while reading this page.")
                    val location = response.header("Location")?.takeIf { it.isNotBlank() }
                        ?: throw WebFetchException("Redirect response did not include a target URL.")
                    currentUri = validatePublicHttpUri(currentUri.resolve(location).toString())
                    return@use
                }

                if (response.code == 403 || response.code == 429 || response.code == 503) {
                    throw WebFetchException("The site declined this request (HTTP ${response.code}).")
                }
                if (!response.isSuccessful) {
                    throw WebFetchException("Could not read this page (HTTP ${response.code}).")
                }

                val mediaType = response.body?.contentType()
                val mime = mediaType?.let { "${it.type}/${it.subtype}".lowercase() }.orEmpty()
                if (mime.isNotBlank() && !isReadableMime(mime)) {
                    throw WebFetchException("Unsupported page format ($mime). Only text and HTML pages can be read.")
                }

                val bodyBytes = readBoundedBytes(response.body?.byteStream(), MAX_RAW_BYTES)
                    ?: throw WebFetchException("The page returned an empty body.")
                val charset = mediaType?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                val rawText = String(bodyBytes, charset)
                val finalUrl = currentUri.toString()

                val page = if (mime.isBlank() || mime.contains("html")) {
                    extractHtmlPage(finalUrl, rawText)
                } else {
                    val cleaned = rawText.replace("\u0000", "").trim().take(MAX_EXTRACTED_CHARS)
                    if (cleaned.isBlank()) throw WebFetchException("This page had no readable text.")
                    WebPage(finalUrl, currentUri.host.orEmpty(), cleaned)
                }

                if (!incognito) {
                    synchronized(cache) {
                        cache[cacheKey] = CacheEntry(nowMillis(), page)
                        cache[finalUrl] = CacheEntry(nowMillis(), page)
                    }
                }
                return@withContext page
            }
        }
        throw WebFetchException("Too many redirects while reading this page.")
    }

    private fun extractHtmlPage(url: String, html: String): WebPage {
        val document = Jsoup.parse(html, url)
        val titleLower = document.title().lowercase()
        if (document.select("form#challenge-form, .anomaly-modal, #cf-challenge-running, [name=cf-turnstile-response]").isNotEmpty() ||
            titleLower.contains("just a moment") || titleLower.contains("captcha") || titleLower.contains("attention required")
        ) {
            throw WebFetchException("This site showed a verification/CAPTCHA page. NatterLM does not bypass challenges.")
        }

        document.select("script, style, noscript, svg, iframe").remove()
        val mainText = document.select("main, article, [role=main]").text().trim()
        val extracted = (if (mainText.length >= 200) mainText else document.body()?.text().orEmpty())
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_EXTRACTED_CHARS)
        if (extracted.isBlank()) throw WebFetchException("This page had no readable text.")
        val title = document.title().trim().take(240).ifBlank { URI(url).host.orEmpty() }
        return WebPage(url, title, extracted)
    }

    private fun resolveAndValidatePublicAddresses(host: String): List<InetAddress> {
        val addresses = runCatching { resolveDns(host) }.getOrElse {
            throw WebFetchException("Could not resolve host '$host'.")
        }
        if (addresses.isEmpty()) throw WebFetchException("Could not resolve host '$host'.")
        addresses.forEach { address ->
            if (!isPublicAddress(address)) {
                throw WebFetchException("Blocked non-public address for '$host'.")
            }
        }
        return addresses
    }

    private class PinnedDns(
        private val expectedHost: String,
        private val pinned: List<InetAddress>,
    ) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!hostname.equals(expectedHost, ignoreCase = true)) {
                throw IOException("Unexpected DNS lookup for '$hostname'.")
            }
            return pinned
        }
    }

    private data class CacheEntry(val createdAt: Long, val page: WebPage)

    companion object {
        private const val CACHE_TTL_MS = 15 * 60 * 1000L
        private const val MAX_REDIRECTS = 5
        private const val MAX_RAW_BYTES = 1_000_000
        private const val MAX_EXTRACTED_CHARS = 12_000
        private const val USER_AGENT = "NatterLM/0.1 (Android; opt-in web reader)"

        internal fun validatePublicHttpUri(raw: String): URI {
            val uri = runCatching { URI(raw.trim()) }.getOrElse {
                throw WebFetchException("Enter a valid public http:// or https:// URL.")
            }
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                throw WebFetchException("Only http:// and https:// URLs can be read.")
            }
            if (uri.userInfo != null) {
                throw WebFetchException("URLs with embedded credentials are not allowed.")
            }
            val host = uri.host?.removePrefix("[")?.removeSuffix("]")?.lowercase()
                ?: throw WebFetchException("URL does not contain a host.")
            if (isBlockedHostName(host)) {
                throw WebFetchException("Local and internal hostnames are blocked.")
            }
            if (uri.port != -1 && uri.port !in 1..65535) {
                throw WebFetchException("URL port is out of range.")
            }
            return uri
        }

        internal fun isBlockedHostName(host: String): Boolean {
            val clean = host.trimEnd('.').lowercase()
            if (clean.isBlank()) return true
            if (clean == "localhost" || clean == "ip6-localhost" || clean == "ip6-loopback") return true
            return clean.endsWith(".localhost") ||
                clean.endsWith(".local") ||
                clean.endsWith(".internal") ||
                clean.endsWith(".localdomain") ||
                clean.endsWith(".home.arpa")
        }

        internal fun isPublicAddress(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress ||
                address.isLoopbackAddress ||
                address.isLinkLocalAddress ||
                address.isSiteLocalAddress ||
                address.isMulticastAddress
            ) {
                return false
            }
            return when (address) {
                is Inet4Address -> isPublicIpv4(address.address)
                is Inet6Address -> isPublicIpv6(address)
                else -> false
            }
        }

        private fun isPublicIpv4(bytes: ByteArray): Boolean {
            if (bytes.size != 4) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            return when {
                b0 == 0 -> false // 0.0.0.0/8
                b0 == 10 -> false // 10.0.0.0/8
                b0 == 100 && b1 in 64..127 -> false // 100.64.0.0/10 CGNAT
                b0 == 127 -> false // 127.0.0.0/8 loopback
                b0 == 169 && b1 == 254 -> false // 169.254.0.0/16 link-local / cloud metadata
                b0 == 172 && b1 in 16..31 -> false // 172.16.0.0/12
                b0 == 192 && b1 == 0 && b2 == 0 -> false // 192.0.0.0/24
                b0 == 192 && b1 == 0 && b2 == 2 -> false // 192.0.2.0/24 TEST-NET-1
                b0 == 192 && b1 == 168 -> false // 192.168.0.0/16
                b0 == 198 && b1 in 18..19 -> false // 198.18.0.0/15 benchmarking
                b0 == 198 && b1 == 51 && b2 == 100 -> false // 198.51.100.0/24 TEST-NET-2
                b0 == 203 && b1 == 0 && b2 == 113 -> false // 203.0.113.0/24 TEST-NET-3
                b0 >= 224 -> false // multicast + reserved + broadcast
                else -> true
            }
        }

        private fun isPublicIpv6(address: Inet6Address): Boolean {
            val bytes = address.address
            if (bytes.size != 16) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return false // fc00::/7 unique local addresses
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return false // fe80::/10 link-local
            if (b0 == 0xFF) return false // ff00::/8 multicast
            // Check IPv4-mapped (::ffff:a.b.c.d) and IPv4-compatible (::a.b.c.d) addresses.
            val firstTenZero = (0..9).all { bytes[it].toInt() == 0 }
            val isMapped = firstTenZero && (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF
            val isCompatible = firstTenZero && bytes[10].toInt() == 0 && bytes[11].toInt() == 0
            if (isMapped || isCompatible) {
                return isPublicIpv4(bytes.copyOfRange(12, 16))
            }
            return true
        }

        private fun isReadableMime(mime: String): Boolean =
            mime.startsWith("text/") || mime in setOf(
                "application/json",
                "application/xml",
                "application/xhtml+xml",
                "application/rss+xml",
                "application/atom+xml",
            )

        private fun readBoundedBytes(stream: java.io.InputStream?, maxBytes: Int): ByteArray? {
            if (stream == null) return null
            return stream.use { input ->
                val buffer = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (total < maxBytes) {
                    val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    total += read
                }
                out.toByteArray()
            }
        }
    }
}

class WebFetchException(message: String) : IOException(message)

/** Exposes SSRF-safe page reading to both normal chat (when web access is enabled) and the future agent. */
class WebFetchTool(
    private val fetcher: WebFetcher,
    private val onSource: suspend (title: String, url: String) -> Unit = { _, _ -> },
) : Tool {
    override val name = "web_fetch"
    override val description =
        "Fetch and read the main text of a public http/https web page URL. Use after web_search to inspect a promising result or when the user asks about a specific URL."
    override val permission = ToolPermission.ALLOW
    override val outsideContent = true
    override val sendsOut = true

    override fun describeApproval(context: ToolContext, arguments: JSONObject) =
        ToolApprovalRequest(name, "Open this web page?", "Natter asks because this reply also read your private information.", arguments.optString("url"))

    override val inputSchema: JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject().put(
                "url",
                JSONObject().put("type", "string").put("description", "Public http:// or https:// page URL"),
            ),
        )
        .put("required", JSONArray().put("url"))

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String {
        val page = fetcher.fetch(arguments.getString("url"), incognito = context.incognito)
        onSource(page.title, page.url)
        return "Title: ${page.title}\nURL: ${page.url}\n\n${page.text}"
    }
}
