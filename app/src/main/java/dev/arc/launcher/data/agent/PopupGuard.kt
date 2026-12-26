package dev.arc.launcher.data.agent

/**
 * Closes obvious interstitials (rate-this-app, what's new, promos, onboarding tips) before the model is asked, saving a
 * model round trip each. Deliberately narrow, the opposite of clever:
 *  - only a dialog-shaped top window (its own smaller window, or a screen with only a few elements);
 *  - only buttons whose whole label is a decline/acknowledge word ("Not now", "Skip", "No thanks", "Got it", "ليس الآن"…),
 *    or, on a separate dialog window only, an X / Close button (a full screen's Close may be what the model opened);
 *  - never on permission or install prompts, never on a window with a text field or a secret field, never when the
 *    dialog's buttons or title share a word with the goal (it may be the very thing the user asked for), never the
 *    same pop-up twice (if it comes back, the model handles it);
 *  - the runner still checks the tap with [SafetyPolicy] and skips it unless the verdict is a plain Allow, so a
 *    "Skip" that SafetyPolicy would confirm (or block) is never auto-tapped.
 * The pop-up rule itself is AutoGLM's rule 2 (Open-AutoGLM, Apache-2.0), done in code instead of by the model.
 */
object PopupGuard {
    /** Whole-label matches only, compared after [SafetyPolicy.words] (lower case, Arabic forms unified). */
    private val dismissWords: Set<String> = listOf(
        "not now", "skip", "skip for now", "maybe later", "later", "remind me later", "no thanks", "no thank you",
        "no, thanks", "got it", "dismiss", "not interested", "ok, got it",
        // Arabic
        "ليس الآن", "ليس الان", "تخطي", "تخط", "تخطى", "لاحقاً", "لاحقا", "ربما لاحقاً", "ربما لاحقا", "لا شكراً", "لا شكرا",
        "فهمت", "حسناً، فهمت", "تجاهل",
        // Urdu
        "ابھی نہیں", "بعد میں", "چھوڑیں",
    ).map(SafetyPolicy::words).toSet()

    /** Icon descriptions of a close button, compared after [SafetyPolicy.words]. */
    private val closeIcons: Set<String> = listOf("close", "dismiss", "close dialog", "close ad", "إغلاق", "اغلاق", "إغلاق الإعلان", "بند کریں")
        .map(SafetyPolicy::words).toSet()
    private val closeGlyphs = setOf("x", "×", "✕", "✖", "╳")

    /** Goal words too common to mean the dialog is about the goal. */
    private val stop = setOf("open", "with", "from", "that", "this", "then", "please", "into", "about", "have", "what", "your", "make")

    /** Identifies a pop-up so it is dismissed at most once per run. */
    fun signature(snap: ScreenSnapshot): String {
        val top = snap.nodes.filter { it.window == 0 }
        val title = snap.windows.firstOrNull()?.title ?: snap.title
        return "${snap.packageName}|$title|" + top.map { "${it.role}:${it.label}" }.sorted().joinToString(",")
    }

    private fun name(n: SnapNode) = SafetyPolicy.words(n.label.substringBefore(" / "))

    /** The button that would close the top window of [snap] as an interstitial, or null when none should be auto-tapped. */
    fun pick(snap: ScreenSnapshot, goal: String, alreadyDismissed: Set<String> = emptySet()): SnapNode? {
        if (snap.nodes.isEmpty()) return null
        val top = snap.nodes.filter { it.window == 0 }
        if (top.isEmpty()) return null
        val topPkg = top.first().pkg.ifBlank { snap.packageName }
        if (SafetyPolicy.isPermissionPrompt(snap.packageName) || SafetyPolicy.isPermissionPrompt(topPkg)) return null
        if (SafetyPolicy.isNotificationSurface(snap.packageName)) return null
        val separate = snap.windows.size > 1 && snap.windows[0].dialog
        if (!separate && top.size > 8) return null
        if (top.any { it.editable || it.password || it.secret != null }) return null
        if (signature(snap) in alreadyDismissed) return null
        if (aboutGoal(goal, top, snap.windows.firstOrNull()?.title ?: snap.title)) return null
        top.firstOrNull { it.role != "list" && name(it) in dismissWords }?.let { return it }
        if (!separate) return null
        return top.firstOrNull { n ->
            n.role in setOf("button", "image", "item") && !n.inherited &&
                (name(n) in closeIcons || n.label.trim().lowercase() in closeGlyphs)
        }
    }

    /** The dialog's buttons or title share a meaningful word with the goal ("turn on backup" vs "Turn on backup?"). */
    private fun aboutGoal(goal: String, top: List<SnapNode>, title: String): Boolean {
        val goalWords = SafetyPolicy.words(goal).split(' ').filter { it.length >= 4 && it !in stop }.toSet()
        if (goalWords.isEmpty()) return false
        val dialog = (top.map { it.label } + title).joinToString(" ").let(SafetyPolicy::words).split(' ').toSet()
        return goalWords.any { it in dialog }
    }
}
