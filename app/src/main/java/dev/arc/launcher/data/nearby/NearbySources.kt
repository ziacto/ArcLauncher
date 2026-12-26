package dev.arc.launcher.data.nearby

import android.util.Xml
import dev.arc.launcher.data.learn.LearnHttp
import dev.arc.launcher.data.learn.LearnParse
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URI
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Endpoints and pure parsers for the hub's local tabs. Every source here was checked live (Dec 2026) and is free and
 * key-less; all go through LearnHttp (https only, host allowlist, size caps, descriptive User-Agent, no off-host
 * redirects).
 *
 * NEWS — Google News RSS (news.google.com/rss?hl=…&gl=CC&ceid=CC:lang).
 *   Chosen over GDELT DOC 2.0 (answered HTTP 429 "one request every 5 seconds" and took ~13 s) and WAM, the UAE's
 *   news agency (its /rss URL now serves the web app's HTML, not a feed). Google's feed terms (in every feed's
 *   <copyright>): "made available solely for the purpose of rendering Google News results within a personal feed
 *   reader for personal, non-commercial use". Andy is exactly that: it shows the headline, the publisher, the time
 *   and a link that opens in the browser. It never fetches or scrapes article pages; the optional AI summary only
 *   sees the headline and the RSS snippet.
 *   Editions: not every language/country pair exists (en-AE silently redirects to the US edition; ar-AE exists).
 *   The parser reads the edition from the channel <link>; when it is not the asked country, the repository falls
 *   back to a Google News search for the country's name (past day) and remembers that for 30 days.
 *
 * NEARBY — OpenStreetMap via the Overpass API (overpass-api.de, fallback mirror overpass.openstreetmap.fr).
 *   Usage policy: low frequency, descriptive User-Agent, results cached. Queries run only after the user taps
 *   "Use my location", for a ~1 km cell centre (not the exact position), cached a day per cell, and at most one
 *   network query every [OVERPASS_MIN_GAP_MS]. Data © OpenStreetMap contributors, ODbL: shown under the list.
 *
 * CONDITIONS — Open-Meteo forecast + air quality (free for non-commercial use, CC BY 4.0, no key), USGS earthquake
 *   GeoJSON summary feed (public domain; the global M4.5+ past-day feed is fetched and filtered on the phone, so the
 *   position is not sent to USGS), Aladhan prayer timings (free, no key). Positions sent to Open-Meteo/Aladhan are
 *   rounded to a ~5 km cell.
 */
object NearbyUrls {
    const val OVERPASS = "https://overpass-api.de/api/interpreter"
    const val OVERPASS_MIRROR = "https://overpass.openstreetmap.fr/api/interpreter"
    const val USGS_45_DAY = "https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/4.5_day.geojson"
    const val OVERPASS_MIN_GAP_MS = 10_000L

    /** Google's "hl" for a language/country: English editions are regional (en-IN), others plain (ar, fr, hi). */
    fun googleHl(lang: String, cc: String) = if (lang == "en" || lang == "es" || lang == "pt" || lang == "zh") "$lang-$cc" else lang

    fun googleTop(lang: String, cc: String) =
        "https://news.google.com/rss?hl=${googleHl(lang, cc)}&gl=$cc&ceid=$cc:$lang"

    /** Past-day search feed for [query] in a given edition (hl/gl/ceid as Google wrote them in a channel link). */
    fun googleSearch(query: String, hl: String, gl: String, ceid: String, window: String = "1d") =
        "https://news.google.com/rss/search?q=${LearnHttp.enc("$query when:$window")}&hl=${LearnHttp.enc(hl)}&gl=${LearnHttp.enc(gl)}&ceid=${LearnHttp.enc(ceid)}"

    /** "Near me": Google News' local section for a city (follows a same-host redirect to the topic feed). */
    fun googleGeo(city: String, hl: String, gl: String, ceid: String) =
        "https://news.google.com/rss/headlines/section/geo/${LearnHttp.enc(city)}?hl=${LearnHttp.enc(hl)}&gl=${LearnHttp.enc(gl)}&ceid=${LearnHttp.enc(ceid)}"

    fun overpass(base: String, query: String) = "$base?data=${LearnHttp.enc(query)}"

    private fun f(v: Double, d: Int) = String.format(Locale.ROOT, "%.${d}f", v)

    fun forecast(lat: Double, lng: Double) = "https://api.open-meteo.com/v1/forecast?latitude=${f(lat, 2)}&longitude=${f(lng, 2)}" +
        "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,is_day,uv_index" +
        "&daily=apparent_temperature_max,uv_index_max,sunrise,sunset&timezone=auto&forecast_days=1"

    /** Wikipedia GeoSearch: articles with coordinates within [radiusM] (max 10 km) of a point. */
    fun geoSearch(lang: String, lat: Double, lng: Double, radiusM: Int = 10_000, limit: Int = 20) =
        "https://$lang.wikipedia.org/w/api.php?action=query&list=geosearch&gscoord=${f(lat, 4)}%7C${f(lng, 4)}" +
            "&gsradius=${radiusM.coerceIn(10, 10_000)}&gslimit=${limit.coerceIn(1, 50)}&format=json"

    fun airQuality(lat: Double, lng: Double) = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${f(lat, 2)}&longitude=${f(lng, 2)}" +
        "&current=us_aqi,pm2_5,pm10,dust&timezone=auto"

    /** Aladhan timings for a date (dd-MM-yyyy). Method 16 = Dubai for the UAE; elsewhere Aladhan picks the nearest. */
    fun prayer(lat: Double, lng: Double, ddMMyyyy: String, country: String) =
        "https://api.aladhan.com/v1/timings/$ddMMyyyy?latitude=${f(lat, 2)}&longitude=${f(lng, 2)}" + if (country == "AE") "&method=16" else ""

    /** One Overpass query for [cats] around a point (each category with its own radius); output: tags + centre. */
    fun overpassQuery(lat: Double, lng: Double, cats: Collection<PlaceCategory>): String {
        val at = "${f(lat, 5)},${f(lng, 5)}"
        val parts = cats.sortedBy { it.ordinal }.flatMap { c ->
            val a = "nwr(around:${c.radiusM},$at)"
            when (c) {
                PlaceCategory.HOSPITAL -> listOf("$a[amenity~\"^(hospital|clinic)$\"];")
                PlaceCategory.PHARMACY -> listOf("$a[amenity=pharmacy];")
                PlaceCategory.POLICE -> listOf("$a[amenity=police];")
                PlaceCategory.FIRE -> listOf("$a[amenity=fire_station];")
                PlaceCategory.AED -> listOf("$a[emergency=defibrillator];")
                PlaceCategory.FUEL -> listOf("$a[amenity=fuel];")
                PlaceCategory.ATM -> listOf("$a[amenity=atm];")
                PlaceCategory.SHELTER -> listOf(
                    "$a[emergency=assembly_point];",
                    "$a[amenity=shelter][shelter_type!~\"^(${NearbyParse.NOT_SHELTER.joinToString("|")})$\"];",
                )
                PlaceCategory.MOSQUE -> listOf("$a[amenity=place_of_worship][religion=muslim];")
                PlaceCategory.WATER -> listOf("$a[amenity=drinking_water];")
                PlaceCategory.FOOD -> listOf("$a[amenity~\"^(restaurant|cafe|fast_food)$\"][name];")
                PlaceCategory.GROCERY -> listOf("$a[shop~\"^(supermarket|convenience|greengrocer)$\"];")
                PlaceCategory.MALL -> listOf("$a[shop=mall];")
                PlaceCategory.PARK -> listOf("$a[leisure=park][name];", "$a[natural=beach];")
                PlaceCategory.TRANSIT -> listOf("node(around:${c.radiusM},$at)[railway=station];", "node(around:${c.radiusM},$at)[highway=bus_stop];")
                PlaceCategory.TAXI -> listOf("$a[amenity=taxi];")
                PlaceCategory.PARKING -> listOf("$a[amenity=parking][access!=private];")
                PlaceCategory.EV -> listOf("$a[amenity=charging_station];")
                PlaceCategory.LIBRARY -> listOf("$a[amenity=library];")
                PlaceCategory.SCHOOL -> listOf("$a[amenity~\"^(school|university|college)$\"];")
                PlaceCategory.MUSEUM -> listOf("$a[tourism~\"^(museum|attraction|gallery|viewpoint)$\"];")
                PlaceCategory.HOTEL -> listOf("$a[tourism=hotel];")
                PlaceCategory.CAR_REPAIR -> listOf("$a[shop=car_repair];")
            }
        }
        return "[out:json][timeout:25];(${parts.joinToString("")});out center tags;"
    }
}

/** A parsed RSS channel: its items and the edition Google actually served (from the channel link). */
data class RssFeed(val items: List<NewsItem>, val hl: String?, val gl: String?, val ceid: String?, val language: String?)

object NearbyParse {
    /** amenity=shelter kinds that are not a place to shelter in an emergency (bus stops, sunshades, picnic huts). */
    val NOT_SHELTER = listOf("public_transport", "picnic_shelter", "sun_shelter", "lean_to", "field_shelter", "gazebo", "pavilion")

    const val MAX_NEWS = 20

    // ------------------------------------------------------------------ RSS

    fun rss(xml: String, max: Int = MAX_NEWS): RssFeed {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(StringReader(xml))
        val items = mutableListOf<NewsItem>()
        var channelLink: String? = null
        var language: String? = null
        var inItem = false
        var title = ""; var link = ""; var date = ""; var desc = ""; var source = ""; var sourceUrl: String? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && items.size < max) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "item" -> { inItem = true; title = ""; link = ""; date = ""; desc = ""; source = ""; sourceUrl = null }
                    "title" -> if (inItem) title = p.nextText()
                    "link" -> if (inItem) link = p.nextText() else if (channelLink == null) channelLink = p.nextText()
                    "pubDate" -> if (inItem) date = p.nextText()
                    "description" -> if (inItem) desc = p.nextText()
                    "language" -> if (!inItem && language == null) language = p.nextText()
                    "source" -> if (inItem) { sourceUrl = p.getAttributeValue(null, "url"); source = p.nextText() }
                }
            } else if (ev == XmlPullParser.END_TAG && p.name == "item") {
                inItem = false
                val src = source.trim()
                val t = cleanTitle(title, src)
                val url = LearnParse.httpsUrl(link)
                if (t.isNotBlank() && url != null && items.none { it.title == t }) {
                    items += NewsItem(t, src, url, parseDate(date), LearnParse.stripHtml(desc).take(400), sourceUrl?.let(LearnParse::httpsUrl))
                }
            }
            ev = p.next()
        }
        val q = channelLink?.let { queryOf(it) }.orEmpty()
        return RssFeed(items, q["hl"], q["gl"], q["ceid"], language)
    }

    /** "Headline - Publisher" → "Headline" when the suffix is the item's publisher. */
    fun cleanTitle(title: String, source: String): String {
        val t = LearnParse.stripHtml(title).trim()
        if (source.isNotBlank() && t.endsWith(" - $source")) return t.removeSuffix(" - $source").trim()
        return t
    }

    fun parseDate(s: String): Long? = runCatching {
        ZonedDateTime.parse(s.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrNull()

    private fun queryOf(url: String): Map<String, String> = runCatching {
        URI(url).rawQuery.orEmpty().split('&').mapNotNull { kv ->
            val i = kv.indexOf('='); if (i <= 0) null else kv.substring(0, i) to java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8")
        }.toMap()
    }.getOrDefault(emptyMap())

    // ------------------------------------------------------------------ Overpass

    /** Overpass JSON → places with distance from (lat, lng), nearest first, at most [perCategory] of each kind. */
    fun overpass(
        json: String,
        lat: Double,
        lng: Double,
        lang: String = "en",
        perCategory: Int = 15,
        wanted: Set<PlaceCategory> = PlaceCategory.entries.toSet(),
    ): List<Place> {
        val els = JSONObject(json).optJSONArray("elements") ?: JSONArray()
        val out = mutableListOf<Place>()
        for (i in 0 until els.length()) {
            val e = els.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: continue
            val (cat, kind) = classify(tags, wanted) ?: continue
            val plat = if (e.has("lat")) e.optDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
            val plng = if (e.has("lon")) e.optDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue
            if (plat.isNaN() || plng.isNaN()) continue
            val name = listOf("name:$lang", "name", "name:en", "brand", "operator").firstNotNullOfOrNull { k -> tags.optString(k).trim().takeIf { it.isNotEmpty() } }
            out += Place(
                id = "${e.optString("type")}/${e.optLong("id")}",
                category = cat,
                name = name ?: kind,
                named = name != null,
                kind = kind,
                lat = plat, lng = plng,
                distanceM = Geo.distanceM(lat, lng, plat, plng).toInt(),
                openingHours = tags.optString("opening_hours").trim().takeIf { it.isNotEmpty() }?.take(80),
                phone = phoneOf(tags),
            )
        }
        return sortAndCap(out.distinctBy { it.id }, perCategory)
    }

    /** Nearest first; ties broken by named places first, then name. Keeps the [perCategory] nearest of each kind. */
    fun sortAndCap(places: List<Place>, perCategory: Int = 15): List<Place> =
        places.sortedWith(compareBy<Place> { it.distanceM }.thenBy { !it.named }.thenBy { it.name })
            .groupBy { it.category }.values.flatMap { it.take(perCategory) }
            .sortedWith(compareBy<Place> { it.distanceM }.thenBy { !it.named }.thenBy { it.name })

    /** OSM tags → category and kind label, preferring [wanted] categories; null for things we don't list (e.g. bus shelters). */
    fun classify(t: JSONObject, wanted: Set<PlaceCategory> = PlaceCategory.entries.toSet()): Pair<PlaceCategory, String>? =
        classifyAll(t).firstOrNull { it.first in wanted }

    /** Every category the tags fit, most specific first (a mosque that is also an attraction is a mosque first). */
    fun classifyAll(t: JSONObject): List<Pair<PlaceCategory, String>> {
        val out = mutableListOf<Pair<PlaceCategory, String>>()
        when (t.optString("emergency")) {
            "defibrillator" -> out += PlaceCategory.AED to "Defibrillator (AED)"
            "assembly_point" -> out += PlaceCategory.SHELTER to "Assembly point"
        }
        when (t.optString("amenity")) {
            "hospital" -> out += PlaceCategory.HOSPITAL to "Hospital"
            "clinic", "doctors" -> out += PlaceCategory.HOSPITAL to "Clinic"
            "pharmacy" -> out += PlaceCategory.PHARMACY to "Pharmacy"
            "police" -> out += PlaceCategory.POLICE to "Police"
            "fire_station" -> out += PlaceCategory.FIRE to "Fire station"
            "fuel" -> out += PlaceCategory.FUEL to "Fuel station"
            "atm" -> out += PlaceCategory.ATM to "ATM"
            "shelter" -> if (t.optString("shelter_type") !in NOT_SHELTER) out += PlaceCategory.SHELTER to "Shelter"
            "place_of_worship" -> if (t.optString("religion") == "muslim") out += PlaceCategory.MOSQUE to "Mosque"
            "drinking_water" -> out += PlaceCategory.WATER to "Drinking water"
            "restaurant" -> out += PlaceCategory.FOOD to "Restaurant"
            "cafe" -> out += PlaceCategory.FOOD to "Café"
            "fast_food" -> out += PlaceCategory.FOOD to "Fast food"
            "taxi" -> out += PlaceCategory.TAXI to "Taxi stand"
            "parking" -> out += PlaceCategory.PARKING to "Parking"
            "charging_station" -> out += PlaceCategory.EV to "EV charging"
            "library" -> out += PlaceCategory.LIBRARY to "Library"
            "school" -> out += PlaceCategory.SCHOOL to "School"
            "university" -> out += PlaceCategory.SCHOOL to "University"
            "college" -> out += PlaceCategory.SCHOOL to "College"
        }
        when (t.optString("shop")) {
            "supermarket" -> out += PlaceCategory.GROCERY to "Supermarket"
            "convenience" -> out += PlaceCategory.GROCERY to "Convenience store"
            "greengrocer" -> out += PlaceCategory.GROCERY to "Greengrocer"
            "mall" -> out += PlaceCategory.MALL to "Mall"
            "car_repair" -> out += PlaceCategory.CAR_REPAIR to "Car repair"
        }
        when (t.optString("tourism")) {
            "museum" -> out += PlaceCategory.MUSEUM to "Museum"
            "gallery" -> out += PlaceCategory.MUSEUM to "Gallery"
            "attraction", "viewpoint" -> out += PlaceCategory.MUSEUM to "Attraction"
            "hotel" -> out += PlaceCategory.HOTEL to "Hotel"
        }
        if (t.optString("leisure") == "park") out += PlaceCategory.PARK to "Park"
        if (t.optString("natural") == "beach") out += PlaceCategory.PARK to "Beach"
        if (t.optString("railway") == "station") out += PlaceCategory.TRANSIT to if (t.optString("station") == "subway" || t.optString("subway") == "yes") "Metro station" else "Station"
        if (t.optString("highway") == "bus_stop") out += PlaceCategory.TRANSIT to "Bus stop"
        return out
    }

    /** First dialable number from phone / contact:phone ("+971 4 123; +971 …" → "+971 4 123"). */
    fun phoneOf(t: JSONObject): String? =
        listOf("phone", "contact:phone", "contact:mobile")
            .firstNotNullOfOrNull { k -> t.optString(k).split(';', ',').map { it.trim() }.firstOrNull { it.count(Char::isDigit) >= 3 } }
            ?.filter { it.isDigit() || it == '+' || it == ' ' || it == '-' }?.trim()?.takeIf { it.isNotEmpty() }

    // ------------------------------------------------------------------ conditions

    fun weather(json: String): Weather? {
        val o = JSONObject(json)
        val c = o.optJSONObject("current") ?: return null
        val d = o.optJSONObject("daily")
        fun daily(k: String) = d?.optJSONArray(k)?.optDouble(0)?.takeIf { !it.isNaN() }
        return Weather(
            tempC = c.optDouble("temperature_2m").takeIf { !it.isNaN() } ?: return null,
            feelsC = c.optDouble("apparent_temperature").takeIf { !it.isNaN() } ?: c.optDouble("temperature_2m"),
            humidity = c.optInt("relative_humidity_2m"),
            code = c.optInt("weather_code", -1),
            windKmh = c.optDouble("wind_speed_10m", 0.0),
            maxFeelsC = daily("apparent_temperature_max"),
            uvMax = daily("uv_index_max"),
            isDay = c.optInt("is_day", 1) == 1,
            sunrise = d?.optJSONArray("sunrise")?.optString(0)?.substringAfter('T')?.takeIf { it.length == 5 },
            sunset = d?.optJSONArray("sunset")?.optString(0)?.substringAfter('T')?.takeIf { it.length == 5 },
            uvNow = c.optDouble("uv_index").takeIf { !it.isNaN() },
        )
    }

    fun air(json: String): AirQuality? {
        val c = JSONObject(json).optJSONObject("current") ?: return null
        if (!c.has("us_aqi") || c.isNull("us_aqi")) return null
        fun d(k: String) = c.optDouble(k).takeIf { !it.isNaN() }
        return AirQuality(c.optInt("us_aqi"), d("pm2_5"), d("pm10"), d("dust"))
    }

    /** USGS GeoJSON → quakes of at least [minMag] within [radiusKm] of (lat, lng), nearest first. */
    fun quakes(json: String, lat: Double, lng: Double, radiusKm: Int = Geo.QUAKE_RADIUS_KM, minMag: Double = Geo.QUAKE_MIN_MAG): List<Quake> =
        LearnParse.run { JSONObject(json).optJSONArray("features").objects() }.mapNotNull { f ->
            val p = f.optJSONObject("properties") ?: return@mapNotNull null
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
            val qLng = c.optDouble(0); val qLat = c.optDouble(1)
            val mag = p.optDouble("mag")
            if (qLat.isNaN() || qLng.isNaN() || mag.isNaN() || mag < minMag) return@mapNotNull null
            val km = (Geo.distanceM(lat, lng, qLat, qLng) / 1000).toInt()
            if (km > radiusKm) return@mapNotNull null
            Quake(mag, p.optString("place").trim(), p.optLong("time"), qLat, qLng, km, p.optString("url").ifBlank { null }?.let(LearnParse::httpsUrl))
        }.sortedBy { it.distanceKm }

    /** GeoSearch JSON → (title, distance m, lat, lng), nearest first. */
    fun geoSearch(json: String): List<Triple<String, Int, Pair<Double, Double>>> =
        LearnParse.run { JSONObject(json).optJSONObject("query")?.optJSONArray("geosearch").objects() }.mapNotNull { g ->
            val title = g.optString("title").trim().ifBlank { return@mapNotNull null }
            Triple(title, g.optDouble("dist", 0.0).toInt(), g.optDouble("lat") to g.optDouble("lon"))
        }.sortedBy { it.second }

    private val PRAYERS = listOf("Fajr", "Sunrise", "Dhuhr", "Asr", "Maghrib", "Isha")

    fun prayer(json: String): PrayerTimes? {
        val data = JSONObject(json).optJSONObject("data") ?: return null
        val t = data.optJSONObject("timings") ?: return null
        val times = PRAYERS.mapNotNull { k -> t.optString(k).substringBefore(' ').trim().takeIf { it.matches(Regex("\\d{1,2}:\\d{2}")) }?.let { k to it } }
        if (times.isEmpty()) return null
        val h = data.optJSONObject("date")?.optJSONObject("hijri")
        val hijri = h?.let { "${it.optString("day")} ${it.optJSONObject("month")?.optString("en").orEmpty()} ${it.optString("year")} AH".trim() }.orEmpty()
        val method = data.optJSONObject("meta")?.optJSONObject("method")?.optString("name").orEmpty()
        return PrayerTimes(times, hijri, method)
    }
}
