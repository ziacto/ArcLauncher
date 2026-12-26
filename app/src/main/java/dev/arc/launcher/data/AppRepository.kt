package dev.arc.launcher.data

import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.text.Collator

class AppIcon(val bitmap: ImageBitmap, val monochrome: Boolean, val bytes: Int)

class AppRepository(private val context: Context, private val scope: CoroutineScope) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val loadLock = Mutex()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val iconDispatcher = Dispatchers.IO.limitedParallelism(4)

    @Volatile
    private var infos: Map<String, LauncherActivityInfo> = emptyMap()

    private val _apps = MutableStateFlow<List<AppInfo>>(emptyList())
    val apps: StateFlow<List<AppInfo>> = _apps

    private val icons = object : LruCache<String, AppIcon>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: AppIcon) = value.bytes
    }

    init { synchronized(live) { live.add(WeakReference(this)) } }

    companion object {
        private val live = ArrayList<WeakReference<AppRepository>>(1)

        /** Memory pressure (ArcApplication.onTrimMemory): drop every cached icon; they reload on demand. */
        fun trimIcons() = synchronized(live) {
            live.removeAll { ref -> ref.get()?.icons?.evictAll() == null }
        }
    }

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackageAdded(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackageChanged(packageName: String, user: UserHandle) = changed(packageName)
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            changed(*packageNames)
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            changed(*packageNames)
    }

    init {
        launcherApps.registerCallback(callback, Handler(Looper.getMainLooper()))
        refresh()
    }

    fun close() = launcherApps.unregisterCallback(callback)

    fun refresh() {
        scope.launch(Dispatchers.IO) { loadLock.withLock { load() } }
    }

    private fun changed(vararg packages: String) {
        icons.snapshot().keys
            .filter { key -> packages.any { key.startsWith("$it/") } }
            .forEach { icons.remove(it) }
        refresh()
    }

    private fun load() {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        val map = HashMap<String, LauncherActivityInfo>()
        val list = ArrayList<AppInfo>()
        for (user in userManager.userProfiles) {
            val serial = userManager.getSerialNumberForUser(user)
            val work = user != Process.myUserHandle()
            for (info in launcherApps.getActivityList(null, user)) {
                if (info.applicationInfo.packageName == context.packageName) continue
                val key = "${info.componentName.flattenToString()}#$serial"
                map[key] = info
                list += AppInfo(key, info.label.toString().trim(), info.componentName, user, work)
            }
        }
        list.sortWith { a, b -> collator.compare(a.label, b.label) }
        infos = map
        _apps.value = list
    }

    private fun cacheKey(app: AppInfo, mono: Boolean, px: Int) = "${app.key}|$mono|$px"

    fun cachedIcon(app: AppInfo, mono: Boolean, px: Int): AppIcon? = icons.get(cacheKey(app, mono, px))

    suspend fun loadIcon(app: AppInfo, mono: Boolean, px: Int): AppIcon? {
        cachedIcon(app, mono, px)?.let { return it }
        return withContext(iconDispatcher) {
            val info = infos[app.key] ?: return@withContext null
            val density = context.resources.displayMetrics.densityDpi
            val icon = runCatching { render(info.getIcon(density), mono, px) }.getOrNull()
            icon?.also { icons.put(cacheKey(app, mono, px), it) }
        }
    }

    /** Circle-cropped full-colour icon, or the themed monochrome layer (API 33+) when [mono] is on. */
    private fun render(drawable: Drawable, mono: Boolean, px: Int): AppIcon {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Adaptive layers are 108dp with a 72dp visible area, so bleed them by a quarter on each side.
        val bleed = px / 4
        if (mono && Build.VERSION.SDK_INT >= 33 && drawable is AdaptiveIconDrawable) {
            drawable.monochrome?.mutate()?.let { mono ->
                mono.setBounds(-bleed, -bleed, px + bleed, px + bleed)
                mono.setTint(Color.WHITE)
                mono.draw(canvas)
                return AppIcon(bmp.asImageBitmap(), true, bmp.byteCount)
            }
        }
        if (drawable is AdaptiveIconDrawable) {
            canvas.clipPath(Path().apply { addCircle(px / 2f, px / 2f, px / 2f, Path.Direction.CW) })
            for (layer in listOf(drawable.background, drawable.foreground)) {
                layer ?: continue
                layer.setBounds(-bleed, -bleed, px + bleed, px + bleed)
                layer.draw(canvas)
            }
        } else {
            drawable.setBounds(0, 0, px, px)
            drawable.draw(canvas)
        }
        return AppIcon(bmp.asImageBitmap(), false, bmp.byteCount)
    }
}
