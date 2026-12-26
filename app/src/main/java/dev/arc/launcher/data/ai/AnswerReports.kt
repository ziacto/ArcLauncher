package dev.arc.launcher.data.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Where reports of AI answers go when the user also emails them (Play's AI-Generated Content policy: users can flag
 * an answer to the developer without leaving the app).
 *
 * TODO(owner): replace with the real support inbox before release.
 */
const val SUPPORT_EMAIL = "support@aiandy.app"

/** Why an answer was reported. */
enum class ReportReason(val label: String) {
    HARMFUL("Harmful"),
    WRONG("Wrong"),
    OFFENSIVE("Offensive"),
    OTHER("Other"),
}

/** Which AI surface produced the answer. */
enum class ReportSource(val label: String) {
    ANDY("$MUSE_NAME reply"),
    LEARN("Learn AI summary"),
    CAMERA("Camera explain"),
}

/** One flagged answer. Only the flagged turn is kept: the answer, the question that led to it (if any) and the note. */
data class AnswerReport(
    val at: Long,
    val source: ReportSource,
    val reason: ReportReason,
    val answer: String,
    val question: String = "",
    val note: String = "",
    val model: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("at", at).put("source", source.name).put("reason", reason.name)
        .put("answer", answer).put("question", question).put("note", note).put("model", model)

    /** Plain-text body for the support email. */
    fun emailBody(): String = buildString {
        appendLine("Reported AI answer")
        appendLine("Reason: ${reason.label}")
        appendLine("Where: ${source.label}")
        if (model.isNotBlank()) appendLine("Model: $model")
        appendLine("When: ${iso(at)}")
        if (note.isNotBlank()) { appendLine(); appendLine("Note: $note") }
        if (question.isNotBlank()) { appendLine(); appendLine("Request:"); appendLine(question) }
        appendLine(); appendLine("Answer:"); appendLine(answer)
        appendLine(); append("Only this answer is included. Sent from AI Andy.")
    }

    companion object {
        fun fromJson(o: JSONObject): AnswerReport? = runCatching {
            AnswerReport(
                at = o.getLong("at"),
                source = ReportSource.valueOf(o.getString("source")),
                reason = ReportReason.valueOf(o.getString("reason")),
                answer = o.optString("answer"),
                question = o.optString("question"),
                note = o.optString("note"),
                model = o.optString("model"),
            )
        }.getOrNull()

        private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
    }
}

/**
 * The local log of reported answers: a small JSON array in the app's private files (not backed up), newest last,
 * capped at [MAX] entries with each text trimmed, so it can never grow without bound.
 */
class AnswerReports(private val file: File) {

    @Synchronized
    fun add(report: AnswerReport) {
        val trimmed = report.copy(
            answer = report.answer.take(MAX_TEXT),
            question = report.question.take(MAX_TEXT),
            note = report.note.take(MAX_NOTE),
        )
        val all = (all() + trimmed).takeLast(MAX)
        val arr = JSONArray().apply { all.forEach { put(it.toJson()) } }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) { file.writeText(arr.toString()); tmp.delete() }
    }

    @Synchronized
    fun all(): List<AnswerReport> {
        if (!file.exists()) return emptyList()
        val arr = runCatching { JSONArray(file.readText()) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(AnswerReport::fromJson) }
    }

    @Synchronized
    fun clear() { file.delete() }

    companion object {
        const val MAX = 50
        const val MAX_TEXT = 2_000
        const val MAX_NOTE = 500
        const val FILE = "ai_answer_reports.json"

        fun get(context: Context) = AnswerReports(File(context.applicationContext.filesDir, FILE))

        /** An email draft to [SUPPORT_EMAIL] (ACTION_SENDTO, so only mail apps answer). Nothing is sent without the user. */
        fun emailIntent(report: AnswerReport): Intent =
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
                putExtra(Intent.EXTRA_SUBJECT, "AI Andy: reported answer (${report.reason.label})")
                putExtra(Intent.EXTRA_TEXT, report.emailBody())
            }
    }
}
