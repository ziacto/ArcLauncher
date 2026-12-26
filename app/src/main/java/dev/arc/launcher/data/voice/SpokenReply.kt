package dev.arc.launcher.data.voice

/** What a short spoken reply means when the Muse is waiting on the user. */
enum class SpokenIntent { YES, NO, STOP, OTHER }

/** Parses the recogniser's transcript for confirmations and stop words; anything else goes to the AI. */
object SpokenReply {
    private val yes = setOf(
        "yes", "yeah", "yep", "yup", "sure", "ok", "okay", "confirm", "confirmed", "do it", "go ahead",
        "send it", "send", "please do", "affirmative", "correct", "right", "of course", "absolutely",
    )
    private val no = setOf(
        "no", "nope", "nah", "don't", "do not", "dont", "negative", "not now", "never mind", "nevermind",
        "don't send", "do not send", "cancel that", "wrong",
    )
    private val stop = setOf("stop", "cancel", "abort", "quiet", "be quiet", "shut up", "enough", "that's enough", "stop it", "hey ${dev.arc.launcher.data.ai.MUSE_NAME.lowercase()} stop")

    private val stopWords = setOf("stop", "cancel", "abort")
    private val noWords = setOf("no", "nope", "nah", "don't", "dont", "not", "never", "wait")

    fun parse(transcript: String): SpokenIntent {
        val t = transcript.lowercase().replace(Regex("[^a-z' ]"), " ").trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return SpokenIntent.OTHER
        // Whole utterance first, then a leading phrase ("yes please send it", "no thanks").
        if (t in stop) return SpokenIntent.STOP
        if (t in no) return SpokenIntent.NO
        if (t in yes) return SpokenIntent.YES
        val words = t.split(' ')
        if (words.size <= 4) {
            // "ok no", "okay don't send", "yeah wait": the refusal wins, wherever it sits.
            if (words.any { it in stopWords }) return SpokenIntent.STOP
            if (words.any { it in noWords }) return SpokenIntent.NO
            for (n in minOf(3, words.size) downTo 1) {
                val head = words.take(n).joinToString(" ")
                if (head in stop) return SpokenIntent.STOP
                if (head in no) return SpokenIntent.NO
                if (head in yes) return SpokenIntent.YES
            }
        }
        return SpokenIntent.OTHER
    }
}
