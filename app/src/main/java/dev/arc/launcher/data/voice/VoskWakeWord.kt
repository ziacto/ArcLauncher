package dev.arc.launcher.data.voice

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Wake word on Vosk (Apache-2.0), fully offline. The recogniser runs with a tiny grammar, the wake
 * phrase plus "[unk]", so it only ever decides "was that the phrase or not" and stays light.
 * Any phrase made of English dictionary words works, so "hey muse" is recognised as itself.
 */
class VoskWakeWord(model: Model, phrase: String) : WakeWordEngine {
    private val target = VoiceSettings.normalizePhrase(phrase)
    private val recognizer = Recognizer(model, SAMPLE_RATE.toFloat(), JSONArray(listOf(target, "[unk]")).toString())
    private var closed = false

    // Synchronised with a closed flag: the capture thread feeds frames while the service thread may close the
    // engine (a phrase change, onDestroy); a native call on a freed recogniser would crash the process.
    @Synchronized
    override fun accept(frame: ShortArray, length: Int): Boolean {
        if (closed) return false
        val final = recognizer.acceptWaveForm(frame, length)
        val text = if (final) JSONObject(recognizer.result).optString("text") else JSONObject(recognizer.partialResult).optString("partial")
        return matches(text, target)
    }

    @Synchronized
    override fun reset() { if (!closed) recognizer.reset() }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        recognizer.close()
    }

    companion object {
        /** The phrase must appear as whole words; "[unk]" noise around it is fine. */
        fun matches(heard: String, target: String): Boolean {
            if (target.isBlank()) return false
            val h = " ${heard.lowercase().replace("[unk]", " ").replace(Regex("\\s+"), " ").trim()} "
            return h.contains(" $target ")
        }
    }
}

/**
 * The offline speech model (vosk-model-small-en-us-0.15, Apache-2.0, ~41 MB). Not bundled, to keep the
 * APK small: downloaded once, only after the user taps "Download" in voice settings, then fully offline.
 */
class VoskModelStore private constructor(private val context: Context) {
    sealed interface State {
        data object Missing : State
        data class Downloading(val fraction: Float) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val dir = File(context.filesDir, "vosk-small-en-us")
    private val marker = File(dir, ".ready")

    private val _state = MutableStateFlow<State>(if (marker.exists()) State.Ready else State.Missing)
    val state: StateFlow<State> = _state

    val isReady get() = marker.exists()

    @Volatile private var model: Model? = null

    /** App-lifetime scope: a download keeps going when the user leaves the settings screen. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Starts [download] in the background (no-op while one is running); [onDone] gets the result. */
    fun startDownload(onDone: (Boolean) -> Unit = {}) {
        if (_state.value is State.Downloading) return
        scope.launch { onDone(download()) }
    }

    /** Loads the model (seconds on first call); keep one instance per process. */
    suspend fun load(): Model? = withContext(Dispatchers.IO) {
        model ?: synchronized(this@VoskModelStore) {
            model ?: if (isReady) runCatching { Model(dir.absolutePath) }.getOrNull().also { model = it } else null
        }
    }

    suspend fun download(): Boolean = withContext(Dispatchers.IO) {
        if (isReady) return@withContext true
        _state.value = State.Downloading(0f)
        val zip = File(context.cacheDir, "vosk-model.zip")
        try {
            val conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 30_000; instanceFollowRedirects = true
            }
            val digest = conn.inputStream.use { input ->
                zip.outputStream().use { out ->
                    copyVerified(input, out) { done -> _state.value = State.Downloading((done.toFloat() / MODEL_BYTES).coerceIn(0f, 1f)) }
                }
            }
            // Integrity: the exact published archive (size and SHA-256). A truncated, padded or swapped file fails
            // here, before anything is unpacked or handed to the native recogniser.
            if (zip.length() != MODEL_BYTES) error("unexpected size ${zip.length()}")
            if (digest != MODEL_SHA256) error("checksum mismatch")
            dir.deleteRecursively(); dir.mkdirs()
            unzipStrippingRoot(zip, dir)
            marker.writeText(MODEL_URL)
            _state.value = State.Ready
            true
        } catch (e: Exception) {
            dir.deleteRecursively()
            _state.value = State.Failed("Download failed: ${e.message ?: e.javaClass.simpleName}")
            false
        } finally {
            zip.delete()
        }
    }

    /**
     * Whoever runs a recogniser on [model] registers here (the voice service): called before the model is freed, it
     * stops the engine and calls back once it is closed. Freeing the model under a live recogniser crashes natively.
     */
    @Volatile var stopEngines: ((onStopped: () -> Unit) -> Unit)? = null

    fun delete() {
        val m = synchronized(this) { model.also { model = null } }
        dir.deleteRecursively()
        _state.value = State.Missing
        val free = { runCatching { m?.close() }; Unit }
        stopEngines?.invoke(free) ?: free()
    }

    private fun unzipStrippingRoot(zip: File, target: File) {
        val root = target.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val rel = e.name.substringAfter('/', "")
                if (rel.isEmpty()) continue
                val out = File(target, rel)
                // Zip-slip guard: never write outside the model folder.
                if (!out.canonicalPath.startsWith(root)) error("bad zip entry")
                if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { zin.copyTo(it) } }
            }
        }
    }

    companion object {
        const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        const val MODEL_BYTES = 41_205_931L
        /** SHA-256 of [MODEL_URL] (`shasum -a 256`, checked against [MODEL_BYTES] when pinned). */
        const val MODEL_SHA256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
        const val MODEL_MB = 41

        /**
         * Copies [input] to [out] and returns the SHA-256 (lower-case hex) of what was copied. Stops with an error as
         * soon as more than [limit] bytes arrive, so a wrong or hostile server can't fill the phone's storage.
         */
        internal fun copyVerified(input: InputStream, out: OutputStream, limit: Long = MODEL_BYTES, onProgress: (Long) -> Unit = {}): String {
            val sha = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                done += n
                if (done > limit) error("download larger than expected")
                sha.update(buf, 0, n)
                out.write(buf, 0, n)
                onProgress(done)
            }
            return sha.digest().joinToString("") { "%02x".format(it) }
        }

        @Volatile private var instance: VoskModelStore? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: VoskModelStore(context.applicationContext).also { instance = it }
        }
    }
}
