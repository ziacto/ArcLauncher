package dev.arc.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import dev.arc.launcher.data.Wellbeing
import dev.arc.launcher.data.agent.AgentLook
import dev.arc.launcher.data.ai.MusePhase
import dev.arc.launcher.ui.muse.SpeechAction
import dev.arc.launcher.ui.muse.SpeechChips
import dev.arc.launcher.ui.muse.SpeechControls
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalLayoutId
import dev.arc.launcher.ui.theme.SkinKind
import dev.arc.launcher.ui.theme.skinFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * The "i" (Learn and explore) entry on every home layout and Andy's speech controls (floating bar and panel
 * chips) across representative skins, written as contact sheets to build/consistency-shots for a human look,
 * plus the structural checks that keep them native: 48 dp targets, labels, and no emoji-presentation glyphs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ConsistencyShotsTest {
    @get:Rule val compose = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val shots = File("build/consistency-shots").apply { mkdirs() }

    /** Theme name to Accents index. */
    private val themes = listOf(
        "hud_crimson" to 0, "matrix" to 9, "water" to 5, "ice" to 8, "fire" to 7, "air" to 6, "uae" to 12,
    )
    private val layouts = listOf("arc" to 0, "bubble" to 1, "orbit" to 5, "retro" to 6, "terminal" to 4, "dotmatrix" to 7)

    @After
    fun resetPalette() {
        Wellbeing.init(ctx)
        Wellbeing.setRetroPalette(-1)
    }

    @Test
    fun learnEntryOnEveryLayout() {
        RuntimeEnvironment.setQualifiers("w412dp-h860dp-hdpi")
        Wellbeing.init(ctx)
        val vm = freshViewModel(layout = 0, accent = 0)
        compose.mainClock.autoAdvance = false
        compose.setContent { ArcApp(vm) }
        for ((layoutName, layout) in layouts) {
            val row = ArrayList<Pair<String, Bitmap>>()
            val variants = if (layout == 6) listOf("paper" to 2, "sage" to 0, "brown" to 1).map { (n, p) -> Triple(n, 0, p) }
            else themes.map { (n, a) -> Triple(n, a, -1) }
            for ((name, accent, palette) in variants) {
                Wellbeing.setRetroPalette(palette)
                vm.prefs.setLayout(layout)
                vm.prefs.setAccent(accent)
                compose.mainClock.advanceTimeBy(1500)
                // Every layout offers exactly one "Learn and explore" entry, at least 48 dp square.
                val nodes = compose.onAllNodesWithContentDescription("Learn and explore").fetchSemanticsNodes()
                assertEquals("$layoutName/$name", 1, nodes.size)
                val density = ctx.resources.displayMetrics.density
                val b = nodes.single().boundsInRoot
                assertTrue("$layoutName/$name i-target ${b.width / density}x${b.height / density} dp", b.width / density >= 47.5f && b.height / density >= 47.5f)
                row += name to grab("home_${layoutName}__$name")
            }
            sheet("home_$layoutName", row)
        }
    }

    @Test
    fun floatingSpeechControlsFollowTheSkin() {
        RuntimeEnvironment.setQualifiers("w360dp-h760dp-xxhdpi")
        val cases = looks()
        val row = ArrayList<Pair<String, Bitmap>>()
        for ((name, look) in cases) {
            val pair = listOf(false, true).map { paused ->
                val bar = SpeechControls.build(ctx, look, paused)
                // Every button: 48 dp, labelled, and drawn in text presentation.
                val dp = ctx.resources.displayMetrics.density
                bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                bar.layout(0, 0, bar.measuredWidth, bar.measuredHeight)
                for (i in 1 until bar.childCount) {
                    val v = bar.getChildAt(i) as TextView
                    assertEquals("$name button size", 48f, v.width / dp, .5f)
                    assertTrue("$name label", !v.contentDescription.isNullOrBlank())
                    assertFalse("$name '${v.text}' may render as emoji", hasEmojiPresentation(v.text.toString()))
                }
                render(bar, look.panelBehind())
            }
            row += name to sideBySide(pair, 0xFF777777.toInt())
        }
        sheet("speech_floating", row, scale = 1f)
    }

    @Test
    fun panelSpeechChipsFollowTheSkin() {
        RuntimeEnvironment.setQualifiers("w420dp-h1900dp-xxhdpi")
        compose.mainClock.autoAdvance = false
        Wellbeing.init(ctx)
        Wellbeing.setRetroPalette(2)
        compose.setContent {
            Column {
                for ((name, accent, layout) in skinCases()) {
                    val t = Accents[accent]
                    val c = ArcColors(t.accent, t.element, t.bg, secondary = t.secondary, occasion = t.occasion)
                    CompositionLocalProvider(LocalArc provides c, LocalLayoutId provides layout) {
                        Column(Modifier.width(420.dp).background(c.bg).padding(8.dp)) {
                            HudText(name, color = c.textDim, size = 9.sp)
                            SpeechChips(MusePhase.Speaking, paused = false, hasAnswer = true, Modifier.padding(top = 4.dp)) {}
                            SpeechChips(MusePhase.Idle, paused = true, hasAnswer = true, Modifier.padding(top = 4.dp)) {}
                            SpeechChips(MusePhase.Idle, paused = false, hasAnswer = true, Modifier.padding(top = 4.dp)) {}
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        // Chips are 48 dp tall and never use emoji-presentation glyphs.
        val density = ctx.resources.displayMetrics.density
        val chips = compose.onAllNodes(SemanticsMatcher("speech chip") { n ->
            n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }?.firstOrNull()
                ?.let { d: String -> d.startsWith("Pause") || d.startsWith("Resume") || d.startsWith("Stop") || d == "Say it again" } == true
        }, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(chips.isNotEmpty())
        for (n in chips) assertTrue("chip ${n.boundsInRoot.height / density} dp", n.boundsInRoot.height / density >= 47.5f)
        for (kind in SkinKind.entries) for (a in SpeechAction.entries) {
            assertFalse(hasEmojiPresentation(dev.arc.launcher.ui.muse.SpeechGlyphs.chip(kind, a)))
        }
        grab("speech_panel_chips")
    }

    // ---- helpers ----

    private fun skinCases() = listOf(
        Triple("hud_crimson", 0, 0), Triple("terminal_matrix", 9, 0), Triple("retro_paper", 0, 6),
        Triple("depth_water", 5, 0), Triple("frost_ice", 8, 0), Triple("ember_fire", 7, 0),
        Triple("drift_air", 6, 0), Triple("minimal", 0, 7), Triple("uae", 12, 0),
    )

    /** The AgentLook ArcApp publishes for a theme + layout (kept in step with ArcApp's LaunchedEffect). */
    private fun looks(): List<Pair<String, AgentLook>> = skinCases().map { (name, accent, layout) ->
        val theme = Accents[accent]
        val sk = skinFor(theme.accent, theme.element, layout, if (layout == 6) 2 else 0, theme.occasion)
        name to AgentLook(
            skin = sk.kind, accent = sk.accent.toArgb(), secondary = theme.secondary.toArgb(), panel = sk.panel.copy(alpha = .95f).toArgb(),
            ink = sk.ink.toArgb(), inkDim = sk.inkDim.toArgb(), onAccent = sk.onAccent.toArgb(),
            cornerDp = when (sk.kind) { SkinKind.RETRO -> 0f; SkinKind.TERMINAL -> 4f; SkinKind.HUD -> 10f; SkinKind.MINIMAL -> 24f; else -> 18f },
            monospace = sk.kind == SkinKind.HUD || sk.kind == SkinKind.TERMINAL || sk.kind == SkinKind.RETRO,
            gala = theme.occasion != null,
        )
    }

    /** A mid-grey "some other app" behind the floating bar. */
    private fun AgentLook.panelBehind() = 0xFF3A3F47.toInt()

    private fun render(v: View, behind: Int): Bitmap {
        val pad = 24
        val bmp = Bitmap.createBitmap(v.width + pad * 2, v.height + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(behind)
        canvas.translate(pad.toFloat(), pad.toFloat())
        v.draw(canvas)
        return bmp
    }

    private fun sideBySide(parts: List<Bitmap>, bg: Int): Bitmap {
        val w = parts.sumOf { it.width }
        val h = parts.maxOf { it.height }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(bg)
        var x = 0f
        for (p in parts) { c.drawBitmap(p, x, 0f, null); x += p.width }
        return out
    }

    /** One row of labelled shots, scaled down to keep the sheet readable. */
    private fun sheet(name: String, shots: List<Pair<String, Bitmap>>, scale: Float = 0.6f) {
        if (scale == 1f) shots.forEach { (n, b) -> save("${name}__$n", b) }
        val label = 40
        val gap = 12
        val scaled = shots.map { (n, b) -> n to Bitmap.createScaledBitmap(b, (b.width * scale).toInt(), (b.height * scale).toInt(), true) }
        val w = scaled.sumOf { it.second.width } + gap * (scaled.size + 1)
        val h = scaled.maxOf { it.second.height } + label + gap
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(0xFF202020.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 26f }
        var x = gap.toFloat()
        for ((n, b) in scaled) {
            c.drawText(n, x, 30f, paint)
            c.drawBitmap(b, x, label.toFloat(), null)
            x += b.width + gap
        }
        save(name, out)
    }

    /** Captures the root through Roborazzi (no idle wait, so ambient animations don't block) and reads it back. */
    private fun grab(name: String): Bitmap {
        val f = File(shots, "$name.png")
        compose.onRoot().captureRoboImage(f.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        return android.graphics.BitmapFactory.decodeFile(f.path)
    }

    private fun save(name: String, bmp: Bitmap) =
        File(shots, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** Code points that default to (or are commonly drawn as) colour emoji unless followed by U+FE0E. */
    private fun hasEmojiPresentation(s: String): Boolean {
        val risky = setOf(0x23F8, 0x23F9, 0x23FA, 0x23EF, 0x23F5, 0x23F4, 0x25B6, 0x25C0, 0x1F501, 0x1F502, 0x1F504, 0x1F507, 0x2139)
        val cps = s.codePoints().toArray()
        for (i in cps.indices) {
            if (cps[i] >= 0x1F000) return true
            if (cps[i] in risky && cps.getOrNull(i + 1) != 0xFE0E) return true
        }
        return false
    }
}
