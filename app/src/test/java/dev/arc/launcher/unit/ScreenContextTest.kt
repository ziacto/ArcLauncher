package dev.arc.launcher.unit

import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.SafetyPolicy
import dev.arc.launcher.data.agent.ScreenContext
import dev.arc.launcher.data.agent.ScreenSnapshot
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.data.ai.ChatMemory
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.ToolCall
import dev.arc.launcher.data.voice.SystemVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ScreenContextTest {
    private fun node(id: Int, label: String, y: Int, role: String = "item", editable: Boolean = false, password: Boolean = false) =
        SnapNode(id, role, label, if (editable) listOf("editable") else emptyList(), Box(0, y, 100, y + 50), password, editable, null, null)

    private fun snap(pkg: String, vararg nodes: SnapNode, text: String = "App: $pkg") = ScreenSnapshot(pkg, "Chats", nodes.toList(), text)

    @Test
    fun describesElementsCompactlyAndHidesPasswords() {
        val long = "x".repeat(100)
        val d = ScreenContext.describe(
            snap(
                "com.whatsapp", node(1, "Zia Khan", 0), node(2, long, 60), node(3, "•••", 120, "password-field", password = true),
                node(4, "", 180, "field", editable = true),
                text = "App: com.whatsapp\n[1] item \"Zia Khan\"\nVisible text:\n  · See you at 6\n  · Yesterday",
            ),
            SafetyPolicy.DEFAULT_BLOCKLIST,
        )
        assertTrue(d, d.startsWith("App: com.whatsapp · \"Chats\""))
        assertTrue(d, d.contains("[1] item \"Zia Khan\""))
        assertTrue(d, d.contains("[2] item \"" + "x".repeat(ScreenContext.MAX_LABEL - 1) + "…\""))
        assertFalse(d, d.contains("[3]"))
        assertTrue(d, d.contains("[4] field \"\" (editable)"))
        assertTrue(d, d.contains("Text on screen:\n  See you at 6\n  Yesterday"))
    }

    @Test
    fun capsElementCount() {
        val nodes = (1..60).map { node(it, "Item $it", it * 10) }.toTypedArray()
        val d = ScreenContext.describe(snap("com.example", *nodes), emptySet())
        assertTrue(d.contains("[40] item"))
        assertFalse(d.contains("[41] item"))
        assertTrue(d.contains("20 more not listed"))
    }

    @Test
    fun blockedAndOwnAppsGetANoteInstead() {
        val home = ScreenContext.describe(snap("dev.arc.launcher", node(1, "Settings", 0)), SafetyPolicy.DEFAULT_BLOCKLIST)
        assertTrue(home, home.contains("home screen"))
        assertFalse(home.contains("[1]"))
        val bank = ScreenContext.describe(snap("com.enbd.bank", node(1, "Balance 5,000", 0)), SafetyPolicy.DEFAULT_BLOCKLIST)
        assertFalse(bank, bank.contains("5,000"))
        assertTrue(bank.contains("protected"))
    }

    @Test
    fun staleIdsResolveByLabelNotPosition() {
        val shown = snap("com.whatsapp", node(1, "Sara", 0), node(2, "Zia", 60))
        // A new message moved Zia to the top: id 1 is now Zia, and the model's [2] must still mean Zia.
        val fresh = snap("com.whatsapp", node(1, "Zia", 0), node(2, "Mum", 60), node(3, "Sara", 120))
        assertEquals(1, ScreenContext.resolve(2, shown, fresh)?.id)
        assertEquals(3, ScreenContext.resolve(1, shown, fresh)?.id)
        assertNull(ScreenContext.resolve(9, shown, fresh))
        assertNull(ScreenContext.resolve(1, shown, snap("com.other", node(1, "Sara", 0))))
        assertNull(ScreenContext.resolve(1, null, fresh))
    }

    @Test
    fun screenBlocksAreStrippedFromOlderTurns() {
        val q = ScreenContext.withScreen("open the second one", "App: x")
        assertEquals("open the second one", ScreenContext.stripScreen(q))
        val history = mutableListOf<ChatMsg>(ChatMsg.User(q), ChatMsg.Assistant("Done."))
        val times = mutableListOf(0L)
        ChatMemory.prepare(history, times)
        assertEquals(ChatMsg.User("open the second one"), history[0])
        assertEquals(2, history.size)
    }

    @Test
    fun interruptedTurnsAreDropped() {
        val call = ToolCall("1", "run_task", org.json.JSONObject())
        val history = mutableListOf<ChatMsg>(
            ChatMsg.User("hi"), ChatMsg.Assistant("Hey!"), ChatMsg.User("message Zia"), ChatMsg.Assistant("", listOf(call)),
        )
        val times = mutableListOf(1L, 2L)
        ChatMemory.prepare(history, times)
        assertEquals(listOf(ChatMsg.User("hi"), ChatMsg.Assistant("Hey!")), history)
        assertEquals(listOf(1L), times)
    }

    @Test
    fun keepsAboutTwentyMessagesAndTenMinutes() {
        val history = mutableListOf<ChatMsg>()
        val times = mutableListOf<Long>()
        repeat(15) { i -> history += ChatMsg.User("q$i"); history += ChatMsg.Assistant("a$i"); times += i * 1_000L }
        ChatMemory.trim(history, times, now = 15_000L)
        assertEquals(ChatMemory.MAX_MESSAGES, history.size)
        assertEquals(ChatMsg.User("q5"), history.first())
        assertEquals(10, times.size)

        val old = mutableListOf<ChatMsg>(ChatMsg.User("old"), ChatMsg.Assistant("a"), ChatMsg.User("new"))
        val oldTimes = mutableListOf(0L, ChatMemory.MAX_AGE_MS + 5)
        ChatMemory.trim(old, oldTimes, now = ChatMemory.MAX_AGE_MS + 5)
        assertEquals(listOf<ChatMsg>(ChatMsg.User("new")), old)

        assertTrue(ChatMemory.isStale(1L, 1L + ChatMemory.MAX_AGE_MS + 1))
        assertFalse(ChatMemory.isStale(0L, 99_999_999L))
    }

    private fun voice(name: String, network: Boolean, country: String = "US", quality: Int = 400) =
        SystemVoice.Option(name, country, network, quality, 200)

    @Test
    fun networkVoiceOrderIsStableAndUserChoiceWins() {
        val voices = listOf(
            voice("en-us-x-tpf-local", false), voice("en-us-x-sfg-network", true), voice("en-us-x-tpd-network", true),
            voice("en-us-x-iol-network", true), voice("en-gb-x-gba-network", true, "GB"),
        )
        assertEquals("en-us-x-iol-network", SystemVoice.pick(voices, network = true, chosen = null, Locale.US))
        assertEquals("en-us-x-tpd-network", SystemVoice.pick(voices.filter { it.name != "en-us-x-iol-network" }, true, null, Locale.US))
        assertEquals("en-us-x-tpf-local", SystemVoice.pick(voices, network = false, chosen = null, Locale.US))
        assertEquals("en-us-x-sfg-network", SystemVoice.pick(voices, network = false, chosen = "en-us-x-sfg-network", Locale.US))
        assertEquals("en-us-x-iol-network", SystemVoice.pick(voices, network = true, chosen = "not-installed", Locale.US))
    }

    @Test
    fun voiceLabelsAreFriendly() {
        val labels = SystemVoice.labels(listOf(voice("b-local", false), voice("a-net", true), voice("gb", true, "GB"))).toMap()
        assertEquals("US voice 1 (online, more natural)", labels["a-net"])
        assertEquals("US voice 2 (on-device)", labels["b-local"])
        assertEquals("UK voice 1 (online, more natural)", labels["gb"])
    }
}
