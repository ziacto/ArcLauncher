package dev.arc.launcher.ui

import dev.arc.launcher.ui.home.AiNudge

import dev.arc.launcher.ui.theme.skinFor
import dev.arc.launcher.ui.theme.SkinKind
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.data.agent.AgentTheme
import dev.arc.launcher.data.agent.AgentLook
import dev.arc.launcher.data.Wellbeing
import androidx.compose.ui.graphics.toArgb
import dev.arc.launcher.ui.fx.LocalHapticsEnabled
import dev.arc.launcher.data.ai.AiFeature
import dev.arc.launcher.ui.muse.AiSettingsScreen
import dev.arc.launcher.ui.muse.MuseOverlay
import dev.arc.launcher.data.ai.Muse
import dev.arc.launcher.data.ai.MuseHost
import dev.arc.launcher.data.ai.ToolDeps
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import dev.arc.launcher.ui.overlay.LayoutOptions
import dev.arc.launcher.ui.overlay.findLayout
import dev.arc.launcher.ui.theme.LocalAskMuse
import dev.arc.launcher.ui.theme.LocalMuse
import dev.arc.launcher.ui.theme.LocalOpenAi
import dev.arc.launcher.ui.theme.LocalOpenMuse
import android.os.SystemClock
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlin.math.min
import dev.arc.launcher.ui.theme.LocalIdle
import dev.arc.launcher.ui.theme.LocalAmbientTime
import dev.arc.launcher.ui.theme.phase
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.remember
import android.provider.Settings
import dev.arc.launcher.ui.HudToast.Host
import dev.arc.launcher.ui.theme.LocalReduceMotion
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.LockWallpaper
import dev.arc.launcher.ui.overlay.LockPreviewOverlay
import dev.arc.launcher.data.themeFor
import dev.arc.launcher.ui.overlay.GestureSettingsScreen
import dev.arc.launcher.ui.overlay.ThemeBuilderScreen
import dev.arc.launcher.ui.theme.LocalOpenGestures
import dev.arc.launcher.ui.theme.LocalOpenThemeBuilder
import dev.arc.launcher.ui.theme.LocalOpenLockPreview
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import dev.arc.launcher.ui.home.TerminalScreen
import dev.arc.launcher.ui.home.OrbitScreen
import dev.arc.launcher.ui.home.RetroScreen
import dev.arc.launcher.ui.home.DotMatrixScreen
import dev.arc.launcher.ui.overlay.Onboarding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import dev.arc.launcher.ui.theme.Occasion
import dev.arc.launcher.ui.overlay.NewYearCelebration
import dev.arc.launcher.ui.overlay.OccasionBanner
import dev.arc.launcher.ui.overlay.FocusGate
import dev.arc.launcher.ui.fx.BootSequence
import dev.arc.launcher.data.OccasionSwitcher
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import dev.arc.launcher.ArcMode
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.ui.home.BubbleScreen
import dev.arc.launcher.ui.home.HomeScreen
import dev.arc.launcher.ui.overlay.AppActionsSheet
import dev.arc.launcher.ui.overlay.SearchOverlay
import dev.arc.launcher.ui.overlay.SettingsScreen
import dev.arc.launcher.ui.overlay.StockLauncherSheet
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.LocalLayoutId
import dev.arc.launcher.ui.fx.TouchFx
import dev.arc.launcher.ui.privacy.ScamWarningHost
import dev.arc.launcher.ui.theme.LocalIconLoader
import dev.arc.launcher.ui.theme.LocalBadges
import dev.arc.launcher.ui.theme.LocalIconStyle
import dev.arc.launcher.ui.theme.LocalOpenSignals
import dev.arc.launcher.ui.theme.LocalOpenStyle
import dev.arc.launcher.ui.theme.LocalOpenWidgets
import dev.arc.launcher.ui.overlay.WidgetsPanel
import dev.arc.launcher.ui.overlay.QuickStyleSheet
import dev.arc.launcher.ui.theme.LocalShimmer
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.ui.overlay.SignalsOverlay
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf

@Composable
fun ArcApp(vm: MainViewModel) {
    val accentIndex by vm.prefs.accent.collectAsStateWithLifecycle()
    val iconStyle by vm.prefs.iconStyle.collectAsStateWithLifecycle()
    val ambientPref by vm.prefs.ambient.flow.collectAsStateWithLifecycle()
    // "Remove animations" (animator scale 0) turns ambient motion off and skips the one-shot flourishes.
    val reduceCtx = LocalContext.current
    var reduceMotion by remember { mutableStateOf(readReduceMotion(reduceCtx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reduceMotion = readReduceMotion(reduceCtx) }
    val ambient = ambientPref && !reduceMotion
    val badges by NotificationHub.counts.collectAsStateWithLifecycle()
    val overlayNow by vm.overlay.collectAsStateWithLifecycle()
    val homeEnter by vm.homeEnter.collectAsStateWithLifecycle()

    // Idle = no touch for 8s, or an overlay covers home. Ambient effects freeze while idle.
    val lastTouch = remember { longArrayOf(SystemClock.uptimeMillis()) }
    val touchIdle = remember { mutableStateOf(false) }
    // Bumped by any touch while idle (and on return home) to restart the ambient clock.
    val wake = remember { mutableIntStateOf(0) }
    LaunchedEffect(homeEnter) { lastTouch[0] = SystemClock.uptimeMillis(); wake.intValue++ }
    val idle = remember { derivedStateOf { touchIdle.value || overlayNow != Overlay.None } }
    // The renderer only hands back render targets nothing uses any more (row textures scrolled off the arc, a closed
    // sheet's blur passes) when a frame runs, and a resting home draws nothing: redraw one pixel a while after the last
    // touch so that memory is released instead of held until the next touch. The renderer keeps unused targets for
    // max(10s, the time since its older frames), so a single late frame frees nothing new; two frames a few vsyncs apart
    // bring that window back to 10s, and everything left over from the last interaction (and the ambient frames that
    // follow it for IDLE_AFTER_MS) is freed. Two one-frame sweeps, then nothing.
    val sweep = remember { mutableIntStateOf(0) }
    val touched = remember { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(homeEnter, overlayNow) { touched.trySend(Unit) }
    LaunchedEffect(Unit) {
        touched.receiveAsFlow().collectLatest {
            delay(SWEEP_AFTER_MS)
            sweep.intValue++
            delay(SWEEP_PAIR_GAP_MS)
            sweep.intValue++
        }
    }

    // One shared ambient clock (seconds). The loop only runs, and so only asks for frames,
    // while motion is on and the user is active; otherwise every effect holds its last frame.
    val ambientTime = remember { mutableFloatStateOf(0f) }
    // Emergency mode covers home with its own static screen: no ambient frames underneath it.
    val emergencyCtx = LocalContext.current
    remember { dev.arc.launcher.data.emergency.EmergencyMode.init(emergencyCtx) }
    val emergencyOn by dev.arc.launcher.data.emergency.EmergencyMode.active.collectAsStateWithLifecycle()
    // The clock enforces idle itself: every tick re-checks the time since the last touch and the
    // loop ends on its own after IDLE_AFTER_MS, so no other state has to notice for frames to stop.
    // A touch (wake) or closing an overlay starts it again.
    LaunchedEffect(ambient, overlayNow, wake.intValue, emergencyOn) {
        if (!ambient || emergencyOn || overlayNow != Overlay.None) return@LaunchedEffect
        touchIdle.value = false
        // Background effects drift slowly, so 30 updates/s look identical to the panel's 90–144Hz
        // at a fraction of the GPU work. Touch-driven motion (scroll, fling, rail) isn't throttled.
        var last = -1L
        while (SystemClock.uptimeMillis() - lastTouch[0] <= IDLE_AFTER_MS) {
            withFrameNanos { now ->
                // Hold the drift while a finger is moving, so the full-screen redraw doesn't compete with the drag.
                val t = SystemClock.uptimeMillis()
                if (last >= 0 && t - lastTouch[0] > 150 && t - TouchFx.lastMotion[0] > 150) ambientTime.floatValue += (now - last) / 1_000_000_000f
                last = now
            }
            delay(AMBIENT_FRAME_MS)
        }
        touchIdle.value = true
    }
    // Hologram shimmer rides the shared clock (2.6s loop) instead of its own transition.
    val shimmer = remember(ambient, iconStyle) {
        val on = ambient && iconStyle == IconStyle.HOLOGRAM
        object : State<Float> {
            override val value: Float get() = if (on) ambientTime.phase(2.6f) else 0.3f
        }
    }
    val glass by vm.prefs.glass.flow.collectAsStateWithLifecycle()
    val hapticsOn by vm.prefs.haptics.flow.collectAsStateWithLifecycle()
    val layout by vm.prefs.layout.collectAsStateWithLifecycle()
    val autoLaunch by vm.prefs.autoLaunch.flow.collectAsStateWithLifecycle()
    val overlay by vm.overlay.collectAsStateWithLifecycle()
    val target by vm.actionTarget.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val apps by vm.visibleApps.collectAsStateWithLifecycle()
    val theme = themeFor(accentIndex)
    val view = LocalView.current
    var lockPreview by remember { mutableStateOf(false) }
    // Theme builder (null id = new theme) and gesture settings sit above everything but the lock preview.
    var builderOpen by remember { mutableStateOf(false) }
    var builderEditId by remember { mutableStateOf<Int?>(null) }
    var gesturesOpen by remember { mutableStateOf(false) }
    val matchLock by vm.prefs.matchLockScreen.flow.collectAsStateWithLifecycle()
    val matchHome by vm.prefs.matchHomeWallpaper.flow.collectAsStateWithLifecycle()
    // Re-paint the lock screen when the theme (or the toggle) changes, but not on every app start.
    val lastLockKey = remember { arrayOfNulls<Triple<Int, Boolean, Boolean>>(1) }
    LaunchedEffect(accentIndex, matchLock, matchHome) {
        val key = Triple(accentIndex, matchLock, matchHome)
        val first = lastLockKey[0] == null
        lastLockKey[0] = key
        if (first || !matchLock) return@LaunchedEffect
        delay(600)
        val ok = runCatching { LockWallpaper.applyLockScreen(view.context, theme, matchHome) }.isSuccess
        HudToast.show(view.context, if (ok) "Lock screen updated" else "Couldn't set lock screen")
    }

    // The Muse lives for the whole session; it only shows (face/orb) once an AI is configured.
    val muse = rememberHostedMuse(vm)
    val aiConfig by muse.settings.config.collectAsStateWithLifecycle()
    // Re-checked when AI settings close, since saving a key doesn't change the config flow.
    val museReady = remember(aiConfig, overlay) { muse.isConfigured && aiConfig.enabled(AiFeature.MUSE) }

    // AI & Andy opened from Settings returns to Settings (BACK or its own back arrow), not straight home.
    var aiReturn by remember { mutableStateOf(Overlay.None) }
    val closeAi = { vm.overlay.value = aiReturn; aiReturn = Overlay.None }

    // A launcher never finishes on back: peel off one layer at a time, then do nothing.
    BackHandler {
        when {
            lockPreview -> lockPreview = false
            builderOpen -> builderOpen = false
            gesturesOpen -> gesturesOpen = false
            target != null -> vm.actionTarget.value = null
            overlay == Overlay.Ai -> closeAi()
            overlay != Overlay.None -> vm.overlay.value = Overlay.None
            mode != ArcMode.Favorites -> vm.setMode(ArcMode.Favorites)
        }
    }

    // Theme + palette / mode / wallpaper match, cross-faded (ui/theme/Palettes.kt).
    val colors = dev.arc.launcher.ui.theme.rememberArcColors(theme, accentIndex)
    // The agent overlay draws outside this compose tree: publish the current skin for it.
    LaunchedEffect(theme, layout, colors.mode) {
        // Light / AMOLED rebuild the panel colours; the tint is read once (it settles within the 250ms cross-fade).
        val sk = skinFor(theme.accent, theme.element, layout, Wellbeing.retroPalette.value.coerceAtLeast(0), theme.occasion, colors.mode, colors.glassTint)
        AgentTheme.publish(
            AgentLook(
                skin = sk.kind, accent = sk.accent.toArgb(), secondary = theme.secondary.toArgb(), panel = sk.panel.copy(alpha = .95f).toArgb(),
                ink = sk.ink.toArgb(), inkDim = sk.inkDim.toArgb(), onAccent = sk.onAccent.toArgb(),
                cornerDp = when (sk.kind) { SkinKind.RETRO -> 0f; SkinKind.TERMINAL -> 4f; SkinKind.HUD -> 10f; SkinKind.MINIMAL -> 24f; else -> 18f },
                monospace = sk.kind == SkinKind.HUD || sk.kind == SkinKind.TERMINAL || sk.kind == SkinKind.RETRO,
                gala = theme.occasion != null,
            )
        )
    }

    // Occasions (New Year, national days): ask first, checked only when home becomes visible.
    val switcher = remember { OccasionSwitcher(view.context) }
    var occasionAsk by remember { mutableStateOf<OccasionSwitcher.Action.Ask?>(null) }
    var celebrateYear by remember { mutableStateOf<Int?>(null) }
    val accentNow = rememberUpdatedState(accentIndex)
    val occasionNow = rememberUpdatedState(theme.occasion)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val today = LocalDate.now()
        when (val a = switcher.check(today, accentNow.value)) {
            is OccasionSwitcher.Action.Ask -> occasionAsk = a
            is OccasionSwitcher.Action.Restore -> {
                vm.prefs.setAccent(a.themeIndex)
                HudToast.show(view.context, "Back to your ${themeFor(a.themeIndex).name.lowercase()} theme")
            }
            OccasionSwitcher.Action.None -> Unit
        }
        if (occasionNow.value == Occasion.NewYear && today.monthValue == 1 && today.dayOfMonth == 1 &&
            switcher.claimCelebration(today.year)
        ) celebrateYear = today.year
    }
    // Static glass surfaces (sheets, panels) ask for the home behind them to be blurred.
    val glassBackdrop = remember { GlassBackdrop() }
    CompositionLocalProvider(
        LocalArc provides colors,
        LocalIconStyle provides iconStyle,
        LocalBadges provides badges,
        LocalShimmer provides shimmer,
        LocalIdle provides idle,
        LocalAmbientTime provides ambientTime,
        LocalOpenSignals provides { vm.overlay.value = Overlay.Notifications },
        LocalOpenStyle provides { vm.overlay.value = Overlay.Style },
        LocalOpenThemeBuilder provides { id -> builderEditId = id; builderOpen = true },
        LocalOpenGestures provides { gesturesOpen = true },
        LocalOpenWidgets provides { vm.overlay.value = Overlay.Widgets },
        LocalOpenLockPreview provides { lockPreview = true },
        LocalOpenAi provides {
            aiReturn = if (vm.overlay.value == Overlay.Settings) Overlay.Settings else Overlay.None
            vm.overlay.value = Overlay.Ai
        },
        LocalOpenMuse provides { vm.overlay.value = Overlay.Muse },
        LocalAskMuse provides { q ->
            vm.overlay.value = Overlay.Muse
            muse.ask(q)
        },
        LocalMuse provides muse.takeIf { museReady },
        LocalGlass provides glass,
        LocalReduceMotion provides reduceMotion,
        LocalHapticsEnabled provides hapticsOn,
        LocalLayoutId provides layout,
        LocalIconLoader provides vm.repo,
        LocalGlassBackdrop provides glassBackdrop,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.bg)
                // Observe every touch (without consuming it) to drive the idle timer.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            e.changes.firstOrNull()?.let { TouchFx.emit(it.position.x, it.position.y, it.pressed) }
                            lastTouch[0] = SystemClock.uptimeMillis()
                            touched.trySend(Unit)
                            if (touchIdle.value) wake.intValue++
                        }
                    }
                }
        ) {
            // Redrawn by the idle sweep above; nothing visible.
            Spacer(Modifier.size(1.dp).drawBehind { if (sweep.intValue >= 0) drawRect(Color.Transparent) })
            // Home and its banners: blurred (API 31+) only while a static glass sheet covers them; never while scrolling.
            Box(Modifier.fillMaxSize().glassBackdropSource()) {
                // HUD chrome is sized tightly; cap font scaling there so large fonts don't break the layouts.
                val density = LocalDensity.current
                val capped = remember(density) { Density(density.density, min(density.fontScale, 1.15f)) }
                // Arc, rail and dial geometry is absolute (left dial, right rail), so pin the home layouts
                // to LTR; overlays below still follow the system direction for text.
                CompositionLocalProvider(LocalDensity provides capped, LocalLayoutDirection provides LayoutDirection.Ltr) {
                    // Crossfade between layouts so switching styles feels deliberate, not jarring. The home is blurred
                    // (API 31+) only while a static glass sheet covers it; it never scrolls then.
                    Crossfade(layout, animationSpec = Motion.fade(Motion.Medium), label = "layout") { l ->
                        when (l) {
                            1 -> BubbleScreen(vm)
                            4 -> TerminalScreen(vm)
                        5 -> OrbitScreen(vm)
                        6 -> RetroScreen(vm)
                        7 -> DotMatrixScreen(vm)
                            else -> HomeScreen(vm)
                        }
                    }
                }
                celebrateYear?.let { year -> NewYearCelebration(year) { celebrateYear = null } }
                // Scam guard's warning card (shows only when the guard is on and a message looks like a scam).
                ScamWarningHost()
                OccasionBanner(
                    ask = occasionAsk,
                    onYes = {
                        occasionAsk?.let { vm.prefs.setAccent(switcher.accept(it, accentNow.value)) }
                        occasionAsk = null
                    },
                    onNotNow = {
                        occasionAsk?.let { switcher.decline(it) }
                        occasionAsk = null
                    },
                )
                if (occasionAsk == null) AiNudge(
                    connected = remember(aiConfig, overlay) { muse.isConfigured },
                    onboarded = vm.prefs.onboarded.flow.collectAsStateWithLifecycle().value,
                    onConnect = { vm.overlay.value = Overlay.Muse },
                )
            }
            SearchOverlay(
                visible = overlay == Overlay.Search,
                apps = apps,
                autoLaunch = autoLaunch,
                onLaunch = { app, rect -> vm.launch(view, app, rect) },
                onLongPress = { vm.actionTarget.value = it },
                onClose = { vm.overlay.value = Overlay.None },
            )
            SettingsScreen(
                visible = overlay == Overlay.Settings,
                vm = vm,
                onClose = { vm.overlay.value = Overlay.None },
                onStock = { vm.overlay.value = Overlay.Exit },
            )
            SignalsOverlay(overlay == Overlay.Notifications, apps) { vm.overlay.value = Overlay.None }
            StockLauncherSheet(overlay == Overlay.Exit) { vm.overlay.value = Overlay.None }
            QuickStyleSheet(
                visible = overlay == Overlay.Style,
                vm = vm,
                onMore = { vm.overlay.value = Overlay.Settings },
                onDismiss = { vm.overlay.value = Overlay.None },
            )
            WidgetsPanel(overlay == Overlay.Widgets, vm, ambient) { vm.overlay.value = Overlay.None }
            AppActionsSheet(vm)
            MuseOverlay(
                visible = overlay == Overlay.Muse,
                muse = muse,
                onDismiss = { vm.overlay.value = Overlay.None },
                onOpenAiSettings = { vm.overlay.value = Overlay.Ai },
            )
            AiSettingsScreen(overlay == Overlay.Ai, onClose = closeAi)
            dev.arc.launcher.ui.learn.LearnHubHost()
            // Andy's own offline reader for downloaded Kiwix packs (above the hub, which opens it).
            dev.arc.launcher.ui.zim.ZimReaderHost()
            ThemeBuilderScreen(builderOpen, vm, builderEditId) { builderOpen = false }
            GestureSettingsScreen(gesturesOpen) { gesturesOpen = false }
            LockPreviewOverlay(lockPreview, vm) { lockPreview = false }
            // Emergency home (Settings › Emergency): above the launcher, below Andy's voice panel.
            dev.arc.launcher.ui.emergency.EmergencyHost(suspended = overlay == Overlay.Muse)
            val onboarded by vm.prefs.onboarded.flow.collectAsStateWithLifecycle()
            val isDefaultHome by vm.isDefaultHome.collectAsStateWithLifecycle()
            val activity = LocalActivity.current
            // A short "what is read and where it goes" before the system's notification-access screen.
            val notificationConsent = dev.arc.launcher.ui.consent.rememberConsentGate(dev.arc.launcher.data.ai.ConsentKind.NOTIFICATION_ACCESS)
            Onboarding(
                visible = !onboarded,
                layout = layout,
                accent = accentIndex,
                isDefaultHome = isDefaultHome,
                onLayout = vm.prefs::setLayout,
                onAccent = vm.prefs::setAccent,
                iconStyle = iconStyle,
                onIconStyle = vm.prefs::setIconStyle,
                onGrantNotifications = { notificationConsent.ask { runCatching { view.context.startActivity(NotificationHub.accessIntent()) } } },
                onMakeDefault = { activity?.let(Actions::requestDefaultHome) },
                onDone = { vm.prefs.onboarded.set(true) },
            )
            // The in-app privacy policy (showPrivacyPolicy()): above onboarding and settings, which link to it.
            dev.arc.launcher.ui.overlay.PrivacyPolicyHost()
            // Focus gate sits above every overlay so search and Muse launches are gated too.
            val gate by vm.focusGate.collectAsStateWithLifecycle()
            FocusGate(gate?.app, onOpen = vm::focusGateOpen, onCancel = vm::focusGateCancel)
            // In-app toasts, above every panel so a confirmation from a sheet is still seen.
            Host()
            // Not during first-run setup: the welcome flow is its own intro.
            val bootTick by vm.bootTick.collectAsStateWithLifecycle()
            if (onboarded) BootSequence(bootTick)
        }
    }
}

private const val IDLE_AFTER_MS = 8_000L

/** The idle sweep redraws this long after the last touch: 10s past the end of the ambient frames (see ArcApp). */
private const val SWEEP_AFTER_MS = 20_000L

/** The sweep's second frame follows this soon (a few vsyncs, past the renderer's 25ms clean-up rate limit). */
private const val SWEEP_PAIR_GAP_MS = 50L

/** The system "Remove animations" switch: animator duration scale 0. */
private fun readReduceMotion(context: android.content.Context): Boolean =
    runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) == 0f

/** ~30 fps for ambient effects. */
private const val AMBIENT_FRAME_MS = 33L

/**
 * The process's shared Muse ([MuseHost]), so hands-free voice and the UI drive one conversation. While composed,
 * its tools act on the live ViewModel (Focus gate, launch animation, instant theme/layout switches); the Muse
 * itself outlives the UI so "Hey Andy" keeps working after ARC goes away.
 */
@Composable
private fun rememberHostedMuse(vm: MainViewModel): Muse {
    val context = LocalContext.current
    val viewState = rememberUpdatedState(LocalView.current)
    val muse = remember { MuseHost.get(context) }
    DisposableEffect(vm) {
        val attached = MuseHost.attach { settings ->
            ToolDeps(
                context = context.applicationContext,
                apps = { vm.visibleApps.value },
                launch = { app -> vm.launch(viewState.value, app, null) },
                setTheme = { name ->
                    val i = Accents.indexOfFirst { it.name.equals(name.trim(), ignoreCase = true) }
                    if (i >= 0) vm.prefs.setAccent(i)
                    i >= 0
                },
                setLayout = { name ->
                    val opt = findLayout(name)
                    opt?.let { vm.prefs.setLayout(it.id) }
                    opt != null
                },
                themeNames = { Accents.map { it.name.lowercase() } },
                layoutNames = { LayoutOptions.map { it.name.lowercase() } },
                settings = settings,
            )
        }
        onDispose { MuseHost.detach(attached) }
    }
    return muse
}
