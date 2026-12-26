package dev.arc.launcher.data.voice

import dev.arc.launcher.data.ai.MusePhase

/** Side effects of a hands-free conversation; the real one talks to the Muse, tests use a fake. */
interface ConversationIo {
    fun startListening()
    fun stopListening()
    fun say(text: String)
    /** Stop the Muse and the device-control agent. */
    fun cancelAll()
    /** Answer whichever confirmation is pending (agent first, then the Muse's tool confirm). */
    fun confirm(approved: Boolean)
    fun cue()
    fun now(): Long
    /** Whether the Muse reads answers aloud (its speak setting). */
    fun willSpeak(): Boolean

    /**
     * The pending confirmation's text (agent first, then the Muse's tool confirm), built by the safety policy from
     * what will really happen, so the spoken question says exactly what a yes approves.
     */
    fun pendingDescription(): String? = runCatching {
        val agent = if (VoiceHooks.agentAwaitingConfirm()) {
            (dev.arc.launcher.data.agent.AgentController.state.value as? dev.arc.launcher.data.agent.AgentState.AwaitingConfirm)?.description
        } else null
        agent ?: VoiceHooks.muse?.ui?.value?.pending?.description
    }.getOrNull()

    /** The phone agent is paused for the user to enter a password / code ("Your turn… say continue"). */
    fun awaitingTakeOver(): Boolean = dev.arc.launcher.data.agent.AgentController.isTakingOver

    /** The user said they're done with their part: the phone agent carries on. */
    fun resumeTakeOver(): Boolean = dev.arc.launcher.data.agent.AgentController.resumeTakeOver()
}

/**
 * Hands-free conversation flow on top of the Muse's phases:
 * wake → listen → think → speak → (continuous) listen again for a follow-up → … → back to the wake word.
 * Pending confirmations are asked aloud and answered by voice; "stop"/"cancel" ends everything.
 */
class Conversation(
    private val io: ConversationIo,
    private val continuous: () -> Boolean,
    private val onEnded: () -> Unit,
) {
    var active = false
        private set

    /** Listening for a follow-up without the wake word; ends when [FOLLOW_UP_MS] pass in silence. */
    var inFollowUp = false
        private set

    private var awaitingSpokenConfirm = false
    private var lastPhase = MusePhase.Idle
    private var followUpDeadline = 0L
    /** Answer finished thinking and speech is expected: wait for Speaking (TTS can take a moment to start). */
    private var awaitingSpeechSince = -1L

    fun onWake() {
        active = true
        inFollowUp = false
        awaitingSpokenConfirm = false
        io.cue()
        io.startListening()
    }

    /** Wake phrase heard while the Muse is talking: cut it off and listen. */
    fun onBargeIn() {
        if (!active) return onWake()
        inFollowUp = false
        io.cue()
        io.startListening() // the Muse stops speaking when it starts listening
    }

    /** Feed every Muse phase change (and whether a confirmation is pending). */
    fun onPhase(phase: MusePhase, pendingConfirm: Boolean) {
        val prev = lastPhase
        lastPhase = phase
        if (!active) return
        if (pendingConfirm && !awaitingSpokenConfirm && phase != MusePhase.Listening) {
            awaitingSpokenConfirm = true
            io.say(confirmQuestion(io.pendingDescription()))
            return
        }
        if (phase == MusePhase.Speaking) awaitingSpeechSince = -1L
        when (phase) {
            MusePhase.Error -> end()
            MusePhase.Idle -> when {
                // The confirmation question finished: listen for the answer.
                awaitingSpokenConfirm && prev == MusePhase.Speaking -> listen(followUp = false)
                // Nothing was heard (the first listen or a follow-up): back to the wake word.
                prev == MusePhase.Listening -> end()
                // Thought done, speech about to start: don't grab the mic yet (tick() handles a TTS no-show).
                prev == MusePhase.Thinking && io.willSpeak() -> awaitingSpeechSince = io.now()
                // An answer was delivered (spoken, or text-only when speech output is off).
                prev == MusePhase.Speaking || prev == MusePhase.Thinking -> answerDelivered()
            }
            else -> Unit
        }
    }

    /** Final transcript from the recogniser. Returns true when voice handled it itself. */
    fun onTranscript(text: String): Boolean {
        // "Continue" after entering a password the agent handed over: resume it, whether or not a conversation is open.
        if (isResume(text) && io.awaitingTakeOver() && io.resumeTakeOver()) { end(); return true }
        if (!active) return false
        inFollowUp = false
        return when (SpokenReply.parse(text)) {
            SpokenIntent.STOP -> { io.cancelAll(); end(); true }
            SpokenIntent.YES -> if (awaitingSpokenConfirm) { awaitingSpokenConfirm = false; io.confirm(true); true } else false
            SpokenIntent.NO -> if (awaitingSpokenConfirm) { awaitingSpokenConfirm = false; io.confirm(false); true } else false
            SpokenIntent.OTHER -> false
        }
    }

    /** Call periodically (the service does every 500 ms); closes a silent follow-up window. */
    fun tick() {
        if (active && awaitingSpeechSince >= 0 && lastPhase == MusePhase.Idle && io.now() - awaitingSpeechSince > SPEECH_START_MS) {
            awaitingSpeechSince = -1L
            answerDelivered()
        }
        if (active && inFollowUp && lastPhase == MusePhase.Listening && io.now() > followUpDeadline) {
            io.stopListening()
            end()
        }
    }

    private fun answerDelivered() = if (continuous()) listen(followUp = true) else end()

    /**
     * The phone locked or its screen went off: stop the Muse and the agent and close the conversation, so nothing
     * keeps listening or acting on a locked phone.
     */
    fun onLocked() {
        if (!active) return
        io.cancelAll()
        io.stopListening()
        end()
    }

    fun end() {
        if (!active) return
        awaitingSpeechSince = -1L
        active = false
        inFollowUp = false
        awaitingSpokenConfirm = false
        onEnded()
    }

    private fun listen(followUp: Boolean) {
        inFollowUp = followUp
        followUpDeadline = io.now() + FOLLOW_UP_MS
        io.startListening()
    }

    companion object {
        const val FOLLOW_UP_MS = 6_000L

        private val resumeWords = setOf(
            "continue", "done", "i'm done", "im done", "i am done", "carry on", "go on", "go ahead", "resume", "keep going",
            "finished", "i'm finished", "i've finished", "all done", "ok continue", "okay continue", "you can continue",
            "كمل", "تابع", "استمر", "خلصت", "جاری رکھیں",
        )

        /** "Continue" / "done" / "carry on" (alone, or leading a short reply like "done, carry on"). */
        fun isResume(text: String): Boolean {
            val t = text.lowercase().replace(Regex("[^\\p{L}' ]"), " ").trim().replace(Regex("\\s+"), " ")
            if (t.isEmpty()) return false
            if (t in resumeWords) return true
            val words = t.split(' ')
            if (words.size > 5) return false
            return (minOf(3, words.size) downTo 1).any { n -> words.take(n).joinToString(" ") in resumeWords }
        }

        /** "Send a message: tap “Send” in WhatsApp? Say yes or no." (falls back to a generic question). */
        fun confirmQuestion(description: String?): String {
            val d = description?.replace(Regex("[“”\"]"), "")?.replace('\n', ' ')?.trim()?.take(220)
            if (d.isNullOrBlank()) return "Should I go ahead? Say yes or no."
            return (if (d.endsWith("?")) d else "$d?") + " Say yes or no."
        }
        const val SPEECH_START_MS = 4_000L
    }
}
