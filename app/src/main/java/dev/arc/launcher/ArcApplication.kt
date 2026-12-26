package dev.arc.launcher

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import dev.arc.launcher.data.AppRepository
import dev.arc.launcher.data.ai.Predictor
import dev.arc.launcher.ui.FlagArt
import dev.arc.launcher.ui.FlagCatalog

/**
 * Process start-up work that can overlap: every SharedPreferences file ARC reads on its first screen is asked for
 * here, which makes the framework parse them on parallel background threads instead of one after another on the
 * main thread the moment the ViewModel touches them. Memory pressure drops the icon and flag caches.
 */
class ArcApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        for (name in PREF_FILES) getSharedPreferences(name, Context.MODE_PRIVATE)
        // The flag palette is parsed off the main thread; the first theme that needs it waits only if it got there first.
        FlagCatalog.init(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            AppRepository.trimIcons()
            dev.arc.launcher.data.contacts.ContactPhotos.trim()
            FlagArt.trim()
        }
    }

    private companion object {
        /** Every preferences file read during start-up (see the getSharedPreferences calls across data/ and ui/). */
        val PREF_FILES = listOf(
            "arc_prefs", "battery_est", "arc_wellbeing", "arc_focus", "arc_boot", "arc_gestures", "arc_custom_themes",
            Predictor.FILE, "arc_ai", "arc_voice", "arc_agent", "arc_occasions", "arc_ai_nudge", "arc_usage", "arc_learn",
        )
    }
}
