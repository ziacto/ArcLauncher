@file:OptIn(ExperimentalFoundationApi::class)

package dev.arc.launcher.ui.home

import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.layer.drawLayer
import dev.arc.launcher.ui.theme.Motion
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.fx.Haptics
import dev.arc.launcher.ui.fx.TouchFx
import dev.arc.launcher.ui.theme.LocalOpenGestures
import dev.arc.launcher.ui.overlay.GestureLauncherLayer
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import dev.arc.launcher.ui.theme.Mono
import android.widget.Toast
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import dev.arc.launcher.LockService
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.CompositingStrategy
import android.os.SystemClock
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.ArcMode
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.Overlay
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.ui.AppIconImage
import dev.arc.launcher.data.contacts.ContactOrder
import dev.arc.launcher.data.contacts.ContactPhotos
import dev.arc.launcher.ui.contacts.ContactAvatar
import dev.arc.launcher.ui.contacts.ContactsPermissionCard
import dev.arc.launcher.ui.contacts.rememberContactCalls
import dev.arc.launcher.ui.contacts.rememberContactsAccess
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.textHalo
import dev.arc.launcher.ui.theme.LocalArc
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Stable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import dev.arc.launcher.ui.IconStyle
import dev.arc.launcher.ui.theme.LocalIconLoader
import dev.arc.launcher.ui.theme.LocalIconStyle
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun HomeScreen(vm: MainViewModel) {
    val apps by vm.arcApps.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val contacts by vm.contacts.contacts.collectAsStateWithLifecycle()
    val contactsGranted by vm.contacts.granted.collectAsStateWithLifecycle()
    val contactsLoaded by vm.contacts.loaded.collectAsStateWithLifecycle()
    val inContacts = mode == ArcMode.Contacts
    // The arc shows either apps or (Contacts mode) contacts; everything that scrolls counts whichever is showing.
    val itemCount = if (inContacts) contacts.size else apps.size
    val contactLetters = remember(contacts) { ContactOrder.letters(contacts) }
    val letters by vm.letters.collectAsStateWithLifecycle()
    val favorites by vm.favoriteApps.collectAsStateWithLifecycle()
    val enterTick by vm.homeEnter.collectAsStateWithLifecycle()
    val showLabels by vm.prefs.showLabels.flow.collectAsStateWithLifecycle()
    val ambient by vm.prefs.ambient.flow.collectAsStateWithLifecycle()
    val compact by vm.prefs.compact.flow.collectAsStateWithLifecycle()
    val haptics by vm.prefs.haptics.flow.collectAsStateWithLifecycle()
    val sweep by vm.prefs.arcSweep.flow.collectAsStateWithLifecycle()
    val leftHanded by vm.prefs.arcLeftHanded.flow.collectAsStateWithLifecycle()
    val arcDensity by vm.prefs.arcDensity.flow.collectAsStateWithLifecycle()
    val dialCompact by vm.prefs.arcDialCompact.flow.collectAsStateWithLifecycle()
    val arcStyle = remember(sweep, leftHanded, arcDensity, dialCompact) { ArcStyle(sweep, leftHanded, arcDensity, dialCompact) }
    val view = LocalView.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val contactCalls = rememberContactCalls(vm.contacts)
    val contactsAccess = rememberContactsAccess(vm.contacts)
    // The phone wedge: contacts on the arc; the first time, the contacts explainer and prompt in context.
    val enterContacts = {
        vm.setMode(ArcMode.Contacts)
        if (!vm.contacts.granted.value && !vm.contacts.prefs.contactsAsked) contactsAccess.ask()
    }

    // Contact photos are only drawn on the contacts arc: leaving it hands their decoded bitmaps back (they re-decode
    // in a few ms, off the main thread, the next time the arc shows contacts).
    LaunchedEffect(inContacts) { if (!inContacts) ContactPhotos.trim() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val bars = WindowInsets.safeDrawing
        val topInset = bars.getTop(density).toFloat()
        val bottomInset = bars.getBottom(density).toFloat()
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        // Measured so the arc fills exactly the space left by the header, readout and button row.
        var headerBottom by remember { mutableFloatStateOf(0f) }
        var rowBottom by remember { mutableFloatStateOf(0f) }
        var readoutHeight by remember { mutableFloatStateOf(0f) }
        val geo = remember(w, h, topInset, bottomInset, density.density, compact, showLabels, headerBottom, rowBottom, readoutHeight, arcStyle) {
            ArcGeometry(
                w, h, density.density, topInset, bottomInset, compact, showLabels,
                headerBottom = headerBottom,
                buttonRowBottom = rowBottom,
                readoutHeight = readoutHeight,
                style = arcStyle,
            )
        }

        val scroll = remember { Animatable(0f) }
        val reveal = remember { Animatable(0f) }
        val burst = remember { Animatable(1f) }
        var burstAt by remember { mutableStateOf(Offset.Unspecified) }
        var booted by remember { mutableStateOf(false) }
        val maxScroll = geo.maxScroll(itemCount)
        val maxScrollState = rememberUpdatedState(maxScroll)

        LaunchedEffect(maxScroll) {
            scroll.updateBounds(0f, maxScroll)
            scroll.snapTo(scroll.value.coerceIn(0f, maxScroll))
        }
        val lastEnter = remember { intArrayOf(enterTick) }
        LaunchedEffect(mode, enterTick) {
            val homeReturn = enterTick != lastEnter[0]
            lastEnter[0] = enterTick
            scroll.snapTo(0f)
            // Coming back from an app the system's own close animation lands on a settled arc: no sweep replay.
            if (booted && homeReturn) {
                reveal.snapTo(1f)
                return@LaunchedEffect
            }
            reveal.snapTo(0f)
            // Only the very first appearance gets the long boot sweep; every later change stays snappy.
            reveal.animateTo(1f, tween(if (booted) Motion.Medium else 700, easing = Motion.EmphasizedEasing))
            booted = true
        }
        // An ARC STYLE pick swaps the geometry in one step; replaying the short sweep turns that into a transition
        // instead of a jump, without building a geometry per frame.
        val lastStyle = remember { arrayOf(arcStyle) }
        LaunchedEffect(arcStyle) {
            if (lastStyle[0] == arcStyle) return@LaunchedEffect
            lastStyle[0] = arcStyle
            reveal.snapTo(0f)
            reveal.animateTo(1f, Motion.emphasized())
        }
        // Tick as each app crosses the focus point, so scrolling feels like turning a detented dial.
        val lastTick = remember { longArrayOf(0L) }
        LaunchedEffect(itemCount, geo) {
            snapshotFlow { geo.focusedIndex(itemCount, scroll.value) }
                .drop(1)
                .collect {
                    // A fast fling crosses an app every frame: cap the detent ticks (a binder call each) so they
                    // never compete with the frame, and so they read as distinct clicks instead of a buzz.
                    val now = SystemClock.uptimeMillis()
                    if (reveal.value >= 1f && now - lastTick[0] >= TICK_MIN_MS) {
                        lastTick[0] = now
                        Haptics.tick(view, vm.prefs.haptics.value)
                    }
                }
        }

        fun fling(velocity: Float) = scope.launch {
            val max = maxScrollState.value
            val target = exponentialDecay<Float>(frictionMultiplier = 1.6f).calculateTargetValue(scroll.value, velocity)
            val snapped = ((target / geo.step).roundToInt() * geo.step).coerceIn(0f, max)
            // Critically damped and brisk: carries the finger's velocity, lands on the detent without overshoot or a
            // trailing crawl (the old low-stiffness spring took ~0.8s to settle and felt floaty).
            scroll.animateTo(snapped, spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow), velocity) { TouchFx.motion() }
        }


        val onSwipeUp = rememberUpdatedState { vm.overlay.value = Overlay.Search }
        val onSwipeDown = rememberUpdatedState { Actions.expandNotifications(context) }
        val onDoubleTap = rememberUpdatedState {
            if (vm.prefs.doubleTapLock.value && !LockService.lock()) {
                Toast.makeText(context, "Turn on ARC lock in Accessibility settings", Toast.LENGTH_SHORT).show()
            }
        }
        var lastTapAt by remember { mutableStateOf(0L) }
        var lastTapPos by remember { mutableStateOf(Offset.Zero) }
        // Read inside the long-lived gesture loops below, so a mode switch is seen on the very next touch.
        val contactsState = rememberUpdatedState(inContacts)

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(geo) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = down.position
                        if (geo.inRail(start) || geo.inDial(start)) return@awaitEachGesture
                        // The strip above the nav bar is a dedicated "swipe up from the bottom" zone, except over the
                        // contacts arc: there a drag always scrolls the contacts, it never opens the app search.
                        val fromBottom = start.y > geo.height - geo.bottomInset - geo.dp(140f) &&
                            !(contactsState.value && geo.inArcBand(start))
                        val arcDrag = !fromBottom && maxScrollState.value > 0f && geo.inArcBand(start)
                        if (arcDrag) scope.launch { scroll.stop() }
                        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, start) }
                        var total = Offset.Zero
                        var dragging = false
                        var upConsumed = true
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                // An app's clickable consumes its own tap, so an unconsumed up is empty space.
                                upConsumed = change.isConsumed
                                break
                            }
                            val delta = change.positionChange()
                            total += delta
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (!dragging && total.getDistance() > viewConfiguration.touchSlop) dragging = true
                            if (dragging) {
                                change.consume()
                                if (arcDrag) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    scroll.snapTo(scroll.value - delta.y / geo.radius)
                                }
                            }
                        }
                        if (!dragging) {
                            if (!upConsumed) {
                                val near = (start - lastTapPos).getDistance() < geo.dp(48f)
                                if (near && down.uptimeMillis - lastTapAt < viewConfiguration.doubleTapTimeoutMillis) {
                                    lastTapAt = 0L
                                    onDoubleTap.value()
                                } else {
                                    lastTapAt = down.uptimeMillis
                                    lastTapPos = start
                                }
                            }
                            return@awaitEachGesture
                        }
                        val velocity = tracker.calculateVelocity()
                        when {
                            arcDrag -> fling(-velocity.y / geo.radius)
                            fromBottom && total.y < -geo.dp(40f) -> onSwipeUp.value()
                            abs(total.y) < abs(total.x) || abs(total.y) < geo.dp(56f) -> Unit
                            total.y < 0 -> onSwipeUp.value()
                            else -> onSwipeDown.value()
                        }
                    }
                }
        ) {
            HudBackground(geo, ambient)
            // Long-press empty space, then draw a letter/shape to open its assigned app.
            // Not over the contacts arc: a hold between contact rows must never end in an app launch.
            GestureLauncherLayer(
                { vm.launch(view, it, null) },
                onSetup = LocalOpenGestures.current,
                blockedAt = { contactsState.value && geo.inArcBand(it) },
            )
            ArcTrack(geo, scroll, reveal, maxScroll, burst, burstAt)

            val favoriteKeys = remember(favorites) { favorites.mapTo(HashSet()) { it.key } }
            fun burstOn(bounds: Rect) {
                burstAt = Offset(bounds.exactCenterX(), bounds.exactCenterY())
                scope.launch { burst.snapTo(0f); burst.animateTo(1f, tween(420)) }
            }
            if (inContacts) {
                // Contacts ride the same slot pool, label cache, edge fade and focus ring as apps.
                val photoCtx = LocalContext.current
                ArcItemPool(
                    items = contacts,
                    keyOf = { it.key },
                    labelOf = { it.name },
                    geo = geo,
                    scroll = scroll,
                    reveal = reveal,
                    showLabels = showLabels,
                    fromRight = false,
                    prefetchKey = Unit,
                    iconCached = { c, px -> c.photoUri == null || ContactPhotos.cached(c, px) != null },
                    prefetch = { c, px -> ContactPhotos.load(photoCtx, c, px) },
                    icon = { c, size, glow -> ContactAvatar(c, size, glow = glow) },
                    a11y = { c ->
                        ArcA11y(
                            description = if (c.starred) "${c.name}, favourite" else c.name,
                            openLabel = "Call",
                            optionsLabel = "Contact options",
                        )
                    },
                    onOpen = { c, bounds ->
                        burstOn(bounds)
                        Haptics.confirm(view, haptics)
                        contactCalls.tap(c)
                    },
                    onLongClick = { c ->
                        Haptics.longPress(view, haptics)
                        contactCalls.longPress(c)
                    },
                )
                if (!contactsGranted) {
                    ContactsPermissionCard(
                        onAllow = { contactsAccess.ask() },
                        onDialer = { Actions.openDialer(context) },
                        // Over the (empty) arc, between the readout and the dial, ending before the rail bracket.
                        modifier = Modifier.arcAnchor(
                            geo,
                            { geo.contentLeft + geo.dp(20f) },
                            { geo.readoutTop + geo.dp(32f) },
                            maxWidth = geo.railLeft - geo.dp(16f) - (geo.contentLeft + geo.dp(20f)),
                        ),
                    )
                }
            } else {
                val loader = LocalIconLoader.current
                val mono = IconStyle.wantsMono(LocalIconStyle.current)
                ArcItemPool(
                    items = apps,
                    keyOf = { it.key },
                    labelOf = { it.label },
                    geo = geo,
                    scroll = scroll,
                    reveal = reveal,
                    showLabels = showLabels,
                    fromRight = mode is ArcMode.Letter,
                    prefetchKey = mono,
                    iconCached = { app, px -> loader.cachedIcon(app, mono, px) != null },
                    prefetch = { app, px -> loader.loadIcon(app, mono, px) },
                    icon = { app, size, glow -> AppIconImage(app, size, glow = glow) },
                    a11y = { app ->
                        ArcA11y(
                            description = app.label,
                            openLabel = "Open",
                            optionsLabel = "App options",
                            extra = listOf(
                                (if (app.key in favoriteKeys) "Unpin from favorites" else "Pin to favorites") to { vm.prefs.toggleFavorite(app.key) },
                            ),
                        )
                    },
                    // Guarded by the live mode: an app row still on screen in the frame a switch to Contacts lands
                    // must not launch an app or open its options.
                    onOpen = { app, bounds ->
                        if (vm.mode.value != ArcMode.Contacts) {
                            burstOn(bounds)
                            vm.launch(view, app, bounds)
                        }
                    },
                    onLongClick = { app ->
                        if (vm.mode.value != ArcMode.Contacts) {
                            Haptics.longPress(view, haptics)
                            vm.actionTarget.value = app
                        }
                    },
                )
            }

            ModeReadout(
                geo, mode, itemCount,
                mostUsed = mode == ArcMode.Favorites && favorites.isEmpty(),
                onHeight = { readoutHeight = it },
                // Contacts: no count and no "empty" line until they are allowed and read (the card speaks instead).
                contactsReady = contactsGranted && contactsLoaded,
            )
            // Left-handed portrait: the header steps right of the mirrored rail and the buttons stay top-right.
            // Left-handed landscape: the arc column takes the left, so header and buttons swap sides instead.
            val contentInset = with(density) { geo.contentLeft.toDp() }
            val swapTop = geo.mirrored && geo.landscape
            val railClear = if (geo.mirrored && !geo.landscape) with(density) { (geo.width - geo.railLeft - geo.contentLeft).toDp() } + 8.dp else 0.dp
            HudHeader(
                Modifier
                    .align(if (swapTop) Alignment.TopEnd else Alignment.TopStart)
                    // On tablets the composition is centred; the header follows it (no vertical effect, so no layout loop).
                    .padding(start = if (swapTop) 0.dp else contentInset + railClear, end = if (swapTop) contentInset else 0.dp)
                    .onGloballyPositioned { headerBottom = it.boundsInRoot().bottom.roundToInt().toFloat() },
                ambient = ambient,
                onClock = { Actions.openAlarms(context) },
                onDate = { Actions.openCalendar(context) },
            )
            StockButton(
                { vm.overlay.value = Overlay.Exit },
                Modifier
                    .align(if (swapTop) Alignment.TopStart else Alignment.TopEnd)
                    .statusBarsPadding()
                    // Clear of the screen-corner bracket (Space.m in, 18dp arms) by a Space.s gap on both axes.
                    .padding(
                        top = ButtonRowInset,
                        start = if (swapTop) ButtonRowInset + contentInset else 0.dp,
                        end = if (swapTop) 0.dp else ButtonRowInset + contentInset,
                    )
                    .onGloballyPositioned { rowBottom = it.boundsInRoot().bottom.roundToInt().toFloat() },
            )
            // In Contacts mode the rail scrubs the contact list (jumps the arc) instead of filtering apps.
            var contactLetter by remember { mutableStateOf<Char?>(null) }
            if (!inContacts) contactLetter = null
            AlphabetRail(
                geo = geo,
                available = if (inContacts) contactLetters else letters,
                selected = if (inContacts) contactLetter else (mode as? ArcMode.Letter)?.c,
                haptics = haptics,
                onLetter = { ch ->
                    if (inContacts) {
                        val i = ContactOrder.indexOfLetter(contacts, ch)
                        if (i >= 0) {
                            contactLetter = ch
                            scope.launch { scroll.animateTo(geo.scrollFor(i, contacts.size), spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)) }
                        }
                    } else {
                        vm.setMode(ArcMode.Letter(ch))
                    }
                },
            )
            RadialDial(
                geo = geo,
                ambient = ambient,
                active = when (mode) {
                    ArcMode.Favorites -> 0
                    ArcMode.Recent -> 1
                    ArcMode.All -> 2
                    ArcMode.Contacts -> 3
                    else -> -1
                },
                haptics = haptics,
                onCore = { vm.overlay.value = Overlay.Search },
                onWedge = { wedge ->
                    when (wedge) {
                        0 -> vm.setMode(ArcMode.Favorites)
                        1 -> vm.setMode(ArcMode.Recent)
                        2 -> vm.setMode(ArcMode.All)
                        3 -> enterContacts()
                        4 -> vm.overlay.value = Overlay.Settings
                        5 -> dev.arc.launcher.ui.learn.LearnNav.open()
                    }
                },
                // Holding the phone wedge keeps its old job: the system dialer.
                onWedgeHold = { wedge ->
                    if (wedge == 3) {
                        Haptics.longPress(view, haptics)
                        Actions.openDialer(context)
                        true
                    } else false
                },
            )
        }
    }
}

/**
 * The arc's apps, drawn through a fixed pool of item slots ([ArcGeometry.poolSize]) keyed by slot, not by app.
 * App i always lives in slot i mod poolSize, and the spare slots are pre-bound to the apps just beyond either end
 * of the visible range, so a fling never creates or disposes a composition: an app scrolling in finds its slot
 * already composed, and a slot leaving one end only rebinds (icon from the cache, label layout from [ArcLabels]).
 *
 * The pool's right edge (left-handed: left edge) is masked with a soft fade before the
 * rail (a narrow layer over the fade band only), so labels measured at their widest show in full wherever the arc leaves room and only fade where they
 * would touch the bracket. The mask is fixed in screen space, so the rows' cached textures are never re-recorded.
 */
/** One arc row's TalkBack node: its name, the double-tap and long-press labels, and extra custom actions. */
private class ArcA11y(
    val description: String,
    val openLabel: String,
    val optionsLabel: String,
    val extra: List<Pair<String, () -> Unit>> = emptyList(),
)

/**
 * Generic over what the arc shows (apps, or contacts in Contacts mode): [keyOf] / [labelOf] identify and name an item,
 * [icon] draws it at the arc's icon size, [prefetch] decodes its icon ahead of the scroll (keyed by [prefetchKey]).
 */
@Composable
private fun <T : Any> ArcItemPool(
    items: List<T>,
    keyOf: (T) -> String,
    labelOf: (T) -> String,
    geo: ArcGeometry,
    scroll: Animatable<Float, *>,
    reveal: Animatable<Float, *>,
    showLabels: Boolean,
    fromRight: Boolean,
    prefetchKey: Any,
    iconCached: (T, Int) -> Boolean,
    prefetch: suspend (T, Int) -> Unit,
    icon: @Composable (T, Dp, Float) -> Unit,
    a11y: (T) -> ArcA11y,
    onOpen: (T, Rect) -> Unit,
    onLongClick: (T) -> Unit,
) {
    val apps = items
    val density = LocalDensity.current
    val iconDp = with(density) { geo.iconSize.toDp() }
    // Room for the lens-enlarged icon (+11% per side) plus the normal gap.
    val gap = 12.dp + iconDp * 0.11f
    val gapPx = with(density) { gap.toPx() }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val labels = remember(measurer, geo, gapPx) {
        ArcLabels(
            measurer,
            TextStyle(
                fontSize = 13.sp,
                fontFamily = Mono,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.5.sp,
                textAlign = if (geo.mirrored) TextAlign.End else TextAlign.Start,
            ),
            maxWidth = (geo.rowMaxWidth - geo.iconSize - gapPx).roundToInt().coerceAtLeast(1),
            focusWidth = (geo.rowFocusWidth - geo.iconSize - gapPx).roundToInt().coerceAtLeast(1),
            fitWidth = (geo.rowFocusWidth - geo.iconSize - gapPx - geo.labelFade).roundToInt().coerceAtLeast(1),
        )
    }
    val count = apps.size
    labels.capacity = maxOf(64, count * 2 + 16)

    // Labels for the whole list are laid out ahead of time, a slice per frame while the arc is idle, so a fling that
    // brings far-away names into view only ever reads the cache.
    LaunchedEffect(apps, labels, showLabels) {
        if (!showLabels) return@LaunchedEffect
        var k = 0
        while (k < count) {
            withFrameNanos { }
            if (scroll.isRunning || reveal.isRunning || TouchFx.fingerDown ||
                SystemClock.uptimeMillis() - TouchFx.lastMotion[0] < IDLE_MS) continue
            val t0 = System.nanoTime()
            while (k < count && System.nanoTime() - t0 < PREFETCH_BUDGET_NS) {
                labels.layout(labelOf(apps[k]), bold = false)
                labels.layout(labelOf(apps[k]), bold = true)
                k++
            }
        }
    }
    // Icons for the next apps beyond each end of the visible range are decoded off the main thread ahead of the scroll.
    val iconPx = with(density) { iconDp.roundToPx() }
    val prefetchState = rememberUpdatedState(prefetch)
    val cachedState = rememberUpdatedState(iconCached)
    LaunchedEffect(apps, geo, prefetchKey, iconPx) {
        snapshotFlow { geo.visibleRange(count, scroll.value) }.collect { r ->
            if (r.isEmpty()) return@collect
            for (j in (r.first - ICON_PREFETCH).coerceAtLeast(0)..(r.last + ICON_PREFETCH).coerceAtMost(count - 1)) {
                val item = apps[j]
                if (!cachedState.value(item, iconPx)) launch { prefetchState.value(item, iconPx) }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                // Opaque up to the fade, clear from the rail on: the gradient clamps, so everything past it is erased.
                // The band is snapped to whole pixels so the two passes below meet without a seam.
                val start = (geo.labelEnd - geo.labelFade).roundToInt().toFloat()
                val end = geo.labelEnd.roundToInt().toFloat()
                val fade = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = start, endX = end)
                val topLeft = Offset(start, 0f)
                val box = Size(end - start, size.height)
                // The same band on screen (the arc frame is mirrored for the left hand).
                val band = if (geo.mirrored) androidx.compose.ui.geometry.Rect(geo.width - end, 0f, geo.width - start, size.height)
                else androidx.compose.ui.geometry.Rect(start, 0f, end, size.height)
                // The rows, recorded into one node and drawn twice: straight to the screen up to the fade, and into a
                // band-sized offscreen node where the mask erases into the rail. Being a render-node layer (not an
                // inline saveLayer), the band renders before the frame's main pass instead of breaking it mid-frame
                // (measured: ambient frames ~13ms -> ~9.4ms GPU on the TECNO KM9).
                val rows = obtainGraphicsLayer()
                val fadeBand = obtainGraphicsLayer().apply { compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen }
                val bandSize = IntSize((band.right - band.left).roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
                onDrawWithContent {
                    if (!showLabels) {
                        drawContent()
                        return@onDrawWithContent
                    }
                    rows.record { this@onDrawWithContent.drawContent() }
                    clipRect(
                        left = if (geo.mirrored) band.right else 0f,
                        right = if (geo.mirrored) size.width else band.left,
                    ) { drawLayer(rows) }
                    fadeBand.topLeft = IntOffset(band.left.roundToInt(), 0)
                    fadeBand.record(bandSize) {
                        translate(left = -band.left) {
                            drawLayer(rows)
                            inArcFrame(geo) { drawRect(fade, topLeft, box, blendMode = BlendMode.DstIn) }
                        }
                    }
                    drawLayer(fadeBand)
                }
            }
    ) {
        val pool = geo.poolSize
        val range by remember(count, geo) { derivedStateOf { geo.visibleRange(count, scroll.value) } }
        val r = range
        if (r.isEmpty()) return@Box
        // Spare slots split between the apps just past the bottom of the range and just before its top.
        val ahead = (pool - (r.last - r.first + 1) + 1) / 2
        for (s in 0 until minOf(pool, count)) {
            var i = r.first + Math.floorMod(s - r.first, pool)
            if (i > r.last + ahead) i -= pool
            val index = i.coerceIn(0, count - 1)
            val app = apps[index]
            key(s) {
                ArcItem(
                    itemKey = keyOf(app),
                    label = labelOf(app),
                    icon = { size, glow -> icon(app, size, glow) },
                    a11y = a11y(app),
                    index = index,
                    count = count,
                    geo = geo,
                    scroll = scroll,
                    reveal = reveal,
                    showLabel = showLabels,
                    labels = labels,
                    gap = gap,
                    fromRight = fromRight,
                    onClick = { bounds -> onOpen(app, bounds) },
                    onLongClick = { onLongClick(app) },
                )
            }
        }
    }
}

/**
 * Arc label text layouts, measured once per name (and weight) at the widest a label can ever be and reused as pool
 * slots rebind, so scrolling never measures text. Colour and halo are applied when drawing. Main thread only.
 *
 * A name too long for the room where the arc bulges nearest the rail ([fitWidth]) is set smaller, down to
 * [MIN_LABEL_SCALE] of the normal size, so it reads in full instead of fading; only what still overflows at that size
 * fades into the rail. The size is decided once per name (it never depends on where the row is), so it stays constant
 * while the arc scrolls.
 */
@Stable
internal class ArcLabels(
    private val measurer: TextMeasurer,
    base: TextStyle,
    private val maxWidth: Int,
    /** Label room at the focus point: the focused name scrolls once (marquee) if it is wider than this. */
    val focusWidth: Int,
    /** Room a label has, fully opaque, where the arc bulges nearest the rail (the focus point, before the fade). */
    private val fitWidth: Int = focusWidth,
) {
    private val regular = base
    private val bold = base.copy(fontWeight = FontWeight.Bold)
    var capacity = 64
    private val cache = object : LinkedHashMap<String, TextLayoutResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?) = size > capacity
    }
    /** Names set below the normal size, with their scale (bounded by [cache]'s capacity like the layouts). */
    private val scales = object : LinkedHashMap<String, Float>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?) = size > capacity
    }

    private fun key(text: String, bold: Boolean) = if (bold) "\u0001$text" else text

    fun style(bold: Boolean) = if (bold) this.bold else regular

    /** The style [text] is drawn in: the normal one, or the shrunk one when the name is too long for [fitWidth]. */
    fun style(text: String, bold: Boolean): TextStyle {
        layout(text, bold)
        val k = scales[key(text, bold)] ?: return style(bold)
        return scaled(style(bold), k)
    }

    /** The scale [text] is drawn at (1 = normal size). */
    fun scaleOf(text: String, bold: Boolean): Float {
        layout(text, bold)
        return scales[key(text, bold)] ?: 1f
    }

    fun layout(text: String, bold: Boolean): TextLayoutResult = cache.getOrPut(key(text, bold)) {
        val st = style(bold)
        val normal = measure(text, st)
        // The single-line width the name would take uncut (the layout itself is capped at maxWidth).
        val natural = normal.multiParagraph.maxIntrinsicWidth
        if (natural <= fitWidth || fitWidth <= 0) return@getOrPut normal
        val k = (fitWidth / natural).coerceIn(MIN_LABEL_SCALE, 1f)
        scales[key(text, bold)] = k
        measure(text, scaled(st, k))
    }

    private fun measure(text: String, st: TextStyle) = measurer.measure(
        text, st, overflow = TextOverflow.Clip, softWrap = false, maxLines = 1,
        constraints = Constraints(maxWidth = maxWidth),
    )

    private fun scaled(st: TextStyle, k: Float) = st.copy(fontSize = st.fontSize * k, letterSpacing = st.letterSpacing * k)

    companion object {
        /** The smallest a long name is set before the rest of it fades: 85% of the normal size. */
        const val MIN_LABEL_SCALE = 0.85f
    }
}

@Composable
private fun ArcItem(
    itemKey: String,
    label: String,
    icon: @Composable (Dp, Float) -> Unit,
    a11y: ArcA11y,
    index: Int,
    count: Int,
    geo: ArcGeometry,
    scroll: Animatable<Float, *>,
    reveal: Animatable<Float, *>,
    showLabel: Boolean,
    labels: ArcLabels,
    gap: Dp,
    fromRight: Boolean,
    onClick: (Rect) -> Unit,
    onLongClick: () -> Unit,
) {
    val c = LocalArc.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val glow by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "glow")
    val iconDp = with(LocalDensity.current) { geo.iconSize.toDp() }
    // Margin around the row's layer: room for the lens (+11% per side), the focus ring (+7dp) and the label halo.
    val itemPad = iconDp * 0.12f + 10.dp
    val itemPadPx = with(LocalDensity.current) { itemPad.toPx() }
    // Items fading out past the arc ends are still composed; don't let them take taps.
    fun isShown(): Boolean {
        val theta = geo.displayTheta(geo.thetaOf(index, count, scroll.value))
        return geo.edgeFade(theta) * geo.sideFade(geo.pointAt(theta).x) > 0.5f
    }
    fun open() {
        if (!isShown()) return
        val p = geo.screenPointAt(geo.displayTheta(geo.thetaOf(index, count, scroll.value)))
        val r = geo.iconSize / 2f
        onClick(Rect((p.x - r).toInt(), (p.y - r).toInt(), (p.x + r).toInt(), (p.y + r).toInt()))
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            // Position is read during layout/draw only, so scrolling never recomposes items.
            .layout { measurable, _ ->
                // Measured against the widest the row can ever be (see ArcGeometry.rowMaxWidth), so the width is
                // constant: scroll is only read in placement and never triggers a remeasure of the text. Where the arc
                // bulges nearer the rail, the pool's mask fades whatever reaches it.
                val maxW = geo.rowMaxWidth.roundToInt()
                // The row is measured with a transparent margin (see itemPad below) so its cached layer also holds the
                // lens-enlarged icon, the focus ring and the label halo.
                val pad = itemPadPx.roundToInt()
                val placeable = measurable.measure(Constraints(maxWidth = maxW + 2 * pad))
                layout(placeable.width, placeable.height) {
                    // A pool slot bound ahead of the scroll stays composed but unplaced (not drawn, not tappable)
                    // until its app enters the visible range.
                    if (index !in geo.visibleRange(count, scroll.value)) return@layout
                    val theta = geo.displayTheta(geo.thetaOf(index, count, scroll.value))
                    val pos = geo.screenPointAt(theta)
                    // Left-handed rows are [label, icon], so the icon is the trailing edge.
                    val left = if (geo.mirrored) pos.x + geo.iconSize / 2f + pad - placeable.width else pos.x - geo.iconSize / 2f - pad
                    placeable.placeWithLayer(left.roundToInt(), (pos.y - placeable.height / 2f).roundToInt()) {
                        // Each row is rasterised once into its own texture: scrolling only moves / fades / scales the
                        // texture, so labels (with their blurred halo) and icons are not redrawn every frame.
                        compositingStrategy = CompositingStrategy.Offscreen
                        val slot = (theta + geo.thetaSafe) / geo.step
                        val t = (reveal.value * (geo.slots + 4) - slot).coerceIn(0f, 1f)
                        // Past the arc's ends items fade, and also before their icon could reach the screen edge.
                        val edge = geo.edgeFade(theta) * geo.sideFade(geo.pointAt(theta).x)
                        alpha = edge * t
                        val s = (0.55f + 0.45f * t) * (0.8f + 0.2f * edge)
                        scaleX = s
                        scaleY = s
                        // Letter results stream in from the rail the thumb is on; other modes sweep in from the dial.
                        translationX = (1f - t) * geo.dp(if (fromRight) 72f else -48f) * (if (geo.mirrored) -1f else 1f)
                        val iconX = if (geo.mirrored) placeable.width - pad - geo.iconSize / 2f else pad + geo.iconSize / 2f
                        transformOrigin = TransformOrigin(iconX / placeable.width, 0.5f)
                    }
                }
            }
            .padding(itemPad)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                onLongClick = { if (isShown()) onLongClick() },
                onClick = ::open,
            )
            // One TalkBack node per item: its name, open (or call) on double-tap, pin and options as actions.
            .clearAndSetSemantics {
                contentDescription = a11y.description
                role = Role.Button
                onClick(label = a11y.openLabel) { open(); true }
                onLongClick(label = a11y.optionsLabel) { onLongClick(); true }
                customActions = a11y.extra.map { (name, run) -> CustomAccessibilityAction(name) { run(); true } } +
                    CustomAccessibilityAction(a11y.optionsLabel) { onLongClick(); true }
            }
            .heightIn(min = 48.dp),
    ) {
        val focus = { geo.focus(geo.thetaOf(index, count, scroll.value)) }
        // Recomposes only when this item becomes / stops being the focused one, not per frame.
        val focused by remember(index, count, geo) {
            derivedStateOf { geo.focusedIndex(count, scroll.value) == index }
        }
        val iconSlot = @Composable {
            Box(
                Modifier
                    // Lens scales the icon alone (around its centre) so the label is never scaled past its measured width.
                    .graphicsLayer {
                        // Lens enlargement, settling slightly inward while pressed (glow tracks the press).
                        val lens = (1f + 0.22f * focus()) * (1f - (1f - Motion.PRESSED_SCALE) * glow)
                        scaleX = lens
                        scaleY = lens
                    }
            ) {
                // The focus ring is recorded once at full strength on its own layer; only the layer's alpha follows the
                // scroll, so neither the ring nor the icon re-records per frame.
                Spacer(
                    Modifier
                        .matchParentSize()
                        .graphicsLayer { alpha = focus() }
                        .drawBehind {
                            val r = size.minDimension / 2f
                            drawCircle(c.accent.copy(alpha = .18f), r + 7.dp.toPx())
                            drawCircle(c.accent.copy(alpha = .85f), r + 4.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                        }
                )
                icon(iconDp, glow)
            }
        }
        val labelSlot = @Composable {
            val halo = textHalo()
            // One line per name, never wrapped, laid out once (cached) at the widest the arc allows. The focused name,
            // if it is still wider than the room at the focus point, scrolls once after the arc settles so it can be
            // read in full; until then (and mid-fling) it is the cached layout, so focus changes never measure text.
            val text = labels.layout(label, bold = focused)
            var marquee by remember(itemKey, focused) { mutableStateOf(false) }
            if (focused && text.size.width > labels.focusWidth) {
                LaunchedEffect(itemKey) {
                    delay(MARQUEE_SETTLE_MS)
                    marquee = true
                }
            }
            val density = LocalDensity.current
            if (marquee) {
                BasicText(
                    label,
                    Modifier
                        .width(with(density) { labels.focusWidth.toDp() })
                        .basicMarquee(iterations = 1, initialDelayMillis = MARQUEE_DELAY_MS - MARQUEE_SETTLE_MS.toInt()),
                    style = labels.style(label, bold = true).copy(color = c.accent, shadow = halo),
                    maxLines = 1,
                )
            } else {
                val w = with(density) { text.size.width.toDp() }
                val h = with(density) { text.size.height.toDp() }
                Spacer(
                    Modifier
                        .size(w, h)
                        // Colour follows focus / press in the draw phase only.
                        .drawBehind { drawText(text, color = if (focused || pressed) c.accent else c.text, shadow = halo) }
                )
            }
        }
        when {
            !showLabel -> iconSlot()
            geo.mirrored -> { labelSlot(); Spacer(Modifier.width(gap)); iconSlot() }
            else -> { iconSlot(); Spacer(Modifier.width(gap)); labelSlot() }
        }
    }
}

/** The guide arc behind the icons: glow line, ticks that roll with scrolling, a position cursor and the launch burst. */
@Composable
private fun ArcTrack(
    geo: ArcGeometry,
    scroll: Animatable<Float, *>,
    reveal: Animatable<Float, *>,
    maxScroll: Float,
    burst: Animatable<Float, *>,
    burstAt: Offset,
) {
    val c = LocalArc.current
    // The track never runs behind the dial: a disc around the dial (its guide ring plus a clear gap) is masked out.
    val dialMask = remember(geo) {
        Path().apply { addOval(androidx.compose.ui.geometry.Rect(geo.dialCenter, geo.dialOuter + geo.dp(7f) + geo.dp(10f))) }
    }
    Spacer(
        Modifier.fillMaxSize().graphicsLayer().drawWithCache {
            // Two-tone brushes (accent at the top of the arc -> secondary at the bottom), built once per geometry /
            // colour change; scroll and reveal are only read while drawing.
            val tones = TrackTones(geo, c.accent, c.secondary)
            onDrawBehind {
                inArcFrame(geo) {
                    clipPath(dialMask, ClipOp.Difference) { drawTrack(geo, scroll, reveal, maxScroll, tones) }
                }
                // The burst is centred on the tapped icon's on-screen bounds, so it stays outside the mirrored frame.
                if (burstAt.isSpecified && burst.value < 1f) {
                    val b = burst.value
                    drawCircle(
                        c.accent.copy(alpha = (1f - b) * .9f),
                        radius = geo.iconSize / 2f + 56.dp.toPx() * b,
                        center = burstAt,
                        style = Stroke((3f * (1f - b) + .5f).dp.toPx()),
                    )
                }
            }
        }
    )
}

/** The arc track's cached gradient brushes, in the right-handed arc frame. */
private class TrackTones(geo: ArcGeometry, accent: Color, secondary: Color) {
    private val top: Float
    private val bottom: Float

    init {
        val span = geo.thetaMax + geo.step * 0.35f
        top = geo.pointAt(-span, geo.trackRadius).y
        bottom = geo.pointAt(span, geo.trackRadius).y
    }

    private fun tone(a: Color, s: Color, alpha: Float): Brush =
        Brush.verticalGradient(listOf(a.copy(alpha = alpha), s.copy(alpha = alpha)), startY = top, endY = bottom)

    val glow = tone(accent, secondary, .12f)
    val line = tone(accent, secondary, .85f)
    val major = tone(accent, secondary, .6f)
    val minor = tone(accent, secondary, .3f)
    val cursor = tone(accent, secondary, 1f)
}

/** Glow line, rolling ticks and position cursor, in the right-handed frame. */
private fun DrawScope.drawTrack(
    geo: ArcGeometry,
    scroll: Animatable<Float, *>,
    reveal: Animatable<Float, *>,
    maxScroll: Float,
    tones: TrackTones,
) {
    val r = geo.trackRadius
    val center = Offset(geo.cx, geo.cy)
    val span = geo.thetaMax + geo.step * 0.35f
    val shown = 2f * span * reveal.value
    val topLeft = center - Offset(r, r)
    val box = Size(2 * r, 2 * r)
    val startDeg = Math.toDegrees(-span.toDouble()).toFloat()
    val sweepDeg = Math.toDegrees(shown.toDouble()).toFloat()

    drawArc(tones.glow, startDeg, sweepDeg, false, topLeft, box, style = Stroke(7.dp.toPx()))
    drawArc(tones.line, startDeg, sweepDeg, false, topLeft, box, style = Stroke(1.3.dp.toPx()))

    val tickStep = geo.step / 2f
    val phase = ((-scroll.value % tickStep) + tickStep) % tickStep
    var th = -span + phase
    while (th <= -span + shown) {
        val major = ((th + scroll.value) / tickStep).roundToInt() % 2 == 0
        val len = (if (major) 9 else 5).dp.toPx()
        drawLine(
            if (major) tones.major else tones.minor,
            geo.pointAt(th, r - 3.dp.toPx()),
            geo.pointAt(th, r - 3.dp.toPx() - len),
            strokeWidth = 1.dp.toPx(),
        )
        th += tickStep
    }

    if (maxScroll > 0f) {
        val window = 2f * geo.thetaSafe
        val frac = window / (window + maxScroll)
        val seg = 2f * span * frac
        val pos = -span + (2f * span - seg) * (scroll.value / maxScroll)
        drawArc(
            tones.cursor, Math.toDegrees(pos.toDouble()).toFloat(), Math.toDegrees(seg.toDouble()).toFloat(),
            false, topLeft, box, style = Stroke(3.dp.toPx()), alpha = reveal.value,
        )
    }
}

/** Minimum spacing between detent ticks while flinging. */
private const val TICK_MIN_MS = 40L

/** The arc counts as idle (label prefetch may run) once the finger has been still this long. */
private const val IDLE_MS = 250L
/** Main-thread time per frame the idle label prefetch may spend. */
private const val PREFETCH_BUDGET_NS = 2_000_000L
/** Apps beyond each end of the visible range whose icons are decoded ahead of the scroll. */
private const val ICON_PREFETCH = 8
/** The focused name starts its one-time scroll this long after focus lands (as basicMarquee's default delay did). */
private const val MARQUEE_DELAY_MS = 1200
/** Part of that delay spent on the cached layout, so a fling passing through never builds a marquee. */
private const val MARQUEE_SETTLE_MS = 600L

/** STYLE / ⋯ row inset from the top and side of the safe area: bracket corner (Space.m) + a Space.s gap. */
private val ButtonRowInset = Space.screenTop

@Composable
private fun ModeReadout(geo: ArcGeometry, mode: ArcMode, count: Int, mostUsed: Boolean, onHeight: (Float) -> Unit, contactsReady: Boolean = true) {
    val c = LocalArc.current
    val label = when (mode) {
        ArcMode.Favorites -> if (mostUsed) "MOST USED · HOLD AN APP TO PIN" else "FAVORITES"
        ArcMode.Recent -> "RECENT"
        ArcMode.All -> "ALL APPS"
        is ArcMode.Letter -> "INDEX ${mode.c}"
        ArcMode.Contacts -> if (contactsReady) "CONTACTS" else "CONTACTS"
    }
    val showCount = !mostUsed && (mode != ArcMode.Contacts || contactsReady)
    Box(
        Modifier
            // Ends before the rail bracket whatever the sweep (wide moves the start right); long labels ellipsize.
            .arcAnchor(geo, { geo.xEnd }, { geo.readoutTop }, maxWidth = geo.railLeft - geo.dp(12f) - geo.xEnd)
            .onSizeChanged { onHeight(it.height.toFloat()) }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudText("◆ ", color = c.accent, size = 10.sp)
            HudText(label, Modifier.weight(1f, fill = false), color = c.textDim, size = 10.sp, spacing = 2.5.sp)
            if (showCount) HudText(" [%02d]".format(count), color = c.accent, size = 10.sp)
        }
    }
    val empty = when {
        count > 0 -> null
        mode is ArcMode.Letter -> "NO SIGNAL // ${mode.c}"
        mode == ArcMode.Recent -> "NO RECENT LAUNCHES"
        mode == ArcMode.Contacts && contactsReady -> "NO CONTACTS"
        else -> null
    }
    if (empty != null) {
        Box(Modifier.arcAnchor(geo, { geo.pointAt(0f).x - geo.dp(40f) }, { geo.pointAt(0f).y })) {
            HudText(empty, color = c.textDim, size = 12.sp)
        }
    }
}

/** Places content with its leading edge at right-handed x ([x]); left-handed, its trailing edge sits at the mirrored x. */
private fun Modifier.arcAnchor(geo: ArcGeometry, x: () -> Float, y: () -> Float, maxWidth: Float = Float.NaN) = layout { measurable, constraints ->
    val cap = if (maxWidth.isNaN()) constraints.maxWidth else maxWidth.roundToInt().coerceIn(0, constraints.maxWidth)
    val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = cap))
    layout(p.width, p.height) {
        val left = if (geo.mirrored) geo.width - x() - p.width else x()
        p.place(left.roundToInt(), y().roundToInt())
    }
}
