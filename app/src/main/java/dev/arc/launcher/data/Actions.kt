package dev.arc.launcher.data

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.view.View
import android.widget.Toast

/** Everything that leaves the launcher: launching apps and jumping into system screens. */
object Actions {

    fun launch(view: View, app: AppInfo, bounds: Rect?) {
        val ctx = view.context
        val opts = bounds?.let {
            ActivityOptions.makeScaleUpAnimation(view, it.left, it.top, it.width(), it.height()).toBundle()
        }
        runCatching {
            ctx.getSystemService(LauncherApps::class.java).startMainActivity(app.component, app.user, bounds, opts)
        }.onFailure { toast(ctx, "Unable to launch ${app.label}") }
    }

    fun appInfo(ctx: Context, app: AppInfo) = runCatching {
        ctx.getSystemService(LauncherApps::class.java).startAppDetailsActivity(app.component, app.user, null, null)
    }

    fun uninstall(ctx: Context, app: AppInfo) = start(
        ctx,
        Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.component.packageName, null))
            .putExtra(Intent.EXTRA_USER, app.user),
    )

    @SuppressLint("WrongConstant", "PrivateApi")
    fun expandNotifications(ctx: Context) = runCatching {
        val service = ctx.getSystemService("statusbar")
        Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(service)
    }

    fun openAlarms(ctx: Context) = start(ctx, Intent(AlarmClock.ACTION_SHOW_ALARMS))

    fun openCalendar(ctx: Context) = start(
        ctx,
        Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()),
    )

    fun openDialer(ctx: Context) = start(ctx, Intent(Intent.ACTION_DIAL))

    fun openMessages(ctx: Context) = start(ctx, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING))

    /** Other installed home apps (the phone's stock launcher etc.), excluding ARC and the Settings fallback. */
    fun otherLaunchers(ctx: Context): List<ResolveInfo> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return ctx.packageManager.queryIntentActivities(home, PackageManager.MATCH_ALL)
            .filter { it.activityInfo.packageName != ctx.packageName && it.activityInfo.packageName != "com.android.settings" }
    }

    /** Opens another launcher once, without changing the default. */
    fun openLauncher(ctx: Context, info: ResolveInfo) = start(
        ctx,
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .setClassName(info.activityInfo.packageName, info.activityInfo.name),
    )

    /** System "Default home app" picker, where the user can switch back to the stock launcher. */
    fun openHomePicker(ctx: Context) {
        if (!start(ctx, Intent(Settings.ACTION_HOME_SETTINGS), quiet = true)) {
            start(ctx, Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
    }

    fun webSearch(ctx: Context, query: String) {
        val search = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)
        if (!start(ctx, search, quiet = true)) {
            start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}")))
        }
    }

    fun isDefaultHome(ctx: Context): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return ctx.packageManager.resolveActivity(home, 0)?.activityInfo?.packageName == ctx.packageName
    }

    @Suppress("DEPRECATION")
    fun requestDefaultHome(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = activity.getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                activity.startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 7)
                return
            }
        }
        start(activity, Intent(Settings.ACTION_HOME_SETTINGS))
    }

    private fun start(ctx: Context, intent: Intent, quiet: Boolean = false): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        if (!quiet) toast(ctx, "No app found for that action")
        false
    }

    private fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}
