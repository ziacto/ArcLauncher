package dev.arc.launcher.ui.emergency

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Warning
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.arc.launcher.data.emergency.EmergencyMode

/**
 * Settings entry: a big red "Emergency mode" button plus the max-battery-saving toggle. [onEntered] closes the
 * panel it sits in so the emergency home shows at once.
 */
@Composable
fun EmergencySettingsEntry(onEntered: () -> Unit) {
    val ctx = LocalContext.current
    remember { EmergencyMode.init(ctx) }
    val active by EmergencyMode.active.collectAsStateWithLifecycle()
    val saving by EmergencyMode.maxSaving.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton(
            if (active) "Emergency mode is ON" else "Emergency mode",
            Modifier.fillMaxWidth(),
            icon = androidx.compose.material.icons.Icons.Filled.Warning,
            subtitle = "Big SOS buttons, share location, flashlight, alarm, offline first aid",
            bg = Em.Red, titleSize = 22.sp,
        ) {
            EmergencyMode.setActive(true)
            onEntered()
        }
        ToggleLine("Max battery saving in emergency", "Dim screen, no animations, wake word off", saving) {
            EmergencyMode.setMaxSaving(!saving)
        }
    }
}
