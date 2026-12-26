package dev.arc.launcher.ui.emergency

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.emergency.GuideLang
import dev.arc.launcher.data.emergency.GuideTopic

/**
 * The offline guide: a list of topics, then one topic's numbered steps with "read aloud". Arabic lays out right to
 * left regardless of the phone's language.
 */
@Composable
fun GuideScreen(
    lang: GuideLang,
    topics: List<GuideTopic>,
    open: GuideTopic?,
    speaking: Boolean,
    numbers: String,
    onLang: (GuideLang) -> Unit,
    onOpen: (GuideTopic?) -> Unit,
    onSpeak: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val dir = if (lang == GuideLang.AR) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides dir) {
        LazyColumn(
            Modifier.fillMaxSize().background(Em.Bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp).widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    BigButton(if (lang == GuideLang.AR) "→ رجوع" else "← Back", minHeight = 56.dp, titleSize = 18.sp) {
                        if (open != null) onOpen(null) else onBack()
                    }
                    val other = if (lang == GuideLang.AR) GuideLang.EN else GuideLang.AR
                    BigButton(other.label, minHeight = 56.dp, titleSize = 18.sp) { onLang(other) }
                }
            }
            item { Disclaimer(numbers, arabic = lang == GuideLang.AR) }
            if (open == null) {
                item {
                    BasicText(
                        if (lang == GuideLang.AR) "الإسعافات الأولية والنجاة" else "First aid & survival",
                        Modifier.semantics { heading() },
                        style = emStyle(26.sp, weight = FontWeight.Black),
                    )
                }
                items(topics, key = { it.id }) { t ->
                    BigButton(t.title, Modifier.fillMaxWidth(), minHeight = 64.dp, titleSize = 20.sp) { onOpen(t) }
                }
            } else {
                item {
                    BasicText(open.title, Modifier.semantics { heading() }, style = emStyle(26.sp, weight = FontWeight.Black))
                }
                item {
                    BigButton(
                        if (speaking) (if (lang == GuideLang.AR) "■ إيقاف القراءة" else "■ Stop reading")
                        else (if (lang == GuideLang.AR) "اقرأ بصوت عالٍ" else "Read aloud"),
                        Modifier.fillMaxWidth(),
                        bg = if (speaking) Em.Ink else Em.Panel, ink = if (speaking) Em.Bg else Em.Ink, titleSize = 20.sp,
                    ) { onSpeak(!speaking) }
                }
                open.note?.let { n -> item { BasicText(n, style = emStyle(18.sp, Em.Amber, FontWeight.Bold)) } }
                items(open.steps.size) { i ->
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BasicText("${i + 1}", style = emStyle(24.sp, Em.Red, FontWeight.Black))
                        BasicText(open.steps[i], Modifier.weight(1f), style = emStyle(20.sp))
                    }
                }
            }
            item { Column(Modifier.padding(bottom = 24.dp)) {} }
        }
    }
}
