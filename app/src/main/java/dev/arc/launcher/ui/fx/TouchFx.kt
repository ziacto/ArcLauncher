package dev.arc.launcher.ui.fx

import android.os.SystemClock

/**
 * Recent touches for the element effects (water ripples, air swirl, ember bursts, frost sparkles).
 * Plain fields, not Compose state: writing here never schedules a frame. Effects read it while
 * drawing, which only happens while the shared ambient clock is running.
 */
object TouchFx {
    const val SLOTS = 4

    /**
     * Uptime (ms) of the last touch-driven motion frame: a drag, a fling or a rail scrub. The ambient
     * clock holds still while this is fresh, so the cached full-screen background isn't repainted
     * at 30 fps on a GPU that is already busy moving the arc.
     */
    @JvmField val lastMotion = longArrayOf(0L)

    fun motion() { lastMotion[0] = android.os.SystemClock.uptimeMillis() }

    /** A finger-down: where and when (uptime ms). */
    class Tap(@JvmField var x: Float = 0f, @JvmField var y: Float = 0f, @JvmField var at: Long = Long.MIN_VALUE)

    private val taps = Array(SLOTS) { Tap() }
    private var next = 0

    /** Current/last finger position, whether it's down, and when it last moved or lifted. */
    @Volatile var fingerX = 0f; private set
    @Volatile var fingerY = 0f; private set
    @Volatile var fingerDown = false; private set
    @Volatile var fingerAt = Long.MIN_VALUE; private set

    fun emit(x: Float, y: Float, pressed: Boolean, now: Long = SystemClock.uptimeMillis()) {
        if (pressed && !fingerDown) {
            taps[next].apply { this.x = x; this.y = y; this.at = now }
            next = (next + 1) % SLOTS
        }
        fingerX = x
        fingerY = y
        fingerDown = pressed
        fingerAt = now
    }

    /** Taps newer than [maxAgeSec], newest first, as (x, y, ageSec). */
    inline fun forEachRecent(maxAgeSec: Float, now: Long = SystemClock.uptimeMillis(), block: (x: Float, y: Float, age: Float) -> Unit) {
        for (i in 0 until SLOTS) {
            val t = tap(i)
            if (t.at == Long.MIN_VALUE) continue
            val age = (now - t.at) / 1000f
            if (age in 0f..maxAgeSec) block(t.x, t.y, age)
        }
    }

    /** Slot [i]'s tap (for shader uniforms). */
    fun tap(i: Int): Tap = taps[i]

    /** Seconds since the finger last moved or lifted. */
    fun fingerAge(now: Long = SystemClock.uptimeMillis()): Float =
        if (fingerAt == Long.MIN_VALUE) Float.MAX_VALUE else (now - fingerAt) / 1000f

    internal fun resetForTest() {
        taps.forEach { it.at = Long.MIN_VALUE }
        next = 0
        fingerDown = false
        fingerAt = Long.MIN_VALUE
    }
}
