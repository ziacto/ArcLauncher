package dev.arc.launcher.data.voice

/** Everything that decides whether the wake word may listen right now. */
data class VoiceConditions(
    val mode: VoiceMode,
    val micPermission: Boolean,
    val modelReady: Boolean,
    val arcVisible: Boolean,
    val unlocked: Boolean,
    val screenOn: Boolean,
    val charging: Boolean,
    val batteryPct: Int,
    val lowBatteryPause: Boolean,
    /** Another app is recording (a call, a voice note, a camera video). */
    val micBusyElsewhere: Boolean,
    val inCall: Boolean,
    val userPaused: Boolean,
    /** A conversation is running: the recogniser owns the mic, the wake word steps aside. */
    val conversationActive: Boolean,
)

/** Why the wake word is (not) listening; shown in settings and the notification. */
enum class ListenState(val label: String) {
    LISTENING("Listening for the wake phrase"),
    OFF("Wake word off"),
    NO_PERMISSION("Microphone permission needed"),
    NO_MODEL("Download the wake-word model first"),
    NOT_ON_HOME("Paused: ARC isn't on screen"),
    LOCKED("Paused: phone is locked or the screen is off"),
    NOT_CHARGING("Paused: not charging"),
    LOW_BATTERY("Paused: battery below 15%"),
    MIC_BUSY("Paused: another app is using the microphone"),
    IN_CALL("Paused during calls"),
    USER_PAUSED("Paused"),
    CONVERSATION("In a conversation"),
    ;

    val listening get() = this == LISTENING
}

object VoicePolicy {
    const val LOW_BATTERY_PCT = 15

    /** Order matters: the first blocking reason is the one the user sees. */
    fun decide(c: VoiceConditions): ListenState = when {
        !c.mode.usesWakeWord -> ListenState.OFF
        !c.micPermission -> ListenState.NO_PERMISSION
        !c.modelReady -> ListenState.NO_MODEL
        c.userPaused -> ListenState.USER_PAUSED
        c.inCall -> ListenState.IN_CALL
        // Locked beats an ongoing conversation: nothing listens (or acts) on a locked phone.
        !c.screenOn || !c.unlocked -> ListenState.LOCKED
        c.conversationActive -> ListenState.CONVERSATION
        c.micBusyElsewhere -> ListenState.MIC_BUSY
        c.mode == VoiceMode.WAKE_ON_SCREEN && !c.arcVisible -> ListenState.NOT_ON_HOME
        c.mode == VoiceMode.WAKE_CHARGING && !c.charging -> ListenState.NOT_CHARGING
        c.lowBatteryPause && !c.charging && c.batteryPct in 0 until LOW_BATTERY_PCT -> ListenState.LOW_BATTERY
        else -> ListenState.LISTENING
    }
}
