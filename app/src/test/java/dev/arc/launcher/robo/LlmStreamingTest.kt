package dev.arc.launcher.robo

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.HttpResponse
import dev.arc.launcher.data.ai.HttpTransport
import dev.arc.launcher.data.ai.OpenAiClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Streaming plumbing behind the fast first word: warm-up and cancellation of replaced requests. */
@RunWith(AndroidJUnit4::class)
class LlmStreamingTest {

    private fun chunk(text: String) = "data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}"

    @Test
    fun cancelledRequestStopsStreamingIntoCallbacks() = runBlocking {
        val firstSeen = CompletableDeferred<Unit>()
        val resume = CountDownLatch(1)
        var abortedBy: Throwable? = null
        val transport = HttpTransport { _, _, _, onLine ->
            onLine!!(chunk("Sure."))
            resume.await(5, TimeUnit.SECONDS)
            try { onLine(chunk(" More.")) } catch (e: Throwable) { abortedBy = e; throw e }
            HttpResponse(200, "")
        }
        val client = OpenAiClient("https://example.com/v1", "k", "m", transport)
        val texts = mutableListOf<String>()
        val call = async(Dispatchers.Default) {
            client.chat("sys", listOf(ChatMsg.User("hi"))) { texts += it; if (it == "Sure.") firstSeen.complete(Unit) }
        }
        withTimeout(5_000) { firstSeen.await() }
        call.cancel()
        resume.countDown()
        runCatching { call.await() }
        Thread.sleep(200)
        assertEquals(listOf("Sure."), texts)
        assertTrue(abortedBy is kotlinx.coroutines.CancellationException)
    }

    @Test
    fun warmUpHitsTheChatEndpointHost() {
        var warmed = ""
        val transport = object : HttpTransport {
            override fun post(url: String, headers: Map<String, String>, body: String, onLine: ((String) -> Unit)?) = HttpResponse(200, "")
            override fun warm(url: String) { warmed = url }
        }
        OpenAiClient("https://opencode.ai/inference/go/openai/v1", "k", "m", transport).warmUp()
        assertEquals("https://opencode.ai/inference/go/openai/v1/chat/completions", warmed)
    }
}
