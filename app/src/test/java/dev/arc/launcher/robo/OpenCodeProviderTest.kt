package dev.arc.launcher.robo

import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.HttpResponse
import dev.arc.launcher.data.ai.HttpTransport
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.ProviderKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** OpenCode presets: Zen hits the documented endpoint; Go falls back past 404s and sends a Bearer key. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OpenCodeProviderTest {

    private class RecordingTransport(private val okHost: String) : HttpTransport {
        val urls = mutableListOf<String>()
        val auth = mutableListOf<String?>()
        val sessions = mutableListOf<String?>()
        override fun post(url: String, headers: Map<String, String>, body: String, onLine: ((String) -> Unit)?): HttpResponse {
            urls += url
            auth += headers["authorization"]
            sessions += headers["x-opencode-session"]
            if (!url.startsWith(okHost)) return HttpResponse(404, "not found")
            onLine?.invoke("data: {\"choices\":[{\"delta\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}")
            onLine?.invoke("data: [DONE]")
            return HttpResponse(200, "")
        }
    }

    @Test
    fun zenUsesDocumentedChatCompletionsEndpoint() = runBlocking {
        val t = RecordingTransport("https://opencode.ai/inference/openai/v1/chat/completions")
        val r = LlmClient.create(AiConfig(provider = ProviderKind.OPENCODE_ZEN), "sk-test", t)
            .chat("sys", listOf(ChatMsg.User("ping")))
        assertEquals("OK", r.text)
        assertEquals("https://opencode.ai/inference/openai/v1/chat/completions", t.urls.single())
        assertEquals("Bearer sk-test", t.auth.single())
        assertEquals(null, t.sessions.single()) // Zen doesn't need it
    }

    @Test
    fun goFallsBackPast404AndRemembersTheWorkingBase() = runBlocking {
        val t = RecordingTransport("https://opencode.ai/inference/go/v1/")
        val client = LlmClient.create(AiConfig(provider = ProviderKind.OPENCODE_GO), "sk-go", t)
        assertEquals("OK", client.chat("sys", listOf(ChatMsg.User("ping"))).text)
        val probes = t.urls.size
        assertTrue(t.urls.first().startsWith("https://opencode.ai/inference/go/openai/v1"))
        // Second call goes straight to the remembered base, no more probing.
        assertEquals("OK", client.chat("sys", listOf(ChatMsg.User("again"))).text)
        assertEquals(probes + 1, t.urls.size)
        assertTrue(t.urls.last().startsWith("https://opencode.ai/inference/go/v1/"))
        // Go requires one stable session id per conversation on every request.
        assertTrue(t.sessions.all { !it.isNullOrBlank() })
        assertEquals(1, t.sessions.toSet().size)
    }
}
