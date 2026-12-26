package dev.arc.launcher.vision

import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.vision.OfflineAnswers
import dev.arc.launcher.data.vision.VisionBarcode
import dev.arc.launcher.data.vision.VisionHints
import dev.arc.launcher.data.vision.VisionLabel
import dev.arc.launcher.data.vision.VisionPrompts
import dev.arc.launcher.data.vision.VisionRoute
import dev.arc.launcher.data.vision.WikipediaSummaries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** Formatting, prompt building, parsing and routing (Robolectric only for org.json). */
@RunWith(AndroidJUnit4::class)
class VisionFormattingTest {
    private val hints = VisionHints(
        text = "  STOP  \n\n  No   entry \t after 6pm ",
        labels = listOf(VisionLabel("Sign", 0.95f), VisionLabel("Street", 0.71f), VisionLabel("Cat", 0.2f), VisionLabel("sign", 0.65f)),
        barcodes = listOf(VisionBarcode("https://example.org", "link")),
    )

    @Test fun ocrIsCleanedIntoLines() {
        assertEquals("STOP\nNo entry after 6pm", VisionHints.cleanOcr(hints.text))
    }

    @Test fun topLabelsDropLowConfidenceAndDuplicates() {
        assertEquals(listOf("Sign", "Street"), hints.topLabels().map { it.text })
    }

    @Test fun promptBlockHasTextLabelsAndCodes() {
        val p = hints.formatForPrompt()
        assertTrue(p, p.contains("Text read on the phone (OCR, may contain errors)"))
        assertTrue(p, p.contains("STOP\nNo entry after 6pm"))
        assertTrue(p, p.contains("On-device image labels: Sign (95%), Street (71%)"))
        assertFalse(p, p.contains("Cat"))
        assertTrue(p, p.contains("Barcodes: link: https://example.org"))
    }

    @Test fun longOcrIsCapped() {
        val p = VisionHints(text = "word ".repeat(1000)).formatForPrompt(maxText = 50)
        assertTrue(p.contains("…"))
        assertTrue(p.length < 200)
    }

    @Test fun emptyHintsFormatToNothing() {
        assertTrue(VisionHints().isEmpty)
        assertEquals("", VisionHints().formatForPrompt())
        assertEquals("What am I looking at?", VisionPrompts.userText("", VisionHints()))
    }

    @Test fun userTextCarriesQuestionAndHints() {
        val t = VisionPrompts.userText("What does this sign say?", hints)
        assertTrue(t.startsWith("What does this sign say?\n\n"))
        assertTrue(t.contains("No entry after 6pm"))
        assertFalse(t.contains("isn't available"))
        assertTrue(VisionPrompts.userText("Q", hints, withPhoto = false).contains("isn't available"))
    }

    @Test fun systemPromptNamesTheLanguageAndSubjectProtocol() {
        val s = VisionPrompts.system("ar")
        assertTrue(s.contains("Arabic"))
        assertTrue(s.contains("SUBJECT:"))
    }

    @Test fun parseSplitsAnswerAndSubject() {
        val (a, s) = VisionPrompts.parse("This is the **Eiffel Tower** in Paris.\nIt is 330 m tall.\nSUBJECT: Eiffel Tower")
        assertEquals("This is the Eiffel Tower in Paris. It is 330 m tall.", a)
        assertEquals("Eiffel Tower", s)
        assertNull(VisionPrompts.parse("A blue mug.\nSUBJECT: none").second)
        assertEquals("A blue mug." to null, VisionPrompts.parse("A blue mug."))
        assertEquals("Mona Lisa", VisionPrompts.parse("A painting.\n**SUBJECT:** \"Mona Lisa\"").second)
    }

    @Test fun firstSentences() {
        assertEquals("A. B!", VisionPrompts.firstSentences("A. B! C? D.", 2))
    }

    @Test fun offlineAnswerReadsTextThenCodeThenLabels() {
        val a = OfflineAnswers.describe(hints, "en")
        assertEquals("I can read: STOP No entry after 6pm. There's a link: https://example.org. It looks like: sign, street.", a)
        assertTrue(OfflineAnswers.describe(hints, "ar").startsWith("أستطيع أن أقرأ: "))
        assertEquals(OfflineAnswers.nothingSeen("en"), OfflineAnswers.describe(VisionHints(), "en"))
    }

    @Test fun routeChoosesVisionModel() {
        val go = AiConfig(ProviderKind.OPENCODE_GO, model = "glm-5.3")
        assertEquals(VisionRoute.WithImage(go.copy(model = "qwen3.8-flash")), VisionRoute.resolve(go))
        assertEquals(VisionRoute.WithImage(go.copy(model = "qwen3.8-max")), VisionRoute.resolve(go, "qwen3.8-max"))
        val claude = AiConfig(ProviderKind.CLAUDE)
        assertEquals(VisionRoute.WithImage(claude), VisionRoute.resolve(claude))
        val zen = AiConfig(ProviderKind.OPENCODE_ZEN, model = "deepseek-v4.1-flash")
        assertEquals(VisionRoute.HintsOnly(zen), VisionRoute.resolve(zen))
        assertEquals(VisionRoute.Offline, VisionRoute.resolve(AiConfig()))
    }

    @Test fun wikipediaUrlAndParse() {
        assertEquals(
            "https://en.wikipedia.org/api/rest_v1/page/summary/Burj_Khalifa",
            WikipediaSummaries.url("en", "Burj Khalifa"),
        )
        val json = """{"type":"standard","title":"Burj Khalifa","extract":"The Burj Khalifa is a skyscraper in Dubai.",
            "content_urls":{"desktop":{"page":"https://en.wikipedia.org/wiki/Burj_Khalifa"}}}"""
        val w = WikipediaSummaries.parse(json, "en")!!
        assertEquals("Burj Khalifa", w.title)
        assertEquals("https://en.wikipedia.org/wiki/Burj_Khalifa", w.url)
        assertNull(WikipediaSummaries.parse("""{"type":"disambiguation","extract":"x"}""", "en"))
        assertNull(WikipediaSummaries.parse("not json", "en"))
    }
}
