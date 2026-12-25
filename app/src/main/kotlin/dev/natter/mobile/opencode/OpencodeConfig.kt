package dev.natter.mobile.opencode

import android.content.Context
import dev.natter.mobile.ApiProviderStore
import org.json.JSONObject
import java.io.File
import java.net.URI

internal object OpencodeConfig {
    private const val PROMPT_ASSET = "nattercode-system-prompt.md"
    private const val PROVIDER_PACKAGE = "@opencode/ai/providers/openai-compatible"

    /** Rewrites `opencode.json` from current Natter preferences and returns true when its contents changed. */
    fun write(context: Context, home: File): Boolean {
        val file = File(home, ".config/opencode/opencode.json")
        file.parentFile?.mkdirs()
        val previous = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        val root = runCatching { previous?.let { JSONObject(it) } }.getOrNull() ?: JSONObject()
        root.put("\$schema", "https://opencode.ai/config.json")
        if (root.optString("shell").isBlank()) root.put("shell", "/system/bin/sh")

        val prompt = runCatching {
            context.assets.open(PROMPT_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
        if (!prompt.isNullOrBlank()) {
            val agents = root.optJSONObject("agents") ?: JSONObject().also { root.put("agents", it) }
            val build = agents.optJSONObject("build") ?: JSONObject().also { agents.put("build", it) }
            build.put("system", prompt.trimEnd())
        }

        val providers = root.optJSONObject("providers") ?: JSONObject().also { root.put("providers", it) }
        val prefs = context.getSharedPreferences("natter", Context.MODE_PRIVATE)
        val ollamaEndpoint = prefs.getString("endpoint", null)?.trim()?.trimEnd('/').orEmpty()
        if (ollamaEndpoint.startsWith("http://") || ollamaEndpoint.startsWith("https://")) {
            val provider = providers.optJSONObject("ollama") ?: JSONObject().also { providers.put("ollama", it) }
            val settings = provider.optJSONObject("settings") ?: JSONObject().also { provider.put("settings", it) }
            settings.put("baseURL", if (ollamaEndpoint.endsWith("/v1")) ollamaEndpoint else "$ollamaEndpoint/v1")
        }

        val store = ApiProviderStore(context)
        val profiles = runCatching { store.load() }.getOrDefault(emptyList())
        val validProfiles = profiles.filter { normalizeEndpoint(it.endpoint) != null }
        val activeProviderKeys = validProfiles.map { "natter-${it.id}" }.toSet()
        val staleProviderKeys = providers.keys().asSequence().filter { it.startsWith("natter-") && it !in activeProviderKeys }.toList()
        staleProviderKeys.forEach { providers.remove(it) }
        for (profile in validProfiles) {
            val baseUrl = normalizeEndpoint(profile.endpoint) ?: continue
            val id = "natter-${profile.id}"
            val provider = providers.optJSONObject(id) ?: JSONObject().also { providers.put(id, it) }
            provider.put("name", profile.name)
            provider.put("package", PROVIDER_PACKAGE)
            val settings = provider.optJSONObject("settings") ?: JSONObject().also { provider.put("settings", it) }
            settings.put("baseURL", baseUrl)
            val key = runCatching { store.apiKey(profile.id) }.getOrNull().orEmpty()
            if (key.isNotBlank()) settings.put("apiKey", key) else settings.remove("apiKey")
            // NatterCode 2.3.2 has no `discovery.format` support for custom providers; it only lists
            // models that are declared here, so write the app's cached `/models` list as explicit models.
            provider.remove("discovery")
            val modelIds = OpencodeModelCatalog.cached(context, profile, baseUrl, key)
            if (modelIds.isEmpty()) {
                provider.remove("models")
            } else {
                val models = JSONObject()
                for (modelId in modelIds) {
                    models.put(modelId, JSONObject().put("id", modelId).put("name", modelId))
                }
                provider.put("models", models)
            }
        }

        val rendered = root.toString(2) + "\n"
        if (rendered == previous) return false
        file.writeText(rendered)
        return true
    }

    internal fun normalizeEndpoint(raw: String): String? {
        val uri = runCatching { URI(raw.trim().trimEnd('/')) }.getOrNull() ?: return null
        val host = uri.host?.removePrefix("[")?.removeSuffix("]")?.lowercase() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
        if (scheme != "https" && !(scheme == "http" && isPrivateHost(host))) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        val path = uri.path.trimEnd('/').ifEmpty { "/v1" }
        val renderedHost = if (host.contains(':')) "[$host]" else host
        return "$scheme://$renderedHost${if (uri.port == -1) "" else ":${uri.port}"}$path"
    }

    private fun isPrivateHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local")) return true
        val ipv6 = host.removePrefix("[").removeSuffix("]").lowercase()
        if (ipv6 == "::1" || ipv6.startsWith("fc") || ipv6.startsWith("fd") || ipv6.startsWith("fe80:")) return true
        val octets = host.split('.').map { it.toIntOrNull() ?: return false }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return false
        return octets[0] == 10 || octets[0] == 192 && octets[1] == 168 || octets[0] == 172 && octets[1] in 16..31 || octets[0] == 127
    }
}
