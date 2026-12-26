package dev.arc.launcher.data.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.arc.launcher.data.ai.ImagePart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * How many nodes one snapshot may visit. The reader keeps at most [ScreenReader.MAX_NODES] actionable ones, but it
 * walks the whole tree to find them; a web page or long list has thousands of nodes, each an IPC round trip.
 */
class NodeBudget(var left: Int = NodeBudget.DEFAULT) {
    companion object { const val DEFAULT = 2_500 }
}

/** [NodeView] over a live accessibility node. Children stop coming once [budget] is spent, which ends the tree walk. */
class NodeAdapter(val node: AccessibilityNodeInfo, private val budget: NodeBudget? = null) : NodeView {
    override val className: String get() = node.className?.toString().orEmpty()
    override val text: String? get() = node.text?.toString()
    override val contentDescription: String? get() = node.contentDescription?.toString()
    override val hint: String? get() = node.hintText?.toString()
    override val viewId: String? get() = node.viewIdResourceName
    override val clickable get() = node.isClickable
    override val longClickable get() = node.isLongClickable
    override val editable get() = node.isEditable
    override val scrollable get() = node.isScrollable
    override val checkable get() = node.isCheckable
    override val checked get() = node.isChecked
    override val selected get() = node.isSelected
    override val focused get() = node.isFocused
    override val password get() = node.isPassword
    override val visible get() = node.isVisibleToUser
    override val bounds: Box get() = Rect().also { node.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) }
    override val childCount get() = node.childCount
    override fun child(i: Int): NodeView? {
        if (budget != null) { if (budget.left <= 0) return null; budget.left-- }
        return node.getChild(i)?.let { NodeAdapter(it, budget) }
    }
}

/** Drives the phone through ARC's accessibility service. All UI calls happen on the main thread. */
class AndroidExecutor(private val service: AccessibilityService) : AgentExecutor {
    @Volatile private var lastEventAt = 0L

    /** Window content/state events, used to know when the UI has settled. */
    fun onEvent() {
        lastEventAt = SystemClock.uptimeMillis()
    }

    private fun screen(): Box {
        val wm = service.getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.let { Box(0, 0, it.width(), it.height()) }
        } else {
            service.resources.displayMetrics.let { Box(0, 0, it.widthPixels, it.heightPixels) }
        }
    }

    /**
     * Every interactive window (flagRetrieveInteractiveWindows), merged by [ScreenReader.merge] topmost first, so a
     * dialog, bottom sheet or permission prompt in its own window is seen together with the app under it. Falls back
     * to the active window alone when the window list is unavailable.
     */
    /**
     * Reading the tree happens off the main thread: AccessibilityNodeInfo and AccessibilityService.getWindows are
     * binder calls that any thread may make (the framework serialises them per process), and a long walk on the main
     * thread would stall the overlay, the Muse and the service's own event delivery. One thread, so walks never
     * overlap and the node cache is used in order; actions ([perform]) stay on the main thread.
     */
    private val snapshotThread = Executors.newSingleThreadExecutor { r -> Thread(r, "andy-snapshot").apply { priority = Thread.NORM_PRIORITY - 1 } }
        .asCoroutineDispatcher()

    override suspend fun snapshot(): ScreenSnapshot = withContext(snapshotThread) {
        val screen = screen()
        val budget = NodeBudget()
        val windows = runCatching { service.windows }.getOrNull().orEmpty()
        val views = windows.mapNotNull { w ->
            val kind = when (w.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> WindowKind.APP
                AccessibilityWindowInfo.TYPE_SYSTEM -> WindowKind.SYSTEM
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> WindowKind.INPUT_METHOD
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> WindowKind.OVERLAY
                else -> WindowKind.OTHER
            }
            // Only the app and system windows are read; the keyboard is just noted (its keys are noise).
            val root = if (kind == WindowKind.APP || kind == WindowKind.SYSTEM) w.root ?: return@mapNotNull null else null
            val b = Rect().also { w.getBoundsInScreen(it) }
            WindowView(
                root?.let { NodeAdapter(it, budget) }, root?.packageName?.toString().orEmpty(), w.title?.toString().orEmpty(), kind, w.layer,
                w.isActive, w.isFocused, Box(b.left, b.top, b.right, b.bottom),
            )
        }
        if (views.none { it.root != null }) {
            val root = service.rootInActiveWindow
            val title = windows.firstOrNull { it.isActive }?.title?.toString().orEmpty()
            return@withContext ScreenReader.snapshot(root?.let { NodeAdapter(it, budget) }, screen, root?.packageName?.toString().orEmpty(), title)
                .copy(keyboard = views.any { it.kind == WindowKind.INPUT_METHOD })
        }
        val blocklist = AgentSettings.get(service).blocklist.value
        ScreenReader.merge(views, screen) { SafetyPolicy.isBlocked(it, blocklist) }
    }

    override suspend fun perform(action: AgentAction, target: SnapNode?): String {
        // The Play build's last line of defence: no model-chosen tap, typing, scroll or key in another app
        // (see Autonomy). Direct user commands run under UserCommand; opening an app is an intent.
        if (!Autonomy.mayPerform(action, kotlin.coroutines.coroutineContext[UserCommand.Key] != null)) throw AgentFailure(Autonomy.REFUSED)
        return performChecked(action, target)
    }

    private suspend fun performChecked(action: AgentAction, target: SnapNode?): String = withContext(Dispatchers.Main) {
        val node = (target?.ref as? NodeAdapter)?.node
        if (node != null && target != null) {
            // The element must still be there, where the snapshot saw it: a gone or moved node is never tapped at
            // its old coordinates (whatever moved into them would get the tap).
            val alive = runCatching { node.refresh() }.getOrDefault(false)
            val now = runCatching { Rect().also { node.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) } }.getOrNull()
            if (!alive || now == null || now != target.bounds) throw AgentFailure("The screen changed; look again.")
        }
        try {
            performOn(action, target, node)
        } catch (e: AgentFailure) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            // dispatchGesture / startActivity / performAction can throw (a dead node, a disallowed launch, a gesture
            // while the service is shutting down): a failed step for the model, not a crash.
            throw AgentFailure("The phone refused that step (${e.javaClass.simpleName}).")
        }
    }

    private suspend fun performOn(action: AgentAction, target: SnapNode?, node: AccessibilityNodeInfo?): String {
        return when (action) {
            is AgentAction.Tap -> {
                val clickable = node?.let(::clickableSelfOrAncestor)
                if (clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
                    val b = target?.bounds ?: throw AgentFailure("Nothing to tap.")
                    if (!gesture(tapPath(b.centerX, b.centerY), 60)) throw AgentFailure("The tap didn't go through.")
                }
                "Tapped ${target?.label?.ifBlank { "element ${target.id}" }}."
            }
            is AgentAction.LongPress -> {
                if (node?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) != true) {
                    val b = target?.bounds ?: throw AgentFailure("Nothing to long-press.")
                    if (!gesture(tapPath(b.centerX, b.centerY), 650)) throw AgentFailure("The long-press didn't go through.")
                }
                "Long-pressed ${target?.label}."
            }
            is AgentAction.Type -> {
                if (node == null || target?.password == true) throw AgentFailure("Can't type there.")
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text) }
                if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    // Some fields ignore SET_TEXT: focus and paste instead.
                    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    if (!pasteVia(node, action.text)) throw AgentFailure("The field didn't accept text.")
                }
                "Typed the text."
            }
            is AgentAction.Scroll -> {
                val forward = action.direction == "down" || action.direction == "right"
                val directional = when (action.direction) {
                    "up" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP
                    "down" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN
                    "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT
                    else -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT
                }
                val done = node != null && (node.performAction(directional.id) ||
                    node.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))
                if (!done) {
                    val s = screen()
                    val cx = s.centerX; val cy = s.centerY
                    val d = (s.height * 0.3f).toInt(); val dx = (s.width * 0.3f).toInt()
                    val (x1, y1, x2, y2) = when (action.direction) {
                        "down" -> listOf(cx, cy + d, cx, cy - d)
                        "up" -> listOf(cx, cy - d, cx, cy + d)
                        "right" -> listOf(cx + dx, cy, cx - dx, cy)
                        else -> listOf(cx - dx, cy, cx + dx, cy)
                    }
                    if (!gesture(linePath(x1, y1, x2, y2), 320)) throw AgentFailure("Couldn't scroll.")
                }
                "Scrolled ${action.direction}."
            }
            is AgentAction.Swipe -> {
                if (!gesture(linePath(action.x1, action.y1, action.x2, action.y2), 320)) throw AgentFailure("The swipe didn't go through.")
                "Swiped."
            }
            is AgentAction.Global -> {
                val g = when (action.action) {
                    "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                    "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                    "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                    else -> AccessibilityService.GLOBAL_ACTION_BACK
                }
                if (!service.performGlobalAction(g)) throw AgentFailure("Couldn't press ${action.action}.")
                "Pressed ${action.action}."
            }
            is AgentAction.OpenApp -> {
                // An app the caller already chose is opened as chosen; only a bare name is resolved here.
                val (label, pkg) = action.packageName?.let { p -> (appLabel(p) ?: action.name) to p }
                    ?: resolveApp(action.name) ?: throw AgentFailure("No installed app matches \"${action.name}\".")
                val component = action.component?.let(ComponentName::unflattenFromString)?.takeIf { it.packageName == pkg }
                val intent = component?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(it) }
                    ?: service.packageManager.getLaunchIntentForPackage(pkg) ?: throw AgentFailure("$label can't be opened.")
                service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opened $label."
            }
            is AgentAction.Draw -> {
                if (action.resolved.isEmpty()) throw AgentFailure("Nothing to draw.")
                for (stroke in action.resolved) {
                    if (!drawStroke(stroke)) throw AgentFailure("The drawing was interrupted.")
                }
                "Drew it."
            }
            else -> throw AgentFailure("${action::class.simpleName} isn't something the phone can do directly.")
        }
    }

    /**
     * One stroke as a single continuous touch: long paths go out as continued gesture chunks, each starting where
     * the last ended, so the finger never lifts mid-line ([StrokeSplitter]).
     */
    private suspend fun drawStroke(stroke: Stroke): Boolean {
        if (stroke.isEmpty()) return true
        if (stroke.size == 1) return gesture(tapPath(stroke[0].x.toInt(), stroke[0].y.toInt()), 60)
        val chunks = StrokeSplitter.split(stroke)
        var prev: GestureDescription.StrokeDescription? = null
        chunks.forEachIndexed { i, c ->
            val path = Path().apply { moveTo(c[0].x, c[0].y); c.drop(1).forEach { lineTo(it.x, it.y) } }
            val more = i < chunks.lastIndex
            val ms = StrokeSplitter.durationMs(c)
            val sd = prev?.continueStroke(path, 0, ms, more) ?: GestureDescription.StrokeDescription(path, 0, ms, more)
            if (!dispatch(GestureDescription.Builder().addStroke(sd).build())) return false
            prev = sd
        }
        return true
    }

    /**
     * Pastes [text] into [node] through the clipboard. The clip is marked sensitive (Android 13+ hides it from the
     * clipboard preview and keyboard suggestions) and the user's previous clip is put back afterwards; when Android
     * won't let us read it, the clipboard is cleared so the typed text doesn't linger there.
     */
    private suspend fun pasteVia(node: AccessibilityNodeInfo, text: String): Boolean {
        val cm = service.getSystemService(ClipboardManager::class.java)
        val previous = runCatching { cm.primaryClip }.getOrNull()
        val clip = ClipData.newPlainText("muse", text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        cm.setPrimaryClip(clip)
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } finally {
            // Even when the task is cancelled mid-paste the user's clip comes back (or ours is cleared): a cancelled
            // delay must not leave the typed text on the clipboard.
            withContext(NonCancellable) {
                delay(250) // let the app read the clip before it changes back
                runCatching {
                    if (previous != null) cm.setPrimaryClip(previous)
                    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip()
                }
            }
        }
    }

    override suspend fun clickTarget(target: SnapNode): SnapNode? = withContext(Dispatchers.Main) {
        val node = (target.ref as? NodeAdapter)?.node ?: return@withContext null
        node.refresh()
        val clicked = clickableSelfOrAncestor(node) ?: return@withContext null
        if (clicked == node) return@withContext null
        val view = NodeAdapter(clicked)
        SnapNode(
            -1, ScreenReader.roleOf(view), ScreenReader.labelOf(view), emptyList(), view.bounds, view.password, view.editable, view.viewId, view,
            window = target.window, pkg = target.pkg, secret = ScreenReader.secretOf(view),
        )
    }

    override fun appLabel(packageName: String): String? = runCatching {
        val pm = service.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrNull()

    private fun clickableSelfOrAncestor(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun tapPath(x: Int, y: Int) = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
    private fun linePath(x1: Int, y1: Int, x2: Int, y2: Int) = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }

    private suspend fun gesture(path: Path, durationMs: Long): Boolean =
        dispatch(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build())

    private suspend fun dispatch(g: GestureDescription): Boolean = suspendCancellableCoroutine { cont ->
        val ok = service.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }

    override suspend fun settle() {
        val start = SystemClock.uptimeMillis()
        // 250 ms of quiet means the app has reacted; screens that never stop animating get 1.2 s at most.
        delay(150)
        while (SystemClock.uptimeMillis() - start < 1_200) {
            if (SystemClock.uptimeMillis() - lastEventAt >= 250) return
            delay(100)
        }
    }

    override suspend fun screenshot(): ImagePart? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val bitmap = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val soft = runCatching { hw?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                        hw?.recycle()
                        result.hardwareBuffer.close()
                        if (cont.isActive) cont.resume(soft) else soft?.recycle()
                    }
                    override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
                })
            }
        } ?: return null
        return withContext(Dispatchers.Default) {
            // Full-size screenshots are ~10-15 MB each: recycled as soon as the JPEG is made, not when the GC gets to them.
            var small: Bitmap? = null
            try {
                val scale = minOf(1f, 1024f / maxOf(bitmap.width, bitmap.height))
                small = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
                val out = ByteArrayOutputStream()
                small.compress(Bitmap.CompressFormat.JPEG, 70, out)
                ImagePart("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
            } finally {
                if (small != null && small !== bitmap) small.recycle()
                bitmap.recycle()
            }
        }
    }

    override fun resolveApp(name: String): Pair<String, String>? {
        val la = service.getSystemService(LauncherApps::class.java)
        val apps = la.getActivityList(null, Process.myUserHandle()).map { it.label.toString() to it.applicationInfo.packageName }
        val idx = LauncherCommands.resolve(name, apps.mapIndexed { i, p -> i to p.first }, useAliases = false) ?: return null
        return apps[idx]
    }
}
