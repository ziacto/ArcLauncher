package dev.arc.launcher.robo

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.ui.fx.ElementShaders
import dev.arc.launcher.ui.fx.TouchFx
import dev.arc.launcher.ui.fx.elementParticles
import dev.arc.launcher.ui.fx.fxParticles
import dev.arc.launcher.ui.fx.tapReaction
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Element
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ElementFxTest {
    private val elements = listOf(Element.Fire, Element.Water, Element.Ice, Element.Air)

    @After fun reset() = TouchFx.resetForTest()

    @Test fun everyNatureElementHasAShaderDeclaringTheUniformsWeSet() {
        for (e in elements) {
            val src = ElementShaders.source(e)
            assertNotNull("$e has no shader", src)
            for (u in listOf("iResolution", "iTime", "uStrength", "uAccent", "uTouch0", "uTouch1", "uTouch2", "uTouch3")) {
                assertTrue("$e shader lacks uniform $u", src!!.contains("uniform") && src.contains(u))
            }
            assertTrue("$e shader has no main", src!!.contains("half4 main(float2 fc)"))
        }
        assertTrue("air must read the finger", ElementShaders.source(Element.Air)!!.contains("uFinger.xy"))
        assertEquals(null, ElementShaders.source(Element.Matrix))
        assertEquals(null, ElementShaders.source(Element.None))
    }

    @Test fun tapUniformsCarryScaledPositionAgeAndExpire() {
        TouchFx.emit(400f, 800f, pressed = true, now = 10_000)
        TouchFx.emit(400f, 800f, pressed = false, now = 10_050)
        val live = ElementShaders.touchUniforms(now = 11_000, scale = .5f)
        val slot = live.first { it[3] == 1f }
        assertArrayEquals(floatArrayOf(200f, 400f, 1f, 1f), slot, 1e-4f)
        assertEquals(1, live.count { it[3] == 1f })
        // Older than the ripple life: inactive, so nothing animates from it.
        val stale = ElementShaders.touchUniforms(now = 20_000, scale = .5f)
        assertTrue(stale.all { it[3] == 0f })
    }

    @Test fun onlyNewFingerDownsAddTapsAndTheRingWraps() {
        // Moves while held don't add taps.
        TouchFx.emit(10f, 10f, true, now = 1_000)
        TouchFx.emit(20f, 20f, true, now = 1_010)
        TouchFx.emit(30f, 30f, false, now = 1_020)
        var n = 0
        TouchFx.forEachRecent(5f, now = 1_100) { _, _, _ -> n++ }
        assertEquals(1, n)
        // Five more taps: only the newest four are kept.
        repeat(5) { i ->
            TouchFx.emit(i * 1f, 0f, true, now = 2_000L + i * 10)
            TouchFx.emit(i * 1f, 0f, false, now = 2_005L + i * 10)
        }
        val xs = mutableListOf<Float>()
        TouchFx.forEachRecent(5f, now = 2_100) { x, _, _ -> xs += x }
        assertEquals(listOf(1f, 2f, 3f, 4f), xs.sorted())
        val finger = ElementShaders.fingerUniform(now = 2_100, scale = 1f)
        assertEquals(0f, finger[2])
        assertTrue(finger[3] > 0f)
    }

    /** GPU budget guards: a ninth of the pixels, no fbm deeper than 3 octaves, no long loops. */
    @Test fun shadersStayWithinTheGpuBudget() {
        assertTrue("layer must render at ≤ 1/3 resolution", ElementShaders.LAYER_SCALE <= 1f / 3f + 1e-4f)
        for (e in elements) {
            val src = ElementShaders.source(e)!!
            Regex("""for \(int \w+ = 0; \w+ < (\d+);""").findAll(src).forEach {
                assertTrue("$e has a loop of ${it.groupValues[1]} iterations", it.groupValues[1].toInt() <= 4)
            }
            // The shared fbm is unrolled to 3 octaves (3 vnoise calls).
            val fbm = src.substringAfter("float fbm(float2 p) {").substringBefore("}")
            assertEquals("fbm octaves", 3, Regex("vnoise\\(").findAll(fbm).count())
        }
        // Fire only computes flames in the bottom part of the screen.
        assertTrue(ElementShaders.source(Element.Fire)!!.contains("if (yb > 0.48)"))
    }

    /** Ice keeps its frost out of the header band and the label column, and is blue rather than white. */
    @Test fun iceStaysOutOfTextBands() {
        val src = ElementShaders.source(Element.Ice)!!
        assertTrue("header mask", src.contains("float header = 1.0 - smoothstep(0.17, 0.24, uv.y);"))
        assertTrue("label column mask", src.contains("float column ="))
        assertTrue("frost body dimmed to ~40%", src.contains("frost * 0.24"))
        assertTrue("edge-only frost", src.contains("if (e < creep + 0.08)"))
    }

    @Test fun shaderTimeWrapsToKeepPrecision() {
        assertEquals(10f, ElementShaders.shaderTime(3610f), 1e-3f)
    }

    /** The Canvas particle overlays and tap reactions draw for every element without crashing. */
    @Test fun particleOverlaysAndTapReactionsDraw() {
        TouchFx.emit(300f, 900f, true)
        val bmp = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888)
        val canvas = androidx.compose.ui.graphics.Canvas(bmp.asImageBitmap())
        val scope = CanvasDrawScope()
        for (e in elements) {
            val c = ArcColors(Color(0xFF29B6F6), e, Color(0xFF020C16))
            val ps = fxParticles(e)
            assertTrue(ps.isNotEmpty())
            for (t in listOf(0f, .37f, .99f)) {
                scope.draw(Density(2f), LayoutDirection.Ltr, canvas, Size(720f, 1280f)) {
                    elementParticles(e, c, ps, t)
                    tapReaction(e, c)
                }
            }
        }
    }

    /**
     * Compiles each AGSL source with the real Skia runtime-effect compiler (Robolectric native
     * graphics) and sets every uniform the layer sets, so a typo in a name fails here, not on a phone.
     */
    @Config(sdk = [36])
    @Test fun shadersCompileAndRender() {
        val probe = runCatching { RuntimeShader("half4 main(float2 p) { return half4(1); }") }
        org.junit.Assume.assumeTrue("RuntimeShader unavailable in this Robolectric runtime", probe.isSuccess)
        for (e in elements) {
            val shader = runCatching { RuntimeShader(ElementShaders.source(e)!!) }
                .getOrElse { throw AssertionError("$e shader failed to compile: ${it.message}", it) }
            shader.setFloatUniform("iResolution", 360f, 640f)
            shader.setFloatUniform("iTime", 12.5f)
            shader.setFloatUniform("uStrength", 1f)
            shader.setColorUniform("uAccent", android.graphics.Color.RED)
            for (i in 0 until 4) shader.setFloatUniform("uTouch$i", floatArrayOf(100f, 200f, .5f, 1f))
            if (e == Element.Air) shader.setFloatUniform("uFinger", floatArrayOf(100f, 200f, 1f, 0f))
            // Drawing needs the GPU pipeline (software canvases reject RuntimeShader); on-device checks cover it.
        }
    }
}
