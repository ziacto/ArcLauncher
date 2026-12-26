package dev.arc.launcher.data.contacts

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.runtime.Immutable
import dev.arc.launcher.data.AppSearch
import java.text.Collator

/**
 * One contact on the arc (Contacts mode). Read from the phone's contacts provider, on this phone only: nothing here is
 * ever sent to the AI or anywhere else (see docs/PLAY_POLICY.md, Data safety: Contacts).
 */
@Immutable
data class Contact(
    val id: Long,
    val lookupKey: String,
    val name: String,
    val starred: Boolean,
    /** The provider's thumbnail URI, or null for a tinted initial avatar. */
    val photoUri: String? = null,
) {
    /** Arc key: never collides with an app key (those are flattened component names). */
    val key: String = "contact:$id"
    val searchName: String = AppSearch.normalize(name)

    /** Rail bucket: A–Z, or '#' for anything else (as for apps). */
    val letter: Char = searchName.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'

    /** The avatar's initial: the first letter or digit in any script, upper-cased. */
    val initial: String = name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"
}

/** One phone number of a contact. [primary] = the contact's default number (IS_SUPER_PRIMARY / IS_PRIMARY). */
@Immutable
data class PhoneNumber(val number: String, val label: String, val primary: Boolean = false)

/** The arc's contact order and the rail's letters. Pure, so it is unit tested. */
object ContactOrder {
    private fun collator(): Collator = Collator.getInstance().apply { strength = Collator.PRIMARY }

    /**
     * Starred first, then A–Z; each group alphabetical (locale-aware, accents and case ignored), word by word so "Zia Khan"
     * comes before "Ziad" as in a phone book (a collator alone skips the space); ties by id for stability.
     */
    fun sort(list: List<Contact>, collator: Collator = collator()): List<Contact> {
        val words = list.associate { it.id to it.name.trim().split(Regex("\\s+")) }
        return list.sortedWith(
            compareBy<Contact> { !it.starred }
                .then { a, b -> compareWords(words.getValue(a.id), words.getValue(b.id), collator) }
                .thenBy { it.id }
        )
    }

    private fun compareWords(a: List<String>, b: List<String>, collator: Collator): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val r = collator.compare(a[i], b[i])
            if (r != 0) return r
        }
        return a.size.compareTo(b.size)
    }

    /** Letters the rail lights up in Contacts mode. */
    fun letters(sorted: List<Contact>): Set<Char> = sorted.mapTo(HashSet()) { it.letter }

    /**
     * Where the rail jumps for [c]: the first A–Z (not starred) contact under that letter, so the starred group at the
     * top never hijacks a letter; a letter only starred contacts have jumps to the first of those. -1 when none.
     */
    fun indexOfLetter(sorted: List<Contact>, c: Char): Int {
        val plain = sorted.indexOfFirst { !it.starred && it.letter == c }
        return if (plain >= 0) plain else sorted.indexOfFirst { it.letter == c }
    }
}

/** A contact's numbers in chooser order. Pure, so it is unit tested. */
object NumberOrder {
    /** Digits (and a leading +) only: "+971 50-123 4567" and "+971501234567" are the same number. */
    fun normalize(number: String): String {
        val t = number.trim()
        val digits = t.filter { it.isDigit() || it == '*' || it == '#' }
        return if (t.startsWith("+")) "+$digits" else digits
    }

    /**
     * Duplicates (the same number from several accounts) folded into one, keeping a primary flag; then the default
     * number first, then the one used last ([lastUsed]), then the rest in provider order.
     */
    fun sort(numbers: List<PhoneNumber>, lastUsed: String?): List<PhoneNumber> {
        val byKey = LinkedHashMap<String, PhoneNumber>()
        for (n in numbers) {
            val k = normalize(n.number)
            if (k.isEmpty()) continue
            val old = byKey[k]
            byKey[k] = when {
                old == null -> n
                n.primary && !old.primary -> n.copy(label = old.label.ifBlank { n.label })
                else -> old
            }
        }
        val last = lastUsed?.let(::normalize)
        return byKey.values.sortedWith(compareBy<PhoneNumber> { !it.primary }.thenBy { normalize(it.number) != last })
    }

    /** The number a one-tap call (or a voice call) uses without asking: the default, else the last used, else the only one. */
    fun pick(sorted: List<PhoneNumber>, lastUsed: String?): PhoneNumber? {
        sorted.firstOrNull { it.primary }?.let { return it }
        val last = lastUsed?.let(::normalize)
        sorted.firstOrNull { normalize(it.number) == last }?.let { return it }
        return sorted.singleOrNull()
    }
}

/** How a tap on a contact (or "call <name>") reaches the phone. */
enum class CallRoute {
    /** "Call directly from the arc" is on and CALL_PHONE is granted: ACTION_CALL, the call starts at once. */
    CALL,
    /** The default: the dialer with the number filled in; the user presses call. No permission, no prompt. */
    DIAL,
}

/** Call vs dial, and the intents. ACTION_DIAL and ACTION_SENDTO need no permission; only ACTION_CALL needs CALL_PHONE. */
object CallPlanner {
    /** Direct calling is an opt-in ([ContactPrefs.callDirect], default off) and also needs the permission. */
    fun route(direct: Boolean, canCall: Boolean): CallRoute = if (direct && canCall) CallRoute.CALL else CallRoute.DIAL

    private fun tel(number: String) = Uri.parse("tel:" + Uri.encode(NumberOrder.normalize(number)))

    /** Starts the call (needs CALL_PHONE; emergency numbers are routed to the dialer by Android itself). */
    fun callIntent(number: String): Intent = Intent(Intent.ACTION_CALL, tel(number)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The dialer with [number] typed in; the user presses call. No permission. */
    fun dialIntent(number: String): Intent = Intent(Intent.ACTION_DIAL, tel(number)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** A message draft to [number] in the messaging app; nothing is sent by AI Andy (no SMS permission). */
    fun messageIntent(number: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(NumberOrder.normalize(number)))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** wa.me wants the international number as digits only (no +, no leading 00). */
    fun waDigits(number: String): String = NumberOrder.normalize(number).removePrefix("+").filter { it.isDigit() }.let {
        if (it.startsWith("00")) it.drop(2) else it
    }

    /** A WhatsApp chat with [number], in WhatsApp itself ([pkg] = the installed WhatsApp / WhatsApp Business). */
    fun whatsAppIntent(number: String, pkg: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + waDigits(number))).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The contact in the phone's contacts app. */
    fun openContactIntent(c: Contact): Intent =
        Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.getLookupUri(c.id, c.lookupKey)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** WhatsApp packages checked for the long-press menu (declared in the manifest's <queries>). */
    val WHATSAPP = listOf("com.whatsapp", "com.whatsapp.w4b")

    fun installedWhatsApp(context: Context): String? = WHATSAPP.firstOrNull { p ->
        runCatching { context.packageManager.getPackageInfo(p, 0) }.isSuccess
    }
}

/**
 * This phone's small contact-related memory: the last number used per contact, when the call permission was last
 * refused, and whether the contacts prompt was shown. Never backed up (backup_rules / data_extraction_rules).
 */
class ContactPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun lastNumber(c: Contact): String? = sp.getString("last_" + c.lookupKey.ifBlank { c.id.toString() }, null)

    fun setLastNumber(c: Contact, number: String) {
        sp.edit().putString("last_" + c.lookupKey.ifBlank { c.id.toString() }, number).apply()
    }

    /**
     * "Call directly from the arc" (AI & Andy › What Andy can do), off by default: a tap on a contact or "call <name>"
     * opens the dialer with the number filled in. Only that switch asks for CALL_PHONE, after its explainer.
     */
    var callDirect: Boolean
        get() = sp.getBoolean(CALL_DIRECT, false)
        set(v) { sp.edit().putBoolean(CALL_DIRECT, v).apply() }

    /** The contacts permission prompt was shown once (so a later "Allow" may have to go to Settings instead). */
    var contactsAsked: Boolean
        get() = sp.getBoolean(CONTACTS_ASKED, false)
        set(v) { sp.edit().putBoolean(CONTACTS_ASKED, v).apply() }

    companion object {
        const val FILE = "arc_contacts"
        private const val CALL_DIRECT = "call_direct"
        private const val CONTACTS_ASKED = "contacts_asked"
    }
}
