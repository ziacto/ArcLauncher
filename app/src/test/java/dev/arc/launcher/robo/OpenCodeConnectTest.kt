package dev.arc.launcher.robo

import androidx.test.core.app.ApplicationProvider
import dev.arc.launcher.data.ai.Check
import dev.arc.launcher.data.ai.Checklist
import dev.arc.launcher.data.ai.ConnectFlow
import dev.arc.launcher.data.ai.ConnectState
import dev.arc.launcher.data.ai.HttpResponse
import dev.arc.launcher.data.ai.HttpTransport
import dev.arc.launcher.data.ai.OpenCodeConnect
import dev.arc.launcher.data.ai.OpenCodeProbe
import dev.arc.launcher.data.ai.UsageFeature
import dev.arc.launcher.data.ai.UsageMeter
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Connect OpenCode": key shape check, the clipboard only on a tap, and the checklist probes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OpenCodeConnectTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val goodKey = "oc_sk_" + "a1B2c3D4e5F6g7H8i9J0kLmN"

    @Test fun keyFormatIsCheckedLoosely() {
        assertEquals(OpenCodeConnect.KeyCheck.Ok(goodKey), OpenCodeConnect.checkKey("  $goodKey\n"))
        assertEquals(OpenCodeConnect.KeyCheck.Ok(goodKey), OpenCodeConnect.checkKey("Bearer $goodKey"))
        assertTrue(OpenCodeConnect.checkKey("sk-abcdefghijklmnopqrstu") is OpenCodeConnect.KeyCheck.Ok)
        assertEquals(OpenCodeConnect.KeyCheck.Empty, OpenCodeConnect.checkKey(null))
        assertEquals(OpenCodeConnect.KeyCheck.Empty, OpenCodeConnect.checkKey("   "))
        assertEquals(OpenCodeConnect.KeyCheck.NotAKey, OpenCodeConnect.checkKey("hello there, see you at 5"))
        assertEquals(OpenCodeConnect.KeyCheck.NotAKey, OpenCodeConnect.checkKey("oc_sk_short"))
        assertEquals(OpenCodeConnect.KeyCheck.NotAKey, OpenCodeConnect.checkKey("https://opencode.ai/console"))
        assertEquals(OpenCodeConnect.KeyCheck.NotAKey, OpenCodeConnect.checkKey("$goodKey extra words"))
    }

    @Test fun clipboardIsReadOnlyAfterTheUserTaps() = runBlocking {
        var reads = 0
        val saved = mutableListOf<String>()
        val flow = ConnectFlow(
            clipboard = { reads++; goodKey },
            save = { saved += it },
            test = { Checklist(Check.Ok, Check.Ok, Check.NeedsBalance) },
        )
        assertEquals(ConnectState.Idle, flow.state.value)
        flow.onResumed() // resuming without having gone to the browser changes nothing
        assertEquals(ConnectState.Idle, flow.state.value)
        assertEquals(OpenCodeConnect.CONSOLE_URL, flow.start())
        assertEquals(ConnectState.InBrowser, flow.state.value)
        flow.onResumed()
        assertEquals(ConnectState.AskToUse, flow.state.value)
        flow.onResumed()
        assertEquals(0, reads) // asked, never read
        assertTrue(saved.isEmpty())

        flow.useCopiedKey()
        assertEquals(1, reads)
        assertEquals(listOf(goodKey), saved)
        assertEquals(ConnectState.Done(Checklist(Check.Ok, Check.Ok, Check.NeedsBalance)), flow.state.value)
        flow.dismiss()
        assertEquals(ConnectState.Idle, flow.state.value)
    }

    @Test fun badClipboardIsExplainedWithoutEchoingIt() = runBlocking {
        var clip: String? = null
        val saved = mutableListOf<String>()
        val flow = ConnectFlow({ clip }, { saved += it }, { error("must not test") })
        flow.start(); flow.onResumed()
        flow.useCopiedKey()
        assertTrue((flow.state.value as ConnectState.Invalid).message.startsWith("Nothing copied"))
        clip = "my secret diary entry"
        flow.useCopiedKey()
        val msg = (flow.state.value as ConnectState.Invalid).message
        assertTrue(msg.contains("oc_sk_"))
        assertFalse(msg.contains("diary"))
        assertTrue(saved.isEmpty())
    }

    /** Answers by URL: Go chat/vision and Zen speech. */
    private class Fake(private val chat: Int, private val vision: Int, private val speech: Int) : HttpTransport {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        override fun post(url: String, headers: Map<String, String>, body: String, onLine: ((String) -> Unit)?): HttpResponse {
            val b = JSONObject(body)
            calls += url to b
            assertTrue(headers["authorization"]!!.startsWith("Bearer oc_sk_"))
            return when {
                url.endsWith("/audio/speech") -> HttpResponse(speech, if (speech == 402) """{"error":{"message":"balance is empty"}}""" else "")
                b.optJSONArray("messages")?.getJSONObject(0)?.opt("content") is String ->
                    HttpResponse(chat, """{"choices":[{"message":{"content":"O"}}],"usage":{"prompt_tokens":9,"completion_tokens":1}}""")
                else -> HttpResponse(vision, "{}")
            }
        }
    }

    @Test fun probeBuildsTheChecklist() = runBlocking {
        val meter = UsageMeter(ctx.getSharedPreferences("probe_${System.nanoTime()}", 0))
        val t = Fake(200, 200, 402)
        val ck = OpenCodeProbe(t, meter).run(goodKey)
        assertEquals(Checklist(Check.Ok, Check.Ok, Check.NeedsBalance), ck)
        val (chatUrl, chatBody) = t.calls[0]
        assertEquals("https://opencode.ai/inference/go/openai/v1/chat/completions", chatUrl)
        assertEquals(OpenCodeConnect.CHAT_MODEL, chatBody.getString("model"))
        assertEquals(1, chatBody.getInt("max_tokens"))
        assertEquals(OpenCodeConnect.VISION_MODEL, t.calls[1].second.getString("model"))
        assertEquals("https://opencode.ai/inference/openai/v1/audio/speech", t.calls[2].first)
        // Setup checks are counted, separately from everyday use; a refused voice request isn't.
        val setup = meter.month().byFeature[UsageFeature.SETUP]!!
        assertEquals(2L, setup.calls)
        assertEquals(1L * 2, setup.includedCalls)
        assertEquals(0L, setup.chars)

        val ok = OpenCodeProbe(Fake(200, 200, 200), meter).run(goodKey)
        assertEquals(Check.Ok, ok.voice)
        val noGo = OpenCodeProbe(Fake(403, 200, 200), meter).run(goodKey)
        assertTrue((noGo.ai as Check.Failed).reason.contains("Go subscription"))
        assertTrue(noGo.vision is Check.Skipped)
    }

    @Test fun tinyPngIsAValid8x8Image() {
        val bytes = java.util.Base64.getDecoder().decode(OpenCodeConnect.TINY_PNG_BASE64)
        assertEquals(0x89.toByte(), bytes[0])
        assertEquals(8, java.nio.ByteBuffer.wrap(bytes, 16, 4).int)
        assertEquals(8, java.nio.ByteBuffer.wrap(bytes, 20, 4).int)
    }
}
