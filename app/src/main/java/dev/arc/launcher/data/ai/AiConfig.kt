package dev.arc.launcher.data.ai

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Which AI the user brings. ARC ships no key and no default provider: everything is opt-in. */
enum class ProviderKind(
    val label: String,
    val needsKey: Boolean,
    val needsBaseUrl: Boolean,
    val defaultModel: String,
    val defaultBaseUrl: String,
    /** Suggested models shown as chips; the model field stays free-form. */
    val suggestions: List<String> = emptyList(),
    /** Extra base URLs tried in order when the default answers 404 (for gateways with undocumented paths). */
    val fallbackBaseUrls: List<String> = emptyList(),
) {
    NONE("Off", false, false, "", ""),
    CLAUDE(
        "Claude (Anthropic)", true, false, "claude-haiku-5-5", "https://api.anthropic.com",
        listOf("claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"),
    ),
    OPENAI("ChatGPT (OpenAI)", true, false, "gpt-4o-mini", "https://api.openai.com"),
    GEMINI("Gemini (Google)", true, false, "gemini-2.0-flash", "https://generativelanguage.googleapis.com"),
    OPENAI_COMPATIBLE("OpenAI-compatible (OpenRouter, Groq, …)", true, true, "", ""),
    OLLAMA_LAN("Ollama / LM Studio on your PC", false, true, "llama3.1", "http://192.168.1.10:11434"),

    // OpenCode's gateway (opencode.ai/docs/zen): OpenAI Chat Completions at /inference/openai/v1, Bearer key
    // from opencode.ai/console. Models listed at https://opencode.ai/inference/v1/models.
    OPENCODE_ZEN(
        "OpenCode Zen", true, false, "deepseek-v4.1-flash", "https://opencode.ai/inference/openai/v1",
        listOf("deepseek-v4.1-flash", "deepseek-v4-pro", "kimi-k2.6", "claude-haiku-5-5", "gpt-5.5"),
    ),

    // OpenCode Go subscription: same gateway under /inference/go (verified: /inference/go/openai/v1 answers,
    // with tool calling). Go requires an `x-opencode-session` header per conversation (see OpenAiClient).
    // Go is meant for the key owner's own use: ARC never ships a key; the user enters their own.
    OPENCODE_GO(
        "OpenCode Go (subscription)", true, false, "deepseek-v4.1-flash", "https://opencode.ai/inference/go/openai/v1",
        listOf("deepseek-v4.1-flash", "deepseek-v4.1-flash-fast", "kimi-k3", "glm-5.3", "qwen3.8-max"),
        fallbackBaseUrls = listOf("https://opencode.ai/inference/go/v1", "https://opencode.ai/inference/openai/v1"),
    ),
}

/** Each AI-powered surface is switched on separately. */
enum class AiFeature(val title: String, val subtitle: String) {
    MUSE("$MUSE_NAME assistant", "Hold the dial core (or the orb) to talk to $MUSE_NAME"),
    COMMAND_BAR("Command bar", "Type commands like \"set alarm 6:30\" in search"),
    DIGEST("Signals digest", "Summarise notifications into what matters"),
    BRIEFING("Daily briefing", "A short morning card"),
    THEME_GEN("Theme generator", "Describe a vibe, get a theme"),
}

data class AiConfig(
    val provider: ProviderKind = ProviderKind.NONE,
    val model: String = "",
    val baseUrl: String = "",
    val features: Set<AiFeature> = setOf(AiFeature.MUSE, AiFeature.COMMAND_BAR),
    /** Never include notification titles/text in anything sent to the provider. */
    val neverSendNotifications: Boolean = true,
    /** Speak answers aloud (otherwise the Muse only shows text). */
    val speak: Boolean = true,
) {
    /**
     * Whether the chosen model can read images (the agent's screenshot fallback). A best guess from the
     * provider and model name; unknown models are treated as text-only.
     */
    val supportsVision: Boolean
        get() {
            val m = effectiveModel.lowercase()
            return when (provider) {
                ProviderKind.CLAUDE, ProviderKind.GEMINI -> true
                ProviderKind.OPENAI -> listOf("gpt-4o", "gpt-4.1", "gpt-5", "o3", "o4").any { m.startsWith(it) }
                ProviderKind.NONE -> false
                else -> listOf("claude", "gpt-4o", "gpt-4.1", "gpt-5", "gemini", "vision", "-vl", "llava", "qwen2.5-vl", "omni")
                    .any { m.contains(it) }
            }
        }

    val effectiveModel get() = model.ifBlank { provider.defaultModel }
    val effectiveBaseUrl get() = baseUrl.ifBlank { provider.defaultBaseUrl }.trimEnd('/')
    fun enabled(f: AiFeature) = provider != ProviderKind.NONE && f in features
}

/** Non-secret AI settings plus the Muse's local memory. API keys live in [SecureStore]. */
class AiSettings(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(read())
    val config: StateFlow<AiConfig> = _config

    private val _memory = MutableStateFlow(sp.getString("memory", "").orEmpty().split('\n').filter { it.isNotBlank() })
    /** Facts the user asked the Muse to remember. Stored only on this phone (arc_ai.xml is excluded from cloud backup and device transfer); sent as context with requests. */
    val memory: StateFlow<List<String>> = _memory

    private fun read() = AiConfig(
        provider = runCatching { ProviderKind.valueOf(sp.getString("provider", "NONE")!!) }.getOrDefault(ProviderKind.NONE),
        model = sp.getString("model", "").orEmpty(),
        baseUrl = sp.getString("base_url", "").orEmpty(),
        features = sp.getStringSet("features", null)
            ?.mapNotNull { runCatching { AiFeature.valueOf(it) }.getOrNull() }?.toSet()
            ?: AiConfig().features,
        neverSendNotifications = sp.getBoolean("never_notif", true),
        speak = sp.getBoolean("speak", true),
    )

    fun update(transform: (AiConfig) -> AiConfig) {
        val c = transform(_config.value)
        _config.value = c
        sp.edit {
            putString("provider", c.provider.name)
            putString("model", c.model)
            putString("base_url", c.baseUrl)
            putStringSet("features", c.features.map { it.name }.toSet())
            putBoolean("never_notif", c.neverSendNotifications)
            putBoolean("speak", c.speak)
        }
    }

    fun remember(fact: String) {
        val f = fact.trim().take(160)
        if (f.isEmpty() || f in _memory.value) return
        saveMemory((_memory.value + f).takeLast(MAX_MEMORY))
    }

    fun forget(fact: String) = saveMemory(_memory.value - fact)

    fun wipeMemory() = saveMemory(emptyList())

    private fun saveMemory(list: List<String>) {
        _memory.value = list
        sp.edit { putString("memory", list.joinToString("\n")) }
    }

    companion object {
        const val FILE = "arc_ai"
        const val MAX_MEMORY = 20

        @Volatile private var instance: AiSettings? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            // Every AI caller reads its settings here first, so this installs the usage meter (and the free-mode
            // and budget gate) before any client is created.
            UsageMeter.get(context)
            instance ?: AiSettings(context).also { instance = it }
        }
    }
}
