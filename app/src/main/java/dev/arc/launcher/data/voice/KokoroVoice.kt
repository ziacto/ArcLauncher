package dev.arc.launcher.data.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * The per-chunk callback handed to sherpa-onnx. A named class (kept in proguard-rules.pro) rather than a lambda:
 * the native engine calls `invoke(float[]): Integer` by name, and R8 strips that method from optimised lambdas.
 */
class KokoroChunkSink(private val onChunk: (FloatArray) -> Int) : (FloatArray) -> Int {
    override fun invoke(samples: FloatArray): Int = onChunk(samples)
}

/**
 * Andy's natural offline voice: Kokoro-82M v1.0 (Apache-2.0, int8, English voices) run by sherpa-onnx (Apache-2.0), both bundled in
 * the APK, so speech works with no network and nothing leaves the phone. The model (~200 MB of memory) loads
 * on a low-priority thread only when Andy first speaks, never at launcher start; until it's ready [speak]
 * returns false and the caller uses the system TextToSpeech. Audio plays chunk by chunk while the rest of the sentence is generated.
 *
 * The espeak-ng pronunciation data (GPL-3.0) is copied out of the APK once, because the phonemizer reads
 * real files rather than assets.
 */
class KokoroVoice private constructor(private val context: Context) {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "kokoro").apply { priority = Thread.MIN_PRIORITY } }
    @Volatile private var tts: OfflineTts? = null
    @Volatile private var loading = false
    /** Bumped by [stop]; a running utterance quits as soon as it sees a newer value. */
    private val generation = AtomicInteger()

    val isReady get() = tts != null

    private val settings = VoiceSettings.get(context)

    /** Loaded and measured fast enough on this phone to speak live without stuttering. */
    val isFast get() = tts != null && settings.kokoroSpeed in 0f..FAST_ENOUGH

    /** Measured too slow on this phone: it is never loaded here (saves ~300 MB). */
    val isTooSlow get() = settings.kokoroSpeed > FAST_ENOUGH

    /** Starts loading the model in the background, then times it once (no-op once loaded, loading, or too slow). */
    fun warmUp() {
        if (tts != null || loading || isTooSlow) return
        loading = true
        worker.execute {
            try {
                val engine = load()
                if (settings.kokoroSpeed < 0f) settings.kokoroSpeed = benchmark(engine)
                if (isTooSlow) {
                    Log.i(TAG, "Kokoro is ${"%.1f".format(settings.kokoroSpeed)}x slower than real time here; using the system voice")
                    engine.release()
                } else {
                    tts = engine
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Kokoro failed to load; using the system voice", e)
            } finally {
                loading = false
            }
        }
    }

    /**
     * Speaks [text] with [speaker]. [level] gets 0..1 loudness per chunk (for the face), [onDone] fires once
     * when playback ends or is stopped. If the model is still loading, the sentence waits for it (the load runs
     * first on the same thread) rather than switching to the robotic system voice; [onUnavailable] is called
     * instead of anything else only if Kokoro can't load at all.
     */
    fun speak(
        text: String, speaker: Int, onStart: () -> Unit, level: (Float) -> Unit, onDone: () -> Unit, onUnavailable: () -> Unit,
    ) {
        warmUp()
        val mine = generation.incrementAndGet()
        idleTask?.cancel(false)
        worker.execute {
            if (generation.get() != mine) return@execute onDone()
            val engine = tts ?: return@execute onUnavailable()
            // Speech must outrun playback or it stutters: audio priority while speaking, background otherwise.
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            var track: AudioTrack? = null
            val t0 = android.os.SystemClock.elapsedRealtime()
            try {
                // Asking the engine and the audio system can fail too (a released engine, no audio output): inside the
                // try, so the caller still gets its onDone and the thread priority is put back.
                val rate = engine.sampleRate()
                val out = newTrack(rate).also { track = it }
                var written = 0
                // Hold back ~0.4 s before starting playback so a slow chunk doesn't become an audible gap.
                val pending = ArrayList<FloatArray>()
                var pendingSize = 0
                fun write(chunk: FloatArray) {
                    out.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING)
                    written += chunk.size
                }
                fun startPlayback() {
                    if (out.playState == AudioTrack.PLAYSTATE_PLAYING) return
                    onStart()
                    out.play()
                    pending.forEach(::write)
                    pending.clear()
                }
                var firstChunkMs = -1L
                engine.generateWithCallback(text, speaker.coerceIn(0, SPEAKERS.lastIndex), settings.speechRate.value, KokoroChunkSink { chunk ->
                    if (generation.get() != mine) return@KokoroChunkSink 0
                    if (firstChunkMs < 0) firstChunkMs = android.os.SystemClock.elapsedRealtime() - t0
                    level(rms(chunk))
                    if (out.playState == AudioTrack.PLAYSTATE_PLAYING) write(chunk) else {
                        pending += chunk.copyOf()
                        pendingSize += chunk.size
                        if (pendingSize >= rate * 2 / 5) startPlayback()
                    }
                    1
                })
                if (generation.get() == mine) startPlayback()
                val genMs = android.os.SystemClock.elapsedRealtime() - t0
                val audioMs = (written + pending.sumOf { it.size }) * 1000L / rate
                Log.i(TAG, "${text.length} chars: first chunk ${firstChunkMs}ms, generated ${audioMs}ms of audio in ${genMs}ms")
                // Let the buffered tail finish playing unless we were stopped.
                while (generation.get() == mine && out.playbackHeadPosition < written) Thread.sleep(20)
            } catch (e: Throwable) {
                Log.w(TAG, "Kokoro playback failed", e)
            } finally {
                track?.let { t -> runCatching { t.pause(); t.flush(); t.release() } }
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
                level(0f)
                onDone()
                scheduleUnload()
            }
        }
    }

    private val idle = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "kokoro-idle").apply { isDaemon = true } }
    @Volatile private var idleTask: ScheduledFuture<*>? = null

    /** After [IDLE_UNLOAD_MS] without speech the model (~200 MB) is freed; [warmUp] (at listen start) loads it again. */
    private fun scheduleUnload() {
        idleTask?.cancel(false)
        idleTask = runCatching { idle.schedule({ unload() }, IDLE_UNLOAD_MS, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    /**
     * Frees the loaded model. Runs on the speech thread, so it never pulls the engine from under an utterance; a
     * sentence queued after it reloads first ([speak] calls [warmUp]).
     */
    fun unload() {
        idleTask?.cancel(false)
        worker.execute {
            val engine = tts ?: return@execute
            tts = null
            runCatching { engine.release() }.onFailure { Log.w(TAG, "Kokoro release failed", it) }
            Log.i(TAG, "Kokoro unloaded after idling")
        }
    }

    /** Generation time divided by audio length for a short phrase; above 1 means speech would stutter. */
    private fun benchmark(engine: OfflineTts): Float {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val audio = engine.generate("Okay, one moment.", DEFAULT_SPEAKER, 1.0f)
        val genMs = android.os.SystemClock.elapsedRealtime() - t0
        val audioMs = audio.samples.size * 1000f / audio.sampleRate
        return if (audioMs > 0) genMs / audioMs else 99f
    }

    /** Stops the current utterance at the next chunk boundary. */
    fun stop() {
        generation.incrementAndGet()
    }

    private fun load(): OfflineTts {
        val dataDir = copyEspeakData()
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = "$ASSET_DIR/model.int8.onnx",
                    voices = "$ASSET_DIR/voices.bin",
                    tokens = "$ASSET_DIR/tokens.txt",
                    dataDir = dataDir.absolutePath,
                    // Words found here skip espeak's guesses; Chinese dictionaries aren't bundled.
                    lexicon = "$ASSET_DIR/lexicon-us-en.txt,$ASSET_DIR/lexicon-gb-en.txt",
                ),
                numThreads = 4, // inference only runs while Andy speaks
                provider = "cpu",
            ),
        )
        return OfflineTts(context.assets, config)
    }

    /** Copies assets/kokoro/espeak-ng-data to files/, once per app version. */
    private fun copyEspeakData(): File {
        val dest = File(context.filesDir, "kokoro/espeak-ng-data")
        val stamp = File(context.filesDir, "kokoro/.version")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        if (dest.isDirectory && stamp.takeIf { it.exists() }?.readText() == version) return dest
        dest.deleteRecursively()
        copyAssetDir("$ASSET_DIR/espeak-ng-data", dest)
        stamp.writeText(version)
        return dest
    }

    private fun copyAssetDir(path: String, dest: File) {
        val children = context.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            context.assets.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
        } else {
            dest.mkdirs()
            children.forEach { copyAssetDir("$path/$it", File(dest, it)) }
        }
    }

    private fun newTrack(sampleRate: Int): AudioTrack {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setSampleRate(sampleRate)
            .build()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(min, sampleRate * 4 / 5)) // ~200 ms of float samples
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun rms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (s in samples) sum += s * s
        return (sqrt(sum / samples.size).toFloat() * 4f).coerceIn(0f, 1f)
    }

    companion object {
        private const val TAG = "KokoroVoice"
        private const val ASSET_DIR = "kokoro"
        /** Generation may take at most 90% of the audio's length, or playback would run dry and stutter. */
        private const val FAST_ENOUGH = 0.9f
        /** Silence after which the loaded model is freed ([unload]). */
        const val IDLE_UNLOAD_MS = 3 * 60_000L

        /**
         * The English speakers of kokoro-multi-lang-v1_0, in model id order (ids 0-27, read from the model's
         * speaker_names metadata): a/b = American/British, f/m = female/male.
         */
        val SPEAKERS = listOf(
            "af_alloy", "af_aoede", "af_bella", "af_heart", "af_jessica", "af_kore", "af_nicole", "af_nova", "af_river",
            "af_sarah", "af_sky", "am_adam", "am_echo", "am_eric", "am_fenrir", "am_liam", "am_michael", "am_onyx",
            "am_puck", "am_santa", "bf_alice", "bf_emma", "bf_isabella", "bf_lily", "bm_daniel", "bm_fable",
            "bm_george", "bm_lewis",
        )
        /** am_michael: a calm American male voice for Andy. af_heart (3) is Kokoro's best-rated voice. */
        const val DEFAULT_SPEAKER = 16

        /** "am_michael" → "Michael (US, male)". */
        fun label(id: Int): String {
            val code = SPEAKERS.getOrNull(id) ?: return "Voice $id"
            val name = code.substringAfter('_', "").replaceFirstChar { it.uppercase() }.ifEmpty { "Default" }
            val accent = if (code.startsWith("b")) "UK" else "US"
            val sex = if (code[1] == 'm') "male" else "female"
            return "$name ($accent, $sex)"
        }

        @Volatile private var instance: KokoroVoice? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: KokoroVoice(context.applicationContext).also { instance = it }
        }
    }
}
