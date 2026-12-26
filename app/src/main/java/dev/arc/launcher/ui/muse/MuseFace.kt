package dev.arc.launcher.ui.muse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.arc.launcher.data.ai.MusePhase
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Element
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.contrast
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The Muse's holographic face: a glowing orb with two eyes, a mouth driven by [level], rings that
 * pulse with the mic while listening and spin while thinking, and a motif per element theme.
 *
 * Eyes and mouth are inked against the orb's own core colour (picked for contrast), so the face reads
 * on dark themes, light skins (Drift, Retro paper) and near-white accents alike.
 *
 * Frames: while listening/thinking/speaking it runs its own frame clock (it must keep moving even if
 * the user isn't touching the screen); otherwise it reads the shared ambient clock, which stops when
 * ARC is idle, so a resting face costs zero frames.
 */
@Composable
fun MuseFace(phase: MusePhase, level: () -> Float, modifier: Modifier = Modifier, size: Dp = 160.dp, halo: Boolean = true) {
    val c = LocalArc.current
    val ambient = LocalAmbientTime.current
    val active = phase == MusePhase.Listening || phase == MusePhase.Thinking || phase == MusePhase.Speaking
    val activeTime = remember { mutableFloatStateOf(0f) }
    val smooth = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        var last = -1L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last < 0) 0f else (now - last) / 1e9f
                last = now
                activeTime.floatValue += dt
                // Ease toward the audio level: opens fast, closes gently.
                val target = level()
                val k = if (target > smooth.floatValue) 18f else 6f
                smooth.floatValue += (target - smooth.floatValue) * (k * dt).coerceAtMost(1f)
            }
        }
    }
    val tint = if (phase == MusePhase.Error) c.danger else c.accent
    val core = remember(c.bg, tint) { lerp(c.bg, tint, .26f) }
    val ink = remember(core, c.text) { faceInk(core, c.text) }

    Canvas(modifier.size(size)) {
        val t = if (active) activeTime.floatValue else ambient.value
        val lvl = if (active) smooth.floatValue else 0f
        val r = this.size.minDimension / 2f
        val center = Offset(r, r)
        drawOrb(tint, core, center, r, t, halo)
        drawRings(c, center, r, t, phase, lvl)
        drawMotif(c, center, r, t)
        drawEyes(c, ink, core, center, r, t, phase, lvl)
        drawMouth(c, ink, center, r, if (phase == MusePhase.Speaking) lvl else 0f, phase)
    }
}

/** Feature colour on the core: the theme's text colour when it reads, else plain light/dark ink. */
internal fun faceInk(core: Color, text: Color): Color = when {
    contrast(text, core) >= 4.5f -> text
    core.luminance() > .4f -> Color(0xFF101418)
    else -> Color.White
}

/** [halo] = false drops the outer glow and the core's ring, for hosts that frame the face themselves (the dial core). */
private fun DrawScope.drawOrb(tint: Color, coreColor: Color, center: Offset, r: Float, t: Float, halo: Boolean = true) {
    val core = r * 0.62f
    if (halo) drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = .35f), Color.Transparent), center, r), r, center)
    // A solid core (not see-through) so the features always sit on a known colour; a soft sheen on top.
    drawCircle(coreColor, core, center)
    drawCircle(
        Brush.radialGradient(listOf(Color.White.copy(alpha = .10f), Color.Transparent), center + Offset(-core * .35f, -core * .45f), core * .9f),
        core, center,
    )
    if (halo) drawCircle(tint.copy(alpha = .9f), core, center, style = Stroke(1.5.dp.toPx()))
    // Hologram scanlines drifting down the face.
    val gap = 5.dp.toPx()
    val offset = (t * 14.dp.toPx()) % gap
    var y = center.y - core + offset
    while (y < center.y + core) {
        val half = kotlin.math.sqrt((core * core - (y - center.y) * (y - center.y)).coerceAtLeast(0f))
        drawLine(tint.copy(alpha = .07f), Offset(center.x - half, y), Offset(center.x + half, y), 1f)
        y += gap
    }
}

private fun DrawScope.drawRings(c: ArcColors, center: Offset, r: Float, t: Float, phase: MusePhase, lvl: Float) {
    when (phase) {
        MusePhase.Listening -> {
            repeat(3) { i ->
                val p = ((t * 0.9f + i / 3f) % 1f)
                drawCircle(c.accent.copy(alpha = (1f - p) * .55f), r * (0.66f + 0.34f * p), center, style = Stroke(2.dp.toPx()))
            }
            // A ring that swells with the user's voice, so it's obvious Andy hears them.
            drawCircle(c.accent.copy(alpha = .35f + .5f * lvl), r * (0.66f + 0.22f * lvl), center, style = Stroke((1.5f + 2.5f * lvl).dp.toPx()))
        }
        MusePhase.Thinking -> {
            val ring = r * 0.8f
            val box = Size(ring * 2, ring * 2)
            val tl = center - Offset(ring, ring)
            rotate(t * 220f, center) {
                drawArc(c.accent, 0f, 70f, false, tl, box, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                drawArc(c.accent.copy(alpha = .5f), 180f, 40f, false, tl, box, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        else -> drawCircle(c.accent.copy(alpha = .25f), r * 0.8f, center, style = Stroke(1.dp.toPx()))
    }
}

private fun DrawScope.drawMotif(c: ArcColors, center: Offset, r: Float, t: Float) {
    when (c.element) {
        Element.Fire -> repeat(6) { i ->
            val p = ((t * 0.5f + i / 6f) % 1f)
            val x = center.x + sin(i * 2.1f + t) * r * 0.35f
            drawCircle(lerp(Color(0xFFFFE082), c.accent, p).copy(alpha = (1 - p) * .8f), (2.5f - p * 1.5f).dp.toPx(), Offset(x, center.y + r * 0.55f - p * r * 1.1f))
        }
        Element.Ice -> repeat(6) { i ->
            val a = i * PI.toFloat() / 3f + t * 0.2f
            val p = center + Offset(cos(a) * r * 0.88f, sin(a) * r * 0.88f)
            for (k in 0 until 3) {
                val ang = k * PI.toFloat() / 3f
                val d = Offset(cos(ang), sin(ang)) * 4.dp.toPx()
                drawLine(Color.White.copy(alpha = .6f), p - d, p + d, 1.dp.toPx())
            }
        }
        Element.Water -> repeat(2) { i ->
            val p = ((t * 0.4f + i * 0.5f) % 1f)
            drawCircle(c.accent.copy(alpha = (1 - p) * .35f), r * (0.62f + p * 0.4f), center, style = Stroke(1.dp.toPx()))
        }
        Element.Air -> repeat(3) { i ->
            val a = t * 1.2f + i * 2.1f
            val rr = r * (0.75f + i * 0.07f)
            drawArc(Color.White.copy(alpha = .3f), a * 57.3f, 50f, false, center - Offset(rr, rr), Size(rr * 2, rr * 2), style = Stroke(1.dp.toPx(), cap = StrokeCap.Round))
        }
        Element.Matrix, Element.None, Element.Occasion -> Unit
    }
}

private fun DrawScope.drawEyes(c: ArcColors, ink: Color, coreColor: Color, center: Offset, r: Float, t: Float, phase: MusePhase, lvl: Float) {
    val core = r * 0.62f
    // Blink every few seconds (deterministic spacing from the clock).
    val since = t % 3.7f
    val blink = if (since < 0.14f) 1f - abs(since - 0.07f) / 0.07f else 0f
    val open = (1f - blink).coerceAtLeast(0.12f)
    // Where the eyes look: up and drifting while thinking, otherwise straight ahead.
    val look = if (phase == MusePhase.Thinking) Offset(sin(t * 1.6f) * core * .07f, -core * .06f) else Offset.Zero
    // Listening: eyes widen a little with the user's voice.
    val grow = if (phase == MusePhase.Listening) 1f + .18f * lvl else 1f
    val dx = core * 0.33f
    val eyeY = center.y - core * 0.14f
    for (side in listOf(-1f, 1f)) {
        val e = Offset(center.x + side * dx, eyeY) + look
        if (c.element == Element.Matrix) {
            // Glyph eyes: a block cursor that glitches sideways now and then, scaled to the face.
            val w = core * .17f
            val h = core * .26f * open * grow
            val glitch = if (floor(t * 3f) % 7f == 0f) w * .25f * side else 0f
            drawRect(lerp(if (phase == MusePhase.Error) c.danger else c.accent, Color.White, .25f), Offset(e.x - w / 2 + glitch, e.y - h / 2), Size(w, h))
        } else {
            // Soft rounded pills with a catchlight: readable at 56dp, friendly at 160dp.
            val w = core * .19f * grow
            val h = core * .3f * open * grow
            drawRoundRect(ink, Offset(e.x - w / 2, e.y - h / 2), Size(w, h), CornerRadius(w / 2, w / 2))
            if (open > .6f) {
                val hl = w * .22f
                drawCircle(if (ink.luminance() > .5f) coreColor.copy(alpha = .8f) else Color.White.copy(alpha = .85f), hl, Offset(e.x + w * .18f, e.y - h * .2f))
            }
        }
        if (phase == MusePhase.Error) {
            // Worried brows, so an error never wears a happy face.
            val bw = core * .2f
            val by = e.y - core * .26f
            drawLine(ink, Offset(e.x + side * bw / 2, by), Offset(e.x - side * bw / 2, by - core * .08f), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawMouth(c: ArcColors, ink: Color, center: Offset, r: Float, level: Float, phase: MusePhase) {
    val core = r * 0.62f
    val w = core * 0.44f
    val y = center.y + core * 0.3f
    val stroke = (if (r < 40.dp.toPx()) 2f else 2.5f).dp.toPx()
    when {
        phase == MusePhase.Error -> drawArc(ink, 200f, 140f, false, Offset(center.x - w / 2, y), Size(w, core * .2f), style = Stroke(stroke, cap = StrokeCap.Round))
        phase == MusePhase.Listening ->
            // Attentive: a small closed "o"-ish smile while the user talks.
            drawArc(ink, 20f, 140f, false, Offset(center.x - w * .3f, y - core * .06f), Size(w * .6f, core * .12f), style = Stroke(stroke, cap = StrokeCap.Round))
        level < 0.05f -> {
            // Resting: a soft smile.
            val h = core * 0.12f
            drawArc(ink, 20f, 140f, false, Offset(center.x - w / 2, y - h), Size(w, h * 2), style = Stroke(stroke, cap = StrokeCap.Round))
        }
        else -> {
            val h = core * (0.06f + 0.22f * level)
            drawOval(c.accent.copy(alpha = .35f), Offset(center.x - w / 2, y - h / 2), Size(w, h))
            drawOval(ink, Offset(center.x - w / 2, y - h / 2), Size(w, h), style = Stroke(stroke))
        }
    }
}
