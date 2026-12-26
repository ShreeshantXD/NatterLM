package dev.natter.mobile

import dev.natter.mobile.agent.ToolActivity
import dev.natter.mobile.agent.ToolCallingLoop
import dev.natter.mobile.agent.ToolsNotSupportedException
import dev.natter.mobile.agent.buildChatSystemPrompt
import dev.natter.mobile.search.SafeWebFetcher
import dev.natter.mobile.search.SearchProvider
import dev.natter.mobile.search.SearchResponse
import dev.natter.mobile.search.SearchResult
import dev.natter.mobile.search.WebFetchException
import dev.natter.mobile.search.WebSearchTool
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolInputRepair
import dev.natter.mobile.tools.ToolOutputBudget
import dev.natter.mobile.tools.ToolRuntime
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.time.ZoneId
import java.time.ZonedDateTime

class WebToolsTest {

    @Test
    fun ssrfBlocksPrivateLoopbackMetadataAndInvalidSchemes() {
        val blockedAddresses = listOf(
            "127.0.0.1",
            "10.0.0.1",
            "172.16.0.1",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "::1",
            "fc00::1",
            "fe80::1",
        )
        blockedAddresses.forEach { ip ->
            assertFalse("Expected $ip to be blocked", SafeWebFetcher.isPublicAddress(InetAddress.getByName(ip)))
        }
        val ipv4MappedLoopback = InetAddress.getByAddress(
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 127, 0, 0, 1),
        )
        assertFalse("Expected ::ffff:127.0.0.1 to be blocked", SafeWebFetcher.isPublicAddress(ipv4MappedLoopback))

        listOf("1.1.1.1", "93.184.216.34", "2606:4700:4700::1111").forEach { ip ->
            assertTrue("Expected $ip to be public", SafeWebFetcher.isPublicAddress(InetAddress.getByName(ip)))
        }

        listOf("file:///etc/passwd", "ftp://example.com", "http://localhost:8080", "http://ollama.local", "https://user:pass@example.com").forEach { url ->
            try {
                SafeWebFetcher.validatePublicHttpUri(url)
                fail("Expected $url to be rejected")
            } catch (_: WebFetchException) {
            }
        }
    }

    @Test
    fun safeWebFetcherRejectsPrivateDnsResolutionBeforeConnect() = runBlocking {
        val fetcher = SafeWebFetcher(
            resolveDns = { listOf(InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))) },
        )
        try {
            fetcher.fetch("https://example.com/latest")
            fail("Expected private DNS resolution to be blocked")
        } catch (expected: WebFetchException) {
            assertTrue(expected.message.orEmpty().contains("non-public", ignoreCase = true))
        }
    }

    @Test
    fun systemPromptRespectsLightweightDefaultAndCustomOverrides() {
        assertNull(buildChatSystemPrompt(webToolsEnabled = false, customSystemPrompt = "   "))

        val fixedNow = ZonedDateTime.of(2026, 12, 18, 0, 30, 0, 0, ZoneId.of("UTC"))
        val webOnly = buildChatSystemPrompt(webToolsEnabled = true, now = fixedNow)
        assertNotNull(webOnly)
        assertTrue(webOnly!!.contains("2026-12-18 00:30 UTC"))
        assertTrue(webOnly.contains("web_search"))
        assertTrue(webOnly.contains("web_fetch"))

        val combined = buildChatSystemPrompt(
            webToolsEnabled = true,
            customSystemPrompt = "Answer in bullet points.",
            webToolsGuidanceOverride = "Only search for 2026 release notes.",
            now = fixedNow,
        )!!
        assertTrue(combined.contains("Only search for 2026 release notes."))
        assertTrue(combined.contains("User instructions:\nAnswer in bullet points."))
    }

    @Test
    fun toolCallingLoopExecutesSearchToolAndStreamsFinalReply() = runBlocking {
        val seenSources = mutableListOf<Pair<String, String>>()
        val fakeProvider = object : SearchProvider {
            override val name = "DuckDuckGo"
            override suspend fun search(query: String, incognito: Boolean): SearchResponse {
                assertTrue(incognito)
                return SearchResponse(query, listOf(SearchResult("Kotlin Release", "https://kotlinlang.org", "Kotlin 2.2 notes")))
            }
        }
        val runtime = ToolRuntime(listOf(WebSearchTool(fakeProvider) { title, url -> seenSources += title to url }))
        var step = 0
        val backend = object : InferenceBackend {
            override suspend fun listModels() = listOf("test-model")
            override suspend fun streamChat(
                model: String,
                turns: List<ChatTurn>,
                thinkingEffort: String?,
                onThinking: suspend (String) -> Unit,
                toolDefinitions: JSONArray,
                onToolCall: suspend (BackendToolCall) -> Unit,
                onToken: suspend (String) -> Unit,
            ): ContextUsage? {
                step++
                if (step == 1) {
                    onToolCall(BackendToolCall("call-1", "web_search", """{"query":"kotlin 2.2"}"""))
                } else {
                    assertTrue(turns.any { it.role == "tool" && it.content.contains("Kotlin 2.2 notes") })
                    onToken("Kotlin 2.2 ")
                    onToken("is released.")
                }
                return null
            }
        }

        val streamed = StringBuilder()
        val activities = mutableListOf<ToolActivity>()
        val result = ToolCallingLoop(backend, runtime, defaultSystemPrompt = null, onToolActivity = { activities += it }).run(
            model = "test-model",
            inputTurns = listOf(ChatTurn("user", "Latest Kotlin version?")),
            context = ToolContext("chat-1", incognito = true),
            onToken = { streamed.append(it) },
        )

        assertEquals(2, result.steps)
        assertEquals("Kotlin 2.2 is released.", streamed.toString())
        assertEquals(listOf("Kotlin Release" to "https://kotlinlang.org"), seenSources)
        assertEquals(2, activities.size)
        assertEquals("web_search", activities[0].toolName)
        assertEquals("kotlin 2.2", activities[0].target)
        assertFalse(activities[0].finished)
        assertTrue(activities[1].finished)
        assertEquals("1 results", activities[1].note)
    }

    @Test
    fun openAiSseParserIgnoresJsonNullContentAndReasoningDuringToolDeltas() {
        val fragments = sortedMapOf<Int, OpenAiToolFragment>()
        val line1 = """{"choices":[{"delta":{"content":null,"reasoning_content":null,"tool_calls":[{"index":0,"id":"call_1","function":{"name":"web_search","arguments":"{\"query\":"}}]}}]}"""
        val line2 = """{"choices":[{"delta":{"content":null,"tool_calls":[{"index":0,"function":{"arguments":"\"kotlin\"}"}}]}}]}"""

        val parsed1 = parseOpenAiSseDataLine(line1, fragments)
        val parsed2 = parseOpenAiSseDataLine(line2, fragments)

        assertNotNull(parsed1)
        assertNotNull(parsed2)
        assertNull(parsed1!!.token)
        assertNull(parsed1.thinking)
        assertNull(parsed2!!.token)
        val call = fragments[0]!!.toCall()
        assertEquals("call_1", call.id)
        assertEquals("web_search", call.name)
        assertEquals("""{"query":"kotlin"}""", call.arguments)
    }

    @Test
    fun parallelToolCallsWithoutIndexOrIdStaySeparate() {
        val fragments = sortedMapOf<Int, OpenAiToolFragment>()
        parseOpenAiSseDataLine("""{"choices":[{"delta":{"tool_calls":[{"id":"a","function":{"name":"one","arguments":"{}"}},{"id":"b","function":{"name":"two","arguments":"{"}}]}}]}""", fragments)
        parseOpenAiSseDataLine("""{"choices":[{"delta":{"tool_calls":[{"function":{"arguments":"}"}}]}}]}""", fragments)
        assertEquals(listOf("one", "two"), fragments.values.map { it.toCall().name })
        assertEquals("{}", fragments[1]!!.toCall().arguments)
        assertFalse(OpenAiToolFragment().toCall().id == OpenAiToolFragment().toCall().id)
    }

    @Test
    fun plainHttpIsLimitedToPrivateHosts() {
        listOf("localhost", "nas.local", "192.168.1.4", "10.0.0.2", "127.0.0.1", "::1", "fd00::1", "fe80::1").forEach { assertTrue(it, isPrivateHost(it)) }
        listOf("fdic.gov", "fc.example.com", "8.8.8.8", "2606:4700::1").forEach { assertFalse(it, isPrivateHost(it)) }
    }

    @Test
    fun longToolOutputKeepsBothEndsAndWholeCharacters() {
        val lines = (1..1_000).joinToString("\n") { "line $it" }
        val cut = ToolOutputBudget().limit(lines, null)
        assertTrue(cut.length < 8_200)
        assertTrue(cut.startsWith("line 1\n") && cut.endsWith("\nline 1000"))
        assertTrue(cut.lines().filterNot { it.startsWith("[...") }.all { it in lines.lines() })
        val emoji = ToolOutputBudget().limit("a" + "\uD83D\uDE00".repeat(6_000), null)
        assertFalse(String(emoji.toByteArray()).contains('?'))
    }

    @Test
    fun toolInputAcceptsNamesFromOtherApps() {
        val schema = JSONObject("""{"properties":{"filename":{"type":"string"},"edits":{"type":"array","items":{"type":"object","properties":{"old_text":{"type":"string"},"new_text":{"type":"string"}}}}},"required":["filename","edits"]}""")
        val listed = ToolInputRepair.parse("""{"file_path":"a.docx","edits":[{"oldText":"x","new_string":"y"}]}""", schema)
        assertEquals("a.docx", listed.getString("filename"))
        assertEquals("y", listed.getJSONArray("edits").getJSONObject(0).getString("new_text"))
        val single = ToolInputRepair.parse("""{"path":"a.docx","old_string":"x","new_string":"y"}""", schema)
        assertEquals("x", single.getJSONArray("edits").getJSONObject(0).getString("old_text"))
        val error = runCatching { ToolInputRepair.parse("""{"filename":"a.docx"}""", schema) }.exceptionOrNull()
        assertTrue(error!!.message!!.contains("edits (array, required)"))
    }

    @Test
    fun rememberingAsksOnceOutsideTextWasRead() = runBlocking {
        fun tool(label: String, outside: Boolean) = object : dev.natter.mobile.tools.Tool {
            override val name = label
            override val description = label
            override val inputSchema = JSONObject()
            override val permission = dev.natter.mobile.tools.ToolPermission.ALLOW
            override val outsideContent = outside
            override val askAfterOutsideContent = !outside
            override suspend fun execute(context: ToolContext, arguments: JSONObject) = "ok"
        }
        var asked = 0
        val runtime = ToolRuntime(listOf(tool("page", true), tool("memory", false)), authorize = { _, _, _ -> asked++; false })
        suspend fun call(name: String) = runtime.execute(ToolContext("chat"), dev.natter.mobile.tools.ToolCall("1", name, "{}"))
        assertFalse(call("memory").isError)
        assertEquals(0, asked)
        call("page")
        assertTrue(call("memory").isError)
        assertEquals(1, asked)
    }

    @Test
    fun markdownTableKeepsEscapedPipes() {
        assertEquals(listOf("a|b", "c"), splitMarkdownTableRow("""| a\|b | c |"""))
    }

    @Test
    fun toolCallingLoopThrowsToolsNotSupportedForNonToolModels() = runBlocking {
        val fakeProvider = object : SearchProvider {
            override val name = "DuckDuckGo"
            override suspend fun search(query: String, incognito: Boolean) = SearchResponse(query, emptyList())
        }
        val runtime = ToolRuntime(listOf(WebSearchTool(fakeProvider)))
        val backend = object : InferenceBackend {
            override suspend fun listModels() = listOf("gemma2")
            override suspend fun streamChat(
                model: String,
                turns: List<ChatTurn>,
                thinkingEffort: String?,
                onThinking: suspend (String) -> Unit,
                toolDefinitions: JSONArray,
                onToolCall: suspend (BackendToolCall) -> Unit,
                onToken: suspend (String) -> Unit,
            ): ContextUsage? {
                throw OllamaHttpException(400, """{"error":"registry.ollama.ai/library/gemma2:latest does not support tools"}""")
            }
        }

        try {
            ToolCallingLoop(backend, runtime).run(
                model = "gemma2",
                inputTurns = listOf(ChatTurn("user", "Latest news?")),
                context = ToolContext("chat-2"),
                onToken = {},
            )
            fail("Expected ToolsNotSupportedException")
        } catch (_: ToolsNotSupportedException) {
        }
    }

    @Test
    fun toolInputRepairValidatesRequiredFields() {
        val schema = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().put("query", JSONObject().put("type", "string")))
            .put("required", JSONArray().put("query"))
        val repaired = ToolInputRepair.parse("```json\n{\"query\": 2026}\n```", schema)
        assertEquals("2026", repaired.getString("query"))
        schema.getJSONObject("properties").put("label", JSONObject().put("type", "string"))
        assertEquals("", ToolInputRepair.parse("""{"query":"a","label":null}""", schema).optString("label"))
    }

    @Test
    fun liteModeStripsSystemPromptAndErrorSummarizerFormatsFailures() {
        val stripped = buildChatSystemPrompt(
            webToolsEnabled = true,
            customSystemPrompt = "Be verbose",
            liteMode = true,
            agentMode = true,
            personalityPrompt = "Speak like a pirate",
            projectInstructions = "Use Kotlin",
        )
        assertNull(stripped)

        val oom = ErrorSummarizer.summarize(
            OllamaHttpException(500, """{"error":"unable to allocate CUDA_Host buffer"}"""),
            model = "qwen2.5:14b",
            summarizedEnabled = true,
        )
        assertTrue(oom.message.contains("out of memory", ignoreCase = true))
        assertTrue(oom.details.orEmpty().contains("HTTP 500"))

        val raw = ErrorSummarizer.summarize(
            OllamaHttpException(500, """{"error":"unable to allocate CUDA_Host buffer"}"""),
            model = "qwen2.5:14b",
            summarizedEnabled = false,
        )
        assertEquals("unable to allocate CUDA_Host buffer", raw.message)
    }
}
