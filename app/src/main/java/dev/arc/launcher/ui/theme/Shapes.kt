package dev.arc.launcher.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** One corner-radius scale for chips, cards, sheets and skins (overlays only; home layouts keep their own geometry). */
object Radius {
    val xs = 8.dp
    val s = 12.dp
    val m = 18.dp
    val l = 24.dp
    val xl = 28.dp
}

object Shapes {
    val xs = RoundedCornerShape(Radius.xs)
    val s = RoundedCornerShape(Radius.s)
    val m = RoundedCornerShape(Radius.m)
    val l = RoundedCornerShape(Radius.l)
    val xl = RoundedCornerShape(Radius.xl)

    /** Fully rounded ends: pills, toasts, small status dots. */
    val pill = RoundedCornerShape(50)

    /** Bottom sheets: rounded top corners only. */
    val sheet = RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl)
}
