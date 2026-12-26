package dev.arc.launcher.data.emergency

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

data class EmergencyContact(val name: String, val number: String)

/** Builds the "I need help" message and the SMS draft. Nothing here sends anything: the user taps send. */
object EmergencySms {
    const val HELP = "I need help."

    fun mapsLink(lat: Double, lng: Double): String =
        String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", lat, lng)

    fun body(lat: Double?, lng: Double?): String =
        if (lat != null && lng != null) "$HELP My location: ${mapsLink(lat, lng)}" else HELP

    /** Keeps what a dialer understands: digits, a leading +, * and #. */
    fun cleanNumber(raw: String): String {
        val trimmed = raw.trim()
        val digits = trimmed.filter { it.isDigit() || it == '*' || it == '#' }
        return if (trimmed.startsWith("+")) "+$digits" else digits
    }

    /** "smsto:+9715…;+9715…" (";" is the separator Android's messaging apps accept for several recipients). */
    fun smsUri(numbers: List<String>): String =
        "smsto:" + numbers.map(::cleanNumber).filter { it.isNotEmpty() }.distinct().joinToString(";")

    /** An SMS draft opened in the messaging app, recipients and text filled in. Never sends by itself. */
    fun draftIntent(numbers: List<String>, body: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse(smsUri(numbers)))
            .putExtra("sms_body", body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The dialer with [number] typed in; the user presses call. */
    fun dialIntent(number: String): Intent =
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(cleanNumber(number)))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/**
 * Up to [MAX] emergency contacts, picked with the system contact picker (a per-item grant, so no READ_CONTACTS),
 * kept in this app's own preferences.
 */
class EmergencyContacts(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("emergency", Context.MODE_PRIVATE)
    private val _list = MutableStateFlow(decode(sp.getString(KEY, null)))
    val list: StateFlow<List<EmergencyContact>> = _list

    fun add(c: EmergencyContact): Boolean {
        val cur = _list.value
        if (cur.size >= MAX || cur.any { EmergencySms.cleanNumber(it.number) == EmergencySms.cleanNumber(c.number) }) return false
        save(cur + c)
        return true
    }

    fun remove(c: EmergencyContact) = save(_list.value - c)

    private fun save(l: List<EmergencyContact>) {
        _list.value = l
        sp.edit { putString(KEY, encode(l)) }
    }

    companion object {
        const val MAX = 3
        private const val KEY = "contacts"

        fun encode(l: List<EmergencyContact>) = l.joinToString("\n") { "${it.name.replace('\t', ' ').replace('\n', ' ')}\t${it.number}" }

        fun decode(s: String?): List<EmergencyContact> = s.orEmpty().lines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size == 2 && parts[1].isNotBlank()) EmergencyContact(parts[0], parts[1]) else null
        }.take(MAX)

        /** ACTION_PICK on phone numbers: the result URI is readable once, without READ_CONTACTS. */
        fun pickIntent(): Intent = Intent(Intent.ACTION_PICK).setType(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE)

        /** Reads the name and number from the picker's result URI. */
        fun fromPicked(context: Context, uri: Uri): EmergencyContact? = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
                null, null, null,
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val number = c.getString(0)?.takeIf { it.isNotBlank() } ?: return@use null
                EmergencyContact(c.getString(1)?.takeIf { it.isNotBlank() } ?: number, number)
            }
        }.getOrNull()
    }
}
