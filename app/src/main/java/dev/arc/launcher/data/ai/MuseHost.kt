package dev.arc.launcher.data.ai

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Looper
import android.os.Process
import android.os.UserManager
import androidx.core.content.edit
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.Focus
import dev.arc.launcher.data.agent.AgentController
import dev.arc.launcher.data.agent.AgentState
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.ui.overlay.LayoutOptions
import dev.arc.launcher.ui.overlay.findLayout
import dev.arc.launcher.ui.theme.Accents
import java.text.Collator

/**
 * Owns the process's one [Muse], so hands-free voice works without ARC's UI: after a reboot, with another
 * launcher as default, or over any app. The UI and the voice service share this instance, so there is exactly
 * one conversation. Tools use the UI's live deps while ARC is composed ([attach]) and headless deps otherwise.
 * All calls on the main thread (the Muse's recogniser and TTS are main-thread APIs).
 */
object MuseHost {
    @Volatile private var muse: Muse? = null
    @Volatile private var ui: Attachment? = null

    /** A UI's deps; the token lets a disposed composition detach only its own. */
    class Attachment internal constructor(internal val deps: (AiSettings) -> ToolDeps)

    /** Test seam: how the Muse is built. */
    internal var create: (Context, () -> LauncherTools) -> Muse = { c, f -> Muse(c, f) }

    /** The shared Muse, created on first use. Main thread only. */
    fun get(context: Context): Muse {
        check(Looper.myLooper() == Looper.getMainLooper()) { "MuseHost.get must run on the main thread" }
        muse?.let { return it }
        val app = context.applicationContext
        bindAgentHooks()
        lateinit var m: Muse
        m = create(app) { LauncherTools(deps(app, m.settings)) }
        muse = m
        return m
    }

    /** The Muse if it exists already; never creates one. */
    fun peek(): Muse? = muse

    /** ARC's UI provides richer deps (live ViewModel, Focus gate, launch animation) while it is composed. */
    fun attach(deps: (AiSettings) -> ToolDeps): Attachment = Attachment(deps).also { ui = it }

    fun detach(a: Attachment) { if (ui === a) ui = null }

    internal fun deps(context: Context, settings: AiSettings): ToolDeps = ui?.deps?.invoke(settings) ?: headless(context, settings)

    /** Test seam: drop the Muse (released) and any attachment. */
    internal fun reset() {
        muse?.release()
        muse = null
        ui = null
    }

    /**
     * Voice "stop" / spoken yes-no reach the device-control agent through these seams. The ViewModel sets the
     * same lambdas; setting them here too means they work before ARC's UI has ever run.
     */
    private fun bindAgentHooks() {
        if (VoiceHooks.agentCancel == null) VoiceHooks.agentCancel = { AgentController.cancel() }
        if (VoiceHooks.agentConfirm == null) VoiceHooks.agentConfirm = { AgentController.confirm(it) }
        VoiceHooks.agentAwaitingConfirm = { AgentController.state.value is AgentState.AwaitingConfirm }
    }

    /**
     * Deps with no ViewModel: apps straight from LauncherApps (minus the user's hidden ones), launches without
     * the scale animation, and theme/layout written to the same prefs the ViewModel reads at its next start.
     */
    fun headless(context: Context, settings: AiSettings): ToolDeps {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("arc_prefs", Context.MODE_PRIVATE)
        return ToolDeps(
            context = app,
            apps = { installedApps(app, prefs.getStringSet("hidden", emptySet()).orEmpty()) },
            launch = { a ->
                // No breathing gate without the UI (it needs a tap the user may not be able to make); still tracked.
                Focus.init(app)
                Focus.onLaunch(a.key, a.component.packageName)
                runCatching { app.getSystemService(LauncherApps::class.java).startMainActivity(a.component, a.user, null, null) }
            },
            setTheme = { name ->
                val i = Accents.indexOfFirst { it.name.equals(name.trim(), ignoreCase = true) }
                if (i >= 0) prefs.edit { putInt("accent", i) }
                i >= 0
            },
            setLayout = { name ->
                val opt = findLayout(name)
                opt?.let { prefs.edit { putInt("layout", it.id) } }
                opt != null
            },
            themeNames = { Accents.map { it.name.lowercase() } },
            layoutNames = { LayoutOptions.map { it.name.lowercase() } },
            settings = settings,
        )
    }

    /** Same enumeration as AppRepository, synchronously (only called when a tool needs it). */
    private fun installedApps(context: Context, hidden: Set<String>): List<AppInfo> {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val users = context.getSystemService(UserManager::class.java)
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        val list = ArrayList<AppInfo>()
        for (user in users.userProfiles) {
            val serial = users.getSerialNumberForUser(user)
            for (info in runCatching { launcherApps.getActivityList(null, user) }.getOrDefault(emptyList())) {
                if (info.applicationInfo.packageName == context.packageName) continue
                val key = "${info.componentName.flattenToString()}#$serial"
                if (key in hidden) continue
                list += AppInfo(key, info.label.toString().trim(), info.componentName, user, user != Process.myUserHandle())
            }
        }
        return list.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }
}
