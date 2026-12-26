package dev.natter.mobile.opencode

import android.content.Context
import dev.natter.mobile.ApiProviderStore
import dev.natter.mobile.isPrivateHost
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI

internal object OpencodeConfig {
    private const val PROMPT_ASSET = "nattercode-system-prompt.md"
    private const val PROVIDER_PACKAGE = "@opencode/ai/providers/openai-compatible"

    const val OWN_PLUGIN = "./natter-tools"

    /** Rewrites `opencode.json` from current Natter preferences and returns true when its contents changed. */
    @Synchronized
    fun write(context: Context, home: File): Boolean {
        val file = File(home, ".config/opencode/opencode.json")
        file.parentFile?.mkdirs()
        val previous = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        val root = runCatching { previous?.let { JSONObject(it) } }.getOrNull() ?: JSONObject()
        root.put("\$schema", "https://opencode.ai/config.json")
        root.put("policies", ownProvidersOnly())
        if (root.optString("shell").isBlank()) root.put("shell", "/system/bin/sh")

        val prompt = runCatching {
            context.assets.open(PROMPT_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
        if (!prompt.isNullOrBlank()) {
            val agents = root.optJSONObject("agents") ?: JSONObject().also { root.put("agents", it) }
            val build = agents.optJSONObject("build") ?: JSONObject().also { agents.put("build", it) }
            build.put("system", prompt.trimEnd())
        }
        // The runtime asks the model for a session title before the reply. A local thinking model spends minutes on it, so the app names sessions.
        val agents = root.optJSONObject("agents") ?: JSONObject().also { root.put("agents", it) }
        agents.put("title", (agents.optJSONObject("title") ?: JSONObject()).put("disabled", true))
        if (installTools(context, file.parentFile!!) && plugins(root).none { it == OWN_PLUGIN }) root.put("plugins", (root.optJSONArray("plugins") ?: JSONArray()).put(OWN_PLUGIN))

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

    /** The runtime's own provider works without a key, so only the user's providers are allowed. The last match wins. */
    internal fun ownProvidersOnly() = JSONArray().apply {
        listOf("*" to "deny", "ollama" to "allow", "natter-*" to "allow").forEach { (provider, effect) ->
            put(JSONObject().put("action", "provider.use").put("resource", provider).put("effect", effect))
        }
    }

    /** Copies the app's own plugin, which repairs the tool calls of small models, next to the config. */
    private fun installTools(context: Context, folder: File): Boolean = runCatching {
        val target = File(folder, OWN_PLUGIN).apply { mkdirs() }
        listOf("package.json", "index.js").forEach { name ->
            val bytes = context.assets.open("natter-tools/$name").use { it.readBytes() }
            File(target, name).let { if (!it.isFile || !it.readBytes().contentEquals(bytes)) it.writeBytes(bytes) }
        }
    }.isSuccess

    /** Changes the config the runtime reads. The caller reloads the runtime. */
    @Synchronized
    fun change(home: File, edit: (JSONObject) -> Unit) {
        val file = File(home, ".config/opencode/opencode.json")
        val root = JSONObject(file.readText())
        edit(root)
        val next = File(file.path + ".new")
        next.writeText(root.toString(2) + "\n")
        if (!next.renameTo(file)) throw IOException("Could not save the NatterCode settings.")
    }

    /** Names of the plugins in the config. An entry is a name, or an object with the name and options. */
    fun plugins(root: JSONObject): List<String> = root.optJSONArray("plugins").let { list ->
        if (list == null) emptyList() else (0 until list.length()).map { pluginName(list.get(it)) }
    }

    private fun pluginName(entry: Any): String = (entry as? JSONObject)?.optString("package") ?: entry.toString()

    fun addPlugin(root: JSONObject, name: String) {
        if (name !in plugins(root)) root.put("plugins", (root.optJSONArray("plugins") ?: JSONArray()).put(name))
    }

    fun removePlugin(root: JSONObject, name: String) {
        val list = root.optJSONArray("plugins") ?: return
        root.put("plugins", JSONArray((0 until list.length()).map { list.get(it) }.filter { pluginName(it) != name }))
    }

    /** [address] is the web address of a server, or the command that starts one on the phone. */
    fun addServer(root: JSONObject, name: String, address: String, key: String) {
        val server = if (address.startsWith("http://") || address.startsWith("https://")) {
            JSONObject().put("type", "remote").put("url", address).apply { if (key.isNotBlank()) put("headers", JSONObject().put("Authorization", "Bearer ${key.trim()}")) }
        } else JSONObject().put("type", "local").put("command", JSONArray(address.split(Regex("\\s+"))))
        val mcp = root.optJSONObject("mcp") ?: JSONObject().also { root.put("mcp", it) }
        (mcp.optJSONObject("servers") ?: JSONObject().also { mcp.put("servers", it) }).put(name, server)
    }

    fun removeServer(root: JSONObject, name: String) {
        root.optJSONObject("mcp")?.optJSONObject("servers")?.remove(name)
    }

    /** Tells the runtime how much an Ollama model can really read, so it summarises in time. Returns false when it already knew. */
    fun setOllamaContext(root: JSONObject, model: String, context: Int): Boolean {
        val ollama = root.optJSONObject("providers")?.optJSONObject("ollama") ?: return false
        val models = ollama.optJSONObject("models") ?: JSONObject().also { ollama.put("models", it) }
        val entry = models.optJSONObject(model) ?: JSONObject().also { models.put(model, it) }
        if (entry.optJSONObject("limit")?.optInt("context") == context) return false
        entry.put("limit", JSONObject().put("context", context).put("output", minOf(context / 4, 32_000)))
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
}
