package dev.arc.launcher.data.learn

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.Executors

/** What the phone looks like right now, as far as a background refresh cares. */
data class PrefetchEnv(
    val now: Long,
    val today: String,
    val online: Boolean,
    val metered: Boolean,
    val roaming: Boolean,
    val powerSave: Boolean,
    val wifiOnly: Boolean,
)

enum class PrefetchDecision { RUN, SKIP_RECENT, SKIP_OFFLINE, SKIP_METERED, SKIP_BATTERY_SAVER }

/**
 * Keeps the Learn hub's Today page ready so it opens instantly: a small, low-priority refresh of today's feed (the
 * user's language + English fallback, ~320 KB) and the thumbnails Today shows (~30 KB each, capped), run in the
 * app process — no WorkManager, no wake-ups, nothing when the launcher isn't running.
 *
 * When: once [START_DELAY_MS] after the launcher starts, then re-checked every [CHECK_EVERY_MS]; it runs again when
 * the day changes or after [MIN_GAP_MS] (6 h), whichever comes first, but never twice within [DAY_CHANGE_MIN_GAP_MS].
 * Skipped offline, in battery saver, and on metered/roaming networks when "Wi-Fi only for prefetch" is on (off by
 * default). The decision is the pure [decide], unit-tested on its own.
 */
object LearnPrefetch {
    const val START_DELAY_MS = 6_000L
    const val CHECK_EVERY_MS = 30L * 60 * 1000
    const val MIN_GAP_MS = 6L * 60 * 60 * 1000
    const val DAY_CHANGE_MIN_GAP_MS = 60L * 60 * 1000
    /** Per-thumbnail cap while prefetching (the on-demand path allows 1.5 MB). */
    const val THUMB_MAX = 400 * 1024
    private const val TAG = "LearnPrefetch"

    @Volatile private var job: Job? = null

    fun decide(env: PrefetchEnv, lastAt: Long, lastDay: String): PrefetchDecision {
        if (!env.online) return PrefetchDecision.SKIP_OFFLINE
        if (env.powerSave) return PrefetchDecision.SKIP_BATTERY_SAVER
        if (env.wifiOnly && (env.metered || env.roaming)) return PrefetchDecision.SKIP_METERED
        val since = env.now - lastAt
        if (lastAt <= 0L || since < 0) return PrefetchDecision.RUN // never ran, or the clock went back
        val dayChanged = lastDay != env.today
        return when {
            dayChanged && since >= DAY_CHANGE_MIN_GAP_MS -> PrefetchDecision.RUN
            since >= MIN_GAP_MS -> PrefetchDecision.RUN
            else -> PrefetchDecision.SKIP_RECENT
        }
    }

    /** Thumbnail URLs Today shows first, in screen order, for the sources the user has on. */
    fun thumbnailsFor(feed: DailyFeed?, sources: Set<LearnSource>, space: SpacePhoto?): List<String> = buildList {
        if (feed != null) {
            if (LearnSource.FEATURED in sources) feed.featured?.thumbUrl?.let(::add)
            if (LearnSource.PICTURE in sources) feed.picture?.thumbUrl?.let(::add)
        }
        if (LearnSource.SPACE in sources) space?.imageUrl?.let(::add)
        if (feed != null && LearnSource.MOST_READ in sources) feed.mostRead.take(3).mapNotNull { it.thumbUrl }.forEach(::add)
    }.distinct()

    /** First thumbnail of each interest's picks (articles, space images, launches), at most one per interest. */
    fun forYouThumbnails(picks: List<TopicPicks>): List<String> = picks.mapNotNull { p ->
        (p.articles.mapNotNull { it.thumbUrl } + p.images.mapNotNull { it.imageUrl } + p.launches.mapNotNull { it.imageUrl }).firstOrNull()
    }.distinct()

    /** Starts the scheduler once per process. Safe to call from the main thread; never in Robolectric tests. */
    fun start(context: Context) {
        if (job != null || Build.FINGERPRINT == "robolectric") return
        val app = context.applicationContext
        val dispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "learn-prefetch").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }
            .asCoroutineDispatcher()
        job = CoroutineScope(SupervisorJob() + dispatcher).launch {
            delay(START_DELAY_MS)
            while (isActive) {
                runCatching { tick(app) }.onFailure { Log.w(TAG, "prefetch failed: ${it.message}") }
                delay(CHECK_EVERY_MS)
            }
        }
    }

    /** One check: decide, then refresh when due. Returns the decision (for logs). */
    suspend fun tick(context: Context, now: Long = System.currentTimeMillis()): PrefetchDecision {
        val settings = Learn.settings(context)
        val env = env(context, now, settings.prefetchWifiOnly.value)
        val d = decide(env, settings.prefetchLastAt, settings.prefetchLastDay)
        if (d != PrefetchDecision.RUN) return d
        val repo = Learn.get(context)
        run(repo, settings.effectiveLang(), settings.sources.value)
        // "For you": headlines, article summaries and their thumbnails for each followed interest (none by default).
        val interests = Interests.settings(context)
        if (interests.list.value.isNotEmpty()) {
            val country = dev.arc.launcher.data.nearby.Nearby.country(context).ifBlank { "US" }
            val picks = Interests.get(context).forYou(interests.list.value, country, settings.effectiveLang(), interests)
            forYouThumbnails(picks).forEach { url -> if (!repo.hasImage(url)) repo.imageBytes(url, THUMB_MAX) }
        }
        // Markets card (gold/FX): refreshes only when its own cache is stale; skipped when the card is off.
        if (settings.marketsOn.value) dev.arc.launcher.data.markets.Markets.prefetch(context)
        settings.prefetchLastAt = now
        settings.prefetchLastDay = env.today
        return d
    }

    /** The refresh itself: today's feed (cache-aware, so it costs nothing when already fresh) and its thumbnails. */
    suspend fun run(repo: LearnRepository, lang: String, sources: Set<LearnSource>): Int {
        val feed = repo.today(lang).feed
        val space = if (LearnSource.SPACE in sources) repo.spacePhoto() else null
        var fetched = 0
        thumbnailsFor(feed, sources, space).forEach { url ->
            if (!repo.hasImage(url) && repo.imageBytes(url, THUMB_MAX) != null) fetched++
        }
        return fetched
    }

    fun env(context: Context, now: Long, wifiOnly: Boolean): PrefetchEnv {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val metered = runCatching { cm?.isActiveNetworkMetered }.getOrNull() ?: true
        val roaming = caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
        val powerSave = runCatching { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode }.getOrNull() ?: false
        return PrefetchEnv(now, LocalDate.now().toString(), online, metered, roaming, powerSave, wifiOnly)
    }
}
