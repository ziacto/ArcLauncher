package dev.arc.launcher.ui

import dev.arc.launcher.ui.theme.Motion
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import dev.arc.launcher.ui.theme.Sans
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.SkinKind
import dev.arc.launcher.ui.theme.currentSkin
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalReduceMotion
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.LocalIconLoader
import dev.arc.launcher.ui.theme.LocalBadges
import dev.arc.launcher.ui.theme.LocalIconStyle
import dev.arc.launcher.ui.theme.LocalShimmer
import dev.arc.launcher.ui.theme.Mono

/** Soft halo in the theme background colour: invisible on calm themes, keeps text crisp over Matrix/Fire/Water effects. */
@Composable
fun textHalo() = Shadow(color = LocalArc.current.bg.copy(alpha = .95f), offset = Offset.Zero, blurRadius = 8f)

val HudShape = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp)

/** Caps full-screen panels at a readable 560dp, centred, so they don't stretch across tablets or landscape. */
fun Modifier.readableWidth(): Modifier =
    wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 560.dp).fillMaxWidth()

/** Text in the HUD voice; inside an overlay [SkinScope] it takes the skin's typeface and tracking. */
@Composable
fun HudText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalArc.current.text,
    size: TextUnit = 12.sp,
    weight: FontWeight = FontWeight.Medium,
    spacing: TextUnit = 1.2.sp,
    maxLines: Int = 1,
    align: androidx.compose.ui.text.style.TextAlign = androidx.compose.ui.text.style.TextAlign.Unspecified,
) {
    val skin = LocalSkin.current
    BasicText(
        text,
        modifier,
        style = TextStyle(
            color = color,
            fontSize = size,
            fontFamily = skin?.font ?: Mono,
            fontWeight = weight,
            letterSpacing = if (skin == null) spacing else (spacing.value * skin.tracking / 1.5f).sp,
            shadow = if (skin == null || skin.kind == SkinKind.HUD || skin.kind == SkinKind.TERMINAL) textHalo() else null,
            textAlign = align,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    if (skin != null) {
        val minimal = skin.kind == SkinKind.MINIMAL
        HudText(
            skin.section(text),
            modifier.padding(top = 28.dp, bottom = 10.dp),
            color = if (skin.kind == SkinKind.TERMINAL || skin.kind == SkinKind.EMBER) c.accent else c.textDim,
            size = if (minimal) 13.sp else 11.sp,
            weight = if (skin.kind == SkinKind.RETRO) FontWeight.Bold else FontWeight.Medium,
            spacing = if (minimal || skin.kind == SkinKind.DRIFT) 0.sp else 1.6.sp,
        )
        return
    }
    Row(modifier.padding(top = 28.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        HudText("//", color = c.accent, size = 11.sp)
        Spacer(Modifier.width(8.dp))
        HudText(text, color = c.textDim, size = 11.sp, spacing = 1.6.sp)
    }
}

/**
 * Overlay title in the skin's own voice: "// SETTINGS", "> settings_" typed out, a glowing EMBER caps
 * title, light "Settings" for Frost/Depth/Minimal, lowercase for Drift, bold pixel caps for Retro.
 * With [onClick] a 48dp back arrow sits before the title.
 */
@Composable
fun SkinTitle(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val c = LocalArc.current
    val skin = currentSkin()
    val reduceMotion = LocalReduceMotion.current
    val full = skin.title(text)
    val types = skin.kind == SkinKind.TERMINAL && !reduceMotion
    val typed = remember(full, types) { Animatable(if (types) 0f else 1f) }
    LaunchedEffect(full, types) {
        if (types) typed.animateTo(1f, tween(18 * full.length, easing = LinearEasing))
    }
    val shown = if (typed.value >= 1f) full else full.take((full.length * typed.value).toInt()) + "▌"
    val (size, weight, color) = when (skin.kind) {
        SkinKind.HUD, SkinKind.TERMINAL -> Triple(14.sp, FontWeight.Medium, c.accent)
        SkinKind.EMBER -> Triple(16.sp, FontWeight.Bold, c.text)
        SkinKind.RETRO -> Triple(16.sp, FontWeight.Black, c.text)
        SkinKind.MINIMAL -> Triple(26.sp, FontWeight.Light, c.text)
        else -> Triple(22.sp, FontWeight.Light, c.text)
    }
    Row(
        // The arrow's 48dp box overhangs the gutter so the glyph itself lines up with the content edge.
        modifier.then(if (onClick != null) Modifier.offset(x = -Space.m) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onClick != null) {
            Box(
                Modifier
                    .size(Space.titleRow)
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    rememberVectorPainter(Icons.AutoMirrored.Outlined.ArrowBack), null,
                    Modifier.size(22.dp), colorFilter = ColorFilter.tint(color),
                )
            }
        }
        BasicText(
            shown,
            Modifier.padding(vertical = 6.dp),
            style = TextStyle(
                color = color,
                fontSize = size,
                fontWeight = weight,
                fontFamily = skin.font,
                letterSpacing = (skin.tracking + if (skin.kind == SkinKind.EMBER) 1.5f else 0f).sp,
                // Ember titles glow like a coal; the others stay crisp.
                shadow = if (skin.kind == SkinKind.EMBER) Shadow(c.accent.copy(alpha = .8f), Offset.Zero, 18f) else null,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Shared press feedback for chips, pills and buttons: the element settles to [Motion.PRESSED_SCALE] and a
 * faint [tint] wash (12%) covers it in [shape] while [source] reports a press, both on [Motion.quick].
 * Put it before the border/background so the wash lands on top of them.
 */
@Composable
fun Modifier.hudPress(
    source: MutableInteractionSource,
    shape: Shape = LocalSkin.current?.chipShape ?: HudShape,
    tint: Color = LocalArc.current.accent,
): Modifier {
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 1f else 0f, Motion.quick(), label = "hudPress")
    return this
        .graphicsLayer {
            val s = 1f - (1f - Motion.PRESSED_SCALE) * press
            scaleX = s
            scaleY = s
        }
        .drawWithContent {
            drawContent()
            if (press > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), tint, alpha = .12f * press)
        }
}

/**
 * HUD button. With [selected] set it acts as an option chip: selected is a slim accent rim, accent text and a faint
 * accent wash (text falls back to the skin's ink where the accent is too pale to read on the panel), unselected is
 * a quiet neutral chip. [primary] is the one strong, solid-accent action of a screen. An optional [icon] (16dp, in
 * the chip's ink) sits before the label. Always at least 48dp tall.
 */
@Composable
fun HudChip(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalArc.current.accent,
    selected: Boolean? = null,
    icon: ImageVector? = null,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val shape = skin?.chipShape ?: HudShape
    val onAccent = skin?.onAccent ?: c.bg
    val panel = skin?.panel ?: c.bg
    val selectedInk = remember(c.accent, panel, c.text) {
        if (dev.arc.launcher.ui.theme.contrast(c.accent, panel) >= 3f) c.accent else (skin?.ink ?: c.text)
    }
    val thin = skin?.borderWidth ?: 1.dp
    val (fill, border, ink) = when {
        primary -> Triple(c.accent, c.accent, onAccent)
        selected == true -> Triple(c.accent.copy(alpha = .14f), c.accent, selectedInk)
        selected == false -> Triple(c.text.copy(alpha = .04f), c.textDim.copy(alpha = .45f), c.text)
        else -> Triple(color.copy(alpha = .08f), color.copy(alpha = .7f), color)
    }
    val borderWidth = if (selected == true) thin + .5.dp else thin
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    // Pressed chips settle slightly inward, so taps feel physical.
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .hudPress(source, shape, if (primary) onAccent else color)
            .border(borderWidth, border, shape)
            .background(fill, shape)
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                Haptics.select(view, haptics)
                onClick()
            }
            .then(if (selected != null) Modifier.semantics { this.selected = selected } else Modifier)
            .heightIn(min = Space.titleRow)
            .padding(horizontal = 14.dp, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Image(rememberVectorPainter(icon), null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(ink))
            Spacer(Modifier.width(Space.s))
        }
        HudText(
            text,
            color = ink,
            size = 12.sp,
            weight = if (selected == true) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    val c = LocalArc.current
    val view = LocalView.current
    val haptics = LocalHapticsEnabled.current
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, role = Role.Switch) { on ->
                Haptics.select(view, haptics)
                onToggle(on)
            }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.gap),
    ) {
        Column(Modifier.weight(1f)) {
            // Long titles wrap (two lines) instead of being cut; the text column takes the room left of the switch.
            HudText(title.uppercase(), size = 13.sp, maxLines = 2)
            BasicText(subtitle, style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp), modifier = Modifier.padding(top = 3.dp))
        }
        SkinSwitch(checked)
    }
}

/** The on/off indicator in the skin's idiom: a bracketed HUD switch, a checkbox, pixel squares or a drawn switch. */
@Composable
private fun SkinSwitch(checked: Boolean) {
    val c = LocalArc.current
    val skin = LocalSkin.current
    val color = if (checked) c.accent else c.textDim
    when (skin?.kind) {
        // "[ ■  ]" / "[  □ ]": a 44×24 track drawn as brackets, the knob a square that slides to the lit side.
        null, SkinKind.HUD -> Canvas(Modifier.size(width = 44.dp, height = 24.dp)) {
            val s = 1.5.dp.toPx()
            val arm = 5.dp.toPx()
            val h = size.height
            val w = size.width
            fun bracket(x: Float, dir: Float) {
                drawLine(color, Offset(x, 0f), Offset(x, h), s)
                drawLine(color, Offset(x, s / 2f), Offset(x + arm * dir, s / 2f), s)
                drawLine(color, Offset(x, h - s / 2f), Offset(x + arm * dir, h - s / 2f), s)
            }
            bracket(s / 2f, 1f)
            bracket(w - s / 2f, -1f)
            val knob = 12.dp.toPx()
            val x = if (checked) w - arm - s - knob - 2.dp.toPx() else arm + s + 2.dp.toPx()
            val tl = Offset(x, (h - knob) / 2f)
            if (checked) drawRect(c.accent, tl, Size(knob, knob))
            else drawRect(c.textDim, tl, Size(knob, knob), style = Stroke(s))
        }
        SkinKind.TERMINAL -> HudText(if (checked) "[x]" else "[ ]", color = color, weight = FontWeight.Bold)
        SkinKind.RETRO -> HudText(if (checked) "■ ON" else "□ OFF", color = c.text, weight = FontWeight.Bold)
        else -> Canvas(Modifier.size(width = 44.dp, height = 24.dp)) {
            val r = size.height / 2f
            drawRoundRect(
                if (checked) c.accent else c.textDim.copy(alpha = .35f),
                cornerRadius = CornerRadius(r, r),
            )
            val knob = if (checked) size.width - r else r
            drawCircle(if (checked) skin.onAccent else c.text, r - 3.dp.toPx(), Offset(knob, r))
        }
    }
}

object IconStyle {
    const val ORIGINAL = 0
    const val NEON = 1
    const val HOLOGRAM = 2
    const val MONO = 3
    const val WIREFRAME = 4
    const val GLASS_ORB = 5

    val names = listOf("ORIGINAL", "NEON", "HOLOGRAM", "MONO", "WIREFRAME", "GLASS ORB")

    /** Styles that draw their own treatment (everything but ORIGINAL). */
    internal val styledSet = setOf(NEON, HOLOGRAM, MONO, WIREFRAME, GLASS_ORB)

    /** Styles that draw the themed monochrome layer when the app provides one. */
    fun wantsMono(style: Int) = style == NEON || style == MONO || style == WIREFRAME
}

/** App icon in the selected [IconStyle], with an optional press glow and notification badge. */
@Composable
fun AppIconImage(app: AppInfo, size: Dp, modifier: Modifier = Modifier, glow: Float = 0f) {
    val c = LocalArc.current
    val style = LocalIconStyle.current
    val glass = LocalGlass.current
    val loader = LocalIconLoader.current
    val shimmer = LocalShimmer.current
    val badge = LocalBadges.current[NotificationHub.badgeKey(app.component.packageName, app.user)] ?: 0
    val mono = IconStyle.wantsMono(style)
    val px = with(LocalDensity.current) { size.roundToPx() }
    val iconState = produceState(loader.cachedIcon(app, mono, px), app.key, mono, px) {
        value = loader.loadIcon(app, mono, px)
    }
    val filters = remember(c.accent) { IconFilters(c.accent) }
    val badgeText = if (badge > 0) {
        val measurer = rememberTextMeasurer()
        remember(badge, measurer) {
            measurer.measure(
                if (badge > 9) "9+" else badge.toString(),
                TextStyle(fontSize = 9.sp, fontFamily = Mono, fontWeight = FontWeight.Bold),
            )
        }
    } else null
    val workText = if (app.isWork) {
        val measurer = rememberTextMeasurer()
        remember(measurer) { measurer.measure("W", TextStyle(fontSize = 9.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)) }
    } else null
    // Only the hologram clips to a circle; its path is allocated once per size and refilled in the cache block.
    val circle = remember(px, style) { if (style == IconStyle.HOLOGRAM) Path() else null }

    Spacer(
        modifier.size(size).drawWithCache {
            val r = this.size.minDimension / 2f
            circle?.apply { rewind(); addOval(Rect(Offset(this@drawWithCache.size.width / 2f, this@drawWithCache.size.height / 2f), r)) }
            val scanGap = 3.dp.toPx()
            val tickLen = 4.dp.toPx()
            val tickDirs = if (style == IconStyle.WIREFRAME) List(4) { k ->
                val a = Math.toRadians(45.0 + 90.0 * k)
                Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
            } else emptyList()
            // Glass orbs (brushes) built once per size, not per draw.
            val orbStrong = if (style == IconStyle.GLASS_ORB) GlassOrb(Offset(this.size.width / 2f, this.size.height / 2f), r, c, 1.2f, this.density) else null
            val orbSoft = if (glass && style !in IconStyle.styledSet) GlassOrb(Offset(this.size.width / 2f, this.size.height / 2f), r, c, .9f, this.density) else null
            onDrawBehind {
                // The bitmap state is read here, in the draw phase, so a late-loaded icon only redraws.
                val ic = iconState.value
                when (style) {
                    IconStyle.NEON -> {
                        drawCircle(Color.Black, r)
                        drawCircle(c.accent.copy(alpha = .08f), r)
                        ic?.let { drawImage(it.bitmap, colorFilter = if (it.monochrome) filters.tint else filters.duotone, filterQuality = FilterQuality.Medium) }
                        ring(c.accent.copy(alpha = .75f), r)
                    }
                    IconStyle.HOLOGRAM -> {
                        drawCircle(Color.Black.copy(alpha = .35f), r)
                        ic?.let { drawImage(it.bitmap, alpha = .7f, filterQuality = FilterQuality.Medium) }
                        clipPath(circle!!) {
                            var y = 0f
                            while (y < this.size.height) {
                                drawLine(c.accent.copy(alpha = .14f), Offset(0f, y), Offset(this.size.width, y), 1f)
                                y += scanGap
                            }
                            // Shimmer band sweeping down; position read only here, in the draw phase.
                            val band = r * .5f
                            val by = -band + shimmer.value * (2 * r + 2 * band)
                            drawRect(
                                Brush.verticalGradient(listOf(Color.Transparent, c.accent.copy(alpha = .35f), Color.Transparent), by - band, by + band),
                            )
                        }
                        ring(c.accent.copy(alpha = .85f), r)
                    }
                    IconStyle.MONO -> {
                        drawCircle(Color.Black.copy(alpha = .45f), r)
                        drawCircle(Color.White.copy(alpha = .06f), r)
                        ic?.let { drawImage(it.bitmap, colorFilter = if (it.monochrome) filters.white else filters.luminanceWhite, filterQuality = FilterQuality.Medium) }
                        ring(Color.White.copy(alpha = .45f), r)
                    }
                    IconStyle.WIREFRAME -> {
                        drawCircle(Color.Black.copy(alpha = .55f), r)
                        ic?.let {
                            drawImage(it.bitmap, alpha = if (it.monochrome) .6f else .75f, colorFilter = if (it.monochrome) filters.tint else filters.threshold, filterQuality = FilterQuality.Medium)
                        }
                        ring(c.accent, r, 1.dp.toPx())
                        // Corner ticks at 45° just outside the ring.
                        for (dir in tickDirs) drawLine(c.accent, center + dir * (r - tickLen), center + dir * r, 1.5.dp.toPx())
                    }
                    IconStyle.GLASS_ORB -> {
                        drawCircle(Color.Black.copy(alpha = .3f), r)
                        ic?.let {
                            val inset = (r * .24f).toInt()
                            val side = (2 * r).toInt() - 2 * inset
                            drawImage(
                                it.bitmap,
                                dstOffset = IntOffset(inset, inset),
                                dstSize = IntSize(side, side),
                                filterQuality = FilterQuality.Medium,
                            )
                        }
                        drawGlassOrb(orbStrong!!, fill = true)
                    }
                    else -> {
                        ic?.let { drawImage(it.bitmap, filterQuality = FilterQuality.Medium) }
                        if (orbSoft != null) drawGlassOrb(orbSoft, fill = ic == null)
                        else if (ic == null) ring(c.accent.copy(alpha = .3f), r)
                    }
                }
                if (glow > 0f) {
                    // Focus/press ring uses the theme's secondary colour (equal to accent except for occasions).
                    drawCircle(c.secondary.copy(alpha = .25f * glow), r + 5.dp.toPx() * glow)
                    drawCircle(c.secondary.copy(alpha = glow), r + 3.dp.toPx() * glow, style = Stroke(2.dp.toPx()))
                }
                if (badgeText != null) {
                    val br = maxOf(7.dp.toPx(), badgeText.size.width / 2f + 3.dp.toPx())
                    val bc = Offset(this.size.width - br * .8f, br * .8f)
                    drawCircle(c.accent.copy(alpha = .35f), br + 3.dp.toPx(), bc)
                    drawCircle(c.accent, br, bc)
                    drawText(badgeText, c.bg, bc - Offset(badgeText.size.width / 2f, badgeText.size.height / 2f))
                }
                if (workText != null) {
                    // Work-profile marker, bottom-left, so the personal and work copies can be told apart.
                    val side = 12.dp.toPx()
                    val tl = Offset(0f, this.size.height - side)
                    drawRoundRect(c.text, tl, Size(side, side), CornerRadius(3.dp.toPx()))
                    drawText(workText, c.bg, tl + Offset((side - workText.size.width) / 2f, (side - workText.size.height) / 2f))
                }
            }
        }
    )
}

private fun DrawScope.ring(color: Color, r: Float, width: Float = 1.5.dp.toPx()) =
    drawCircle(color, r - width / 2f, style = Stroke(width))

/** Colour filters per accent, built once per accent change rather than per frame. */
private class IconFilters(accent: Color) {
    val tint = ColorFilter.tint(accent)
    val white = ColorFilter.tint(Color.White)
    val duotone = luminanceTo(accent, 1.35f)
    val luminanceWhite = luminanceTo(Color.White, 1.1f)
    /** High-contrast luminance in the accent: mid-tones pushed to edges for a line-art look. */
    val threshold = ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                .299f * 3 * accent.red, .587f * 3 * accent.red, .114f * 3 * accent.red, 0f, -255f * accent.red,
                .299f * 3 * accent.green, .587f * 3 * accent.green, .114f * 3 * accent.green, 0f, -255f * accent.green,
                .299f * 3 * accent.blue, .587f * 3 * accent.blue, .114f * 3 * accent.blue, 0f, -255f * accent.blue,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    )

    private fun luminanceTo(target: Color, k: Float): ColorFilter {
        val (r, g, b) = Triple(target.red * k, target.green * k, target.blue * k)
        return ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    .299f * r, .587f * r, .114f * r, 0f, 0f,
                    .299f * g, .587f * g, .114f * g, 0f, 0f,
                    .299f * b, .587f * b, .114f * b, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )
    }
}
