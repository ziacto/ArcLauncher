package dev.arc.launcher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dev.arc.launcher.data.agent.AgentController
import dev.arc.launcher.data.agent.AgentState
import dev.arc.launcher.data.agent.AgentSettings
import dev.arc.launcher.data.agent.AndroidExecutor
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.voice.VoiceService
import dev.arc.launcher.ui.agent.AgentOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/**
 * ARC's single accessibility service. It locks the screen on a home-screen double-tap, and, only when the
 * user turns on the Andy Agent, lets Andy read the screen for a request they made: guide mode (Andy points at
 * the next step and the user taps), "What is this?" explanations and the voice mouse (each click is one spoken
 * command). In the Play build ([BuildFlags.AUTONOMOUS_AGENT] false) the model never taps for the user ([dev.arc.launcher.data.agent.Autonomy]).
 * One service means the user grants accessibility once.
 */
class LockService : AccessibilityService() {
    private var executor: AndroidExecutor? = null
    private var overlay: AgentOverlay? = null
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // The full event set / flags from lock_service.xml, captured once so a session restores exactly what was declared.
    private var fullEventTypes = 0
    private var fullFlags = 0
    private var listening = true
    @Volatile private var guideActive = false

    override fun onServiceConnected() {
        instance = this
        executor = AndroidExecutor(this)
        overlay = AgentOverlay(this)
        serviceInfo?.let { fullEventTypes = it.eventTypes; fullFlags = it.flags }
        // Idle most of the time: subscribe to the screen only while a session needs it (see applyListening).
        scope.launch {
            AgentController.state.collect { s ->
                guideActive = (s as? AgentState.Running)?.guide == true
                applyListening()
            }
        }
        // Hands-free after a reboot with no tap: a bound accessibility service may start a microphone FGS from
        // the background (Android 14+ refuses it from BOOT_COMPLETED). Off in the Play build (BuildFlags): there the
        // BootReceiver's tap-to-start notification brings voice back. No-op unless a wake-word mode is on.
        if (BuildFlags.VOICE_START_VIA_ACCESSIBILITY) VoiceService.ensureRunning(this)
    }

    private fun sessionActive() = AgentController.isRunning || AgentController.mouseOn || AgentController.isExplaining ||
        AgentController.state.value.let { it !is AgentState.Idle && it !is AgentState.Done && it !is AgentState.Error }

    /**
     * With no agent / explain / guide / voice-mouse session the service asks for no events at all and drops the key
     * filter and not-important views (every app event otherwise crosses into this process, and the framework pays
     * to include not-important views on every query). A session restores the full declared set. The double-tap
     * lock and global actions need neither.
     */
    private val recheck = Runnable { applyListening() }
    private fun applyListening() {
        val want = sessionActive()
        main.removeCallbacks(recheck)
        if (want != listening) {
            val info = serviceInfo ?: return
            if (want) {
                info.eventTypes = fullEventTypes
                info.flags = fullFlags
            } else {
                info.eventTypes = 0
                info.flags = fullFlags and
                    (AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS).inv()
            }
            runCatching { serviceInfo = info }.onSuccess { listening = want }
        }
        // The voice mouse has no state flow: while listening, keep checking so a mouse-off is noticed within seconds.
        if (listening) main.postDelayed(recheck, 5_000L)
    }

    /** A session may be starting (the executor was just asked for): re-evaluate now and once it has had time to begin. */
    private fun pokeListening() {
        main.post(recheck)
        main.postDelayed(recheck, 500L)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        clear()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clear()
        super.onDestroy()
    }

    private fun clear() {
        if (AgentController.isRunning) AgentController.cancel()
        overlay?.end()
        scope.coroutineContext.cancelChildren()
        main.removeCallbacks(recheck)
        instance = null
        executor = null
        overlay = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events only matter while a task runs: settling after actions, and guide mode's "did they tap it?".
        if (event == null || !AgentController.isRunning) return
        executor?.onEvent()
        // The source node is an IPC round trip; only guide mode's tap check reads it, and only for clicks.
        val type = event.eventType
        val wantSource = guideActive && (type == AccessibilityEvent.TYPE_VIEW_CLICKED || type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED)
        val src = if (!wantSource) null else event.source?.let { n -> Rect().also { n.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) } }
        AgentController.onEvent(type, src)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) AgentController.onBackKey()
        return false // observe only; never swallow keys
    }

    override fun onInterrupt() {
        if (AgentController.isRunning) AgentController.cancel()
    }

    companion object {
        @Volatile
        private var instance: LockService? = null

        /** GLOBAL_ACTION_LOCK_SCREEN exists from Android 9. */
        val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

        /** Locks the screen; false when the service isn't enabled (or the OS is too old). */
        fun lock(): Boolean {
            if (!supported) return false
            return instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false
        }

        /** Any AccessibilityService global action (screenshot, quick settings…); false when the service isn't bound. */
        fun globalAction(action: Int): Boolean = instance?.performGlobalAction(action) ?: false

        /** The agent's executor, only when the service is connected AND the user enabled the agent. */
        fun agentExecutor(): AndroidExecutor? = instance?.let { s ->
            s.executor.takeIf { AgentSettings.get(s).enabled.value }?.also { s.pokeListening() }
        }

        fun agentOverlay(): AgentOverlay? = instance?.overlay

        /** The bound service, for TYPE_ACCESSIBILITY_OVERLAY windows owned by other UI (e.g. the floating speech controls); null when not connected. */
        fun overlayHost(): AccessibilityService? = instance

        /** The service is bound right now (enabled AND connected). */
        val isConnected get() = instance != null

        fun isEnabled(ctx: Context): Boolean {
            val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(ctx, LockService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
