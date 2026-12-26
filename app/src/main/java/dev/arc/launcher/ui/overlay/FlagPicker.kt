package dev.arc.launcher.ui.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.arc.launcher.data.OccasionCalendar
import dev.arc.launcher.ui.FlagArt
import dev.arc.launcher.ui.FlagCatalog
import dev.arc.launcher.ui.HudShape
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.MiniFlag
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.readableWidth
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.flagCodeOf
import dev.arc.launcher.ui.theme.flagThemeIndex
import java.text.Collator

/**
 * Every country's flag theme: searchable by name (in the phone's language or English) or ISO code,
 * with the phone's own country suggested first. A tap applies the theme at once and the list stays
 * open, so the panel recolours as you browse; back or the title closes it.
 */
@Composable
fun FlagPickerDialog(selected: Int, onSelect: (Int) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        FlagPicker(selected, onSelect, onClose)
    }
}

@Composable
fun FlagPicker(selected: Int, onSelect: (Int) -> Unit, onClose: () -> Unit) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val all = remember {
        FlagArt.init(ctx)
        val collator = Collator.getInstance()
        FlagCatalog.codes.map { it to FlagCatalog.name(it) }.sortedWith { a, b -> collator.compare(a.second, b.second) }
    }
    val suggested = remember { FlagCatalog.suggested(ctx) }
    val shown = remember(query) { all.filter { FlagCatalog.matches(it.first, query) } }
    val current = flagCodeOf(selected)
    Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.readableWidth().padding(horizontal = Space.gutter)) {
            HudText(
                "‹ ALL COUNTRIES",
                Modifier
                    .clickable(role = Role.Button, onClick = onClose)
                    .padding(vertical = 16.dp),
                color = c.accent, size = 14.sp,
            )
            Box(
                Modifier.fillMaxWidth().border(1.dp, c.textDim.copy(alpha = .6f), HudShape).padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (query.isEmpty()) BasicText("Search ${all.size} countries", style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 15.sp))
                BasicTextField(
                    query, { query = it.take(40) },
                    Modifier.fillMaxWidth().semantics { contentDescription = "Search countries" },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp),
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
            }
        }
        LazyColumn(Modifier.weight(1f).readableWidth().padding(horizontal = Space.gutter)) {
            if (query.isBlank() && suggested != null) {
                item(key = "suggested-label") { SectionLabel("SUGGESTED") }
                item(key = "suggested") { CountryRow(suggested, FlagCatalog.name(suggested), suggested == current, onSelect) }
            }
            item(key = "all-label") { SectionLabel(if (query.isBlank()) "ALL COUNTRIES [${all.size}]" else "MATCHES [${shown.size}]") }
            items(shown, key = { it.first }) { (code, name) -> CountryRow(code, name, code == current, onSelect) }
            if (shown.isEmpty()) item(key = "none") {
                BasicText("No country matches \"$query\"", style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp))
            }
        }
    }
}

@Composable
private fun CountryRow(code: String, name: String, on: Boolean, onSelect: (Int) -> Unit) {
    val c = LocalArc.current
    val index = remember(code) { flagThemeIndex(code) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .selectable(selected = on, role = Role.RadioButton) { onSelect(index) }
            .semantics { contentDescription = "$name flag theme" }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.border(if (on) 2.dp else 1.dp, if (on) c.accent else c.textDim.copy(alpha = .4f), HudShape).padding(3.dp)) {
            MiniFlag(code, Modifier.size(40.dp, 30.dp).clip(HudShape))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            BasicText(
                name,
                style = TextStyle(fontFamily = Sans, color = if (on) c.accent else c.text, fontSize = 15.sp),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            OccasionCalendar.hint(index)?.let { HudText(it, color = c.textDim, size = 11.sp, spacing = .5.sp) }
        }
        HudText(if (on) "● $code" else code, color = if (on) c.accent else c.textDim, size = 11.sp)
    }
}
