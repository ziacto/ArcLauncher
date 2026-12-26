package dev.arc.launcher.robo

import dev.arc.launcher.data.agent.LauncherCommands
import dev.arc.launcher.data.ai.AnthropicClient
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.GeminiClient
import dev.arc.launcher.data.ai.HttpResponse
import dev.arc.launcher.data.ai.HttpTransport
import dev.arc.launcher.data.ai.ImagePart
import dev.arc.launcher.data.ai.OllamaClient
import dev.arc.launcher.data.ai.OpenAiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentToolsTest {
    private val none = HttpTransport { _, _, _, _ -> HttpResponse(500, "") }
    private val img = ImagePart("image/jpeg", "QUJD")
    private val msgs = listOf(ChatMsg.User("what's on screen?", listOf(img)))

    @Test
    fun imagesSerialisePerProvider() {
        val a = AnthropicClient("https://x", "k", "claude-haiku-5-5", none).requestBody("s", msgs, emptyList())
        val ac = a.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("image", ac.getJSONObject(0).getString("type"))
        assertEquals("base64", ac.getJSONObject(0).getJSONObject("source").getString("type"))
        assertEquals("QUJD", ac.getJSONObject(0).getJSONObject("source").getString("data"))
        assertEquals("text", ac.getJSONObject(1).getString("type"))

        val o = OpenAiClient("https://x/v1", "k", "gpt-5", none).requestBody("s", msgs, emptyList())
        val oc = o.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
        assertEquals("data:image/jpeg;base64,QUJD", oc.getJSONObject(1).getJSONObject("image_url").getString("url"))

        val g = GeminiClient("https://x", "k", "gemini", none).requestBody("s", msgs, emptyList())
        val gp = g.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("image/jpeg", gp.getJSONObject(0).getJSONObject("inline_data").getString("mime_type"))

        val l = OllamaClient("http://x", "llava", none).requestBody("s", msgs, emptyList())
        assertEquals("QUJD", l.getJSONArray("messages").getJSONObject(1).getJSONArray("images").getString(0))

        // Text-only turns keep the plain string form.
        val plain = AnthropicClient("https://x", "k", "m", none).requestBody("s", listOf(ChatMsg.User("hi")), emptyList())
        assertEquals("hi", plain.getJSONArray("messages").getJSONObject(0).getString("content"))
    }

    private val themes = listOf(0 to "CRIMSON", 1 to "CYAN", 8 to "ICE", 9 to "MATRIX", 10 to "RED NEO", 11 to "NEW YEAR", 12 to "UAE", 21 to "USA", 23 to "TÜRKIYE", 1000 to "My Sunset")
    private val layouts = listOf(0 to "ARC + RAIL", 1 to "BUBBLE CLOUD", 4 to "TERMINAL", 5 to "ORBIT", 6 to "RETRO DECK", 7 to "DOT MATRIX")

    @Test
    fun resolvesSpokenThemeAndLayoutNames() {
        assertEquals(8, LauncherCommands.resolve("ice", themes))
        assertEquals(8, LauncherCommands.resolve("the ice theme", themes))
        assertEquals(12, LauncherCommands.resolve("uae flag", themes))
        assertEquals(12, LauncherCommands.resolve("Emirates", themes))
        assertEquals(9, LauncherCommands.resolve("matrix", themes))
        assertEquals(10, LauncherCommands.resolve("red neo", themes))
        assertEquals(11, LauncherCommands.resolve("new year", themes))
        assertEquals(21, LauncherCommands.resolve("america", themes))
        assertEquals(23, LauncherCommands.resolve("turkey", themes))
        assertEquals(1000, LauncherCommands.resolve("my sunset", themes))
        assertEquals(9, LauncherCommands.resolve("matrx", themes)) // typo
        assertEquals(5, LauncherCommands.resolve("orbit", layouts))
        assertEquals(0, LauncherCommands.resolve("arc", layouts))
        assertEquals(7, LauncherCommands.resolve("dot matrix layout", layouts))
        assertEquals(6, LauncherCommands.resolve("retro", layouts))
        assertNull(LauncherCommands.resolve("banana", layouts))
    }

    @Test
    fun fuzzyMatchesScaleWithLengthAndKeepTheFirstLetter() {
        // Short words get no slack: "ace" must not become ICE, "pay" must not become anything.
        assertNull(LauncherCommands.resolve("ace", themes))
        assertNull(LauncherCommands.resolve("pay", themes))
        assertEquals(0, LauncherCommands.maxDistance("ice"))
        assertEquals(1, LauncherCommands.maxDistance("matrix"))
        assertEquals(2, LauncherCommands.maxDistance("terminal"))
        // One typo in a medium word is fine; two aren't.
        assertEquals(9, LauncherCommands.resolve("matrx", themes))
        assertNull(LauncherCommands.resolve("mtrx", themes))
        // Two typos in a long word are fine, but only when it still starts with the same letter.
        assertEquals(4, LauncherCommands.resolve("termnal", layouts))
        assertEquals(4, LauncherCommands.resolve("termnall", layouts))
        assertNull(LauncherCommands.resolve("xerminal", layouts))
        // Equal distance to two options: the one sharing the first letter wins, the other is never considered.
        assertEquals(0, LauncherCommands.resolve("crison", listOf(1 to "PRISON", 0 to "CRIMSON")))
    }
}
