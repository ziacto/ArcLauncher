package dev.arc.launcher.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.ui.learn.LearnNav
import dev.arc.launcher.ui.muse.MuseOrb
import dev.arc.launcher.ui.textHalo
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalLayoutId
import dev.arc.launcher.ui.theme.LocalMuse
import dev.arc.launcher.ui.theme.LocalOpenMuse
import dev.arc.launcher.ui.theme.Mono
import dev.arc.launcher.ui.theme.Space

/** Space a layout reserves under scrolling content so the floating orb never covers the last row. */
val MuseOrbClearance = 80.dp

/**
 * The floating Muse orb for layouts without a dial: bottom-right, [above] the layout's own bottom
 * controls. Shows nothing until an AI is configured.
 */
@Composable
fun BoxScope.MuseOrbSlot(above: Dp = 0.dp, learn: Boolean = true) {
    val muse = LocalMuse.current
    if (muse == null && !learn) return
    // The "i" Learn button sits just left of the orb (or alone in its place when no AI is set up).
    Row(
        Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = Space.l, bottom = above + Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        if (learn) HomeLearnButton()
        if (muse != null) MuseOrb(muse, LocalOpenMuse.current)
    }
}

/** The orb placed inline (e.g. in a footer row). */
@Composable
fun MuseOrbInline(modifier: Modifier = Modifier, learn: Boolean = true) {
    val muse = LocalMuse.current
    if (muse == null && !learn) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        if (learn) HomeLearnButton()
        if (muse != null) MuseOrb(muse, LocalOpenMuse.current)
    }
}

/**
 * The round "i" (Learn and explore) beside Andy's orb, drawn in the home layout's own idiom: a monospace
 * accent "i" in a console ring on Terminal, a 3×7 lit-dot "i" on Dot-matrix (white on its card grey), and the
 * themed ring elsewhere. A full 48 dp target, the same circle family as the orb it sits next to.
 */
@Composable
fun HomeLearnButton(modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val dotMatrix = LocalLayoutId.current == 7
    val fill = if (dotMatrix) Color(0xFF121212) else c.bg.copy(alpha = .55f)
    val edge = if (dotMatrix) Color(0xFF3A3A3A) else c.accent.copy(alpha = .7f)
    Box(
        modifier
            .size(48.dp)
            .background(fill, CircleShape)
            .border(1.dp, edge, CircleShape)
            .clickable(onClickLabel = "Open Learn and explore") { LearnNav.open() }
            .semantics { contentDescription = "Learn and explore"; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        if (dotMatrix) {
            DotI(Color.White)
        } else {
            BasicText(
                "i",
                style = TextStyle(
                    fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = c.accent,
                    shadow = textHalo(),
                ),
            )
        }
    }
}

/** A 5×7-pitch "i" in the Dot-matrix clock's dots (lit dots only, like its type). */
@Composable
private fun DotI(color: Color) {
    val rows = listOf(".#.", "...", "##.", ".#.", ".#.", ".#.", "###")
    val pitch = 3.6.dp
    Canvas(Modifier.size(pitch * 3, pitch * 7)) {
        val p = pitch.toPx()
        val r = p * 0.38f
        for (y in rows.indices) for (x in rows[y].indices) {
            if (rows[y][x] == '#') drawCircle(color, r, Offset(x * p + p / 2f, y * p + p / 2f))
        }
    }
}
