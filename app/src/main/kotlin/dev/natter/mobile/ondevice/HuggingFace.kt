package dev.natter.mobile.ondevice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal data class HubRepo(val id: String, val downloads: Long, val licence: String?, val gated: Boolean)

internal data class HubFile(val path: String, val bytes: Long, val sha256: String)

internal data class HubModel(val id: String, val commit: String, val gated: Boolean, val licence: String?, val architecture: String?, val files: List<HubFile>)

internal enum class Fit(val label: String) { WELL("Should run well"), SLOW("May be slow"), TOO_BIG("Too big for this phone") }

/** The model has to fit next to Android: about 1.2 times its size plus 1 GB, and it gets slow long before that. */
internal fun fitFor(bytes: Long, totalMemory: Long): Fit = when {
    bytes >= totalMemory * 0.6 || bytes * 1.2 + (1L shl 30) > totalMemory -> Fit.TOO_BIG
    bytes < totalMemory * 0.35 -> Fit.WELL
    else -> Fit.SLOW
}

private val REPO_PART = Regex("[A-Za-z0-9._-]+")
private val COMMIT = Regex("[0-9a-f]{40}")
private val SHA256 = Regex("[0-9a-f]{64}")

internal fun isRepoId(id: String): Boolean = id.split('/').let { parts -> parts.size == 2 && parts.all { REPO_PART.matches(it) && it != "." && it != ".." } }
internal fun isCommit(text: String) = COMMIT.matches(text)
internal fun isSha256(text: String) = SHA256.matches(text)

/** Whether what was typed is meant as an address rather than search words. */
internal fun looksLikeLink(input: String): Boolean = '/' in input

/** `owner/name` from a pasted address or a typed id, or null. */
internal fun parseRepoLink(input: String): String? {
    val text = input.trim()
    if ("://" !in text) return text.takeIf(::isRepoId)
    val url = text.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host == "huggingface.co" && it.port == 443 && it.username.isEmpty() } ?: return null
    val parts = url.pathSegments
    if (parts.size < 2 || parts[0] in setOf("datasets", "spaces", "collections")) return null
    return "${parts[0]}/${parts[1]}".takeIf(::isRepoId)
}

internal fun isAdult(id: String, tags: List<String>): Boolean =
    id.contains("nsfw", true) || tags.any { it.equals("not-for-all-audiences", true) || it.contains("nsfw", true) }

private val QUANTISATION = Regex("""(?i)(?<![A-Za-z0-9])(I?Q\d(?:_(?:XXS|XS|XL|NL|[KSML0148]))*|BF16|FP?16|F32|INT[48])(?![A-Za-z0-9])""")

internal fun quantisation(name: String): String? = QUANTISATION.findAll(name.substringAfterLast('/')).lastOrNull()?.value?.uppercase()

private val SPLIT_PART = Regex("""-\d{5}-of-\d{5}""")
// LiteRT-LM files made for one maker's chip or for web browsers don't run here.
private val OTHER_HARDWARE = Regex("""(?i)[_.-](web|npu|qualcomm|mediatek|google_tensor|tensor_g\d|intel|samsung|exynos|coreai)(?=[_.-])""")

/** Whole chat models the app has an engine for, the usual choice first. */
internal fun usableFiles(files: List<HubFile>): List<HubFile> = files.filter {
    val name = it.path.substringAfterLast('/').lowercase()
    PhoneEngine.forFile(name) != null && it.bytes > 0 && isSha256(it.sha256) &&
        "mmproj" !in name && !SPLIT_PART.containsMatchIn(name) && !name.startsWith("imatrix") && !name.endsWith("imatrix.gguf") &&
        (PhoneEngine.forFile(name) != PhoneEngine.LITERT || !OTHER_HARDWARE.containsMatchIn(name))
}.sortedWith(compareBy<HubFile> { quantisation(it.path) != "Q4_K_M" }.thenBy { it.bytes })

/** A safe file name on this phone, made from a name a stranger chose. */
internal fun cleanName(path: String): String {
    val name = path.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._-]"), "-")
        .replace(Regex("\\.{2,}"), ".").trimStart('.', '-').ifEmpty { "model" }
    if (name.length <= 150) return name
    val end = name.substringAfterLast('.', "").take(10)
    return name.take(139) + ".$end"
}

/** [name] itself, unless another model already has it. */
internal fun uniqueName(name: String, prefix: String, taken: (String) -> Boolean): String =
    (sequenceOf(name, cleanName("$prefix-$name")) + generateSequence(2) { it + 1 }.map { cleanName("$prefix-$it-$name") }).first { !taken(it) }

private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

private fun licenceOf(item: JSONObject, tags: List<String>): String? =
    (item.optJSONObject("cardData")?.opt("license") as? String)?.takeIf(String::isNotBlank)
        ?: tags.firstOrNull { it.startsWith("license:") }?.removePrefix("license:")?.takeIf(String::isNotBlank)

private fun isGated(item: JSONObject) = item.opt("gated").let { it != null && it != false && it != JSONObject.NULL }

internal fun parseSearch(json: String): List<HubRepo> {
    val list = JSONArray(json)
    return (0 until list.length()).mapNotNull { index ->
        val item = list.optJSONObject(index) ?: return@mapNotNull null
        val id = item.optString("id")
        val tags = item.optJSONArray("tags").strings()
        if (!isRepoId(id) || isAdult(id, tags)) null else HubRepo(id, item.optLong("downloads"), licenceOf(item, tags), isGated(item))
    }
}

internal fun parseRepo(json: String): HubModel {
    val item = JSONObject(json)
    val id = item.getString("id")
    val commit = item.getString("sha")
    val tags = item.optJSONArray("tags").strings()
    if (isAdult(id, tags)) throw IOException("This model is for adults only, so this app doesn't show it. (Code: ADULT)")
    if (!isRepoId(id) || !isCommit(commit)) throw JSONException("Not a model")
    val siblings = item.optJSONArray("siblings") ?: JSONArray()
    val files = (0 until siblings.length()).mapNotNull { index ->
        val file = siblings.optJSONObject(index) ?: return@mapNotNull null
        val path = file.optString("rfilename")
        val lfs = file.optJSONObject("lfs") ?: return@mapNotNull null
        if (path.split('/').any { it.isEmpty() || it == "." || it == ".." }) null else HubFile(path, lfs.optLong("size", file.optLong("size")), lfs.optString("sha256"))
    }
    val architecture = item.optJSONObject("gguf")?.optString("architecture")?.takeIf(String::isNotBlank)
    return HubModel(id, commit, isGated(item), licenceOf(item, tags), architecture, usableFiles(files))
}

/** Why a file of this repository can't be used, known before downloading it. */
internal fun hubProblem(model: HubModel, path: String, runsHere: Boolean): String? = when {
    model.gated -> "This model needs an account on Hugging Face, so it can't be downloaded here. (Code: ACCOUNT)"
    !runsHere -> "This app can't run this kind of file on your phone. (Code: FILE-TYPE)"
    PhoneEngine.forFile(path) == PhoneEngine.GGUF -> model.architecture?.let(::ggufProblem)
    model.id.contains("embed", true) -> "This isn't a chat model, so it can't be used here. (Code: NOT-CHAT)"
    else -> null
}

/** The two questions this app asks Hugging Face. Only the search words or the model's name are sent. */
internal object HuggingFace {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).build()
    private val api = "https://huggingface.co/api/models".toHttpUrl()

    suspend fun search(query: String): List<HubRepo> = coroutineScope {
        listOf("gguf", "litert-lm").map { kind ->
            val url = api.newBuilder().addQueryParameter("search", query.trim()).addQueryParameter("filter", kind)
                .addQueryParameter("sort", "downloads").addQueryParameter("direction", "-1").addQueryParameter("limit", "30")
                .apply { listOf("downloads", "tags", "gated", "cardData").forEach { addQueryParameter("expand[]", it) } }.build()
            async { parseSearch(get(url)) }
        }.flatMap { it.await() }.distinctBy { it.id }.sortedByDescending { it.downloads }
    }

    suspend fun repo(id: String): HubModel = parseRepo(get(api.newBuilder().addPathSegments(id).addQueryParameter("blobs", "true").build()))

    private suspend fun get(start: HttpUrl): String = withContext(Dispatchers.IO) {
        var url = start
        repeat(4) {
            val call = client.newCall(Request.Builder().url(url).build())
            val (body, next) = coroutineScope {
                val stopper = launch { try { awaitCancellation() } finally { call.cancel() } }
                try {
                    call.execute().use { response ->
                        val code = response.code
                        when {
                            response.isRedirect -> null to (response.header("Location")?.let(url::resolve)?.takeIf(::isHuggingFaceHost)
                                ?: throw IOException("Hugging Face sent this app somewhere unknown, so it stopped. (Code: SITE)"))
                            code == 401 || code == 404 -> throw IOException("That model wasn't found, or it isn't public. (Code: 404)")
                            code == 429 -> throw IOException("Too many searches for now. Wait a bit, then try again. (Code: 429)")
                            !response.isSuccessful -> throw IOException("Hugging Face has a problem. Try again soon. (Code: $code)")
                            response.body.source().request(MAX_BYTES + 1) -> throw IOException("Hugging Face's answer is too long to read. (Code: SIZE)")
                            else -> response.body.string() to null
                        }
                    }
                } finally {
                    stopper.cancel()
                }
            }
            if (body != null) return@withContext body
            url = next!!
        }
        throw IOException("Hugging Face kept sending this app elsewhere. (Code: SITE)")
    }
}

/** What to show when a question to Hugging Face failed. */
internal fun hubError(failure: Exception): String = when {
    failure is JSONException -> "Hugging Face sent an answer this app can't read. (Code: ANSWER)"
    "(Code: " in failure.message.orEmpty() -> failure.message!!
    else -> "Can't reach Hugging Face. Check your connection and try again. (Code: OFFLINE)"
}
