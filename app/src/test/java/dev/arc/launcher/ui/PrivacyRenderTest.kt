package dev.arc.launcher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.ai.Tally
import dev.arc.launcher.data.guard.AiUse
import dev.arc.launcher.data.guard.PermissionState
import dev.arc.launcher.data.guard.PrivacyEvent
import dev.arc.launcher.data.guard.PrivacySnapshot
import dev.arc.launcher.data.guard.ScamAlert
import dev.arc.launcher.data.guard.ScamDetector
import dev.arc.launcher.data.guard.StoredData
import dev.arc.launcher.ui.privacy.PrivacyDashboardContent
import dev.arc.launcher.ui.privacy.ScamGuardDisclosureCard
import dev.arc.launcher.ui.privacy.ScamWarningCard
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.skinScreen
import dev.arc.launcher.ui.theme.currentSkin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The privacy dashboard, the scam warning card and the Scam guard disclosure; PNGs go to src/test/screenshots/privacy. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class PrivacyRenderTest {
    @get:Rule val compose = createComposeRule()

    private val shots = File("src/test/screenshots/privacy").apply { mkdirs() }
    private val record = RoborazziOptions(taskType = RoborazziTaskType.Record)

    private fun show(accent: Int = 0, layout: Int = 0, content: @Composable () -> Unit) {
        val vm = freshViewModel(accent = accent, layout = layout)
        compose.setContent { ArcTestTheme(vm, accent) { SkinScope { Box(Modifier.fillMaxSize().skinScreen(currentSkin())) { content() } } } }
        compose.mainClock.advanceTimeBy(600)
    }

    private val snapshot = PrivacySnapshot(
        days = 7,
        ai = AiUse(
            calls = 148, usd = 0.42, unpricedCalls = 0,
            byFeature = listOf(
                "Chat with Andy" to Tally(calls = 96, usd = .21),
                "Phone tasks (agent)" to Tally(calls = 31, usd = .15),
                "Explain the screen" to Tally(calls = 14, usd = .04),
                "Learn summaries" to Tally(calls = 7, usd = .02),
            ),
        ),
        counts = mapOf(
            PrivacyEvent.SCREEN_READ to 212L, PrivacyEvent.SCREENSHOT to 9L, PrivacyEvent.LOCATION to 2L,
            PrivacyEvent.MIC to 37L, PrivacyEvent.SCAN to 1_284L, PrivacyEvent.SCAM to 3L,
        ),
        permissions = listOf(
            PermissionState("notif_access", "Notification access", "Unread badges, your notification feed and Scam guard", true),
            PermissionState("accessibility", "Accessibility", "Double-tap to lock, screen help and phone tasks you ask for", true),
            PermissionState("mic", "Microphone", "Talking to Andy and the hands-free wake word", true),
            PermissionState("location", "Location", "Emergency “share my location” and nearby help", false),
            PermissionState("calendar", "Calendar", "Your next event on home and reminders Andy adds", true),
            PermissionState("post", "Notifications", "Scam warnings and the hands-free voice notice", true),
        ),
        stored = listOf(
            StoredData(StoredData.Kind.CACHE, "Cache", "Learn articles, catalogues, prices and shared images", 18_400_000),
            StoredData(StoredData.Kind.VOICE_MODEL, "Offline wake-word pack", "Downloaded speech model for “Hey Andy”", 41_205_931),
            StoredData(StoredData.Kind.CHAT, "Chat with Andy", "Kept in memory while Andy runs, never saved to storage"),
            StoredData(StoredData.Kind.MEMORY, "Andy's memory", "4 facts you asked Andy to remember"),
            StoredData(StoredData.Kind.USAGE, "AI usage counts", "312 requests this month: counts and cost estimates only"),
            StoredData(StoredData.Kind.PRIVACY, "Privacy counters & scam history", "3 warnings, numbers only"),
        ),
        scamGuardOn = true,
    )

    private val now = 1_766_664_000_000L
    private val alert = ScamDetector.analyze(
        "Emirates Post: Your parcel is on hold due to unpaid customs fee of AED 12.50. Pay here within 24 hours: https://bit.ly/3xYzQ",
    ).let { v -> ScamAlert(1, now - 2 * 60_000, "com.google.android.apps.messaging", "Messages", v.score, v.reasons) }

    @Config(qualifiers = "w412dp-h2600dp-xxhdpi")
    @Test fun dashboard() {
        show { PrivacyDashboardContent(snapshot, {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("Your data stays here").assertIsDisplayed()
        compose.onNodeWithText("148").assertIsDisplayed()
        compose.onNodeWithText("≈ $0.42").assertIsDisplayed()
        compose.onNodeWithText("DELETE ALL ANDY DATA").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "dashboard.png").path, roborazziOptions = record)
    }

    @Test fun dashboardFirstScreenOtherTheme() {
        show(accent = 5, layout = 1) { PrivacyDashboardContent(snapshot.copy(days = 30, scamGuardOn = false), {}, {}, {}, {}, {}, {}) }
        compose.onRoot().captureRoboImage(File(shots, "dashboard_top_bubble.png").path, roborazziOptions = record)
    }

    @Test fun scamWarningCard() {
        show {
            Column(Modifier.padding(16.dp)) {
                ScamWarningCard(alert, "+971 50 123 4567", onDismiss = {}, onSafe = {}, now = now)
            }
        }
        compose.onNodeWithText("This message looks like a scam").assertIsDisplayed()
        compose.onNodeWithText("Never share codes, PINs or card details.").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "scam_card.png").path, roborazziOptions = record)
        compose.onNodeWithText("LEARN WHY").performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("HOW TO STAY SAFE").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "scam_card_learn.png").path, roborazziOptions = record)
    }

    @Test fun disclosure() {
        show { Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { ScamGuardDisclosureCard({}, {}) } }
        compose.onNodeWithText("Andy checks new message notifications on your phone for scam signs. Nothing leaves your phone.").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "disclosure.png").path, roborazziOptions = record)
    }
}
