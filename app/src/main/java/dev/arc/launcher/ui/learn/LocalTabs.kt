@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.learn

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.BasicText
import dev.arc.launcher.data.emergency.EmergencyLocation
import dev.arc.launcher.data.learn.Attribution
import dev.arc.launcher.data.learn.InterestSettings
import dev.arc.launcher.data.learn.InterestsRepository
import dev.arc.launcher.data.learn.Launch
import dev.arc.launcher.data.learn.LearnRepository
import dev.arc.launcher.data.learn.LearnSettings
import dev.arc.launcher.data.learn.TopicPicks
import dev.arc.launcher.data.nearby.Conditions
import dev.arc.launcher.data.nearby.Geo
import dev.arc.launcher.data.nearby.HeatLevel
import dev.arc.launcher.data.nearby.LocationGate
import dev.arc.launcher.data.nearby.Nearby
import dev.arc.launcher.data.nearby.NearbyRepository
import dev.arc.launcher.data.nearby.NearbyResult
import dev.arc.launcher.data.nearby.NewsItem
import dev.arc.launcher.data.nearby.NewsResult
import dev.arc.launcher.data.nearby.Place
import dev.arc.launcher.data.nearby.PlaceCategory
import dev.arc.launcher.data.nearby.PlaceGroup
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.SectionLabel
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalSkin
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Shapes
import dev.arc.launcher.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// ------------------------------------------------------------------------------------------------ News

@Composable
internal fun NewsTab(repo: NearbyRepository?, settings: LearnSettings, preview: LearnPreview?) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val langPref by settings.lang.collectAsState()
    val lang = remember(langPref) { settings.effectiveLang() }
    // SIM country (telephony) and the saved headlines (file + JSON) are looked up off the main thread.
    val countryLookup by produceState<String?>(preview?.country) {
        if (preview == null) value = withContext(Dispatchers.IO) { Nearby.country(ctx).ifBlank { "US" } }
    }
    val country = countryLookup ?: return
    val cachedNews by produceState<Result<NewsResult?>?>(preview?.let { Result.success(it.news) }, lang, country) {
        if (preview == null) value = withContext(Dispatchers.IO) { runCatching { repo?.cachedNews(country, lang) } }
    }
    var result by remember(lang, country) { mutableStateOf(preview?.news) }
    var city by remember { mutableStateOf<NewsResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    val now = preview?.now ?: System.currentTimeMillis()
    val scope = rememberCoroutineScope()

    if (preview == null && repo != null) cachedNews?.let { cached ->
        LaunchedEffect(lang, country, tick) {
            if (result == null) result = cached.getOrNull()
            loading = result == null
            result = repo.localNews(country, lang, force = tick > 0)
            loading = false
        }
    }

    fun nearMe() {
        if (repo == null || preview != null) return
        scope.launch {
            val fix = EmergencyLocation.fix(ctx) ?: run { toast(ctx, "Couldn't get a location fix"); return@launch }
            val name = withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                runCatching { Geocoder(ctx, Locale(lang)).getFromLocation(fix.latitude, fix.longitude, 1)?.firstOrNull()?.locality }.getOrNull()
            } ?: run { toast(ctx, "Couldn't tell which city you're in"); return@launch }
            city = repo.cityNews(name, country, lang)
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (LocationGate.onPermissionResult(r) == LocationGate.Step.LOCATE) nearMe() else toast(ctx, "Location not allowed: showing country news")
    }

    val r = result
    val cr = city
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xl)) {
        item("head", "head") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HudText(
                    (r?.edition?.label ?: "Top stories") + "  ·  " + flagOf(country),
                    Modifier.weight(1f), color = c.textDim, size = 11.sp,
                )
                HudText("↻ REFRESH", Modifier.clickable(role = Role.Button) { tick++ }.padding(Space.s), color = c.accent, size = 11.sp)
            }
        }
        when {
            r == null && loading -> items(4, key = { "skeleton:$it" }, contentType = { "skeleton" }) { SkeletonCard(lines = 2, image = false) }
            r == null || r.items.isEmpty() -> item("empty", "body") {
                Body(r?.error?.let { "Couldn't load headlines ($it). Connect once and they stay readable offline for a while." } ?: "No headlines right now.")
            }
            else -> {
                if (r.stale) item("stale", "body") { Body("Offline: saved ${Geo.age(r.savedAt, now)}.") }
                itemsIndexed(r.items.take(15), key = { i, _ -> "news:$i" }, contentType = { _, _ -> "news" }) { _, it -> NewsCard(it, now) }
            }
        }
        item("near", "label") { SectionLabel("NEAR ME") }
        if (cr != null) {
            if (cr.items.isEmpty()) item("near-empty", "body") { Body("No local headlines for ${cr.edition.label}.") }
            else itemsIndexed(cr.items.take(6), key = { i, _ -> "city:$i" }, contentType = { _, _ -> "news" }) { _, it -> NewsCard(it, now) }
        } else item("near-cta", "cta") {
            Body("Headlines for your city. Uses your location once, only when you tap.")
            HudChip("NEWS NEAR ME", Modifier.padding(top = Space.s), icon = Icons.Filled.LocationOn) {
                when (LocationGate.onTap(EmergencyLocation.granted(ctx))) {
                    LocationGate.Step.LOCATE -> nearMe()
                    else -> permission.launch(EmergencyLocation.APPROXIMATE)
                }
            }
        }
        item("credit", "body") { Body("Headlines from Google News, linked to the publishers. Andy never downloads the articles.") }
    }
}

/** One headline: title, publisher · age, Read aloud, Open, and an AI summary of the headline only. */
@Composable
internal fun NewsCard(item: NewsItem, now: Long) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    val summarizer = LocalSummarizer.current
    val lang = LocalLearnLang.current
    var summary by remember(item.link) { mutableStateOf(summarizer?.cachedHeadline(item.title, item.snippet, lang)) }
    var busy by remember(item.link) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box(Modifier.padding(bottom = Space.s)) {
        CardFrame {
            BasicText(item.title, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp), maxLines = 4, overflow = TextOverflow.Ellipsis)
            HudText(
                listOfNotNull(item.source.takeIf { it.isNotBlank() }, item.publishedAt?.let { Geo.age(it, now) }).joinToString("  ·  "),
                Modifier.padding(top = 4.dp), color = c.textDim, size = 11.sp, spacing = .5.sp,
            )
            summary?.let { AiBox(it, "Summarised by AI from the headline · not the article") }
            CardFooter(Attribution("via Google News", "", item.link), summary ?: item.speech, item.link) {
                if (summarizer != null && summary == null) HudChip(if (busy) "✦ SUMMARISING…" else "✦ AI SUMMARY") {
                    if (busy) return@HudChip
                    busy = true
                    scope.launch {
                        summary = runCatching { summarizer.summarizeHeadline(item.title, item.source, item.snippet, lang) }
                            .onFailure { toast(ctx, "AI summary failed: ${it.message ?: "unknown error"}") }.getOrNull()
                        busy = false
                    }
                }
            }
        }
    }
}

@Composable
internal fun AiBox(text: String, label: String) {
    val c = LocalArc.current
    Column(
        Modifier.padding(top = Space.m).fillMaxWidth()
            .background(c.accent.copy(alpha = .07f), Shapes.s).border(1.dp, c.accent.copy(alpha = .35f), Shapes.s).padding(Space.m),
    ) {
        HudText("✦ AI SUMMARY", color = c.accent, size = 10.sp, weight = FontWeight.Bold)
        BasicText(text, Modifier.padding(top = 4.dp), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, lineHeight = 20.sp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HudText(label, Modifier.weight(1f), color = c.textDim, size = 10.sp, spacing = .5.sp, maxLines = 2)
            dev.arc.launcher.ui.muse.ReportAnswerAction(text, dev.arc.launcher.data.ai.ReportSource.LEARN)
        }
    }
}

// ------------------------------------------------------------------------------------------------ Nearby

/** Nearby help: places and conditions around the user, only after an explicit "Use my location" tap. */
@Composable
fun NearbyPanel(repo: NearbyRepository?, settings: LearnSettings, preview: LearnPreview?) {
    val ctx = LocalContext.current
    val learnRepo = remember { dev.arc.launcher.data.learn.Learn.get(ctx) }
    val c = LocalArc.current
    val prayerOn by settings.prayerOn.collectAsState()
    val now = preview?.now ?: System.currentTimeMillis()
    var pos by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var result by remember { mutableStateOf(preview?.nearby) }
    var cond by remember { mutableStateOf(preview?.conditions) }
    // The last saved search and its conditions are file reads: restored off the main thread.
    if (preview == null) LaunchedEffect(Unit) {
        val last = withContext(Dispatchers.IO) { runCatching { repo?.lastNearby() }.getOrNull() } ?: return@LaunchedEffect
        if (pos != null || result != null) return@LaunchedEffect
        pos = last.first
        result = last.second
        cond = withContext(Dispatchers.IO) { runCatching { repo?.cachedConditions(last.first.first, last.first.second) }.getOrNull() }
    }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var group by rememberSaveable { mutableStateOf(PlaceGroup.HELP) }
    var around by remember { mutableStateOf(preview?.around ?: emptyList()) }
    val scope = rememberCoroutineScope()
    val country by produceState(preview?.country ?: "", preview) {
        if (preview == null) value = withContext(Dispatchers.IO) { Nearby.country(ctx) }
    }
    val langPref by settings.lang.collectAsState()
    val lang = remember(langPref) { settings.effectiveLang() }
    val nowTime = remember(now) { java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime() }

    fun locate() {
        if (repo == null || preview != null) return
        busy = true
        status = "Getting your location…"
        scope.launch {
            val fix = EmergencyLocation.fix(ctx)
            if (fix == null) {
                status = "Couldn't get a location fix. " + if (result != null) "Showing the last saved results." else "Try again outdoors or turn on Location."
                busy = false
                return@launch
            }
            pos = fix.latitude to fix.longitude
            status = "Looking for places near you…"
            val help = repo.nearby(fix.latitude, fix.longitude, PlaceCategory.of(PlaceGroup.HELP))
            result = help
            cond = repo.conditions(fix.latitude, fix.longitude, country, prayer = prayerOn)
            val r = repo.nearbyAll(fix.latitude, fix.longitude)
            result = r
            around = repo.aroundYou(fix.latitude, fix.longitude, lang)
            status = r.error?.let { e -> if (r.places.isEmpty()) "Couldn't search ($e)." else "Offline: showing results saved ${Geo.age(r.savedAt, System.currentTimeMillis())}." }
            busy = false
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        when (LocationGate.onPermissionResult(r)) {
            LocationGate.Step.LOCATE -> locate()
            else -> status = "Location not allowed. Nearby help needs it to find places; nothing was sent."
        }
    }

    val r = result
    val cd = cond
    val inGroup = PlaceCategory.entries.filter { it.group == group }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xl)) {
        item("intro", "intro") {
            Body("Hospitals, pharmacies, police and other help near you. Your location is used only when you tap the button, once, and never in the background.")
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip(if (busy) "LOCATING…" else if (pos == null && result == null) "USE MY LOCATION" else "UPDATE MY LOCATION", icon = Icons.Filled.LocationOn) {
                    if (busy) return@HudChip
                    when (LocationGate.onTap(preview == null && EmergencyLocation.granted(ctx))) {
                        LocationGate.Step.LOCATE -> locate()
                        else -> if (preview == null) permission.launch(EmergencyLocation.APPROXIMATE)
                    }
                }
            }
            status?.let { Body(it) }
            if (r != null && r.savedAt > 0 && status == null) Body("Saved ${Geo.age(r.savedAt, now)}" + if (r.stale) " · may be out of date" else "")
            // One-line conditions summary up top (the full strip is below the places).
            if (cd != null) {
                val line = listOfNotNull(
                    cd.weather?.let { "${it.tempC.toInt()}° ${it.description}" },
                    cd.weather?.heat?.takeIf { it != HeatLevel.NONE }?.let { "☀ " + it.label.substringBefore(':') },
                    cd.air?.let { "AQI ${it.usAqi} ${it.category.lowercase(Locale.ROOT)}" },
                    cd.quakes.firstOrNull()?.let { "M${"%.1f".format(it.magnitude)} quake ${it.distanceKm} km" },
                ).joinToString("  ·  ")
                if (line.isNotBlank()) HudText(line, Modifier.padding(top = Space.s), color = c.text, size = 12.sp, spacing = .3.sp, maxLines = 2)
            }
        }
        if (r != null) {
            item("filters", "filters") {
                SectionLabel("NEAREST")
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    PlaceGroup.entries.forEach { g -> HudChip(g.label.uppercase(Locale.ROOT), selected = group == g) { group = g; filter = null } }
                }
                Spacer(Modifier.height(Space.s))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    HudChip("ALL", selected = filter == null) { filter = null }
                    inGroup.filter { r.of(it).isNotEmpty() }.forEach { cat ->
                        HudChip("${cat.icon} ${cat.label.uppercase(Locale.ROOT)}", selected = filter == cat.name) { filter = if (filter == cat.name) null else cat.name }
                    }
                }
            }
            val cats = inGroup.filter { filter == null || it.name == filter }
            for (cat in cats) {
                val list = r.of(cat)
                if (filter != null || list.isNotEmpty()) {
                    item("cat:${cat.name}", "cat") {
                        HudText("${cat.icon}  ${cat.label.uppercase(Locale.ROOT)}", Modifier.padding(top = Space.m, bottom = 4.dp), color = c.accent, size = 11.sp, weight = FontWeight.Bold)
                        if (list.isEmpty()) Body("None mapped within ${Geo.formatDistance(cat.radiusM)}.")
                    }
                    itemsIndexed(list.take(if (filter == null) 3 else 15), key = { i, _ -> "place:${cat.name}:$i" }, contentType = { _, _ -> "place" }) { _, p -> PlaceRow(p, nowTime) }
                }
            }
            item("footer", "footer") {
                if (filter == null) {
                    val missing = inGroup.filter { r.of(it).isEmpty() }
                    if (missing.isNotEmpty()) Body("Not mapped nearby: " + missing.joinToString(", ") { it.label.lowercase(Locale.ROOT) } + ".")
                }
                HudText(
                    NearbyResult.ATTRIBUTION + " ↗",
                    Modifier.padding(top = Space.m).clickable { openLink(ctx, NearbyResult.ATTRIBUTION_URL) },
                    color = c.textDim, size = 10.sp, spacing = .5.sp,
                )
                Body("Map data can be incomplete or out of date. In an emergency, call your local emergency number first.")
            }
        }
        if (cd != null) item("conditions", "conditions") { ConditionsStrip(cd, now) }
        if (around.isNotEmpty()) {
            item("around", "label") { SectionLabel("AROUND YOU · WIKIPEDIA") }
            itemsIndexed(around.take(6), key = { i, _ -> "around:$i" }, contentType = { _, _ -> "card" }) { _, g ->
                Box(Modifier.padding(bottom = Space.s)) {
                    LearnCard(
                        title = g.title + "  ·  " + Geo.formatDistance(g.distanceM),
                        body = g.card.extract.ifBlank { g.card.description },
                        imageUrl = g.card.thumbUrl,
                        repo = learnRepo,
                        attribution = g.card.attribution,
                        speech = g.card.speech,
                        openUrl = g.card.pageUrl,
                        maxBodyLines = 4,
                        aiCard = g.card.takeIf { it.extract.isNotBlank() },
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(p: Place, now: java.time.LocalDateTime) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    Box(Modifier.padding(bottom = Space.s)) {
        CardFrame {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    BasicText(p.name, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val open = p.openAt(now)
                    HudText(
                        listOfNotNull(p.kind.takeIf { p.named }, p.openingHours).joinToString("  ·  "),
                        Modifier.padding(top = 3.dp), color = c.textDim, size = 11.sp, spacing = .5.sp, maxLines = 2,
                    )
                    if (open != null) HudText(if (open) "● OPEN NOW" else "○ CLOSED NOW", Modifier.padding(top = 2.dp), color = if (open) c.accent else c.danger, size = 10.sp, weight = FontWeight.Bold)
                }
                HudText(Geo.formatDistance(p.distanceM), color = c.accent, size = 13.sp, weight = FontWeight.Bold)
            }
            FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                HudChip("DIRECTIONS", icon = Icons.Filled.Place) { directions(ctx, p) }
                p.phone?.let { ph -> HudChip(ph.take(18), icon = Icons.Filled.Call) { dial(ctx, ph) } }
            }
        }
    }
}

internal fun dial(ctx: Context, number: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number.filter { it.isDigit() || it == '+' }))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { toast(ctx, "No phone app") }
}

/** Maps app via geo: (any maps app), else Google Maps directions in the browser. */
internal fun directions(ctx: Context, p: Place) {
    val geo = Uri.parse("geo:${p.lat},${p.lng}?q=${p.lat},${p.lng}(${Uri.encode(p.name)})")
    val ok = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, geo).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    if (!ok) openLink(ctx, "https://www.google.com/maps/dir/?api=1&destination=${p.lat},${p.lng}")
}

/** Weather + heat warning, air quality, nearby quakes and prayer times, with their age. */
@Composable
internal fun ConditionsStrip(cond: Conditions, now: Long) {
    val c = LocalArc.current
    val ctx = LocalContext.current
    SectionLabel("CONDITIONS")
    CardFrame {
        cond.weather?.let { w ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                HudText("${w.tempC.toInt()}°", color = c.text, size = 26.sp, weight = FontWeight.Bold, spacing = 0.sp)
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    BasicText("${w.description} · feels ${w.feelsC.toInt()}°", style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp))
                    HudText(
                        listOfNotNull("Humidity ${w.humidity}%", "Wind ${w.windKmh.toInt()} km/h", w.uvMax?.let { "UV ${"%.0f".format(it)}" }).joinToString("  ·  "),
                        color = c.textDim, size = 11.sp, spacing = .5.sp,
                    )
                }
            }
            if (w.heat != HeatLevel.NONE) Warn("☀ ${w.heat.label}" + (w.maxFeelsC?.let { " (feels up to ${it.toInt()}°)" } ?: ""), strong = w.heat != HeatLevel.CAUTION)
            Row(Modifier.padding(top = Space.s)) {
                HudText("SUN", Modifier.width(56.dp), color = c.textDim, size = 11.sp)
                BasicText(
                    listOfNotNull(w.sunrise?.let { "Sunrise $it" }, w.sunset?.let { "Sunset $it" }, w.uvNow?.let { "UV now ${"%.0f".format(it)}" }).joinToString("  ·  "),
                    style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 13.sp),
                )
            }
            if ((w.uvMax ?: 0.0) >= 8) Warn("Very high UV today: cover up between 11:00 and 16:00", strong = false)
        }
        cond.air?.let { a ->
            Row(Modifier.padding(top = Space.s), verticalAlignment = Alignment.CenterVertically) {
                HudText("AIR", Modifier.width(56.dp), color = c.textDim, size = 11.sp)
                BasicText(
                    "AQI ${a.usAqi} · ${a.category}" + (a.pm25?.let { " · PM2.5 ${"%.0f".format(it)}" } ?: "") + (a.dust?.takeIf { it >= 50 }?.let { " · dust ${"%.0f".format(it)}" } ?: ""),
                    style = TextStyle(fontFamily = Sans, color = if (a.warn) c.danger else c.text, fontSize = 13.sp),
                )
            }
        }
        Row(Modifier.padding(top = Space.s), verticalAlignment = Alignment.Top) {
            HudText("QUAKES", Modifier.width(56.dp), color = c.textDim, size = 11.sp)
            if (cond.quakes.isEmpty()) BasicText("None M4.5+ within ${dev.arc.launcher.data.nearby.Geo.QUAKE_RADIUS_KM} km in the past day", style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 13.sp))
            else Column {
                cond.quakes.take(3).forEach { q ->
                    BasicText(
                        "M${"%.1f".format(q.magnitude)} · ${q.distanceKm} km away · ${q.place} · ${Geo.age(q.timeMs, now)}",
                        Modifier.then(if (q.url != null) Modifier.clickable { openLink(ctx, q.url) } else Modifier),
                        style = TextStyle(fontFamily = Sans, color = if (q.magnitude >= 6) c.danger else c.text, fontSize = 13.sp),
                    )
                }
            }
        }
        cond.prayer?.let { p ->
            Row(Modifier.padding(top = Space.s), verticalAlignment = Alignment.Top) {
                HudText("PRAYER", Modifier.width(56.dp), color = c.textDim, size = 11.sp)
                Column {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        p.times.forEach { (name, t) -> BasicText("$name $t", style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 13.sp)) }
                    }
                    if (p.hijri.isNotBlank()) HudText(p.hijri, color = c.textDim, size = 10.sp, spacing = .5.sp)
                }
            }
        }
        HudText(
            "Updated ${Geo.age(cond.savedAt, now)}" + (if (cond.stale) " (offline)" else "") + " · " + Conditions.ATTRIBUTION,
            Modifier.padding(top = Space.s), color = c.textDim, size = 9.sp, spacing = .3.sp, maxLines = 3,
        )
    }
}

@Composable
private fun Warn(text: String, strong: Boolean) {
    val c = LocalArc.current
    val col = if (strong) c.danger else c.accent
    BasicText(
        text,
        Modifier.padding(top = Space.s).fillMaxWidth().background(col.copy(alpha = .12f), Shapes.s).border(1.dp, col.copy(alpha = .6f), Shapes.s).padding(Space.s),
        style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Medium),
    )
}

/** Nearby help as its own screen (the emergency home's "Nearby help" button). */
@Composable
fun NearbyHelpScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val skin = LocalSkin.current
    Column(Modifier.fillMaxSize().background(skin?.panel ?: c.bg).padding(horizontal = Space.gutter)) {
        HudText("‹ NEARBY HELP", Modifier.padding(vertical = Space.l).clickable(role = Role.Button, onClick = onBack).padding(Space.s), color = c.accent, size = 16.sp, weight = FontWeight.Bold)
        NearbyPanel(remember { Nearby.get(ctx) }, remember { dev.arc.launcher.data.learn.Learn.settings(ctx) }, null)
    }
}

// ------------------------------------------------------------------------------------------------ skeleton

/** Shimmering placeholders shown while today's page loads for the first time. */
@Composable
internal fun TodaySkeleton() {
    Column(Modifier.semantics { contentDescription = "Loading today's page" }) {
        SectionLabel("LOADING TODAY…")
        SkeletonCard(lines = 4, image = true)
        SkeletonCard(lines = 3, image = true)
        SkeletonCard(lines = 2, image = false)
    }
}

@Composable
internal fun SkeletonCard(lines: Int, image: Boolean) {
    val c = LocalArc.current
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(.35f, .8f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    Box(Modifier.padding(bottom = Space.s)) {
        CardFrame {
            Column(Modifier.alpha(pulse)) {
                if (image) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(c.textDim.copy(alpha = .25f), Shapes.s))
                    Spacer(Modifier.height(Space.m))
                }
                Box(Modifier.fillMaxWidth(.6f).height(16.dp).background(c.textDim.copy(alpha = .3f), Shapes.s))
                repeat(lines) { i ->
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(if (i == lines - 1) .7f else 1f).height(11.dp).background(c.textDim.copy(alpha = .2f), Shapes.s))
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ For you

@Composable
internal fun ForYouTopCard(topics: List<String>, onOpen: () -> Unit) {
    val c = LocalArc.current
    Row(
        Modifier.fillMaxWidth().padding(bottom = Space.s).background(c.accent.copy(alpha = .08f), Shapes.s)
            .border(1.dp, c.accent.copy(alpha = .4f), Shapes.s).clickable(role = Role.Button, onClick = onOpen).padding(horizontal = Space.m, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HudText("✦ FOR YOU", color = c.accent, size = 11.sp, weight = FontWeight.Bold)
        Spacer(Modifier.width(Space.s))
        BasicText(topics.joinToString(" · "), Modifier.weight(1f), style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        HudText("TODAY ›", color = c.accent, size = 11.sp)
    }
}

/** "For you" on Today: per interest, headlines, articles, space pictures and launches; or suggestions to follow. */
@Composable
internal fun ForYouSection(repo: LearnRepository, interests: InterestsRepository?, settings: InterestSettings, learn: LearnSettings, preview: LearnPreview?) {
    val ctx = LocalContext.current
    val c = LocalArc.current
    val topics by settings.list.collectAsState()
    val langPref by learn.lang.collectAsState()
    val lang = remember(langPref) { learn.effectiveLang() }
    val country by produceState<String?>(preview?.country) {
        if (preview == null) value = withContext(Dispatchers.IO) { Nearby.country(ctx).ifBlank { "US" } }
    }
    var picks by remember(topics, lang) { mutableStateOf(preview?.forYou ?: emptyList()) }
    val now = preview?.now ?: System.currentTimeMillis()
    val cc = country
    if (preview == null && interests != null && topics.isNotEmpty() && cc != null) LaunchedEffect(topics, lang, cc) {
        // Saved picks first (file reads, off the main thread), then the refresh.
        picks = withContext(Dispatchers.IO) { topics.mapNotNull { runCatching { interests.cached(it, lang) }.getOrNull() } }
        picks = interests.forYou(topics, cc, lang, settings)
    }
    if (topics.isEmpty()) {
        SectionLabel("FOR YOU")
        Body("Follow a few interests for daily headlines, articles and more about them. Nothing is followed until you pick.")
        FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            InterestSettings.SUGGESTED.forEach { t -> HudChip("+ ${t.uppercase(Locale.ROOT)}") { settings.follow(t) } }
        }
        return
    }
    SectionLabel("FOR YOU")
    topics.forEach { t ->
        val p = picks.firstOrNull { it.topic.equals(t, ignoreCase = true) }
        Row(Modifier.fillMaxWidth().padding(top = Space.s, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            HudText("✦ ${t.uppercase(Locale.ROOT)}", Modifier.weight(1f), color = c.accent, size = 12.sp, weight = FontWeight.Bold)
            HudChip("UNFOLLOW", selected = false) { settings.unfollow(t) }
        }
        when {
            p == null -> SkeletonCard(lines = 2, image = false)
            p.isEmpty -> Body("Nothing new for \"$t\" today.")
            else -> TopicPicksView(p, repo, now)
        }
    }
}

@Composable
private fun TopicPicksView(p: TopicPicks, repo: LearnRepository, now: Long) {
    if (p.launches.isNotEmpty()) LaunchesCard(p.launches, now)
    p.news.forEach { NewsCard(it, now) }
    p.articles.forEach { a ->
        Box(Modifier.padding(bottom = Space.s)) {
            LearnCard(
                title = a.title, body = a.extract.ifBlank { a.description }, imageUrl = a.thumbUrl, repo = repo,
                attribution = a.attribution, speech = a.speech, openUrl = a.pageUrl, maxBodyLines = 4, aiCard = a,
            )
        }
    }
    p.images.take(1).forEach { s ->
        LearnCard(
            title = s.title, body = s.description, imageUrl = s.imageUrl, repo = repo, attribution = s.attribution,
            speech = s.speech, openUrl = s.pageUrl, bigImage = true, maxBodyLines = 3,
        )
    }
}

@Composable
private fun LaunchesCard(launches: List<Launch>, now: Long) {
    val c = LocalArc.current
    val zone = remember { ZoneId.systemDefault() }
    val fmt = remember { DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.getDefault()) }
    Box(Modifier.padding(bottom = Space.s)) {
        CardFrame {
            HudText("✦ NEXT LAUNCHES", color = c.accent, size = 11.sp, weight = FontWeight.Bold)
            launches.forEach { l ->
                Row(Modifier.fillMaxWidth().padding(top = Space.s), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        BasicText(l.mission.takeIf { it.isNotBlank() && !it.equals("Unknown Payload", true) } ?: l.rocket, style = TextStyle(fontFamily = Sans, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        HudText(
                            l.rocket + "  ·  " + Instant.ofEpochMilli(l.netMs).atZone(zone).format(fmt) + (if (l.precision.isNotBlank() && l.precision != "Second" && l.precision != "Minute") " (±${l.precision.lowercase(Locale.ROOT)})" else ""),
                            color = c.textDim, size = 11.sp, spacing = .3.sp, maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(Space.s))
                    HudText(InterestsRepository.countdown(l.netMs, now), color = if (l.status == "Go") c.accent else c.textDim, size = 12.sp, weight = FontWeight.Bold)
                }
            }
            val speech = launches.joinToString(". ") { "${it.mission.ifBlank { it.name }} on ${it.rocket}, ${Instant.ofEpochMilli(it.netMs).atZone(zone).format(fmt)}" }
            CardFooter(Attribution("Launch Library 2", "The Space Devs", "https://thespacedevs.com/llapi"), speech, null)
        }
    }
}

/** Sources › Interests: add free text or a suggestion, remove, at most [InterestSettings.MAX]. */
@Composable
internal fun InterestsManager(settings: InterestSettings) {
    val ctx = LocalContext.current
    val list by settings.list.collectAsState()
    var draft by remember { mutableStateOf("") }
    SectionLabel("INTERESTS (FOR YOU)")
    if (list.isEmpty()) Body("None yet. Each interest adds a few headlines and articles to Today.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        list.forEach { t -> HudChip("✕ ${t.uppercase(Locale.ROOT)}", selected = true) { settings.unfollow(t) } }
    }
    Spacer(Modifier.height(Space.s))
    Field(draft, "Add an interest (e.g. rockets)", imeAction = ImeAction.Done, onGo = {
        if (!settings.follow(draft)) toast(ctx, "Up to ${InterestSettings.MAX} interests") else draft = ""
    }) { draft = it }
    FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        HudChip("FOLLOW") { if (draft.isNotBlank()) { if (!settings.follow(draft)) toast(ctx, "Up to ${InterestSettings.MAX} interests") else draft = "" } }
        InterestSettings.SUGGESTED.filter { s -> list.none { it.equals(s, true) } }.take(6).forEach { s ->
            HudChip("+ ${s.uppercase(Locale.ROOT)}", selected = false) { if (!settings.follow(s)) toast(ctx, "Up to ${InterestSettings.MAX} interests") }
        }
    }
}
