package dev.arc.launcher.ui.widgets

import dev.arc.launcher.ui.theme.Sans
import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.UserManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.theme.LocalArc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The launcher's single AppWidgetHost, shared by the activity lifecycle and the widgets panel. */
object ArcWidgetHost {
    const val HOST_ID = 1024
    const val REQUEST_CONFIGURE = 4242

    @Volatile
    private var host: AppWidgetHost? = null
    private var onConfigured: ((Boolean) -> Unit)? = null

    fun get(ctx: Context): AppWidgetHost =
        host ?: synchronized(this) { host ?: AppWidgetHost(ctx.applicationContext, HOST_ID).also { host = it } }

    fun manager(ctx: Context): AppWidgetManager = AppWidgetManager.getInstance(ctx)

    fun startListening(ctx: Context) {
        runCatching { get(ctx).startListening() }
    }

    fun stopListening(ctx: Context) {
        runCatching { get(ctx).stopListening() }
    }

    fun delete(ctx: Context, id: Int) {
        runCatching { get(ctx).deleteAppWidgetId(id) }
    }

    /**
     * Launches the provider's configure screen. Goes through the host (not a plain intent) because many
     * configure activities aren't exported; the result comes back via MainActivity.onActivityResult.
     */
    fun configure(activity: Activity, id: Int, done: (Boolean) -> Unit) {
        onConfigured = done
        runCatching { get(activity).startAppWidgetConfigureActivityForResult(activity, id, 0, REQUEST_CONFIGURE, null) }
            .onFailure { onConfigureResult(true) } // No usable configure screen: keep the widget with its defaults.
    }

    fun onConfigureResult(ok: Boolean) {
        onConfigured?.invoke(ok)
        onConfigured = null
    }
}

/**
 * Add-widget flow: allocate an id, bind (asking the user if needed), configure if the provider wants it.
 * Returns a function that starts the flow for a provider; [onAdded] receives the bound widget id.
 */
@Composable
fun rememberAddAppWidget(onAdded: (Int) -> Unit): (AppWidgetProviderInfo) -> Unit {
    val ctx = LocalContext.current
    val activity = LocalActivity.current
    val pending = remember { intArrayOf(-1) }

    fun finish(id: Int) {
        val info = ArcWidgetHost.manager(ctx).getAppWidgetInfo(id)
        if (info?.configure != null && activity != null) {
            ArcWidgetHost.configure(activity, id) { ok ->
                if (ok) onAdded(id) else ArcWidgetHost.delete(ctx, id)
            }
        } else {
            onAdded(id)
        }
    }

    val bindLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = pending[0]
        pending[0] = -1
        if (id < 0) return@rememberLauncherForActivityResult
        if (result.resultCode == Activity.RESULT_OK) finish(id) else ArcWidgetHost.delete(ctx, id)
    }

    return remember(bindLauncher) {
        { info: AppWidgetProviderInfo ->
            val id = ArcWidgetHost.get(ctx).allocateAppWidgetId()
            val bound = runCatching {
                ArcWidgetHost.manager(ctx).bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)
            }.getOrDefault(false)
            if (bound) {
                finish(id)
            } else {
                pending[0] = id
                bindLauncher.launch(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
                )
            }
        }
    }
}

/** A hosted Android widget at its natural height (clamped so one widget can't take over the panel). */
@Composable
fun HostedAppWidget(id: Int, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    // The provider lookup is a binder call: off the main thread, with a blank slot while it resolves.
    val lookup by produceState<Result<AppWidgetProviderInfo?>?>(null, id) {
        value = withContext(Dispatchers.IO) { runCatching { ArcWidgetHost.manager(ctx).getAppWidgetInfo(id) } }
    }
    val info = lookup?.getOrNull()
    if (info == null) {
        if (lookup != null) HudText("WIDGET UNAVAILABLE // REMOVE IT FROM ⋮", modifier.padding(vertical = 18.dp), color = c.textDim)
        else Spacer(modifier.fillMaxWidth().height(80.dp))
        return
    }
    val density = LocalDensity.current
    val heightDp = with(density) { info.minHeight.toDp() }.coerceIn(80.dp, 320.dp)
    AndroidView(
        factory = { context -> ArcWidgetHost.get(context).createView(context, id, info) },
        modifier = modifier.fillMaxWidth().height(heightDp),
    )
}

private class ProviderRow(val info: AppWidgetProviderInfo, val label: String, val appLabel: String)

/** Lists every installed Android widget, grouped by app, for the add-widget picker. */
fun LazyListScope.appWidgetPickerItems(providers: List<AppWidgetProviderInfo>, ctx: Context, onPick: (AppWidgetProviderInfo) -> Unit) {
    val rows = providerRows(providers, ctx)
    var lastApp: String? = null
    for (row in rows) {
        if (row.appLabel != lastApp) {
            lastApp = row.appLabel
            item(key = "app:${row.appLabel}") { SectionLabel(row.appLabel.uppercase()) }
        }
        item(key = "w:${row.info.provider.flattenToString()}:${row.info.profile.hashCode()}") {
            ProviderItem(row) { onPick(row.info) }
        }
    }
}

// The LazyColumn content lambda re-runs on every list change; the PackageManager label lookups (one binder call per
// provider) happen once per provider list instead.
private val rowCache = java.util.WeakHashMap<List<AppWidgetProviderInfo>, List<ProviderRow>>()

private fun providerRows(providers: List<AppWidgetProviderInfo>, ctx: Context): List<ProviderRow> = synchronized(rowCache) {
    rowCache.getOrPut(providers) {
        val pm = ctx.packageManager
        providers.map { info ->
            val appLabel = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString() }
                .getOrDefault(info.provider.packageName)
            ProviderRow(info, info.loadLabel(pm) ?: appLabel, appLabel)
        }.sortedWith(compareBy({ it.appLabel.lowercase() }, { it.label.lowercase() }))
    }
}

@Composable
private fun ProviderItem(row: ProviderRow, onClick: () -> Unit) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val densityDpi = ctx.resources.displayMetrics.densityDpi
    val preview by produceState<ImageBitmap?>(null, row.info) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val d = row.info.loadPreviewImage(ctx, densityDpi) ?: row.info.loadIcon(ctx, densityDpi)
                val w = d.intrinsicWidth.coerceIn(1, 360)
                val h = d.intrinsicHeight.coerceIn(1, 240)
                d.toBitmap(w, h).asImageBitmap()
            }.getOrNull()
        }
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val img = preview
        if (img != null) Image(img, null, Modifier.size(72.dp)) else Spacer(Modifier.size(72.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(row.label, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp))
            val cells = "${row.info.minWidth}×${row.info.minHeight}px"
            HudText(cells, Modifier.padding(top = 3.dp), color = c.textDim, size = 10.sp)
        }
        HudText("+ ADD", color = c.accent, size = 11.sp)
    }
}

fun installedWidgetProviders(ctx: Context): List<AppWidgetProviderInfo> {
    val manager = ArcWidgetHost.manager(ctx)
    val users = ctx.getSystemService(UserManager::class.java).userProfiles
    return users.flatMap { runCatching { manager.getInstalledProvidersForProfile(it) }.getOrDefault(emptyList()) }
}
