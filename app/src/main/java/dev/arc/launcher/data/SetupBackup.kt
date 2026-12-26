package dev.arc.launcher.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Process
import android.os.UserManager
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Export/import of the whole ARC setup as JSON. App keys are stored as bare component names:
 * user serials differ between devices, so on import they are re-bound to this phone's main user
 * and apps that aren't installed are dropped. Hosted Android widgets ("aw:") can't move between
 * devices (their ids belong to the system), so only ARC's own widgets travel.
 */
object SetupBackup {
    private const val VERSION = 1
    private val BOOL_KEYS = listOf(
        "show_labels", "haptics", "double_tap_lock", "ambient", "auto_launch", "glass",
        "onboarded", "compact", "match_lock", "match_home_wp", "boot_sequence",
    )

    data class Result(val restoredApps: Int, val skippedApps: Int)

    suspend fun export(ctx: Context, prefs: Prefs, uri: Uri) = withContext(Dispatchers.IO) {
        val sp = prefs.raw
        val json = JSONObject()
            .put("app", "arc-launcher")
            .put("version", VERSION)
            .put("accent", sp.getInt("accent", 0))
            .put("layout", sp.getInt("layout", 0))
            .put("icon_style", sp.getInt("icon_style", 0))
            .put("note", sp.getString("note", "").orEmpty())
            .put("world_zones", sp.getString("world_zones", "").orEmpty())
            .put("favorites", JSONArray(prefs.favorites.value.map(::component)))
            .put("hidden", JSONArray(prefs.hidden.value.map(::component)))
            .put("widgets", JSONArray(prefs.widgets.value.filter { it.startsWith("hud:") }))
            .put("bools", JSONObject().apply { BOOL_KEYS.filter(sp::contains).forEach { put(it, sp.getBoolean(it, false)) } })
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toString(2).toByteArray()) }
    }

    suspend fun import(ctx: Context, prefs: Prefs, uri: Uri): Result = withContext(Dispatchers.IO) {
        val text = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        val json = JSONObject(text)
        require(json.optString("app") == "arc-launcher") { "Not an ARC setup file" }

        val serial = ctx.getSystemService(UserManager::class.java).getSerialNumberForUser(Process.myUserHandle())
        val installed = ctx.getSystemService(LauncherApps::class.java)
            .getActivityList(null, Process.myUserHandle())
            .mapTo(HashSet()) { it.componentName.flattenToString() }
        var restored = 0
        var skipped = 0
        fun rebind(arr: JSONArray?): List<String> = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val comp = arr!!.getString(i)
            if (comp in installed) { restored++; "$comp#$serial" } else { skipped++; null }
        }
        val favorites = rebind(json.optJSONArray("favorites"))
        val hidden = rebind(json.optJSONArray("hidden"))
        val widgets = json.optJSONArray("widgets").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getString(it) } }
        val bools = json.optJSONObject("bools")

        prefs.raw.edit {
            putInt("accent", json.optInt("accent", 0))
            putInt("layout", json.optInt("layout", 0))
            putInt("icon_style", json.optInt("icon_style", 0))
            putString("note", json.optString("note"))
            json.optString("world_zones").takeIf { it.isNotBlank() }?.let { putString("world_zones", it) }
            putString("favorites", favorites.joinToString("\n"))
            putStringSet("hidden", hidden.toSet())
            // Keep this phone's hosted Android widgets; replace ARC's own widget stack.
            val hosted = prefs.widgets.value.filter { it.startsWith("aw:") }
            putString("widgets", (widgets + hosted).joinToString("\n"))
            bools?.keys()?.forEach { k -> if (k in BOOL_KEYS) putBoolean(k, bools.getBoolean(k)) }
        }
        withContext(Dispatchers.Main) { prefs.reload() }
        Result(restored, skipped)
    }

    private fun component(key: String) = key.substringBeforeLast('#').let { ComponentName.unflattenFromString(it)?.flattenToString() ?: it }
}
