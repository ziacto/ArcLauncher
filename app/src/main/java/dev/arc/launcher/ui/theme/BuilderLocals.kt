package dev.arc.launcher.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf

/** Opens the theme builder; null = new theme, otherwise the custom theme id to edit. Provided by ArcApp. */
val LocalOpenThemeBuilder = staticCompositionLocalOf<(Int?) -> Unit> { {} }

/** Opens Settings → Gestures. Provided by ArcApp. */
val LocalOpenGestures = staticCompositionLocalOf<() -> Unit> { {} }
