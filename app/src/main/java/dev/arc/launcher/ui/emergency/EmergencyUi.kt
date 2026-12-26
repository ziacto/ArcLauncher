package dev.arc.launcher.ui.emergency

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import dev.arc.launcher.ui.theme.Shapes
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** High-contrast palette: pure black (OLED pixels off), white text, saturated red/amber that pass WCAG AA with their ink. */
internal object Em {
    val Bg = Color.Black
    val Ink = Color.White
    val Dim = Color(0xFFBDBDBD)
    val Red = Color(0xFFD50000) // white on this: 5.9:1
    val Amber = Color(0xFFFFD600) // black on this: 15:1
    val Panel = Color(0xFF1C1C1C)
    val Line = Color(0xFF5A5A5A)
    val Green = Color(0xFF00E676)
    val Font = FontFamily.Default // the system font has Arabic glyphs and follows the user's font settings
}

internal fun emStyle(size: TextUnit, color: Color = Em.Ink, weight: FontWeight = FontWeight.Normal) =
    TextStyle(
        fontFamily = Em.Font, fontSize = size, color = color, fontWeight = weight, lineHeight = size * 1.3f,
        // Full line boxes, top and bottom: Morse dots and dashes, Arabic marks and large font scales are never clipped.
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

/**
 * A large, plain button: one obvious target (≥ 64 dp tall), an optional [icon] in the title's ink, title plus
 * an optional subtitle that TalkBack reads as one item. No ripple-heavy effects or animation.
 */
@Composable
internal fun BigButton(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    bg: Color = Em.Panel,
    ink: Color = Em.Ink,
    minHeight: Dp = 72.dp,
    titleSize: TextUnit = 22.sp,
    outlined: Boolean = bg == Em.Panel,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .heightIn(min = minHeight)
            .clip(Shapes.s)
            .background(bg)
            .then(if (outlined) Modifier.border(2.dp, Em.Line, Shapes.s) else Modifier)
            .semantics(mergeDescendants = true) {}
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Image(rememberVectorPainter(icon), null, Modifier.size(titleSize.value.dp * 1.1f), colorFilter = ColorFilter.tint(ink))
                Spacer(Modifier.width(10.dp))
            }
            BasicText(title, style = emStyle(titleSize, ink, FontWeight.Bold))
        }
        subtitle?.let { BasicText(it, Modifier.padding(top = 2.dp), style = emStyle(15.sp, ink.copy(alpha = .85f))) }
    }
}

@Composable
internal fun ButtonRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top, content = content)

@Composable
internal fun SectionTitle(text: String) =
    BasicText(text, Modifier.padding(top = 18.dp, bottom = 6.dp).semantics { heading() }, style = emStyle(16.sp, Em.Dim, FontWeight.Bold))

@Composable
internal fun Disclaimer(numbers: String, arabic: Boolean = false) = BasicText(
    // "999 أو 112": an Arabic word between the numbers keeps their reading order unambiguous right to left.
    if (arabic) "لا يغني عن خدمات الطوارئ — اتصل بالرقم ${numbers.replace(" / ", " أو ")}"
    else "Not a substitute for emergency services — call $numbers.",
    Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .border(2.dp, Em.Amber, RoundedCornerShape(10.dp))
        .padding(12.dp),
    style = emStyle(16.sp, Em.Amber, FontWeight.Bold),
)
