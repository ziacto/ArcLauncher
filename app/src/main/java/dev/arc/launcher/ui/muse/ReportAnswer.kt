@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.muse

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.AnswerReport
import dev.arc.launcher.data.ai.AnswerReports
import dev.arc.launcher.data.ai.ReportReason
import dev.arc.launcher.data.ai.ReportSource
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.HudToast
import dev.arc.launcher.ui.ToggleRow
import dev.arc.launcher.ui.consent.ArcSheetDialog
import dev.arc.launcher.ui.consent.SheetActions
import dev.arc.launcher.ui.consent.SheetBody
import dev.arc.launcher.ui.consent.SheetHeader
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Space

/**
 * "Report this answer": a small flag action under an AI answer (Andy's replies, Learn summaries, camera answers).
 * It opens [ReportAnswerSheet]; the report is kept in the local log and, if the user leaves the switch on, drafted as
 * an email to the support address. Only the flagged answer (and the request that led to it) is included.
 */
@Composable
fun ReportAnswerAction(
    answer: String,
    source: ReportSource,
    modifier: Modifier = Modifier,
    question: String = "",
    /** The camera screen's large, high-contrast type. */
    large: Boolean = false,
) {
    val c = LocalArc.current
    var open by rememberSaveable { mutableStateOf(false) }
    val size: TextUnit = if (large) 15.sp else 10.sp
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { open = true }
            .semantics(mergeDescendants = true) { contentDescription = "Report this answer" }
            .padding(horizontal = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            rememberVectorPainter(ArcIcons.ReportFlag), null,
            Modifier.size(if (large) 20.dp else 14.dp),
            colorFilter = ColorFilter.tint(c.textDim),
        )
        Spacer(Modifier.width(Space.xs))
        HudText("REPORT", color = c.textDim, size = size, spacing = 1.sp)
    }
    if (open) ReportAnswerDialog(answer, question, source) { open = false }
}

/** The report sheet in a dialog; files the report on REPORT. */
@Composable
fun ReportAnswerDialog(answer: String, question: String, source: ReportSource, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var reason by rememberSaveable { mutableStateOf<ReportReason?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf(true) }
    ArcSheetDialog(onDismiss = onDone) {
        ReportAnswerSheet(
            reason = reason, onReason = { reason = it },
            note = note, onNote = { note = it.take(AnswerReports.MAX_NOTE) },
            email = email, onEmail = { email = it },
            onCancel = onDone,
            onSubmit = {
                val report = AnswerReport(
                    at = System.currentTimeMillis(),
                    source = source,
                    reason = reason ?: ReportReason.OTHER,
                    answer = answer,
                    question = question,
                    note = note.trim(),
                    model = runCatching { AiSettings.get(ctx).config.value.effectiveModel }.getOrDefault(""),
                )
                fileReport(ctx, report, email)
                onDone()
            },
        )
    }
}

/** Saves [report] locally and, when [email] is on, opens a mail draft to the support address. */
internal fun fileReport(ctx: android.content.Context, report: AnswerReport, email: Boolean) {
    runCatching { AnswerReports.get(ctx).add(report) }
    var mailed = false
    if (email) {
        mailed = try {
            ctx.startActivity(Intent.createChooser(AnswerReports.emailIntent(report), "Email the report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) { false }
    }
    HudToast.show(
        ctx,
        when {
            !email || mailed -> "Thanks for the report. It helps make Andy better."
            else -> "Thanks. No email app found, so the report is saved on this phone."
        },
    )
}

/** The sheet's content: reasons, an optional note, the email switch and the two actions. Stateless. */
@Composable
fun ReportAnswerSheet(
    reason: ReportReason?,
    onReason: (ReportReason) -> Unit,
    note: String,
    onNote: (String) -> Unit,
    email: Boolean,
    onEmail: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
) {
    val c = LocalArc.current
    SheetHeader(ArcIcons.ReportFlag, "Report this answer", kicker = "AI-GENERATED")
    SheetBody("What's wrong with it? Reports help make the answers safer. Only this answer and your note are included.", dim = true)
    FlowRow(
        Modifier.fillMaxWidth().padding(top = Space.l),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        ReportReason.entries.forEach { r ->
            HudChip(r.label.uppercase(), selected = reason == r) { onReason(r) }
        }
    }
    Box(
        Modifier.fillMaxWidth().padding(top = Space.l)
            .border(1.dp, c.textDim.copy(alpha = .5f), Shapes.s)
            .padding(horizontal = Space.l, vertical = Space.m),
    ) {
        if (note.isEmpty()) HudText("Add a note (optional)", color = c.textDim, size = 14.sp)
        BasicTextField(
            note, onNote,
            textStyle = TextStyle(color = c.text, fontSize = 15.sp, fontFamily = Sans),
            cursorBrush = SolidColor(c.accent),
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp).semantics { contentDescription = "Note about this answer" },
        )
    }
    ToggleRow("Email it to the AI Andy team", "Opens your email app with the report filled in", email, onEmail)
    BasicText(
        "A copy stays on this phone; clear it any time in Privacy.",
        style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 12.sp),
    )
    SheetActions("CANCEL", if (reason == null) "CHOOSE A REASON" else "SEND REPORT", onCancel) { if (reason != null) onSubmit() }
}
