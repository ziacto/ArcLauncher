package dev.arc.launcher.data

import android.content.ComponentName
import android.os.UserHandle
import java.text.Normalizer
import java.util.Locale

data class AppInfo(
    val key: String,
    val label: String,
    val component: ComponentName,
    val user: UserHandle,
    val isWork: Boolean,
) {
    val searchLabel: String = AppSearch.normalize(label)
    val initials: String = searchLabel.split(AppSearch.separators)
        .filter { it.isNotEmpty() }
        .joinToString("") { it.first().toString() }

    /** Rail bucket: A–Z, or '#' for anything else. */
    val letter: Char = searchLabel.firstOrNull { it.isLetterOrDigit() }
        ?.uppercaseChar()
        ?.takeIf { it in 'A'..'Z' } ?: '#'
}

object AppSearch {
    private val marks = "\\p{Mn}+".toRegex()
    val separators = "[^\\p{L}\\p{N}]+".toRegex()

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase(Locale.ROOT)

    /**
     * Name matches first, then apps found by what they're for ("bank", "music", "photo editor"),
     * without duplicates.
     */
    fun rank(apps: List<AppInfo>, query: String): List<AppInfo> {
        val lexical = lexical(apps, query)
        if (query.isBlank()) return lexical
        val seen = lexical.mapTo(HashSet()) { it.key }
        return lexical + dev.arc.launcher.data.ai.SemanticSearch.rank(apps, query).filter { seen.add(it.key) }
    }

    /** Ranked name match: prefix > word prefix > initials > substring > fuzzy subsequence. Stable, so ties stay alphabetical. */
    fun lexical(apps: List<AppInfo>, query: String): List<AppInfo> {
        val q = normalize(query).trim()
        if (q.isEmpty()) return apps
        return apps.mapNotNull { app ->
            val s = app.searchLabel
            val score = when {
                s.startsWith(q) -> 0
                s.split(separators).any { it.startsWith(q) } -> 1
                app.initials.startsWith(q) -> 2
                s.contains(q) -> 3
                q.length >= 3 && isSubsequence(q, s) -> 4
                else -> return@mapNotNull null
            }
            score to app
        }.sortedBy { it.first }.map { it.second }
    }

    private fun isSubsequence(q: String, s: String): Boolean {
        var i = 0
        for (ch in s) if (i < q.length && ch == q[i]) i++
        return i == q.length
    }
}
