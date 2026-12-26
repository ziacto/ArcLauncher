package dev.arc.launcher.data.zim

import android.content.Context
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.ChatMsg
import dev.arc.launcher.data.ai.LlmClient
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import dev.arc.launcher.data.ai.UsageFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "AI summary" for an offline article, through the user's configured provider (metered as Learn summaries). */
object ZimSummary {
    /** Characters of article text sent to the model. */
    const val MAX_INPUT_CHARS = 6_000
    const val LABEL = "Summarised by AI from the article"

    private const val SYSTEM =
        "Summarise the encyclopedia article you are given in 3–5 short sentences for a general reader. Use only facts " +
            "stated in the text; do not add anything. Plain text only: no headings, lists or markdown."

    fun isAvailable(context: Context): Boolean = AiSettings.get(context).config.value.provider != ProviderKind.NONE

    /** Summarises [articleText] (capped at [MAX_INPUT_CHARS]); throws the provider's friendly AiError on failure. */
    suspend fun summarize(context: Context, articleText: String): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val config = AiSettings.get(app).config.value
        val client = LlmClient.create(config, SecureStore(app).get(config.provider), feature = UsageFeature.LEARN_SUMMARY)
        client.chat(SYSTEM, listOf(ChatMsg.User(articleText.take(MAX_INPUT_CHARS)))).text.trim()
    }
}
