package dev.arc.launcher.data.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Andy's instant, wordless feedback, the way voice assistants do it: a rising chime when it starts listening,
 * a soft tick when it acts, a falling chime when it's finished. Sounds work for any request (fixed phrases
 * don't), and they play the moment something happens, before any AI or speech can. Synthesised once, in memory.
 */
object Earcons {
    enum class Kind(val notes: List<Pair<Double, Int>>) {
        /** Listening: two rising notes. */
        LISTEN(listOf(660.0 to 70, 990.0 to 110)),
        /** An action on screen (tap, type, scroll). */
        TICK(listOf(1320.0 to 35)),
        /** Task finished: two falling notes. */
        DONE(listOf(880.0 to 80, 1320.0 to 140)),
        /** Couldn't do it. */
        ERROR(listOf(440.0 to 110, 330.0 to 160)),
    }

    private const val RATE = 24_000
    private val tracks = HashMap<Kind, AudioTrack>()

    @Synchronized
    fun play(kind: Kind) {
        // Building a track can fail too (no audio output, a limit on AudioTracks): a missing chime is never a crash.
        runCatching {
            val track = tracks.getOrPut(kind) { build(kind) }
            track.stop()
            track.reloadStaticData()
            track.play()
        }
    }

    private fun build(kind: Kind): AudioTrack {
        val pcm = synth(kind.notes)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setSampleRate(RATE).build()
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(pcm, 0, pcm.size)
        return track
    }

    /** Soft bell tones: a sine plus a quiet octave, with a quick attack and an exponential decay (no clicks). */
    private fun synth(notes: List<Pair<Double, Int>>): ShortArray {
        val out = ArrayList<Short>()
        for ((freq, ms) in notes) {
            val n = RATE * ms / 1000
            for (i in 0 until n) {
                val t = i.toDouble() / RATE
                val attack = (i / (RATE * 0.004)).coerceAtMost(1.0)
                val decay = exp(-t * 18.0)
                val tone = sin(2 * PI * freq * t) * 0.8 + sin(4 * PI * freq * t) * 0.2
                out += (tone * attack * decay * 0.32 * Short.MAX_VALUE).toInt().toShort()
            }
        }
        return out.toShortArray()
    }
}
