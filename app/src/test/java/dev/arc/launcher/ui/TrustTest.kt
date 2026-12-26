package dev.arc.launcher.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import dev.arc.launcher.data.ai.AnswerReport
import dev.arc.launcher.data.ai.AnswerReports
import dev.arc.launcher.data.ai.ConsentKind
import dev.arc.launcher.data.ai.ConsentStore
import dev.arc.launcher.data.ai.ReportReason
import dev.arc.launcher.data.ai.ReportSource
import dev.arc.launcher.data.ai.SUPPORT_EMAIL
import dev.arc.launcher.data.voice.SpeechPrivacy
import dev.arc.launcher.ui.consent.ArcSheet
import dev.arc.launcher.ui.consent.ConsentContent
import dev.arc.launcher.ui.consent.rememberConsentGate
import dev.arc.launcher.ui.muse.ReportAnswerAction
import dev.arc.launcher.ui.muse.ReportAnswerSheet
import dev.arc.launcher.ui.overlay.PrivacyNav
import dev.arc.launcher.ui.overlay.PrivacyPolicyPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Trust & compliance: reporting AI answers, the consent disclosures, the privacy page and the voice wording. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class TrustTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val shots = File("src/test/screenshots/trust").apply { mkdirs() }
    private val record = RoborazziOptions(taskType = RoborazziTaskType.Record)
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun clean() {
        ctx.getSharedPreferences(ConsentStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        AnswerReports.get(ctx).clear()
    }

    @After fun closePrivacy() = PrivacyNav.close()

    // ------------------------------------------------------------------------------------ report log

    private fun report(i: Int, answer: String = "Answer $i") =
        AnswerReport(at = 1_000L + i, source = ReportSource.ANDY, reason = ReportReason.WRONG, answer = answer, question = "Q$i", note = "n$i")

    @Test fun reportLogKeepsTheNewestCappedAndTrimmed() {
        val log = AnswerReports(File(tmp.root, "r/reports.json"))
        assertTrue(log.all().isEmpty())
        log.add(report(0, answer = "x".repeat(AnswerReports.MAX_TEXT + 500)))
        assertEquals(AnswerReports.MAX_TEXT, log.all().single().answer.length)
        repeat(AnswerReports.MAX + 9) { log.add(report(it + 1)) }
        val all = log.all()
        assertEquals(AnswerReports.MAX, all.size)
        assertEquals("Answer ${AnswerReports.MAX + 9}", all.last().answer)
        assertEquals("Answer 10", all.first().answer)
        assertEquals(ReportReason.WRONG, all.first().reason)
        assertEquals("n10", all.first().note)
        log.clear()
        assertTrue(log.all().isEmpty())
    }

    @Test fun corruptLogReadsAsEmptyAndRecovers() {
        val f = File(tmp.root, "reports.json").apply { writeText("{not json") }
        val log = AnswerReports(f)
        assertTrue(log.all().isEmpty())
        log.add(report(1))
        assertEquals(1, log.all().size)
    }

    @Test fun emailDraftGoesToSupportWithOnlyTheFlaggedTurn() {
        val i = AnswerReports.emailIntent(report(3, answer = "The moon is cheese."))
        assertEquals(Intent.ACTION_SENDTO, i.action)
        assertEquals("mailto", i.data?.scheme)
        assertEquals(listOf(SUPPORT_EMAIL), i.getStringArrayExtra(Intent.EXTRA_EMAIL)!!.toList())
        val body = i.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(body.contains("Reason: Wrong") && body.contains("The moon is cheese.") && body.contains("Q3"))
        assertTrue(body.contains("Only this answer is included"))
    }

    @Test fun reportingAnAnswerFromItsFlagSavesIt() {
        val vm = freshViewModel()
        compose.setContent { ArcTestTheme(vm) { ReportAnswerAction("Paris is in Spain.", ReportSource.LEARN, question = "Where is Paris?") } }
        compose.onNodeWithContentDescription("Report this answer").performClick()
        compose.onNodeWithText("Report this answer").assertIsDisplayed()
        // No reason yet: nothing is filed.
        compose.onNodeWithText("CHOOSE A REASON").performScrollTo().performClick()
        assertTrue(AnswerReports.get(ctx).all().isEmpty())
        compose.onNodeWithText("WRONG").performClick()
        // Leave email off for the test: the copy stays on the phone.
        compose.onNodeWithText("EMAIL IT TO THE AI ANDY TEAM").performScrollTo().performClick()
        compose.onNodeWithText("SEND REPORT").performScrollTo().performClick()
        compose.waitForIdle()
        val saved = AnswerReports.get(ctx).all().single()
        assertEquals(ReportReason.WRONG, saved.reason)
        assertEquals(ReportSource.LEARN, saved.source)
        assertEquals("Paris is in Spain.", saved.answer)
        assertEquals("Where is Paris?", saved.question)
        assertTrue(compose.onAllNodesWithText("SEND REPORT").fetchSemanticsNodes().isEmpty())
    }

    // ------------------------------------------------------------------------------------ consent

    @Test fun consentIsRememberedPerVersion() {
        val store = ConsentStore(ctx)
        assertFalse(store.isAccepted(ConsentKind.ACCESSIBILITY))
        store.accept(ConsentKind.ACCESSIBILITY)
        assertTrue(store.isAccepted(ConsentKind.ACCESSIBILITY))
        assertTrue(ConsentStore(ctx).isAccepted(ConsentKind.ACCESSIBILITY))
        assertFalse(store.isAccepted(ConsentKind.AI_DATA))
        // An older version's yes doesn't count for new wording.
        ctx.getSharedPreferences(ConsentStore.FILE, Context.MODE_PRIVATE).edit()
            .putInt(ConsentKind.AI_DATA.key, ConsentKind.AI_DATA.version - 1).commit()
        assertFalse(store.isAccepted(ConsentKind.AI_DATA))
        // Explainers before a permission prompt are shown every time.
        store.accept(ConsentKind.NOTIFICATION_ACCESS)
        assertFalse(store.isAccepted(ConsentKind.NOTIFICATION_ACCESS))
        store.revoke(ConsentKind.ACCESSIBILITY)
        assertFalse(store.isAccepted(ConsentKind.ACCESSIBILITY))
    }

    @Test fun accessibilityDisclosureComesBeforeSettingsOnceAgreed() {
        val vm = freshViewModel()
        var opened = 0
        compose.setContent {
            ArcTestTheme(vm) {
                val gate = rememberConsentGate(ConsentKind.ACCESSIBILITY)
                HudChip("OPEN ACCESSIBILITY") { gate.ask { opened++ } }
            }
        }
        compose.onNodeWithText("OPEN ACCESSIBILITY").performClick()
        compose.onNodeWithText("Allow AI Andy's accessibility service?").assertIsDisplayed()
        assertEquals(0, opened)
        // "No thanks" goes nowhere and asks again next time.
        compose.onNodeWithText("NO THANKS").performScrollTo().performClick()
        assertEquals(0, opened)
        compose.onNodeWithText("OPEN ACCESSIBILITY").performClick()
        compose.onNodeWithText("AGREE & OPEN SETTINGS").performScrollTo().performClick()
        assertEquals(1, opened)
        assertTrue(ConsentStore(ctx).isAccepted(ConsentKind.ACCESSIBILITY))
        // Remembered: straight through.
        compose.onNodeWithText("OPEN ACCESSIBILITY").performClick()
        assertEquals(2, opened)
        assertTrue(compose.onAllNodesWithText("AGREE & OPEN SETTINGS").fetchSemanticsNodes().isEmpty())
    }

    @Test fun aiDataConsentNamesTheProviderAndLinksThePolicy() {
        val vm = freshViewModel()
        var saved = 0
        compose.setContent {
            ArcTestTheme(vm) {
                val gate = rememberConsentGate(ConsentKind.AI_DATA)
                HudChip("SAVE KEY") { gate.ask("OpenAI") { saved++ } }
            }
        }
        compose.onNodeWithText("SAVE KEY").performClick()
        compose.onNodeWithText("Send your requests to OpenAI?").assertIsDisplayed()
        compose.onNodeWithText("READ THE PRIVACY POLICY").performScrollTo().performClick()
        compose.onNodeWithText("THE SHORT VERSION").assertIsDisplayed()
        assertEquals(0, saved)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("I AGREE").performScrollTo().performClick()
        assertEquals(1, saved)
    }

    // ------------------------------------------------------------------------------------ wording

    @Test fun voicePrivacyLineIsAccurate() {
        val online = SpeechPrivacy.settingsLine(onDevice = false)
        assertTrue(online.contains("wake word is detected on this phone"))
        assertTrue(online.contains("may process the audio online"))
        assertFalse(online.contains("never leaves"))
        assertTrue(SpeechPrivacy.settingsLine(onDevice = true).contains("turned into text on this phone too"))
    }

    // ------------------------------------------------------------------------------------ baselines

    @Composable
    private fun OnScrim(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)), contentAlignment = Alignment.BottomCenter) { content() }
    }

    @Test fun recordReportSheet() {
        val vm = freshViewModel()
        compose.setContent {
            ArcTestTheme(vm) {
                OnScrim {
                    ArcSheet {
                        ReportAnswerSheet(ReportReason.WRONG, {}, "The date is a year off.", {}, true, {}, {}, {})
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage(File(shots, "report_sheet.png").path, roborazziOptions = record)
    }

    @Test fun recordAccessibilityDisclosure() {
        val vm = freshViewModel()
        compose.setContent { ArcTestTheme(vm) { OnScrim { ArcSheet { ConsentContent(ConsentKind.ACCESSIBILITY, null, {}, {}, {}) } } } }
        compose.onRoot().captureRoboImage(File(shots, "accessibility_disclosure.png").path, roborazziOptions = record)
    }

    @Test fun recordAiDataDisclosure() {
        val vm = freshViewModel()
        compose.setContent { ArcTestTheme(vm) { OnScrim { ArcSheet { ConsentContent(ConsentKind.AI_DATA, "OpenCode", {}, {}, {}) } } } }
        compose.onRoot().captureRoboImage(File(shots, "ai_data_disclosure.png").path, roborazziOptions = record)
    }

    @Test fun recordPrivacyPage() {
        val vm = freshViewModel()
        compose.setContent { ArcTestTheme(vm) { PrivacyPolicyPage(onClose = {}) } }
        compose.onNodeWithText("THE SHORT VERSION").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "privacy_page.png").path, roborazziOptions = record)
    }
}
