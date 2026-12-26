package dev.arc.launcher.ui.emergency

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Place
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.Shapes
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.BatteryState
import dev.arc.launcher.data.emergency.EmergencyContact
import dev.arc.launcher.data.emergency.EmergencyContacts
import dev.arc.launcher.data.emergency.EmergencyNumbers
import dev.arc.launcher.data.emergency.Torch

/** Everything the emergency home shows; plain data so it renders the same in tests and on the phone. */
data class EmergencyUiState(
    val numbers: EmergencyNumbers,
    val contacts: List<EmergencyContact> = emptyList(),
    val battery: BatteryState = BatteryState(),
    val maxSaving: Boolean = true,
    val torchAvailable: Boolean = true,
    val torch: Torch.Mode = Torch.Mode.OFF,
    val sirenOn: Boolean = false,
    /** A short status line ("Getting your location…"), announced by TalkBack. */
    val status: String? = null,
    /** Shown when location isn't granted: explain, then offer to allow it or send without it. */
    val askLocation: LocationAsk? = null,
    val museAvailable: Boolean = false,
    val libraryAvailable: Boolean = false,
    /** "Nearby help" (hospitals, pharmacies, police… from the Learn hub); off in tests that don't set it. */
    val nearbyAvailable: Boolean = false,
)

enum class LocationAsk { CAN_REQUEST, NOT_IN_BUILD }

class EmergencyActions(
    val dial: (String) -> Unit = {},
    val shareLocation: () -> Unit = {},
    val allowLocation: () -> Unit = {},
    val sendWithoutLocation: () -> Unit = {},
    val addContact: () -> Unit = {},
    val removeContact: (EmergencyContact) -> Unit = {},
    val torch: (Torch.Mode) -> Unit = {},
    val siren: (Boolean) -> Unit = {},
    val openGuide: () -> Unit = {},
    val openSystemSos: () -> Unit = {},
    val talkToAndy: () -> Unit = {},
    val openLibrary: () -> Unit = {},
    val openNearby: () -> Unit = {},
    val maxSaving: (Boolean) -> Unit = {},
    val exit: () -> Unit = {},
)

@Composable
fun EmergencyHome(s: EmergencyUiState, a: EmergencyActions) {
    Box(Modifier.fillMaxSize().background(Em.Bg)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = if (s.sirenOn) 120.dp else 24.dp)
                .widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Header(s.battery)
            BigButton(
                "CALL ${s.numbers.general}",
                Modifier.fillMaxWidth(),
                subtitle = "Emergency services · opens the dialer, you press call",
                bg = Em.Red, minHeight = 120.dp, titleSize = 40.sp,
            ) { a.dial(s.numbers.general) }
            if (s.numbers.services.isNotEmpty()) ButtonRow {
                s.numbers.services.forEach { (name, num) ->
                    BigButton(num, Modifier.weight(1f), subtitle = name, minHeight = 80.dp, titleSize = 26.sp) { a.dial(num) }
                }
            }
            if (s.numbers.general != "112") BasicText(
                "112 also works from most mobile phones.",
                style = emStyle(14.sp, Em.Dim),
            )
            BigButton(
                "Share my location",
                Modifier.fillMaxWidth(),
                subtitle = if (s.contacts.isEmpty()) "Opens a text message. Add contacts below to fill it in."
                else "Text to ${s.contacts.joinToString { it.name }} — you press send",
                bg = Em.Amber, ink = Em.Bg, minHeight = 88.dp, titleSize = 26.sp,
                icon = Icons.Outlined.Place,
                onClick = a.shareLocation,
            )
            s.status?.let {
                BasicText(
                    it,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = emStyle(17.sp, Em.Amber),
                )
            }
            s.askLocation?.let { LocationPanel(it, a) }

            SectionTitle("EMERGENCY CONTACTS")
            s.contacts.forEach { c ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigButton(c.name, Modifier.weight(1f), subtitle = c.number, icon = Icons.Outlined.Call) { a.dial(c.number) }
                    BigButton("✕", Modifier.semantics { contentDescription = "Remove ${c.name}" }, minHeight = 72.dp) { a.removeContact(c) }
                }
            }
            if (s.contacts.size < EmergencyContacts.MAX) {
                BigButton(
                    "+ Add emergency contact",
                    Modifier.fillMaxWidth(),
                    subtitle = "Up to ${EmergencyContacts.MAX}, picked from your contacts",
                    titleSize = 20.sp,
                    onClick = a.addContact,
                )
            }

            SectionTitle("LIGHT AND SOUND")
            ButtonRow {
                if (s.torchAvailable) {
                    val on = s.torch == Torch.Mode.ON
                    val sos = s.torch == Torch.Mode.SOS
                    BigButton(
                        if (on) "Light off" else "Flashlight",
                        Modifier.weight(1f).semantics { stateDescription = if (on) "On" else "Off" },
                        bg = if (on) Em.Ink else Em.Panel, ink = if (on) Em.Bg else Em.Ink, titleSize = 20.sp,
                        icon = ArcIcons.Flashlight,
                    ) { a.torch(if (on) Torch.Mode.OFF else Torch.Mode.ON) }
                    BigButton(
                        if (sos) "Stop SOS light" else "SOS light",
                        Modifier.weight(1f).semantics { stateDescription = if (sos) "Flashing" else "Off" },
                        subtitle = "··· ––– ···",
                        bg = if (sos) Em.Ink else Em.Panel, ink = if (sos) Em.Bg else Em.Ink, titleSize = 20.sp,
                    ) { a.torch(if (sos) Torch.Mode.OFF else Torch.Mode.SOS) }
                }
            }
            if (!s.sirenOn) BigButton(
                "Loud alarm",
                Modifier.fillMaxWidth(),
                subtitle = "Full volume siren to attract attention",
                titleSize = 22.sp,
                icon = ArcIcons.Campaign,
            ) { a.siren(true) }

            SectionTitle("HELP AND INFORMATION")
            BigButton("✚ First aid & survival guide", Modifier.fillMaxWidth(), subtitle = "Works offline · English / عربي", titleSize = 20.sp, onClick = a.openGuide)
            BigButton("Phone's Emergency SOS", Modifier.fillMaxWidth(), subtitle = "Your phone's own safety features, if it has them", titleSize = 20.sp, onClick = a.openSystemSos)
            if (s.museAvailable) BigButton("Talk to Andy", Modifier.fillMaxWidth(), subtitle = "Voice commands still work here", titleSize = 20.sp, icon = ArcIcons.Mic, onClick = a.talkToAndy)
            if (s.nearbyAvailable) BigButton("Nearby help", Modifier.fillMaxWidth(), subtitle = "Nearest hospitals, pharmacies, police · asks before using location", titleSize = 20.sp, icon = Icons.Outlined.Place, onClick = a.openNearby)
            if (s.libraryAvailable) BigButton("Offline library", Modifier.fillMaxWidth(), subtitle = "Downloaded reference packs", titleSize = 20.sp, icon = ArcIcons.MenuBook, onClick = a.openLibrary)

            SectionTitle("BATTERY")
            ToggleLine(
                "Max battery saving",
                "Dim screen, no animations, wake word off",
                s.maxSaving,
            ) { a.maxSaving(!s.maxSaving) }

            Spacer(Modifier.size(8.dp))
            Disclaimer(if (s.numbers.general == "112") "112" else "${s.numbers.general} / 112")
            BigButton("Exit emergency mode", Modifier.fillMaxWidth(), titleSize = 18.sp, minHeight = 64.dp, onClick = a.exit)
        }
        if (s.sirenOn) {
            // Pinned on a solid backdrop so it is always the first, unmistakable target while the alarm sounds.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Em.Bg).navigationBarsPadding().padding(16.dp)) {
                BigButton("■ STOP ALARM", Modifier.fillMaxWidth(), bg = Em.Red, minHeight = 96.dp, titleSize = 32.sp) { a.siren(false) }
            }
        }
    }
}

@Composable
private fun Header(b: BatteryState) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText("EMERGENCY", Modifier.weight(1f), style = emStyle(28.sp, Em.Red, FontWeight.Black))
        val ink = if (b.level in 0..15 && !b.charging) Em.Red else Em.Ink
        Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "Battery ${batteryText(b)}" }, verticalAlignment = Alignment.CenterVertically) {
            Image(rememberVectorPainter(ArcIcons.BatteryFull), null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(ink))
            BasicText(batteryText(b), style = emStyle(18.sp, ink, FontWeight.Bold))
        }
    }
}

/** "64% · about 5H 40M left", "64% · charging", "64%" (the battery glyph is drawn beside it). */
fun batteryText(b: BatteryState): String {
    if (b.level < 0) return "—"
    val tail = when {
        b.charging -> " · charging"
        b.minutesLeft != null -> " · ~" + dev.arc.launcher.data.BatteryEstimator.format(b.minutesLeft) + " left"
        else -> ""
    }
    return "${b.level}%$tail"
}

@Composable
private fun LocationPanel(ask: LocationAsk, a: EmergencyActions) {
    Column(
        Modifier.fillMaxWidth().clip(Shapes.s).background(Em.Panel).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText(
            when (ask) {
                LocationAsk.CAN_REQUEST -> "To add where you are, Andy needs location access. It is used only for this message."
                LocationAsk.NOT_IN_BUILD -> "This version of Andy can't read your location. Send the message without it, or share your location from your Maps app."
            },
            style = emStyle(17.sp),
        )
        ButtonRow {
            if (ask == LocationAsk.CAN_REQUEST) BigButton("Allow location", Modifier.weight(1f), bg = Em.Amber, ink = Em.Bg, titleSize = 18.sp, onClick = a.allowLocation)
            BigButton("Send without", Modifier.weight(1f), titleSize = 18.sp, onClick = a.sendWithoutLocation)
        }
    }
}

@Composable
internal fun ToggleLine(title: String, subtitle: String, on: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(Shapes.s)
            .background(Em.Panel)
            .semantics(mergeDescendants = true) { stateDescription = if (on) "On" else "Off" }
            .clickable(role = Role.Switch, onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(title, style = emStyle(20.sp, weight = FontWeight.Bold))
            BasicText(subtitle, style = emStyle(15.sp, Em.Dim))
        }
        BasicText(
            if (on) "ON" else "OFF",
            Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Em.Green else Em.Line).padding(horizontal = 12.dp, vertical = 6.dp),
            style = emStyle(18.sp, Em.Bg, FontWeight.Black),
        )
    }
}
