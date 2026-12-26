package dev.arc.launcher.data.emergency

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

data class GuideTopic(val id: String, val title: String, val note: String?, val steps: List<String>) {
    /** What is read aloud: the title, the note, then "1. …" each step. */
    fun spoken(): String = buildString {
        append(title).append(". ")
        note?.let { append(it).append(' ') }
        steps.forEachIndexed { i, s -> append(i + 1).append(". ").append(s).append(' ') }
    }.trim()
}

enum class GuideLang(val code: String, val label: String) { EN("en", "English"), AR("ar", "عربي") }

/**
 * The bundled offline first-aid and survival guide (assets/emergency/guide_<lang>.txt, plain text, a few KB).
 *
 * File format, one topic per block:
 * ```
 * ## topic-id | Title
 * ! optional warning line
 * 1. step
 * 2. step
 * ```
 * Lines starting with `#` followed by a space are comments.
 */
object FirstAidGuide {
    fun assetPath(lang: GuideLang) = "emergency/guide_${lang.code}.txt"

    fun load(context: Context, lang: GuideLang): List<GuideTopic> =
        runCatching { context.assets.open(assetPath(lang)).bufferedReader().use { parse(it.readText()) } }.getOrDefault(emptyList())

    fun parse(text: String): List<GuideTopic> {
        val out = mutableListOf<GuideTopic>()
        var id: String? = null
        var title = ""
        var note: String? = null
        val steps = mutableListOf<String>()
        fun flush() {
            id?.let { if (steps.isNotEmpty()) out += GuideTopic(it, title, note, steps.toList()) }
            id = null; note = null; steps.clear()
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("## ") -> {
                    flush()
                    val parts = line.removePrefix("## ").split('|', limit = 2)
                    id = parts[0].trim()
                    title = parts.getOrNull(1)?.trim().orEmpty().ifEmpty { id!! }
                }
                line.startsWith("# ") || line.isEmpty() -> Unit
                line.startsWith("!") -> note = line.removePrefix("!").trim()
                id != null -> {
                    val m = STEP.matchEntire(line)
                    if (m != null) steps += m.groupValues[1].trim()
                    else if (steps.isNotEmpty()) steps[steps.lastIndex] = steps.last() + " " + line
                }
            }
        }
        flush()
        return out
    }

    /** Guide language that matches the phone's language (Arabic for ar-*, English otherwise). */
    fun defaultLang(locale: Locale = Locale.getDefault()) = if (locale.language == "ar") GuideLang.AR else GuideLang.EN

    private val STEP = Regex("""^[0-9٠-٩]+[.)]\s*(.+)$""")
}

/**
 * Reads guide topics with the phone's own text-to-speech engine, which works offline (cloud voices don't).
 * Falls back to Andy's voice (VoiceHooks.muse) only if the system engine can't start.
 */
class GuideSpeaker(context: Context) {
    private var ready = false
    private var failed = false
    private var pending: Pair<String, GuideLang>? = null
    private val tts: TextToSpeech? = runCatching {
        TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            failed = !ready
            pending?.let { (t, l) -> pending = null; speak(t, l) }
        }
    }.getOrNull()

    fun speak(text: String, lang: GuideLang) {
        val engine = tts
        if (engine == null || failed) {
            dev.arc.launcher.data.voice.VoiceHooks.muse?.say(text)
            return
        }
        if (!ready) { pending = text to lang; return }
        runCatching {
            val locale = if (lang == GuideLang.AR) Locale("ar") else Locale.US
            if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) engine.language = locale
            engine.setSpeechRate(0.9f)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "guide")
        }
    }

    fun stop() { pending = null; runCatching { tts?.stop() } }

    fun shutdown() { stop(); runCatching { tts?.shutdown() } }
}
