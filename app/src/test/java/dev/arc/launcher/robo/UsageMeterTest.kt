package dev.arc.launcher.robo

import androidx.test.core.app.ApplicationProvider
import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.AnthropicClient
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.Cost
import dev.arc.launcher.data.ai.GeminiClient
import dev.arc.launcher.data.ai.HttpResponse
import dev.arc.launcher.data.ai.HttpTransport
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.MeteredClient
import dev.arc.launcher.data.ai.OllamaClient
import dev.arc.launcher.data.ai.OpenAiClient
import dev.arc.launcher.data.ai.Price
import dev.arc.launcher.data.ai.PriceTable
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.Usage
import dev.arc.launcher.data.ai.UsageFeature
import dev.arc.launcher.data.ai.UsageMeter
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Usage parsing from streamed replies, cost estimates, and the free-mode / budget gate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UsageMeterTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var now = 1_766_534_400_000L // 2025-12-24T00:00Z
    private lateinit var meter: UsageMeter
    private var previous: UsageMeter? = null

    @Before fun setUp() {
        previous = UsageMeter.current
        meter = UsageMeter(ctx.getSharedPreferences("usage_test_${System.nanoTime()}", 0), { now }, ZoneOffset.UTC)
        UsageMeter.current = meter
    }

    @After fun tearDown() { UsageMeter.current = previous }

    /** Replays [lines] as a 2xx stream; [codes] (optional) answers the first requests with other statuses. */
    private class Fake(private val lines: List<String>, private val codes: MutableList<Pair<Int, String>> = mutableListOf()) : HttpTransport {
        val bodies = mutableListOf<JSONObject>()
        override fun post(url: String, headers: Map<String, String>, body: String, onLine: ((String) -> Unit)?): HttpResponse {
            bodies += JSONObject(body)
            codes.removeFirstOrNull()?.let { return HttpResponse(it.first, it.second) }
            lines.forEach { onLine?.invoke(it) }
            return HttpResponse(200, "")
        }
    }

    // ---- Parsing usage from streams ----

    @Test fun openAiAsksForUsageAndReadsTheFinalUsageChunk() = runBlocking {
        val t = Fake(listOf(
            """data: {"choices":[{"delta":{"content":"Hi"},"finish_reason":null}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
            """data: {"choices":[],"usage":{"prompt_tokens":120,"completion_tokens":8,"prompt_tokens_details":{"cached_tokens":100}}}""",
            "data: [DONE]",
        ))
        val r = OpenAiClient("https://x/v1", "k", "m", t).chat("s", listOf(ChatMsg.User("q")))
        assertEquals("Hi", r.text)
        assertEquals(Usage(120, 8, 100), r.usage)
        assertTrue(t.bodies.single().getJSONObject("stream_options").getBoolean("include_usage"))
    }

    @Test fun openAiRetriesWithoutStreamOptionsWhenTheServerRejectsIt() = runBlocking {
        val t = Fake(
            listOf("""data: {"choices":[{"delta":{"content":"ok"}}]}"""),
            mutableListOf(400 to """{"error":{"message":"Unrecognized request argument: stream_options"}}"""),
        )
        val r = OpenAiClient("https://strict.example/v1", "k", "m", t).chat("s", listOf(ChatMsg.User("q")))
        assertEquals("ok", r.text)
        assertNull(r.usage)
        assertEquals(2, t.bodies.size)
        assertFalse(t.bodies[1].has("stream_options"))
    }

    @Test fun anthropicUsageCombinesStartAndDelta() = runBlocking {
        val t = Fake(listOf(
            """data: {"type":"message_start","message":{"usage":{"input_tokens":10,"cache_read_input_tokens":90,"cache_creation_input_tokens":0,"output_tokens":1}}}""",
            """data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Yo"}}""",
            """data: {"type":"content_block_stop","index":0}""",
            """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":25}}""",
        ))
        val r = AnthropicClient("https://x", "k", "claude-haiku-5-5", t).chat("s", listOf(ChatMsg.User("q")))
        assertEquals(Usage(100, 25, 90), r.usage)
    }

    @Test fun geminiAndOllamaUsage() = runBlocking {
        val g = Fake(listOf(
            """data: {"candidates":[{"content":{"parts":[{"text":"a"}]}}],"usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":1}}""",
            """data: {"candidates":[{"content":{"parts":[{"text":"b"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":2,"cachedContentTokenCount":3}}""",
        ))
        assertEquals(Usage(5, 2, 3), GeminiClient("https://x", "k", "gemini", g).chat("s", listOf(ChatMsg.User("q"))).usage)
        val o = Fake(listOf(
            """{"message":{"content":"hi"},"done":false}""",
            """{"message":{"content":""},"done":true,"prompt_eval_count":30,"eval_count":4}""",
        ))
        assertEquals(Usage(30, 4), OllamaClient("http://192.168.1.2:11434", "llama", o).chat("s", listOf(ChatMsg.User("q"))).usage)
    }

    @Test fun createdClientsAreMeteredPerFeature() = runBlocking {
        val t = Fake(listOf("""data: {"choices":[],"usage":{"prompt_tokens":1000000,"completion_tokens":1000000}}"""))
        val zen = LlmClient.create(AiConfig(ProviderKind.OPENCODE_ZEN, "deepseek-v4.1-flash"), "sk-test", t, UsageFeature.CAMERA)
        assertTrue(zen is MeteredClient)
        zen.chat("s", listOf(ChatMsg.User("q")))
        val go = LlmClient.create(AiConfig(ProviderKind.OPENCODE_GO, "deepseek-v4.1-flash-fast"), "oc_sk_x", t, UsageFeature.CHAT)
        go.chat("s", listOf(ChatMsg.User("q")))
        go.chat("s", listOf(ChatMsg.User("q")))
        val month = meter.month()
        assertEquals(1L, month.byFeature[UsageFeature.CAMERA]!!.calls)
        assertEquals(0.60, month.byFeature[UsageFeature.CAMERA]!!.usd, 1e-9) // $0.12 in + $0.48 out per 1M
        assertEquals(2L, month.byFeature[UsageFeature.CHAT]!!.includedCalls)
        assertEquals(0.0, month.byFeature[UsageFeature.CHAT]!!.usd, 0.0)
        assertEquals(3L, meter.today().total.calls)
        assertEquals(UsageFeature.CAMERA, month.top(1).single().first) // most spend first
    }

    @Test fun featureIsInferredFromTheCaller() {
        fun frame(c: String, m: String = "invoke") = StackTraceElement(c, m, "F.kt", 1)
        assertEquals(UsageFeature.EXPLAIN, UsageFeature.infer(arrayOf(frame("dev.arc.launcher.data.ai.LlmClient\$Companion", "create"), frame("dev.arc.launcher.data.agent.AgentController", "explain"))))
        assertEquals(UsageFeature.AGENT, UsageFeature.infer(arrayOf(frame("dev.arc.launcher.data.agent.AgentController", "start"))))
        assertEquals(UsageFeature.CAMERA, UsageFeature.infer(arrayOf(frame("dev.arc.launcher.data.vision.CameraExplainer\$Companion\$forApp\$1"))))
        assertEquals(UsageFeature.LEARN_SUMMARY, UsageFeature.infer(arrayOf(frame("dev.arc.launcher.data.learn.LearnSummarizer\$Companion"))))
        assertEquals(UsageFeature.CHAT, UsageFeature.infer(arrayOf(frame("dev.arc.launcher.data.ai.Muse", "client"))))
        assertEquals(UsageFeature.OTHER, UsageFeature.infer(arrayOf(frame("java.lang.Thread"))))
    }

    // ---- Cost estimation ----

    @Test fun costEstimates() {
        val p = Price(1.0, 2.0, 0.1)
        assertEquals((900 * 1.0 + 100 * 0.1 + 50 * 2.0) / 1e6, p.cost(Usage(1000, 50, 100)), 1e-12)
        val prices = PriceTable.DEFAULTS
        assertEquals(Cost.Included, PriceTable.cost(ProviderKind.OPENCODE_GO, "deepseek-v4.1-flash-fast", Usage(10, 10), prices))
        assertEquals(Cost.Free, PriceTable.cost(ProviderKind.OLLAMA_LAN, "llama3.1", Usage(10, 10), prices))
        assertEquals(Cost.Unknown, PriceTable.cost(ProviderKind.OPENAI_COMPATIBLE, "mystery", Usage(10, 10), prices))
        val zen = PriceTable.cost(ProviderKind.OPENCODE_ZEN, "qwen3.8-flash", Usage(1_000_000, 0), prices) as Cost.Priced
        assertEquals(0.15, zen.usd, 1e-9)
        // Kokoro: $0.99 per 1M characters.
        assertEquals(0.99, meter.recordVoice("kokoro-82m", 1_000_000), 1e-9)
        assertEquals(1_000_000L, meter.month().byFeature[UsageFeature.VOICE_CLOUD]!!.chars)
        // Prices are editable.
        meter.setPrice("mystery", Price.parse("1 / 3"))
        assertEquals(Price(1.0, 3.0, 1.0), meter.prices()["mystery"])
        assertNull(Price.parse("cheap"))
        assertEquals(Price(0.12, 0.48, 0.0024), Price.parse("$0.12 / 0.48 / 0.0024"))
    }

    @Test fun daysRollOverButTheMonthKeepsCounting() {
        meter.recordVoice("kokoro-82m", 100)
        now += 86_400_000L
        meter.recordVoice("kokoro-82m", 50)
        assertEquals(50L, meter.today().total.chars)
        assertEquals(150L, meter.month().total.chars)
        now += 31 * 86_400_000L // January: a new month
        assertEquals(0L, meter.month().total.calls)
    }

    // ---- Free mode and the budget cap ----

    @Test fun freeModeRefusesPaidCallsButNotLocalOnesOrSetupChecks() = runBlocking {
        val t = Fake(listOf("""data: {"choices":[{"delta":{"content":"ok"}}]}"""))
        val cached = LlmClient.create(AiConfig(ProviderKind.OPENCODE_GO), "oc_sk_x", t, UsageFeature.CHAT)
        meter.freeMode = true
        try {
            LlmClient.create(AiConfig(ProviderKind.OPENCODE_GO), "oc_sk_x", t, UsageFeature.CHAT); fail()
        } catch (e: AiError.FreeMode) {
            assertTrue(e.message!!.startsWith("Free mode is on"))
            assertTrue(e.message!!.contains("instant commands"))
        }
        // A client made before free mode was switched on is refused per call, without any request.
        val before = t.bodies.size
        try { cached.chat("s", listOf(ChatMsg.User("q"))); fail() } catch (e: AiError.FreeMode) {}
        assertEquals(before, t.bodies.size)
        // Free sources still work, and so do the checks the user starts by hand.
        LlmClient.create(AiConfig(ProviderKind.OLLAMA_LAN, baseUrl = "http://192.168.1.2:11434"), null, t, UsageFeature.CHAT)
        LlmClient.create(AiConfig(ProviderKind.OPENCODE_GO), "oc_sk_x", t, UsageFeature.SETUP)
        assertFalse(meter.cloudVoiceAllowed())
        meter.freeMode = false
        assertTrue(meter.cloudVoiceAllowed())
    }

    @Test fun budgetCapSwitchesToFreeModeAndSaysSoOnce() {
        meter.budgetUsd = 1.0
        meter.recordVoice("kokoro-82m", 2_000_000) // $1.98
        assertNull(meter.refusal(ProviderKind.OPENCODE_ZEN, UsageFeature.CHAT)) // cap is off by default
        meter.budgetOn = true
        assertTrue(meter.budgetReached())
        assertTrue(meter.freeModeActive())
        assertFalse(meter.cloudVoiceAllowed())
        val first = meter.refusal(ProviderKind.OPENCODE_ZEN, UsageFeature.CHAT)
        assertTrue(first is AiError.BudgetReached)
        assertTrue(first!!.message!!.contains("$1.00"))
        now += UsageMeter.NOTICE_WINDOW_MS + 1
        assertTrue(meter.refusal(ProviderKind.OPENCODE_ZEN, UsageFeature.CHAT) is AiError.FreeMode)
        // Raising the cap lifts it.
        meter.budgetUsd = 5.0
        assertNull(meter.refusal(ProviderKind.OPENCODE_ZEN, UsageFeature.CHAT))
    }
}
