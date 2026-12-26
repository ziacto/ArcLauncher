package dev.arc.launcher.data.agent

import dev.arc.launcher.data.ai.MUSE_NAME
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import android.view.accessibility.AccessibilityEvent
import dev.arc.launcher.LockService
import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface AgentState {
    data object Idle : AgentState
    data class Running(val step: Int, val status: String, val goal: String, val guide: Boolean) : AgentState
    data class AwaitingConfirm(val description: String) : AgentState
    data class AwaitingAnswer(val question: String) : AgentState
    /** Paused for the user to do a step only they may do (password, code, captcha, PIN); [message] is policy-built. */
    data class TakingOver(val message: String) : AgentState
    /** [spoken]: already said aloud while it ran (screen explanations), so the Muse shows it without repeating it. */
    data class Done(val summary: String, val spoken: Boolean = false) : AgentState
    data class Error(val message: String) : AgentState
}

/**
 * The one entry point for phone tasks: the Muse's `run_task` tool, the voice agent and the UI all go
 * through here. Holds the state, the stop/confirm/answer hooks, and bridges the runner to the overlay.
 */
object AgentController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<AgentState>(AgentState.Idle)
    val state: StateFlow<AgentState> = _state

    private var job: Job? = null
    private var pendingConfirm: CompletableDeferred<Boolean>? = null
    private var pendingAnswer: CompletableDeferred<String?>? = null
    private var pendingTakeOver: CompletableDeferred<Boolean>? = null
    private var guideWait: GuideWait? = null
    private var lastBackAt = 0L

    val isRunning get() = job?.isActive == true

    /** Said when something would operate the phone while it's locked. */
    const val LOCKED = "Unlock the phone first; I don't control it while it's locked."

    /** The decrypted provider key, kept for a minute: a Keystore decrypt on the main thread per task start is slow. */
    private var keyCache: Triple<ProviderKind, Long, String?>? = null
    private const val KEY_CACHE_MS = 60_000L

    private fun apiKey(context: Context, provider: ProviderKind): String? {
        val now = SystemClock.elapsedRealtime()
        keyCache?.takeIf { it.first == provider && now - it.second < KEY_CACHE_MS }?.let { return it.third }
        return SecureStore(context).get(provider).also { keyCache = Triple(provider, now, it) }
    }

    /**
     * Screen off or keyguard up. Andy never operates a locked phone: whoever is holding it (or a voice nearby)
     * isn't necessarily the owner, and the lock screen shows other people's notifications.
     */
    fun isLocked(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        val km = context.getSystemService(KeyguardManager::class.java)
        return pm?.isInteractive == false || km?.isKeyguardLocked == true
    }

    @Volatile private var lockWatch = false

    /** Registers (once) for screen-off, which stops everything via [onLocked]. Called from every entry point. */
    fun watchLock(context: Context) {
        if (lockWatch) return
        synchronized(this) {
            if (lockWatch) return
            lockWatch = true
            runCatching {
                ContextCompat.registerReceiver(context.applicationContext, object : BroadcastReceiver() {
                    override fun onReceive(c: Context, intent: Intent) { if (intent.action == Intent.ACTION_SCREEN_OFF) onLocked() }
                }, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
            }.onFailure { lockWatch = false }
        }
    }

    /** The phone locked or the screen went off: cancel any task, drop the voice mouse and end the hands-free conversation. */
    fun onLocked() {
        if (isRunning || mouseOn || isExplaining) cancel()
        mouseOn = false
        dev.arc.launcher.data.voice.VoiceHooks.conversation?.onLocked()
    }

    /** Why a task can't start right now, or null when it can. */
    fun blocker(context: Context): String? {
        watchLock(context)
        if (isLocked(context)) return LOCKED
        val settings = AgentSettings.get(context)
        if (!settings.enabled.value) return "$MUSE_NAME Agent is off. Turn it on in AI & $MUSE_NAME → Agent."
        if (LockService.agentExecutor() == null) return "ARC's accessibility service isn't enabled. Turn it on in Android's Accessibility settings."
        val config = AiSettings.get(context).config.value
        if (config.provider == ProviderKind.NONE) return "No AI is set up yet. Open AI & $MUSE_NAME to connect one."
        return null
    }

    /** Starts [goal]. [guide] null = the user's guide-mode setting. Returns an error message, or null when started. */
    fun start(context: Context, goal: String, guide: Boolean? = null): String? {
        blocker(context)?.let { _state.value = AgentState.Error(it); return it }
        val executor = LockService.agentExecutor() ?: return "Accessibility service unavailable."
        val settings = AgentSettings.get(context)
        val config = AiSettings.get(context).config.value
        val key = apiKey(context, config.provider)
        val client = try {
            LlmClient.create(config, key)
        } catch (e: AiError) {
            _state.value = AgentState.Error(e.message.orEmpty()); return e.message
        }
        // The Play build never lets the model tap for the user: every task is guided (Autonomy, BuildFlags).
        val useGuide = Autonomy.guide(guide ?: settings.guide.value)
        val policy = AgentPolicy(
            blocklist = settings.blocklist.value,
            alwaysConfirm = settings.alwaysConfirm.value,
            vision = settings.vision.value,
            supportsVision = config.supportsVision,
            hideNotifications = config.neverSendNotifications,
            guide = useGuide,
        )
        cancel()
        _state.value = AgentState.Running(0, if (useGuide) "Let me show you…" else "Starting…", goal, useGuide)
        overlay()?.begin()
        job = scope.launch {
            val outcome = try {
                AgentRunner(client, executor, ui(goal, useGuide), policy).run(goal)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiError) {
                AgentOutcome.Failed(e.message.orEmpty())
            } catch (e: Exception) {
                AgentOutcome.Failed("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
            }
            _state.value = when (outcome) {
                is AgentOutcome.Done -> AgentState.Done(outcome.summary)
                is AgentOutcome.Failed -> AgentState.Error(outcome.reason)
            }
            dev.arc.launcher.data.voice.Earcons.play(
                if (outcome is AgentOutcome.Done) dev.arc.launcher.data.voice.Earcons.Kind.DONE else dev.arc.launcher.data.voice.Earcons.Kind.ERROR
            )
            overlay()?.finish((outcome as? AgentOutcome.Done)?.summary ?: (outcome as AgentOutcome.Failed).reason)
        }
        return null
    }

    /** STOP button, the user saying "stop", Back twice quickly. */
    fun cancel() {
        if (mouseOn) mouseOn = false
        job?.cancel()
        job = null
        pendingConfirm?.complete(false)
        pendingAnswer?.complete(null)
        pendingTakeOver?.complete(false)
        guideWait?.result?.complete(false)
        if (_state.value !is AgentState.Done && _state.value !is AgentState.Error) _state.value = AgentState.Idle
        overlay()?.end()
    }

    fun confirm(approved: Boolean) {
        pendingConfirm?.complete(approved)
    }

    /** Whether the agent is paused for the user to enter a password / code / PIN themselves. */
    val isTakingOver get() = pendingTakeOver?.isActive == true

    /**
     * The user finished their part of a take-over ("continue" by voice, or the Continue button): Andy carries on.
     * Returns false when nothing was waiting.
     */
    fun resumeTakeOver(): Boolean {
        val d = pendingTakeOver?.takeIf { it.isActive } ?: return false
        return d.complete(true)
    }

    /** Answer to an ask_user question (voice agent, Muse card or overlay). */
    fun answer(text: String?) {
        pendingAnswer?.complete(text)
    }

    /** Clears a finished/failed state back to idle (e.g. after the UI showed it). */
    fun acknowledge() {
        if (!isRunning) _state.value = AgentState.Idle
    }

    private var lastInstant: AgentAction? = null

    /** Voice mouse: on, and where the pointer is in screen pixels. */
    @Volatile var mouseOn = false
        private set
    private var mouseX = 0f
    private var mouseY = 0f

    /** The voice-mouse command [text] asks for, or null when it isn't one or the phone can't be controlled now. */
    fun mouseCommand(text: String): MouseCommand? {
        if (isRunning || LockService.agentExecutor() == null) return null
        return VoiceMouse.parse(text, mouseOn)
    }

    /**
     * Carries out a voice-mouse command with no model call. Returns the line to show. Each click is one direct user
     * command (like Voice Access), so it runs under [UserCommand]; nothing is chained after it.
     */
    suspend fun runMouse(context: Context, cmd: MouseCommand): String = withContext(UserCommand) { mouse(context, cmd) }

    private suspend fun mouse(context: Context, cmd: MouseCommand): String {
        watchLock(context)
        if (cmd != MouseCommand.Off && isLocked(context)) { if (mouseOn) { mouseOn = false; overlay()?.end() }; return LOCKED }
        val executor = LockService.agentExecutor() ?: return "Turn on $MUSE_NAME Agent to use the voice mouse."
        val overlay = overlay()
        val screen = context.resources.displayMetrics.let { it.widthPixels.toFloat() to it.heightPixels.toFloat() }
        fun point(why: String) = SnapNode(-1, "point", why, emptyList(), Box(mouseX.toInt() - 1, mouseY.toInt() - 1, mouseX.toInt() + 1, mouseY.toInt() + 1), false, false, null, null)
        return when (cmd) {
            MouseCommand.On -> {
                mouseOn = true
                mouseX = screen.first / 2; mouseY = screen.second / 2
                overlay?.begin()
                overlay?.status("Voice mouse on")
                overlay?.moveTo(mouseX, mouseY, null)
                "Voice mouse on. Say up, down, left, right, move to a button, or click."
            }
            MouseCommand.Off -> {
                mouseOn = false
                overlay?.end()
                "Voice mouse off."
            }
            is MouseCommand.Move -> {
                val step = screen.first
                mouseX = (mouseX + cmd.dx * step).coerceIn(0f, screen.first - 1)
                mouseY = (mouseY + cmd.dy * step).coerceIn(0f, screen.second - 1)
                val word = when {
                    cmd.dy < 0 -> "Up"; cmd.dy > 0 -> "Down"; cmd.dx < 0 -> "Left"; else -> "Right"
                }
                overlay?.status(word)
                overlay?.moveTo(mouseX, mouseY, null)
                word
            }
            is MouseCommand.MoveTo -> {
                // Only what's actually on screen; if it's further down the list, scroll it into view first.
                val want = cmd.label.lowercase()
                var hit: SnapNode? = null
                for (attempt in 0..3) {
                    val visible = executor.snapshot().nodes.filter {
                        it.bounds.centerY in 1 until screen.second.toInt() && it.bounds.centerX in 1 until screen.first.toInt()
                    }
                    hit = visible.firstOrNull { it.label.lowercase() == want } ?: visible.firstOrNull { it.label.lowercase().contains(want) }
                    if (hit != null || attempt == 3) break
                    overlay?.status("Looking for ${cmd.label}")
                    runCatching { executor.perform(AgentAction.Scroll(null, "down", "Scroll"), null); executor.settle() }
                }
                val found = hit ?: return "I can't see ${cmd.label} on the screen."
                mouseX = found.bounds.centerX.toFloat(); mouseY = found.bounds.centerY.toFloat()
                val name = found.label.substringBefore('\n').take(40)
                overlay?.status(name)
                overlay?.moveTo(mouseX, mouseY, found.bounds)
                name
            }
            MouseCommand.Click, MouseCommand.DoubleClick, MouseCommand.LongPress -> {
                // The same safety rules as any agent tap, judged on the element under the pointer right now.
                val settings = AgentSettings.get(context)
                val probe: AgentAction = if (cmd == MouseCommand.LongPress) AgentAction.LongPress(-1, "Long press") else AgentAction.Tap(-1, "Click")
                val fresh = runCatching { executor.snapshot() }.getOrNull()
                val (verdict, under) = SafetyPolicy.classifyPoint(
                    probe, mouseX.toInt(), mouseY.toInt(), fresh, settings.blocklist.value, settings.alwaysConfirm.value,
                )
                val related = under?.let { listOfNotNull(executor.clickTarget(it)) }.orEmpty()
                val v = if (verdict is Verdict.Allow && related.isNotEmpty()) {
                    SafetyPolicy.classify(probe, under, fresh, settings.blocklist.value, settings.alwaysConfirm.value, related = related)
                } else verdict
                when (v) {
                    is Verdict.Block -> return v.reason
                    is Verdict.Refuse -> return v.reason
                    is Verdict.Confirm -> {
                        val text = SafetyPolicy.describe(probe, under, v.reason, fresh, fresh?.packageName?.let(executor::appLabel), related)
                        if (!ui("Click", guide = false).confirm(text)) return "Okay, I won't."
                        // The user said yes to what was under the pointer then; while they decided the screen may have
                        // changed (a dialog closed, a list scrolled), so judge it again and only click the same thing.
                        val again = runCatching { executor.snapshot() }.getOrNull()
                        val (v2, under2) = SafetyPolicy.classifyPoint(probe, mouseX.toInt(), mouseY.toInt(), again, settings.blocklist.value, settings.alwaysConfirm.value)
                        val related2 = under2?.let { listOfNotNull(executor.clickTarget(it)) }.orEmpty()
                        val judged = if (v2 is Verdict.Allow && related2.isNotEmpty()) {
                            SafetyPolicy.classify(probe, under2, again, settings.blocklist.value, settings.alwaysConfirm.value, related = related2)
                        } else v2
                        if (judged != v || under2?.label != under?.label) return "The screen changed while I waited; say click again if you still want it."
                    }
                    Verdict.Allow -> Unit
                }
                overlay?.pulse()
                overlay?.status(when (cmd) { MouseCommand.LongPress -> "Long press"; MouseCommand.DoubleClick -> "Double click"; else -> "Click" })
                try {
                    when (cmd) {
                        MouseCommand.LongPress -> executor.perform(AgentAction.LongPress(-1, "Long press"), point("Long press"))
                        else -> {
                            executor.perform(AgentAction.Tap(-1, "Click"), point("Click"))
                            if (cmd == MouseCommand.DoubleClick) { kotlinx.coroutines.delay(90); executor.perform(AgentAction.Tap(-1, "Click"), point("Click")) }
                        }
                    }
                    executor.settle()
                    when (cmd) { MouseCommand.LongPress -> "Long press"; MouseCommand.DoubleClick -> "Double click"; else -> "Click" }
                } catch (e: AgentFailure) {
                    e.message.orEmpty()
                }
            }
        }
    }

    /** True while [explain] is talking the user through the screen; the Muse stays quiet meanwhile. */
    @Volatile var isExplaining = false
        private set

    /**
     * "What is this?": explains the screen of the app behind Andy aloud, moving the pointer to each part it
     * describes. [speak] says one sentence and returns when it has finished. Returns an error, or null when started.
     */
    fun explain(context: Context, question: String, speak: suspend (String) -> Unit): String? {
        blocker(context)?.let { return it }
        val executor = LockService.agentExecutor() ?: return "Accessibility service unavailable."
        val settings = AgentSettings.get(context)
        val config = AiSettings.get(context).config.value
        val client = try {
            LlmClient.create(config, apiKey(context, config.provider))
        } catch (e: AiError) {
            return e.message
        }
        cancel()
        isExplaining = true
        _state.value = AgentState.Running(0, "Looking at the screen…", question, guide = false)
        overlay()?.begin()
        overlay()?.status("Looking at the screen")
        job = scope.launch {
            // Screenshots need both a vision model and the user's Screenshot-fallback setting.
            val explainer = ScreenExplainer(
                client, executor, overlay(), settings.blocklist.value, config.supportsVision && settings.vision.value, speak,
                hideNotifications = config.neverSendNotifications,
            )
            _state.value = try {
                AgentState.Done(explainer.run(question).ifBlank { "Nothing to explain here." }, spoken = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiError) {
                AgentState.Error(e.message.orEmpty())
            } catch (e: Exception) {
                AgentState.Error("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                isExplaining = false
            }
            overlay()?.finish("Explained")
        }
        job?.invokeOnCompletion { isExplaining = false }
        return null
    }

    /**
     * The instant command [text] asks for ("scroll down", "go back", "open WhatsApp"), or null when it isn't
     * one, a task is already running, or the agent can't act right now; the caller then asks the Muse.
     */
    fun instant(text: String): AgentAction? {
        if (isRunning) return null
        val action = InstantCommands.parse(text, lastInstant) ?: return null
        // Phone questions and switches don't operate the screen, so they work even with the agent off.
        if (action is AgentAction.Device) return action
        val executor = LockService.agentExecutor() ?: return null
        if (action is AgentAction.OpenApp && executor.resolveApp(action.name) == null) return null
        return action
    }

    /**
     * Shows a finished direct action (calendar event, alarm…) on the overlay pill, "✓ Added 'Lunch' · Fri 25 Dec 1–2 PM",
     * so the user sees what Andy did without any app opening. Skipped while a task owns the overlay.
     */
    fun showDone(text: String) {
        if (isRunning) return
        overlay()?.let { it.begin(); it.finish(text) }
    }

    /**
     * A [DeviceCommand]: answered through Android's APIs, with the answer on the pill and said aloud. Never goes
     * through [SafetyPolicy]: it doesn't touch the app in front, so a banking app being open doesn't matter.
     */
    private suspend fun runDevice(context: Context, action: AgentAction.Device): String {
        // Time, date, battery, volume, torch and lock are fine from the lock screen (a bedside clock answers them too);
        // a screenshot would capture the lock screen's notifications, and radios and brightness are the owner's to change.
        watchLock(context)
        if (action.command in UNLOCKED_ONLY && isLocked(context)) return LOCKED
        val overlay = overlay()
        // A screenshot must not contain the pill; locking needs no pill at all.
        val showsPill = action.command != DeviceCommand.SCREENSHOT && action.command != DeviceCommand.LOCK
        if (showsPill) { overlay?.begin(); overlay?.status(action.why) }
        val reply = try {
            DirectActions.device(context, action.command)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DirectActions.Reply("That didn't work.", "That didn't work", ok = false)
        }
        if (reply.ok && action.command != DeviceCommand.LOCK) { overlay?.begin(); overlay?.finish(reply.pill) } else overlay?.end()
        lastInstant = action
        val muse = dev.arc.launcher.data.voice.VoiceHooks.muse
        if (reply.spoken.isNotBlank() && muse?.speaksAnswers == true) {
            // After the Muse has shown the line (it does so as soon as this returns), so its UI update can't cut the speech.
            android.os.Handler(android.os.Looper.getMainLooper()).post { muse.say(reply.spoken) }
        }
        return reply.spoken.ifBlank { reply.pill }
    }

    /** [runInstant] in the background, for callers that can't wait (the Muse's open_app tool). */
    fun launchInstant(context: Context, action: AgentAction) {
        scope.launch { runInstant(context, action) }
    }

    /**
     * Runs an [instant] action with no model call, through the same safety rules as the agent, and with the
     * same visible pointer and status pill, so the user always sees what Andy is doing. Returns what to show.
     * [fromUser] = the user spoke this exact command (rule-parsed, done once); false for a model's pick (open_app),
     * which [Autonomy] then limits to opening an app.
     */
    suspend fun runInstant(context: Context, action: AgentAction, fromUser: Boolean = true): String =
        if (fromUser) withContext(UserCommand) { instantNow(context, action) } else instantNow(context, action)

    /** One rule-parsed command the user spoke ("scroll down", "go back"): a direct user command, done once. */
    private suspend fun instantNow(context: Context, action: AgentAction): String {
        // Phone questions and switches (time, volume, torch) don't operate an app, so they still answer when locked.
        if (action is AgentAction.Device) return runDevice(context, action)
        watchLock(context)
        if (isLocked(context)) return LOCKED
        val executor = LockService.agentExecutor() ?: return "Turn on $MUSE_NAME Agent to control the phone by voice."
        val settings = AgentSettings.get(context)
        // An app the caller already picked (the Muse's open_app tool) is judged and opened as picked, never re-resolved.
        val resolved = (action as? AgentAction.OpenApp)?.let { a ->
            a.packageName?.let { p -> (executor.appLabel(p) ?: a.name) to p } ?: executor.resolveApp(a.name)
        }
        val launchPkg = resolved?.second
        val snap = executor.snapshot()
        when (val v = SafetyPolicy.classify(action, null, snap, settings.blocklist.value, settings.alwaysConfirm.value, launchPkg)) {
            is Verdict.Block -> return v.reason
            is Verdict.Refuse -> return v.reason
            is Verdict.Confirm -> {
                val label = resolved?.first ?: snap.packageName.takeIf { it.isNotBlank() }?.let(executor::appLabel)
                if (!ui(action.why, guide = false).confirm(SafetyPolicy.describe(action, null, v.reason, snap, label))) return "Okay, I won't."
            }
            Verdict.Allow -> Unit
        }
        val overlay = overlay()
        overlay?.begin()
        overlay?.status(action.why)
        return try {
            overlay?.pointAt(action, null, null)
            executor.perform(action, null).also { lastInstant = action; overlay?.finish(it.removeSuffix(".")) }
        } catch (e: AgentFailure) {
            overlay?.end()
            e.message.orEmpty()
        }
    }

    private fun overlay() = LockService.agentOverlay()

    /** "Tap Save" → "Tapping Save": reads naturally as a running commentary. */
    internal fun spokenStep(why: String): String {
        val verbs = mapOf(
            "tap" to "Tapping", "type" to "Typing", "open" to "Opening", "scroll" to "Scrolling", "choose" to "Choosing",
            "select" to "Selecting", "turn" to "Turning", "set" to "Setting", "search" to "Searching", "go" to "Going",
            "press" to "Pressing", "find" to "Finding", "confirm" to "Confirming", "save" to "Saving", "add" to "Adding",
        )
        val first = why.substringBefore(' ')
        val rest = why.substringAfter(' ', "")
        return verbs[first.lowercase()]?.let { if (rest.isEmpty()) it else "$it $rest" } ?: why
    }

    private fun ui(goal: String, guide: Boolean) = object : AgentUi {
        override fun status(step: Int, text: String) {
            _state.value = AgentState.Running(step, text, goal, guide)
            overlay()?.status(text)
            // Speak real steps ("Tap Save"), not the waiting states ("Thinking…").
            if (!text.endsWith("…")) dev.arc.launcher.data.voice.VoiceHooks.muse?.narrate(spokenStep(text))
        }

        override suspend fun preview(action: AgentAction, target: SnapNode?) {
            overlay()?.pointAt(action, target, hint = null)
            dev.arc.launcher.data.voice.Earcons.play(dev.arc.launcher.data.voice.Earcons.Kind.TICK)
        }

        // Each wait restores the card, the pending slot and the state in a finally: a cancelled task (STOP, screen
        // off) must not leave a confirm card up or a dangling pending deferred that a later tap would complete.
        override suspend fun confirm(description: String): Boolean {
            val d = CompletableDeferred<Boolean>()
            pendingConfirm = d
            val prev = _state.value
            _state.value = AgentState.AwaitingConfirm(description)
            overlay()?.showConfirm(description)
            try {
                // No answer within two minutes = no.
                return withTimeoutOrNull(120_000) { d.await() } ?: false
            } finally {
                if (pendingConfirm === d) pendingConfirm = null
                overlay()?.hideCard()
                if (_state.value is AgentState.AwaitingConfirm) _state.value = prev
            }
        }

        override suspend fun askUser(question: String): String? {
            val d = CompletableDeferred<String?>()
            pendingAnswer = d
            val prev = _state.value
            _state.value = AgentState.AwaitingAnswer(question)
            overlay()?.showQuestion(question)
            try {
                return withTimeoutOrNull(90_000) { d.await() }
            } finally {
                if (pendingAnswer === d) pendingAnswer = null
                overlay()?.hideCard()
                if (_state.value is AgentState.AwaitingAnswer) _state.value = prev
            }
        }

        override suspend fun takeOver(message: String): Boolean {
            val d = CompletableDeferred<Boolean>()
            pendingTakeOver = d
            val prev = _state.value
            _state.value = AgentState.TakingOver(message)
            overlay()?.showTakeOver(message)
            dev.arc.launcher.data.voice.Earcons.play(dev.arc.launcher.data.voice.Earcons.Kind.TICK)
            try {
                // The user types their secret meanwhile; nothing is read until they say continue. Three minutes, then stop.
                return withTimeoutOrNull(TAKE_OVER_MS) { d.await() } ?: false
            } finally {
                if (pendingTakeOver === d) pendingTakeOver = null
                overlay()?.hideCard()
                if (_state.value is AgentState.TakingOver) _state.value = prev
            }
        }

        override suspend fun guide(action: AgentAction, target: SnapNode?): Boolean {
            val wait = GuideWait(action, target?.bounds, CompletableDeferred())
            guideWait = wait
            overlay()?.pointAt(action, target, hint = action.why)
            try {
                return withTimeoutOrNull(60_000) { wait.result.await() } ?: false
            } finally {
                if (guideWait === wait) guideWait = null
                overlay()?.clearHint()
            }
        }
    }

    /** How long a take-over waits for "continue". */
    const val TAKE_OVER_MS = 180_000L

    /** Device commands that need the phone unlocked (the rest answer from the lock screen). */
    val UNLOCKED_ONLY = setOf(DeviceCommand.SCREENSHOT, DeviceCommand.WIFI, DeviceCommand.BLUETOOTH, DeviceCommand.BRIGHTNESS)

    private class GuideWait(val action: AgentAction, val target: Box?, val result: CompletableDeferred<Boolean>)

    /** Accessibility events from the service: guide-mode completion. */
    fun onEvent(type: Int, source: Box?) {
        val w = guideWait ?: return
        val matched = when (w.action) {
            is AgentAction.Tap, is AgentAction.LongPress ->
                (type == AccessibilityEvent.TYPE_VIEW_CLICKED || type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) &&
                    (w.target == null || source == null || source.contains(w.target.centerX, w.target.centerY) || w.target.contains(source.centerX, source.centerY))
            is AgentAction.Type -> type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
            is AgentAction.Scroll -> type == AccessibilityEvent.TYPE_VIEW_SCROLLED
            is AgentAction.Swipe -> type == AccessibilityEvent.TYPE_VIEW_SCROLLED || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            is AgentAction.Global -> type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            else -> false
        }
        if (matched) w.result.complete(true)
    }

    /** Back pressed (from the service's key filter): twice within 600 ms stops a running task. */
    fun onBackKey(): Boolean {
        if (!isRunning) return false
        val now = SystemClock.uptimeMillis()
        val second = now - lastBackAt < 600
        lastBackAt = now
        if (second) cancel()
        return false // never swallow Back
    }
}
