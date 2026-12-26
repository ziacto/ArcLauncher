package dev.arc.launcher.data.agent

import dev.arc.launcher.BuildFlags
import kotlin.coroutines.CoroutineContext

/**
 * The one gate between Andy and accessibility actions in other apps ([BuildFlags.AUTONOMOUS_AGENT]).
 *
 * With it off (the Play build) the model never decides and performs a tap, long-press, typing, scroll, swipe,
 * drawing or system key through the accessibility service:
 *  - agent tasks ([AgentController.start], the Muse's run_task) always run in guide mode: Andy points at the next
 *    step, says it, and waits for the user to do it;
 *  - the Muse's single screen tools (tap_on_screen, type_on_screen, press, scroll_screen) point instead of acting;
 *  - [AndroidExecutor.perform] refuses any such action that isn't a direct user command, as a last line of defence.
 *
 * Still allowed: opening an app (a plain startActivity intent, not an accessibility action), reading the screen
 * for "What is this?" and guide mode, and **direct user commands** ([UserCommand]): each voice-mouse click and each
 * rule-parsed instant command ("scroll down", "go back") is one action the user spoke, carried out once, like
 * Voice Access. No model picks them and nothing is chained after them.
 */
object Autonomy {
    /** Read through a val, not the const, so the compiler doesn't flag the gated branches as dead code. */
    val enabled: Boolean = BuildFlags.AUTONOMOUS_AGENT

    /** The guide setting a task really runs with: the requested one, or always guide when autonomy is off. */
    fun guide(requested: Boolean): Boolean = requested || !enabled

    /** Whether [action] operates the app in front through the accessibility service (OpenApp is an intent; the rest aren't screen actions). */
    fun operatesScreen(action: AgentAction): Boolean = when (action) {
        is AgentAction.Tap, is AgentAction.LongPress, is AgentAction.Type, is AgentAction.Scroll,
        is AgentAction.Swipe, is AgentAction.Global, is AgentAction.Draw, is AgentAction.Find -> true
        else -> false
    }

    /** Whether the executor may perform [action] now; [userCommand] = it is one direct user command ([UserCommand]). */
    fun mayPerform(action: AgentAction, userCommand: Boolean): Boolean = enabled || userCommand || !operatesScreen(action)

    const val REFUSED = "Andy doesn't tap in other apps for you. Point at the step and let the user tap it."
}

/**
 * Marks a coroutine as carrying out one direct user command (a voice-mouse click, an instant "scroll down").
 * [AndroidExecutor.perform] allows screen actions under it even with [Autonomy.enabled] off.
 */
object UserCommand : CoroutineContext.Element {
    override val key: CoroutineContext.Key<*> get() = Key
    object Key : CoroutineContext.Key<UserCommand>
}
