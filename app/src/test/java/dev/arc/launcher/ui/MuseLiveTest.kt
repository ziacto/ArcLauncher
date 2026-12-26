package dev.arc.launcher.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.ai.MusePhase
import dev.arc.launcher.ui.muse.LiveTranscript
import dev.arc.launcher.ui.muse.PhaseIndicator
import dev.arc.launcher.ui.muse.SpokenAnswer
import dev.arc.launcher.ui.muse.commonPrefix
import dev.arc.launcher.ui.muse.spokenText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Muse panel's live text: spoken/upcoming split, live transcript and phase indicator. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MuseLiveTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun spokenSplitColoursTheSaidPart() {
        val s = spokenText("Hello there. How are you?", 12, Color.White, Color.Gray)
        assertEquals("Hello there. How are you?", s.text)
        assertEquals(listOf(0 to 12, 12 to 25), s.spanStyles.map { it.start to it.end })
        assertEquals(Color.White, s.spanStyles[0].item.color)
        assertEquals(Color.Gray, s.spanStyles[1].item.color)
        // Not speaking (-1) or past the end: everything is "said".
        assertEquals(1, spokenText("Hi", -1, Color.White, Color.Gray).spanStyles.size)
        assertEquals(1, spokenText("Hi", 99, Color.White, Color.Gray).spanStyles.size)
    }

    @Test
    fun commonPrefixFindsRevisedWords() {
        assertEquals(6, commonPrefix("set a timer", "set a alarm"))
        assertEquals(0, commonPrefix("", "hi"))
        assertEquals(2, commonPrefix("hi", "hi there"))
    }

    @Test
    fun transcriptAndAnswerUpdateLive() {
        val vm = freshViewModel()
        val transcript = mutableStateOf("set a")
        val spoken = mutableStateOf(5)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ArcTestTheme(vm) {
                Column {
                    PhaseIndicator(MusePhase.Speaking, "SPEAKING", { .6f })
                    LiveTranscript(transcript.value, listening = true)
                    SpokenAnswer("Timer set for ten minutes.", MusePhase.Speaking, spoken.value)
                }
            }
        }
        compose.mainClock.advanceTimeBy(400)
        transcript.value = "set a timer for ten minutes"
        spoken.value = 10
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("You said: set a timer for ten minutes").assertExists()
        compose.onNodeWithText("“set a timer for ten minutes", substring = true).assertExists()
        compose.onNodeWithContentDescription("SPEAKING").assertExists()
        compose.onRoot().captureRoboImage("src/test/screenshots/muse_face/live_panel.png")
    }
}
