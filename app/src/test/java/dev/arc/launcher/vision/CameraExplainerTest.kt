package dev.arc.launcher.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.vision.CameraExplainer
import dev.arc.launcher.data.vision.PhotoPrep
import dev.arc.launcher.data.vision.VisionAnalyzer
import dev.arc.launcher.data.vision.VisionChat
import dev.arc.launcher.data.vision.VisionHints
import dev.arc.launcher.data.vision.VisionLabel
import dev.arc.launcher.data.vision.VisionRoute
import dev.arc.launcher.data.vision.WikiLookup
import dev.arc.launcher.data.vision.WikiSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.max

/** Downscaling and the explain flow with fake ML Kit, fake LLM and fake Wikipedia. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraExplainerTest {
    private val go = AiConfig(ProviderKind.OPENCODE_GO, model = "glm-5.3")
    private val hints = VisionHints(text = "Pharmacy\nOpen 24h", labels = listOf(VisionLabel("Building", 0.9f)))
    private val photo by lazy { PhotoPrep.prepare(noisy(640, 480)) }

    private class FakeChat(private val reply: String? = null, private val error: Exception? = null) : VisionChat {
        val calls = mutableListOf<Pair<String, ChatMsg.User>>()
        override suspend fun ask(system: String, user: ChatMsg.User): String {
            calls += system to user
            error?.let { throw it }
            return reply.orEmpty()
        }
    }

    private class FakeWiki(private val page: WikiSummary?) : WikiLookup {
        val asked = mutableListOf<Pair<String, String>>()
        override suspend fun summary(lang: String, title: String): WikiSummary? { asked += lang to title; return page }
    }

    private fun explainer(route: VisionRoute, chat: FakeChat, wiki: WikiLookup? = null, timeout: Long = 30_000) = CameraExplainer(
        analyzer = VisionAnalyzer { hints },
        route = { route },
        chatFor = { chat },
        wiki = wiki,
        timeoutMs = timeout,
    )

    /** A bitmap with per-pixel noise, so JPEG can't compress it to nothing. */
    private fun noisy(w: Int, h: Int): Bitmap {
        val rnd = java.util.Random(7)
        val px = IntArray(w * h) { Color.rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)) }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    // ---- Downscaling ----

    @Test fun targetSizeKeepsAspectAndNeverUpscales() {
        assertEquals(1024 to 768, PhotoPrep.targetSize(4000, 3000))
        assertEquals(576 to 1024, PhotoPrep.targetSize(2250, 4000))
        assertEquals(800 to 600, PhotoPrep.targetSize(800, 600))
        assertEquals(2, PhotoPrep.sampleSize(4000, 3000))
        assertEquals(4, PhotoPrep.sampleSize(8000, 6000))
        assertEquals(1, PhotoPrep.sampleSize(1500, 1000))
        assertEquals(90, PhotoPrep.rotationFor(ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(0, PhotoPrep.rotationFor(ExifInterface.ORIENTATION_NORMAL))
    }

    @Test fun largeNoisyPhotoFitsSizeAndByteBudget() {
        val p = PhotoPrep.prepare(noisy(2000, 1500))
        assertTrue("${p.width}x${p.height}", max(p.width, p.height) <= PhotoPrep.MAX_SIDE)
        assertTrue("${p.jpeg.size} bytes", p.jpeg.size <= PhotoPrep.MAX_BYTES)
        assertTrue(p.toImagePart().base64.isNotEmpty())
        assertEquals("image/jpeg", p.toImagePart().mime)
    }

    @Test fun rotationSwapsSides() {
        val p = PhotoPrep.prepare(noisy(400, 200), rotateDegrees = 90)
        assertEquals(200, p.width)
        assertEquals(400, p.height)
    }

    @Test fun prepareFromFileDecodesAndDownscales() {
        val big = Bitmap.createBitmap(3000, 2000, Bitmap.Config.ARGB_8888)
        Canvas(big).drawRect(0f, 0f, 1500f, 1000f, Paint().apply { color = Color.RED })
        val f = File.createTempFile("cam", ".jpg")
        try {
            f.outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            val p = PhotoPrep.prepare(f)!!
            assertEquals(1024, p.width)
            assertEquals(683, p.height)
            assertTrue(BitmapFactory.decodeByteArray(p.jpeg, 0, p.jpeg.size) != null)
        } finally {
            f.delete()
        }
        val junk = File.createTempFile("cam", ".jpg").apply { writeText("not an image") }
        assertNull(PhotoPrep.prepare(junk))
        junk.delete()
    }

    // ---- Explain flow ----

    @Test fun onlineSendsPhotoWithHintsAndFetchesWikipedia() = runTest {
        val chat = FakeChat("This is a pharmacy, open all day and night.\nSUBJECT: Pharmacy (shop)")
        val wiki = FakeWiki(WikiSummary("Pharmacy (shop)", "A pharmacy sells medicines. It is staffed by pharmacists.", null, "en"))
        val r = explainer(VisionRoute.WithImage(go.copy(model = "qwen3.8-flash")), chat, wiki).explain(photo, "What is this?", "en")

        assertEquals("This is a pharmacy, open all day and night.", r.spoken)
        assertEquals("Pharmacy (shop)", r.subject)
        assertFalse(r.offline)
        assertTrue(r.source, r.source.contains("qwen3.8-flash"))
        assertTrue(r.source, r.source.contains("Wikipedia: Pharmacy (shop) (CC BY-SA 4.0)"))
        val user = chat.calls.single().second
        assertEquals(1, user.images.size)
        assertTrue(user.text.startsWith("What is this?"))
        assertTrue(user.text.contains("Pharmacy\nOpen 24h"))
        assertTrue(user.text.contains("Building (90%)"))
        assertEquals(listOf("en" to "Pharmacy (shop)"), wiki.asked)

        // "Tell me more" speaks the Wikipedia extract without another AI call.
        val more = explainer(VisionRoute.WithImage(go), chat, wiki).more(photo, "en", r)
        assertEquals("A pharmacy sells medicines. It is staffed by pharmacists.", more.spoken)
        assertEquals(1, chat.calls.size)
    }

    @Test fun wikipediaFallsBackToEnglish() = runTest {
        val wiki = object : WikiLookup {
            val asked = mutableListOf<String>()
            override suspend fun summary(lang: String, title: String): WikiSummary? {
                asked += lang
                return if (lang == "en") WikiSummary(title, "x.", null, "en") else null
            }
        }
        val r = explainer(VisionRoute.WithImage(go), FakeChat("برج.\nSUBJECT: Burj Khalifa"), wiki).explain(photo, "ما هذا؟", "ar")
        assertEquals(listOf("ar", "en"), wiki.asked)
        assertEquals("Burj Khalifa", r.wiki?.title)
    }

    @Test fun noAiAnswersFromOnDeviceHints() = runTest {
        val chat = FakeChat("unused")
        val r = explainer(VisionRoute.Offline, chat).explain(photo, "What is this?", "en")
        assertTrue(r.offline)
        assertEquals("I can read: Pharmacy Open 24h. It looks like: building.", r.spoken)
        assertEquals("On this phone (offline)", r.source)
        assertTrue(chat.calls.isEmpty())
    }

    @Test fun networkFailureFallsBackToOffline() = runTest {
        val r = explainer(VisionRoute.WithImage(go), FakeChat(error = AiError.Unreachable("no network"))).explain(photo, "?", "en")
        assertTrue(r.offline)
        assertTrue(r.spoken.startsWith("I can read: Pharmacy"))
    }

    @Test fun slowAiTimesOutToOffline() = runTest {
        val slow = object : VisionChat {
            override suspend fun ask(system: String, user: ChatMsg.User): String { delay(60_000); return "late" }
        }
        val e = CameraExplainer(VisionAnalyzer { hints }, { VisionRoute.WithImage(go) }, { slow }, null, timeoutMs = 1_000)
        assertTrue(e.explain(photo, "?", "en").offline)
    }

    @Test fun textOnlyProviderNeverReceivesThePhoto() = runTest {
        val chat = FakeChat("A pharmacy sign.\nSUBJECT: none")
        val r = explainer(VisionRoute.HintsOnly(AiConfig(ProviderKind.OPENCODE_ZEN)), chat).explain(photo, "?", "en")
        assertEquals("A pharmacy sign.", r.spoken)
        assertNull(r.subject)
        assertTrue(chat.calls.single().second.images.isEmpty())
    }

    @Test fun readTextUsesLocalOcrAndTranslateNeedsInternet() = runTest {
        val chat = FakeChat("unused")
        val e = explainer(VisionRoute.Offline, chat)
        assertEquals("Pharmacy Open 24h", e.readText(photo, "en", null).spoken)
        assertEquals("I need the internet and an AI connection for that.", e.translate(photo, "en", null).spoken)
        assertTrue(chat.calls.isEmpty())
    }

    @Test fun readTextWithoutLocalOcrAsksTheModel() = runTest {
        val chat = FakeChat("صيدلية\nSUBJECT: none")
        val e = CameraExplainer(VisionAnalyzer { VisionHints() }, { VisionRoute.WithImage(go) }, { chat }, null)
        assertEquals("صيدلية", e.readText(photo, "ar", null).spoken)
        assertTrue(chat.calls.single().second.text.startsWith("Read out all the text"))
    }
}
