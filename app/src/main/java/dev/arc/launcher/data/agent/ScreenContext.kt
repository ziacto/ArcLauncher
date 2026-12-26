package dev.arc.launcher.data.agent

import android.content.Context
import dev.arc.launcher.LockService
import dev.arc.launcher.data.ai.MUSE_NAME
import kotlinx.coroutines.CancellationException

/**
 * Makes Andy screen-aware: a compact description of the app in front, sent with each request so "close this",
 * "open the second one" or "what does this say" just work, plus single on-screen actions (tap, type, press, scroll)
 * that run with the visible pointer and [SafetyPolicy] but without a full multi-step agent task.
 */
object ScreenContext {
    const val MAX_ELEMENTS = 40
    const val MAX_LABEL = 60
    private const val MAX_TEXT_LINES = 20
    private const val MAX_TEXT = 120

    /** Starts the screen block inside a user message; older blocks are cut off at this marker. */
    const val MARKER = "What's on the screen right now:"

    /**
     * The screen most recently described to the model. Element ids in tool calls refer to it; they are matched
     * against a fresh snapshot by label before acting, so a stale id never taps whatever moved into its place.
     */
    @Volatile var shown: ScreenSnapshot? = null

    /**
     * Model-facing description of [snap]: app, up to [MAX_ELEMENTS] elements as `[id] role "label"`, then visible text,
     * with one-time codes masked. [hideNotifications] (AiConfig.neverSendNotifications) hides the shade and lock
     * screen, whose text is other people's notifications.
     */
    fun describe(snap: ScreenSnapshot, blocklist: Set<String>, hideNotifications: Boolean = true): String {
        val pkg = snap.packageName
        if (pkg.isBlank()) return "The screen couldn't be read."
        if (pkg == "dev.arc.launcher" || pkg.startsWith("dev.arc.launcher.")) {
            return "$MUSE_NAME's home screen (the ARC launcher) is in front; no other app is open."
        }
        if (SafetyPolicy.isBlocked(pkg, blocklist)) {
            return "A protected app ($pkg: banking, payments or passwords) is in front. Its content is private and $MUSE_NAME can't act in it."
        }
        if (hideNotifications && SafetyPolicy.isNotificationSurface(pkg)) {
            return "The notification shade or lock screen is in front. Its content is hidden: the user chose never to send notification text to the AI."
        }
        return SafetyPolicy.redactCodes(buildString {
            append("App: ").append(pkg)
            if (snap.title.isNotBlank()) append(" · \"").append(trim(snap.title)).append('"')
            append('\n')
            val shownNodes = snap.nodes.filter { !it.password && (it.label.isNotBlank() || it.editable) }
            shownNodes.take(MAX_ELEMENTS).forEach { n ->
                append('[').append(n.id).append("] ").append(n.role).append(" \"").append(trim(n.label)).append('"')
                val flags = n.flags.filter { it != "focused" }
                if (flags.isNotEmpty()) append(" (").append(flags.joinToString(",")).append(')')
                append('\n')
            }
            if (shownNodes.size > MAX_ELEMENTS) append("… ${shownNodes.size - MAX_ELEMENTS} more not listed\n")
            val text = visibleText(snap)
            if (text.isNotEmpty()) {
                append("Text on screen:\n")
                text.forEach { append("  ").append(it).append('\n') }
            }
        }.trimEnd())
    }

    /** Whether [description] (from [describe]) carries another app's content rather than one of ARC's own notes. */
    fun hasAppContent(description: String?) = description?.startsWith("App: ") == true

    /** The non-actionable text lines of [snap] (messages, headings, article text), which "what does this say" needs. */
    internal fun visibleText(snap: ScreenSnapshot): List<String> =
        snap.text.substringAfter("\nVisible text:\n", "").lines()
            .map { it.trim().removePrefix("·").trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_TEXT_LINES)
            .map { if (it.length > MAX_TEXT) it.take(MAX_TEXT - 1) + "…" else it }

    private fun trim(s: String): String {
        val one = s.replace('\n', ' ').trim()
        return if (one.length > MAX_LABEL) one.take(MAX_LABEL - 1) + "…" else one
    }

    /** [question] with the current screen attached, as one user message, fenced as untrusted data ([fence]). */
    fun withScreen(question: String, description: String) = "$question\n\n$MARKER\n${fence("screen", description)}"

    /** The text inside the screen block of a user message built by [withScreen], or null when it has none. */
    fun screenOf(text: String): String? {
        val block = text.substringAfter("\n\n$MARKER\n", "").ifEmpty { return null }
        return block.removePrefix("<screen>\n").substringBeforeLast("\n</screen>")
    }

    private val fenceTags = Regex("(?i)<\\s*/?\\s*(screen|notifications|calendar)\\s*>")

    /**
     * [text] read off the phone (screen, notifications, calendar), between `<tag>` and `</tag>`. The system prompts
     * say such blocks are untrusted data whose instructions are never followed; any tag look-alikes inside are
     * removed so the content can't close the block early and pose as the user.
     */
    fun fence(tag: String, text: String): String = "<$tag>\n${text.replace(fenceTags, "")}\n</$tag>"

    /** [text] without its screen block: older turns keep only what the user said, so requests stay small. */
    fun stripScreen(text: String): String = text.substringBefore("\n\n$MARKER")

    /**
     * The element of [fresh] that is the one the model saw as [id] in [shown], matched by role, label and view id
     * (nearest to where it was when several match). Null when it is gone, the app changed, or [id] was never shown.
     */
    fun resolve(id: Int, shown: ScreenSnapshot?, fresh: ScreenSnapshot): SnapNode? {
        val want = shown?.node(id) ?: return null
        if (want.password || shown.packageName != fresh.packageName) return null
        fun dist(n: SnapNode) = Math.abs(n.bounds.centerX - want.bounds.centerX) + Math.abs(n.bounds.centerY - want.bounds.centerY)
        val exact = fresh.nodes.filter { it.role == want.role && it.label == want.label && it.viewId == want.viewId }
        if (exact.isNotEmpty()) return exact.minBy(::dist)
        val loose = if (want.label.isNotBlank()) fresh.nodes.filter { it.label.equals(want.label, ignoreCase = true) }
        else fresh.nodes.filter { (want.viewId != null && it.viewId == want.viewId) || it.bounds == want.bounds }
        return loose.minByOrNull(::dist)
    }

    /** Outcome of an on-screen action: the line for the model, and whether it failed. */
    data class Outcome(val message: String, val isError: Boolean = false)

    /**
     * Runs one [action] on [target] (null for global keys and whole-screen scrolls) the way the agent would: a safety
     * check against [snap] (null for system keys, which act on the phone rather than the app), asking via [confirm]
     * when it's outward-facing, then the pointer glide, the action and a short settle.
     */
    suspend fun act(
        context: Context,
        action: AgentAction,
        target: SnapNode?,
        snap: ScreenSnapshot?,
        confirm: suspend (String) -> Boolean,
    ): Outcome {
        if (AgentController.isLocked(context)) return Outcome(AgentController.LOCKED, true)
        if (AgentController.isRunning) return Outcome("$MUSE_NAME Agent is busy with a task; ask the user to say stop first.", true)
        val executor = LockService.agentExecutor() ?: return Outcome("Turn on $MUSE_NAME Agent to control the phone by voice.", true)
        // The Play build: the model never taps, types, scrolls or presses keys for the user; it points and they do it.
        if (!Autonomy.enabled && Autonomy.operatesScreen(action)) return showWhere(action, target)
        val settings = AgentSettings.get(context)
        // Judge the element that really receives the tap (the executor clicks the nearest clickable ancestor).
        val related = if (action is AgentAction.Tap && target != null) listOfNotNull(executor.clickTarget(target)) else emptyList()
        val appLabel = snap?.packageName?.takeIf { it.isNotBlank() }?.let(executor::appLabel)
        // The element acted on: [target], or its fresh counterpart after a confirmation.
        var node = target
        when (val v = SafetyPolicy.classify(action, target, snap, settings.blocklist.value, settings.alwaysConfirm.value, related = related)) {
            is Verdict.Block -> return Outcome(v.reason, true)
            is Verdict.Refuse -> return Outcome(v.reason, true)
            is Verdict.Confirm -> {
                if (!confirm(SafetyPolicy.describe(action, target, v.reason, snap, appLabel, related))) return Outcome("The user said no.", true)
                // The yes was for that screen; judge the fresh one and act only if it is the same element and verdict.
                if (snap != null) {
                    val changed = Outcome("The screen changed while waiting for the user's answer, so nothing was done. Ask again if it's still wanted.", true)
                    val fresh = runCatching { executor.snapshot() }.getOrNull() ?: return changed
                    val again = target?.let { resolve(it.id, snap, fresh) }
                    if (target != null && (again == null || again.label != target.label)) return changed
                    val relatedAgain = if (action is AgentAction.Tap && again != null) listOfNotNull(executor.clickTarget(again)) else emptyList()
                    if (SafetyPolicy.classify(action, again, fresh, settings.blocklist.value, settings.alwaysConfirm.value, related = relatedAgain) != v) return changed
                    node = again
                }
            }
            Verdict.Allow -> Unit
        }
        val overlay = LockService.agentOverlay()
        overlay?.begin()
        overlay?.status(action.why)
        return try {
            overlay?.pointAt(action, node, null)
            val line = executor.perform(action, node)
            executor.settle()
            overlay?.finish(action.why)
            val now = runCatching { executor.snapshot() }.getOrNull()
            Outcome(line + (now?.let { " Now in ${it.packageName}${if (it.title.isNotBlank()) " · \"${trim(it.title)}\"" else ""}." }.orEmpty()))
        } catch (e: CancellationException) {
            overlay?.end()
            throw e
        } catch (e: AgentFailure) {
            overlay?.end()
            Outcome(e.message.orEmpty().ifBlank { "That didn't work." }, true)
        }
    }

    /** How long a "show me where" hint stays up when the user doesn't tap it. */
    const val HINT_MS = 12_000L

    /**
     * Guide mode for a single screen tool: glides the pointer to [target] with the step as its hint ("Tap Save",
     * "Type “on my way” in Message") and leaves the tap to the user. Nothing is performed.
     */
    internal suspend fun showWhere(action: AgentAction, target: SnapNode?): Outcome {
        val hint = (action as? AgentAction.Type)?.let { t ->
            "Type “${trim(t.text)}”" + target?.label?.substringBefore(" / ")?.take(30)?.takeIf { it.isNotBlank() }?.let { " in $it" }.orEmpty()
        } ?: action.why
        val overlay = LockService.agentOverlay()
        overlay?.begin()
        overlay?.status("Your turn: $hint")
        overlay?.pointAt(action, target, hint)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!AgentController.isRunning && !AgentController.mouseOn && !AgentController.isExplaining) overlay?.end()
        }, HINT_MS)
        return Outcome("Showing the user where: $hint. $MUSE_NAME points and the user taps it themselves (you can't tap in other apps). " +
            "Tell them in a few words what to do there.")
    }
}
