package dev.arc.launcher.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.ai.AiConfig
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.MUSE_NAME
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import dev.arc.launcher.ui.learn.LearnNav
import dev.arc.launcher.ui.muse.beginOpenCodeConnect
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalOpenAi
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Space

/**
 * "Bring your own AI" in one place: whether an AI is connected, and the one consistent line every AI-only action
 * shows when it isn't ("AI summary uses AI. Connect your own AI key to turn it on." + CONNECT), instead of failing
 * silently.
 */
object AiConnect {
    const val SUMMARY = "AI summary"
    const val CAMERA = "A detailed photo answer"
    const val ANSWERS = "That request"

    /** Same rule as the Muse: a provider is chosen and, when it needs one, its key is saved. */
    fun isConnected(config: AiConfig, hasKey: (ProviderKind) -> Boolean): Boolean =
        config.provider != ProviderKind.NONE &&
            (!config.provider.needsKey || config.provider == ProviderKind.OPENAI_COMPATIBLE || hasKey(config.provider))

    fun isConnected(context: Context): Boolean =
        isConnected(AiSettings.get(context).config.value, SecureStore(context)::has)

    fun message(feature: String) = "$feature uses AI. Connect your own AI key to turn it on."

    /** The "no AI set up" errors raised by the clients, the agent and the Muse (see AiError.NotConfigured). */
    fun isNoAiError(text: String?) = text != null && text.startsWith("No AI is set up")
}

/** Opens AI & ANDY settings from anywhere in the launcher (closing the Learn hub, which sits above it). */
@Composable
fun rememberConnectAi(): () -> Unit {
    val openAi = LocalOpenAi.current
    return remember(openAi) { { LearnNav.close(); openAi() } }
}

/** Opens AI & ANDY settings and starts the one-tap "Connect OpenCode" flow (browser → copy key → back). */
@Composable
fun rememberConnectOpenCode(): () -> Unit {
    val openAi = LocalOpenAi.current
    val ctx = LocalContext.current
    return remember(openAi, ctx) { { LearnNav.close(); openAi(); beginOpenCodeConnect(ctx) } }
}

/** The one-line "needs AI" message with a CONNECT button. Announced politely by TalkBack when it appears. */
@Composable
fun AiNeededNotice(feature: String, onConnect: () -> Unit, modifier: Modifier = Modifier, large: Boolean = false) {
    val c = LocalArc.current
    val text = "✦ " + AiConnect.message(feature)
    Row(
        modifier.fillMaxWidth().padding(top = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        BasicText(
            text,
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            style = TextStyle(fontFamily = Sans, color = c.text, fontSize = if (large) 18.sp else 14.sp, lineHeight = if (large) 24.sp else 19.sp),
        )
        HudChip(
            "CONNECT",
            Modifier.semantics { contentDescription = "Connect your AI" },
            onClick = onConnect,
        )
    }
}

/** "Connect OpenCode (recommended, one tap)" / "Use another provider" / optional "Skip — use without AI": full-width chips. */
@Composable
fun ConnectAiButtons(onOpenCode: () -> Unit, onOther: () -> Unit, modifier: Modifier = Modifier, onSkip: (() -> Unit)? = null) {
    val c = LocalArc.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        HudChip(
            "✦ CONNECT OPENCODE (RECOMMENDED)",
            Modifier.fillMaxWidth()
                .semantics { contentDescription = "Connect OpenCode, recommended, one tap" },
            selected = true,
            onClick = onOpenCode,
        )
        HudChip(
            "USE ANOTHER PROVIDER",
            Modifier.fillMaxWidth()
                .semantics { contentDescription = "Use another provider: OpenAI, Anthropic, Gemini, OpenRouter or a model on your computer" },
            onClick = onOther,
        )
        if (onSkip != null) HudChip(
            "SKIP — USE WITHOUT AI",
            Modifier.fillMaxWidth().semantics { contentDescription = "Skip, use $MUSE_NAME without AI" },
            color = c.textDim,
            onClick = onSkip,
        )
    }
}
