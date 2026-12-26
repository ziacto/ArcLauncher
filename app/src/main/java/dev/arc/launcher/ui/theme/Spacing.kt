package dev.arc.launcher.ui.theme

import androidx.compose.ui.unit.dp

/** Spacing scale shared by every layout and sheet. Themes change colours and effects, never these. */
object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp

    /** Left/right screen margin. */
    val gutter = 16.dp

    /** Gap between cards and chips. */
    val gap = 12.dp

    /** Inner padding of sheets and cards. */
    val sheet = 20.dp

    /**
     * Top padding of a full-screen overlay's title row (and the home's STYLE row): the screen-corner bracket sits
     * [m] inside the safe area, so this leaves a clean [s] gap under it.
     */
    val screenTop = 20.dp

    /** Height of a sheet's title row (also the minimum touch target). */
    val titleRow = 48.dp
}
