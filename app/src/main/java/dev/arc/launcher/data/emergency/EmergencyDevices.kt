package dev.arc.launcher.data.emergency

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** The rear flash as a torch, steady or blinking SOS. setTorchMode needs no CAMERA permission. */
class Torch(context: Context) {
    private val cm = context.applicationContext.getSystemService(CameraManager::class.java)
    private val cameraId: String? = runCatching {
        cm?.cameraIdList?.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    val available get() = cameraId != null

    enum class Mode { OFF, ON, SOS }

    private val _mode = MutableStateFlow(Mode.OFF)
    val mode: StateFlow<Mode> = _mode
    private var strobe: Job? = null

    private fun set(on: Boolean) = runCatching { cameraId?.let { cm?.setTorchMode(it, on) } }.isSuccess

    fun setMode(scope: CoroutineScope, m: Mode) {
        strobe?.cancel()
        strobe = null
        _mode.value = m
        when (m) {
            Mode.OFF -> set(false)
            Mode.ON -> if (!set(true)) _mode.value = Mode.OFF
            Mode.SOS -> strobe = scope.launch(Dispatchers.Default) {
                val pattern = SosMorse.pattern()
                try {
                    while (isActive) pattern.forEachIndexed { i, ms ->
                        set(i % 2 == 0)
                        delay(ms)
                    }
                } finally {
                    set(false)
                }
            }
        }
    }

    fun off() {
        strobe?.cancel()
        strobe = null
        _mode.value = Mode.OFF
        set(false)
    }
}

/** A loud two-tone alarm at full media volume; [stop] restores the previous volume. */
class Siren(context: Context) {
    private val am = context.applicationContext.getSystemService(AudioManager::class.java)
    private var track: AudioTrack? = null
    private var savedVolume = -1

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing

    fun start() {
        if (track != null) return
        val pcm = SirenTone.pcm()
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SirenTone.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
                .also {
                    it.write(pcm, 0, pcm.size)
                    it.setLoopPoints(0, pcm.size, -1)
                }
        }.getOrNull() ?: return
        runCatching {
            am?.let {
                savedVolume = it.getStreamVolume(AudioManager.STREAM_MUSIC)
                it.setStreamVolume(AudioManager.STREAM_MUSIC, it.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
            }
        }
        track = t
        runCatching { t.play() }
        _playing.value = true
    }

    fun stop() {
        track?.let { t -> runCatching { t.stop() }; t.release() }
        track = null
        if (savedVolume >= 0) runCatching { am?.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0) }
        savedVolume = -1
        _playing.value = false
    }
}

/** A best-effort location fix, only when the user has granted location. Never asks by itself. */
object EmergencyLocation {
    /** Precise + approximate: only the emergency "share my location" SMS asks for this, in context. */
    val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Approximate only (Play minimum scope): Nearby help, local news and weather never need a precise fix. */
    val APPROXIMATE = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun granted(context: Context) = PERMISSIONS.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /** Whether this build declares the location permissions at all (a runtime request can only succeed if it does). */
    fun declared(context: Context): Boolean = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        info.requestedPermissions.orEmpty().any { it in PERMISSIONS }
    }.getOrDefault(false)

    /** A recent cached fix (≤ 10 min) if there is one, else a fresh fix within [timeoutMs]; null without permission. */
    @SuppressLint("MissingPermission")
    suspend fun fix(context: Context, timeoutMs: Long = 20_000): Location? {
        if (!granted(context)) return null
        dev.arc.launcher.data.guard.PrivacyLog.recordLocation(context) // privacy dashboard: a count only
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        val recent = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 10 * 60 * 1_000_000_000L }
            .minByOrNull { it.accuracy }
        if (recent != null) return recent
        val precise = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val order = if (precise) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
        else listOf(LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER)
        val provider = order
            .firstOrNull { it in providers } ?: providers.firstOrNull() ?: return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val signal = android.os.CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        lm.getCurrentLocation(provider, signal, ContextCompat.getMainExecutor(context)) { if (cont.isActive) cont.resume(it) }
                    } else {
                        @Suppress("DEPRECATION")
                        lm.requestSingleUpdate(provider, { if (cont.isActive) cont.resume(it) }, Looper.getMainLooper())
                    }
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        } ?: providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }
}

/** Links to the phone's own emergency features when it has them (Pixel Safety, Samsung SOS, Android 12+ settings). */
object SystemSos {
    private val candidates: List<() -> Intent> = listOf(
        // Android 12+: Settings › Safety & emergency › Emergency SOS.
        { Intent("android.settings.EMERGENCY_GESTURE_SETTINGS") },
        // Emergency information / assistance screen (OEM-provided where present).
        { Intent("android.telephony.action.EMERGENCY_ASSISTANCE") },
        // Pixel "Personal Safety" app.
        { Intent(Intent.ACTION_MAIN).setPackage("com.google.android.apps.safetyhub").addCategory(Intent.CATEGORY_LAUNCHER) },
        // Android 13+ Safety Center.
        { Intent("android.settings.SAFETY_CENTER") },
    )

    /** Opens the first of the system's emergency screens that exists; false if none could open. */
    fun open(context: Context): Boolean = candidates.any { make ->
        runCatching { context.startActivity(make().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}

/** Keeps device-touching helpers process-wide so leaving the screen can stop everything in one place. */
object EmergencyKit {
    @Volatile private var torch: Torch? = null
    @Volatile private var siren: Siren? = null
    fun torch(context: Context) = torch ?: Torch(context).also { torch = it }
    fun siren(context: Context) = siren ?: Siren(context).also { siren = it }

    fun stopAll() {
        torch?.off()
        siren?.stop()
    }
}
