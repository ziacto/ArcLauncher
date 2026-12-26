package dev.arc.launcher.data.emergency

import kotlin.math.PI
import kotlin.math.sin

/**
 * International Morse timing for "SOS" (... --- ...): dot = 1 unit, dash = 3, gap inside a letter = 1,
 * between letters = 3, between repeats (a word gap) = 7. One cycle is 34 units.
 */
object SosMorse {
    /** 200 ms units: about 7 s per SOS, slow enough to read from a distance. */
    const val DEFAULT_UNIT_MS = 200L

    /** Units per cycle, alternating ON, OFF, ON, OFF… and always starting with ON. */
    val UNITS: List<Int> = listOf(
        1, 1, 1, 1, 1, 3, // S, letter gap
        3, 1, 3, 1, 3, 3, // O, letter gap
        1, 1, 1, 1, 1, 7, // S, word gap
    )

    /** One cycle in milliseconds, alternating ON/OFF starting with ON. */
    fun pattern(unitMs: Long = DEFAULT_UNIT_MS): List<Long> = UNITS.map { it * unitMs }

    fun cycleMs(unitMs: Long = DEFAULT_UNIT_MS): Long = UNITS.sum() * unitMs
}

/** A two-tone alarm (like a European siren), built so the loop has no click at the seam. */
object SirenTone {
    const val SAMPLE_RATE = 22_050
    const val LOW_HZ = 1_400
    const val HIGH_HZ = 2_200

    /**
     * One second of 16-bit mono PCM: half a second at [LOW_HZ], half at [HIGH_HZ]. Each half holds a whole number
     * of cycles, so every segment starts and ends at phase 0 and the buffer loops seamlessly.
     */
    fun pcm(sampleRate: Int = SAMPLE_RATE): ShortArray {
        val half = sampleRate / 2
        val out = ShortArray(half * 2)
        for (i in 0 until half) {
            out[i] = sample(LOW_HZ, i, sampleRate)
            out[half + i] = sample(HIGH_HZ, i, sampleRate)
        }
        return out
    }

    private fun sample(hz: Int, i: Int, rate: Int): Short =
        (sin(2 * PI * hz * i / rate) * Short.MAX_VALUE * 0.95).toInt().toShort()
}
