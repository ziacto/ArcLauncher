package dev.arc.launcher.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import dev.arc.launcher.data.ai.Muse

/** Opens the AI & MUSE settings (provider, key, features). */
val LocalOpenAi = staticCompositionLocalOf<() -> Unit> { {} }

/** Opens the Muse panel and sends [String] as the user's question, e.g. from search's "Ask Muse" row. */
val LocalAskMuse = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Opens the Muse panel without a question. */
val LocalOpenMuse = staticCompositionLocalOf<() -> Unit> { {} }

/** The Muse, or null while no AI is configured or the Muse feature is off: layouts then show no orb/face. */
val LocalMuse = staticCompositionLocalOf<Muse?> { null }
