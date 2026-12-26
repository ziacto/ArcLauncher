package dev.arc.launcher.data.learn

import android.content.Context
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * "AI summary" for a Wikipedia card: Andy explains the article in 3–4 short sentences, in the user's language, using
 * ONLY the article text it is given (the CC BY-SA extract, HTML stripped, capped at [MAX_INPUT_CHARS]).
 *
 * Uses whatever AI the user configured in AI & Andy settings (read-only use of data/ai). Summaries are cached per
 * article + language in the hub's capped [LearnCache], so a repeat view costs nothing. When no AI is configured,
 * [isAvailable] is false and the hub hides the button (the plain extract is shown as before).
 */
class LearnSummarizer(
    private val cache: LearnCache,
    private val available: () -> Boolean,
    /** (system prompt, user text) → model reply. Throws on failure. */
    private val ask: suspend (String, String) -> String,
) {
    fun isAvailable(): Boolean = runCatching(available).getOrDefault(false)

    /** A summary already made for this article in [lang], without any network. */
    fun cached(card: WikiCard, lang: String): String? = cache.getText(key(card, lang))?.text

    /** Summarises [card] (cache first). Throws if the AI call fails or returns nothing. */
    suspend fun summarize(card: WikiCard, lang: String): String {
        cached(card, lang)?.let { return it }
        val source = sourceText(card)
        require(source.isNotBlank()) { "This article has no text to summarise" }
        val reply = withContext(Dispatchers.IO) { ask(systemPrompt(lang), source) }.trim()
        if (reply.isBlank()) throw IllegalStateException("The AI returned an empty summary")
        cache.putText(key(card, lang), reply)
        return reply
    }

    /** A headline summary already made, without network. */
    fun cachedHeadline(title: String, snippet: String, lang: String): String? = cache.getText(headlineKey(title, snippet, lang))?.text

    /**
     * "AI summary" of a news headline: ONLY the headline, publisher and RSS snippet are given (no article text is ever
     * fetched), and the model is told not to add details. The UI labels it "Summarised by AI from the headline".
     */
    suspend fun summarizeHeadline(title: String, source: String, snippet: String, lang: String): String {
        cachedHeadline(title, snippet, lang)?.let { return it }
        val text = headlineSource(title, source, snippet)
        require(text.isNotBlank()) { "Nothing to summarise" }
        val reply = withContext(Dispatchers.IO) { ask(headlinePrompt(lang), text) }.trim()
        if (reply.isBlank()) throw IllegalStateException("The AI returned an empty summary")
        cache.putText(headlineKey(title, snippet, lang), reply)
        return reply
    }

    companion object {
        const val MAX_INPUT_CHARS = 6_000

        fun headlineKey(title: String, snippet: String, lang: String) = "ai_news_${lang}_" + LearnCache.sha1("$title|$snippet")

        fun headlinePrompt(lang: String): String {
            val language = Locale(lang).getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }
            return "You only have a news headline, its publisher and a short feed snippet — not the article. " +
                "In 1–2 short sentences, say plainly what the headline reports. Do not add any facts, numbers, names, causes " +
                "or outcomes that are not in the given text; do not guess. If it is unclear, say the headline alone doesn't say. " +
                "Write in $language. Plain text only."
        }

        fun headlineSource(title: String, source: String, snippet: String): String {
            val t = LearnParse.stripHtml(title)
            if (t.isBlank()) return ""
            val sn = LearnParse.stripHtml(snippet).takeIf { it.isNotBlank() && it != t && it != "$t $source".trim() }
            return buildString {
                append("Headline: ").append(t)
                if (source.isNotBlank()) append("\nPublisher: ").append(source)
                if (sn != null) append("\nFeed snippet: ").append(sn.take(500))
            }
        }

        fun key(card: WikiCard, lang: String) = "ai_${lang}_" + LearnCache.sha1((card.pageUrl ?: card.title) + "|" + card.extract.length)

        fun systemPrompt(lang: String): String {
            val language = Locale(lang).getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }
            return "Summarise this Wikipedia text for a curious reader in 3–4 short sentences, in simple language. " +
                "Only use the given text; do not add facts from elsewhere. If the text is unclear or too short, say so briefly. " +
                "Write in $language. Plain text only: no headings, lists or markdown."
        }

        /** What the model sees: the title and the HTML-stripped article text, capped. */
        fun sourceText(card: WikiCard): String {
            val body = LearnParse.stripHtml(card.extract.ifBlank { card.description })
            if (body.isBlank()) return ""
            return ("Title: ${card.title}\n\nText:\n$body").take(MAX_INPUT_CHARS)
        }

        /** The production summarizer, backed by the user's configured AI provider. */
        fun create(context: Context, cache: LearnCache): LearnSummarizer {
            val app = context.applicationContext
            val settings = AiSettings.get(app)
            val secrets by lazy { SecureStore(app) }
            return LearnSummarizer(
                cache,
                available = {
                    val cfg = settings.config.value
                    cfg.provider != ProviderKind.NONE &&
                        (!cfg.provider.needsKey || cfg.provider == ProviderKind.OPENAI_COMPATIBLE || secrets.has(cfg.provider))
                },
                ask = { system, text ->
                    val cfg = settings.config.value
                    LlmClient.create(cfg, secrets.get(cfg.provider)).chat(system, listOf(ChatMsg.User(text))).text
                },
            )
        }
    }
}
