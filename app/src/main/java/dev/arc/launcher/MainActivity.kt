package dev.arc.launcher

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.data.voice.VoiceService
import dev.arc.launcher.ui.ArcApp
import dev.arc.launcher.ui.widgets.ArcWidgetHost

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lockPortraitOnPhones()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent { ArcApp(vm) }
        // Compose paints its own full-screen background; the window's would be one more full-screen fill per frame.
        window.setBackgroundDrawable(null)
    }

    override fun onNewIntent(intent: Intent) {
        // Sampled before super: a HOME press only resets (closes sheets, back to favourites) when the user was
        // already looking at the launcher. A HOME intent that merely brings us to the front — returning from an
        // app, or one delivered late by the system — must not close a sheet the user has just opened.
        val alreadyOnHome = hasWindowFocus() && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME) && alreadyOnHome) vm.reset()
    }

    override fun onStart() {
        super.onStart()
        ArcWidgetHost.startListening(this)
    }

    override fun onStop() {
        super.onStop()
        ArcWidgetHost.stopListening(this)
    }

    @Deprecated("Widget configure activities report back through the classic result API.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ArcWidgetHost.REQUEST_CONFIGURE) ArcWidgetHost.onConfigureResult(resultCode == RESULT_OK)
    }

    override fun onResume() {
        super.onResume()
        vm.onResumed()
        // Hands-free voice: the mic service may only start while ARC is visible (Android 14 FGS rules).
        VoiceHooks.arcVisible.value = true
        runCatching { VoiceService.ensureRunning(this) }
    }

    override fun onPause() {
        super.onPause()
        VoiceHooks.arcVisible.value = false
    }
}

/**
 * Portrait on phones only. The lock is not in the manifest: Play's large-screen guidance and Android 16 (which ignores
 * it on displays ≥ 600 dp anyway) want tablets, foldables and desktop windows free to rotate and resize, and the
 * layouts read their size from constraints. Phones keep the one-handed portrait arc. `configChanges` covers both.
 */
internal fun Activity.lockPortraitOnPhones() {
    requestedOrientation = if (resources.configuration.smallestScreenWidthDp < 600) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}
