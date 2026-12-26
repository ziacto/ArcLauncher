package dev.arc.launcher.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * One motion vocabulary for UI transitions (sheets, overlays, chips, press states), so every
 * panel moves the same way. The arc scroll/fling and the ambient effect clock keep their own timing.
 */
object Motion {
    /** Toasts, chips, small fades: things that should feel instant. */
    const val Short = 120

    /** Sheets and menus arriving, rows settling. */
    const val Medium = 200

    /** Full-screen overlays arriving: still under a quarter second, anything slower reads as lag. */
    const val Long = 250

    /** Fast start, long gentle settle: things arriving. */
    val EmphasizedEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Gentle start, quick finish: things leaving. */
    val AccelerateEasing = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    /** Press feedback and small toggles. */
    fun <T> quick(): FiniteAnimationSpec<T> = spring(dampingRatio = .9f, stiffness = 800f)

    /** Settling content: swipe-back, chip selection. */
    fun <T> standard(): FiniteAnimationSpec<T> = spring(dampingRatio = .85f, stiffness = 400f)

    /** Panels and sheets entering. */
    fun <T> emphasized(durationMs: Int = Long): FiniteAnimationSpec<T> = tween(durationMs, easing = EmphasizedEasing)

    /** Panels and sheets leaving. */
    fun <T> exit(durationMs: Int = 150): FiniteAnimationSpec<T> = tween(durationMs, easing = AccelerateEasing)

    /** Scrims and cross-fades. */
    fun <T> fade(durationMs: Int = 160): FiniteAnimationSpec<T> = tween(durationMs, easing = LinearOutSlowInEasing)

    /** Scale a pressed icon or chip settles to. */
    const val PRESSED_SCALE = .96f
}
