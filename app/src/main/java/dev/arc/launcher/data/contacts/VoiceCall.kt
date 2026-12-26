package dev.arc.launcher.data.contacts

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dev.arc.launcher.data.AppSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which contact a spoken name means. Pure, so it is unit tested. */
object ContactResolver {
    sealed interface Match {
        data class One(val contact: Contact) : Match
        data class Many(val contacts: List<Contact>) : Match
        data object None : Match
    }

    private fun tokens(s: String) = AppSearch.normalize(s).split(AppSearch.separators).filter { it.isNotEmpty() }

    /** 3 = the whole name, 2 = whole words of it ("zia" in "Zia Khan"), 1 = word starts ("sar kh"), 0 = no match. */
    internal fun score(query: List<String>, c: Contact): Int {
        val name = tokens(c.name)
        if (name.isEmpty() || query.isEmpty()) return 0
        if (name == query) return 3
        if (query.all { it in name }) return 2
        if (query.all { q -> name.any { it.startsWith(q) } }) return 1
        return 0
    }

    /** The best-scoring contacts for [spoken]; a tie between several is broken by a single starred one. */
    fun resolve(spoken: String, contacts: List<Contact>): Match {
        val q = tokens(spoken)
        if (q.isEmpty()) return Match.None
        var best = 0
        val hits = ArrayList<Contact>()
        for (c in contacts) {
            val s = score(q, c)
            if (s == 0 || s < best) continue
            if (s > best) { best = s; hits.clear() }
            hits += c
        }
        return when {
            hits.isEmpty() -> Match.None
            hits.size == 1 -> Match.One(hits[0])
            else -> hits.singleOrNull { it.starred }?.let { Match.One(it) } ?: Match.Many(hits)
        }
    }
}

/**
 * The rule-parsed "call <name>" voice command ([dev.arc.launcher.data.agent.InstantCommands.callName]): resolved on this
 * phone against the contacts provider, then the same route as a tap on the arc: the dialer with the number filled in,
 * or a direct call only when "Call directly from the arc" is on. No model call;
 * neither the name nor any contact data is sent to the AI.
 */
object VoiceCall {
    /** What happened, for the Muse's answer line, and the intent to start (null when nothing is started). */
    data class Result(val line: String, val intent: android.content.Intent? = null)

    /** Pure decision, unit tested: [contacts] already read, [numbersOf] gives a contact's numbers in chooser order. */
    fun plan(
        name: String,
        contacts: List<Contact>,
        numbersOf: (Contact) -> List<PhoneNumber>,
        lastUsed: (Contact) -> String?,
        canCall: Boolean,
    ): Result = when (val m = ContactResolver.resolve(name, contacts)) {
        ContactResolver.Match.None -> Result("I couldn't find \"$name\" in your contacts.")
        is ContactResolver.Match.Many -> Result(
            "I found ${m.contacts.size} contacts called \"$name\": " + m.contacts.take(3).joinToString(", ") { it.name } +
                ". Say the full name.",
        )
        is ContactResolver.Match.One -> {
            val c = m.contact
            val numbers = numbersOf(c)
            val n = NumberOrder.pick(numbers, lastUsed(c)) ?: numbers.firstOrNull()
            when {
                n == null -> Result("${c.name} has no phone number.")
                canCall -> Result("Calling ${c.name}", CallPlanner.callIntent(n.number))
                else -> Result("${c.name}: press call", CallPlanner.dialIntent(n.number))
            }
        }
    }

    /** Reads, resolves and starts the call (or the dialer). Returns the answer line. */
    suspend fun run(context: Context, name: String): String {
        fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        if (!has(Manifest.permission.READ_CONTACTS)) return "To call by name, tap the phone wedge on the home dial and allow contacts."
        if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return "Unlock your phone first, then ask again."
        val prefs = ContactPrefs(context)
        val result = withContext(Dispatchers.IO) {
            val all = runCatching { ContactsRepository.queryContacts(context) }.getOrDefault(emptyList())
            plan(
                name, all,
                numbersOf = { NumberOrder.sort(ContactsRepository.queryNumbers(context, it.id), prefs.lastNumber(it)) },
                lastUsed = prefs::lastNumber,
                canCall = prefs.callDirect && has(Manifest.permission.CALL_PHONE),
            )
        }
        val intent = result.intent ?: return result.line
        return runCatching { context.startActivity(intent); result.line }.getOrElse { "Couldn't open the phone app." }
    }
}
