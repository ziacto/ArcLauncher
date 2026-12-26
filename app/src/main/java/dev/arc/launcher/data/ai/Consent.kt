package dev.arc.launcher.data.ai

import android.content.Context

/**
 * The disclosures shown before a sensitive step. [version] is bumped whenever the wording changes in substance, which
 * asks again; [remembered] kinds are asked once per version, the others are a short explainer shown every time the
 * user is about to grant the permission (until it is granted, the button that asks goes away).
 */
enum class ConsentKind(val key: String, val version: Int, val remembered: Boolean) {
    /** Before every jump to Settings › Accessibility (Play: prominent disclosure, separate from data disclosures). */
    ACCESSIBILITY("accessibility", 2, true), // v2: guide mode (Andy points, the user taps)
    /** Before the first AI provider connection: what is sent, to whom, and when. */
    AI_DATA("ai_data", 1, true),
    /** Before Settings › Notification access. */
    NOTIFICATION_ACCESS("notification_access", 1, false),
    /** Before the calendar permission prompt. */
    CALENDAR("calendar", 1, false),
    /** Before the contacts permission prompt (the arc's Contacts mode, first tap on the phone wedge). */
    CONTACTS("contacts", 1, false),
    /** Before the call permission prompt (first tap on a contact); declining uses the dialer instead. */
    CALL_PHONE("call_phone", 1, false),
}

/** Which disclosures the user agreed to, per version. On this phone only (excluded from backup and transfer). */
class ConsentStore(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isAccepted(kind: ConsentKind): Boolean = kind.remembered && sp.getInt(kind.key, 0) >= kind.version

    fun accept(kind: ConsentKind) {
        if (kind.remembered) sp.edit().putInt(kind.key, kind.version).apply()
    }

    /** Withdraws an agreement: the disclosure shows again next time. */
    fun revoke(kind: ConsentKind) { sp.edit().remove(kind.key).apply() }

    companion object {
        const val FILE = "arc_consent"
    }
}
