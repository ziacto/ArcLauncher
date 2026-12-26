package dev.arc.launcher.data.voice

import dev.arc.launcher.data.ai.MUSE_NAME
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.app.KeyguardManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.arc.launcher.MainActivity
import dev.arc.launcher.data.ai.MuseHost
import dev.arc.launcher.data.ai.MusePhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hands-free Muse. A microphone foreground service: 16 kHz mono frames → energy VAD → offline wake word
 * (Vosk) → the Muse's recogniser and AI → spoken reply → optional follow-up. The wake word runs on the device;
 * after it, the Muse's recogniser is on-device where Android offers it, otherwise the phone's speech service, which
 * may process audio online (see [SpeechPrivacy]). Only recognised text goes to the user's own AI.
 *
 * Android 11+ only lets a microphone FGS hear anything when it starts while the app is in the foreground
 * (Android 14+ refuses to start it at all otherwise, including from BOOT_COMPLETED). [ensureRunning] is called
 * from the activity, from settings, and from [dev.arc.launcher.LockService] when it connects: a bound
 * accessibility service counts as foreground (the system binds it with BIND_INCLUDE_CAPABILITIES), which is how
 * hands-free starts after a reboot with no tap. Otherwise [BootReceiver] posts a tap-to-start notification.
 */
class VoiceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settings by lazy { VoiceSettings.get(this) }
    private val models by lazy { VoskModelStore.get(this) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    private var captureJob: Job? = null
    private var engine: WakeWordEngine? = null
    private var enginePhrase = ""
    @Volatile private var ourSessionId = -1
    @Volatile private var micBusyElsewhere = false

    private var userPaused = false
    private var batteryPct = 100
    private var charging = false
    private var screenOn = true
    private var lastState: ListenState? = null
    private var lastPhase = MusePhase.Idle
    private var lastPending = false

    private lateinit var conversation: Conversation

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        conversation = Conversation(MuseIo(), continuous = { settings.continuous.value }, onEnded = { evaluate() })
        VoiceHooks.conversation = conversation
        // Deleting the model must first stop the recogniser that runs on it (see VoskModelStore.delete).
        models.stopEngines = { onStopped -> Handler(Looper.getMainLooper()).post { stopCapture(closeEngine = true, onClosed = onStopped) } }
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        ContextCompat.registerReceiver(this, systemReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        audio.registerAudioRecordingCallback(recordingCallback, Handler(Looper.getMainLooper()))
        // Settings changes, Muse phases, follow-up timeouts and call state are all checked here.
        scope.launch {
            while (isActive) {
                observeMuse()
                conversation.tick()
                evaluate()
                delay(500)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> userPaused = true
            ACTION_RESUME -> userPaused = false
            ACTION_TURN_OFF -> { settings.setMode(VoiceMode.OFF); stopSelf(); return START_NOT_STICKY }
        }
        val ok = runCatching {
            val n = notification(VoiceHooks.listenState.value)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        }.isSuccess
        // Android 14+ refuses a microphone FGS started from the background: give up quietly; ARC retries when visible.
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        evaluate()
        return START_STICKY
    }

    override fun onDestroy() {
        if (models.stopEngines != null) models.stopEngines = null
        stopCapture(closeEngine = true)
        tone?.release(); tone = null
        conversation.end()
        VoiceHooks.conversation = null
        VoiceHooks.publish(ListenState.OFF)
        runCatching { unregisterReceiver(systemReceiver) }
        audio.unregisterAudioRecordingCallback(recordingCallback)
        scope.cancel()
        super.onDestroy()
    }

    // ---- Policy -----------------------------------------------------------------------------------

    private fun conditions() = VoiceConditions(
        mode = settings.mode.value,
        micPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        modelReady = models.isReady,
        arcVisible = VoiceHooks.arcVisible.value,
        unlocked = !getSystemService(KeyguardManager::class.java).isKeyguardLocked,
        screenOn = screenOn,
        charging = charging,
        batteryPct = batteryPct,
        lowBatteryPause = settings.lowBatteryPause.value,
        micBusyElsewhere = micBusyElsewhere,
        inCall = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION,
        userPaused = userPaused,
        conversationActive = conversation.active,
    )

    private fun evaluate() {
        if (!settings.mode.value.usesWakeWord) { stopSelf(); return }
        val c = conditions()
        val state = VoicePolicy.decide(c)
        // Barge-in: while the Muse speaks, the mic is free, so the wake word may interrupt it.
        val bargeIn = state == ListenState.CONVERSATION && settings.bargeIn.value && lastPhase == MusePhase.Speaking &&
            VoicePolicy.decide(c.copy(conversationActive = false)).listening
        // A new wake phrase: the engine built for the old one is closed (after its capture loop ends) and rebuilt.
        if (engine != null && enginePhrase != settings.phrase.value) stopCapture(closeEngine = true)
        if (state.listening || bargeIn) startCapture() else stopCapture()
        VoiceHooks.publish(state)
        if (state != lastState) {
            lastState = state
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(state))
        }
    }

    // ---- Capture ----------------------------------------------------------------------------------

    @SuppressLint("MissingPermission") // checked in conditions() before capture starts
    private fun startCapture() {
        if (captureJob?.isActive == true) return
        dev.arc.launcher.data.guard.PrivacyLog.recordMic(this) // privacy dashboard: a count only
        captureJob = scope.launch {
            val phrase = settings.phrase.value
            val eng = withContext(Dispatchers.Default) {
                if (engine == null || enginePhrase != phrase) {
                    engine?.close()
                    engine = models.load()?.let { VoskWakeWord(it, phrase) }
                    enginePhrase = phrase
                }
                engine
            } ?: return@launch
            val hit = withContext(Dispatchers.Default) { captureUntilWake(eng) }
            if (hit) onWake()
        }
    }

    /**
     * Ends the capture loop. With [closeEngine] the recogniser is closed too, but only once the loop has really
     * stopped feeding it (the job's completion; at once when nothing runs), then [onClosed] is called.
     */
    private fun stopCapture(closeEngine: Boolean = false, onClosed: (() -> Unit)? = null) {
        val job = captureJob
        job?.cancel()
        captureJob = null
        VoiceHooks.wakeLevel.value = 0f
        if (!closeEngine) return
        val eng = engine
        engine = null
        enginePhrase = ""
        val close = { eng?.let { e -> runCatching { e.close() } }; onClosed?.invoke(); Unit }
        if (job == null || job.isCompleted) close() else job.invokeOnCompletion { close() }
    }

    /** Reads 80 ms frames until the phrase is heard or the job is cancelled. Releases the mic either way. */
    @SuppressLint("MissingPermission")
    private suspend fun captureUntilWake(eng: WakeWordEngine): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, FRAME_SAMPLES * 4))
        }.getOrNull() ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return false }
        ourSessionId = record.audioSessionId
        val pipeline = WakePipeline(eng)
        val frame = ShortArray(FRAME_SAMPLES)
        return try {
            record.startRecording()
            var hit = false
            while (kotlinx.coroutines.currentCoroutineContext().isActive && !hit) {
                val n = record.read(frame, 0, frame.size)
                if (n <= 0) break
                hit = pipeline.feed(frame, n)
                VoiceHooks.wakeLevel.value = pipeline.level
            }
            hit
        } finally {
            runCatching { record.stop() }
            record.release()
            ourSessionId = -1
            VoiceHooks.wakeLevel.value = 0f
        }
    }

    private fun onWake() {
        VoiceHooks.wakeCount.value++
        captureJob = null
        // No UI needed: after a reboot or with another launcher in front, the host builds the Muse headless.
        // onWake runs on the main thread (captureJob resumes on scope's Main dispatcher), as the Muse requires.
        if (VoiceHooks.muse == null) MuseHost.get(this)
        if (conversation.active) conversation.onBargeIn() else conversation.onWake()
        evaluate()
    }

    // ---- Muse --------------------------------------------------------------------------------------

    private fun observeMuse() {
        val ui = VoiceHooks.muse?.ui?.value ?: return
        val pending = ui.pending != null || VoiceHooks.agentAwaitingConfirm()
        if (ui.phase != lastPhase || pending != lastPending) {
            lastPhase = ui.phase
            lastPending = pending
            conversation.onPhase(ui.phase, pending)
        }
    }

    private inner class MuseIo : ConversationIo {
        override fun startListening() { VoiceHooks.muse?.startListening() }
        override fun stopListening() { VoiceHooks.muse?.stopListening() }
        override fun say(text: String) { VoiceHooks.muse?.say(text) }
        override fun cancelAll() { VoiceHooks.agentCancel?.invoke(); VoiceHooks.muse?.cancel() }
        override fun confirm(approved: Boolean) {
            if (VoiceHooks.agentAwaitingConfirm()) VoiceHooks.agentConfirm?.invoke(approved) else VoiceHooks.muse?.confirm(approved)
        }
        override fun cue() = this@VoiceService.cue()
        override fun now() = SystemClock.elapsedRealtime()
        override fun willSpeak() = VoiceHooks.muse?.speaksAnswers ?: false
    }

    /** One tone generator for the service's life (each one holds an audio track); released in [onDestroy]. */
    private var tone: ToneGenerator? = null

    private fun cue() {
        runCatching {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60).also { tone = it }
            t.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
        }
        val v = getSystemService(Vibrator::class.java)
        if (v?.hasVibrator() == true) v.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    // ---- System signals -----------------------------------------------------------------------------

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    if (level >= 0) batteryPct = level * 100 / scale
                    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                    charging = plugged != 0
                }
                Intent.ACTION_SCREEN_OFF -> screenOn = false
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> screenOn = true
            }
            evaluate()
        }
    }

    /** Pause while any OTHER app records (voice notes, calls, camera video). */
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
            micBusyElsewhere = configs.any { cfg ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cfg.clientAudioSessionId != ourSessionId else ourSessionId == -1
            }
            evaluate()
        }
    }

    // ---- Notification -------------------------------------------------------------------------------

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "$MUSE_NAME voice", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while $MUSE_NAME listens for its wake phrase"
                setShowBadge(false)
            })
        }
    }

    private fun notification(state: ListenState): Notification {
        val phrase = settings.phrase.value
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun action(a: String) = PendingIntent.getService(this, a.hashCode(), Intent(this, VoiceService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (state.listening) "$MUSE_NAME is listening for \"$phrase\"" else "$MUSE_NAME voice")
            .setContentText(if (state.listening) SpeechPrivacy.NOTIFICATION_LINE else state.label)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .addAction(0, if (userPaused) "Resume" else "Pause", action(if (userPaused) ACTION_RESUME else ACTION_PAUSE))
            .addAction(0, "Turn off", action(ACTION_TURN_OFF))
            .build()
    }

    companion object {
        private const val CHANNEL = "muse_voice"
        /** Shared with [BootReceiver]'s tap-to-start notice, so the running service replaces it. */
        internal const val NOTIF_ID = 4711
        private const val ACTION_PAUSE = "dev.arc.launcher.voice.PAUSE"
        private const val ACTION_RESUME = "dev.arc.launcher.voice.RESUME"
        private const val ACTION_TURN_OFF = "dev.arc.launcher.voice.OFF"

        /**
         * Start (or refresh) the service when a wake-word mode is on. Call while ARC is visible
         * (activity onResume) or right after the user changes voice settings.
         */
        fun ensureRunning(context: Context) {
            val s = VoiceSettings.get(context)
            if (!s.mode.value.usesWakeWord) return stop(context)
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, VoiceService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VoiceService::class.java))
        }
    }
}
