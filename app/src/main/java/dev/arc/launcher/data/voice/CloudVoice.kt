package dev.arc.launcher.data.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.ProviderKind
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Andy's premium voice from the cloud: Kokoro-82M on OpenCode Zen's OpenAI-compatible speech API ($0.99 per
 * million characters), so phones too slow to run Kokoro still get its sound with no stutter. Sentences are queued
 * as the answer streams in; each one is requested as soon as it's queued (while the previous one plays), and raw
 * 24 kHz PCM is written to the speaker chunk by chunk as it downloads, so speech starts on the first chunk.
 *
 * Any failure (offline, no balance, timeout) is reported through [Listener.onFailure] with the lines that weren't
 * spoken, so the caller can say them with the system voice instead and Andy never goes silent.
 */
class CloudVoice(
    private val baseUrl: String,
    private val key: String,
    private val model: String = DEFAULT_MODEL,
    private val voice: String = DEFAULT_VOICE,
) {
    /** One sentence and where it starts in the answer on screen (-1 when it isn't part of it). */
    class Line(val text: String, val offset: Int)

    /** Playback events. All callbacks run on the playback thread. */
    interface Listener {
        /** First audio of a run (the speaker went from silent to talking). */
        fun onStart()
        fun onLine(line: Line)
        fun onLineDone(line: Line)
        fun onLevel(level: Float)
        /** [unspoken]: the failed line and every queued one after it, in order. No [onIdle] follows. */
        fun onFailure(unspoken: List<Line>, reason: String)
        fun onIdle()
    }

    private val fetcher = Executors.newFixedThreadPool(2) { r -> Thread(r, "cloud-voice-fetch") }
    private val player = Executors.newSingleThreadExecutor { r -> Thread(r, "cloud-voice-play") }
    private val queue = LinkedBlockingQueue<Pending>()
    private val generation = AtomicInteger()
    @Volatile private var listener: Listener? = null
    @Volatile private var playing = false

    /** A requested line: its audio arrives in [chunks] (ByteArray…, then [END] or the Throwable that stopped it). */
    private class Pending(val line: Line, val gen: Int) {
        val chunks = LinkedBlockingQueue<Any>()
        val requestedAt = SystemClock.elapsedRealtime()
    }

    val isSpeaking get() = playing

    /** Queues [line]; [replace] drops whatever is queued or playing first. */
    fun speak(line: Line, replace: Boolean, listener: Listener) {
        if (replace) stop()
        this.listener = listener
        val p = Pending(line, generation.get())
        // Fetch now, in parallel with whatever is playing: the next line is usually ready before it's needed.
        fetcher.execute { fetch(p) }
        queue.put(p)
        synchronized(this) {
            if (!playing) {
                playing = true
                player.execute(::drain)
            }
        }
    }

    /** Silences the speaker within ~100 ms and drops everything queued. */
    fun stop() {
        generation.incrementAndGet()
        queue.clear()
    }

    /** Opens the TLS connection to the endpoint (kept alive in the pool), so the first real request skips it. */
    fun warmUp() = fetcher.execute {
        val t0 = SystemClock.elapsedRealtime()
        runCatching {
            val conn = open("models", "GET")
            conn.responseCode
            (conn.errorStream ?: conn.inputStream)?.use { it.readBytes() }
        }
        Log.i(LATENCY, "cloud voice connection warmed in ${SystemClock.elapsedRealtime() - t0} ms")
    }

    /**
     * Requests one short sentence and discards the audio: null when the endpoint, key and voice work, else a
     * user-facing reason ([explain]). Blocking; call off the main thread.
     */
    fun check(): String? = try {
        val conn = request("Okay.", dev.arc.launcher.data.ai.UsageFeature.SETUP)
        conn.inputStream.use { it.readBytes() }
        null
    } catch (e: Exception) {
        explain(e)
    }

    fun release() {
        stop()
        fetcher.shutdownNow()
        player.shutdownNow()
    }

    private fun drain() {
        var track: AudioTrack? = null
        var gen = -1
        var written = 0
        var failed = false
        try {
            while (true) {
                val next = queue.poll() ?: break
                if (next.gen != generation.get()) continue
                if (next.gen != gen) {
                    // A new answer replaced the old one: drop what the old track still had buffered, at once.
                    track?.let { runCatching { it.pause(); it.flush(); it.release() } }
                    track = null
                    written = 0
                    gen = next.gen
                }
                var lineStarted = false
                while (next.gen == generation.get()) {
                    val c = next.chunks.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS) ?: SocketTimeoutException("no audio for ${TIMEOUT_MS / 1000} s")
                    if (c === END) break
                    if (c is Throwable) {
                        if (next.gen != generation.get()) break
                        val rest = listOf(next.line) + queue.filter { it.gen == next.gen }.map { it.line }
                        queue.clear()
                        failed = true
                        Log.w(LATENCY, "cloud voice failed (${c.javaClass.simpleName}); ${rest.size} line(s) go to the phone voice")
                        listener?.onFailure(rest, explain(c))
                        return
                    }
                    val pcm = c as ByteArray
                    val t = track ?: newTrack().also {
                        track = it
                        Log.i(LATENCY, "cloud voice: request→first audio ${SystemClock.elapsedRealtime() - next.requestedAt} ms " +
                            "(${next.line.text.length} chars, $voice)")
                        listener?.onStart()
                        it.play()
                    }
                    if (!lineStarted) { lineStarted = true; listener?.onLine(next.line) }
                    t.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                    listener?.onLevel(level(pcm))
                    written += pcm.size / 2
                }
                if (lineStarted && next.gen == generation.get()) listener?.onLineDone(next.line)
            }
            // Let the buffered tail play out, unless the voice was stopped or more speech arrived.
            val t = track
            while (t != null && t.playbackHeadPosition < written && queue.isEmpty() && generation.get() == gen) Thread.sleep(20)
        } catch (e: InterruptedException) {
            return
        } catch (e: Exception) {
            failed = true
            Log.w(LATENCY, "cloud voice playback failed (${e.javaClass.simpleName})")
            listener?.onFailure(queue.map { it.line }.also { queue.clear() }, explain(e))
        } finally {
            track?.let { runCatching { it.pause(); it.flush(); it.release() } }
            listener?.onLevel(0f)
            val again = synchronized(this) {
                playing = false
                // A line queued while we were finishing up must not be stranded.
                queue.isNotEmpty().also { if (it) { playing = true; runCatching { player.execute(::drain) } } }
            }
            if (!failed && !again) listener?.onIdle()
        }
    }

    /** Streams [p]'s audio into its chunk queue in 100 ms pieces (quick to stop, smooth level meter). */
    private fun fetch(p: Pending) {
        try {
            if (p.gen != generation.get()) return p.chunks.put(END)
            val conn = request(p.line.text)
            conn.inputStream.use { input ->
                while (p.gen == generation.get()) {
                    val chunk = readChunk(input, CHUNK_BYTES) ?: break
                    p.chunks.put(chunk)
                }
            }
            if (p.gen != generation.get()) conn.disconnect()
            p.chunks.put(END)
        } catch (e: Throwable) {
            p.chunks.put(e)
        }
    }

    private fun open(path: String, method: String): HttpURLConnection {
        // The key goes in every request: https only (plain http just for a keyless server on the local network).
        requireSafeBaseUrl(baseUrl, key)
        return (URL("${baseUrl.trimEnd('/')}/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            // A redirect would replay the Authorization header to another host: treated as an error instead.
            instanceFollowRedirects = false
            connectTimeout = 5_000
            readTimeout = 10_000
            if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer $key")
        }
    }

    /**
     * POST /audio/speech for [text]; throws [HttpError] on a non-2xx answer. An accepted request is counted (only its
     * character count, never the text) for [feature] by the usage meter: the speech API bills per character.
     */
    private fun request(text: String, feature: dev.arc.launcher.data.ai.UsageFeature = dev.arc.launcher.data.ai.UsageFeature.VOICE_CLOUD): HttpURLConnection {
        val conn = open("audio/speech", "POST").apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        val body = JSONObject().put("model", model).put("voice", voice).put("input", text).put("response_format", "pcm")
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        if (code !in 200..299) {
            // The body is drained (so the socket is released) but never logged: it can echo the request or account details.
            runCatching { conn.errorStream?.use { it.readBytes() } }
            Log.w(TAG, "speech request failed: HTTP $code")
            throw HttpError(code)
        }
        dev.arc.launcher.data.ai.UsageMeter.current?.recordVoice(model, text.length, feature)
        return conn
    }

    /** Up to [size] bytes (always an even count: whole 16-bit samples), or null at the end of the stream. */
    private fun readChunk(input: InputStream, size: Int): ByteArray? {
        val buf = ByteArray(size)
        var n = 0
        while (n < size) {
            val r = input.read(buf, n, size - n)
            if (r < 0) break
            n += r
        }
        val even = n and 1.inv()
        return if (even == 0) null else if (even == size) buf else buf.copyOf(even)
    }

    private fun newTrack(): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
        .setAudioFormat(
            AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setSampleRate(RATE).build()
        )
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 2))
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

    private fun level(pcm: ByteArray): Float {
        var sum = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort() / 32768.0
            sum += s * s
            i += 2
        }
        return (kotlin.math.sqrt(sum / (pcm.size / 2).coerceAtLeast(1)) * 4).toFloat().coerceIn(0f, 1f)
    }

    /** A non-2xx answer from the speech endpoint. */
    class HttpError(val code: Int) : Exception("speech error $code")

    companion object {
        private const val TAG = "CloudVoice"
        private const val LATENCY = "AndyLatency"
        private val END = Any()
        private const val CHUNK_BYTES = 4_800
        private const val TIMEOUT_MS = 12_000L
        /** OpenAI-compatible "pcm" output: 24 kHz, 16-bit, mono. */
        const val RATE = 24_000
        /** OpenCode Zen's pay-as-you-go endpoint (speech isn't part of the Go subscription). */
        const val OPENCODE_ZEN = "https://opencode.ai/inference/openai/v1"
        const val DEFAULT_MODEL = "kokoro-82m"
        const val DEFAULT_VOICE = "am_michael"

        /** The failure, in words for the settings screen. */
        /**
         * Throws [AiError.Insecure] (or [AiError.Unreachable] for a malformed URL) unless [baseUrl] is https, or plain
         * http to a keyless server on the local network: the same rule as the AI providers ([LlmClient.requireSafeUrl]).
         */
        fun requireSafeBaseUrl(baseUrl: String, key: String) = LlmClient.requireSafeUrl(baseUrl.trim(), hasKey = key.isNotBlank())

        fun explain(e: Throwable): String = when {
            e is AiError -> e.message?.trimEnd('.') ?: "Speech request failed"
            e is HttpError && e.code in 300..399 -> "The voice server redirects elsewhere (HTTP ${e.code}) — enter its final https address"
            e is HttpError && e.code == 402 -> "No OpenCode Zen balance — top up at opencode.ai"
            e is HttpError && (e.code == 401 || e.code == 403) -> "Key not accepted (HTTP ${e.code})"
            e is HttpError && e.code == 404 -> "Speech endpoint or voice not found (HTTP 404) — check the base URL and model"
            e is HttpError && e.code == 429 -> "Too many requests (HTTP 429)"
            e is HttpError -> "Voice server error (HTTP ${e.code})"
            e is UnknownHostException -> "Can't reach the voice server (offline?)"
            e is SocketTimeoutException -> "The voice server took too long"
            else -> e.message ?: "Speech request failed"
        }
    }
}

/** Kokoro's voices on the cloud, by language. Pure, so it tests on the JVM. */
object CloudVoices {
    /** English voices (American af_/am_, British bf_/bm_), offered in settings. */
    val ENGLISH = listOf(
        "af_heart", "af_bella", "af_nicole", "af_sarah", "af_sky", "am_michael", "am_adam", "am_echo", "am_eric",
        "am_liam", "am_onyx", "bf_emma", "bf_isabella", "bm_george", "bm_lewis", "bm_daniel", "bm_fable",
    )

    /**
     * Kokoro-82M v1.0's other languages and their voices (the first is the default). The voice id's first letter
     * selects Kokoro's phonemiser, so a voice only speaks its own language well.
     */
    val OTHER = mapOf(
        "es" to listOf("em_alex", "ef_dora", "em_santa"),
        "fr" to listOf("ff_siwis"),
        "hi" to listOf("hm_omega", "hf_alpha", "hf_beta", "hm_psi"),
        "it" to listOf("im_nicola", "if_sara"),
        "ja" to listOf("jm_kumo", "jf_alpha", "jf_gongitsune", "jf_nezumi", "jf_tebukuro"),
        "pt" to listOf("pm_alex", "pf_dora", "pm_santa"),
        "zh" to listOf("zm_yunxi", "zf_xiaobei", "zf_xiaoni", "zf_xiaoxiao", "zf_xiaoyi", "zm_yunjian", "zm_yunxia", "zm_yunyang"),
    )

    /** Cloud voices that speak [language] (an ISO 639 code), empty when Kokoro doesn't speak it. */
    fun forLanguage(language: String): List<String> = if (language == "en" || language.isEmpty()) ENGLISH else OTHER[language].orEmpty()

    /**
     * The voice to request for [language]: [chosen] when it speaks that language, else the language's default (a
     * British voice for British English), or null when Kokoro doesn't speak it and the phone voice must be used.
     */
    fun pick(language: String, country: String, chosen: String?): String? {
        val options = forLanguage(language)
        if (options.isEmpty()) return null
        chosen?.takeIf { it in options }?.let { return it }
        return if (options === ENGLISH) (if (country == "GB") "bm_george" else CloudVoice.DEFAULT_VOICE) else options.first()
    }

    /** "am_michael" → "Michael (US, male)". */
    fun label(id: String): String {
        val name = id.substringAfter('_').replaceFirstChar { it.uppercase() }
        val region = when (id.firstOrNull()) { 'a' -> "US"; 'b' -> "UK"; else -> null }
        val gender = if (id.getOrNull(1) == 'f') "female" else "male"
        return if (region != null) "$name ($region, $gender)" else "$name ($gender)"
    }
}

/** Which key pays for the cloud voice. */
object CloudVoiceKey {
    /** AI providers whose key also works on OpenCode Zen's speech endpoint. */
    fun reusable(provider: ProviderKind) = provider == ProviderKind.OPENCODE_ZEN || provider == ProviderKind.OPENCODE_GO

    /** The AI key when [useAiKey] and the provider is OpenCode, else the voice's own key; null when there's none. */
    fun choose(provider: ProviderKind, useAiKey: Boolean, aiKey: String?, ownKey: String?): String? =
        (if (useAiKey && reusable(provider)) aiKey else ownKey)?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * Remembers a cloud-voice failure for [HOLD_MS], so a dead key or an outage costs one failed request rather than
 * one per sentence, and says so to the user only once per app session.
 */
class CloudVoiceHealth {
    @Volatile var failedAt = 0L
        private set
    @Volatile var reason: String? = null
        private set
    private var announced = false

    fun failed(now: Long, why: String) { failedAt = now; reason = why }

    /** Clears the memory (a successful check in settings, or the user changed the setup). */
    fun reset() { failedAt = 0L; reason = null }

    fun available(now: Long) = failedAt == 0L || now - failedAt >= HOLD_MS

    /** True the first time it's asked after a failure in this session; later failures stay quiet. */
    @Synchronized fun shouldAnnounce(): Boolean = if (announced || failedAt == 0L) false else { announced = true; true }

    companion object {
        const val HOLD_MS = 10 * 60_000L
        const val ANNOUNCEMENT = "Premium voice unavailable, using the phone voice."
    }
}
