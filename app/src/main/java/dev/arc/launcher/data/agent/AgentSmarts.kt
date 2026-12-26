package dev.arc.launcher.data.agent

import java.util.Locale
import kotlin.math.abs

// Local (no-LLM) helpers for the agent loop. The outcome check, stuck escalation and repeat guard follow
// Mobile-Agent-E's ActionReflector / err_to_manager_thresh / max_repetitive_actions (X-PLUG MobileAgent, MIT,
// © 2022 mPLUG) and DroidRun's "potentially stuck" block (MIT, v0.5.9); both re-implemented here, nothing copied.

/**
 * Keeps element ids stable while the window stays the same, and describes what changed between two
 * screens so the model gets a short diff instead of the whole tree after every step.
 */
object ScreenDiff {
    private val idLine = Regex("""^\[(\d+)]""")
    private const val VISIBLE = "\nVisible text:\n"

    private fun sig(n: SnapNode) = "${n.role}|${n.label}|${n.viewId.orEmpty()}"

    /** Same top app and title, and the same stack of windows (a dialog appearing is a new window). */
    fun sameWindow(a: ScreenSnapshot?, b: ScreenSnapshot) = a != null && a.packageName == b.packageName && a.title == b.title &&
        a.windows.map { it.packageName to it.title } == b.windows.map { it.packageName to it.title }

    private fun dist(a: Box, b: Box) = abs(a.centerX - b.centerX) + abs(a.centerY - b.centerY)

    /** Re-numbers [next] so elements that were already on screen keep their previous ids. */
    fun stabilize(prev: ScreenSnapshot?, next: ScreenSnapshot): ScreenSnapshot {
        if (prev == null || !sameWindow(prev, next) || prev.nodes.isEmpty()) return next
        val pool = prev.nodes.groupBy(::sig).mapValues { it.value.toMutableList() }.toMutableMap()
        var maxId = prev.nodes.maxOf { it.id }
        val remap = HashMap<Int, Int>()
        val nodes = next.nodes.map { n ->
            val cands = pool[sig(n)]
            val match = cands?.minByOrNull { dist(it.bounds, n.bounds) }
            val id = if (match != null) { cands.remove(match); match.id } else ++maxId
            remap[n.id] = id
            n.copy(id = id)
        }
        val text = next.text.lines().joinToString("\n") { line ->
            val m = idLine.find(line) ?: return@joinToString line
            "[${remap[m.groupValues[1].toInt()] ?: m.groupValues[1]}]" + line.substring(m.range.last + 1)
        }
        return next.copy(nodes = nodes, text = text)
    }

    private fun visibleText(s: ScreenSnapshot): List<String> =
        s.text.substringAfter(VISIBLE, "").lines().map { it.trim().removePrefix("·").trim() }.filter { it.isNotEmpty() }

    /**
     * A short "what changed" since [prev] (the last screen the model saw in full) when the window didn't change, or
     * null when it did (or so much changed that the full screen is clearer). Expects [next] already [stabilize]d.
     */
    fun changeSummary(prev: ScreenSnapshot?, next: ScreenSnapshot): String? {
        if (prev == null || !sameWindow(prev, next)) return null
        val before = prev.nodes.associateBy { it.id }
        val after = next.nodes.associateBy { it.id }
        val added = next.nodes.filter { it.id !in before }
        val removed = prev.nodes.filter { it.id !in after }
        val changed = next.nodes.filter { n -> before[n.id]?.let { it.flags != n.flags || dist(it.bounds, n.bounds) > 24 } == true }
        val oldText = visibleText(prev).toSet()
        val newText = visibleText(next)
        val textAdded = newText.filter { it !in oldText }
        val textGone = oldText.count { it !in newText.toSet() }
        val total = added.size + removed.size + changed.size
        if (total > maxOf(prev.nodes.size, next.nodes.size) / 2 && total > 6) return null
        if (textAdded.size > 15) return null
        val header = next.text.lineSequence().first()
        if (total == 0 && textAdded.isEmpty() && textGone == 0) {
            return "$header\nNo visible change since the last full screen (same window, same element ids)."
        }
        return buildString {
            append(header).append("\nChanges since the last full screen (same window; unchanged elements keep their ids):\n")
            added.forEach { append("+ ").append(describe(it)).append('\n') }
            changed.forEach { append("~ ").append(describe(it)).append('\n') }
            removed.forEach { append("− [${it.id}] ${it.role} \"${it.label}\"\n") }
            if (textAdded.isNotEmpty()) {
                append("New text:\n")
                textAdded.forEach { append("  · ").append(it).append('\n') }
            }
            if (textGone > 0) append("($textGone line(s) of text no longer shown)\n")
        }.trimEnd()
    }

    private fun describe(n: SnapNode): String {
        val flags = if (n.flags.isEmpty()) "" else " (${n.flags.joinToString(",")})"
        return "[${n.id}] ${n.role} \"${n.label}\"$flags @${n.bounds.centerX},${n.bounds.centerY}"
    }

    private fun bodyOf(s: ScreenSnapshot) = s.text.lines().joinToString("\n") { it.replace(idLine, "[]") }

    /**
     * True when the two screens look the same: same app, same elements (role, label, view id, place, state), the same
     * text and the keyboard in the same state. Element numbers don't matter.
     */
    fun unchanged(a: ScreenSnapshot, b: ScreenSnapshot): Boolean =
        a.packageName == b.packageName && a.keyboard == b.keyboard &&
            a.nodes.map { Triple(sig(it), it.bounds, it.flags) } == b.nodes.map { Triple(sig(it), it.bounds, it.flags) } &&
            bodyOf(a) == bodyOf(b)
}

/** How a step turned out, judged locally from the screens before and after it (no model call). */
enum class StepResult { OK, WRONG_PAGE, NO_CHANGE }

data class StepCheck(val result: StepResult, val note: String)

object Outcome {
    /**
     * Classifies one executed [action]: [StepResult.NO_CHANGE] when the screen looks exactly the same,
     * [StepResult.WRONG_PAGE] when [expectPackage] (the app an open_app meant to start) isn't showing or the model's
     * [expect]ed text isn't on [after], else [StepResult.OK]. The note never quotes screen text, only the model's own
     * expectation and package names.
     */
    fun check(action: AgentAction, before: ScreenSnapshot, after: ScreenSnapshot, expect: String?, expectPackage: String? = null): StepCheck {
        val moved = !ScreenDiff.sameWindow(before, after)
        if (expectPackage != null && after.packageName.isNotBlank() && after.packageName != expectPackage &&
            after.windows.none { it.packageName == expectPackage }
        ) {
            return StepCheck(StepResult.WRONG_PAGE, "Outcome: ${after.packageName} is in front, not the app you opened. Check the screen; press back if it's the wrong one.")
        }
        if (ScreenDiff.unchanged(before, after)) {
            val what = when (action) {
                is AgentAction.Scroll, is AgentAction.Swipe -> "the list didn't move (maybe its end, or the wrong list). Try the other direction or another list."
                is AgentAction.Global -> "nothing reacted to ${action.action}."
                else -> "the tap may not have registered, or it does something that doesn't show. Don't repeat it as is: try the parent element, another element, or scroll."
            }
            return StepCheck(StepResult.NO_CHANGE, "Outcome: no visible change on screen: $what")
        }
        val e = expect?.trim()?.takeIf { it.isNotEmpty() }
        if (e != null && !Verify.met(e, after)) {
            val where = if (moved) " A different screen is showing (${after.packageName}); if it's the wrong one, press back." else ""
            return StepCheck(StepResult.WRONG_PAGE, "Outcome: expected “${e.take(60)}” is not on screen.$where")
        }
        val note = when {
            e != null -> "Outcome: “${e.take(60)}” is on screen."
            moved -> "Outcome: the screen changed (now ${after.packageName})."
            else -> "Outcome: the screen changed."
        }
        return StepCheck(StepResult.OK, note)
    }
}

/**
 * Two loop guards: never dispatches the same action twice from one stale screen (one model turn), and refuses the
 * third identical action in a row unless both earlier ones visibly changed the screen (pressing "+" or scrolling a
 * long list on purpose is fine; tapping a dead button again and again is not).
 */
class DispatchGuard {
    private val thisTurn = HashSet<String>()
    private val recent = ArrayDeque<Pair<String, Boolean>>()

    /** What makes two actions "the same": the kind, what they land on, and their arguments. */
    fun sig(action: AgentAction, target: SnapNode?): String {
        val on = target?.let { "${it.role}|${it.label}|${it.viewId}" }.orEmpty()
        return when (action) {
            is AgentAction.Type -> "type|$on|${action.text}"
            is AgentAction.Scroll -> "scroll|$on|${action.direction}"
            is AgentAction.Find -> "find|$on|${action.text.lowercase(Locale.ROOT)}|${action.direction}"
            is AgentAction.Swipe -> "swipe|${action.x1},${action.y1},${action.x2},${action.y2}"
            is AgentAction.Global -> "press|${action.action}"
            is AgentAction.OpenApp -> "open|${action.name.lowercase(Locale.ROOT)}"
            else -> "${action::class.simpleName}|$on"
        }
    }

    fun newTurn() = thisTurn.clear()

    /** A reason to refuse, or null to go ahead. */
    fun check(action: AgentAction, target: SnapNode?): String? {
        val s = sig(action, target)
        if (s in thisTurn) return "You already did that this turn. Look at the new screen before repeating it."
        val last = recent.toList().takeLast(REPEATS - 1)
        if (last.size == REPEATS - 1 && last.all { it.first == s } && !last.all { it.second }) {
            return "Refused: that would be the same action $REPEATS times in a row, and it isn't working. Do something " +
                "different: another element, scroll or find, press back, or ask_user."
        }
        return null
    }

    fun record(action: AgentAction, target: SnapNode?, screenChanged: Boolean) {
        val s = sig(action, target)
        thisTurn += s
        recent.addLast(s to screenChanged)
        while (recent.size > REPEATS) recent.removeFirst()
    }

    companion object { const val REPEATS = 3 }
}

/**
 * Consecutive failed or ineffective steps. After [threshold] in a row it returns the "Potentially stuck" note with the
 * recent attempts (Mobile-Agent-E / DroidRun escalate to re-planning at 2), and starts counting afresh.
 */
class StuckTracker(private val threshold: Int = 2) {
    private val attempts = ArrayList<String>()
    var streak = 0
        private set

    fun record(attempt: String, failed: Boolean): String? {
        if (!failed) { streak = 0; return null }
        streak++
        attempts += attempt
        if (streak < threshold) return null
        streak = 0
        return "Potentially stuck: the last steps failed or changed nothing:\n" +
            attempts.takeLast(4).joinToString("\n") { "  - $it" } +
            "\nBefore acting again, call plan with a revised plan. Don't repeat what failed: pick another element, " +
            "scroll or find, press back, search instead, or ask_user."
    }
}

/** The model's optional short plan (≤ 8 steps), shown back to it each turn. */
class PlanState {
    var steps: List<String> = emptyList(); private set
    var current = 0; private set

    fun set(newSteps: List<String>, currentStep: Int): String {
        steps = newSteps.map { it.replace('\n', ' ').trim().take(MAX_STEP_CHARS) }.filter { it.isNotEmpty() }.take(MAX_STEPS)
        current = currentStep.coerceIn(1, maxOf(1, steps.size))
        return render() ?: "Plan cleared."
    }

    fun render(): String? = if (steps.isEmpty()) null else
        "Plan (step $current of ${steps.size}): " + steps.mapIndexed { i, s -> "${i + 1}. $s${if (i + 1 == current) " ←" else ""}" }.joinToString("  ")

    companion object {
        const val MAX_STEPS = 8
        const val MAX_STEP_CHARS = 80
    }
}

/** Did the expected text appear? Case-insensitive, over labels and the visible text. */
object Verify {
    fun met(expect: String, snap: ScreenSnapshot): Boolean {
        val e = expect.trim().lowercase(Locale.ROOT)
        if (e.isEmpty()) return true
        return snap.text.lowercase(Locale.ROOT).contains(e) || snap.nodes.any { it.label.lowercase(Locale.ROOT).contains(e) }
    }

    /** True for a dialog-like screen (few elements, OK/Allow/Cancel-style buttons) that may still be animating in. */
    fun looksLikeDialog(snap: ScreenSnapshot): Boolean =
        snap.nodes.size <= 8 && snap.nodes.any { n -> n.role == "button" && n.label.lowercase(Locale.ROOT) in setOf("ok", "allow", "cancel", "deny", "continue", "got it", "not now") }
}
