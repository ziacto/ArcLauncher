package dev.arc.launcher.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import dev.arc.launcher.ui.muse.AiSettingsContent
import dev.arc.launcher.ui.muse.providerName
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.skinScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** AI & Andy settings: the status card, the four plain sections and the folded Advanced part. PNGs in screenshots/ai_settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class AiSettingsRenderTest {
    @get:Rule val compose = createComposeRule()
    private val shots = File("src/test/screenshots/ai_settings").apply { mkdirs() }
    private val record = RoborazziOptions(taskType = RoborazziTaskType.Record)
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun connect(provider: ProviderKind, model: String = "") {
        // Only presence matters for "ready"; the real value is Keystore-encrypted on a phone.
        ctx.getSharedPreferences(SecureStore.FILE, Context.MODE_PRIVATE).edit(commit = true) {
            clear()
            if (provider != ProviderKind.NONE) putString(provider.name, "placeholder")
        }
        AiSettings.get(ctx).update { it.copy(provider = provider, model = model, baseUrl = "") }
    }

    private fun show(startAdvanced: Boolean = false) {
        val vm = freshViewModel()
        compose.setContent {
            ArcTestTheme(vm) { SkinScope { Box(Modifier.fillMaxSize().skinScreen(currentSkin())) { AiSettingsContent({}, startAdvanced) } } }
        }
        compose.mainClock.advanceTimeBy(600)
    }

    @Test fun notConnectedShowsOnePrimaryAction() {
        connect(ProviderKind.NONE)
        show()
        compose.onNodeWithText("Connect your AI").assertIsDisplayed()
        compose.onNodeWithText("CONNECT OPENCODE").assertIsDisplayed()
        compose.onNodeWithText("USE ANOTHER PROVIDER").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "connect.png").path, roborazziOptions = record)
        // Advanced stays folded until asked for; "Use another provider" opens it.
        assertTrue(compose.onAllNodesWithText("VISION MODEL", substring = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("USE ANOTHER PROVIDER").performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("OLLAMA / LM STUDIO ON YOUR PC").performScrollTo().assertIsDisplayed()
    }

    @Config(qualifiers = "w412dp-h4200dp-xxhdpi")
    @Test fun connectedShowsStatusAndFourSections() {
        connect(ProviderKind.OPENCODE_GO, "deepseek-v4.1-flash-fast")
        show()
        compose.onNodeWithText("Andy is ready").assertIsDisplayed()
        compose.onNodeWithText("OpenCode · deepseek-v4.1-flash-fast").assertIsDisplayed()
        listOf("Voice", "What Andy can do", "Cost", "Privacy", "Advanced").forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        // Guide mode copy, the privacy policy and the report history are all on the main page.
        compose.onNodeWithText("it never taps for you", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("PRIVACY POLICY").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("REPORTED ANSWERS", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Andy is ready").performScrollTo()
        compose.onRoot().captureRoboImage(File(shots, "ready_full.png").path, roborazziOptions = record)
    }

    @Test fun readyTop() {
        connect(ProviderKind.OPENCODE_GO, "deepseek-v4.1-flash-fast")
        show()
        compose.onRoot().captureRoboImage(File(shots, "ready_top.png").path, roborazziOptions = record)
    }

    @Config(qualifiers = "w412dp-h5200dp-xxhdpi")
    @Test fun advancedKeepsTechnicalOptions() {
        connect(ProviderKind.OPENCODE_GO, "deepseek-v4.1-flash-fast")
        show(startAdvanced = true)
        listOf("PROVIDER", "MODEL", "VISION MODEL", "API KEY", "CONNECTION").forEach {
            compose.onNodeWithText("//  $it").performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("Andy is ready").performScrollTo()
        compose.onRoot().captureRoboImage(File(shots, "advanced.png").path, roborazziOptions = record)
    }

    @Test fun providerNamesArePlain() {
        assertEquals("OpenCode", providerName(ProviderKind.OPENCODE_GO))
        assertEquals("OpenCode", providerName(ProviderKind.OPENCODE_ZEN))
        assertEquals("Claude", providerName(ProviderKind.CLAUDE))
        assertEquals("Ollama / LM Studio on your PC", providerName(ProviderKind.OLLAMA_LAN))
    }
}
