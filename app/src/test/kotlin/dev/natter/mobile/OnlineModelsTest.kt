package dev.natter.mobile

import dev.natter.mobile.online.agreementKey
import dev.natter.mobile.online.awaitCallback
import dev.natter.mobile.online.builtInModels
import dev.natter.mobile.online.callbackCode
import dev.natter.mobile.online.codeReplyError
import dev.natter.mobile.online.freeMessagesLeft
import dev.natter.mobile.online.freeModelIds
import dev.natter.mobile.online.pkceChallenge
import dev.natter.mobile.online.signInUrl
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLDecoder

class OnlineModelsTest {

    @Test
    fun pkceChallengeMatchesTheExampleInRfc7636() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", pkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test
    fun theSignInPageGetsACallbackOnlyWhenTheBrowserCanReturn() {
        val url = signInUrl("abc", "http://localhost:5000/callback", "s1")
        assertTrue(url.contains("callback_url=http%3A%2F%2Flocalhost%3A5000%2Fcallback") && url.contains("state=s1") && url.contains("code_challenge=abc&code_challenge_method=S256"))
        assertFalse(signInUrl("abc", null, "").let { it.contains("callback_url") || it.contains("state=") })
    }

    @Test
    fun onlyTheCallbackWithOurStateGivesACode() {
        assertEquals("a/b", callbackCode("GET /callback?code=a%2Fb&state=s1 HTTP/1.1", "s1"))
        listOf(
            "GET /callback?code=x&state=S1 HTTP/1.1", "GET /callback?code=x HTTP/1.1", "GET /callback?code=&state=s1 HTTP/1.1",
            "GET /callback/x?code=x&state=s1 HTTP/1.1", "GET /favicon.ico HTTP/1.1", "POST /callback?code=x&state=s1 HTTP/1.1", "",
        ).forEach { assertNull(it, callbackCode(it, "s1")) }
    }

    @Test
    fun theWaitGoesOnPastOtherRequests() = runBlocking {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val code = async { awaitCallback(server, "s1", 5_000) }
            fun get(path: String) = kotlinx.coroutines.Dispatchers.IO.let {
                async(it) { (URL("http://127.0.0.1:${server.localPort}$path").openConnection() as HttpURLConnection).responseCode }
            }
            assertEquals(404, get("/favicon.ico").await())
            assertEquals(404, get("/callback?code=x&state=wrong").await())
            assertEquals(200, get("/callback?code=good&state=s1").await())
            assertEquals("good", code.await())
        }
    }

    @Test
    fun onlyTextModelsThatCostNothingAreFree() {
        fun model(id: String, prompt: String, completion: String, vararg output: String) =
            """{"id":"$id","pricing":{"prompt":"$prompt","completion":"$completion"},"architecture":{"output_modalities":[${output.joinToString { "\"$it\"" }}]}}"""
        val body = """{"data":[${model("a:free", "0", "0", "text")},${model("paid", "0", "0.000001", "text")},${model("router", "-1", "-1", "text")},
            ${model("music", "0", "0", "text", "audio")},{"id":"unknown"}]}"""
        assertEquals(listOf("a:free"), freeModelIds(body))
    }

    @Test
    fun whatIsLeftTodayIsShownOnlyWhenTheServiceSaysSo() {
        assertEquals("7 of 50 free messages left today.", freeMessagesLeft("""{"data":{"free_model_daily_requests":{"used":43,"limit":50,"remaining":7}}}"""))
        assertNull(freeMessagesLeft("""{"data":{}}"""))
        assertTrue(codeReplyError("Provider request failed with status 429", true).endsWith("(Code: FREE-LIMIT)"))
        assertTrue(codeReplyError("HTTP 429", false).endsWith("(Code: 429)"))
    }

    @Test
    fun zaiWithoutAModelListGetsItsFreeModels() {
        assertEquals(listOf("glm-4.7-flash", "glm-4.5-flash"), builtInModels("https://api.z.ai/api/paas/v4", 404))
        assertNull(builtInModels("https://api.z.ai/api/paas/v4", 401))
        assertNull(builtInModels("https://api.groq.com/openai/v1", 404))
    }

    @Test
    fun savedProvidersFromBeforeStillLoad() {
        val rows = parseProviderRows("""[{"id":"1","name":"Old","endpoint":"https://a.example/v1","secret":"x"},{"id":"2","name":"Free","endpoint":"https://openrouter.ai/api/v1","freeOnly":true},{"name":"broken"}]""")
        assertEquals(listOf(false, true), rows.map { it.freeOnly })
        assertEquals(emptyList<ApiProviderProfile>(), parseProviderRows("not json"))
    }

    @Test
    fun agreementIsPerHostAndNotNeededOnThePrivateNetwork() {
        assertEquals("agreed_api.groq.com", agreementKey("https://API.groq.com/openai/v1"))
        assertEquals(agreementKey("https://a.example/v1"), agreementKey("https://a.example:8443/other"))
        listOf("http://192.168.1.20:11434", "http://127.0.0.1:8080/v1", "http://localhost/v1", "http://pc.local/v1", "http://[::1]:80/v1", "not an address")
            .forEach { assertNull(it, agreementKey(it)) }
    }

    @Test
    fun reportsLeaveOutTheReplyUnlessAskedAndStayShort() {
        val plain = URLDecoder.decode(reportUrl("Something else", "qwen", reportService(false, null), "1.0", null), "UTF-8")
        assertTrue(plain.startsWith("https://github.com/ShreeshantXD/NatterLM/issues/new?title=") && "Service: Ollama" in plain)
        assertFalse("Reply:" in plain)
        val long = reportUrl("Something else", "qwen", "phone", "1.0", "é 😀 ".repeat(3_000))
        assertTrue(long.length in 3_000..6_000)
        assertTrue("(shortened)" in URLDecoder.decode(long, "UTF-8"))
        assertEquals("local server", reportService(false, "http://192.168.1.5/v1"))
        assertEquals("online (api.z.ai)", reportService(false, "https://api.z.ai/api/paas/v4"))
    }
}
