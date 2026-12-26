package dev.arc.launcher.ui.overlay

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.arc.launcher.MainViewModel
import dev.arc.launcher.data.SetupBackup
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.theme.LocalArc
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings > SYSTEM: save the whole setup to a file, or load one (e.g. on a new phone). */
@Composable
fun BackupControls(vm: MainViewModel) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun toast(msg: String) = dev.arc.launcher.ui.HudToast.show(ctx, msg)

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { SetupBackup.export(ctx, vm.prefs, uri) }
                .onSuccess { toast("Setup exported") }
                .onFailure { toast("Export failed: ${it.message}") }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { SetupBackup.import(ctx, vm.prefs, uri) }
                .onSuccess { r ->
                    toast(
                        "Setup imported · ${r.restoredApps} apps restored" +
                            if (r.skippedApps > 0) " · ${r.skippedApps} not installed" else ""
                    )
                }
                .onFailure { toast("Import failed: ${it.message}") }
        }
    }

    HudChip("⇩ EXPORT SETUP", Modifier.fillMaxWidth(), color = c.textDim) {
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date())
        exporter.launch("arc-setup-$stamp.json")
    }
    HudChip("⇧ IMPORT SETUP", Modifier.fillMaxWidth(), color = c.textDim) {
        importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
    }
}
