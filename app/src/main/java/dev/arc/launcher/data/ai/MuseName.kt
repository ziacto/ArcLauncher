package dev.arc.launcher.data.ai

/** The assistant's name: wake phrase default, UI labels and the system prompt all derive from this. */
const val MUSE_NAME = "Andy"

/** Default wake phrase, e.g. "hey muse". */
val DEFAULT_WAKE_PHRASE = "hey ${MUSE_NAME.lowercase()}"
