package dev.arc.launcher.robo

import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.HttpResponse
import dev.arc.launcher.data.ai.HttpTransport
import dev.arc.launcher.data.ai.OpenAiClient
import dev.arc.launcher.data.ai.UrlConnectionTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Auth headers must never follow a redirect to another host: a 3xx is an error, not a hop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RedirectSafetyTest {

    @Test
    fun clientTreatsA3xxAnswerAsAnError() = runBlocking {
        val transport = HttpTransport { _, _, _, _ -> HttpResponse(302, "") }
        val client = OpenAiClient("https://example.com/v1", "k", "m", transport)
        try {
            client.chat("sys", listOf(ChatMsg.User("hi")))
            fail("a redirect must fail the request")
        } catch (e: AiError.Unreachable) {
            assertTrue(e.message!!, e.message!!.contains("redirect"))
        }
    }

    /** A one-file HTTP server on loopback: answers every request with [reply] and counts requests. */
    private class TinyServer(private val reply: (port: Int) -> String) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val port get() = socket.localPort
        val hits = AtomicInteger()
        val sawKey = AtomicReference<String?>()
        private val thread = Thread {
            while (!socket.isClosed) {
                val s = runCatching { socket.accept() }.getOrNull() ?: break
                s.use {
                    hits.incrementAndGet()
                    val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    var length = 0
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                        val (k, v) = line.split(':', limit = 2).let { p -> p[0].lowercase() to p.getOrElse(1) { "" }.trim() }
                        if (k == "content-length") length = v.toIntOrNull() ?: 0
                        if (k == "x-api-key") sawKey.set(v)
                    }
                    repeat(length) { input.read() }
                    it.getOutputStream().apply { write(reply(port).toByteArray()); flush() }
                }
            }
        }.apply { isDaemon = true; start() }

        override fun close() = socket.close()
    }

    @Test
    fun transportDoesNotFollowRedirectsOrLeakHeaders() {
        val host = InetAddress.getLoopbackAddress().hostAddress
        // The "other host" a hostile or misconfigured endpoint points at: it must never be contacted.
        TinyServer { "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" }.use { elsewhere ->
            TinyServer { "HTTP/1.1 307 Temporary Redirect\r\nLocation: http://$host:${elsewhere.port}/steal\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" }.use { origin ->
                try {
                    UrlConnectionTransport.post("http://$host:${origin.port}/v1/chat/completions", mapOf("x-api-key" to "secret"), "{}", null)
                    fail("a redirect must fail the request")
                } catch (e: AiError.Unreachable) {
                    assertTrue(e.message!!, e.message!!.contains("redirect"))
                }
                assertEquals("the origin saw the request", 1, origin.hits.get())
                assertEquals("secret", origin.sawKey.get())
                assertEquals("nothing reached the redirect target", 0, elsewhere.hits.get())
                assertEquals(null, elsewhere.sawKey.get())
            }
        }
    }
}
