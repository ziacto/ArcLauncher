package dev.arc.launcher.ui.privacy

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Space

/** Glyphs outside material-icons-core, on the same 24dp grid as ArcIcons. */
internal object PrivacyIcons {
    /** A shield with a check: verified, protected. */
    val Shield: ImageVector by lazy {
        materialIcon("Arc.ShieldCheck") {
            materialPath {
                moveTo(12f, 1f); lineTo(3f, 5f); verticalLineToRelative(6f)
                curveToRelative(0f, 5.55f, 3.84f, 10.74f, 9f, 12f)
                curveToRelative(5.16f, -1.26f, 9f, -6.45f, 9f, -12f)
                verticalLineTo(5f); lineTo(12f, 1f); close()
                moveTo(10f, 17f); lineToRelative(-4f, -4f); lineToRelative(1.41f, -1.41f)
                lineTo(10f, 14.17f); lineToRelative(6.59f, -6.59f); lineTo(18f, 9f); lineToRelative(-8f, 8f); close()
            }
        }
    }

    /** An eye: something was looked at. */
    val Eye: ImageVector by lazy {
        materialIcon("Arc.Eye") {
            materialPath {
                moveTo(12f, 4.5f)
                curveTo(7f, 4.5f, 2.73f, 7.61f, 1f, 12f)
                curveToRelative(1.73f, 4.39f, 6f, 7.5f, 11f, 7.5f)
                reflectiveCurveToRelative(9.27f, -3.11f, 11f, -7.5f)
                curveToRelative(-1.73f, -4.39f, -6f, -7.5f, -11f, -7.5f); close()
                moveTo(12f, 17f)
                curveToRelative(-2.76f, 0f, -5f, -2.24f, -5f, -5f)
                reflectiveCurveToRelative(2.24f, -5f, 5f, -5f)
                reflectiveCurveToRelative(5f, 2.24f, 5f, 5f)
                reflectiveCurveToRelative(-2.24f, 5f, -5f, 5f); close()
                moveTo(12f, 9f)
                curveToRelative(-1.66f, 0f, -3f, 1.34f, -3f, 3f)
                reflectiveCurveToRelative(1.34f, 3f, 3f, 3f)
                reflectiveCurveToRelative(3f, -1.34f, 3f, -3f)
                reflectiveCurveToRelative(-1.34f, -3f, -3f, -3f); close()
            }
        }
    }

    /** A photo frame: a screenshot. */
    val Image: ImageVector by lazy {
        materialIcon("Arc.Image") {
            materialPath {
                moveTo(21f, 19f); verticalLineTo(5f)
                curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f); horizontalLineTo(5f)
                curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f); verticalLineToRelative(14f)
                curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f); horizontalLineToRelative(14f)
                curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f); close()
                moveTo(8.5f, 13.5f); lineToRelative(2.5f, 3.01f); lineTo(14.5f, 12f); lineToRelative(4.5f, 6f); horizontalLineTo(5f)
                lineToRelative(3.5f, -4.5f); close()
            }
        }
    }
}

/** A tinted round badge with a glyph and a soft glow behind it. */
@Composable
internal fun GlowBadge(icon: ImageVector, tint: Color, size: Dp = 40.dp, glyph: Dp = 20.dp) {
    Box(
        Modifier
            .size(size)
            .drawBehind {
                drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = .30f), Color.Transparent), center, this.size.minDimension * .9f), radius = this.size.minDimension * .9f)
            }
            .background(tint.copy(alpha = .14f), CircleShape)
            .border(1.dp, tint.copy(alpha = .45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Image(rememberVectorPainter(icon), null, Modifier.size(glyph), colorFilter = ColorFilter.tint(tint))
    }
}

/** The dashboard's card: the shared glass surface with the standard inner padding. */
@Composable
internal fun PrivacyCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().glassSurface().padding(Space.l), content = content)
}

/** Body copy in the skin's font. */
@Composable
internal fun Body(text: String, modifier: Modifier = Modifier, color: Color = LocalArc.current.textDim, size: TextUnit = 13.sp, weight: FontWeight = FontWeight.Normal, maxLines: Int = Int.MAX_VALUE) {
    BasicText(
        text, modifier,
        style = TextStyle(fontFamily = LocalSkin.current?.font ?: Sans, color = color, fontSize = size, fontWeight = weight, lineHeight = size * 1.35f),
        maxLines = maxLines,
    )
}

/** Soft horizontal rule between rows inside a card. */
@Composable
internal fun Hairline(modifier: Modifier = Modifier) {
    val c = LocalArc.current
    Box(modifier.fillMaxWidth().padding(vertical = Space.xs).height(1.dp).background(c.textDim.copy(alpha = .14f)))
}

/** A thin rounded progress bar in the accent (used for the per-feature split). */
@Composable
internal fun MeterBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .background(c.textDim.copy(alpha = .14f), CircleShape)
            .drawBehind {
                val w = size.width * fraction.coerceIn(0f, 1f)
                if (w > 0f) drawRoundRect(
                    Brush.horizontalGradient(listOf(color.copy(alpha = .55f), color), startX = 0f, endX = w.coerceAtLeast(1f)),
                    size = size.copy(width = w.coerceAtLeast(size.height)),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f),
                    topLeft = Offset.Zero,
                )
            },
    )
}
