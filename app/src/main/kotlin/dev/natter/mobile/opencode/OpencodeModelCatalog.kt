package dev.natter.mobile.opencode

import android.content.Context
import dev.natter.mobile.ApiProviderProfile
import dev.natter.mobile.ApiProviderStore
import dev.natter.mobile.isOpenCodeFreeModel
import dev.natter.mobile.online.builtInModels
import dev.natter.mobile.online.freeModelIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Fetches and caches OpenAI-compatible `/models` lists for Natter API providers.
 *
 * The bundled NatterCode 2.3.2 runtime only knows about models that are declared explicitly in
 * `opencode.json` (it has no `discovery.format` support for custom providers), so the app fetches
 * each provider's list itself, caches it, and [OpencodeConfig] writes those models into the config.
 */
internal object OpencodeModelCatalog {
    private const val PREFS = "natter_opencode_models"
    private const val EMPTY_RETRY_MS = 10 * 60 * 1000L
    private const val KEY_PREFIX = "models_"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    data class Entry(val signature: String, val ids: List<String>, val updatedAt: Long)

    fun cached(context: Context, profile: ApiProviderProfile, baseUrl: String, apiKey: String): List<String> {
        val entry = read(context.applicationContext, profile.id) ?: return emptyList()
        return if (entry.signature == signature(baseUrl, apiKey)) entry.ids.filterNot { isOpenCodeFreeModel(baseUrl, it) } else emptyList()
    }

    fun forget(context: Context, profileId: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PREFIX + profileId)
            .apply()
    }

    /** Re-fetches every profile's model list in parallel. Failures keep the previously cached models. */
    suspend fun refresh(context: Context, profiles: List<ApiProviderProfile>): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val store = ApiProviderStore(app)
        profiles
            .map { profile -> async { refreshOne(app, store, profile) } }
            .awaitAll()
            .count { it }
    }

    /**
     * Fetches only profiles without a usable cache entry (or whose endpoint/key changed). Returns the
     * number of successful fetches. Safe to call off the main thread (used before runtime start).
     */
    fun refreshMissing(context: Context, profiles: List<ApiProviderProfile>): Int {
        val app = context.applicationContext
        val store = ApiProviderStore(app)
        val now = System.currentTimeMillis()
        val pending = profiles.filter { profile ->
            val baseUrl = OpencodeConfig.normalizeEndpoint(profile.endpoint) ?: return@filter false
            val key = runCatching { store.apiKey(profile.id) }.getOrNull().orEmpty()
            val entry = read(app, profile.id) ?: return@filter true
            if (entry.signature != signature(baseUrl, key)) return@filter true
            // What is free changes, so a free-only list is not trusted for long.
            (entry.ids.isEmpty() || profile.freeOnly) && now - entry.updatedAt >= EMPTY_RETRY_MS
        }
        if (pending.isEmpty()) return 0
        return runBlocking {
            withContext(Dispatchers.IO) {
                pending
                    .map { profile -> async { refreshOne(app, store, profile) } }
                    .awaitAll()
                    .count { it }
            }
        }
    }

    private fun refreshOne(app: Context, store: ApiProviderStore, profile: ApiProviderProfile): Boolean {
        val baseUrl = OpencodeConfig.normalizeEndpoint(profile.endpoint) ?: return false
        val key = runCatching { store.apiKey(profile.id) }.getOrNull().orEmpty()
        val sig = signature(baseUrl, key)
        val ids = runCatching { fetchIds(baseUrl, key, profile.freeOnly) }.getOrNull()
        if (ids == null) {
            val previous = read(app, profile.id)?.takeIf { it.signature == sig }?.ids.orEmpty()
            write(app, profile.id, Entry(sig, previous, System.currentTimeMillis()))
            return false
        }
        write(app, profile.id, Entry(sig, ids, System.currentTimeMillis()))
        return true
    }

    private fun fetchIds(baseUrl: String, apiKey: String, freeOnly: Boolean): List<String> {
        val request = Request.Builder()
            .url("$baseUrl/models")
            .header("Accept", "application/json")
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) return builtInModels(baseUrl, response.code) ?: error("Provider returned HTTP ${response.code}")
            if (freeOnly) return freeModelIds(body)
            val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
            val ids = LinkedHashSet<String>()
            for (index in 0 until data.length()) {
                val id = data.optJSONObject(index)?.optString("id")?.trim().orEmpty()
                if (id.isNotBlank()) ids += id
            }
            return ids.toList()
        }
    }

    private fun read(app: Context, profileId: String): Entry? {
        val raw = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PREFIX + profileId, null)
            ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val ids = buildList {
            val array = json.optJSONArray("ids") ?: JSONArray()
            for (index in 0 until array.length()) {
                array.optString(index).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        return Entry(
            signature = json.optString("signature"),
            ids = ids,
            updatedAt = json.optLong("updatedAt"),
        )
    }

    private fun write(app: Context, profileId: String, entry: Entry) {
        val json = JSONObject()
            .put("signature", entry.signature)
            .put("ids", JSONArray(entry.ids))
            .put("updatedAt", entry.updatedAt)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PREFIX + profileId, json.toString())
            .apply()
    }

    private fun signature(baseUrl: String, apiKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$baseUrl|$apiKey".toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
