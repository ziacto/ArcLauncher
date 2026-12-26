package dev.arc.launcher.data.voice

import kotlin.math.max
import kotlin.math.sqrt

/** 16 kHz mono, 80 ms frames: the size the wake-word engine is fed with. */
const val SAMPLE_RATE = 16_000
const val FRAME_SAMPLES = 1_280

/** A keyword spotter: feed it frames, it says when the phrase was heard. */
interface WakeWordEngine {
    /** Returns true when the wake phrase completed within this frame. */
    fun accept(frame: ShortArray, length: Int = frame.size): Boolean
    fun reset()
    fun close()
}

/**
 * Adaptive energy VAD. The noise floor follows quiet rooms slowly and loud rooms quickly, so the
 * engine only wakes for frames clearly above the room's own hum. Cheap enough to run on every frame.
 */
class EnergyVad(
    /** Speech must be this many times louder (RMS) than the floor. */
    private val ratio: Float = 2.5f,
    /** Absolute RMS below which nothing counts as speech, even in a silent room. */
    private val minRms: Float = 220f,
    /** Keep the gate open this many frames after speech so word tails reach the engine. */
    private val hangoverFrames: Int = 6,
) {
    private var floor = 300f
    private var hang = 0

    var lastRms = 0f
        private set

    fun isVoiced(frame: ShortArray, length: Int = frame.size): Boolean {
        val r = rms(frame, length)
        lastRms = r
        val voiced = r > max(minRms, floor * ratio)
        // Floor tracks silence: fast down, slow up, frozen while voiced.
        if (!voiced) floor = if (r < floor) floor * 0.7f + r * 0.3f else floor * 0.98f + r * 0.02f
        if (voiced) hang = hangoverFrames else if (hang > 0) hang--
        return voiced || hang > 0
    }

    companion object {
        fun rms(frame: ShortArray, length: Int = frame.size): Float {
            if (length <= 0) return 0f
            var sum = 0.0
            for (i in 0 until length) { val s = frame[i].toDouble(); sum += s * s }
            return sqrt(sum / length).toFloat()
        }
    }
}

/**
 * VAD-gated wake-word pipeline. Silent frames never reach the engine (that's where the battery goes);
 * when speech starts, a short pre-roll is replayed so the first syllable isn't lost.
 */
class WakePipeline(
    private val engine: WakeWordEngine,
    private val vad: EnergyVad = EnergyVad(),
    private val preRollFrames: Int = 4,
) {
    private val preRoll = ArrayDeque<ShortArray>()
    private var gateOpen = false

    /** Frames that reached the engine; the rest were skipped by the VAD. */
    var engineFrames = 0L
        private set
    var totalFrames = 0L
        private set

    val level get() = (vad.lastRms / 4000f).coerceIn(0f, 1f)

    fun feed(frame: ShortArray, length: Int = frame.size): Boolean {
        totalFrames++
        val voiced = vad.isVoiced(frame, length)
        if (!voiced) {
            if (gateOpen) { gateOpen = false; engine.reset() }
            preRoll.addLast(frame.copyOf(length))
            while (preRoll.size > preRollFrames) preRoll.removeFirst()
            return false
        }
        var hit = false
        if (!gateOpen) {
            gateOpen = true
            while (preRoll.isNotEmpty()) { engineFrames++; hit = engine.accept(preRoll.removeFirst()) || hit }
        }
        engineFrames++
        hit = engine.accept(frame, length) || hit
        if (hit) { engine.reset(); gateOpen = false; preRoll.clear() }
        return hit
    }

    fun reset() { preRoll.clear(); gateOpen = false; engine.reset() }
}
