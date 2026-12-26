package dev.arc.launcher.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.ui.home.AiNudge
import dev.arc.launcher.ui.home.AiNudgePolicy
import dev.arc.launcher.ui.home.AiNudgeStore
import dev.arc.launcher.ui.overlay.Onboarding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** "AI Andy runs on AI": the onboarding step, the home nudge's rules and the shared "needs AI" line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class AiConnectTest {
    @get:Rule val compose = createComposeRule()
    private val shots = File("src/test/screenshots/ai_connect").apply { mkdirs() }
    private val record = RoborazziOptions(taskType = RoborazziTaskType.Record)
    private val day = 24 * 60 * 60 * 1000L

    @Test fun onboardingShowsAiStepWithThreeActions() {
        val vm = freshViewModel(onboarded = false)
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(dev.arc.launcher.data.ai.ConsentStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        var done = 0; var openCode = 0; var other = 0
        compose.setContent {
            ArcTestTheme(vm) {
                Onboarding(
                    visible = true, layout = 0, accent = 0, isDefaultHome = true,
                    onLayout = {}, onAccent = {}, iconStyle = 0, onIconStyle = {},
                    onGrantNotifications = {}, onMakeDefault = {}, onDone = { done++ },
                    onConnectOpenCode = { openCode++ }, onOtherProvider = { other++ },
                )
            }
        }
        repeat(3) { compose.onNodeWithText("NEXT ›").performClick() }
        compose.onNodeWithText("AI Andy runs on AI").assertIsDisplayed()
        compose.onNodeWithText("4/4").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "onboarding_ai_step.png").path, roborazziOptions = record)
        compose.onNodeWithText("WORKS WITHOUT A KEY", substring = true, ignoreCase = true).performScrollTo()
        compose.onNodeWithText("Offline library").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "onboarding_ai_step_without_key.png").path, roborazziOptions = record)

        compose.onNodeWithText("✦ CONNECT OPENCODE (RECOMMENDED)").performScrollTo().performClick()
        // The AI data disclosure comes first; nothing happens until the user agrees.
        compose.onNodeWithText("Send your requests to OpenCode?").assertIsDisplayed()
        assertEquals(0, openCode); assertEquals(0, done)
        compose.onNodeWithText("I AGREE").performScrollTo().performClick()
        assertEquals(1, openCode); assertEquals(1, done)
        compose.onNodeWithText("USE ANOTHER PROVIDER").performScrollTo().performClick()
        assertEquals(1, other); assertEquals(2, done)
        compose.onNodeWithText("SKIP — USE WITHOUT AI").performScrollTo().performClick()
        assertEquals(3, done)
    }

    @Test fun nudgeRules() {
        val now = 100 * day + 5_000
        // Shown when unconfigured, after setup, never shown or dismissed.
        assertTrue(AiNudgePolicy.shouldShow(false, true, now, 0, -1))
        // Hidden once connected, and during setup.
        assertFalse(AiNudgePolicy.shouldShow(true, true, now, 0, -1))
        assertFalse(AiNudgePolicy.shouldShow(false, false, now, 0, -1))
        // Dismissed: hidden for 7 days, back after.
        assertFalse(AiNudgePolicy.shouldShow(false, true, now, now - 6 * day, -1))
        assertTrue(AiNudgePolicy.shouldShow(false, true, now, now - 7 * day, -1))
        // At most once a day.
        assertFalse(AiNudgePolicy.shouldShow(false, true, now, 0, AiNudgePolicy.day(now)))
        assertTrue(AiNudgePolicy.shouldShow(false, true, now + day, 0, AiNudgePolicy.day(now)))
    }

    @Test fun homeNudgeShowsThenDismissesForAWeek() {
        val vm = freshViewModel()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(AiNudgeStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        val store = AiNudgeStore(ctx)
        var connects = 0
        compose.setContent {
            ArcTestTheme(vm) { Box(Modifier.fillMaxSize()) { AiNudge(connected = false, onboarded = true, onConnect = { connects++ }, store = store) } }
        }
        compose.onNodeWithText("Connect your AI to unlock Andy").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "home_nudge.png").path, roborazziOptions = record)
        compose.onNodeWithContentDescription("Dismiss for 7 days").performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Connect your AI to unlock Andy").fetchSemanticsNodes().isEmpty())
        assertTrue(store.dismissedAt > 0)
        assertFalse(AiNudgePolicy.shouldShow(false, true, System.currentTimeMillis() + day, store.dismissedAt, -1))
        assertEquals(0, connects)
    }

    @Test fun homeNudgeHiddenWhenConnected() {
        val vm = freshViewModel()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(AiNudgeStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        compose.setContent {
            ArcTestTheme(vm) { Box(Modifier.fillMaxSize()) { AiNudge(connected = true, onboarded = true, onConnect = {}, store = AiNudgeStore(ctx)) } }
        }
        assertTrue(compose.onAllNodesWithText("Connect your AI to unlock Andy").fetchSemanticsNodes().isEmpty())
    }

    @Test fun aiOnlyActionWithoutKeyShowsConnectLine() {
        val vm = freshViewModel()
        var connects = 0
        compose.setContent { ArcTestTheme(vm) { AiNeededNotice(AiConnect.CAMERA, onConnect = { connects++ }) } }
        compose.onNodeWithText("✦ A detailed photo answer uses AI. Connect your own AI key to turn it on.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Connect your AI").performClick()
        assertEquals(1, connects)
        assertTrue(AiConnect.isNoAiError("No AI is set up yet. Open AI settings to connect one."))
        assertFalse(AiConnect.isNoAiError("Microphone permission is needed"))
        assertFalse(AiConnect.isConnected(AiConfig(), { true }))
        assertFalse(AiConnect.isConnected(AiConfig(provider = ProviderKind.CLAUDE), { false }))
        assertTrue(AiConnect.isConnected(AiConfig(provider = ProviderKind.CLAUDE), { true }))
        assertTrue(AiConnect.isConnected(AiConfig(provider = ProviderKind.OLLAMA_LAN), { false }))
    }
}
