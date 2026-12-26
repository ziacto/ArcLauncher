package dev.arc.launcher

import dev.arc.launcher.data.agent.AgentState
import dev.arc.launcher.data.agent.AgentController
import dev.arc.launcher.data.voice.VoiceHooks
import android.app.Application
import android.graphics.Rect
import android.view.View
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.arc.launcher.data.Actions
import dev.arc.launcher.data.AppInfo
import dev.arc.launcher.data.AppRepository
import kotlinx.coroutines.launch
import dev.arc.launcher.data.ai.Predictor
import dev.arc.launcher.data.BatteryEstimator
import dev.arc.launcher.data.agent.LauncherCommands
import dev.arc.launcher.data.agent.VmLauncherSink
import dev.arc.launcher.data.CustomThemes
import dev.arc.launcher.data.Gestures
import dev.arc.launcher.data.Focus
import dev.arc.launcher.ui.fx.BootTrigger
import dev.arc.launcher.data.Wellbeing
import dev.arc.launcher.data.NotificationHub
import dev.arc.launcher.data.Prefs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

sealed interface ArcMode {
    data object Favorites : ArcMode
    data object All : ArcMode
    data object Recent : ArcMode
    data class Letter(val c: Char) : ArcMode
    /** The phone wedge: contacts on the arc (starred, then A–Z), read on this phone only. */
    data object Contacts : ArcMode
}

enum class Overlay { None, Search, Settings, Exit, Notifications, Style, Widgets, Muse, Ai }

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    val repo = AppRepository(app, viewModelScope)
    /** Contacts for the arc's Contacts mode: on-device only, never handed to the Muse or the agent. */
    val contacts = dev.arc.launcher.data.contacts.ContactsRepository(app, viewModelScope)
    private val launcherSink = VmLauncherSink(this)

    init {
        BatteryEstimator.start(app)
        // Before any layout composes: Retro/Dot Matrix read habits/to-dos/focus state on first frame.
        Wellbeing.focusInit(app)
        Focus.init(app)
        BootTrigger.start(app)
        Gestures.init(app)
        CustomThemes.init(app)
        // Country flag themes: palettes are needed by the first themeFor(); rasters decode lazily.
        dev.arc.launcher.ui.FlagArt.init(app)
        // Voice "stop" / spoken yes-no reach the device-control agent through these seams.
        VoiceHooks.agentCancel = { AgentController.cancel() }
        VoiceHooks.agentConfirm = { AgentController.confirm(it) }
        VoiceHooks.agentAwaitingConfirm = { AgentController.state.value is AgentState.AwaitingConfirm }
        // Launcher-control tools (Muse + agent) act on this ViewModel, whichever layout is showing.
        LauncherCommands.sink = launcherSink
        // Learn hub: small low-priority background refresh of Today (+ "For you") a few seconds after start.
        dev.arc.launcher.data.learn.LearnPrefetch.start(app)
    }

    private fun <T> hot(flow: Flow<T>, initial: T) =
        flow.stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    val visibleApps: StateFlow<List<AppInfo>> =
        hot(combine(repo.apps, prefs.hidden) { apps, hidden -> apps.filterNot { it.key in hidden } }, emptyList())

    val hiddenApps: StateFlow<List<AppInfo>> =
        hot(combine(repo.apps, prefs.hidden) { apps, hidden -> apps.filter { it.key in hidden } }, emptyList())

    val favoriteApps: StateFlow<List<AppInfo>> = hot(
        combine(visibleApps, prefs.favorites) { apps, favs ->
            val byKey = apps.associateBy { it.key }
            favs.mapNotNull { byKey[it] }
        },
        emptyList(),
    )

    private val predictor = Predictor(app)

    /** On-device prediction for right now (time of day, weekday, charging, headphones); refreshed on each return home. */
    private val _predicted = MutableStateFlow<List<String>>(emptyList())

    private fun refreshPrediction() {
        viewModelScope.launch { _predicted.value = predictor.predict(24) }
    }

    // Declared after predictor/_predicted on purpose: property initialisers run in order.
    init {
        refreshPrediction()
    }

    private val _mode = MutableStateFlow<ArcMode>(ArcMode.Favorites)
    val mode: StateFlow<ArcMode> = _mode

    val arcApps: StateFlow<List<AppInfo>> = hot(
        combine(visibleApps, favoriteApps, _mode, prefs.usage, _predicted) { all, favs, mode, usage, predicted ->
            when (mode) {
                // No pins yet: what the predictor expects right now, then most used; the stable sort
                // keeps ties alphabetical.
                ArcMode.Favorites -> favs.ifEmpty {
                    val rank = predicted.withIndex().associate { (i, k) -> k to i }
                    all.sortedWith(
                        compareBy<AppInfo> { rank[it.key] ?: Int.MAX_VALUE }
                            .thenByDescending { usage[it.key]?.count ?: 0 }
                    )
                }
                ArcMode.All -> all
                ArcMode.Recent -> all.filter { it.key in usage }.sortedByDescending { usage[it.key]?.last ?: 0L }.take(12)
                is ArcMode.Letter -> all.filter { it.letter == mode.c }
                // Contacts mode draws [contacts] instead; no apps (and so no contact data reaches homeScreenApps()).
                ArcMode.Contacts -> emptyList()
            }
        },
        emptyList(),
    )

    val letters: StateFlow<Set<Char>> =
        hot(visibleApps.map { apps -> apps.mapTo(HashSet()) { it.letter } }, emptySet())

    val overlay = MutableStateFlow(Overlay.None)
    val actionTarget = MutableStateFlow<AppInfo?>(null)

    /** Bumped when the user comes back home from an app, to replay the arc's entry animation. */
    private val _homeEnter = MutableStateFlow(0)
    val homeEnter: StateFlow<Int> = _homeEnter

    private var leftForApp = false

    /** Bumped when the boot intro should play (after install, after each unlock). */
    private val _bootTick = MutableStateFlow(0)
    val bootTick: StateFlow<Int> = _bootTick

    fun setMode(mode: ArcMode) {
        _mode.value = mode
        if (mode == ArcMode.Contacts) contacts.refreshAccess()
    }

    /** A distracting app waiting behind the Focus breathing gate. */
    data class PendingLaunch(val view: View, val app: AppInfo, val bounds: Rect?)

    private val _focusGate = MutableStateFlow<PendingLaunch?>(null)
    val focusGate: StateFlow<PendingLaunch?> = _focusGate

    /** Every launch (arc, search, widgets, the Muse's open_app) goes through here, so Focus applies to all. */
    fun launch(view: View, app: AppInfo, bounds: Rect?) {
        if (Focus.shouldGate(app.key)) {
            _focusGate.value = PendingLaunch(view, app, bounds)
            return
        }
        launchNow(view, app, bounds)
    }

    fun focusGateOpen() {
        val p = _focusGate.value ?: return
        _focusGate.value = null
        launchNow(p.view, p.app, p.bounds)
    }

    fun focusGateCancel() {
        _focusGate.value = null
    }

    private fun launchNow(view: View, app: AppInfo, bounds: Rect?) {
        Focus.onLaunch(app.key, app.component.packageName)
        leftForApp = true
        Actions.launch(view, app, bounds)
        prefs.recordLaunch(app.key)
        // Device state lookups and the prefs write stay off the main thread during the launch animation.
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) { predictor.record(app.key) }
    }

    /** Re-checked on every resume, so it is fresh after the user returns from the system home picker. */
    private val _isDefaultHome = MutableStateFlow(Actions.isDefaultHome(app))
    val isDefaultHome: StateFlow<Boolean> = _isDefaultHome

    fun onResumed() {
        _isDefaultHome.value = Actions.isDefaultHome(getApplication())
        // Contacts may have been allowed or revoked in Settings while away.
        contacts.refreshAccess()
        NotificationHub.ensureBound(getApplication())
        Focus.onHomeResume(getApplication())
        if (BootTrigger.consume(getApplication(), prefs.bootSequence.value, prefs.ambient.value)) _bootTick.value++
        if (!leftForApp) return
        leftForApp = false
        refreshPrediction()
        reset()
        _homeEnter.value++
    }

    /** Home button pressed while already home. */
    fun reset() {
        overlay.value = Overlay.None
        actionTarget.value = null
        _mode.value = ArcMode.Favorites
    }

    override fun onCleared() {
        if (LauncherCommands.sink === launcherSink) LauncherCommands.sink = null
        repo.close()
        contacts.close()
    }
}
