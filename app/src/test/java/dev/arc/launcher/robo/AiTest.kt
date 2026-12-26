package dev.arc.launcher.robo

import android.content.ComponentName
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.AnthropicClient
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.DeviceMoment
import dev.arc.launcher.data.ai.GeminiClient
import dev.arc.launcher.data.ai.HttpResponse
import dev.arc.launcher.data.ai.HttpTransport
import dev.arc.launcher.data.ai.KeyProvider
import dev.arc.launcher.data.ai.LaunchEvent
import dev.arc.launcher.data.ai.LauncherTools
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.OllamaClient
import dev.arc.launcher.data.ai.OpenAiClient
import dev.arc.launcher.data.ai.Predictor
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import dev.arc.launcher.data.ai.SemanticSearch
import dev.arc.launcher.data.ai.ToolCall
import dev.arc.launcher.data.ai.ToolDeps
import dev.arc.launcher.data.ai.ToolLoop
import dev.arc.launcher.data.ai.ToolResult
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Calendar
import javax.crypto.KeyGenerator

/** AI foundation: request shapes per provider, stream parsing, tool loop, key storage, prediction. */
@RunWith(AndroidJUnit4::class)
class AiTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private class FakeTransport(private val lines: List<String>, private val code: Int = 200, private val body: String = "") : HttpTransport {
        var url = ""
        var headers = emptyMap<String, String>()
        var sent = JSONObject()
        override fun post(url: String, headers: Map<String, String>, body: String, onLine: ((String) -> Unit)?): HttpResponse {
            this.url = url
            this.headers = headers
            this.sent = JSONObject(body)
            if (code in 200..299) lines.forEach { onLine?.invoke(it) }
            return HttpResponse(code, this.body)
        }
    }

    private fun app(label: String, pkg: String = "pkg.${label.lowercase().replace(" ", "")}") =
        AppInfo("$pkg/.Main#0", label, ComponentName(pkg, ".Main"), Process.myUserHandle(), false)

    private fun tools(launched: MutableList<String> = mutableListOf()) = LauncherTools(
        ToolDeps(
            context = ctx,
            apps = { listOf(app("Chrome"), app("Spotify"), app("Emirates NBD", "com.enbd.bank")) },
            launch = { launched += it.label },
            setTheme = { it.equals("matrix", true) },
            setLayout = { false },
            themeNames = { listOf("matrix") },
            layoutNames = { listOf("arc") },
            settings = AiSettings(ctx),
        )
    )

    // ---- tool registry ----

    @Test
    fun toolSchemasAreStrictObjects() {
        val specs = tools().specs
        assertTrue(specs.any { it.name == "open_app" })
        specs.forEach { s ->
            assertEquals(s.name, "object", s.schema.getString("type"))
            assertFalse(s.name, s.schema.getBoolean("additionalProperties"))
            val props = s.schema.getJSONObject("properties")
            val required = s.schema.getJSONArray("required")
            assertEquals("every property required for strict mode: ${s.name}", props.length(), required.length())
        }
        assertTrue(tools().requiresConfirm("start_message"))
        assertFalse(tools().requiresConfirm("open_app"))
    }

    @Test
    fun openAppUsesFuzzyAndSemanticMatching() = runTest {
        val launched = mutableListOf<String>()
        val t = tools(launched)
        assertFalse(t.execute(ToolCall("1", "open_app", JSONObject().put("name", "spotfy"))).isError)
        assertFalse(t.execute(ToolCall("2", "open_app", JSONObject().put("name", "my bank"))).isError)
        assertEquals(listOf("Spotify", "Emirates NBD"), launched)
        assertTrue(t.execute(ToolCall("3", "open_app", JSONObject().put("name", "zzzz"))).isError)
        assertTrue(t.execute(ToolCall("4", "set_alarm", JSONObject().put("hour", 25).put("minute", 0).put("label", ""))).isError)
    }

    // ---- provider request bodies ----

    private val history = listOf(
        ChatMsg.User("open chrome"),
        ChatMsg.Assistant("", listOf(ToolCall("toolu_1", "open_app", JSONObject().put("name", "chrome")))),
        ChatMsg.ToolResults(listOf(ToolResult("toolu_1", "open_app", "Opened Chrome."))),
    )

    @Test
    fun anthropicRequestShape() = runTest {
        val tr = FakeTransport(
            listOf(
                """data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Done"}}""",
                """data: {"type":"content_block_stop","index":0}""",
                """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
            )
        )
        val client = AnthropicClient("https://api.anthropic.com", "sk-test", "claude-haiku-5-5", tr)
        val streamed = StringBuilder()
        val r = client.chat("sys", history, tools().specs) { streamed.append(it) }
        assertEquals("https://api.anthropic.com/v1/messages", tr.url)
        assertEquals("sk-test", tr.headers["x-api-key"])
        assertEquals("2023-06-01", tr.headers["anthropic-version"])
        assertNull("Haiku has no server-side fallback", tr.headers["anthropic-beta"])
        val b = tr.sent
        assertEquals("claude-haiku-5-5", b.getString("model"))
        assertTrue(b.getBoolean("stream"))
        assertEquals("sys", b.getString("system"))
        val msgs = b.getJSONArray("messages")
        assertEquals("tool_use", msgs.getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("type"))
        val result = msgs.getJSONObject(2)
        assertEquals("user", result.getString("role"))
        assertEquals("toolu_1", result.getJSONArray("content").getJSONObject(0).getString("tool_use_id"))
        assertTrue(b.getJSONArray("tools").getJSONObject(0).has("input_schema"))
        assertEquals("Done", r.text)
        assertEquals("Done", streamed.toString())
    }

    @Test
    fun anthropicSonnetAddsFallbacks() = runTest {
        val tr = FakeTransport(emptyList())
        AnthropicClient("https://api.anthropic.com", "k", "claude-sonnet-5-5", tr).chat("s", listOf(ChatMsg.User("hi")))
        assertEquals("default", tr.sent.getString("fallbacks"))
        assertEquals("server-side-fallback-2026-07-01", tr.headers["anthropic-beta"])
    }

    @Test
    fun anthropicStreamRebuildsToolUseAndThinking() = runTest {
        val tr = FakeTransport(
            listOf(
                """data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"hmm"}}""",
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig"}}""",
                """data: {"type":"content_block_stop","index":0}""",
                """data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_9","name":"open_app","input":{}}}""",
                """data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"name\":"}}""",
                """data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"\"chrome\"}"}}""",
                """data: {"type":"content_block_stop","index":1}""",
                """data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
            )
        )
        val r = AnthropicClient("https://x", "k", "claude-haiku-5-5", tr).chat("s", listOf(ChatMsg.User("hi")))
        assertEquals("tool_use", r.stopReason)
        assertEquals("chrome", r.toolCalls.single().args.getString("name"))
        // Thinking block (with signature) is kept for verbatim replay.
        assertEquals("sig", r.native!!.getJSONObject(0).getString("signature"))
    }

    @Test
    fun openAiRequestShapeAndToolStreaming() = runTest {
        val tr = FakeTransport(
            listOf(
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"open_app","arguments":"{\"na"}}]}}]}""",
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"me\":\"chrome\"}"}}]},"finish_reason":"tool_calls"}]}""",
                "data: [DONE]",
            )
        )
        val r = OpenAiClient("https://api.openai.com", "sk", "gpt-4o-mini", tr).chat("sys", history, tools().specs)
        assertEquals("https://api.openai.com/v1/chat/completions", tr.url)
        assertEquals("Bearer sk", tr.headers["authorization"])
        val msgs = tr.sent.getJSONArray("messages")
        assertEquals("system", msgs.getJSONObject(0).getString("role"))
        assertEquals("tool", msgs.getJSONObject(3).getString("role"))
        assertEquals("function", tr.sent.getJSONArray("tools").getJSONObject(0).getString("type"))
        assertEquals("chrome", r.toolCalls.single().args.getString("name"))
        assertEquals("call_1", r.toolCalls.single().id)
    }

    @Test
    fun streamingHandsOverEachToolCallAsSoonAsItIsComplete() = runTest {
        // Records how many stream lines had arrived when each call was handed over.
        var linesSeen = 0
        val handed = mutableListOf<Pair<String, Int>>()
        fun transport(lines: List<String>) = HttpTransport { _, _, _, onLine ->
            lines.forEach { linesSeen++; onLine?.invoke(it) }
            HttpResponse(200, "")
        }
        val openAi = listOf(
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"open_app","arguments":"{\"name\":\"chrome\"}"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":1,"id":"c2","function":{"name":"web_search","arguments":"{\"query\":"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"arguments":"\"cats\"}"}}]},"finish_reason":"tool_calls"}]}""",
            "data: [DONE]",
        )
        val r = OpenAiClient("https://x/v1", "k", "m", transport(openAi)).chatStreaming("s", listOf(ChatMsg.User("hi")), emptyList()) {
            handed += it.name to linesSeen
        }
        // open_app is handed over when the second call starts (line 2), before the stream ends.
        assertEquals(listOf("open_app" to 2, "web_search" to 4), handed)
        assertEquals("cats", r.toolCalls[1].args.getString("query"))

        linesSeen = 0
        handed.clear()
        val anthropic = listOf(
            """data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"t1","name":"open_app","input":{}}}""",
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"name\":\"chrome\"}"}}""",
            """data: {"type":"content_block_stop","index":0}""",
            """data: {"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
            """data: {"type":"content_block_stop","index":1}""",
        )
        AnthropicClient("https://x", "k", "claude-haiku-5-5", transport(anthropic)).chatStreaming("s", listOf(ChatMsg.User("hi")), emptyList()) {
            handed += it.args.getString("name") to linesSeen
        }
        assertEquals(listOf("chrome" to 3), handed)
    }

    @Test
    fun geminiRequestShapeStripsUnsupportedSchemaKeys() = runTest {
        val tr = FakeTransport(listOf("""data: {"candidates":[{"content":{"parts":[{"text":"Hi"}]},"finishReason":"STOP"}]}"""))
        val r = GeminiClient("https://generativelanguage.googleapis.com", "g", "gemini-2.0-flash", tr).chat("sys", history, tools().specs)
        assertTrue(tr.url.endsWith("/v1beta/models/gemini-2.0-flash:streamGenerateContent?alt=sse"))
        assertEquals("g", tr.headers["x-goog-api-key"])
        val decl = tr.sent.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0)
        assertFalse(decl.getJSONObject("parameters").has("additionalProperties"))
        assertEquals("model", tr.sent.getJSONArray("contents").getJSONObject(1).getString("role"))
        assertEquals("Hi", r.text)
    }

    @Test
    fun ollamaParsesNdjson() = runTest {
        val tr = FakeTransport(listOf("""{"message":{"content":"Hel"}}""", """{"message":{"content":"lo"},"done":true}"""))
        val r = OllamaClient("http://192.168.1.10:11434", "llama3.1", tr).chat("s", listOf(ChatMsg.User("hi")))
        assertEquals("http://192.168.1.10:11434/api/chat", tr.url)
        assertEquals("Hello", r.text)
    }

    @Test
    fun httpErrorsBecomeFriendlyTypes() = runTest {
        suspend fun code(c: Int) = runCatching {
            AnthropicClient("https://x", "k", "m", FakeTransport(emptyList(), c, "{}")).chat("s", listOf(ChatMsg.User("hi")))
        }.exceptionOrNull()
        assertTrue(code(401) is AiError.InvalidKey)
        assertTrue(code(404) is AiError.ModelNotFound)
        assertTrue(code(429) is AiError.RateLimited)
        assertTrue(code(500) is AiError.Other)
    }

    @Test
    fun keysNeverGoOverPlainHttp() {
        LlmClient.requireSafeUrl("https://api.anthropic.com", hasKey = true)
        LlmClient.requireSafeUrl("http://192.168.1.10:11434", hasKey = false)
        try {
            LlmClient.requireSafeUrl("http://192.168.1.10:11434", hasKey = true); fail()
        } catch (_: AiError.Insecure) {}
        try {
            LlmClient.requireSafeUrl("http://example.com", hasKey = false); fail()
        } catch (_: AiError.Insecure) {}
    }

    @Test
    fun toolLoopRunsToolsAndAsksBeforeMessaging() = runTest {
        var round = 0
        val scripted = object : LlmClient {
            override val model = "fake"
            override suspend fun chat(system: String, messages: List<ChatMsg>, tools: List<dev.arc.launcher.data.ai.ToolSpec>, onText: (String) -> Unit) =
                when (round++) {
                    0 -> dev.arc.launcher.data.ai.LlmResult("", listOf(ToolCall("a", "start_message", JSONObject().put("recipient", "123").put("text", "hi"))), "tool_use")
                    else -> {
                        val last = messages.last() as ChatMsg.ToolResults
                        assertTrue("declined action reported as error", last.results.single().isError)
                        dev.arc.launcher.data.ai.LlmResult("Okay, cancelled.", emptyList(), "end_turn")
                    }
                }
        }
        var asked = false
        val answer = ToolLoop(scripted, tools(), confirm = { _, _ -> asked = true; false }).run("s", mutableListOf(ChatMsg.User("text 123 hi"))) {}
        assertTrue(asked)
        assertEquals("Okay, cancelled.", answer)
    }

    // ---- key storage ----

    @Test
    fun secureStoreRoundTripAndMask() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecureStore(ctx, KeyProvider { key })
        store.put(ProviderKind.CLAUDE, "sk-ant-abcdefghijkl1234")
        assertEquals("sk-ant-abcdefghijkl1234", store.get(ProviderKind.CLAUDE))
        assertEquals("sk-…1234", store.masked(ProviderKind.CLAUDE))
        val raw = ctx.getSharedPreferences(SecureStore.FILE, 0).getString("CLAUDE", "")!!
        assertFalse("ciphertext must not contain the key", raw.contains("abcdefghijkl"))
        // Re-encrypting uses a fresh IV.
        store.put(ProviderKind.CLAUDE, "sk-ant-abcdefghijkl1234")
        assertNotEquals(raw, ctx.getSharedPreferences(SecureStore.FILE, 0).getString("CLAUDE", ""))
        store.clear(ProviderKind.CLAUDE)
        assertNull(store.get(ProviderKind.CLAUDE))
    }

    @Test
    fun configDefaultsAreOff() {
        val c = AiConfig()
        assertEquals(ProviderKind.NONE, c.provider)
        assertTrue(c.neverSendNotifications)
        assertEquals("claude-haiku-5-5", c.copy(provider = ProviderKind.CLAUDE).effectiveModel)
    }

    // ---- on-device prediction & semantic search ----

    @Test
    fun predictorPrefersSameTimeOfDayAndRecent() {
        val cal = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 21, 8, 0) } // Monday 08:00
        val now = cal.timeInMillis
        val day = 86_400_000L
        val events = buildList {
            repeat(5) { add(LaunchEvent("spotify", now - (it + 1) * day, false, false)) } // mornings
            repeat(6) { add(LaunchEvent("netflix", now - (it + 1) * day + 13 * 3_600_000L, false, false)) } // 21:00
            add(LaunchEvent("old", now - 120 * day, false, false))
        }
        val ranked = Predictor.rank(events, DeviceMoment(now, charging = false, headphones = false))
        assertEquals("spotify", ranked.first())
        assertEquals("old", ranked.last())
        val evening = Predictor.rank(events, DeviceMoment(now + 13 * 3_600_000L, false, false))
        assertEquals("netflix", evening.first())
    }

    @Test
    fun semanticSearchExpandsPurposes() {
        val apps = listOf(app("Emirates NBD", "com.enbd.bank"), app("Spotify", "com.spotify.music"), app("Snapseed", "com.niksoftware.snapseed"))
        assertTrue("bank" in SemanticSearch.expand("banking"))
        assertEquals(listOf("Emirates NBD"), SemanticSearch.rank(apps, "my bank").map { it.label })
        assertEquals(listOf("Spotify"), SemanticSearch.rank(apps, "music").map { it.label })
        assertTrue(SemanticSearch.expand("zz").isEmpty())
    }
}
