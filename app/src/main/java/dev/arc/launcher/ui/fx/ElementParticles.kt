package dev.arc.launcher.ui.fx

import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Element
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

private const val TAU = (2 * PI).toFloat()
private fun frac(v: Float) = v - floor(v)

/** Seeded particle; motion uses whole cycles per 24s loop so the animation repeats seamlessly. */
internal class FxParticle(rnd: Random) {
    val x = rnd.nextFloat()
    val y = rnd.nextFloat()
    val speed = 1 + rnd.nextInt(3)
    val size = rnd.nextFloat()
    val phase = rnd.nextFloat() * TAU
    /** 0 = far, 1 = mid, 2 = near (snow depth layers). */
    val depth = rnd.nextInt(3)
}

internal fun fxParticles(element: Element): List<FxParticle> {
    val rnd = Random(element.ordinal * 7919 + 17)
    val n = when (element) {
        Element.Fire -> 46
        Element.Water -> 40
        Element.Ice -> 70
        Element.Air -> 34
        else -> 0
    }
    return List(n) { FxParticle(rnd) }
}

/**
 * Particle overlay that sits on top of the shader backdrop: embers with trails, bubble streams,
 * depth-layered snow, wind-borne dust and leaves, plus the per-element tap reaction.
 * [t] is the 24-second loop phase (0..1) from the shared ambient clock.
 */
internal fun DrawScope.elementParticles(element: Element, c: ArcColors, ps: List<FxParticle>, t: Float) {
    when (element) {
        Element.Fire -> embers(c, ps, t)
        Element.Water -> bubbleStreams(c, ps, t)
        Element.Ice -> snow(c, ps, t)
        Element.Air -> windborne(c, ps, t)
        else -> Unit
    }
    tapReaction(element, c)
}

private fun DrawScope.embers(c: ArcColors, ps: List<FxParticle>, t: Float) {
    val (w, h) = size
    val hot = Color(0xFFFFE082)
    fun pos(p: FxParticle, life: Float) = Offset(
        p.x * w + sin(life * TAU * 3 + p.phase) * 16.dp.toPx() * life,
        h * (1.02f - life * .85f),
    )
    val dp1 = 1.dp.toPx()
    for (p in ps) {
        val life = frac(p.y + t * p.speed * 2)
        val head = pos(p, life)
        val tail = pos(p, (life - .035f).coerceAtLeast(0f))
        val fade = (1f - life)
        val col = lerp(hot, c.accent, life)
        val r = (1.1f + p.size * 2.4f) * dp1 * (1f - life * .6f)
        // Glowing trail (a flat, faint round-capped stroke: no shader per ember per frame), then the hot head.
        drawLine(col.copy(alpha = .3f * fade), tail, head, strokeWidth = r * 1.2f, cap = StrokeCap.Round)
        drawCircle(col.copy(alpha = .22f * fade), r * 3.2f, head)
        drawCircle(col.copy(alpha = fade), r, head)
    }
}

private fun DrawScope.bubbleStreams(c: ArcColors, ps: List<FxParticle>, t: Float) {
    val (w, h) = size
    // Bubbles rise in a handful of streams, each wobbling on its own rhythm.
    val streams = 6
    val rim = lerp(c.accent, Color.White, .4f)
    val rimStroke = Stroke(1.dp.toPx())
    val dp1 = 1.dp.toPx()
    for ((i, p) in ps.withIndex()) {
        val stream = i % streams
        val sx = w * (.08f + .84f * frac(stream * .618f + .13f))
        val life = frac(p.y + t * p.speed * 1.5f)
        val y = h * (1.04f - life * 1.1f)
        val x = sx + sin(life * TAU * 2.5f + p.phase) * (6f + 10f * life) * dp1 + (p.x - .5f) * 18f * dp1
        val r = (1.6f + p.size * 4.4f) * dp1 * (.7f + .3f * life)
        val a = (.5f * sin(life * PI.toFloat())).coerceAtLeast(0f)
        drawCircle(rim.copy(alpha = a * .7f), r, Offset(x, y), style = rimStroke)
        drawCircle(Color.White.copy(alpha = a * .8f), r * .28f, Offset(x - r * .35f, y - r * .35f))
    }
}

private fun DrawScope.snow(c: ArcColors, ps: List<FxParticle>, t: Float) {
    val (w, h) = size
    val frost = lerp(c.accent, Color.White, .65f)
    val haloOuter = frost.copy(alpha = .1f)
    val haloInner = frost.copy(alpha = .18f)
    val arm = frost.copy(alpha = .75f)
    val far = Color.White.copy(alpha = .35f)
    val mid = Color.White.copy(alpha = .6f)
    val dp1 = 1.dp.toPx()
    val armWidth = 1.1f * dp1
    for (p in ps) {
        // Far flakes are tiny and slow, near ones large, soft and quicker: depth without blur cost.
        val speed = when (p.depth) { 0 -> .5f; 1 -> 1f; else -> 1.7f }
        val life = frac(p.y + t * p.speed * speed)
        val y = -16f + life * (h + 32f)
        val sway = when (p.depth) { 0 -> 8f; 1 -> 16f; else -> 26f }
        val x = p.x * w + sin(life * TAU * 2 + p.phase) * sway * dp1
        when (p.depth) {
            0 -> drawCircle(far, (.8f + p.size) * dp1, Offset(x, y))
            1 -> drawCircle(mid, (1.4f + p.size * 1.4f) * dp1, Offset(x, y))
            else -> {
                val r = (5f + p.size * 5f) * dp1
                val at = Offset(x, y)
                // Soft halo for the out-of-focus near flake (two flat discs, no gradient shader per flake), then a
                // crisp six-armed crystal.
                drawCircle(haloOuter, r * 1.6f, at)
                drawCircle(haloInner, r * .9f, at)
                rotate(t * 360f * p.speed + p.phase * 57f, at) {
                    for (k in 0 until 3) {
                        val ang = k * PI.toFloat() / 3f
                        val d = Offset(cos(ang) * r, sin(ang) * r)
                        drawLine(arm, at - d, at + d, armWidth, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

private fun DrawScope.windborne(c: ArcColors, ps: List<FxParticle>, t: Float) {
    val (w, h) = size
    val now = SystemClock.uptimeMillis()
    val held = if (TouchFx.fingerDown) 1f else exp(-TouchFx.fingerAge(now) * 1.5f)
    val f = Offset(TouchFx.fingerX, TouchFx.fingerY)
    val reach = 150.dp.toPx()
    val pale = lerp(c.accent, Color.White, .55f)
    val dp1 = 1.dp.toPx()
    for (p in ps) {
        // Ride a curving flow field left to right; each carrier crosses a whole number of times per loop.
        val life = frac(p.x + t * p.speed * 1.4f)
        var x = -40f + life * (w + 80f)
        var y = h * (.08f + p.y * .86f) +
            sin(x / w * TAU * 1.2f + t * TAU * 2 + p.phase) * 34f * dp1 +
            cos(x / w * TAU * .5f + p.phase) * 18f * dp1
        // Near the finger the air swirls: rotate the carrier around it.
        if (held > .02f) {
            val dx = x - f.x
            val dy = y - f.y
            val dist = hypot(dx, dy)
            val ang = held * 2.4f * exp(-(dist / reach) * (dist / reach))
            val s = sin(ang)
            val co = cos(ang)
            x = f.x + co * dx - s * dy
            y = f.y + s * dx + co * dy
        }
        val a = .55f * sin(life * PI.toFloat())
        if (p.size > .72f) {
            // A leaf: a small tumbling ellipse.
            val lw = (5f + p.size * 5f) * dp1
            rotate(t * 720f * p.speed + p.phase * 57f, Offset(x, y)) {
                drawOval(pale.copy(alpha = a * .8f), Offset(x - lw / 2f, y - lw / 5f), Size(lw, lw / 2.5f))
            }
        } else {
            drawCircle(Color.White.copy(alpha = a * .7f), (1f + p.size * 1.6f) * dp1, Offset(x, y))
        }
    }
}

/** Tap reactions drawn on the Canvas (the shaders add their own rings on Android 13+). */
internal fun DrawScope.tapReaction(element: Element, c: ArcColors) {
    val now = SystemClock.uptimeMillis()
    when (element) {
        Element.Fire -> TouchFx.forEachRecent(1.1f, now) { x, y, age ->
            // A small burst of sparks flying up and out, cooling as they go.
            val k = age / 1.1f
            val spark = lerp(Color(0xFFFFE082), c.accent, k).copy(alpha = 1f - k)
            val sparkR = (2.2f * (1f - k) + .6f).dp.toPx()
            for (i in 0 until 12) {
                val ang = -PI.toFloat() / 2f + (i - 5.5f) * .22f
                val dist = (20f + 70f * k).dp.toPx() * (.7f + (i % 3) * .15f)
                val px = x + cos(ang) * dist
                val py = y + sin(ang) * dist + (k * k * 30f).dp.toPx()
                drawCircle(spark, sparkR, Offset(px, py))
            }
        }
        Element.Ice -> TouchFx.forEachRecent(1.2f, now) { x, y, age ->
            // Frost sparkle: six glints flaring around the touch.
            val k = age / 1.2f
            val glint = lerp(c.accent, Color.White, .75f).copy(alpha = 1f - k)
            val glintWidth = 1.dp.toPx()
            for (i in 0 until 6) {
                val ang = i * TAU / 6f + .3f
                val d = (14f + 26f * k).dp.toPx()
                val cx = x + cos(ang) * d
                val cy = y + sin(ang) * d
                val r = (5f * (1f - k)).dp.toPx()
                drawLine(glint, Offset(cx - r, cy), Offset(cx + r, cy), glintWidth, StrokeCap.Round)
                drawLine(glint, Offset(cx, cy - r), Offset(cx, cy + r), glintWidth, StrokeCap.Round)
            }
        }
        Element.Water -> if (!ElementShaders.supportsShaders) TouchFx.forEachRecent(2f, now) { x, y, age ->
            // Pre-13 devices: plain expanding rings (the shader draws real ripples on 13+).
            val k = age / 2f
            val ring = lerp(c.accent, Color.White, .5f).copy(alpha = .45f * (1f - k))
            val ringStroke = Stroke(1.5.dp.toPx())
            for (i in 0 until 3) {
                val r = (12f + 110f * k + i * 14f).dp.toPx()
                drawCircle(ring, r, Offset(x, y), style = ringStroke)
            }
        }
        else -> Unit
    }
}
