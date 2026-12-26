package dev.arc.launcher.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import dev.arc.launcher.MainViewModel
import org.robolectric.Shadows
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.Accents
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalIconLoader

/** Fresh prefs with ambient motion off, so the shared frame clock never keeps the test from idling. */
fun freshViewModel(onboarded: Boolean = true, layout: Int = 0, accent: Int = 0): MainViewModel {
    val app = ApplicationProvider.getApplicationContext<Application>()
    // On a device the app's own signature permission is auto-granted; Robolectric needs it spelled out
    // for ContextCompat.registerReceiver(..., RECEIVER_NOT_EXPORTED) below API 33.
    Shadows.shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
    app.getSharedPreferences("arc_prefs", Context.MODE_PRIVATE).edit(commit = true) {
        clear()
        putBoolean("ambient", false)
        putBoolean("onboarded", onboarded)
        putInt("layout", layout)
        putInt("accent", accent)
    }
    return MainViewModel(app)
}

/** Provides the locals ArcApp normally supplies, for testing stateless pieces in isolation. */
@Composable
fun ArcTestTheme(vm: MainViewModel, accent: Int = 0, content: @Composable () -> Unit) {
    val theme = Accents[accent]
    val colors = ArcColors(theme.accent, theme.element, theme.bg, secondary = theme.secondary, occasion = theme.occasion)
    CompositionLocalProvider(LocalArc provides colors, LocalIconLoader provides vm.repo) {
        Box(Modifier.fillMaxSize().background(colors.bg)) { content() }
    }
}
