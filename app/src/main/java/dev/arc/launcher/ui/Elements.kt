package dev.arc.launcher.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import dev.arc.launcher.ui.fx.ElementShaderLayer
import dev.arc.launcher.ui.fx.elementParticles
import dev.arc.launcher.ui.fx.fxParticles
import dev.arc.launcher.ui.fx.rememberElementShader
import dev.arc.launcher.ui.fx.tapReaction
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Element
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.phase
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val TAU = (2 * PI).toFloat()

/** Seeded particle. Motion uses whole cycles per loop ([speed]) so the animation repeats seamlessly. */
private class Particle(rnd: Random) {
    val x = rnd.nextFloat()
    val y = rnd.nextFloat()
    val speed = 1 + rnd.nextInt(3)
    val size = rnd.nextFloat()
    val phase = rnd.nextFloat() * TAU
}

private fun frac(v: Float) = v - kotlin.math.floor(v)

/** Animated element effects (water, air, fire, ice) layered over the backdrop. Drawn in one pass, no recomposition. */
@Composable
fun ElementalLayer(c: ArcColors, ambient: Boolean) {
    if (c.element == Element.None) return
    if (c.element == Element.Occasion) return OccasionLayer(c, ambient)
    val particles = remember(c.element) {
        val rnd = Random(c.element.ordinal * 7919)
        List(
            when (c.element) {
                Element.Air -> 18
                Element.Matrix -> 0
                else -> 42
            }
        ) { Particle(rnd) }
    }
    val measurer = rememberTextMeasurer()
    val glyphs = remember(measurer, c.element) {
        if (c.element != Element.Matrix) emptyList()
        else {
            val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            MatrixGlyphs.map { measurer.measure(it.toString(), style) }
        }
    }
    val time = LocalAmbientTime.current
    // Android 13+: a GPU shader backdrop (flames, caustics, frost, clouds) with particles on top.
    val shader = rememberElementShader(c.element)
    if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ElementShaderLayer(shader as RuntimeShader, c.element, c, time, ambient)
        val fx = remember(c.element) { fxParticles(c.element) }
        // Own layer: scrolling the arc re-records its parent, which must not re-run the particles.
        Spacer(
            Modifier.fillMaxSize().graphicsLayer().drawBehind {
                val t = if (ambient) time.phase(24f) else 0.3f
                elementParticles(c.element, c, fx, t)
            }
        )
        return
    }
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            val t = if (ambient) time.phase(24f) else 0.3f
            when (c.element) {
                Element.Water -> water(c, particles, t)
                Element.Air -> air(c, particles, t)
                Element.Fire -> fire(c, particles, t)
                Element.Ice -> ice(c, particles, t)
                Element.Matrix -> matrix(c, glyphs, t)
                Element.None, Element.Occasion -> Unit
            }
            tapReaction(c.element, c)
        }
    )
}

private fun DrawScope.water(c: ArcColors, ps: List<Particle>, t: Float) {
    val (w, h) = size
    // Two rolling waves along the bottom.
    for (layer in 0..1) {
        val path = Path()
        val base = h * (.86f + layer * .05f)
        val amp = (10 + layer * 6).dp.toPx()
        path.moveTo(0f, h)
        var x = 0f
        while (x <= w + 8f) {
            val y = base + amp * sin(x / w * TAU * (1.5f + layer) + t * TAU * (2 + layer) * (if (layer == 0) 1 else -1))
            path.lineTo(x, y)
            x += 8f
        }
        path.lineTo(w, h)
        path.close()
        drawPath(path, Brush.verticalGradient(listOf(c.accent.copy(alpha = .16f - layer * .05f), Color.Transparent), startY = base - amp, endY = h))
    }
    // Rising bubbles that wobble side to side.
    for (p in ps) {
        val life = frac(p.y + t * p.speed)
        val y = h * (1.05f - life * 1.1f)
        val x = p.x * w + sin(life * TAU * 2 + p.phase) * 10.dp.toPx()
        val r = (2f + p.size * 5f).dp.toPx()
        val a = (.45f * sin(life * PI.toFloat())).coerceAtLeast(0f)
        drawCircle(c.accent.copy(alpha = a * .6f), r, Offset(x, y), style = Stroke(1.dp.toPx()))
        drawCircle(Color.White.copy(alpha = a * .7f), r * .25f, Offset(x - r * .35f, y - r * .35f))
    }
}

private fun DrawScope.air(c: ArcColors, ps: List<Particle>, t: Float) {
    val (w, h) = size
    // Wind streaks: curved strokes gusting left to right.
    for (p in ps) {
        val life = frac(p.x + t * p.speed * 2)
        val len = (70f + p.size * 120f).dp.toPx()
        val x0 = -len + life * (w + 2 * len)
        val y0 = h * (.1f + p.y * .85f)
        val bend = (8f + p.size * 14f).dp.toPx()
        val path = Path().apply {
            moveTo(x0, y0)
            quadraticTo(x0 + len / 2f, y0 - bend * sin(p.phase + t * TAU * 3), x0 + len, y0 + bend * .3f)
        }
        val a = .32f * sin(life * PI.toFloat())
        drawPath(
            path,
            Brush.horizontalGradient(listOf(Color.Transparent, lerp(c.accent, Color.White, .5f).copy(alpha = a), Color.Transparent), x0, x0 + len),
            style = Stroke((1f + p.size).dp.toPx(), cap = StrokeCap.Round),
        )
        // A drifting mote riding each gust.
        drawCircle(Color.White.copy(alpha = a * .8f), 1.5.dp.toPx(), Offset(x0 + len * .8f, y0 + bend * .1f))
    }
}

private fun DrawScope.fire(c: ArcColors, ps: List<Particle>, t: Float) {
    val (w, h) = size
    // Flickering heat glow from the bottom edge.
    val flicker = .8f + .2f * sin(t * TAU * 37) * sin(t * TAU * 23)
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, c.accent.copy(alpha = .28f * flicker), Color(0xFFFFC107).copy(alpha = .18f * flicker)), startY = h * .55f, endY = h))
    // Embers rising and cooling from yellow to the accent, then fading.
    val hot = Color(0xFFFFE082)
    for (p in ps) {
        val life = frac(p.y + t * p.speed * 2)
        val y = h * (1.02f - life * .9f)
        val x = p.x * w + sin(life * TAU * 3 + p.phase) * 14.dp.toPx() * life
        val r = (1.2f + p.size * 2.6f).dp.toPx() * (1f - life * .6f)
        val a = (1f - life) * (.6f + .4f * sin(t * TAU * 60 * p.speed + p.phase))
        val col = lerp(hot, c.accent, life)
        drawCircle(col.copy(alpha = a * .25f), r * 3f, Offset(x, y))
        drawCircle(col.copy(alpha = a), r, Offset(x, y))
    }
}

private fun DrawScope.ice(c: ArcColors, ps: List<Particle>, t: Float) {
    val (w, h) = size
    // Frosted corners.
    val frost = lerp(c.accent, Color.White, .6f)
    for (corner in listOf(Offset.Zero, Offset(w, 0f), Offset(0f, h), Offset(w, h))) {
        drawCircle(Brush.radialGradient(listOf(frost.copy(alpha = .16f), Color.Transparent), corner, w * .45f), w * .45f, corner)
    }
    // Falling snow: large flakes spin, small ones are dots.
    for (p in ps) {
        val life = frac(p.y + t * p.speed)
        val y = -10f + life * (h + 20f)
        val x = p.x * w + sin(life * TAU * 2 + p.phase) * 18.dp.toPx()
        val a = .35f + .45f * p.size
        if (p.size > .65f) {
            val r = (4f + p.size * 4f).dp.toPx()
            rotate(t * 360f * p.speed + p.phase * 57f, Offset(x, y)) {
                for (k in 0 until 3) {
                    val ang = k * PI.toFloat() / 3f
                    val d = Offset(cos(ang) * r, sin(ang) * r)
                    drawLine(frost.copy(alpha = a), Offset(x, y) - d, Offset(x, y) + d, 1.dp.toPx(), StrokeCap.Round)
                }
            }
        } else {
            drawCircle(Color.White.copy(alpha = a * .8f), (1f + p.size * 2f).dp.toPx(), Offset(x, y))
        }
    }
}

private val MatrixGlyphs = "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓ0123456789".toList()

private fun hash(a: Int, b: Int, c: Int): Int {
    var h = a * 73856093 xor b * 19349663 xor c * 83492791
    h = h xor (h ushr 13)
    h *= 0x5bd1e995
    return (h xor (h ushr 15)) and 0x7fffffff
}

/** Digital rain: each column's head falls a whole number of screens per loop, trailing fading glyphs. */
private fun DrawScope.matrix(c: ArcColors, glyphs: List<TextLayoutResult>, t: Float) {
    if (glyphs.isEmpty()) return
    val (w, h) = size
    val colW = 18.dp.toPx()
    val rowH = 16.dp.toPx()
    val rows = (h / rowH).toInt() + 1
    val trail = 14
    val head = lerp(c.accent, Color.White, .75f)
    val columns = (w / colW).toInt() + 1
    for (col in 0 until columns) {
        val seed = hash(col, 7, 11)
        val speed = 1 + seed % 3
        val offset = (seed % 1000) / 1000f
        // Head row travels over rows + trail so the tail fully clears before wrapping.
        val headRow = (frac(offset + t * speed) * (rows + trail)).toInt()
        val tick = (t * 240 * speed).toInt()
        val x = col * colW + (colW - glyphs[0].size.width) / 2f
        for (k in 0..trail) {
            val row = headRow - k
            if (row !in 0 until rows) continue
            // Glyphs mostly stay put but occasionally flicker to a new character.
            val g = glyphs[hash(col, row, tick / (6 + (row + col) % 9)) % glyphs.size]
            val y = row * rowH
            if (k == 0) {
                drawText(g, head, Offset(x, y), alpha = .85f)
            } else {
                drawText(g, c.accent, Offset(x, y), alpha = .35f * (1f - k / (trail + 1f)))
            }
        }
    }
}
