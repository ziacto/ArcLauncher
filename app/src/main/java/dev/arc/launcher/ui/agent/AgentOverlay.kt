package dev.arc.launcher.ui.agent

import dev.arc.launcher.data.ai.MUSE_NAME
import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import dev.arc.launcher.data.agent.AgentAction
import dev.arc.launcher.data.agent.AgentController
import dev.arc.launcher.data.agent.AgentLook
import dev.arc.launcher.data.agent.AgentTheme
import dev.arc.launcher.data.agent.ArrowStyle
import dev.arc.launcher.data.agent.Box
import dev.arc.launcher.data.agent.SnapNode
import dev.arc.launcher.ui.theme.SkinKind
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.sin

/**
 * The agent's on-screen presence, drawn in TYPE_ACCESSIBILITY_OVERLAY windows from ARC's service:
 * a skin-styled pointer that glides to each target (tap ripple, typing caret, guide hint), a status pill
 * with STOP, and a card for confirmations/questions. Animates only while something is moving.
 */
class AgentOverlay(private val service: AccessibilityService) {
    private val ctx: Context = service
    private val wm = service.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)

    private var pointer: PointerView? = null
    private var pill: LinearLayout? = null
    private var pillText: TextView? = null
    private var card: LinearLayout? = null

    private val look: AgentLook get() = AgentTheme.look.value

    private fun baseParams(w: Int, h: Int, touchable: Boolean, focusable: Boolean = false) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
            (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    )

    /**
     * The pointer canvas covers the whole display, status and navigation bars included, because targets come in
     * screen coordinates. Without this, Android 11+ lays the window out below the status bar and every mark lands
     * one status-bar height too low.
     */
    private fun fullScreenParams() = baseParams(-1, -1, touchable = false).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun panelBg(): GradientDrawable = GradientDrawable().apply {
        val l = look
        setColor(l.panel)
        cornerRadius = dp(l.cornerDp)
        setStroke(dp(if (l.skin == SkinKind.RETRO) 2f else 1f).toInt(), l.accent)
    }

    private fun font(): Typeface = if (look.monospace) Typeface.MONOSPACE else Typeface.DEFAULT

    // ---- lifecycle ----

    /** The delayed teardown queued by [finish]; cancelled when a new task begins within its linger. */
    private var pendingEnd: Runnable? = null

    fun begin() = main.post {
        pendingEnd?.let(main::removeCallbacks); pendingEnd = null
        if (pointer == null) {
            pointer = PointerView(ctx).also { wm.addView(it, fullScreenParams()) }
        }
        if (pill == null) addPill()
        pointer?.park()
    }

    fun status(text: String) = main.post {
        pillText?.text = pillLabel(text)
    }

    fun finish(text: String) = main.post {
        pillText?.text = pillLabel("✓ $text")
        pointer?.fadeOut()
        pendingEnd?.let(main::removeCallbacks)
        pendingEnd = Runnable { end() }.also { main.postDelayed(it, 2600) }
    }

    fun end() = main.post {
        pendingEnd?.let(main::removeCallbacks); pendingEnd = null
        listOf(pointer, pill, card).forEach { v -> v?.let { runCatching { wm.removeView(it) } } }
        pointer = null; pill = null; pillText = null; card = null
    }

    private fun pillLabel(text: String): String = when (look.skin) {
        SkinKind.TERMINAL -> "> ${MUSE_NAME.lowercase()}: ${text.lowercase()}"
        SkinKind.HUD -> "// ${MUSE_NAME.uppercase()} · ${text.uppercase()}"
        SkinKind.RETRO -> "${MUSE_NAME.uppercase()}: ${text.uppercase()}"
        else -> "$MUSE_NAME · $text"
    }

    private fun addPill() {
        val l = look
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = panelBg()
            setPadding(dp(14f).toInt(), dp(8f).toInt(), dp(8f).toInt(), dp(8f).toInt())
        }
        val t = TextView(ctx).apply {
            // Big enough to read at arm's length: two lines rather than an ellipsis.
            setTextColor(l.ink); textSize = 16f; typeface = Typeface.create(font(), Typeface.BOLD); maxLines = 2
            setLineSpacing(0f, 1.1f)
            maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.68f).toInt()
            ellipsize = android.text.TextUtils.TruncateAt.END
            text = pillLabel("starting…")
        }
        val stop = Button(ctx).apply {
            text = if (l.skin == SkinKind.TERMINAL) "^C STOP" else "STOP"
            setTextColor(l.onAccent); textSize = 12f; typeface = font()
            background = GradientDrawable().apply { setColor(l.accent); cornerRadius = dp(l.cornerDp * 0.7f) }
            minHeight = dp(40f).toInt(); minimumHeight = dp(40f).toInt(); minWidth = dp(64f).toInt()
            contentDescription = "Stop $MUSE_NAME agent"
            setOnClickListener { AgentController.cancel() }
        }
        row.addView(t, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10f).toInt() })
        row.addView(stop, LinearLayout.LayoutParams(-2, dp(40f).toInt()))
        val p = baseParams(-2, -2, touchable = true).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(36f).toInt() }
        wm.addView(row, p)
        pill = row; pillText = t
    }

    // ---- cards ----

    fun showConfirm(description: String) = main.post {
        showCard(description, input = false, positive = confirmWord(description), negative = "CANCEL",
            onPositive = { AgentController.confirm(true) }, onNegative = { AgentController.confirm(false) })
    }

    fun showQuestion(question: String) = main.post {
        showCard(question, input = true, positive = "ANSWER", negative = "SKIP",
            onPositive = { AgentController.answer(it) }, onNegative = { AgentController.answer(null) })
    }

    /**
     * Take-over: the user's turn to enter a password, code or PIN. A compact card at the top (clear of the field and
     * the keyboard, and never focusable, so the app keeps the keyboard) with Continue and Stop; the pointer is parked.
     */
    fun showTakeOver(message: String) = main.post {
        pointer?.clearHint(); pointer?.park()
        showCard(message, input = false, positive = "CONTINUE", negative = "STOP",
            onPositive = { AgentController.resumeTakeOver() }, onNegative = { AgentController.cancel() },
            heading = "Your turn", atTop = true)
    }

    fun hideCard() = main.post {
        card?.let { runCatching { wm.removeView(it) } }
        card = null
    }

    private fun confirmWord(d: String): String {
        val w = d.lowercase()
        return when {
            "send" in w || "message" in w -> "SEND"
            "pay" in w || "buy" in w || "order" in w -> "PAY"
            "delete" in w || "remove" in w || "erase" in w -> "DELETE"
            "call" in w -> "CALL"
            "post" in w || "share" in w -> "POST"
            else -> "ALLOW"
        }
    }

    private fun showCard(
        text: String, input: Boolean, positive: String, negative: String, onPositive: (String?) -> Unit, onNegative: () -> Unit,
        heading: String? = null, atTop: Boolean = false,
    ) {
        card?.let { runCatching { wm.removeView(it) } }
        val l = look
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBg()
            setPadding(dp(20f).toInt(), dp(18f).toInt(), dp(20f).toInt(), dp(14f).toInt())
        }
        box.addView(TextView(ctx).apply {
            this.text = when {
                l.skin == SkinKind.HUD -> "// ${heading?.uppercase() ?: if (input) "QUESTION" else "CONFIRM"}"
                heading != null -> heading
                input -> "$MUSE_NAME asks"
                else -> "Confirm"
            }
            setTextColor(l.accent); textSize = 11f; typeface = font(); letterSpacing = 0.12f
        })
        box.addView(TextView(ctx).apply {
            this.text = text; setTextColor(l.ink); textSize = 16f
            setPadding(0, dp(8f).toInt(), 0, dp(12f).toInt())
        })
        val field = if (input) EditText(ctx).apply {
            setTextColor(l.ink); setHintTextColor(l.inkDim); hint = "Type an answer, or tell $MUSE_NAME"
            inputType = InputType.TYPE_CLASS_TEXT; textSize = 15f
        }.also { box.addView(it) } else null
        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        fun btn(label: String, filled: Boolean, onClick: () -> Unit) = Button(ctx).apply {
            this.text = label; typeface = font(); textSize = 13f
            setTextColor(if (filled) l.onAccent else l.ink)
            background = GradientDrawable().apply {
                cornerRadius = dp(l.cornerDp * 0.7f)
                if (filled) setColor(l.accent) else { setColor(Color.TRANSPARENT); setStroke(dp(1f).toInt(), l.inkDim) }
            }
            minHeight = dp(48f).toInt(); minimumHeight = dp(48f).toInt(); minWidth = dp(96f).toInt()
            setOnClickListener { onClick(); hideCard() }
        }
        buttons.addView(btn(negative, false, onNegative), LinearLayout.LayoutParams(-2, dp(48f).toInt()).apply { marginEnd = dp(10f).toInt() })
        buttons.addView(btn(positive, true) { onPositive(field?.text?.toString()?.takeIf { it.isNotBlank() }) }, LinearLayout.LayoutParams(-2, dp(48f).toInt()))
        box.addView(buttons)
        val width = (ctx.resources.displayMetrics.widthPixels - dp(32f)).toInt().coerceAtMost(dp(520f).toInt())
        val p = baseParams(width, -2, touchable = true, focusable = input).apply {
            gravity = (if (atTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
            y = dp(if (atTop) 104f else 96f).toInt() // at the top: just under the status pill
            if (input) softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        wm.addView(box, p)
        card = box
        field?.requestFocus()
    }

    // ---- pointer ----

    /** Glides the pointer to [target] (or a sensible spot for global actions). Returns after the glide. */
    suspend fun pointAt(action: AgentAction, target: SnapNode?, hint: String?) {
        // begin() adds the pointer on the main thread; queue behind it so a call right after begin() still glides.
        val v = suspendCancellableCoroutine<PointerView?> { cont -> main.post { if (cont.isActive) cont.resume(pointer) } } ?: return
        val b = target?.bounds
        val dm = ctx.resources.displayMetrics
        val (x, y) = when {
            b != null -> b.centerX.toFloat() to b.centerY.toFloat()
            action is AgentAction.Global && action.action == "back" -> dp(28f) to dm.heightPixels - dp(28f)
            action is AgentAction.Global -> dm.widthPixels / 2f to dm.heightPixels - dp(28f)
            action is AgentAction.Swipe -> action.x1.toFloat() to action.y1.toFloat()
            else -> dm.widthPixels / 2f to dm.heightPixels / 2f
        }
        suspendCancellableCoroutine { cont ->
            main.post { v.glideTo(x, y, b) { if (cont.isActive) cont.resume(Unit) } }
        }
        main.post {
            if (hint != null) v.showHint(hint) else when (action) {
                is AgentAction.Type -> v.typing()
                else -> v.pulse()
            }
        }
    }

    fun clearHint() = main.post { pointer?.clearHint(); pointer?.park() }

    /** Voice mouse: glides the pointer to screen point ([x], [y]), framing [box] if given. Returns after the glide. */
    suspend fun moveTo(x: Float, y: Float, box: Box?) {
        val v = suspendCancellableCoroutine<PointerView?> { cont -> main.post { if (cont.isActive) cont.resume(pointer) } } ?: return
        suspendCancellableCoroutine { cont -> main.post { v.glideTo(x, y, box) { if (cont.isActive) cont.resume(Unit) } } }
    }

    /** Voice mouse: the click ripple where the pointer is. */
    fun pulse() = main.post { pointer?.pulse() }

    /** Full-screen, non-touchable canvas with the skin-specific pointer. */
    private inner class PointerView(context: Context) : View(context) {
        private var px = -1f; private var py = -1f
        private var target: Box? = null
        private val trail = ArrayDeque<Pair<Float, Float>>()
        private var pulseStart = 0L
        private var typingUntil = 0L
        private var hint: String? = null
        private var alphaMul = 1f
        private var anim: ValueAnimator? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(dp(10f), BlurMaskFilter.Blur.NORMAL) }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(13f) }

        init { setLayerType(LAYER_TYPE_SOFTWARE, null) } // blur mask filters on every API we support

        private fun animationsOn() = ValueAnimator.areAnimatorsEnabled()

        fun park() {
            val dm = resources.displayMetrics
            val x = dm.widthPixels - dp(18f); val y = dm.heightPixels * 0.45f
            if (px < 0) { px = x; py = y; invalidate() } else glideTo(x, y, null) {}
            target = null
        }

        fun glideTo(x: Float, y: Float, box: Box?, onEnd: () -> Unit) {
            anim?.cancel()
            target = box
            alphaMul = 1f
            if (!animationsOn() || px < 0) {
                px = x; py = y; trail.clear(); invalidate(); onEnd(); return
            }
            val sx = px; val sy = py
            val dist = kotlin.math.hypot(x - sx, y - sy)
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                // Quick, Freedive-like glide: long enough to follow by eye, short enough not to slow each step.
                duration = (150 + dist / resources.displayMetrics.heightPixels * 100).toLong().coerceIn(150, 250)
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    // A slight arc makes the glide feel hand-guided rather than robotic.
                    val lift = sin(t * PI).toFloat() * dp(24f)
                    px = sx + (x - sx) * t; py = sy + (y - sy) * t - lift
                    trail.addLast(px to py); while (trail.size > 14) trail.removeFirst()
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) { px = x; py = y; invalidate(); onEnd() }
                })
                start()
            }
        }

        fun pulse() { pulseStart = SystemClock.uptimeMillis(); tick(420) }
        fun typing() { typingUntil = SystemClock.uptimeMillis() + 900; tick(900) }
        fun showHint(h: String) { hint = h; pulseStart = SystemClock.uptimeMillis(); invalidate() }
        fun clearHint() { hint = null; invalidate() }

        fun fadeOut() {
            if (!animationsOn()) { alphaMul = 0f; invalidate(); return }
            ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 500
                addUpdateListener { alphaMul = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        /** Redraw for [ms] (pulse/caret); nothing is scheduled afterwards, so idle costs no frames. */
        private fun tick(ms: Long) {
            val end = SystemClock.uptimeMillis() + ms
            val r = object : Runnable {
                override fun run() { invalidate(); if (SystemClock.uptimeMillis() < end) postOnAnimation(this) else invalidate() }
            }
            postOnAnimation(r)
        }

        private val onScreen = IntArray(2)

        override fun onDraw(canvas: Canvas) {
            if (px < 0 || alphaMul <= 0f) return
            // Everything below is in screen coordinates; shift by wherever the system actually placed this window.
            getLocationOnScreen(onScreen)
            canvas.translate(-onScreen[0].toFloat(), -onScreen[1].toFloat())
            val l = look
            val a = (255 * alphaMul).toInt()
            target?.let { drawTarget(canvas, it, l, a) }
            drawTrail(canvas, l, a)
            drawPointer(canvas, l, a)
            drawPulse(canvas, l)
            drawCaret(canvas, l)
            hint?.let { drawHint(canvas, it, l) }
            // Guide mode keeps a gentle breathing ring on the target while waiting for the user.
            if (hint != null) postInvalidateOnAnimation()
        }

        private fun drawTarget(c: Canvas, b: Box, l: AgentLook, a: Int) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(2f); paint.color = l.accent; paint.alpha = a
            val r = RectF(b.left - dp(4f), b.top - dp(4f), b.right + dp(4f), b.bottom + dp(4f))
            when (l.arrow) {
                ArrowStyle.CHEVRON -> { // bracket corners
                    val k = dp(10f)
                    listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom).forEach { (x, y) ->
                        val sx = if (x == r.left) 1 else -1; val sy = if (y == r.top) 1 else -1
                        c.drawLine(x, y, x + k * sx, y, paint); c.drawLine(x, y, x, y + k * sy, paint)
                    }
                }
                ArrowStyle.PIXEL -> { paint.isAntiAlias = false; c.drawRect(r, paint); paint.isAntiAlias = true }
                ArrowStyle.SHARD -> c.drawCircle(r.centerX(), r.centerY(), maxOf(r.width(), r.height()) / 2f + dp(4f), paint)
                ArrowStyle.CIRCLE -> { paint.color = Color.WHITE; paint.alpha = a / 2; c.drawRoundRect(r, dp(12f), dp(12f), paint) }
                else -> c.drawRoundRect(r, dp(10f), dp(10f), paint)
            }
        }

        private fun drawTrail(c: Canvas, l: AgentLook, a: Int) {
            if (trail.size < 2) return
            paint.style = Paint.Style.FILL
            trail.forEachIndexed { i, (x, y) ->
                val f = (i + 1f) / trail.size
                when (l.arrow) {
                    ArrowStyle.BLOCK_CURSOR -> { text.color = l.accent; text.alpha = (a * f * 0.6f).toInt(); text.typeface = Typeface.MONOSPACE; c.drawText(if (i % 2 == 0) "1" else "0", x, y, text) }
                    ArrowStyle.EMBER -> { paint.color = blend(0xFFFFE082.toInt(), l.accent, f); paint.alpha = (a * f).toInt(); c.drawCircle(x + sin(i * 1.7f) * dp(4f), y + dp(3f) * (1 - f), dp(1.5f + 2f * f), paint) }
                    ArrowStyle.PIXEL -> Unit
                    ArrowStyle.CIRCLE -> Unit
                    else -> { paint.color = l.accent; paint.alpha = (a * f * 0.35f).toInt(); c.drawCircle(x, y, dp(2f + 4f * f), paint) }
                }
            }
        }

        private fun drawPointer(c: Canvas, l: AgentLook, a: Int) {
            val x = px; val y = py
            paint.style = Paint.Style.FILL
            when (l.arrow) {
                ArrowStyle.CHEVRON -> {
                    val p = Path().apply { moveTo(x, y); lineTo(x + dp(6f), y + dp(22f)); lineTo(x + dp(11f), y + dp(13f)); lineTo(x + dp(21f), y + dp(11f)); close() }
                    glow.color = l.accent; glow.alpha = a / 2; c.drawPath(p, glow)
                    paint.color = l.accent; paint.alpha = a; c.drawPath(p, paint)
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1.2f); paint.color = Color.WHITE; paint.alpha = a; c.drawPath(p, paint)
                }
                ArrowStyle.BLOCK_CURSOR -> {
                    val on = (SystemClock.uptimeMillis() / 450) % 2 == 0L || anim?.isRunning == true
                    if (on) { paint.color = l.accent; paint.alpha = a; c.drawRect(x, y - dp(10f), x + dp(10f), y + dp(10f), paint) }
                    if (anim?.isRunning != true) postInvalidateDelayed(450)
                }
                ArrowStyle.EMBER -> {
                    glow.color = l.accent; glow.alpha = a; c.drawCircle(x, y, dp(10f), glow)
                    paint.shader = RadialGradient(x, y, dp(7f), intArrayOf(0xFFFFF3C4.toInt(), l.accent, Color.TRANSPARENT), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
                    paint.alpha = a; c.drawCircle(x, y, dp(7f), paint); paint.shader = null
                }
                ArrowStyle.SHARD -> {
                    val p = Path().apply { moveTo(x, y - dp(12f)); lineTo(x + dp(6f), y); lineTo(x, y + dp(12f)); lineTo(x - dp(6f), y); close() }
                    glow.color = l.accent; glow.alpha = a / 2; c.drawPath(p, glow)
                    paint.color = blend(Color.WHITE, l.accent, .4f); paint.alpha = a; c.drawPath(p, paint)
                }
                ArrowStyle.DROPLET -> {
                    val p = Path().apply {
                        moveTo(x, y - dp(13f))
                        cubicTo(x + dp(10f), y - dp(2f), x + dp(8f), y + dp(9f), x, y + dp(9f))
                        cubicTo(x - dp(8f), y + dp(9f), x - dp(10f), y - dp(2f), x, y - dp(13f)); close()
                    }
                    glow.color = l.accent; glow.alpha = a / 2; c.drawPath(p, glow)
                    paint.color = l.accent; paint.alpha = (a * .85f).toInt(); c.drawPath(p, paint)
                }
                ArrowStyle.WISP -> {
                    paint.shader = RadialGradient(x, y, dp(16f), intArrayOf(blend(Color.WHITE, l.accent, .3f), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
                    paint.alpha = a; c.drawCircle(x, y, dp(16f), paint); paint.shader = null
                }
                ArrowStyle.PIXEL -> {
                    paint.isAntiAlias = false; paint.color = l.accent; paint.alpha = a
                    val s = dp(3f)
                    // Chunky 7-row arrow, one square per pixel.
                    val rows = listOf(1, 2, 3, 4, 5, 3, 1)
                    rows.forEachIndexed { r, w -> for (k in 0 until w) c.drawRect(x + k * s, y + r * s, x + (k + 1) * s, y + (r + 1) * s, paint) }
                    paint.isAntiAlias = true
                }
                ArrowStyle.CIRCLE -> {
                    paint.color = Color.WHITE; paint.alpha = (a * .9f).toInt(); c.drawCircle(x, y, dp(9f), paint)
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1.5f); paint.color = Color.BLACK; paint.alpha = a / 3; c.drawCircle(x, y, dp(9f), paint)
                }
            }
            if (l.gala) { paint.style = Paint.Style.FILL; paint.color = 0xFFFFD54F.toInt(); paint.alpha = a; c.drawCircle(x + dp(14f), y - dp(6f), dp(2f), paint) }
        }

        private fun drawPulse(c: Canvas, l: AgentLook) {
            val t = (SystemClock.uptimeMillis() - pulseStart) / 420f
            if (t !in 0f..1f && hint == null) return
            val tt = if (hint != null) ((SystemClock.uptimeMillis() - pulseStart) % 1400) / 1400f else t
            paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(2f) * (1 - tt) + dp(.5f)
            paint.color = if (l.arrow == ArrowStyle.CIRCLE) Color.WHITE else l.accent
            paint.alpha = (255 * (1 - tt)).toInt()
            paint.isAntiAlias = l.arrow != ArrowStyle.PIXEL
            if (l.arrow == ArrowStyle.PIXEL) {
                val r = dp(8f + 22f * tt); c.drawRect(px - r, py - r, px + r, py + r, paint)
            } else c.drawCircle(px, py, dp(8f + 26f * tt), paint)
            paint.isAntiAlias = true
        }

        private fun drawCaret(c: Canvas, l: AgentLook) {
            if (SystemClock.uptimeMillis() > typingUntil) return
            val b = target ?: return
            val on = (SystemClock.uptimeMillis() / 200) % 2 == 0L
            if (!on) return
            paint.style = Paint.Style.FILL; paint.color = l.accent; paint.alpha = 255
            val x = b.left + dp(12f); c.drawRect(x, b.centerY - dp(10f), x + dp(2f), b.centerY + dp(10f), paint)
        }

        private fun drawHint(c: Canvas, h: String, l: AgentLook) {
            text.color = l.ink; text.typeface = if (l.monospace) Typeface.MONOSPACE else Typeface.DEFAULT; text.alpha = 255
            val w = text.measureText(h) + dp(24f)
            val left = (px - w / 2).coerceIn(dp(8f), width - w - dp(8f))
            val above = py > height * 0.25f
            val top = if (above) py - dp(64f) else py + dp(34f)
            val r = RectF(left, top, left + w, top + dp(34f))
            paint.style = Paint.Style.FILL; paint.color = l.panel; paint.alpha = 240; c.drawRoundRect(r, dp(l.cornerDp), dp(l.cornerDp), paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1f); paint.color = l.accent; paint.alpha = 255; c.drawRoundRect(r, dp(l.cornerDp), dp(l.cornerDp), paint)
            c.drawText(h, r.left + dp(12f), r.centerY() + dp(4.5f), text)
        }

        private fun blend(a: Int, b: Int, t: Float): Int {
            fun ch(s: Int) = (((a shr s) and 0xFF) * (1 - t) + ((b shr s) and 0xFF) * t).toInt() shl s
            return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
        }
    }

}
