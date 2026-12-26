@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.overlay

import dev.arc.launcher.ui.theme.pageEdgeFade
import dev.arc.launcher.ui.theme.Radius
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Sans
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.data.CustomTheme
import dev.arc.launcher.data.CustomThemes
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudShape
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.IconStyle
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.SkinTitle
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.ui.theme.Element
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.skinScreen
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private val BgPresets = listOf(0xFF05070A, 0xFF020C16, 0xFF110503, 0xFF050C18, 0xFF010802, 0xFF0D0716).map { it.toInt() }

private enum class Target(val label: String) { ACCENT("ACCENT"), SECONDARY("SECONDARY"), BACKGROUND("BACKGROUND") }

/** "MY THEMES" in STYLE: the user's themes, a + NEW chip; long-press a theme to edit or delete it. */
@Composable
fun MyThemeSwatches(selected: Int, onSelect: (Int) -> Unit, onEdit: (Int?) -> Unit) {
    val c = LocalArc.current
    val themes by CustomThemes.themes.collectAsStateWithLifecycle()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.gap), verticalArrangement = Arrangement.spacedBy(Space.gap)) {
        for (t in themes) {
            val on = t.id == selected
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp)) {
                Box(
                    Modifier
                        .size(60.dp)
                        .border(if (on) 2.dp else 1.dp, if (on) c.text else Color(t.accent).copy(alpha = .5f), HudShape)
                        .padding(5.dp)
                        .background(Brush.verticalGradient(listOf(Color(t.bg), Color(t.accent))), HudShape)
                        .combinedClickable(onLongClick = { onEdit(t.id) }, onClick = { onSelect(t.id) })
                        .semantics { contentDescription = "${t.name} custom theme. Long-press to edit." },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(14.dp).background(Color(t.secondary), CircleShape)) }
                HudText(t.name.uppercase(), Modifier.padding(top = 6.dp), color = if (on) c.accent else c.textDim, size = 11.sp, spacing = 1.sp)
            }
        }
        if (themes.size < CustomThemes.MAX) HudChip("+ NEW", color = c.text) { onEdit(null) }
    }
}

/** Full-screen theme builder: colours, element, glass, icon style, live preview, share and import. */
@Composable
fun ThemeBuilderScreen(visible: Boolean, vm: MainViewModel, editId: Int?, onClose: () -> Unit) {
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
            val c = LocalArc.current
            val ctx = LocalContext.current
            val start = remember(editId) {
                editId?.let(CustomThemes::get) ?: CustomTheme(
                    id = -1, name = "MY THEME", accent = c.accent.toArgb(), secondary = c.secondary.toArgb(),
                    bg = BgPresets[0], element = Element.None, glass = 1f, iconStyle = vm.prefs.iconStyle.value,
                )
            }
            var draft by remember(start) { mutableStateOf(start) }
            var target by remember { mutableStateOf(Target.ACCENT) }
            var sharing by remember { mutableStateOf<String?>(null) }
            var importText by remember { mutableStateOf("") }
            var importError by remember { mutableStateOf<String?>(null) }

            fun apply(t: CustomTheme) {
                val saved = CustomThemes.save(t)
                if (saved == null) {
                    dev.arc.launcher.ui.HudToast.show(ctx, "You can keep up to ${CustomThemes.MAX} themes")
                    return
                }
                vm.prefs.setAccent(saved.id)
                vm.prefs.setIconStyle(saved.iconStyle)
                vm.prefs.glass.set(saved.glass > 0.05f)
                onClose()
            }

            Box(Modifier.fillMaxSize().skinScreen(skin).pointerInput(Unit) { detectTapGestures { } }) {
                Column(
                    Modifier.fillMaxSize().readableWidth().statusBarsPadding().navigationBarsPadding().padding(horizontal = Space.gutter),
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = Space.titleRow).padding(top = Space.screenTop, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                        SkinTitle(if (editId == null) "New theme" else "Edit theme", onClick = onClose)
                    }
                    Column(Modifier.weight(1f).pageEdgeFade().verticalScroll(rememberScrollState())) {
                        ThemePreview(draft, Modifier.fillMaxWidth().height(170.dp))
                        SectionLabel("NAME")
                        BasicTextField(
                            draft.name,
                            { draft = draft.copy(name = it.take(18)) },
                            Modifier.fillMaxWidth().border(1.dp, c.accent.copy(alpha = .6f), Shapes.s).padding(Space.m),
                            singleLine = true,
                            textStyle = TextStyle(fontFamily = Sans, color = c.text, fontSize = 16.sp),
                            cursorBrush = SolidColor(c.accent),
                        )
                        SectionLabel("COLOURS")
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                            Target.entries.forEach { t -> HudChip(t.label, selected = target == t) { target = t } }
                        }
                        val current = when (target) {
                            Target.ACCENT -> draft.accent
                            Target.SECONDARY -> draft.secondary
                            Target.BACKGROUND -> draft.bg
                        }
                        fun set(argb: Int) {
                            draft = when (target) {
                                Target.ACCENT -> draft.copy(accent = argb)
                                Target.SECONDARY -> draft.copy(secondary = argb)
                                Target.BACKGROUND -> draft.copy(bg = CustomThemes.darken(argb))
                            }
                        }
                        if (target == Target.BACKGROUND) {
                            Row(Modifier.padding(top = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                                BgPresets.forEach { p ->
                                    Box(
                                        Modifier.size(38.dp).background(Color(p), CircleShape)
                                            .border(if (draft.bg == p) 2.dp else 1.dp, if (draft.bg == p) c.accent else c.textDim, CircleShape)
                                            .combinedClickable(onClick = { set(p) })
                                            .semantics { contentDescription = "Background preset ${CustomThemes.hex(p)}" },
                                    )
                                }
                            }
                        }
                        ColorPicker(current, ::set, Modifier.padding(top = Space.m))
                        SectionLabel("ELEMENT")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                            CustomThemes.elements.forEach { e ->
                                HudChip(if (e == Element.None) "NONE" else e.name.uppercase(), selected = draft.element == e) { draft = draft.copy(element = e) }
                            }
                        }
                        SectionLabel("GLASS  %.1f".format(draft.glass))
                        ValueSlider(draft.glass / 1.5f, { draft = draft.copy(glass = (it * 1.5f * 10).toInt() / 10f) }, Modifier.fillMaxWidth().height(36.dp))
                        SectionLabel("ICONS")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                            IconStyle.names.forEachIndexed { i, n -> HudChip(n, selected = draft.iconStyle == i) { draft = draft.copy(iconStyle = i) } }
                        }

                        SectionLabel("IMPORT")
                        BasicTextField(
                            importText,
                            { importText = it; importError = null },
                            Modifier.fillMaxWidth().border(1.dp, c.textDim, Shapes.s).padding(Space.m),
                            singleLine = true,
                            textStyle = TextStyle(fontFamily = Sans, color = c.text, fontSize = 13.sp),
                            cursorBrush = SolidColor(c.accent),
                            decorationBox = { inner -> if (importText.isEmpty()) HudText("PASTE AN ARC1: CODE", color = c.textDim, size = 12.sp); inner() },
                        )
                        importError?.let { HudText(it, Modifier.padding(top = Space.xs), color = c.danger, size = 11.sp) }
                        Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                            HudChip("⇩ IMPORT", color = c.text) {
                                CustomThemes.decode(importText)
                                    .onSuccess { draft = it.copy(id = draft.id); importError = null }
                                    .onFailure { importError = it.message ?: "Couldn't read that code" }
                            }
                            HudChip("⎘ FROM CLIPBOARD", color = c.text) {
                                val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
                                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                                importText = text
                                CustomThemes.decode(text)
                                    .onSuccess { draft = it.copy(id = draft.id); importError = null }
                                    .onFailure { importError = if (text.isBlank()) "Clipboard is empty" else (it.message ?: "Couldn't read that code") }
                            }
                        }
                        Spacer(Modifier.height(Space.xl))
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().padding(vertical = Space.m),
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                        verticalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        HudChip("✓ SAVE & APPLY", selected = true) { apply(draft) }
                        HudChip("⇪ SHARE", color = c.text) { sharing = CustomThemes.encode(draft) }
                        if (editId != null) HudChip("✕ DELETE", color = c.danger) {
                            CustomThemes.delete(editId)
                            if (vm.prefs.accent.value == editId) vm.prefs.setAccent(0)
                            onClose()
                        }
                    }
                }
                sharing?.let { code -> ShareSheet(code, draft.name) { sharing = null } }
            }
        }
    }
}

@Composable
private fun ShareSheet(code: String, name: String, onDismiss: () -> Unit) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val qr = remember(code) { CustomThemes.qrBitmap(code) }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .7f)).pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(Space.xl).background(c.surface, Shapes.l).pointerInput(Unit) { detectTapGestures { } }.padding(Space.l),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HudText("SHARE \"${name.uppercase()}\"", color = c.accent, size = 13.sp)
            Image(
                qr.asImageBitmap(), "QR code for this theme",
                Modifier.padding(vertical = Space.m).size(220.dp).background(Color.White, Shapes.s).padding(Space.s),
            )
            BasicText(code, style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 11.sp), maxLines = 3)
            Row(Modifier.padding(top = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip("⇪ SHARE", selected = true) { shareTheme(ctx, code, name, qr) }
                HudChip("⎘ COPY", color = c.text) {
                    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("AI Andy theme", code))
                    dev.arc.launcher.ui.HudToast.show(ctx, "Theme code copied")
                }
                HudChip("CLOSE", color = c.textDim, onClick = onDismiss)
            }
        }
    }
}

private fun shareTheme(ctx: android.content.Context, code: String, name: String, qr: android.graphics.Bitmap) {
    val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "My AI Andy theme \"$name\". Import it in AI Andy → Style → My themes:\n$code")
    val uri = runCatching {
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "arc_theme_qr.png")
        file.outputStream().use { qr.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    }.getOrNull()
    if (uri != null) {
        send.type = "image/png"
        send.putExtra(Intent.EXTRA_STREAM, uri)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } else {
        send.type = "text/plain"
    }
    ctx.startActivity(Intent.createChooser(send, "Share theme").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Mini arc + rail + dial in the draft's colours. */
@Composable
private fun ThemePreview(t: CustomTheme, modifier: Modifier) {
    val accent = Color(t.accent)
    val secondary = Color(t.secondary)
    val bg = Color(t.bg)
    Canvas(modifier.semantics { contentDescription = "Theme preview" }) {
        val r = 20.dp.toPx()
        drawRoundRect(bg, cornerRadius = CornerRadius(r, r))
        drawRoundRect(Brush.radialGradient(listOf(accent.copy(alpha = .18f), Color.Transparent), Offset(size.width * .2f, size.height * .5f), size.width * .7f), cornerRadius = CornerRadius(r, r))
        if (t.glass > 0.05f) {
            drawRoundRect(Color.White.copy(alpha = .05f * t.glass), Offset(size.width * .05f, size.height * .08f), Size(size.width * .9f, size.height * .2f), CornerRadius(12.dp.toPx()))
        }
        // Arc of app dots.
        val cx = -size.width * .15f
        val cy = size.height / 2f
        val rad = size.width * .55f
        drawArc(accent, -40f, 80f, false, Offset(cx - rad + 18.dp.toPx(), cy - rad + 18.dp.toPx()), Size(2 * (rad - 18.dp.toPx()), 2 * (rad - 18.dp.toPx())), style = Stroke(2.dp.toPx()))
        for (k in -3..3) {
            val a = Math.toRadians(k * 12.0)
            val p = Offset(cx + rad * cos(a).toFloat(), cy + rad * sin(a).toFloat())
            drawCircle(if (k == 0) accent else Color(0xFFE6EDF3).copy(alpha = .8f), if (k == 0) 9.dp.toPx() else 7.dp.toPx(), p)
        }
        // Dial wedges on the left.
        drawArc(secondary.copy(alpha = .5f), -60f, 120f, true, Offset(-28.dp.toPx(), cy - 34.dp.toPx()), Size(68.dp.toPx(), 68.dp.toPx()))
        drawCircle(bg, 16.dp.toPx(), Offset(6.dp.toPx(), cy))
        drawCircle(secondary, 16.dp.toPx(), Offset(6.dp.toPx(), cy), style = Stroke(2.dp.toPx()))
        // Rail on the right.
        val railX = size.width - 22.dp.toPx()
        drawRoundRect(accent.copy(alpha = .9f), Offset(railX, 14.dp.toPx()), Size(12.dp.toPx(), size.height - 28.dp.toPx()), CornerRadius(6.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        for (i in 0 until 9) drawCircle(Color(0xFFE6EDF3).copy(alpha = .7f), 1.5.dp.toPx(), Offset(railX + 6.dp.toPx(), 24.dp.toPx() + i * (size.height - 48.dp.toPx()) / 8f))
        drawCircle(secondary, 3.dp.toPx(), Offset(railX - 6.dp.toPx(), cy))
    }
}

/** Hue/saturation disc plus a brightness slider and a hex field. */
@Composable
private fun ColorPicker(argb: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val hsv = remember(argb) { FloatArray(3).also { android.graphics.Color.colorToHSV(argb, it) } }
    var hex by remember(argb) { mutableStateOf(CustomThemes.hex(argb)) }
    var value by remember(argb) { mutableFloatStateOf(hsv[2]) }
    fun emit(h: Float, s: Float, v: Float) = onChange(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(
            Modifier.size(150.dp)
                .semantics { contentDescription = "Colour wheel" }
                .pointerInput(Unit) {
                    fun pick(p: Offset) {
                        val r = min(size.width, size.height) / 2f
                        val d = p - Offset(size.width / 2f, size.height / 2f)
                        val h = ((Math.toDegrees(atan2(d.y, d.x).toDouble()) + 360) % 360).toFloat()
                        val s = (hypot(d.x, d.y) / r).coerceIn(0f, 1f)
                        emit(h, s, value.coerceAtLeast(0.15f))
                    }
                    detectDragGestures(onDragStart = ::pick) { change, _ -> pick(change.position) }
                }
                .pointerInput(Unit) {
                    detectTapGestures { p ->
                        val r = min(size.width, size.height) / 2f
                        val d = p - Offset(size.width / 2f, size.height / 2f)
                        val h = ((Math.toDegrees(atan2(d.y, d.x).toDouble()) + 360) % 360).toFloat()
                        emit(h, (hypot(d.x, d.y) / r).coerceIn(0f, 1f), value.coerceAtLeast(0.15f))
                    }
                }
        ) {
            val r = size.minDimension / 2f
            val hues = List(13) { Color.hsv((it * 30f) % 360f, 1f, 1f) }
            drawCircle(Brush.sweepGradient(hues, center), r)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), center, r), r)
            drawCircle(Color.Black.copy(alpha = 1f - value), r)
            val a = Math.toRadians(hsv[0].toDouble())
            val p = center + Offset((cos(a) * hsv[1] * r).toFloat(), (sin(a) * hsv[1] * r).toFloat())
            drawCircle(Color.White, 8.dp.toPx(), p, style = Stroke(2.dp.toPx()))
            drawCircle(Color(argb), 6.dp.toPx(), p)
        }
        Spacer(Modifier.width(Space.l))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth().height(36.dp).background(Color(argb), Shapes.s).border(1.dp, c.textDim, Shapes.s))
            HudText("BRIGHTNESS", Modifier.padding(top = Space.m), color = c.textDim, size = 11.sp)
            ValueSlider(value, { v -> value = v; emit(hsv[0], hsv[1], v) }, Modifier.fillMaxWidth().height(32.dp))
            HudText("HEX", Modifier.padding(top = Space.s), color = c.textDim, size = 11.sp)
            BasicTextField(
                hex,
                { text ->
                    hex = text.take(7)
                    CustomThemes.parseHex(hex)?.let(onChange)
                },
                Modifier.fillMaxWidth().border(1.dp, c.accent.copy(alpha = .6f), Shapes.s).padding(Space.s),
                singleLine = true,
                textStyle = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp),
                cursorBrush = SolidColor(c.accent),
            )
        }
    }
}

/** A plain 0..1 slider drawn to match the HUD. */
@Composable
private fun ValueSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    var width by remember { mutableIntStateOf(1) }
    Canvas(
        modifier
            .semantics { contentDescription = "Slider %.0f percent".format(value * 100) }
            .pointerInput(Unit) {
                width = size.width
                detectTapGestures { onChange((it.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ -> onChange((change.position.x / size.width).coerceIn(0f, 1f)) }
            }
    ) {
        val y = size.height / 2f
        drawLine(c.textDim.copy(alpha = .5f), Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
        drawLine(c.accent, Offset(0f, y), Offset(size.width * value, y), 3.dp.toPx())
        drawCircle(c.accent, 9.dp.toPx(), Offset(size.width * value.coerceIn(0f, 1f), y))
    }
}
