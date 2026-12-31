package dev.natter.mobile.online

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import dev.natter.mobile.ApiProviderProfile
import dev.natter.mobile.ApiProviderStore
import dev.natter.mobile.NatterPanel
import dev.natter.mobile.PanelButton
import dev.natter.mobile.PanelButtonKind
import dev.natter.mobile.PanelField
import dev.natter.mobile.PanelNote
import dev.natter.mobile.plainError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal const val OPENROUTER_PROFILE_NAME = "OpenRouter (free models)"
private const val OPENROUTER_API = "https://openrouter.ai/api/v1"
private const val SIGN_IN_TIMEOUT_MS = 10 * 60_000L
internal const val FREE_LIMIT_MESSAGE = "You've reached the free limit for now, so try again later or tomorrow. (Code: FREE-LIMIT)"

private val client by lazy { OkHttpClient() }

private fun base64Url(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

internal fun randomToken(): String = base64Url(ByteArray(32).also(SecureRandom()::nextBytes))

internal fun pkceChallenge(verifier: String): String = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

/** Without a [callback] the page shows a code to paste. */
internal fun signInUrl(challenge: String, callback: String?, state: String): String {
    fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    val back = callback?.let { "callback_url=${encode(it)}&state=${encode(state)}&" }.orEmpty()
    return "https://openrouter.ai/auth?${back}code_challenge=$challenge&code_challenge_method=S256&key_label=NatterLM"
}

/** The code from an HTTP request line, only for `/callback` with exactly our [state]. */
internal fun callbackCode(requestLine: String, state: String): String? {
    val parts = requestLine.split(' ')
    if (parts.size != 3 || parts[0] != "GET") return null
    val target = parts[1]
    if (target.substringBefore('?') != "/callback") return null
    val query = target.substringAfter('?', "").split('&').associate {
        it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
    }
    return query["code"]?.takeIf { it.isNotBlank() && query["state"] == state }
}

/** Waits for the browser to come back to [server]; other requests, such as for an icon, are turned away. */
internal suspend fun awaitCallback(server: ServerSocket, state: String, timeoutMs: Long = SIGN_IN_TIMEOUT_MS): String = withContext(Dispatchers.IO) {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000
    // Short waits, so cancelling and the deadline are noticed.
    server.soTimeout = 300
    var code: String? = null
    while (code == null) {
        ensureActive()
        if (System.nanoTime() > deadline) throw IOException("The sign-in took too long, so start it again. (Code: SIGN-IN)")
        val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
        runCatching {
            socket.use {
                it.soTimeout = 2_000
                val line = StringBuilder()
                val input = it.getInputStream().bufferedReader()
                while (line.length < 4_096) {
                    val next = input.read()
                    if (next < 0 || next == '\n'.code) break
                    line.append(next.toChar())
                }
                val found = callbackCode(line.toString().trim(), state)
                // The rest of the request is read first, or closing can reset the connection before the page arrives.
                if (found != null) runCatching { while (!input.readLine().isNullOrEmpty()) Unit }
                val page = if (found != null) "<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width\"><p>You're signed in. Go back to NatterLM." else ""
                val status = if (found != null) "200 OK" else "404 Not Found"
                code = found
                it.getOutputStream().write("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${page.toByteArray().size}\r\nConnection: close\r\n\r\n$page".toByteArray())
            }
        }
    }
    code!!
}

private suspend fun exchangeCode(code: String, verifier: String): String = withContext(Dispatchers.IO) {
    val body = JSONObject().put("code", code).put("code_verifier", verifier).put("code_challenge_method", "S256")
    val request = Request.Builder().url("$OPENROUTER_API/auth/keys").post(body.toString().toRequestBody("application/json".toMediaType())).build()
    client.newCall(request).execute().use { response ->
        val key = if (response.isSuccessful) runCatching { JSONObject(response.body?.string().orEmpty()).optString("key") }.getOrDefault("") else ""
        if (key.isBlank()) throw IOException(
            if (response.code == 403) "That code didn't work or is too old, so sign in again. (Code: SIGN-IN)"
            else "OpenRouter couldn't finish the sign-in, so try again. (Code: SIGN-IN ${response.code})",
        )
        key
    }
}

/** Models that cost nothing and answer in text only; some free ones make music. */
internal fun freeModelIds(body: String): List<String> {
    val data = JSONObject(body).optJSONArray("data") ?: return emptyList()
    return (0 until data.length()).mapNotNull { index ->
        val model = data.optJSONObject(index) ?: return@mapNotNull null
        val pricing = model.optJSONObject("pricing") ?: return@mapNotNull null
        val output = model.optJSONObject("architecture")?.optJSONArray("output_modalities")
        val free = listOf("prompt", "completion").all { pricing.optString(it).toDoubleOrNull() == 0.0 }
        model.optString("id").takeIf { it.isNotBlank() && free && output?.length() == 1 && output.optString(0) == "text" }
    }.distinct()
}

internal fun freeMessagesLeft(body: String): String? = runCatching {
    val daily = JSONObject(body).getJSONObject("data").getJSONObject("free_model_daily_requests")
    "${daily.getInt("remaining")} of ${daily.getInt("limit")} free messages left today."
}.getOrNull()

/** NatterCode gets its errors from the agent, so a 429 is recognised by its words. */
internal fun codeReplyError(error: String, freeOnly: Boolean): String {
    val plain = plainError(error)
    return if (freeOnly && (plain.endsWith("(Code: 429)") || "429" in error)) FREE_LIMIT_MESSAGE else plain
}

/** What is left today, shown when the service says so. */
@Composable
internal fun FreeLimitNote(profile: ApiProviderProfile) {
    val context = LocalContext.current
    val left by produceState<String?>(null, profile.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val key = ApiProviderStore(context).apiKey(profile.id).orEmpty()
                val host = URI(profile.endpoint).host
                if (host != "openrouter.ai") return@runCatching null
                client.newCall(Request.Builder().url("$OPENROUTER_API/key").header("Authorization", "Bearer $key").build()).execute()
                    .use { if (it.isSuccessful) freeMessagesLeft(it.body?.string().orEmpty()) else null }
            }.getOrNull()
        }
    }
    left?.let { PanelNote(it) }
}

/** Sign in with OpenRouter; the key it returns is saved as a free-only provider. */
@Composable
internal fun SignInPanel(onSignedIn: (ApiProviderProfile) -> Unit, onDismiss: () -> Unit, onCloseAll: (() -> Unit)?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Not saveable: the verifier and code must not be written into the saved screen state.
    var verifier by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeMode by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    suspend fun finish(withCode: String) {
        finishing = true
        val key = exchangeCode(withCode, verifier)
        onSignedIn(ApiProviderStore(context).save(OPENROUTER_PROFILE_NAME, OPENROUTER_API, key, supportsReasoningEffort = false, freeOnly = true))
    }

    fun start(block: suspend () -> Unit) {
        job?.cancel()
        error = null
        job = scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = plainError(failure)
            }
            waiting = false
            finishing = false
        }
    }

    fun browse(url: String) {
        if (!openLink(context, url)) throw IOException("No browser was found on this phone. (Code: BROWSER)")
    }

    NatterPanel("Free online models", onDismiss, "With a free OpenRouter account", onCloseAll) {
        PanelNote("Free models allow 20 messages a minute and 50 a day, or 1,000 a day after you buy 10 OpenRouter credits once.")
        PanelNote("Your messages and files go to OpenRouter and to whoever runs the model you choose.")
        PanelButton(
            "Sign in with OpenRouter",
            {
                codeMode = false
                waiting = true
                start {
                    ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
                        verifier = randomToken()
                        val state = randomToken()
                        browse(signInUrl(pkceChallenge(verifier), "http://localhost:${server.localPort}/callback", state))
                        finish(awaitCallback(server, state))
                    }
                }
            },
            loading = waiting || finishing,
        )
        if (waiting && !finishing) PanelButton("Cancel", { job?.cancel(); waiting = false }, kind = PanelButtonKind.QUIET)
        PanelButton(
            "Enter a code instead",
            {
                job?.cancel()
                waiting = false
                codeMode = true
                code = ""
                start {
                    verifier = randomToken()
                    browse(signInUrl(pkceChallenge(verifier), null, ""))
                }
            },
            kind = PanelButtonKind.QUIET,
            enabled = !finishing,
        )
        if (codeMode) {
            PanelField(code, { code = it.take(500) }, "Code from OpenRouter", keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done))
            PanelButton("Finish sign-in", { start { finish(code.trim()) } }, enabled = code.isNotBlank(), loading = finishing)
        }
        error?.let { PanelNote(it, error = true) }
    }
}
