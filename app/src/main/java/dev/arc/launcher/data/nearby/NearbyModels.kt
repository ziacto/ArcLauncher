package dev.arc.launcher.data.nearby

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Models for the hub's local tabs: News (Google News RSS), Nearby help (OpenStreetMap via Overpass) and the
 * conditions strip (Open-Meteo weather + air quality, USGS earthquakes, Aladhan prayer times).
 */

// ------------------------------------------------------------------------------------------------ news

/** One headline. Only the headline, its publisher, the time and the link are kept: no article text is fetched. */
data class NewsItem(
    val title: String,
    /** Publisher name ("BBC"), from the RSS <source>. */
    val source: String,
    /** Google News article link (redirects to the publisher in the browser). */
    val link: String,
    /** Epoch ms, or null when the feed has no parseable date. */
    val publishedAt: Long? = null,
    /** HTML-stripped RSS description (usually headline + publisher again; sometimes related headlines). */
    val snippet: String = "",
    val sourceUrl: String? = null,
) {
    val speech: String get() = if (source.isNotBlank()) "$title. From $source." else title
}

/** Which Google News feed the headlines came from (for the header line and the cache key). */
data class NewsEdition(val lang: String, val country: String, val label: String)

data class NewsResult(
    val items: List<NewsItem>,
    val edition: NewsEdition,
    /** When these headlines were fetched (epoch ms); 0 when nothing was ever saved. */
    val savedAt: Long,
    /** True when shown from the saved copy because a refresh failed. */
    val stale: Boolean = false,
    val error: String? = null,
)

// ------------------------------------------------------------------------------------------------ places

/** Category groups: each group is one Overpass query, cached per ~1 km cell per day. */
enum class PlaceGroup(val label: String) { HELP("Help"), EVERYDAY("Everyday") }

/** What "Nearby" can look for. [radiusM] is the search radius: rare things are looked for further away. */
enum class PlaceCategory(val label: String, val icon: String, val radiusM: Int, val group: PlaceGroup = PlaceGroup.HELP) {
    HOSPITAL("Hospitals & clinics", "✚", 8_000),
    PHARMACY("Pharmacies", "℞", 3_000),
    POLICE("Police", "⛉", 15_000),
    FIRE("Fire stations", "🜂", 20_000),
    AED("Defibrillators (AED)", "♥", 5_000),
    FUEL("Fuel", "⛽", 5_000),
    ATM("ATMs", "¤", 2_000),
    SHELTER("Shelters & assembly points", "⌂", 5_000),
    MOSQUE("Mosques", "☪", 2_000),
    WATER("Drinking water", "💧", 3_000),
    FOOD("Restaurants & cafés", "🍴", 800, PlaceGroup.EVERYDAY),
    GROCERY("Supermarkets & groceries", "🛒", 1_500, PlaceGroup.EVERYDAY),
    MALL("Malls", "🛍", 6_000, PlaceGroup.EVERYDAY),
    PARK("Parks & beaches", "🌳", 4_000, PlaceGroup.EVERYDAY),
    TRANSIT("Metro & bus stops", "🚇", 1_000, PlaceGroup.EVERYDAY),
    TAXI("Taxi stands", "🚕", 2_000, PlaceGroup.EVERYDAY),
    PARKING("Parking", "🅿", 800, PlaceGroup.EVERYDAY),
    EV("EV charging", "⚡", 6_000, PlaceGroup.EVERYDAY),
    LIBRARY("Libraries", "📚", 6_000, PlaceGroup.EVERYDAY),
    SCHOOL("Schools & universities", "🎓", 2_000, PlaceGroup.EVERYDAY),
    MUSEUM("Museums & attractions", "🏛", 6_000, PlaceGroup.EVERYDAY),
    HOTEL("Hotels", "🏨", 1_500, PlaceGroup.EVERYDAY),
    CAR_REPAIR("Car repair", "🔧", 4_000, PlaceGroup.EVERYDAY);

    companion object {
        fun of(g: PlaceGroup): Set<PlaceCategory> = entries.filter { it.group == g }.toSet()
    }
}

data class Place(
    /** "node/123" / "way/456": stable OSM id. */
    val id: String,
    val category: PlaceCategory,
    /** Display name; for unnamed places a type label ("Defibrillator (AED)"). */
    val name: String,
    val named: Boolean,
    /** Kind within the category ("Hospital", "Clinic", "Assembly point"). */
    val kind: String,
    val lat: Double,
    val lng: Double,
    val distanceM: Int = 0,
    val openingHours: String? = null,
    val phone: String? = null,
) {
    /** True/false when [openingHours] is in a form [OpeningHours] understands, else null (shown as-is). */
    fun openAt(t: java.time.LocalDateTime): Boolean? = openingHours?.let { OpeningHours.isOpen(it, t) }
}

data class NearbyResult(
    /** Sorted nearest first. */
    val places: List<Place>,
    val savedAt: Long,
    val stale: Boolean = false,
    val error: String? = null,
) {
    fun of(c: PlaceCategory): List<Place> = places.filter { it.category == c }

    companion object {
        const val ATTRIBUTION = "© OpenStreetMap contributors · ODbL"
        const val ATTRIBUTION_URL = "https://www.openstreetmap.org/copyright"
    }
}

// ------------------------------------------------------------------------------------------------ conditions

data class Weather(
    val tempC: Double,
    val feelsC: Double,
    val humidity: Int,
    val code: Int,
    val windKmh: Double,
    val maxFeelsC: Double?,
    val uvMax: Double?,
    val isDay: Boolean = true,
    /** Local "HH:mm" (Open-Meteo, timezone=auto). */
    val sunrise: String? = null,
    val sunset: String? = null,
    val uvNow: Double? = null,
) {
    val heat: HeatLevel get() = HeatLevel.of(maxOf(feelsC, maxFeelsC ?: feelsC))
    val description: String get() = Conditions.wmo(code)
}

/** Heat advice from the "feels like" temperature (apparent temperature). */
enum class HeatLevel(val label: String) {
    NONE(""),
    CAUTION("Hot: drink water, find shade"),
    WARNING("Heat warning: avoid the midday sun"),
    DANGER("Extreme heat: stay indoors if you can");

    companion object {
        fun of(feelsC: Double): HeatLevel = when {
            feelsC >= 46 -> DANGER
            feelsC >= 40 -> WARNING
            feelsC >= 35 -> CAUTION
            else -> NONE
        }
    }
}

data class AirQuality(val usAqi: Int, val pm25: Double?, val pm10: Double?, val dust: Double?) {
    /** US EPA category name. */
    val category: String get() = when {
        usAqi <= 50 -> "Good"
        usAqi <= 100 -> "Moderate"
        usAqi <= 150 -> "Unhealthy for sensitive groups"
        usAqi <= 200 -> "Unhealthy"
        usAqi <= 300 -> "Very unhealthy"
        else -> "Hazardous"
    }
    val warn: Boolean get() = usAqi > 100
}

data class Quake(val magnitude: Double, val place: String, val timeMs: Long, val lat: Double, val lng: Double, val distanceKm: Int, val url: String?)

data class PrayerTimes(
    /** "Fajr" → "05:39", in the order of the day. */
    val times: List<Pair<String, String>>,
    val hijri: String = "",
    val method: String = "",
)

/** A Wikipedia article about a place near the user (GeoSearch), with its summary when fetched. */
data class GeoArticle(val title: String, val distanceM: Int, val lat: Double, val lng: Double, val card: dev.arc.launcher.data.learn.WikiCard)

data class Conditions(
    val weather: Weather?,
    val air: AirQuality?,
    /** M4.5+ within [Geo.QUAKE_RADIUS_KM] in the past day, nearest first. */
    val quakes: List<Quake>,
    val prayer: PrayerTimes?,
    val savedAt: Long,
    val stale: Boolean = false,
) {
    companion object {
        /** WMO weather interpretation codes (Open-Meteo). */
        fun wmo(code: Int): String = when (code) {
            0 -> "Clear"
            1, 2 -> "Partly cloudy"
            3 -> "Overcast"
            45, 48 -> "Fog"
            in 51..57 -> "Drizzle"
            in 61..67 -> "Rain"
            in 71..77 -> "Snow"
            in 80..82 -> "Showers"
            85, 86 -> "Snow showers"
            95 -> "Thunderstorm"
            96, 99 -> "Thunderstorm with hail"
            else -> "—"
        }
        const val ATTRIBUTION = "Weather & air: Open-Meteo (CC BY 4.0) · Quakes: USGS · Prayer times: Aladhan"
    }
}

// ------------------------------------------------------------------------------------------------ geo

object Geo {
    const val QUAKE_RADIUS_KM = 500
    const val QUAKE_MIN_MAG = 4.5

    /** Great-circle distance in metres. */
    fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /**
     * Cache cell for a position: [step] degrees (0.01° ≈ 1.1 km). Queries are made for the cell centre, so moving a
     * few hundred metres reuses the saved answer, and the exact position never leaves the phone.
     */
    fun cell(lat: Double, lng: Double, step: Double = 0.01): Pair<Double, Double> {
        fun snap(v: Double) = ((v / step).roundToInt() * step).let { Math.round(it * 10_000) / 10_000.0 }
        return snap(lat) to snap(lng)
    }

    fun cellKey(lat: Double, lng: Double, step: Double = 0.01): String {
        val (a, b) = cell(lat, lng, step)
        return "${"%.4f".format(java.util.Locale.ROOT, a)}_${"%.4f".format(java.util.Locale.ROOT, b)}"
    }

    fun formatDistance(m: Int): String = when {
        m < 1_000 -> "${(m / 10) * 10} m"
        m < 10_000 -> String.format(java.util.Locale.US, "%.1f km", m / 1000.0)
        else -> "${m / 1000} km"
    }

    /** "5 min ago" / "3 h ago" / "2 d ago" for the age of saved data or a headline. */
    fun age(sinceMs: Long, now: Long): String {
        val s = ((now - sinceMs) / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${s / 3600} h ago"
            else -> "${s / 86_400} d ago"
        }
    }
}

// ------------------------------------------------------------------------------------------------ consent

/**
 * The location consent flow for Nearby help, as pure steps (unit-tested): nothing happens until the user taps
 * "Use my location"; then a granted permission goes straight to one location fix, otherwise the system asks.
 * Location is read only in the foreground, once per tap, and never in the background.
 */
object LocationGate {
    enum class Step { IDLE, ASK_PERMISSION, LOCATE, DENIED }

    fun onTap(granted: Boolean): Step = if (granted) Step.LOCATE else Step.ASK_PERMISSION

    fun onPermissionResult(results: Map<String, Boolean>): Step = if (results.values.any { it }) Step.LOCATE else Step.DENIED
}

// ------------------------------------------------------------------------------------------------ opening hours

/**
 * A small subset of OSM opening_hours, enough for "Open now" on most tagged places: "24/7", "08:00-22:00",
 * "Mo-Fr 09:00-17:00; Sa 10:00-14:00", "Sa-Th 08:00-22:00; Fr 14:00-22:00", comma lists of days or times,
 * overnight ranges ("18:00-02:00"), and "off"/"closed". Anything else (PH, months, weeks, comments…) → null.
 */
object OpeningHours {
    private val DAYS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
    private val TIME = Regex("^(\\d{1,2}):(\\d{2})-(\\d{1,2}):(\\d{2})\\+?$")

    fun isOpen(spec: String, t: java.time.LocalDateTime): Boolean? {
        val s = spec.trim()
        if (s.isEmpty()) return null
        if (s == "24/7") return true
        val today = t.dayOfWeek.value - 1 // Mo = 0
        val yesterday = (today + 6) % 7
        val minute = t.hour * 60 + t.minute
        // Day → list of (start, end) minutes; later rules replace earlier ones for the same day (OSM semantics).
        val table = HashMap<Int, List<Pair<Int, Int>>>()
        for (raw in s.split(';')) {
            val rule = raw.trim()
            if (rule.isEmpty()) continue
            val firstSpace = rule.indexOf(' ')
            val head = if (firstSpace > 0) rule.substring(0, firstSpace) else rule
            val (days, rest) = if (head.firstOrNull()?.isLetter() == true) parseDays(head) to rule.substring(head.length).trim() else (0..6).toSet() to rule
            if (days == null) return null
            val ranges = when (rest.lowercase()) {
                "off", "closed" -> emptyList()
                "" -> listOf(0 to 24 * 60)
                else -> rest.split(',').map { r ->
                    val m = TIME.find(r.trim()) ?: return null
                    val (h1, m1, h2, m2) = m.destructured
                    val a = h1.toInt() * 60 + m1.toInt(); var b = h2.toInt() * 60 + m2.toInt()
                    if (a > 24 * 60 || b > 48 * 60) return null
                    if (b <= a) b += 24 * 60 // overnight
                    a to b
                }
            }
            days.forEach { table[it] = ranges }
        }
        if (table.isEmpty()) return null
        if (table[today].orEmpty().any { (a, b) -> minute in a until b }) return true
        // Yesterday's overnight range spilling past midnight.
        return table[yesterday].orEmpty().any { (_, b) -> b > 24 * 60 && minute < b - 24 * 60 }
    }

    private fun parseDays(spec: String): Set<Int>? {
        val out = mutableSetOf<Int>()
        for (part in spec.split(',')) {
            val p = part.trim()
            if ('-' in p) {
                val a = DAYS.indexOf(p.substringBefore('-')); val b = DAYS.indexOf(p.substringAfter('-'))
                if (a < 0 || b < 0) return null
                var i = a
                while (true) { out += i; if (i == b) break; i = (i + 1) % 7 }
            } else {
                val i = DAYS.indexOf(p); if (i < 0) return null; out += i
            }
        }
        return out
    }
}
