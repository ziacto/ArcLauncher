package dev.arc.launcher.ui.overlay

import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.skinScreen
import dev.arc.launcher.ui.theme.exit
import dev.arc.launcher.ui.theme.enter
import dev.arc.launcher.ui.theme.currentSkin
import dev.arc.launcher.ui.theme.SkinScope
import dev.arc.launcher.ui.SkinTitle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.data.LockWallpaper
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.LocalArc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lock-screen toggles + preview/restore, shared by the STYLE sheet and Settings. */
@Composable
fun LockScreenControls(vm: MainViewModel, onPreview: () -> Unit, showHomeToggle: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val matchLock by vm.prefs.matchLockScreen.flow.collectAsStateWithLifecycle()
    val matchHome by vm.prefs.matchHomeWallpaper.flow.collectAsStateWithLifecycle()
    val c = LocalArc.current
    SectionLabel("LOCK SCREEN")
    ToggleRow("Match lock screen to theme", "Each theme paints its own lock-screen art", matchLock) { vm.prefs.matchLockScreen.set(it) }
    if (showHomeToggle) {
        ToggleRow("Also restyle home wallpaper", "Uses the same art as the system wallpaper", matchHome) { vm.prefs.matchHomeWallpaper.set(it) }
    }
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(Space.gap)) {
        HudChip("▣ PREVIEW", onClick = onPreview)
        HudChip("↺ RESTORE ORIGINAL", color = c.textDim) {
            scope.launch {
                val ok = runCatching { LockWallpaper.restore(ctx) }.isSuccess
                vm.prefs.matchLockScreen.set(false)
                dev.arc.launcher.ui.HudToast.show(ctx, if (ok) "Lock screen restored" else "Couldn't restore lock screen")
            }
        }
    }
}

/** Full-screen preview of the current theme's lock-screen art in a phone frame, with APPLY / CANCEL. */
@Composable
fun LockPreviewOverlay(visible: Boolean, vm: MainViewModel, onClose: () -> Unit) {
    val skin = currentSkin()
    AnimatedVisibility(visible, enter = skin.enter(), exit = skin.exit()) {
        SkinScope(skin) {
        val ctx = LocalContext.current
        val c = LocalArc.current
        val scope = rememberCoroutineScope()
        val accentIndex by vm.prefs.accent.collectAsStateWithLifecycle()
        val matchHome by vm.prefs.matchHomeWallpaper.flow.collectAsStateWithLifecycle()
        val theme = dev.arc.launcher.data.themeFor(accentIndex)
        val (w, h) = remember { LockWallpaper.displaySize(ctx) }
        val art by produceState<ImageBitmap?>(null, theme) {
            value = withContext(Dispatchers.Default) {
                LockWallpaper.renderThemeArt(theme, w / 3, h / 3).asImageBitmap()
            }
        }
        var applying by remember { mutableStateOf(false) }

        Column(
            Modifier
                .fillMaxSize()
                .skinScreen(skin)
                .pointerInput(Unit) { detectTapGestures { } }
                .readableWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = Space.gutter, vertical = Space.screenTop),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SkinTitle("Lock screen · ${theme.name}")
            Spacer(Modifier.size(16.dp))
            val frame = Shapes.xl
            Box(
                Modifier
                    .weight(1f)
                    .aspectRatio(w.toFloat() / h, matchHeightConstraintsFirst = true)
                    .border(3.dp, c.text.copy(alpha = .5f), frame)
                    .padding(5.dp)
                    .clip(Shapes.l)
                    .background(theme.bg),
            ) {
                art?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                // Stand-in for the system lock clock, so the calm top band can be judged.
                Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    BasicText("12:00", style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 46.sp, fontWeight = FontWeight.Light))
                    BasicText("Thu 24 Dec", style = TextStyle(fontFamily = Sans, color = c.text.copy(alpha = .8f), fontSize = 12.sp))
                }
            }
            Spacer(Modifier.size(16.dp))
            BasicText(
                "The system draws its own clock, notifications and unlock controls on top.",
                style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(Space.gap)) {
                HudChip("CANCEL", color = c.textDim, onClick = onClose)
                Spacer(Modifier.weight(1f))
                HudChip(if (applying) "APPLYING…" else "APPLY ›") {
                    if (applying) return@HudChip
                    applying = true
                    scope.launch {
                        val ok = runCatching { LockWallpaper.applyLockScreen(ctx, theme, matchHome) }.isSuccess
                        applying = false
                        dev.arc.launcher.ui.HudToast.show(ctx, if (ok) "Lock screen updated" else "Couldn't set lock screen")
                        if (ok) onClose()
                    }
                }
            }
        }
        }
    }
}
