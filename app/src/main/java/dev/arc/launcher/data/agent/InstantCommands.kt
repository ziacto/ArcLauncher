package dev.arc.launcher.data.agent

import dev.arc.launcher.data.ai.MUSE_NAME

/**
 * Skydive-style instant voice control: short, unambiguous phone commands ("scroll down", "go back",
 * "open WhatsApp", "again") run straight through the accessibility executor with no model call.
 * Phone questions and switches ("what time is it", "volume up", "torch on", "lock the phone") are answered
 * the same way, as [AgentAction.Device]. Anything longer or less certain returns null and goes to the Muse as usual. The zero-model command
 * idea comes from MiniSkydive (Apache-2.0) and Freefall (MIT); this is ARC's own implementation.
 */
object InstantCommands {
    private val fillerStart = listOf("please", "hey ${MUSE_NAME.lowercase()}", MUSE_NAME.lowercase(), "can you", "could you", "now")
    private val fillerEnd = listOf("please", "now", "for me", "thanks", "thank you")

    private val globals = mapOf(
        "back" to "back", "go back" to "back", "press back" to "back", "previous screen" to "back",
        "home" to "home", "go home" to "home", "home screen" to "home", "go to home screen" to "home", "press home" to "home",
        "recents" to "recents", "recent apps" to "recents", "show recent apps" to "recents", "app switcher" to "recents",
        "notifications" to "notifications", "show notifications" to "notifications", "open notifications" to "notifications",
    )
    /**
     * Phone questions and switches answered on the phone itself ("what time is it", "torch on"). Keys are
     * normalized and without apostrophes. Exact phrases only: anything longer goes to the Muse.
     */
    private val device: Map<String, DeviceCommand> = buildMap {
        fun put(cmd: DeviceCommand, vararg phrases: String) = phrases.forEach { put(it, cmd) }
        put(
            DeviceCommand.TIME, "time", "the time", "whats the time", "what is the time", "what time is it", "tell me the time",
            "current time", "check the time", "what time is it right now",
        )
        put(
            DeviceCommand.DATE, "date", "the date", "whats the date", "what is the date", "whats the date today", "what is the date today",
            "todays date", "whats todays date", "what is todays date", "what day is it", "what day is it today", "what day is today",
            "which day is it", "what date is it", "what date is it today", "whats today", "what is today",
        )
        put(
            DeviceCommand.BATTERY, "battery", "battery level", "battery percentage", "battery status", "how much battery",
            "how much battery do i have", "how much battery is left", "how much battery left", "how much battery have i got",
            "whats my battery", "what is my battery", "whats my battery level", "whats the battery", "whats the battery level",
            "hows my battery", "how is my battery", "check battery", "check the battery", "check my battery",
        )
        put(
            DeviceCommand.VOLUME_UP, "volume up", "turn up the volume", "turn the volume up", "increase the volume", "increase volume",
            "raise the volume", "raise volume", "louder", "make it louder",
        )
        put(
            DeviceCommand.VOLUME_DOWN, "volume down", "turn down the volume", "turn the volume down", "decrease the volume",
            "decrease volume", "lower the volume", "lower volume", "quieter", "softer", "make it quieter",
        )
        put(DeviceCommand.MUTE, "mute", "mute the phone", "mute the volume", "mute volume", "mute sound", "mute the sound", "mute media")
        put(DeviceCommand.UNMUTE, "unmute", "unmute the phone", "unmute the volume", "unmute volume", "unmute sound", "unmute the sound", "unmute media")
        put(
            DeviceCommand.BRIGHTNESS, "brightness", "brightness up", "brightness down", "increase brightness", "increase the brightness",
            "decrease brightness", "decrease the brightness", "turn up the brightness", "turn the brightness up",
            "turn down the brightness", "turn the brightness down", "lower the brightness", "change the brightness",
            "change brightness", "adjust the brightness", "adjust brightness", "brighter", "dimmer", "make the screen brighter",
            "make the screen dimmer", "dim the screen",
        )
        put(
            DeviceCommand.WIFI, "wifi", "wi fi", "open wifi", "open wi fi", "wifi settings", "wi fi settings", "open wifi settings",
            "open wi fi settings", "show wifi", "show wi fi", "show wifi settings",
        )
        put(DeviceCommand.BLUETOOTH, "bluetooth", "open bluetooth", "bluetooth settings", "open bluetooth settings", "show bluetooth", "show bluetooth settings")
        put(
            DeviceCommand.SCREENSHOT, "screenshot", "screen shot", "take a screenshot", "take screenshot", "take a screen shot",
            "take screen shot", "capture the screen", "capture screen", "grab a screenshot",
        )
        put(DeviceCommand.LOCK, "lock", "lock the phone", "lock phone", "lock my phone", "lock the screen", "lock screen", "lock the device")
    }

    private val torch = listOf(
        Regex("^(?:turn|switch|put) (on|off) (?:the |my )?(?:flashlight|flash light|torch)$"),
        Regex("^(?:turn|switch|put) (?:the |my )?(?:flashlight|flash light|torch) (on|off)$"),
        Regex("^(?:the )?(?:flashlight|flash light|torch) (on|off)$"),
    )

    /** Repeating these with "again"/"more" makes sense; repeating "lock" or "screenshot" doesn't. */
    private val repeatable = setOf(DeviceCommand.VOLUME_UP, DeviceCommand.VOLUME_DOWN)

    private val repeat = setOf("again", "more", "a little more", "a bit more", "keep going", "once more", "do it again", "keep scrolling")

    /**
     * The action [transcript] asks for, or null when it isn't an instant command. [last] is the previous
     * instant action, so "again"/"more" can repeat a scroll.
     */
    fun parse(transcript: String, last: AgentAction? = null): AgentAction? {
        val t = normalize(transcript)
        if (t.isEmpty()) return null
        scrollDirection(t)?.let { return AgentAction.Scroll(null, it, "Scroll $it") }
        globals[t]?.let { return AgentAction.Global(it, label(it)) }
        deviceCommand(t)?.let { return AgentAction.Device(it, it.label) }
        if (t in repeat) return (last as? AgentAction.Scroll) ?: (last as? AgentAction.Device)?.takeIf { it.command in repeatable }
        val name = Regex("^(?:open|launch|start) (?:the |my )?(.+?)(?: app)?$").matchEntire(t)?.groupValues?.get(1) ?: return null
        // "open WhatsApp and message Sara" is a task, not a launch: leave it to the Muse.
        if (name.split(' ').size > 3 || Regex("\\b(and|then|to|with|so)\\b").containsMatchIn(name)) return null
        return AgentAction.OpenApp(name, "Open $name")
    }

    private fun deviceCommand(t: String): DeviceCommand? {
        device[t.replace("'", "")]?.let { return it }
        val on = torch.firstNotNullOfOrNull { it.matchEntire(t) }?.groupValues?.get(1) ?: return null
        return if (on == "on") DeviceCommand.TORCH_ON else DeviceCommand.TORCH_OFF
    }

    private fun scrollDirection(t: String): String? {
        val m = Regex("^(?:scroll|go|page|move) (up|down|left|right)(?: a bit| a little)?$").matchEntire(t) ?: return null
        return m.groupValues[1]
    }

    private fun label(global: String) = when (global) {
        "back" -> "Go back"
        "home" -> "Go home"
        "recents" -> "Show recent apps"
        else -> "Show notifications"
    }

    internal fun normalize(s: String): String =
        stripFillers(s.lowercase().replace(Regex("[^a-z0-9' ]"), " ").replace(Regex("\\s+"), " ").trim())

    private val callVerb = Regex("^(?:call|phone|ring|give) (?:up )?(.+?)(?: (?:a call|a ring|up|on (?:his|her|their|the) (?:mobile|phone|cell)))?$")
    /** Words after "call" that are not a contact: pronouns, services, and emergencies (those go to the dialer the user taps). */
    private val notAContact = setOf(
        "me", "it", "this", "that", "them", "him", "her", "us", "you", "back", "someone", "somebody", "anyone", "nobody",
        "a taxi", "a cab", "an uber", "an ambulance", "ambulance", "the police", "police", "the fire brigade", "fire brigade",
        "emergency", "emergency services", "help", "for help", "911", "999", "112", "this number", "that number",
    )

    /**
     * "call Zia", "phone mum", "ring Sara Khan": the name a rule-parsed voice call is for, or null. Letters in any script
     * are kept (names are not only A–Z). On-device only: the name is resolved against the phone's contacts and never
     * goes to the AI (data/contacts/VoiceCall.kt). "call me Bob", "call 911", "call and say…" are not calls by name.
     */
    fun callName(transcript: String): String? {
        val t = stripFillers(transcript.lowercase().replace(Regex("[^\\p{L}\\p{N}' ]"), " ").replace(Regex("\\s+"), " ").trim())
        val m = callVerb.matchEntire(t) ?: return null
        if (t.startsWith("give ") && !t.contains(" a call") && !t.contains(" a ring")) return null
        var name = m.groupValues[1].removeSuffix(" a call").removeSuffix(" a ring").trim()
        name = name.removePrefix("my ").trim()
        if (name.isEmpty() || name in notAContact || name.startsWith("me ") || name.startsWith("number")) return null
        if (name.split(' ').size > 4 || Regex("\\b(and|then|to|about|saying|tell|that|if|when)\\b").containsMatchIn(name)) return null
        if (name.any { it.isDigit() }) return null
        return name
    }

    private fun stripFillers(input: String): String {
        var t = input
        var changed = true
        while (changed) {
            changed = false
            fillerStart.firstOrNull { t.startsWith("$it ") }?.let { t = t.removePrefix("$it ").trim(); changed = true }
            fillerEnd.firstOrNull { t.endsWith(" $it") }?.let { t = t.removeSuffix(" $it").trim(); changed = true }
        }
        return t
    }
}

/**
 * Something the phone answers or switches by itself, with no screen taps and no model call. Carried by
 * [AgentAction.Device] so instant commands keep one type; [DirectActions.device] carries it out.
 */
enum class DeviceCommand(val label: String) {
    TIME("Time"), DATE("Date"), BATTERY("Battery"),
    VOLUME_UP("Volume up"), VOLUME_DOWN("Volume down"), MUTE("Mute"), UNMUTE("Unmute"),
    TORCH_ON("Flashlight on"), TORCH_OFF("Flashlight off"), BRIGHTNESS("Brightness"),
    WIFI("Wi-Fi"), BLUETOOTH("Bluetooth"), SCREENSHOT("Screenshot"), LOCK("Lock the phone"),
}
