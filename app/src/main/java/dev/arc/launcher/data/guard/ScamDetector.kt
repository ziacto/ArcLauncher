package dev.arc.launcher.data.guard

import java.net.IDN
import java.util.Locale

/** How worried to be about a message or link. */
enum class ScamLevel { LOW, MEDIUM, HIGH }

/** A message's scam score (0–100) and the plain-language reasons behind it. Holds no message text. */
data class ScamVerdict(val score: Int, val reasons: List<String>) {
    val level: ScamLevel get() = when {
        score >= ScamDetector.HIGH -> ScamLevel.HIGH
        score >= ScamDetector.MEDIUM -> ScamLevel.MEDIUM
        else -> ScamLevel.LOW
    }
    val isScam: Boolean get() = level == ScamLevel.HIGH
}

/**
 * A link's risk. [suspicious] means "warn before opening"; [warning] is the one line to show (null when safe).
 * [host] is the decoded host name, for display ("goes to emiratesnbd-help.top").
 */
data class UrlVerdict(val url: String, val host: String?, val score: Int, val reasons: List<String>) {
    val suspicious: Boolean get() = score >= ScamDetector.URL_WARN
    val warning: String? get() = if (!suspicious) null else
        "Careful: this link looks unsafe. " + reasons.first() + ". Only open it if you trust where it came from."
}

/**
 * On-device scam and spam scoring for message notifications and links. Pure Kotlin (no Android, no network): rules
 * for one-time-code requests, fake bank / parcel / customs / prize / fine messages, urgency and payment pressure, and
 * look-alike or disguised links, in English, Arabic and Urdu, with UAE brands' real domains so a genuine bank SMS is
 * not flagged. Nothing is stored or sent anywhere; callers keep only the score and the reasons.
 *
 * Other features call [checkUrl] before opening a link (Andy's open_url tool, a shared link).
 */
object ScamDetector {
    /** Message score at which Andy warns the user. */
    const val HIGH = 60
    /** Worth a note in the history, not a notification. */
    const val MEDIUM = 35
    /** Link score at which opening it should be confirmed first. */
    const val URL_WARN = 20

    /** A brand scammers imitate, how messages name it, and the only domains that really belong to it. */
    internal class Brand(
        val name: String,
        /** Lower-case phrases matched as whole words in the lower-cased text (Arabic / Urdu names included). */
        val names: List<String>,
        /** Matched case-sensitively, for short acronyms that are ordinary words in lower case ("FAB", "RTA"). */
        val acronyms: List<String> = emptyList(),
        val domains: List<String>,
        /** Substrings that, inside a host name that is not one of [domains], mean a look-alike site. */
        val hostKeys: List<String> = emptyList(),
        /** Government bodies: any *.gov.ae host is genuine too. */
        val gov: Boolean = false,
    )

    internal val BRANDS = listOf(
        Brand("Emirates NBD", listOf("emirates nbd", "emiratesnbd", "enbd", "الإمارات دبي الوطني", "الامارات دبي الوطني"), domains = listOf("emiratesnbd.com", "emiratesnbd.ae", "emiratesislamic.ae"), hostKeys = listOf("emiratesnbd", "enbd")),
        Brand("ADCB", listOf("adcb", "abu dhabi commercial bank", "بنك أبوظبي التجاري", "بنك ابوظبي التجاري"), domains = listOf("adcb.com", "hayah.ae"), hostKeys = listOf("adcb")),
        Brand("FAB", listOf("first abu dhabi bank", "bankfab", "بنك أبوظبي الأول", "بنك ابوظبي الاول"), acronyms = listOf("FAB"), domains = listOf("bankfab.com", "fab.ae"), hostKeys = listOf("bankfab", "fab")),
        Brand("Mashreq", listOf("mashreq", "المشرق"), domains = listOf("mashreq.com", "mashreqbank.com", "mashreqneo.com"), hostKeys = listOf("mashreq")),
        Brand("du", listOf("du telecom", "du customer", "du account", "du bill", "du subscriber", "du mobile", "du reward", "du points", "du.ae", "دو للاتصالات"), domains = listOf("du.ae"), hostKeys = listOf("dutelecom")),
        Brand("Etisalat (e&)", listOf("etisalat", "e&", "eand", "اتصالات"), domains = listOf("etisalat.ae", "eand.com", "eand.ae", "etisalat.com"), hostKeys = listOf("etisalat", "etisalt", "eand")),
        Brand("Emirates Post", listOf("emirates post", "emiratespost", "بريد الإمارات", "بريد الامارات"), domains = listOf("emiratespost.ae", "epg.gov.ae", "emiratespost.com"), hostKeys = listOf("emiratespost", "emirates-post", "empost")),
        Brand("Aramex", listOf("aramex", "أرامكس", "ارامكس"), domains = listOf("aramex.com", "aramex.ae"), hostKeys = listOf("aramex")),
        Brand("RTA", listOf("roads and transport authority", "salik", "هيئة الطرق والمواصلات", "سالك"), acronyms = listOf("RTA"), domains = listOf("rta.ae", "salik.ae"), hostKeys = listOf("rta", "rtadubai", "salik"), gov = true),
        Brand("Police", listOf("dubai police", "abu dhabi police", "sharjah police", "police", "شرطة", "پولیس"), domains = listOf("dubaipolice.gov.ae", "adpolice.gov.ae", "moi.gov.ae"), hostKeys = listOf("dubaipolice", "adpolice", "shjpolice", "uaepolice", "shurta"), gov = true),
        Brand("ICP", listOf("icp", "federal authority for identity", "emirates id", "الهوية الإماراتية", "الهوية والجنسية"), domains = listOf("icp.gov.ae"), gov = true),
        Brand("DEWA", listOf("dewa", "هيئة كهرباء ومياه دبي"), domains = listOf("dewa.gov.ae"), hostKeys = listOf("dewa"), gov = true),
        Brand("DHL", listOf("dhl"), domains = listOf("dhl.com", "dhl.ae", "dhl.de", "dhl.co.uk", "dhl.com.pk"), hostKeys = listOf("dhl")),
        Brand("FedEx", listOf("fedex"), domains = listOf("fedex.com"), hostKeys = listOf("fedex")),
        Brand("Amazon", listOf("amazon"), domains = listOf("amazon.ae", "amazon.com", "amazon.sa", "amazon.eg", "amazon.in", "amazon.co.uk", "amazon.de", "amazon.fr", "amazon.ca", "amazon.com.au", "amazonaws.com", "media-amazon.com", "amzn.to"), hostKeys = listOf("amazon", "amaz0n")),
        Brand("PayPal", listOf("paypal"), domains = listOf("paypal.com", "paypal.me"), hostKeys = listOf("paypal", "paypa1")),
        Brand("Apple", listOf("apple id", "icloud", "apple pay"), domains = listOf("apple.com", "icloud.com", "icloud-content.com", "apple.co"), hostKeys = listOf("appleid", "apple-id", "icloud")),
        Brand("Netflix", listOf("netflix"), domains = listOf("netflix.com", "netflix.net", "nflxvideo.net"), hostKeys = listOf("netflix", "netf1ix")),
        Brand("WhatsApp", listOf("whatsapp"), domains = listOf("whatsapp.com", "whatsapp.net", "wa.me"), hostKeys = listOf("whatsapp")),
        Brand("HBL", listOf("habib bank", "hbl"), domains = listOf("hbl.com"), hostKeys = listOf("hbl")),
        Brand("JazzCash", listOf("jazzcash", "jazz cash", "جاز کیش"), domains = listOf("jazzcash.com.pk"), hostKeys = listOf("jazzcash")),
        Brand("Easypaisa", listOf("easypaisa", "ایزی پیسہ"), domains = listOf("easypaisa.com.pk"), hostKeys = listOf("easypaisa")),
    )

    internal val SHORTENERS = setOf(
        "bit.ly", "bitly.com", "tinyurl.com", "t.co", "goo.gl", "ow.ly", "is.gd", "cutt.ly", "rebrand.ly", "shorturl.at",
        "rb.gy", "t.ly", "tiny.cc", "s.id", "buff.ly", "qrco.de", "v.gd", "shorte.st", "adf.ly", "bl.ink", "short.io",
        "tiny.one", "u.to", "clck.ru", "urlz.fr", "lnkd.in", "surl.li", "tinylink.onl",
    )

    /** Endings that are cheap, rarely used by real banks or couriers, and common in smishing kits. */
    internal val RISKY_TLDS = setOf(
        "top", "xyz", "icu", "click", "buzz", "cyou", "sbs", "cfd", "rest", "monster", "quest", "bond", "lat",
        "tk", "ml", "ga", "cf", "gq", "zip", "mov", "cam",
    )

    /** Endings with plenty of real sites too: a smaller nudge. */
    internal val SOFT_TLDS = setOf("win", "loan", "work", "support", "help", "vip", "life", "shop")

    /** Bare domains in message text are recognised only with these endings (or any two-letter country code). */
    private val COMMON_TLDS = RISKY_TLDS + SOFT_TLDS + setOf(
        "com", "net", "org", "info", "biz", "io", "app", "link", "online", "site", "website", "store", "live", "me",
        "co", "dev", "page", "pro", "club", "tech", "today", "services", "network", "center", "digital", "gov",
    )

    // ------------------------------------------------------------------------------------------------ messages

    private fun rx(p: String) = Regex(p, setOf(RegexOption.IGNORE_CASE))

    /** "share / send / tell … the code" (English), Arabic and Urdu equivalents. Checked against a nearby negation. */
    private val OTP_ASK = listOf(
        rx("""\b(share|send|forward|reply(?: back)? with|tell|give|provide|read out)\b[^.!?\n]{0,40}\b(otp|one[- ]time (?:pass(?:word|code)|code|pin)|verification code|security code|6[- ]digit code|code|pin|cvv|password)\b"""),
        rx("""\b(otp|verification code|code|pin)\b[^.!?\n]{0,30}\b(sent to you by mistake|by mistake|send it back|to us|to me|to this number)\b"""),
        rx("""(أرسل|ارسل|شارك|أعطني|اعطني|زودنا|أرسلي)[^.!؟\n]{0,30}(الرمز|رمز التحقق|الكود|كلمة المرور|الرقم السري|OTP)"""),
        rx("""(کوڈ|پن|او ٹی پی|OTP)[^.!؟۔\n]{0,30}(بتائیں|بتا دیں|بھیجیں|بھیج دیں|شیئر کریں|دے دیں)"""),
    )
    private val NEGATION = rx("""(\bdo not\b|\bdon'?t\b|\bnever\b|\bnot\b|\bno one\b|لا ت|ممنوع|نہ |مت )[^.!?\n]{0,25}$""")

    /** "we will send you a code", "a code has been sent": the sender telling, not asking. */
    private val TELLING = rx("""(\bwe(?:'ll| will| have| just| may)?|\bwill|\bhas been|\bhave been|\bwas|\bbeen|\bto)\s*$""")
    private val INNER_NEGATION = rx("""\b(do not|don'?t|never|not)\b|لا ت| نہ | مت """)

    private class Rule(val reason: String, val weight: Int, val patterns: List<Regex>)

    private val RULES = listOf(
        Rule("Says your account or card is blocked or must be verified", 20, listOf(
            rx("""\b(account|card|wallet|profile|sim|number|emirates id)\b[^.!?\n]{0,30}\b(suspended|blocked|locked|frozen|deactivated|disabled|restricted|on hold|will be (?:closed|blocked|suspended))"""),
            rx("""\b(verify|update|confirm|reactivate|unlock|re-?activate)\b[^.!?\n]{0,25}\b(your )?(account|identity|details|kyc|emirates id|card|information|banking)"""),
            rx("""(تم )?(تعليق|إيقاف|ايقاف|حظر|تجميد|قفل)[^.!؟\n]{0,20}(حسابك|بطاقتك|الحساب|البطاقة)"""),
            rx("""(تحديث|تأكيد|تفعيل)[^.!؟\n]{0,15}(بياناتك|معلوماتك|حسابك|الهوية)"""),
            rx("""(اکاؤنٹ|اکاونٹ|کارڈ|سم)[^.!؟۔\n]{0,25}(بند|معطل|بلاک|معطّل)"""),
        )),
        Rule("Claims a parcel is held or needs a fee", 20, listOf(
            rx("""\b(parcel|package|shipment|delivery|consignment|courier)\b[^.!?\n]{0,50}\b(on hold|held|pending|suspended|failed|unsuccessful|could not be delivered|undeliverable|returned|incomplete address|address (?:is )?incomplete|re-?delivery|customs)"""),
            rx("""\b(customs|redelivery|delivery|shipping)\s+(fee|charge|duty|duties|payment)"""),
            rx("""(طرد|طردك|شحنة|شحنتك|الشحنة)[^.!؟\n]{0,30}(معلق|معلقة|متوقف|متوقفة|محتجز|محتجزة|لم يتم|إعادة|رسوم|الجمارك)"""),
            rx("""رسوم (جمركية|الجمارك|التوصيل|الشحن)"""),
            rx("""(پارسل|پیکج|شپمنٹ)[^.!؟۔\n]{0,30}(روک|کسٹم|فیس|ڈیلیوری)"""),
        )),
        Rule("Promises a prize, lottery or reward", 25, listOf(
            rx("""\b(congratulations?|congrats)\b[^.!?\n]{0,40}\b(won|winner|selected|prize|reward|lucky)"""),
            rx("""\byou(?:'ve| have)? (?:been )?(won|selected|chosen)\b"""),
            rx("""\b(lottery|jackpot|lucky draw|cash prize|claim your (?:prize|reward|gift)|free gift card)\b"""),
            rx("""(مبروك|تهانينا)[^.!؟\n]{0,40}(ربحت|فزت|جائزة|الفائز|اختيارك)"""),
            rx("""(لقد )?(ربحت|فزت) (ب|جائزة)|جائزة نقدية|السحب"""),
            rx("""(مبارک|مبارکباد)[^.!؟۔\n]{0,40}(جیت|انعام)|انعام (جیتا|حاصل)|لکی ڈرا"""),
        )),
        Rule("Mentions an unpaid fine or penalty", 15, listOf(
            rx("""\b(unpaid|outstanding|pending|overdue)\b[^.!?\n]{0,25}\b(fine|fines|violation|penalty|toll|salik|bill)"""),
            rx("""\b(traffic|parking|salik)\b[^.!?\n]{0,15}\b(fine|violation|penalty)"""),
            rx("""مخالف(ة|ات)[^.!؟\n]{0,25}(غير مدفوعة|مرورية|ادفع|سداد)"""),
            rx("""(چالان|جرمانہ)"""),
        )),
        Rule("Pressures you to act fast", 10, listOf(
            rx("""\b(urgent|urgently|immediately|right away|act now|asap|final notice|last (?:warning|chance|reminder)|within (?:\d+|twenty[- ]four) ?(?:hours|hrs|h|minutes)|today only|expires? (?:today|soon|in)|will be (?:deleted|terminated|cancelled))\b"""),
            rx("""(عاجل|فوراً|فورا|حالاً|حالا|خلال \d+ ساعة|خلال ٢٤ ساعة|آخر فرصة|تحذير نهائي)"""),
            rx("""(فوری|فوراً|ابھی|آخری موقع|\d+ گھنٹے کے اندر)"""),
        )),
        Rule("Asks you to pay or send money", 15, listOf(
            rx("""\b(pay|payment of|settle|transfer|send)\b[^.!?\n]{0,25}\b(fee|fine|aed|dhs?|dirhams?|usd|\$|rs\.?|pkr|amount|now|here|online|via the link)"""),
            rx("""\b(gift ?cards?|itunes cards?|google play cards?|bitcoin|usdt|crypto wallet|western union|moneygram)\b"""),
            rx("""(ادفع|سدد|حوّل|حول)[^.!؟\n]{0,25}(درهم|دراهم|الرسوم|المبلغ|الآن|الان|عبر الرابط)"""),
            rx("""(ادائیگی|ادا کریں|رقم بھیجیں|فیس ادا)"""),
        )),
        Rule("Tells you to tap a link or log in", 10, listOf(
            rx("""\b(click|tap|visit|open|log ?in|sign ?in)\b[^.!?\n]{0,20}\b(link|here|below|url|website|portal)\b"""),
            rx("""(اضغط|انقر|ادخل|افتح)[^.!؟\n]{0,15}(الرابط|هنا)"""),
            rx("""(لنک|لنک پر کلک|یہاں کلک)"""),
        )),
    )

    /**
     * Scores one message. [title] is the notification title (often the sender); [text] its body. Returns the score
     * and reasons only, worded generically (no names, numbers or addresses from the message), so they can be kept.
     */
    fun analyze(text: String, title: String = ""): ScamVerdict {
        val raw = (title.trim() + "\n" + text.trim()).take(MAX_CHARS)
        val lower = raw.lowercase(Locale.ROOT)
        val reasons = LinkedHashMap<String, Int>()
        fun add(reason: String, w: Int) { reasons[reason] = maxOf(reasons[reason] ?: 0, w) }

        if (asksForCode(lower)) add("Asks you to share a one-time code or PIN — real banks never do", 45)

        var categories = 0
        for (rule in RULES) if (rule.patterns.any { it.containsMatchIn(lower) }) { add(rule.reason, rule.weight); categories++ }

        val brands = brandsIn(raw, lower)
        val urls = extractUrls(raw)
        var linkRisk = 0
        val hosts = ArrayList<String>()
        urls.forEach { u ->
            val (host, found) = scoreUrl(u, detail = false)
            found.forEach { (r, w) -> add(r, w) }
            linkRisk = maxOf(linkRisk, found.values.sum())
            host?.let(hosts::add)
        }
        // A brand named in the text but a link elsewhere: the core of bank / courier smishing. Stronger with a pitch.
        brands.forEach { b ->
            if (hosts.none { h -> !isOfficial(b, h) }) return@forEach
            if (hosts.any { isOfficial(b, it) } && linkRisk == 0) return@forEach
            add("Mentions ${b.name}, but the link doesn't go to ${b.name}'s real website", if (categories > 0 || linkRisk > 0) 35 else 15)
        }
        // A brand named with no link at all, together with a scam pattern: someone posing as the brand.
        if (urls.isEmpty() && brands.isNotEmpty() && categories > 0 && reasons.keys.any { it.startsWith("Asks you to share") || it.startsWith("Says your account") || it.startsWith("Claims a parcel") }) {
            add("Claims to be ${brands.first().name}", 10)
        }
        // A pitch plus a link is the classic smishing shape.
        if (urls.isNotEmpty() && categories >= 1) add("Pushes a link along with the request", 10)

        val score = reasons.values.sum().coerceIn(0, 100)
        val ordered = reasons.entries.filter { it.value > 0 || score >= MEDIUM }.sortedByDescending { it.value }.map { it.key }
        return ScamVerdict(score, ordered.take(MAX_REASONS))
    }

    private fun asksForCode(lower: String): Boolean = OTP_ASK.any { r ->
        r.findAll(lower).any { m ->
            val before = lower.substring(maxOf(0, m.range.first - 30), m.range.first)
            !NEGATION.containsMatchIn(before) && !TELLING.containsMatchIn(before) && !INNER_NEGATION.containsMatchIn(m.value) &&
                !Regex("""^\S+(?: it)? (?:you|to you)\b""").containsMatchIn(m.value)
        }
    }

    internal fun brandsIn(raw: String, lower: String): List<Brand> = BRANDS.filter { b ->
        b.names.any { n -> containsWord(lower, n) } || b.acronyms.any { a -> Regex("""(?<![A-Za-z])${Regex.escape(a)}(?![A-Za-z])""").containsMatchIn(raw) }
    }

    /** Whole-word match that also works for Arabic and Urdu (no \b there) and names with symbols ("e&", "du.ae"). */
    private fun containsWord(text: String, word: String): Boolean {
        var i = text.indexOf(word)
        while (i >= 0) {
            val before = text.getOrNull(i - 1)
            val after = text.getOrNull(i + word.length)
            if ((before == null || !before.isLetterOrDigit()) && (after == null || !after.isLetterOrDigit())) return true
            i = text.indexOf(word, i + 1)
        }
        return false
    }

    // ------------------------------------------------------------------------------------------------ links

    private val URL_RX = Regex(
        """(?i)\b((?:https?://|www\.)[^\s<>"'،]+|(?:[a-z0-9¡-￿](?:[a-z0-9¡-￿-]{0,61}[a-z0-9¡-￿])?\.)+[a-z¡-￿]{2,24}(?::\d{2,5})?(?:/[^\s<>"'،]*)?|(?:\d{1,3}\.){3}\d{1,3}(?::\d{2,5})?/[^\s<>"'،]*)""",
    )

    /** Links in [text]: explicit http(s)/www links, bare IP links with a path, and bare domains with a known ending. */
    fun extractUrls(text: String): List<String> = URL_RX.findAll(text).map { it.value.trimEnd('.', ',', ')', '!', '?', ';', ':', '»', '"') }
        .filter { u ->
            val l = u.lowercase(Locale.ROOT)
            if (l.startsWith("http") || l.startsWith("www.") || IP_HOST.matches(hostOf(u) ?: "")) return@filter true
            if ('@' in u.substringBefore('/')) return@filter false // an e-mail address
            val tld = (hostOf(u) ?: return@filter false).substringAfterLast('.')
            tld in COMMON_TLDS || (tld.length == 2 && tld.all { it in 'a'..'z' })
        }
        .distinct().take(5).toList()

    private val IP_HOST = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    /** The host of [url] (lower case, port and user info removed), or null when it has none. */
    fun hostOf(url: String): String? {
        var s = url.trim()
        val scheme = s.indexOf("://")
        if (scheme in 1..10) s = s.substring(scheme + 3)
        s = s.substringBefore('/').substringBefore('?').substringBefore('#')
        s = s.substringAfterLast('@').substringBefore(':').trimEnd('.')
        return s.lowercase(Locale.ROOT).ifBlank { null }
    }

    /**
     * Whether a link looks unsafe to open: disguised (punycode, look-alike letters, user-info trick), a bare IP, a
     * link shortener, a cheap risky ending, a brand's name on a site that isn't the brand's, or a non-web scheme.
     */
    fun checkUrl(url: String): UrlVerdict {
        val (host, reasons) = scoreUrl(url)
        return UrlVerdict(url.trim(), host, reasons.values.sum().coerceIn(0, 100), reasons.entries.sortedByDescending { it.value }.map { it.key })
    }

    /** The decoded host and each risk found with its weight. */
    private fun scoreUrl(url: String, detail: Boolean = true): Pair<String?, Map<String, Int>> {
        val u = url.trim()
        val lower = u.lowercase(Locale.ROOT)
        val reasons = LinkedHashMap<String, Int>()
        fun add(r: String, w: Int) { reasons[r] = maxOf(reasons[r] ?: 0, w) }

        val scheme = Regex("""^([a-z][a-z0-9+.-]{1,15}):""").find(lower)?.groupValues?.get(1).orEmpty()
        if (scheme in setOf("javascript", "data", "intent", "file", "content", "vbscript")) {
            add("It's a $scheme: link, not a web page", 60)
            return null to reasons
        }
        val asciiHost = hostOf(u) ?: return null to reasons
        val authority = u.substringAfter("://").substringBefore('/')
        if ('@' in authority) add("The address hides its real destination after an @ sign", 35)

        val unicodeHost = runCatching { IDN.toUnicode(asciiHost, IDN.ALLOW_UNASSIGNED) }.getOrDefault(asciiHost).lowercase(Locale.ROOT)
        val punycode = asciiHost.split('.').any { it.startsWith("xn--") }
        val nonAscii = unicodeHost.any { it.code > 127 }
        if (punycode || nonAscii) add("The web address uses look-alike letters" + if (detail) " ($unicodeHost)" else "", 35)

        if (IP_HOST.matches(asciiHost)) add("The link goes to a bare number address, not a named website", 35)

        val registered = registeredDomain(asciiHost)
        if (registered in SHORTENERS || asciiHost in SHORTENERS) add("It's a short link that hides where it really goes", 25)

        val tld = asciiHost.substringAfterLast('.')
        if (tld in RISKY_TLDS) add("The address ends in .$tld, common for throwaway scam sites", 20)
        else if (tld in SOFT_TLDS) add("The address ends in .$tld, often used by scam sites", 10)

        // A brand's name inside someone else's domain: emiratesnbd-verify.top, aramex.ae-pay.com, paypa1.com …
        val folded = fold(ascii(unicodeHost))
        val tokens = folded.split('.', '-')
        BRANDS.firstOrNull { b -> !isOfficial(b, asciiHost) && b.hostKeys.any { k -> (k.length >= 5 && fold(k) in folded) || fold(k) in tokens } }?.let { b ->
            add("Looks like ${b.name}'s website but isn't" + if (detail) " (${registered ?: asciiHost})" else "", 40)
        }

        if (asciiHost.count { it == '-' } >= 3 || asciiHost.count { it == '.' } >= 4) add("The web address is unusually long and patched together", 10)
        if (lower.startsWith("http://") && reasons.isNotEmpty()) add("The link isn't encrypted (http)", 5)
        return unicodeHost to reasons
    }

    /** True when [host] is one of [b]'s own domains (or a subdomain of one), or any *.gov.ae for a government body. */
    internal fun isOfficial(b: Brand, host: String): Boolean =
        b.domains.any { host == it || host.endsWith(".$it") } || (b.gov && host.endsWith(".gov.ae"))

    private val SECOND_LEVEL = setOf("com", "co", "gov", "ac", "net", "org", "edu", "sch", "mil")

    /** "secure.emiratesnbd.com" → "emiratesnbd.com"; "x.y.com.pk" → "y.com.pk". */
    internal fun registeredDomain(host: String): String? {
        val parts = host.split('.').filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val n = if (parts.size >= 3 && parts[parts.size - 2] in SECOND_LEVEL && parts.last().length == 2) 3 else 2
        return parts.takeLast(n).joinToString(".")
    }

    /** Look-alike digits folded to letters, so "paypa1" and "amaz0n" match their brands. */
    private fun fold(s: String) = s.map { when (it) { '0' -> 'o'; '1' -> 'l'; '3' -> 'e'; '5' -> 's'; '@' -> 'a'; else -> it } }.joinToString("")

    /** Cyrillic and Greek letters that look Latin, mapped back (а→a, е→e, о→o …). */
    private fun ascii(s: String) = s.map { CONFUSABLE[it] ?: it }.joinToString("")

    private val CONFUSABLE = mapOf(
        'а' to 'a', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'х' to 'x', 'у' to 'y', 'і' to 'i', 'ј' to 'j', 'ѕ' to 's',
        'ԁ' to 'd', 'ɡ' to 'g', 'һ' to 'h', 'ӏ' to 'l', 'ո' to 'n', 'ν' to 'v', 'α' to 'a', 'ο' to 'o', 'ρ' to 'p', 'τ' to 't',
    )

    private const val MAX_CHARS = 4_000
    private const val MAX_REASONS = 4
}
