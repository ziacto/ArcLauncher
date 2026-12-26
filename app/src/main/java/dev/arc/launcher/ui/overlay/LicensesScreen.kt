package dev.arc.launcher.ui.overlay

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Space

/** One third-party component and the licence file (under assets/licenses) that covers it. */
data class OssEntry(val name: String, val usage: String, val license: String, val files: List<String>)

/** Everything ARC ships that isn't ARC's own code. Keep in sync with app/build.gradle.kts and res/font. */
val OssEntries = listOf(
    OssEntry("Vosk speech recognition + small English model", "Offline wake word", "Apache-2.0", listOf("Vosk-NOTICE.txt", "Apache-2.0.txt")),
    OssEntry("Kokoro-82M voice + sherpa-onnx", "Natural offline voice", "Apache-2.0 (espeak-ng: GPL-3.0)", listOf("Kokoro-NOTICE.txt", "Apache-2.0.txt", "GPL-3.0.txt")),
    OssEntry("Space Grotesk", "Display and body font", "SIL OFL 1.1", listOf("SpaceGrotesk-OFL.txt")),
    OssEntry("JetBrains Mono", "HUD and monospace font", "SIL OFL 1.1", listOf("JetBrainsMono-OFL.txt")),
    OssEntry("flag-icons v7.6.0", "Country flag themes", "MIT", listOf("flag-icons-MIT.txt")),
    OssEntry("ZXing core", "QR codes for theme sharing", "Apache-2.0", listOf("Apache-2.0.txt")),
    OssEntry("AndroidX and Jetpack Compose", "UI toolkit and libraries", "Apache-2.0", listOf("Apache-2.0.txt")),
    OssEntry("Kotlin and kotlinx.coroutines", "Language runtime", "Apache-2.0", listOf("Apache-2.0.txt")),
)

internal fun readLicense(context: Context, file: String): String =
    runCatching { context.assets.open("licenses/$file").bufferedReader().use { it.readText() } }
        .getOrDefault("(licence text missing: $file)")

/** System → Open-source licences: the list, and the full text of whichever entry is tapped. */
@Composable
fun LicensesScreen(onClose: () -> Unit) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    var open by remember { mutableStateOf<OssEntry?>(null) }
    Dialog(onDismissRequest = { if (open != null) open = null else onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LazyColumn(
            Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = Space.gutter),
        ) {
            item {
                HudText(
                    if (open == null) "‹ OPEN-SOURCE LICENCES" else "‹ ${open!!.name.uppercase()}",
                    Modifier.clickable { if (open != null) open = null else onClose() }.padding(vertical = 16.dp),
                    color = c.accent, size = 14.sp,
                )
            }
            val current = open
            if (current == null) {
                item {
                    BasicText(
                        "AI Andy is built with these open-source components. Tap one to read its licence.",
                        style = TextStyle(color = c.textDim, fontSize = 13.sp),
                    )
                }
                items(OssEntries) { e ->
                    Column(Modifier.fillMaxWidth().clickable { open = e }.padding(vertical = 12.dp)) {
                        HudText(e.name, size = 13.sp)
                        BasicText("${e.usage} · ${e.license}", style = TextStyle(color = c.textDim, fontSize = 12.sp))
                    }
                }
            } else {
                items(current.files) { f ->
                    SectionLabel(f)
                    BasicText(readLicense(ctx, f), style = TextStyle(color = c.text, fontSize = 11.sp, fontFamily = FontFamily.Monospace))
                }
            }
        }
    }
}
