package dev.arc.launcher.ui.overlay

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.PalettePrefs
import dev.arc.launcher.data.themeFor
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.ui.theme.Duo
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.PaletteMode
import dev.arc.launcher.ui.theme.Palettes
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.rememberWallpaperColors
import dev.arc.launcher.ui.theme.resolveArcColors

/**
 * COLOUR in the style sheet's THEME tab: the mode (Dark / Light / AMOLED), curated two-tone palettes and
 * "Match wallpaper". Reads and writes [PalettePrefs] directly, so it needs no view model; ArcApp picks the change
 * up through rememberArcColors and cross-fades every screen.
 */
@Composable
fun PalettePicker(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { PalettePrefs.get(ctx) }
    val paletteIndex by prefs.palette.flow.collectAsState()
    val modeIndex by prefs.mode.flow.collectAsState()
    val matchWp by prefs.matchWallpaper.flow.collectAsState()
    val mode = PaletteMode.entries[modeIndex]
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    val select: () -> Unit = { Haptics.select(view, haptics) }

    Column(modifier.fillMaxWidth()) {
        SectionLabel("MODE")
        ModeSegments(mode) {
            if (it != mode) {
                select()
                prefs.mode.set(it.ordinal)
            }
        }
        SectionLabel("PALETTE")
        PaletteGrid(
            selected = if (matchWp) Int.MIN_VALUE else paletteIndex,
            mode = mode,
            dimmed = matchWp,
            themeDuo = remember(paletteIndex) {
                val t = themeFor(prefs.sp.getInt("accent", 0))
                Duo(t.accent, t.secondary)
            },
        ) { i ->
            select()
            prefs.matchWallpaper.set(false)
            prefs.palette.set(i)
        }
        Spacer(Modifier.height(14.dp))
        WallpaperRow(matchWp, mode) { on ->
            select()
            prefs.matchWallpaper.set(on)
        }
    }
}

// --- Mode -------------------------------------------------------------------------------------

@Composable
private fun ModeSegments(mode: PaletteMode, onPick: (PaletteMode) -> Unit) {
    val c = LocalArc.current
    val shape = RoundedCornerShape(16.dp)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(shape)
            .background(lerp(c.surface, c.text, .04f))
            .border(1.dp, c.text.copy(alpha = .10f), shape)
            .padding(4.dp),
    ) {
        val segW = maxWidth / PaletteMode.entries.size
        val x by animateDpAsState(segW * mode.ordinal, Motion.standard(), label = "modeThumb")
        // The sliding thumb: a soft accent wash with a slim accent rim.
        Box(
            Modifier
                .offset(x = x)
                .width(segW)
                .fillMaxSize()
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.verticalGradient(listOf(c.accent.copy(alpha = .26f), c.accent.copy(alpha = .14f))))
                .border(1.dp, c.accent.copy(alpha = .75f), RoundedCornerShape(12.dp)),
        )
        Row(Modifier.fillMaxSize().selectableGroup()) {
            for (m in PaletteMode.entries) {
                val on = m == mode
                val ink by animateColorAsState(if (on) c.text else c.textDim, label = "modeInk")
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(on, role = Role.RadioButton) { onPick(m) }
                        .semantics { contentDescription = "${m.label} mode" },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Canvas(Modifier.size(14.dp)) { modeGlyph(m, ink) }
                    Spacer(Modifier.width(8.dp))
                    BasicText(
                        m.label,
                        style = TextStyle(fontFamily = Sans, color = ink, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Moon for Dark, sun for Light, a ringed black pearl for AMOLED. */
private fun DrawScope.modeGlyph(m: PaletteMode, ink: Color) {
    val r = size.minDimension / 2
    val o = center
    when (m) {
        PaletteMode.Dark -> {
            val moon = Path().apply {
                addOval(androidx.compose.ui.geometry.Rect(o, r * .92f))
            }
            val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(o.x + r * .45f, o.y - r * .40f), r * .78f)) }
            drawPath(Path.combine(androidx.compose.ui.graphics.PathOperation.Difference, moon, bite), ink)
        }
        PaletteMode.Light -> {
            drawCircle(ink, r * .42f, o)
            for (k in 0 until 8) {
                val a = Math.toRadians(k * 45.0)
                val d = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                drawLine(ink, o + d * (r * .66f), o + d * (r * .98f), strokeWidth = r * .16f, cap = StrokeCap.Round)
            }
        }
        PaletteMode.Amoled -> {
            drawCircle(Color.Black, r * .9f, o)
            drawCircle(ink, r * .9f, o, style = Stroke(r * .18f))
            drawCircle(ink, r * .22f, Offset(o.x - r * .28f, o.y - r * .28f))
        }
    }
}

// --- Palettes ---------------------------------------------------------------------------------

private const val THEME = -1

@Composable
private fun PaletteGrid(selected: Int, mode: PaletteMode, dimmed: Boolean, themeDuo: Duo, onPick: (Int) -> Unit) {
    val items = listOf(THEME) + Palettes.indices
    BoxWithConstraints(Modifier.fillMaxWidth().alpha(if (dimmed) .45f else 1f)) {
        val cols = (maxWidth / 72.dp).toInt().coerceIn(4, 6)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (row in items.chunked(cols)) {
                Row(Modifier.fillMaxWidth()) {
                    for (i in row) {
                        val p = Palettes.getOrNull(i)
                        // Light tones are deep by design; the jewel lifts them a little towards the bright set so
                        // the tile still sparkles while previewing what pale glass will show.
                        val duo = when {
                            p == null -> themeDuo
                            mode == PaletteMode.Light -> Duo(lerp(p.light.accent, p.dark.accent, .35f), lerp(p.light.secondary, p.dark.secondary, .35f))
                            else -> p.dark
                        }
                        val name = p?.name ?: "THEME"
                        val spoken = p?.let { "${it.spoken} palette" } ?: "Theme colours"
                        Swatch(duo, name, spoken, i == selected, mode, Modifier.weight(1f)) { onPick(i) }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** A two-tone jewel: the palette's gradient disc set in a bezel of the mode's background, with a glassy sheen. */
@Composable
private fun Swatch(duo: Duo, name: String, spoken: String, on: Boolean, mode: PaletteMode, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalArc.current
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) Motion.PRESSED_SCALE else 1f, Motion.quick(), label = "swPress")
    val rim by animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "swRim")
    val bezel = when (mode) {
        PaletteMode.Dark -> Color(0xFF0B0E13)
        PaletteMode.Light -> Color(0xFFF2F4F7)
        PaletteMode.Amoled -> Color.Black
    }
    Column(
        modifier
            .heightIn(min = 48.dp)
            .selectable(on, interactionSource = press, indication = null, role = Role.RadioButton, onClick = onClick)
            .semantics {
                contentDescription = spoken
                stateDescription = if (on) "Selected" else "Not selected"
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(56.dp).scale(scale)) {
            val r = size.minDimension / 2
            // Selection rim: slim, in the palette's own accent, fading in.
            if (rim > 0f) drawCircle(
                Brush.sweepGradient(listOf(duo.accent, duo.secondary, duo.accent), center),
                r - 1.dp.toPx(), style = Stroke(1.75.dp.toPx()), alpha = rim,
            )
            val bezelR = r - 4.5.dp.toPx()
            drawCircle(bezel, bezelR)
            drawCircle(Color.White.copy(alpha = if (mode == PaletteMode.Light) .0f else .08f), bezelR, style = Stroke(1.dp.toPx()))
            if (mode == PaletteMode.Light) drawCircle(Color.Black.copy(alpha = .10f), bezelR, style = Stroke(1.dp.toPx()))
            // The gradient disc, accent top-left flowing into secondary bottom-right.
            val discR = bezelR - 4.dp.toPx()
            drawCircle(
                Brush.linearGradient(
                    listOf(duo.accent, lerp(duo.accent, duo.secondary, .5f), duo.secondary),
                    start = Offset(center.x - discR, center.y - discR), end = Offset(center.x + discR, center.y + discR),
                ),
                discR,
            )
            // Soft glow of the secondary inside the bezel, then a specular sheen at the top-left light source.
            drawCircle(
                Brush.radialGradient(listOf(Color.White.copy(alpha = .38f), Color.Transparent), Offset(center.x - discR * .45f, center.y - discR * .55f), discR * .9f),
                discR,
            )
            drawCircle(Color.Black.copy(alpha = .18f), discR, style = Stroke(.75.dp.toPx()))
            if (on) checkMark(discR)
        }
        BasicText(
            name,
            Modifier.padding(top = 4.dp).fillMaxWidth(),
            style = TextStyle(
                fontFamily = Sans, color = if (on) c.text else c.textDim, fontSize = 10.sp, letterSpacing = .6.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, textAlign = TextAlign.Center,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun DrawScope.checkMark(discR: Float) {
    val s = discR * .42f
    val path = Path().apply {
        moveTo(center.x - s * .95f, center.y + s * .02f)
        lineTo(center.x - s * .25f, center.y + s * .70f)
        lineTo(center.x + s * 1.0f, center.y - s * .62f)
    }
    drawCircle(Color.Black.copy(alpha = .28f), discR * .62f)
    drawPath(path, Color.White, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

// --- Wallpaper --------------------------------------------------------------------------------

@Composable
private fun WallpaperRow(on: Boolean, mode: PaletteMode, onToggle: (Boolean) -> Unit) {
    val c = LocalArc.current
    val supported = Build.VERSION.SDK_INT >= 31
    val raw = rememberWallpaperColors(on && supported)
    val preview = remember(raw, mode) { raw?.let { resolveArcColors(themeFor(0), null, mode, it) }?.let { Duo(it.accent, it.secondary) } }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(lerp(c.surface, c.text, .04f))
            .border(1.dp, if (on) c.accent.copy(alpha = .6f) else c.text.copy(alpha = .10f), shape)
            .toggleable(on, enabled = supported, role = Role.Switch, onValueChange = onToggle)
            .semantics {
                contentDescription = "Match wallpaper"
                stateDescription = when {
                    !supported -> "Unavailable, needs Android 12"
                    on -> "On"
                    else -> "Off"
                }
            }
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .alpha(if (supported) 1f else .5f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(28.dp)) {
            val r = size.minDimension / 2
            val d = preview
            if (d != null) {
                drawCircle(Brush.linearGradient(listOf(d.accent, d.secondary), Offset.Zero, Offset(size.width, size.height)), r)
            } else {
                // A little landscape: hills under a sun, standing for "wallpaper".
                drawCircle(c.textDim, r, style = Stroke(1.25.dp.toPx()))
                drawCircle(c.textDim, r * .2f, Offset(center.x + r * .32f, center.y - r * .30f))
                val hill = Path().apply {
                    moveTo(center.x - r * .72f, center.y + r * .45f)
                    lineTo(center.x - r * .18f, center.y - r * .12f)
                    lineTo(center.x + r * .18f, center.y + r * .22f)
                    lineTo(center.x + r * .36f, center.y + r * .05f)
                    lineTo(center.x + r * .72f, center.y + r * .45f)
                    close()
                }
                drawPath(hill, c.textDim)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            BasicText("Match wallpaper", style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium))
            BasicText(
                if (supported) "Accent and glow follow your wallpaper's colours" else "Needs Android 12 or newer",
                Modifier.padding(top = 2.dp),
                style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(on)
    }
}

/** A slim, premium switch: accent track with a soft glow when on, hairline track when off. */
@Composable
private fun Switch(on: Boolean) {
    val c = LocalArc.current
    val t by animateFloatAsState(if (on) 1f else 0f, Motion.standard(), label = "switch")
    Canvas(Modifier.size(46.dp, 28.dp)) {
        val h = size.height
        val trackR = h / 2
        val track = lerp(c.text.copy(alpha = .14f), c.accent.copy(alpha = .85f), t)
        drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackR))
        if (t < 1f) drawRoundRect(
            c.text.copy(alpha = .22f * (1 - t)), cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackR),
            style = Stroke(1.dp.toPx()),
        )
        val knobR = h / 2 - 3.dp.toPx()
        val x = trackR + (size.width - 2 * trackR) * t
        drawCircle(Color.Black.copy(alpha = .25f), knobR + 1.dp.toPx(), Offset(x, h / 2 + 1.dp.toPx()))
        drawCircle(lerp(c.textDim, Color.White, t), knobR, Offset(x, h / 2))
    }
}

