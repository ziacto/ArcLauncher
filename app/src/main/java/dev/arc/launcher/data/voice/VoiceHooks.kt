package dev.arc.launcher.data.voice

import dev.arc.launcher.data.ai.Muse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Seams between hands-free voice and the rest of ARC. The coordinator binds the agent hooks and
 * [arcVisible]; the Muse registers itself in [muse] when it is created.
 */
object VoiceHooks {
    /** The live Muse (created with ARC's UI). Null until ARC has been opened once in this process. */
    @Volatile var muse: Muse? = null

    /** Device-control agent: stop everything it is doing (voice "stop" / "cancel"). */
    @Volatile var agentCancel: (() -> Unit)? = null

    /** Device-control agent: answer its pending confirmation. */
    @Volatile var agentConfirm: ((Boolean) -> Unit)? = null

    /** Whether the device-control agent is waiting for a yes/no. */
    @Volatile var agentAwaitingConfirm: () -> Boolean = { false }

    /** True while ARC is resumed on screen (WAKE_ON_SCREEN mode). Set from the activity lifecycle. */
    val arcVisible = MutableStateFlow(false)

    /** Andy's own panel is open (it has its own speech buttons, so the floating controls stay hidden). */
    val musePanelVisible = MutableStateFlow(false)

    private val _listenState = MutableStateFlow(ListenState.OFF)
    /** What the wake word is doing right now; settings and the orb read it. */
    val listenState: StateFlow<ListenState> = _listenState
    internal fun publish(state: ListenState) { _listenState.value = state }

    /** Live 0..1 mic level from the wake pipeline, for the settings meter. */
    val wakeLevel = MutableStateFlow(0f)

    /** Bumped each time the wake phrase is detected (settings' test meter flashes on it). */
    val wakeCount = MutableStateFlow(0)

    /** The active conversation, if hands-free voice is running. */
    @Volatile internal var conversation: Conversation? = null

    /**
     * Called by the Muse with each final transcript before it goes to the AI. Returns true when voice
     * consumed it ("stop", or the yes/no of a pending confirmation).
     */
    fun interceptTranscript(text: String): Boolean = conversation?.onTranscript(text) ?: false
}
