package dev.arc.launcher.data.emergency

import android.content.Context
import android.telephony.TelephonyManager
import java.util.Locale

/** One country's emergency numbers. [general] is what the big SOS button dials. */
data class EmergencyNumbers(
    val country: String,
    val general: String,
    val police: String = general,
    val ambulance: String = general,
    val fire: String = general,
) {
    /** Distinct services worth showing as separate buttons (empty when one number covers everything). */
    val services: List<Pair<String, String>>
        get() = if (police == general && ambulance == general && fire == general) emptyList()
        else listOf("Police" to police, "Ambulance" to ambulance, "Fire" to fire)
}

/**
 * A small table of common countries; everything else falls back to 112, which GSM/LTE phones route to the
 * local emergency service in most of the world even without a SIM.
 */
object EmergencyNumberTable {
    const val FALLBACK = "112"

    private val EU_112 = listOf(
        "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE", "GR", "HU", "IT", "LV", "LT", "LU", "MT",
        "NL", "PL", "PT", "RO", "SK", "SI", "ES", "SE", "IS", "NO", "CH", "LI", "TR", "UA", "RU", "KW", "IN", "ID", "KR",
    )

    private val table: Map<String, EmergencyNumbers> = buildMap {
        EU_112.forEach { put(it, EmergencyNumbers(it, "112")) }
        put("KR", EmergencyNumbers("KR", "112", police = "112", ambulance = "119", fire = "119"))
        put("AE", EmergencyNumbers("AE", "999", police = "999", ambulance = "998", fire = "997"))
        put("SA", EmergencyNumbers("SA", "911", police = "999", ambulance = "997", fire = "998"))
        put("QA", EmergencyNumbers("QA", "999"))
        put("BH", EmergencyNumbers("BH", "999"))
        put("OM", EmergencyNumbers("OM", "9999"))
        put("JO", EmergencyNumbers("JO", "911"))
        put("EG", EmergencyNumbers("EG", "122", police = "122", ambulance = "123", fire = "180"))
        put("PK", EmergencyNumbers("PK", "15", police = "15", ambulance = "1122", fire = "16"))
        put("GB", EmergencyNumbers("GB", "999"))
        put("IE", EmergencyNumbers("IE", "112"))
        put("US", EmergencyNumbers("US", "911"))
        put("CA", EmergencyNumbers("CA", "911"))
        put("MX", EmergencyNumbers("MX", "911"))
        put("PH", EmergencyNumbers("PH", "911"))
        put("AU", EmergencyNumbers("AU", "000"))
        put("NZ", EmergencyNumbers("NZ", "111"))
        put("JP", EmergencyNumbers("JP", "119", police = "110", ambulance = "119", fire = "119"))
        put("CN", EmergencyNumbers("CN", "110", police = "110", ambulance = "120", fire = "119"))
        put("SG", EmergencyNumbers("SG", "995", police = "999", ambulance = "995", fire = "995"))
        put("MY", EmergencyNumbers("MY", "999"))
        put("BD", EmergencyNumbers("BD", "999"))
        put("BR", EmergencyNumbers("BR", "190", police = "190", ambulance = "192", fire = "193"))
        put("ZA", EmergencyNumbers("ZA", "112", police = "10111", ambulance = "10177", fire = "10177"))
    }

    /** Numbers for an ISO 3166 alpha-2 country code (any case); 112 for unknown or blank codes. */
    fun forCountry(iso: String?): EmergencyNumbers {
        val code = iso?.trim()?.uppercase(Locale.ROOT).orEmpty()
        return table[code] ?: EmergencyNumbers(code.ifEmpty { "??" }, FALLBACK)
    }

    /** The phone's country: network first (where you are), then the SIM (where it's from), then the locale. */
    fun detectCountry(context: Context): String? {
        val tm = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
        val candidates = listOf(
            runCatching { tm?.networkCountryIso }.getOrNull(),
            runCatching { tm?.simCountryIso }.getOrNull(),
            Locale.getDefault().country,
        )
        return candidates.firstOrNull { !it.isNullOrBlank() && it.length == 2 }?.uppercase(Locale.ROOT)
    }

    fun forDevice(context: Context): EmergencyNumbers = forCountry(detectCountry(context))
}
