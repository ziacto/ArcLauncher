package dev.arc.launcher.emergency

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.BatteryState
import dev.arc.launcher.data.emergency.EmergencyContact
import dev.arc.launcher.data.emergency.EmergencyNumberTable
import dev.arc.launcher.data.emergency.FirstAidGuide
import dev.arc.launcher.data.emergency.GuideLang
import dev.arc.launcher.data.emergency.Torch
import dev.arc.launcher.ui.emergency.EmergencyActions
import dev.arc.launcher.ui.emergency.EmergencyHome
import dev.arc.launcher.ui.emergency.EmergencyUiState
import dev.arc.launcher.ui.emergency.GuideScreen
import dev.arc.launcher.ui.emergency.LocationAsk
import dev.arc.launcher.ui.emergency.batteryText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class EmergencyScreenTest {
    @get:Rule val compose = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val dir = "src/test/screenshots/emergency"

    private val state = EmergencyUiState(
        numbers = EmergencyNumberTable.forCountry("AE"),
        contacts = listOf(EmergencyContact("Mum", "+971 50 123 4567"), EmergencyContact("Omar", "+971 55 765 4321")),
        battery = BatteryState(level = 64, minutesLeft = 340),
        maxSaving = true,
    )

    @Test
    fun guideAssetsLoadInBothLanguages() {
        val en = FirstAidGuide.load(ctx, GuideLang.EN)
        val ar = FirstAidGuide.load(ctx, GuideLang.AR)
        val required = listOf(
            "cpr-adult", "cpr-child", "choking", "bleeding", "burns", "fracture", "heatstroke", "drowning",
            "earthquake", "flood", "fire", "sandstorm", "outage", "signal",
        )
        assertTrue(en.map { it.id }.containsAll(required))
        // The two languages cover the same topics with the same number of steps.
        assertEquals(en.map { it.id }, ar.map { it.id })
        assertEquals(en.map { it.steps.size }, ar.map { it.steps.size })
        assertTrue(en.all { it.steps.size >= 4 && it.title.isNotBlank() })
        assertTrue(ar.all { t -> t.title.any { it in '؀'..'ۿ' } && t.steps.all { s -> s.any { it in '؀'..'ۿ' } } })
        // Compact: text only, far under the 200 KB budget.
        val bytes = GuideLang.entries.sumOf { l -> ctx.assets.open(FirstAidGuide.assetPath(l)).use { it.readBytes().size } }
        assertTrue("guide is $bytes bytes", bytes < 60_000)
    }

    @Test
    fun batteryLine() {
        assertEquals("64% · ~5H 40M left", batteryText(BatteryState(level = 64, minutesLeft = 340)))
        assertEquals("80% · charging", batteryText(BatteryState(level = 80, charging = true)))
        assertEquals("30%", batteryText(BatteryState(level = 30)))
    }

    @Test
    fun homeButtonsAct() {
        val dialed = mutableListOf<String>()
        var shared = 0
        var saving: Boolean? = null
        compose.setContent {
            EmergencyHome(state, EmergencyActions(dial = { dialed += it }, shareLocation = { shared++ }, maxSaving = { saving = it }))
        }
        compose.onNodeWithText("CALL 999").assertIsDisplayed().performClick()
        compose.onNodeWithText("998").performClick()
        compose.onNodeWithText("Share my location").performClick()
        compose.onNodeWithText("Mum").performScrollTo().performClick()
        compose.onNodeWithText("Max battery saving").performScrollTo().performClick()
        assertEquals(listOf("999", "998", "+971 50 123 4567"), dialed)
        assertEquals(1, shared)
        assertEquals(false, saving)
    }

    @Test
    fun hostShowsOnlyWhileActiveAndExitNeedsTwoTaps() {
        dev.arc.launcher.data.emergency.EmergencyMode.init(ctx)
        dev.arc.launcher.data.emergency.EmergencyMode.setActive(false)
        compose.setContent { dev.arc.launcher.ui.emergency.EmergencyHost() }
        compose.onAllNodesWithText("EMERGENCY").assertCountEquals(0)
        dev.arc.launcher.data.emergency.EmergencyMode.setActive(true)
        compose.waitForIdle()
        compose.onNodeWithText("EMERGENCY").assertIsDisplayed()
        compose.onNodeWithText("Exit emergency mode").performScrollTo().performClick()
        assertTrue(dev.arc.launcher.data.emergency.EmergencyMode.active.value)
        compose.onNodeWithText("Exit emergency mode").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(!dev.arc.launcher.data.emergency.EmergencyMode.active.value)
        compose.onAllNodesWithText("EMERGENCY").assertCountEquals(0)
    }

    @Test
    fun screenshotHome() {
        compose.setContent { EmergencyHome(state, EmergencyActions()) }
        compose.onRoot().captureRoboImage("$dir/home.png")
    }

    @Test
    fun screenshotHomeAlarmAndLocationAsk() {
        compose.setContent {
            EmergencyHome(
                state.copy(contacts = emptyList(), sirenOn = true, torch = Torch.Mode.SOS, askLocation = LocationAsk.CAN_REQUEST),
                EmergencyActions(),
            )
        }
        compose.onNodeWithText("■ STOP ALARM").assertIsDisplayed()
        compose.onRoot().captureRoboImage("$dir/home_alarm.png")
    }

    @Test
    fun screenshotGuideArabicList() {
        val topics = FirstAidGuide.load(ctx, GuideLang.AR)
        compose.setContent {
            GuideScreen(GuideLang.AR, topics, null, false, "999 / 112", {}, {}, {}, {})
        }
        compose.onRoot().captureRoboImage("$dir/guide_ar.png")
    }

    @Test
    fun screenshotGuideTopic() {
        val topics = FirstAidGuide.load(ctx, GuideLang.EN)
        compose.setContent {
            GuideScreen(GuideLang.EN, topics, topics.first { it.id == "heatstroke" }, false, "999 / 112", {}, {}, {}, {})
        }
        compose.onNodeWithText("Read aloud").assertIsDisplayed()
        compose.onRoot().captureRoboImage("$dir/guide_heatstroke.png")
    }
}
