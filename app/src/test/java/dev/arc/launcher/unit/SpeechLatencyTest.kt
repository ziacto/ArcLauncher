package dev.arc.launcher.unit

import dev.arc.launcher.data.agent.ScreenContext
import dev.arc.launcher.data.ai.ChatMemory
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.SpeechMatch
import dev.arc.launcher.data.voice.SystemVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules behind Andy's fast first word: early starts on partial transcripts, cache-friendly user turns. */
class SpeechLatencyTest {

    @Test
    fun finalTranscriptMatchesPartialDespitePunctuationCaseAndFillers() {
        assertTrue(SpeechMatch.sameRequest("what time is it", "What time is it?"))
        assertTrue(SpeechMatch.sameRequest("um what's the weather", "What’s the weather, uh?"))
        assertTrue(SpeechMatch.sameRequest("call mom", "Call Mom."))
    }

    @Test
    fun finalTranscriptThatSaysMoreOrSomethingElseRestarts() {
        assertFalse(SpeechMatch.sameRequest("what time is it", "what time is it in Tokyo"))
        assertFalse(SpeechMatch.sameRequest("open", "open camera"))
        assertFalse(SpeechMatch.sameRequest("call mom", "call tom"))
        assertFalse(SpeechMatch.sameRequest("", ""))
        assertFalse(SpeechMatch.sameRequest("uh", "um"))
    }

    @Test
    fun singleWordPausesDoNotStartEarly() {
        assertFalse(SpeechMatch.worthStarting("what"))
        assertFalse(SpeechMatch.worthStarting("um what"))
        assertTrue(SpeechMatch.worthStarting("what time"))
    }

    @Test
    fun userTurnCarriesClockAndFactsThatOlderTurnsLose() {
        val t = ChatMemory.userTurn("what's on today", "Today is Thursday 24 Dec 2026, 13:50, Asia/Dubai.", listOf("Lives in Dubai", "Likes tea"), "App: com.x")
        assertTrue(t.startsWith("what's on today\n\n${ChatMemory.CONTEXT_MARKER} Today is Thursday"))
        assertTrue(t.contains("Lives in Dubai; Likes tea)"))
        assertTrue(t.contains("${ScreenContext.MARKER}\n<screen>\nApp: com.x\n</screen>")) // fenced as untrusted data

        val history = mutableListOf<ChatMsg>(ChatMsg.User(t), ChatMsg.Assistant("Nothing booked."))
        ChatMemory.prepare(history, mutableListOf(0L))
        assertEquals("what's on today", (history[0] as ChatMsg.User).text)

        val noScreen = ChatMemory.userTurn("hi", "Today is X.", emptyList(), null)
        assertEquals("hi\n\n${ChatMemory.CONTEXT_MARKER} Today is X.)", noScreen)
        assertEquals("hi", ChatMemory.stripContext(noScreen))
    }

    @Test
    fun beginAddsTurnLikeAskDid() {
        val history = mutableListOf<ChatMsg>(ChatMsg.User("old"), ChatMsg.Assistant("a"), ChatMsg.User("unanswered"))
        val times = mutableListOf(1L, 2L)
        ChatMemory.begin(history, times, ChatMsg.User("new"), now = 3L, lastActivityAt = 2L)
        assertEquals(listOf("old", "a", "new"), history.map { (it as? ChatMsg.User)?.text ?: (it as ChatMsg.Assistant).text })
        assertEquals(listOf(1L, 3L), times)

        ChatMemory.begin(history, times, ChatMsg.User("later"), now = 3L + ChatMemory.MAX_AGE_MS + 1, lastActivityAt = 3L)
        assertEquals(listOf<ChatMsg>(ChatMsg.User("later")), history)
    }

    @Test
    fun longScreensAreCutAtALineEnd() {
        val screen = (1..400).joinToString("\n") { "[$it] button \"Item $it\"" }
        val capped = ChatMemory.capScreen(screen)
        assertTrue(capped.length <= ChatMemory.MAX_SCREEN_CHARS + 2)
        assertTrue(capped.endsWith("\n…"))
        assertTrue(capped.removeSuffix("\n…").lines().all { it.endsWith("\"") })
        assertEquals("short", ChatMemory.capScreen("short"))
    }

    @Test
    fun shortOpeningSentenceIsReadyAsSoonAsTheNextWordStarts() {
        assertEquals(listOf("Sure.") to " It", SystemVoice.takeSentences("Sure. It"))
        assertEquals(emptyList<String>() to "Sure.", SystemVoice.takeSentences("Sure."))
    }
}
