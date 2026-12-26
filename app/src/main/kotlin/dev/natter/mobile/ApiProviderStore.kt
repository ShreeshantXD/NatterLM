package dev.natter.mobile

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ApiProviderProfile(
    val id: String,
    val name: String,
    val endpoint: String,
    val supportsReasoningEffort: Boolean = false,
)

/** Stores provider configuration locally and encrypts credentials with an Android Keystore key. */
class ApiProviderStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("api_providers", Context.MODE_PRIVATE)

    fun load(): List<ApiProviderProfile> {
        val rows = runCatching { JSONArray(preferences.getString(PROVIDERS_KEY, "[]")) }.getOrNull() ?: JSONArray()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val id = row.optString("id")
                val name = row.optString("name")
                val endpoint = row.optString("endpoint")
                if (id.isNotBlank() && name.isNotBlank() && endpoint.isNotBlank()) {
                    add(ApiProviderProfile(id, name, endpoint, row.optBoolean("supportsReasoningEffort", false)))
                }
            }
        }
    }

    fun save(name: String, endpoint: String, apiKey: String, supportsReasoningEffort: Boolean): ApiProviderProfile {
        val cleanName = name.trim().take(60)
        require(cleanName.isNotBlank()) { "Enter a name for this provider." }
        require(endpoint.trim().isNotBlank()) { "Enter the provider's OpenAI-compatible base URL." }
        require(apiKey.isNotBlank() || !isOpenCodeHost(endpoint)) { "OpenCode needs your own API key." }
        val profile = ApiProviderProfile(UUID.randomUUID().toString(), cleanName, endpoint.trim().trimEnd('/'), supportsReasoningEffort)
        val rows = JSONArray()
        val currentRows = loadRows()
        for (index in 0 until currentRows.length()) {
            currentRows.optJSONObject(index)?.let(rows::put)
        }
        rows.put(
            JSONObject()
                .put("id", profile.id)
                .put("name", profile.name)
                .put("endpoint", profile.endpoint)
                .put("supportsReasoningEffort", profile.supportsReasoningEffort)
                .put("secret", encrypt(apiKey.trim())),
        )
        preferences.edit().putString(PROVIDERS_KEY, rows.toString()).apply()
        return profile
    }

    fun apiKey(id: String): String? = loadRows().optJSONObjectForId(id)?.let { AndroidKeystoreCipher.decrypt(KEY_ALIAS, it.optString("secret")) }

    fun delete(id: String) {
        val rows = JSONArray()
        loadRows().let { current ->
            for (index in 0 until current.length()) {
                val row = current.optJSONObject(index) ?: continue
                if (row.optString("id") != id) rows.put(row)
            }
        }
        preferences.edit().putString(PROVIDERS_KEY, rows.toString()).apply()
    }

    private fun loadRows(): JSONArray = runCatching { JSONArray(preferences.getString(PROVIDERS_KEY, "[]")) }.getOrNull() ?: JSONArray()

    private fun encrypt(value: String): String = AndroidKeystoreCipher.encrypt(KEY_ALIAS, value)

    private fun JSONArray.optJSONObjectForId(id: String): JSONObject? {
        for (index in 0 until length()) {
            val row = optJSONObject(index) ?: continue
            if (row.optString("id") == id) return row
        }
        return null
    }

    private companion object {
        const val PROVIDERS_KEY = "providers"
        const val KEY_ALIAS = "natter.api.provider.credentials.v1"
    }
}

/** Shared Android Keystore AES-GCM cipher and encrypted token store for providers and plugins. */
internal object AndroidKeystoreCipher {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun encrypt(alias: String, value: String): String {
        if (value.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(alias))
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    fun decrypt(alias: String, value: String): String? {
        if (value.isBlank()) return ""
        return runCatching {
            val parts = value.split(':', limit = 2)
            require(parts.size == 2)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(alias), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
    }
}

class SecureTokenStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("natter_plugin_secrets", Context.MODE_PRIVATE)

    fun saveToken(key: String, token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) prefs.edit().remove(key).apply()
        else prefs.edit().putString(key, AndroidKeystoreCipher.encrypt(KEY_ALIAS, clean)).apply()
    }

    fun getToken(key: String): String =
        prefs.getString(key, null)?.let { AndroidKeystoreCipher.decrypt(KEY_ALIAS, it) }.orEmpty()

    fun hasToken(key: String): Boolean = !prefs.getString(key, null).isNullOrBlank()

    private companion object {
        const val KEY_ALIAS = "natter.plugin.secrets.v1"
    }
}
