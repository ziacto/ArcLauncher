package dev.arc.launcher.ui.muse

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import dev.arc.launcher.LockService
import dev.arc.launcher.data.agent.AgentLook
import dev.arc.launcher.data.agent.AgentTheme
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.data.ai.Muse
import dev.arc.launcher.data.ai.MusePhase
import dev.arc.launcher.data.ai.MuseUi
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.ui.theme.SkinKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/** The four things Andy's speech buttons do, wherever they are drawn. */
enum class SpeechAction(val word: String) { PAUSE("pause"), RESUME("resume"), STOP("stop"), REPLAY("replay") }

/**
 * Glyphs and labels for the speech buttons in each skin's idiom, shared by the floating controls and the
 * chips in Andy's panel so both read the same. Only text-presentation symbols: ⏸ ⏹ ⏯ would turn into colour
 * emoji, and ▶ carries U+FE0E so it never does.
 */
object SpeechGlyphs {
    private const val TEXT_STYLE = "︎"

    fun glyph(kind: SkinKind, action: SpeechAction): String = if (kind == SkinKind.TERMINAL) {
        when (action) {
            SpeechAction.PAUSE -> "[||]"
            SpeechAction.RESUME -> "[>]"
            SpeechAction.STOP -> "[■]"
            SpeechAction.REPLAY -> "[↻]"
        }
    } else {
        when (action) {
            SpeechAction.PAUSE -> "❚❚"
            SpeechAction.RESUME -> "▶$TEXT_STYLE"
            SpeechAction.STOP -> "■"
            SpeechAction.REPLAY -> "↻"
        }
    }

    /** Glyph plus word, cased the way the skin writes its titles. */
    fun chip(kind: SkinKind, action: SpeechAction): String = "${glyph(kind, action)} ${cased(kind, action.word)}"

    /** The bar's heading, matching the agent status pill ("// ANDY", "> andy", …). */
    fun heading(kind: SkinKind): String = when (kind) {
        SkinKind.HUD -> "// ${MUSE_NAME.uppercase()}"
        SkinKind.TERMINAL -> "> ${MUSE_NAME.lowercase()}"
        else -> cased(kind, MUSE_NAME)
    }

    private fun cased(kind: SkinKind, text: String): String = when (kind) {
        SkinKind.HUD, SkinKind.EMBER, SkinKind.RETRO -> text.uppercase(Locale.ROOT)
        SkinKind.TERMINAL, SkinKind.DRIFT -> text.lowercase(Locale.ROOT)
        else -> text.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
    }

    fun description(action: SpeechAction): String = when (action) {
        SpeechAction.PAUSE -> "Pause $MUSE_NAME"
        SpeechAction.RESUME -> "Resume $MUSE_NAME"
        SpeechAction.STOP -> "Stop $MUSE_NAME"
        SpeechAction.REPLAY -> "Say it again"
    }
}

/**
 * Media-style controls that float over any app while Andy is talking: Pause / Resume, Stop and Replay. Andy often
 * speaks with its panel closed (hands-free, after a task, reading an article), and saying "stop" isn't always
 * possible, so there is always something to tap. Drawn as an accessibility overlay by Andy's own service, so it
 * needs no "draw over other apps" permission; hidden while Andy's panel (which has the same buttons) is open, and a
 * few seconds after speech ends. It can be dragged up or down the screen edge. Styled from [AgentTheme.look] as a
 * sibling of the agent's status pill: same panel, stroke and type, buttons in the skin's chip shape.
 */
object SpeechControls {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var view: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var hideLater: Runnable? = null

    /** Starts following [muse]'s speech state (idempotent). Called once Andy exists. */
    fun watch(muse: Muse) {
        if (watching?.isActive == true) return
        watching = scope.launch {
            combine(muse.ui, VoiceHooks.musePanelVisible) { ui, panel -> ui to panel }.collect { (ui, panel) ->
                update(muse, ui, panel)
            }
        }
    }

    private fun update(muse: Muse, ui: MuseUi, panelOpen: Boolean) {
        val speaking = ui.phase == MusePhase.Speaking
        val show = !panelOpen && (speaking || ui.paused)
        if (show) {
            hideLater?.let(main::removeCallbacks)
            render(muse, ui)
        } else if (view != null && hideLater == null) {
            // Linger a moment after the voice stops so Replay can still be tapped.
            val r = Runnable { remove(); hideLater = null }
            hideLater = r
            main.postDelayed(r, if (panelOpen) 0L else 4_000L)
        }
    }

    private fun render(muse: Muse, ui: MuseUi) {
        val host = LockService.overlayHost() ?: return
        val dp = host.resources.displayMetrics.density
        val bar = view ?: LinearLayout(host).also { v ->
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; x = (6 * dp).toInt(); y = 0 }
            dragToMove(v, lp, host.getSystemService(WindowManager::class.java))
            runCatching { host.getSystemService(WindowManager::class.java).addView(v, lp) }.onFailure { return }
            view = v
            params = lp
        }
        // Restyled on every update, so a theme change while Andy talks is picked up too.
        style(bar, AgentTheme.look.value, ui.paused) { action ->
            when (action) {
                SpeechAction.PAUSE -> muse.pauseTalking()
                SpeechAction.RESUME -> muse.resumeTalking()
                SpeechAction.STOP -> muse.stopTalking()
                SpeechAction.REPLAY -> muse.replayAnswer()
            }
        }
    }

    /** Builds the bar off-screen (used by tests and previews to see every skin). */
    fun build(ctx: Context, look: AgentLook, paused: Boolean, onAction: (SpeechAction) -> Unit = {}): LinearLayout =
        LinearLayout(ctx).also { style(it, look, paused, onAction) }

    /** Fills [bar] with the heading and buttons for [look]: Pause or Resume (filled accent), Stop, Replay. */
    fun style(bar: LinearLayout, look: AgentLook, paused: Boolean, onAction: (SpeechAction) -> Unit) {
        val ctx = bar.context
        val dp = ctx.resources.displayMetrics.density
        bar.orientation = LinearLayout.VERTICAL
        bar.gravity = Gravity.CENTER_HORIZONTAL
        val pad = (8 * dp).toInt()
        bar.setPadding(pad, (10 * dp).toInt(), pad, pad)
        // Same panel as the agent's status pill (AgentOverlay.panelBg).
        bar.background = GradientDrawable().apply {
            setColor(look.panel)
            cornerRadius = look.cornerDp * dp
            setStroke((strokeDp(look) * dp).toInt(), look.accent)
        }
        bar.elevation = 6 * dp
        bar.removeAllViews()
        bar.addView(heading(ctx, look))
        val first = if (paused) SpeechAction.RESUME else SpeechAction.PAUSE
        bar.addView(button(ctx, look, first, primary = true, onAction))
        bar.addView(button(ctx, look, SpeechAction.STOP, primary = false, onAction))
        bar.addView(button(ctx, look, SpeechAction.REPLAY, primary = false, onAction))
    }

    private fun strokeDp(look: AgentLook) = if (look.skin == SkinKind.RETRO) 2f else 1f

    private fun typeface(look: AgentLook): Typeface =
        Typeface.create(if (look.monospace) Typeface.MONOSPACE else Typeface.DEFAULT, Typeface.BOLD)

    private fun remove() {
        val v = view ?: return
        runCatching { LockService.overlayHost()?.getSystemService(WindowManager::class.java)?.removeView(v) }
        view = null
        params = null
    }

    private fun heading(ctx: Context, look: AgentLook) = TextView(ctx).apply {
        text = SpeechGlyphs.heading(look.skin)
        setTextColor(look.accent)
        textSize = 10f
        letterSpacing = if (look.monospace) 0.08f else 0.04f
        typeface = typeface(look)
        includeFontPadding = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setPadding(0, 0, 0, (2 * ctx.resources.displayMetrics.density).toInt())
    }

    /**
     * A 48 dp button in the skin's chip shape, labelled for TalkBack. The main action is filled with the accent
     * (like the pill's STOP); the others are outlined, like the agent card's secondary button.
     */
    private fun button(ctx: Context, look: AgentLook, action: SpeechAction, primary: Boolean, onAction: (SpeechAction) -> Unit) =
        TextView(ctx).apply {
            val dp = ctx.resources.displayMetrics.density
            text = SpeechGlyphs.glyph(look.skin, action)
            // ↻ draws optically smaller than ❚❚ / ■ / ▶ at the same size, so it gets a little more.
            textSize = when {
                look.skin == SkinKind.TERMINAL -> 13f
                action == SpeechAction.REPLAY -> 21f
                else -> 17f
            }
            typeface = typeface(look)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(if (primary) look.onAccent else look.ink)
            contentDescription = SpeechGlyphs.description(action)
            val stroke = if (primary) 0f else strokeDp(look) * dp
            background = chipDrawable(look, if (primary) look.accent else 0, if (primary) 0 else look.inkDim, stroke, dp)
            val size = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply { topMargin = (6 * dp).toInt() }
            setOnClickListener { onAction(action) }
        }

    /** The skin's chip shape (Skin.chipShape): cut corners for HUD, square for Retro, pills for the soft skins. */
    private fun chipDrawable(look: AgentLook, fill: Int, stroke: Int, strokeW: Float, dp: Float): Drawable = when (look.skin) {
        SkinKind.HUD -> CutCornerDrawable(fill, stroke, strokeW, 10 * dp)
        else -> GradientDrawable().apply {
            when (look.skin) {
                SkinKind.FROST, SkinKind.DRIFT, SkinKind.MINIMAL -> shape = GradientDrawable.OVAL
                else -> cornerRadius = dp * when (look.skin) {
                    SkinKind.RETRO -> 0f
                    SkinKind.TERMINAL -> 3f
                    SkinKind.EMBER -> 12f
                    else -> 18f // DEPTH
                }
            }
            setColor(fill)
            if (strokeW > 0f) setStroke(strokeW.toInt().coerceAtLeast(1), stroke)
        }
    }

    /** The HUD's CutCornerShape(topStart, bottomEnd) as a View drawable. */
    private class CutCornerDrawable(private val fill: Int, private val stroke: Int, private val strokeW: Float, private val cut: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = strokeW / 2f
            val l = b.left + inset
            val t = b.top + inset
            val r = b.right - inset
            val btm = b.bottom - inset
            path.reset()
            path.moveTo(l + cut, t); path.lineTo(r, t); path.lineTo(r, btm - cut)
            path.lineTo(r - cut, btm); path.lineTo(l, btm); path.lineTo(l, t + cut); path.close()
            if (fill != 0) {
                paint.style = Paint.Style.FILL; paint.color = fill
                canvas.drawPath(path, paint)
            }
            if (strokeW > 0f) {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = strokeW; paint.color = stroke
                canvas.drawPath(path, paint)
            }
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Vertical drag along the edge; a short touch still counts as a tap on the buttons. */
    @SuppressLint("ClickableViewAccessibility")
    private fun dragToMove(v: View, lp: WindowManager.LayoutParams, wm: WindowManager) {
        var startY = 0f
        var startOffset = 0
        var dragging = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startY = e.rawY; startOffset = lp.y; dragging = false; false }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - startY
                    if (abs(dy) > 12 * v.resources.displayMetrics.density) dragging = true
                    if (dragging) { lp.y = startOffset + dy.toInt(); runCatching { wm.updateViewLayout(v, lp) } }
                    dragging
                }
                else -> dragging
            }
        }
    }
}
