package dev.arc.launcher.data.agent

/** Screen rectangle in pixels (kept free of android.graphics so snapshots are testable on the JVM). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    val isEmpty get() = width <= 0 || height <= 0
    fun intersects(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
}

/** The slice of an accessibility node the agent needs. The service adapts AccessibilityNodeInfo to it. */
interface NodeView {
    val className: String
    val text: String?
    val contentDescription: String?
    val hint: String?
    val viewId: String?
    val clickable: Boolean
    val longClickable: Boolean
    val editable: Boolean
    val scrollable: Boolean
    val checkable: Boolean
    val checked: Boolean
    val selected: Boolean
    val focused: Boolean
    val password: Boolean
    val visible: Boolean
    val bounds: Box
    val childCount: Int
    fun child(i: Int): NodeView?
}

/** One numbered, actionable element of a snapshot. [ref] is the live node for the executor. */
data class SnapNode(
    val id: Int,
    val role: String,
    val label: String,
    val flags: List<String>,
    val bounds: Box,
    val password: Boolean,
    val editable: Boolean,
    val viewId: String?,
    val ref: NodeView?,
    /** Index into [ScreenSnapshot.windows]: 0 is the topmost window (a dialog, sheet or prompt when there is one). */
    val window: Int = 0,
    /** Package of the window the element is in ("" when unknown, e.g. hand-built nodes). */
    val pkg: String = "",
    /** [label] was built from the element's children's text (a clickable row or card with no text of its own). */
    val inherited: Boolean = false,
    /** What secret the field takes ("password", "code", "PIN", "captcha"), or null. See [SafetyPolicy.secretKind]. */
    val secret: String? = null,
)

/** Kind of an accessibility window, kept free of android.view so merging is testable on the JVM. */
enum class WindowKind { APP, SYSTEM, INPUT_METHOD, OVERLAY, OTHER }

/** One window as read from the accessibility service. [layer]: higher is on top. */
data class WindowView(
    val root: NodeView?,
    val packageName: String,
    val title: String,
    val kind: WindowKind,
    val layer: Int,
    val active: Boolean,
    val focused: Boolean = false,
    val bounds: Box? = null,
)

/** What the model is told about one window of a merged snapshot. [dialog]: it doesn't cover the whole screen. */
data class WindowMeta(val packageName: String, val title: String, val kind: WindowKind, val dialog: Boolean, val bounds: Box?)

data class ScreenSnapshot(
    val packageName: String,
    val title: String,
    val nodes: List<SnapNode>,
    /** Model-facing text: header, numbered actionable nodes, then a little static context. */
    val text: String,
    /** The windows the nodes come from, topmost first (empty for single-window snapshots). */
    val windows: List<WindowMeta> = emptyList(),
    /** The on-screen keyboard is showing. */
    val keyboard: Boolean = false,
) {
    fun node(id: Int) = nodes.firstOrNull { it.id == id }
    val actionableCount get() = nodes.size
}

/**
 * Turns the accessibility tree into a compact, model-friendly snapshot: numbered actionable nodes with
 * role, label, state and bounds; off-screen nodes pruned; capped at [MAX_NODES] nodes and [MAX_CHARS]
 * characters. Password fields never expose their text, and nor do one-time-code fields.
 */
object ScreenReader {
    const val MAX_NODES = 150
    const val MAX_CHARS = 6_000
    private const val MAX_CONTEXT_LINES = 40
    private const val MAX_LABEL = 80
    /** Child texts a label-less clickable container borrows: at most this many, each at most [MAX_CHILD_TEXT] chars. */
    private const val MAX_CHILD_PARTS = 3
    private const val MAX_CHILD_TEXT = 40
    /** Windows merged into one snapshot at most (the topmost ones). */
    const val MAX_WINDOWS = 4

    private const val SYSTEM_UI = "com.android.systemui"
    private const val OWN_PACKAGE = "dev.arc.launcher"
    /** Smallest share of the screen a non-active window must cover to be read (nav bars are ~5%, edge tabs ~1%). */
    private const val MIN_SIDE_WINDOW_COVERAGE = 0.10

    private fun coverage(b: Box, screen: Box): Double {
        val area = screen.width.toDouble() * screen.height
        return if (area <= 0) 1.0 else (b.width.coerceAtLeast(0).toDouble() * b.height.coerceAtLeast(0)) / area
    }

    fun snapshot(root: NodeView?, screen: Box, packageName: String, title: String): ScreenSnapshot {
        val actionable = ArrayList<SnapNode>()
        val context = ArrayList<String>()
        if (root != null) walk(root, screen, actionable, context, depth = 0, window = 0, pkg = packageName, skip = emptySet())
        val header = "App: $packageName${if (title.isNotBlank()) " · \"${title.take(60)}\"" else ""} · screen ${screen.width}x${screen.height}"
        val (kept, text) = assemble(header, listOf(null to actionable), context)
        return ScreenSnapshot(packageName, title, kept, text)
    }

    /**
     * One snapshot of every interactive window, so dialogs, bottom sheets and permission prompts that live in their
     * own window are seen along with the app under them. Windows are ordered by layer, topmost first; the topmost
     * one names the snapshot ([ScreenSnapshot.packageName]/title). Element ids run on across windows so they stay
     * unique, and each element records its window. Dropped: the keyboard (only noted), accessibility overlays (Andy's
     * own pointer and pill), the status/navigation bars and heads-up notifications (System UI windows that aren't
     * the active one; their text is notification content), ARC's own windows when another app is in front, and any
     * window but the top one whose app is [blocked] (a never-touch app; the top one is kept for the caller to hide).
     */
    fun merge(windows: List<WindowView>, screen: Box, blocked: (String) -> Boolean = { false }): ScreenSnapshot {
        val keyboard = windows.any { it.kind == WindowKind.INPUT_METHOD }
        val candidates = windows
            .filter { it.root != null && (it.kind == WindowKind.APP || it.kind == WindowKind.SYSTEM) }
            .filter { w -> !(w.packageName == SYSTEM_UI && !w.active) }
            // Phone-maker edge handles, side panels and bar strips (e.g. TECNO's "Smart Panel" tab, a vendor nav bar)
            // are separate tiny windows on top: they aren't what the user is looking at, so only the active window and
            // windows covering a real share of the screen (dialogs, sheets, permission prompts) are read.
            .filter { w -> w.active || w.focused || (w.bounds?.let { coverage(it, screen) >= MIN_SIDE_WINDOW_COVERAGE } ?: true) }
            .sortedByDescending { it.layer }
        if (candidates.isEmpty()) return snapshot(null, screen, "", "").copy(keyboard = keyboard)
        val activeOwn = candidates.any { it.active && it.packageName.startsWith(OWN_PACKAGE) }
        var hiddenBlocked = 0
        val kept = candidates.filterIndexed { i, w ->
            when {
                w.packageName.startsWith(OWN_PACKAGE) && !w.active && !activeOwn -> false
                i > 0 && blocked(w.packageName) -> { hiddenBlocked++; false }
                else -> true
            }
        }.take(MAX_WINDOWS)
        val top = kept.first()

        val context = ArrayList<String>()
        val sections = ArrayList<Pair<String?, List<SnapNode>>>()
        val all = ArrayList<SnapNode>()
        val metas = kept.map { w ->
            val dialog = w.bounds?.let { b -> b.width < screen.width * 0.95 || b.height < screen.height * 0.9 } ?: false
            WindowMeta(w.packageName, w.title, w.kind, dialog, w.bounds)
        }
        kept.forEachIndexed { i, w ->
            val before = all.size
            val clip = w.bounds?.takeIf { !it.isEmpty && it.intersects(screen) } ?: screen
            walk(w.root!!, clip, all, context, depth = 0, window = i, pkg = w.packageName, skip = emptySet())
            val heading = if (kept.size == 1) null else {
                val where = if (i == 0) "top" else "below"
                val shape = if (metas[i].dialog) "dialog" else "window"
                "— $shape ${i + 1} ($where): ${w.packageName}${if (w.title.isNotBlank()) " \"${w.title.take(60)}\"" else ""} —"
            }
            sections += heading to all.subList(before, all.size).toList()
        }
        val header = buildString {
            append("App: ").append(top.packageName)
            if (top.title.isNotBlank()) append(" · \"").append(top.title.take(60)).append('"')
            append(" · screen ${screen.width}x${screen.height}")
            if (kept.size > 1) append(" · ${kept.size} windows, topmost first")
            if (keyboard) append(" · keyboard open")
            if (hiddenBlocked > 0) append(" · a never-touch app's window is hidden")
        }
        val (nodes, text) = assemble(header, sections, context)
        return ScreenSnapshot(top.packageName, top.title, nodes, text, metas, keyboard)
    }

    /** Header, then each section's nodes (under its heading), capped, then the visible text. */
    private fun assemble(header: String, sections: List<Pair<String?, List<SnapNode>>>, context: List<String>): Pair<List<SnapNode>, String> {
        val sb = StringBuilder(header).append('\n')
        val kept = ArrayList<SnapNode>()
        val total = sections.sumOf { it.second.size }
        outer@ for ((heading, nodes) in sections) {
            if (heading != null && nodes.isNotEmpty()) sb.append(heading).append('\n')
            for (n in nodes) {
                val line = line(n)
                if (kept.size >= MAX_NODES || sb.length + line.length + 1 > MAX_CHARS - 200) {
                    sb.append("… ${total - kept.size} more elements not shown (scroll to see more)\n")
                    break@outer
                }
                sb.append(line).append('\n')
                kept += n
            }
        }
        if (context.isNotEmpty() && sb.length < MAX_CHARS - 200) {
            sb.append("Visible text:\n")
            for (t in context.take(MAX_CONTEXT_LINES)) {
                if (sb.length + t.length + 4 > MAX_CHARS) break
                sb.append("  · ").append(t).append('\n')
            }
        }
        return kept to sb.toString().trimEnd()
    }

    private fun walk(
        n: NodeView, screen: Box, out: MutableList<SnapNode>, context: MutableList<String>, depth: Int,
        window: Int, pkg: String, skip: Set<String>,
    ) {
        if (depth > 60 || !n.visible) return
        val b = n.bounds
        if (b.isEmpty || !b.intersects(screen)) return
        val actionable = n.clickable || n.longClickable || n.editable || n.scrollable || n.checkable
        val own = labelOf(n)
        var childSkip = skip
        if (actionable) {
            // A clickable row or card whose text sits in its children: name it after them, and don't repeat
            // those texts under "Visible text". Scrollable lists and fields keep their own (often empty) label.
            val borrowed = if (own.isBlank() && !n.scrollable && !n.editable && !n.password) childTexts(n) else emptyList()
            if (borrowed.isNotEmpty()) childSkip = skip + borrowed
            val label = if (borrowed.isEmpty()) own else borrowed.joinToString(" · ").let { if (it.length > MAX_LABEL) it.take(MAX_LABEL - 1) + "…" else it }
            out += SnapNode(
                id = out.size + 1,
                role = roleOf(n),
                label = label,
                flags = buildList {
                    if (n.editable) add("editable")
                    if (n.scrollable) add("scrollable")
                    if (n.checkable) add(if (n.checked) "checked" else "unchecked")
                    if (n.selected) add("selected")
                    if (n.focused) add("focused")
                    if (n.longClickable && !n.clickable) add("long-press")
                },
                bounds = b,
                password = n.password,
                editable = n.editable,
                viewId = n.viewId,
                ref = n,
                window = window,
                pkg = pkg,
                inherited = borrowed.isNotEmpty(),
                secret = secretOf(n),
            )
        } else if (own.isNotBlank() && !n.password && context.size < 200 && own !in skip) {
            context += own
        }
        for (i in 0 until n.childCount) n.child(i)?.let { walk(it, screen, out, context, depth + 1, window, pkg, childSkip) }
    }

    /**
     * Short texts of [n]'s non-actionable descendants (up to [MAX_CHILD_PARTS], each cut to [MAX_CHILD_TEXT] chars,
     * deduplicated), stopping at actionable children (they are listed as elements of their own) and passwords.
     */
    internal fun childTexts(n: NodeView): List<String> {
        val out = LinkedHashSet<String>()
        var seen = 0
        fun visit(v: NodeView, depth: Int) {
            if (depth > 4 || seen > 40 || out.size >= MAX_CHILD_PARTS) return
            for (i in 0 until v.childCount) {
                val c = v.child(i) ?: continue
                seen++
                if (!c.visible || c.password) continue
                if (c.clickable || c.longClickable || c.editable || c.scrollable || c.checkable) continue
                val t = labelOf(c)
                if (t.isNotBlank() && !t.startsWith("hint: ")) {
                    out += if (t.length > MAX_CHILD_TEXT) t.take(MAX_CHILD_TEXT - 1) + "…" else t
                    if (out.size >= MAX_CHILD_PARTS) return
                }
                visit(c, depth + 1)
            }
        }
        visit(n, 0)
        return out.toList()
    }

    /** The secret [n] takes, judged from what the app says the field is (hint, id, description), never its text. */
    internal fun secretOf(n: NodeView): String? =
        SafetyPolicy.secretKind(n.password, n.editable, listOfNotNull(n.hint, n.viewId?.substringAfterLast('/'), n.contentDescription).joinToString(" "))

    internal fun labelOf(n: NodeView): String {
        if (n.password) return "•••"
        // A one-time-code or PIN field shows what it is, never what was typed into it.
        val text = if (n.editable && !n.text.isNullOrBlank() && secretOf(n) != null) "•••" else n.text
        val parts = listOfNotNull(text, n.contentDescription, n.hint?.let { "hint: $it" })
            .map { it.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.distinct()
        val s = parts.joinToString(" / ")
        return if (s.length > MAX_LABEL) s.take(MAX_LABEL - 1) + "…" else s
    }

    internal fun roleOf(n: NodeView): String {
        val c = n.className.substringAfterLast('.')
        return when {
            n.password -> "password-field"
            n.editable || c.contains("EditText") -> "field"
            c.contains("Switch") || c.contains("Toggle") -> "switch"
            c.contains("CheckBox") -> "checkbox"
            c.contains("RadioButton") -> "radio"
            c.contains("Button") -> "button"
            c.contains("Image") -> "image"
            n.scrollable || c.contains("Recycler") || c.contains("ListView") || c.contains("ScrollView") || c.contains("Pager") -> "list"
            c.contains("Tab") -> "tab"
            c.contains("TextView") -> "text"
            else -> "item"
        }
    }

    private fun line(n: SnapNode): String {
        val flags = if (n.flags.isEmpty()) "" else " (${n.flags.joinToString(",")})"
        val id = n.viewId?.substringAfterLast('/')?.let { " #$it" }.orEmpty()
        val secret = n.secret?.takeIf { !n.password }?.let { " [$it field: the user enters it]" }.orEmpty()
        return "[${n.id}] ${n.role} \"${n.label}\"$flags$id$secret @${n.bounds.centerX},${n.bounds.centerY}"
    }
}
