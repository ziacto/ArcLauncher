package dev.arc.launcher.ui.emergency

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.data.BatteryEstimator
import dev.arc.launcher.data.emergency.EmergencyContacts
import dev.arc.launcher.data.emergency.EmergencyKit
import dev.arc.launcher.data.emergency.EmergencyLocation
import dev.arc.launcher.data.emergency.EmergencyMode
import dev.arc.launcher.data.emergency.EmergencyNumberTable
import dev.arc.launcher.data.emergency.EmergencySms
import dev.arc.launcher.data.emergency.FirstAidGuide
import dev.arc.launcher.data.emergency.GuideLang
import dev.arc.launcher.data.emergency.GuideSpeaker
import dev.arc.launcher.data.emergency.GuideTopic
import dev.arc.launcher.data.emergency.SystemSos
import dev.arc.launcher.data.emergency.Torch
import dev.arc.launcher.ui.theme.LocalMuse
import dev.arc.launcher.ui.theme.LocalOpenMuse
import kotlinx.coroutines.launch

/**
 * Seams other features fill in. The Learn hub sets [openLibrary] to open its offline (Kiwix) pack list; until
 * then the emergency home hides the "Offline library" button.
 */
object EmergencyHooks {
    // TODO(learn-hub): set to open the Learn hub's offline library (Kiwix pack list) once it exists.
    @Volatile var openLibrary: (() -> Unit)? = null
}

/**
 * The emergency home, drawn above the launcher while [EmergencyMode.active]. [suspended] hides it without
 * leaving emergency mode (e.g. while Andy's voice panel is open on top).
 */
@Composable
fun EmergencyHost(suspended: Boolean = false) {
    val ctx = LocalContext.current
    remember { EmergencyMode.init(ctx) }
    val active by EmergencyMode.active.collectAsStateWithLifecycle()
    if (!active || suspended) return
    EmergencyActive(ctx)
}

private enum class Page { HOME, GUIDE, NEARBY }

@Composable
private fun EmergencyActive(ctx: Context) {
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val contacts = remember { EmergencyContacts(ctx) }
    val torch = remember { EmergencyKit.torch(ctx) }
    val siren = remember { EmergencyKit.siren(ctx) }
    val numbers = remember { EmergencyNumberTable.forDevice(ctx) }
    val list by contacts.list.collectAsStateWithLifecycle()
    val battery by BatteryEstimator.state.collectAsStateWithLifecycle()
    val maxSaving by EmergencyMode.maxSaving.collectAsStateWithLifecycle()
    val torchMode by torch.mode.collectAsStateWithLifecycle()
    val sirenOn by siren.playing.collectAsStateWithLifecycle()
    val muse = LocalMuse.current
    val openMuse = LocalOpenMuse.current

    var page by remember { mutableStateOf(Page.HOME) }
    var status by remember { mutableStateOf<String?>(null) }
    var askLocation by remember { mutableStateOf<LocationAsk?>(null) }
    var confirmExit by remember { mutableStateOf(false) }

    // Leaving emergency mode (or the process UI) switches the light and alarm off.
    DisposableEffect(Unit) { onDispose { EmergencyKit.stopAll() } }

    // Max battery saving dims this window; the phone's own brightness setting is left untouched.
    DisposableEffect(maxSaving, activity) {
        val w = activity?.window
        val before = w?.attributes?.screenBrightness
        if (maxSaving && w != null) w.attributes = w.attributes.apply { screenBrightness = 0.15f }
        onDispose { if (w != null && before != null) w.attributes = w.attributes.apply { screenBrightness = before } }
    }

    fun start(i: android.content.Intent, what: String) {
        runCatching { ctx.startActivity(i) }.onFailure { Toast.makeText(ctx, "No app to $what", Toast.LENGTH_LONG).show() }
    }

    fun sendSms(withLocation: Boolean) {
        askLocation = null
        scope.launch {
            val fix = if (withLocation) {
                status = "Getting your location…"
                EmergencyLocation.fix(ctx)
            } else null
            status = when {
                fix != null -> null
                withLocation -> "Couldn't get a location fix. Sending without it — say where you are in the message."
                else -> null
            }
            start(EmergencySms.draftIntent(list.map { it.number }, EmergencySms.body(fix?.latitude, fix?.longitude)), "send a text message")
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        sendSms(withLocation = r.values.any { it })
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode == Activity.RESULT_OK && uri != null) {
            val c = EmergencyContacts.fromPicked(ctx, uri)
            status = when {
                c == null -> "Couldn't read that contact's number."
                !contacts.add(c) -> "${c.name} is already on the list (or the list is full)."
                else -> "Added ${c.name}."
            }
        }
    }

    val speaker = remember { GuideSpeaker(ctx) }
    DisposableEffect(speaker) { onDispose { speaker.shutdown() } }
    var lang by remember { mutableStateOf(FirstAidGuide.defaultLang()) }
    var topics by remember { mutableStateOf<List<GuideTopic>>(emptyList()) }
    var openTopic by remember { mutableStateOf<GuideTopic?>(null) }
    var speaking by remember { mutableStateOf(false) }
    LaunchedEffect(lang) {
        topics = FirstAidGuide.load(ctx, lang)
        openTopic = openTopic?.let { cur -> topics.firstOrNull { it.id == cur.id } }
    }

    // BACK peels one layer at a time: an open guide topic, then the guide / nearby page, then a sounding alarm or the
    // location question, and finally leaves emergency mode itself (light and alarm off; nothing is dialled or sent).
    BackHandler {
        when {
            page == Page.GUIDE && openTopic != null -> { speaker.stop(); speaking = false; openTopic = null }
            page != Page.HOME -> { speaker.stop(); speaking = false; page = Page.HOME }
            sirenOn -> siren.stop()
            askLocation != null -> askLocation = null
            else -> {
                EmergencyKit.stopAll()
                EmergencyMode.setActive(false)
            }
        }
    }

    val generalLine = if (numbers.general == "112") "112" else "${numbers.general} / 112"
    when (page) {
        Page.NEARBY -> dev.arc.launcher.ui.learn.NearbyHelpScreen(onBack = { page = Page.HOME })
        Page.GUIDE -> GuideScreen(
            lang = lang, topics = topics, open = openTopic, speaking = speaking, numbers = generalLine,
            onLang = { speaker.stop(); speaking = false; lang = it },
            onOpen = { speaker.stop(); speaking = false; openTopic = it },
            onSpeak = { on ->
                speaking = on
                if (on) openTopic?.let { speaker.speak(it.spoken(), lang) } else speaker.stop()
            },
            onBack = { speaker.stop(); speaking = false; page = Page.HOME },
        )
        Page.HOME -> EmergencyHome(
            EmergencyUiState(
                numbers = numbers,
                contacts = list,
                battery = battery,
                maxSaving = maxSaving,
                torchAvailable = torch.available,
                torch = torchMode,
                sirenOn = sirenOn,
                status = if (confirmExit) "Tap \"Exit emergency mode\" again to leave." else status,
                askLocation = askLocation,
                museAvailable = muse != null,
                libraryAvailable = EmergencyHooks.openLibrary != null,
                nearbyAvailable = true,
            ),
            EmergencyActions(
                dial = { start(EmergencySms.dialIntent(it), "make calls") },
                shareLocation = {
                    status = null
                    when {
                        EmergencyLocation.granted(ctx) -> sendSms(withLocation = true)
                        EmergencyLocation.declared(ctx) -> askLocation = LocationAsk.CAN_REQUEST
                        else -> askLocation = LocationAsk.NOT_IN_BUILD
                    }
                },
                allowLocation = { askLocation = null; permission.launch(EmergencyLocation.PERMISSIONS) },
                sendWithoutLocation = { sendSms(withLocation = false) },
                addContact = { runCatching { picker.launch(EmergencyContacts.pickIntent()) }.onFailure { status = "No contacts app found." } },
                removeContact = contacts::remove,
                torch = { m -> torch.setMode(scope, m); if (m != Torch.Mode.OFF && torch.mode.value == Torch.Mode.OFF) status = "The flashlight is busy or unavailable." },
                siren = { on -> if (on) siren.start() else siren.stop() },
                openGuide = { page = Page.GUIDE },
                openSystemSos = { if (!SystemSos.open(ctx)) status = "This phone has no separate Emergency SOS screen. Use the buttons above." },
                talkToAndy = openMuse,
                openLibrary = { EmergencyHooks.openLibrary?.invoke() },
                openNearby = { page = Page.NEARBY },
                maxSaving = EmergencyMode::setMaxSaving,
                exit = {
                    if (confirmExit) {
                        EmergencyKit.stopAll()
                        EmergencyMode.setActive(false)
                    } else confirmExit = true
                },
            ),
        )
    }
}
