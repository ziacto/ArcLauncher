package dev.arc.launcher

/**
 * Build-time switches. One build ships, to Google Play.
 *
 * [AUTONOMOUS_AGENT]: when false (the Play build), Andy never plans and performs taps, gestures or typing in other
 * apps through the accessibility service (Play's Accessibility API policy, in force since 2026-01-28). Every agent
 * task runs in guide mode instead: Andy reads the screen, points at the next step, says what to do and waits for the
 * user to tap. Tasks that need no accessibility action (calendar inserts, alarms, timers, message drafts, opening an
 * app, web search, navigation) still run through official intents and direct actions. The autonomous code stays
 * compiled but unreachable; flipping this to true restores it for a non-Play build.
 */
object BuildFlags {
    const val AUTONOMOUS_AGENT = false

    /**
     * When false (the Play build), the accessibility service never starts hands-free voice: using it as a
     * background-start exemption for the microphone service after a reboot is not its declared purpose. After a
     * reboot ARC posts a "tap to start hands-free Andy" notification instead (a notification tap is an allowed
     * exemption), and voice also comes back whenever ARC's home screen opens. Once started, the wake word keeps working.
     */
    const val VOICE_START_VIA_ACCESSIBILITY = false
}
