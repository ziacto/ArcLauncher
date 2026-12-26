package dev.arc.launcher.data.vision

import android.content.Context
import androidx.core.content.edit
import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.ImagePart
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

// ---- Settings: which model looks at photos ---------------------------------------------------------

/**
 * The "vision model": the model that reads photos. Blank override = automatic: the main model when it can read
 * images ([AiConfig.supportsVision]), else a known vision model of the provider (OpenCode Go → qwen3.8-flash,
 * verified to read image_url data URIs), else none (the photo is not sent; only the on-device hints are).
 */
class VisionSettings private constructor(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var modelOverride: String
        get() = sp.getString(KEY_MODEL, "").orEmpty()
        set(v) = sp.edit { putString(KEY_MODEL, v.trim()) }

    companion object {
        const val FILE = "arc_vision"
        private const val KEY_MODEL = "vision_model"

        @Volatile private var instance: VisionSettings? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: VisionSettings(context).also { instance = it }
        }
    }
}

/** How a photo question reaches the AI. */
sealed interface VisionRoute {
    /** Send the photo (plus hints) to [config]'s model. */
    data class WithImage(val config: AiConfig) : VisionRoute

    /** The provider has no image-capable model: send only the on-device hints (the photo stays on the phone). */
    data class HintsOnly(val config: AiConfig) : VisionRoute

    /** No AI set up: answer on the phone. */
    data object Offline : VisionRoute

    companion object {
        /** Known image-capable defaults per provider, used when the main model can't read images. */
        val DEFAULT_VISION_MODEL = mapOf(ProviderKind.OPENCODE_GO to "qwen3.8-flash")

        fun resolve(ai: AiConfig, override: String = ""): VisionRoute {
            if (ai.provider == ProviderKind.NONE) return Offline
            if (override.isNotBlank()) return WithImage(ai.copy(model = override.trim()))
            if (ai.supportsVision) return WithImage(ai)
            DEFAULT_VISION_MODEL[ai.provider]?.let { return WithImage(ai.copy(model = it)) }
            return HintsOnly(ai)
        }
    }
}

// ---- Seams -----------------------------------------------------------------------------------------

/** One request to the AI: a system prompt and one user turn (text, optionally with the photo). */
fun interface VisionChat {
    suspend fun ask(system: String, user: ChatMsg.User): String
}

/** A Wikipedia page summary. [license] is shown with the source line. */
data class WikiSummary(val title: String, val extract: String, val url: String?, val lang: String) {
    val license get() = "CC BY-SA 4.0"
}

fun interface WikiLookup {
    /** Best effort: null when there is no such page, it's a disambiguation page, or the network fails. */
    suspend fun summary(lang: String, title: String): WikiSummary?
}

/** Wikipedia's REST summary endpoint, called directly (only the subject's title is sent, never the photo). */
object WikipediaSummaries : WikiLookup {
    private const val UA = "AndyLauncher/0.1 (dev.arc.launcher)"
    private val LANG = Regex("^[a-z]{2,3}(-[a-z]+)?$")

    fun url(lang: String, title: String): String =
        "https://$lang.wikipedia.org/api/rest_v1/page/summary/" +
            URLEncoder.encode(title.trim().replace(' ', '_'), "UTF-8").replace("+", "%20")

    /** Parses the REST summary JSON; null for disambiguation pages or empty extracts. */
    fun parse(json: String, lang: String): WikiSummary? = runCatching {
        val o = JSONObject(json)
        if (o.optString("type") == "disambiguation") return null
        val extract = o.optString("extract").trim().takeIf { it.isNotEmpty() } ?: return null
        val page = o.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page")?.takeIf { it.isNotBlank() }
        WikiSummary(o.optString("title").ifBlank { o.optString("displaytitle") }, extract, page, lang)
    }.getOrNull()

    private fun readCapped(input: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    override suspend fun summary(lang: String, title: String): WikiSummary? {
        val l = lang.lowercase()
        if (!LANG.matches(l) || title.isBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val c = URL(url(l, title)).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 5_000
                    c.readTimeout = 6_000
                    c.instanceFollowRedirects = true
                    c.setRequestProperty("User-Agent", UA)
                    c.setRequestProperty("Accept", "application/json")
                    if (c.responseCode != 200) return@runCatching null
                    val body = c.inputStream.use { readCapped(it, 256 * 1024) }.toString(Charsets.UTF_8)
                    parse(body, l)
                } finally {
                    c.disconnect()
                }
            }.getOrNull()
        }
    }
}

// ---- Prompts and parsing (pure) --------------------------------------------------------------------

object VisionPrompts {
    const val SUBJECT_PREFIX = "SUBJECT:"

    fun languageName(lang: String): String =
        Locale.forLanguageTag(lang).getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }

    fun system(lang: String): String = """
        You are Andy, a phone assistant helping someone understand what their camera sees. Many users have low
        vision, so be concrete: say what the thing is, then the single most useful detail (what text says, what it
        is for, a warning, a price, a date). Answer in ${languageName(lang)} in 2-3 short spoken sentences, no lists,
        no markdown, no preamble. Use the on-device hints when they help, but trust the photo if they disagree.
        If you can't tell, say so briefly. Never identify real people by face.
        On the very last line write "$SUBJECT_PREFIX" followed by the English Wikipedia article title for the main
        subject when it is a specific, encyclopedic thing (a landmark, artwork, species, product, dish), or
        "$SUBJECT_PREFIX none".
    """.trimIndent()

    /** The user turn: the question, then the hints (when any). [withPhoto] false says the photo isn't attached. */
    fun userText(question: String, hints: VisionHints, withPhoto: Boolean = true): String = buildString {
        append(question.trim().ifBlank { DEFAULT_QUESTION })
        val h = hints.formatForPrompt()
        if (h.isNotEmpty()) append("\n\n").append(h)
        if (!withPhoto) append("\n\n(The photo itself isn't available to you; answer from the on-device hints only.)")
    }

    fun readTextQuestion(lang: String) =
        "Read out all the text in this photo, exactly as written, in reading order. Don't translate or summarise. " +
            "If there is none, say so in ${languageName(lang)}."

    fun translateQuestion(lang: String) =
        "Translate the text in this photo into ${languageName(lang)}. Give only the translation, as it would be " +
            "spoken. If the text is already in ${languageName(lang)}, say what it means in one sentence."

    fun moreQuestion(previous: String) =
        "You already said: \"$previous\". Tell me more about it: two or three new, useful facts."

    const val DEFAULT_QUESTION = "What am I looking at?"

    /** Splits the model's reply into the spoken answer and the Wikipedia subject (null for none). */
    fun parse(raw: String): Pair<String, String?> {
        val lines = raw.trim().lines()
        val idx = lines.indexOfLast { it.trim().removePrefix("**").uppercase().startsWith(SUBJECT_PREFIX) }
        val subject = if (idx >= 0) {
            lines[idx].trim().removePrefix("**").substring(SUBJECT_PREFIX.length).trim().trim('*', '"', '.', ' ')
                .takeUnless { it.isBlank() || it.equals("none", ignoreCase = true) || it.equals("unknown", true) }
        } else null
        val body = (if (idx >= 0) lines.filterIndexed { i, _ -> i != idx } else lines).joinToString(" ")
        return cleanSpoken(body) to subject
    }

    /** Strips markdown and squeezes whitespace so TTS reads it naturally; caps very long replies. */
    fun cleanSpoken(s: String, max: Int = 700): String {
        val t = s.replace(Regex("[*_`#>]+"), "").replace(Regex("\\s+"), " ").trim()
        return if (t.length <= max) t else t.take(max).substringBeforeLast(' ') + "…"
    }

    /** The first [n] sentences of [text] (for speaking a Wikipedia extract). */
    fun firstSentences(text: String, n: Int = 3): String {
        val parts = Regex("(?<=[.!?。؟])\\s+").split(text.trim())
        return parts.take(n).joinToString(" ").trim()
    }
}

// ---- Offline answers (pure) ------------------------------------------------------------------------

object OfflineAnswers {
    private fun ar(lang: String) = lang.lowercase().startsWith("ar")

    /** A short spoken answer from the on-device hints alone ("I can read: …"). */
    fun describe(hints: VisionHints, lang: String, maxText: Int = 300): String {
        val parts = mutableListOf<String>()
        if (hints.hasText) {
            val t = VisionHints.cleanOcr(hints.text).replace('\n', ' ')
            val shown = if (t.length > maxText) t.take(maxText).substringBeforeLast(' ') + "…" else t
            parts += (if (ar(lang)) "أستطيع أن أقرأ: " else "I can read: ") + shown
        }
        hints.barcodes.firstOrNull()?.let {
            parts += if (ar(lang)) "يوجد رمز: ${it.value.take(120)}" else "There's a ${it.kind}: ${it.value.take(120)}"
        }
        val labels = hints.topLabels(3)
        if (labels.isNotEmpty()) {
            val l = labels.joinToString(", ") { it.text.lowercase() }
            parts += (if (ar(lang)) "يبدو أنه: " else "It looks like: ") + l
        }
        if (parts.isEmpty()) return nothingSeen(lang)
        return parts.joinToString(". ") { it.trimEnd('.') } + "."
    }

    fun nothingSeen(lang: String) =
        if (ar(lang)) "لم أتمكن من تمييز شيء. جرّب مع إضاءة أفضل أو اتصل بالإنترنت."
        else "I couldn't make anything out. Try again with more light, or connect to the internet."

    fun noText(lang: String) = if (ar(lang)) "لا أرى أي نص." else "I can't see any text."

    fun needsInternet(lang: String) =
        if (ar(lang)) "أحتاج إلى الإنترنت والذكاء الاصطناعي لذلك." else "I need the internet and an AI connection for that."

    fun source(lang: String) = if (ar(lang)) "على الجهاز (دون إنترنت)" else "On this phone (offline)"
}

// ---- The explainer ---------------------------------------------------------------------------------

/** Andy's answer about a photo. [spoken] is what to say aloud; [source] the attribution line. */
data class Explanation(
    val spoken: String,
    val source: String,
    val hints: VisionHints,
    val subject: String? = null,
    val wiki: WikiSummary? = null,
    val offline: Boolean = false,
)

/**
 * "Explain what I'm looking at": on-device OCR/labels/barcodes first, then the vision model with the photo and
 * those hints, then (best effort) a Wikipedia summary of the identified subject.
 *
 * Privacy: the photo goes only to the user's chosen AI provider (and only on a [VisionRoute.WithImage] route);
 * Wikipedia receives only the subject's title. Nothing is stored here: the caller owns and deletes the file.
 */
class CameraExplainer(
    private val analyzer: VisionAnalyzer,
    private val route: () -> VisionRoute,
    private val chatFor: (AiConfig) -> VisionChat,
    private val wiki: WikiLookup? = WikipediaSummaries,
    private val timeoutMs: Long = AI_TIMEOUT_MS,
) {
    suspend fun hints(photo: PreparedPhoto): VisionHints =
        runCatching { analyzer.analyze(photo.bitmap) }.getOrElse { if (it is CancellationException) throw it else VisionHints() }

    /** Answers [question] about [photo] in [lang] (a BCP-47 language such as "en" or "ar"). Never throws (except cancellation). */
    suspend fun explain(photo: PreparedPhoto, question: String, lang: String, known: VisionHints? = null): Explanation {
        val hints = known ?: hints(photo)
        val reply = ask(photo, VisionPrompts.system(lang), question, hints) ?: return offline(hints, lang)
        val (answer, subject) = VisionPrompts.parse(reply.text)
        if (answer.isBlank()) return offline(hints, lang)
        val page = subject?.let { lookup(lang, it) }
        val src = buildString {
            append(reply.via)
            if (page != null) append(" · Wikipedia: ${page.title} (${page.license})")
        }
        return Explanation(answer, src, hints, subject, page)
    }

    /** "Read the text": the on-device OCR when it found Latin text, else the vision model (e.g. Arabic script). */
    suspend fun readText(photo: PreparedPhoto, lang: String, prev: Explanation?): Explanation {
        val hints = prev?.hints ?: hints(photo)
        if (hints.hasText) {
            return Explanation(VisionHints.cleanOcr(hints.text).replace('\n', ' '), OfflineAnswers.source(lang), hints, offline = true)
        }
        val reply = ask(photo, plainSystem(lang), VisionPrompts.readTextQuestion(lang), hints)
            ?: return Explanation(OfflineAnswers.noText(lang), OfflineAnswers.source(lang), hints, offline = true)
        return Explanation(VisionPrompts.parse(reply.text).first, reply.via, hints)
    }

    suspend fun translate(photo: PreparedPhoto, lang: String, prev: Explanation?): Explanation {
        val hints = prev?.hints ?: hints(photo)
        val reply = ask(photo, plainSystem(lang), VisionPrompts.translateQuestion(lang), hints)
            ?: return Explanation(OfflineAnswers.needsInternet(lang), OfflineAnswers.source(lang), hints, offline = true)
        return Explanation(VisionPrompts.parse(reply.text).first, reply.via, hints)
    }

    /** "Tell me more": the Wikipedia summary when there is one (no AI call), else a follow-up to the model. */
    suspend fun more(photo: PreparedPhoto, lang: String, prev: Explanation): Explanation {
        prev.wiki?.let { w ->
            return prev.copy(spoken = VisionPrompts.firstSentences(w.extract, 3), source = "Wikipedia: ${w.title} (${w.license})")
        }
        val reply = ask(photo, VisionPrompts.system(lang), VisionPrompts.moreQuestion(prev.spoken), prev.hints)
            ?: return prev.copy(spoken = OfflineAnswers.needsInternet(lang), source = OfflineAnswers.source(lang), offline = true)
        return prev.copy(spoken = VisionPrompts.parse(reply.text).first, source = reply.via, offline = false)
    }

    private fun plainSystem(lang: String) =
        "You are Andy, a phone assistant. Reply in plain spoken sentences, no markdown. Default language: " +
            "${VisionPrompts.languageName(lang)}. On the last line write \"${VisionPrompts.SUBJECT_PREFIX} none\"."

    private class Reply(val text: String, val via: String)

    /** One AI call; null when there is no AI, no connection, or it failed (callers fall back to on-device). */
    private suspend fun ask(photo: PreparedPhoto, system: String, question: String, hints: VisionHints): Reply? {
        val r = route()
        val (config, withPhoto) = when (r) {
            is VisionRoute.WithImage -> r.config to true
            is VisionRoute.HintsOnly -> if (hints.isEmpty) return null else r.config to false
            VisionRoute.Offline -> return null
        }
        val images: List<ImagePart> = if (withPhoto) listOf(photo.toImagePart()) else emptyList()
        val user = ChatMsg.User(VisionPrompts.userText(question, hints, withPhoto), images)
        return try {
            val text = withTimeout(timeoutMs) { chatFor(config).ask(system, user) }
            text.takeIf { it.isNotBlank() }?.let { Reply(it, "${config.provider.label} · ${config.effectiveModel}") }
        } catch (e: TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiError) {
            null
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }

    private suspend fun lookup(lang: String, subject: String): WikiSummary? {
        val w = wiki ?: return null
        return runCatching {
            withTimeout(WIKI_TIMEOUT_MS) { w.summary(lang, subject) ?: if (lang != "en") w.summary("en", subject) else null }
        }.getOrElse { if (it is CancellationException && it !is TimeoutCancellationException) throw it else null }
    }

    private fun offline(hints: VisionHints, lang: String) =
        Explanation(OfflineAnswers.describe(hints, lang), OfflineAnswers.source(lang), hints, offline = true)

    companion object {
        const val AI_TIMEOUT_MS = 30_000L
        const val WIKI_TIMEOUT_MS = 7_000L

        /** The production explainer: ML Kit, the user's AI settings and key, Wikipedia. */
        fun forApp(context: Context, analyzer: VisionAnalyzer = MlKitVision()): CameraExplainer {
            val app = context.applicationContext
            val settings = AiSettings.get(app)
            val vision = VisionSettings.get(app)
            return CameraExplainer(
                analyzer = analyzer,
                route = { VisionRoute.resolve(settings.config.value, vision.modelOverride) },
                chatFor = { cfg ->
                    VisionChat { system, user ->
                        val key = SecureStore(app).get(cfg.provider)
                        LlmClient.create(cfg, key).chat(system, listOf(user)).text
                    }
                },
                wiki = learnWiki(app),
            )
        }

        /**
         * One-shot public API for Andy's tools/voice: explain the photo at [photo] (deleted afterwards unless
         * [keepFile]) and return the answer. [lang] defaults to the voice language.
         */
        suspend fun explainFile(
            context: Context,
            photo: File,
            question: String = VisionPrompts.DEFAULT_QUESTION,
            lang: String = defaultLanguage(context),
            keepFile: Boolean = false,
        ): Explanation {
            try {
                val prepared = withContext(Dispatchers.Default) { PhotoPrep.prepare(photo) }
                    ?: return Explanation(OfflineAnswers.nothingSeen(lang), OfflineAnswers.source(lang), VisionHints(), offline = true)
                val analyzer = MlKitVision()
                try {
                    return forApp(context, analyzer).explain(prepared, question, lang)
                } finally {
                    analyzer.close()
                }
            } finally {
                if (!keepFile) photo.delete()
            }
        }

        /**
         * Wikipedia via the Learn agent's repository (its cache, allow-listed transport and title search), falling
         * back to the direct REST call if that fails.
         */
        private fun learnWiki(app: Context) = WikiLookup { lang, title ->
            runCatching {
                dev.arc.launcher.data.learn.Learn.get(app).wikiSummary(title, lang)
                    ?.takeIf { it.extract.isNotBlank() }
                    ?.let { WikiSummary(it.title, it.extract, it.pageUrl, it.lang) }
            }.getOrElse { if (it is CancellationException) throw it else WikipediaSummaries.summary(lang, title) }
        }

        fun defaultLanguage(context: Context): String = runCatching {
            dev.arc.launcher.data.voice.VoiceSettings.get(context).effectiveLocale().language
        }.getOrNull()?.ifBlank { null } ?: Locale.getDefault().language.ifBlank { "en" }
    }
}
