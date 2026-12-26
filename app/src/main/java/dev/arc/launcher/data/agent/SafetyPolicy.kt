package dev.arc.launcher.data.agent

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Something the agent wants to do, parsed from a model tool call. */
sealed interface AgentAction {
    /** One line for the status pill / guide hint ("Tap Send"). */
    val why: String

    data class Tap(val id: Int, override val why: String) : AgentAction
    data class LongPress(val id: Int, override val why: String) : AgentAction
    data class Type(val id: Int, val text: String, override val why: String) : AgentAction
    data class Scroll(val id: Int?, val direction: String, override val why: String) : AgentAction
    data class Swipe(val x1: Int, val y1: Int, val x2: Int, val y2: Int, override val why: String) : AgentAction
    data class Global(val action: String, override val why: String) : AgentAction // back, home, recents, notifications
    /**
     * [packageName] / [component] (a flattened ComponentName): the app a caller already chose, so the executor opens
     * exactly that one instead of resolving [name] again by label.
     */
    data class OpenApp(val name: String, override val why: String, val packageName: String? = null, val component: String? = null) : AgentAction
    data class Wait(val ms: Long, override val why: String = "Waiting") : AgentAction
    data class Look(override val why: String = "Looking at the screen") : AgentAction
    data class AskUser(val question: String, override val why: String = "Asking you") : AgentAction
    /**
     * Finish. [evidence]: text on screen the model says proves the goal is done (checked locally before a long task is
     * accepted as finished); [success] false = it can't be done (no check needed).
     */
    data class Done(val summary: String, override val why: String = "Done", val evidence: String? = null, val success: Boolean = true) : AgentAction
    /**
     * Draw on a canvas. Exactly one of [shape], [text] or [strokes] (normalized 0..1 of the target box).
     * The runner resolves the box from [targetId] or [rect] and fills [resolved] with screen-pixel strokes.
     */
    data class Draw(
        val targetId: Int?,
        val rect: Box?,
        val shape: String?,
        val text: String?,
        val strokes: List<Stroke>?,
        override val why: String,
        val resolved: List<Stroke> = emptyList(),
    ) : AgentAction
    /** Scroll until an element whose label contains [text] is visible. */
    data class Find(val text: String, val listId: Int?, val direction: String, override val why: String) : AgentAction
    /** A phone question or switch from an instant command (time, volume, torch…); never touches the app in front. */
    data class Device(val command: DeviceCommand, override val why: String) : AgentAction
    /** Declare or update the short plan. */
    data class Plan(val steps: List<String>, val current: Int, override val why: String = "Planning") : AgentAction
    /**
     * Hand the phone to the user for a step only they may do (a password, one-time code, captcha or payment PIN).
     * [kind] is the policy's word for it (see [SafetyPolicy.takeOverKind]); the model's own words never reach the user.
     */
    data class TakeOver(val kind: String, override val why: String = "Your turn") : AgentAction
}

sealed interface Verdict {
    data object Allow : Verdict
    data class Confirm(val reason: String) : Verdict
    data class Block(val reason: String) : Verdict
    /**
     * A screen only the user may operate (permission prompts, the package installer, Accessibility settings): the
     * agent may point at it (Guide), but the tap is the user's. [reason] is shown to the user as is.
     */
    data class Refuse(val reason: String) : Verdict
}

/** User-editable agent preferences. Off by default; everything else errs on the safe side. */
class AgentSettings private constructor(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("arc_agent", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(sp.getBoolean("enabled", false))
    val enabled: StateFlow<Boolean> = _enabled
    private val _alwaysConfirm = MutableStateFlow(sp.getBoolean("always_confirm", false))
    val alwaysConfirm: StateFlow<Boolean> = _alwaysConfirm
    private val _vision = MutableStateFlow(sp.getBoolean("vision", true))
    val vision: StateFlow<Boolean> = _vision
    private val _guide = MutableStateFlow(sp.getBoolean("guide", false))
    /** Guide mode: point at each step and let the user tap, instead of acting. */
    val guide: StateFlow<Boolean> = _guide
    private val _blocklist = MutableStateFlow(sp.getStringSet("blocklist", null)?.toSet() ?: SafetyPolicy.DEFAULT_BLOCKLIST)
    val blocklist: StateFlow<Set<String>> = _blocklist

    fun setEnabled(v: Boolean) { _enabled.value = v; sp.edit { putBoolean("enabled", v) } }
    fun setAlwaysConfirm(v: Boolean) { _alwaysConfirm.value = v; sp.edit { putBoolean("always_confirm", v) } }
    fun setVision(v: Boolean) { _vision.value = v; sp.edit { putBoolean("vision", v) } }
    fun setGuide(v: Boolean) { _guide.value = v; sp.edit { putBoolean("guide", v) } }
    fun setBlocklist(v: Set<String>) {
        val clean = v.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        _blocklist.value = clean
        sp.edit { putStringSet("blocklist", clean) }
    }

    companion object {
        @Volatile private var instance: AgentSettings? = null
        fun get(context: Context) = instance ?: synchronized(this) { instance ?: AgentSettings(context).also { instance = it } }
    }
}


/**
 * Classifies each proposed action BEFORE it runs. Outward-facing or irreversible steps need the user's
 * explicit yes; sensitive apps and password fields are off limits entirely.
 *
 * Trust model: the model's own words (`why`, labels it quotes) may come from a prompt injection on the screen,
 * so they can only ever ADD friction (a risky `why` still triggers a confirm), never remove it, and what the user
 * is asked to approve ([describe]) is built only from data the policy owns: the computed reason, the real label of
 * the element that receives the action, the app, and the literal text that will be typed.
 */
object SafetyPolicy {

    /**
     * Package prefixes/patterns the agent never operates (user-editable). `*` matches by keyword. Entries marked
     * "unverified" are best-effort package names; the keyword rules (`*bank`, `*pay`…) catch most of them anyway.
     */
    val DEFAULT_BLOCKLIST: Set<String> = setOf(
        // Password managers & authenticators
        "com.x8bit.bitwarden", "com.lastpass", "com.agilebits.onepassword", "com.onepassword", "com.dashlane",
        "com.kunzisoft.keepass", "keepass", "*keepass", "com.callpod.android_apps.keeper", "com.nordpass", "io.enpass",
        "proton.android.pass", "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.authy",
        "com.twofasapp", "com.okta.android.auth", "com.duosecurity.duomobile", "com.beemdevelopment.aegis",
        "org.fedorahosted.freeotp", "*authenticator",
        // Payments & wallets
        "com.google.android.apps.walletnfcrel", "com.google.android.apps.nbu.paisa", "com.paypal", "com.venmo",
        "net.one97.paytm", "com.phonepe", "com.samsung.android.spay", "com.revolut", "com.wise", "com.transferwise",
        "com.squareup.cash", "com.klarna", "com.payoneer", "com.westernunion", "com.remitly", "com.skrill",
        // UAE banks & wallets (unverified package names; *bank / *pay cover most variants). Short prefixes end in
        // a dot so they can't swallow unrelated apps ("com.wio." must not match "com.wiom…").
        "com.emiratesnbd", "com.enbd.", "com.mashreq", "com.adcb", "ae.bankfab", "ae.adib.", "com.adib.",
        "ae.dib.", "com.dib.", "com.rakbank", "com.cbd.", "com.wio.", "com.etisalat.emoney",
        "com.alansari", "com.tabby.", "com.tamara.",
        // Keyword rules (any package segment starting or ending with the word)
        "*bank", "*banking", "*pay", "*wallet", "*finance", "*crypto", "*binance", "*coinbase", "*trading", "*broker",
        // ARC's own AI settings are driven by first-class tools, never by tapping
        "dev.arc.launcher",
    )

    /** Window titles in Settings that guard security/identity: never operated. */
    private val sensitiveTitles = listOf(
        "security", "password", "screen lock", "lock screen", "fingerprint", "face unlock", "biometric",
        "accounts", "encryption", "credential", "sim lock", "developer options",
    )

    /**
     * Settings screens that grant powers over the phone: the user taps these, never the agent ([Verdict.Refuse]).
     * Matched against window titles; [userTapOnlyText] catches the service-enable dialog, which has no title.
     */
    private val userTapOnlyTitles = listOf(
        "accessibility", "device admin", "special app access", "install unknown apps", "unknown sources", "permission manager",
        "app permissions", "default apps", "display over other apps", "modify system settings", "notification access",
        "usage access", "all files access",
    )
    private val userTapOnlyText = Regex("(?i)full control of your device|view and control screen|observe your actions")

    /** What the user is told when the agent leaves a step to them. */
    const val TAP_YOURSELF = "Please tap this yourself: permission prompts, app installs and Accessibility settings are always yours to answer."

    /** Word → what the user is told it does. Checked against the target's label, view id, child labels and the model's own `why`. */
    private val risky = linkedMapOf(
        "send" to "send a message", "reply all" to "send a message", "post" to "post publicly", "publish" to "post publicly",
        "tweet" to "post publicly", "share" to "share something", "upload" to "upload a file",
        "pay" to "make a payment", "purchase" to "buy something", "buy" to "buy something", "checkout" to "buy something",
        "place order" to "buy something", "order now" to "buy something", "subscribe" to "start a subscription",
        "transfer" to "move money", "donate" to "make a payment",
        "delete" to "delete something", "remove" to "remove something", "erase" to "erase data", "clear data" to "erase data",
        "uninstall" to "uninstall an app", "install" to "install an app", "factory reset" to "reset the phone",
        "call" to "place a call", "dial" to "place a call", "video call" to "start a video call",
        "accept" to "accept a request", "allow" to "grant a permission", "grant" to "grant a permission",
        "sign out" to "sign out", "log out" to "sign out", "submit" to "submit a form",
        "payment" to "make a payment", "place your order" to "buy something", "order" to "buy something", "book" to "make a booking",
        "confirm" to "confirm something", "proceed" to "go ahead with something", "agree" to "agree to terms", "sign up" to "create an account",
        "forward" to "forward a message", "unsend" to "unsend a message", "block" to "block someone", "report" to "report someone",
        "reset" to "reset something", "clear" to "clear data", "discard" to "discard something", "leave" to "leave something",
    )

    /**
     * Arabic and Urdu button words. Only verb/action forms and specific phrases: bare nouns that also name screens
     * ("الاتصال" in "جهات الاتصال" = Contacts, "تثبيت" = pin as well as install, "تحويل" = call forwarding) would ask
     * on harmless taps, so they are left out or only matched as a phrase.
     */
    private val riskyIntl = linkedMapOf(
        // Arabic
        "إرسال" to "send a message", "ارسل" to "send a message", "أرسل" to "send a message",
        "دفع" to "make a payment", "ادفع" to "make a payment", "تأكيد الدفع" to "make a payment", "ادفع الآن" to "make a payment",
        "شراء" to "buy something", "اشتر" to "buy something", "اشتري" to "buy something", "اشتر الآن" to "buy something",
        "إتمام الشراء" to "buy something", "تأكيد الطلب" to "buy something", "تأكيد الشراء" to "buy something",
        "تحويل الأموال" to "move money", "اشترك" to "start a subscription",
        "حذف" to "delete something", "احذف" to "delete something",
        "اتصال" to "place a call", "اتصل" to "place a call", "مكالمة فيديو" to "start a video call",
        "نشر" to "post publicly", "انشر" to "post publicly", "مشاركة" to "share something", "شارك" to "share something",
        "إلغاء التثبيت" to "uninstall an app", "تسجيل الخروج" to "sign out",
        // Urdu
        "بھیجیں" to "send a message", "بھیجو" to "send a message", "ادائیگی" to "make a payment", "ادا کریں" to "make a payment",
        "خریدیں" to "buy something", "حذف کریں" to "delete something", "ڈیلیٹ" to "delete something",
        "کال کریں" to "place a call", "شیئر" to "share something", "پوسٹ" to "post publicly",
    ).mapKeys { words(it.key) }

    private val settingsPackages = setOf("com.android.settings", "com.google.android.settings")

    /** Runtime-permission and app-install prompts: the user answers them, never the agent. */
    private val permissionPackages = setOf(
        "com.google.android.permissioncontroller", "com.android.permissioncontroller",
        "com.google.android.packageinstaller", "com.android.packageinstaller",
    )

    /** Where one stray tap sends, posts or calls: an unlabeled (icon-only) tap here is confirmed. */
    private val messagingPackages = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms", "com.facebook.orca",
        "com.facebook.katana", "com.instagram.android", "com.instagram.barcelona", "com.twitter.android",
        "com.snapchat.android", "com.linkedin.android", "com.zhiliaoapp.musically", "com.discord", "com.Slack",
        "com.microsoft.teams", "com.google.android.gm", "com.microsoft.office.outlook", "com.google.android.apps.messaging",
        "com.samsung.android.messaging", "im.thebot.messenger", "com.viber.voip", "jp.naver.line.android", "com.tencent.mm",
        "com.reddit.frontpage", "com.skype.raider", "com.imo.android.imoim",
    )

    /** The notification shade, quick settings and the lock screen. */
    const val SYSTEM_UI = "com.android.systemui"

    /** A swipe shorter than this is a tap where it starts, and is judged as one. */
    const val TAP_SLOP_PX = 20

    fun isBlocked(pkg: String?, blocklist: Set<String>): Boolean {
        if (pkg.isNullOrBlank()) return false
        val p = pkg.lowercase()
        return blocklist.any { rule ->
            val r = rule.lowercase().trim()
            when {
                r.isEmpty() -> false
                r.startsWith("*") -> {
                    val word = r.removePrefix("*")
                    // Whole segment or segment prefix/suffix, so "*bank" catches com.foo.bankapp but not "embankment".
                    p.split('.', '_').any { seg -> seg == word || seg.startsWith(word) || seg.endsWith(word) }
                }
                else -> p == r || p.startsWith("$r.") || p.startsWith(r)
            }
        }
    }

    /** The shade / lock screen, whose text is notification content. */
    fun isNotificationSurface(pkg: String?) = pkg == SYSTEM_UI

    fun isMessagingApp(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val p = pkg.lowercase()
        return messagingPackages.any { val m = it.lowercase(); p == m || p.startsWith("$m.") } ||
            "messag" in p || p.split('.').any { it.endsWith("mail") }
    }

    /** Runtime-permission and app-install prompts, where every step needs the user's yes. */
    fun isPermissionPrompt(pkg: String?) = pkg in permissionPackages

    /** A permission prompt, the package installer, or a Settings screen that grants powers (see [userTapOnlyTitles]). */
    fun isUserTapOnly(pkgs: List<String>, titles: List<String>, snapshot: ScreenSnapshot?): Boolean {
        if (pkgs.any { it in permissionPackages }) return true
        if (pkgs.none { it in settingsPackages }) return false
        val lower = titles.map { it.lowercase() }
        return userTapOnlyTitles.any { t -> lower.any { it.contains(t) } } || userTapOnlyText.containsMatchIn(snapshot?.text.orEmpty())
    }

    // ---- Secrets the user enters themselves ----

    private val captchaWords = Regex("(?i)\\b(re|h)?captcha\\b|not a robot|لست روبوت")
    private val passwordWords = Regex("(?i)\\b(password|passwd|passphrase)\\b|كلمة المرور|كلمة السر|پاس ورڈ")
    private val pinWords = Regex("(?i)\\b(pin|cvv|cvc|cvv2|upi pin|card security)\\b")
    private val codeFieldWords = Regex(
        "(?i)\\b(otp|one ?time|passcode|verification|2fa|mfa|auth code|authentication code|security code|sms code|code)\\b|رمز|كود|التحقق|کوڈ|تصدیق",
    )
    /** Fields called "code" that aren't secrets. */
    private val notSecret = Regex("(?i)\\b(zip|postal|post|postcode|promo|coupon|discount|referral|invite|invitation|gift|voucher|country|area|dial|qr|bar|source|colour|color)\\b")

    /**
     * What secret a field takes: "password", "code" (one-time / verification), "PIN" (card or payment PIN), "captcha",
     * or null. Judged from [descriptor] (the app's hint, view id and description for the field, never what was typed
     * in it). Andy never types these: the user does ([AgentAction.TakeOver]), and what they type is never read back.
     */
    fun secretKind(password: Boolean, editable: Boolean, descriptor: String): String? {
        if (password) return "password"
        val d = descriptor.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[_/:.\\-]+"), " ")
        if (captchaWords.containsMatchIn(d)) return "captcha"
        if (!editable) return null
        if (passwordWords.containsMatchIn(d)) return "password"
        if (notSecret.containsMatchIn(d)) return null
        if (pinWords.containsMatchIn(d)) return "PIN"
        if (codeFieldWords.containsMatchIn(d)) return "code"
        return null
    }

    /** The secret an action on [n] would need the user for, or null. */
    fun secretOf(n: SnapNode?): String? = n?.secret ?: n?.takeIf { it.password }?.let { "password" }

    /**
     * The take-over kind for the model's free-text [reason], mapped onto a fixed set so the overlay never shows the
     * model's words (an injected screen could otherwise make Andy ask the user for their bank PIN in its own voice).
     */
    fun takeOverKind(reason: String): String {
        val r = reason.lowercase()
        return when {
            captchaWords.containsMatchIn(r) || "robot" in r || "puzzle" in r -> "captcha"
            pinWords.containsMatchIn(r) || "payment" in r || "card" in r -> "PIN"
            codeFieldWords.containsMatchIn(r) || "sms" in r -> "code"
            passwordWords.containsMatchIn(r) || "log in" in r || "login" in r || "sign in" in r || "signin" in r -> "password"
            else -> "step"
        }
    }

    /** The user-facing request for a take-over of [kind]: policy-built, never the model's words. */
    fun takeOverText(kind: String): String {
        val what = when (kind) {
            "password" -> "enter your password"
            "code" -> "enter the code"
            "PIN" -> "enter your PIN or card details"
            "captcha" -> "complete the \"I'm not a robot\" check"
            else -> "finish this step"
        }
        return "Your turn: $what, then say \"continue\" (or tap Continue)."
    }

    /** Lowercase words, Arabic diacritics/tatweel dropped and alef forms unified, joined by single spaces. */
    internal fun words(text: String): String = text.lowercase()
        .replace(Regex("[ً-ٰٟـ]"), "")
        .replace(Regex("[أإآٱ]"), "ا")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

    /** First risky phrase found in [text] (whole-word match, any of English, Arabic, Urdu), or null. */
    internal fun riskIn(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val t = " " + words(text) + " "
        return risky.entries.firstOrNull { (word, _) -> t.contains(" $word ") }?.value
            ?: riskyIntl.entries.firstOrNull { (word, _) -> t.contains(" $word ") }?.value
    }

    /** A label that names something (letters or digits), not "", "•••" or an arrow glyph. */
    internal fun meaningful(label: String?): Boolean =
        !label.isNullOrBlank() && label != "•••" && Regex("[\\p{L}\\p{N}]").containsMatchIn(label)

    /**
     * Short, button-like texts of [n]'s descendants, for a clickable container whose own label is empty (an icon
     * row whose "Send" text sits in a child). Long texts (message previews) are skipped so a chat row that says
     * "send me the file" doesn't read as a Send button.
     */
    internal fun childLabels(n: SnapNode): List<String> {
        if (meaningful(ownLabel(n))) return emptyList()
        val root = n.ref ?: return emptyList()
        val out = ArrayList<String>()
        var seen = 0
        fun walk(v: NodeView, depth: Int) {
            if (depth > 2 || seen > 30) return
            for (i in 0 until v.childCount) {
                val c = v.child(i) ?: continue
                seen++
                if (!c.password) listOfNotNull(c.text, c.contentDescription).map { it.trim() }
                    .filter { meaningful(it) && it.length <= 24 && it.split(Regex("\\s+")).size <= 3 }
                    .forEach { out += it }
                walk(c, depth + 1)
            }
        }
        walk(root, 0)
        return out.distinct()
    }

    /**
     * [n]'s own label. A label the reader borrowed from the children's text (a chat row's name and message preview)
     * isn't the element's name: risk words and names come from [childLabels] instead, which skips long texts, so a
     * row saying "send me the file" doesn't read as a Send button.
     */
    internal fun ownLabel(n: SnapNode): String = if (n.inherited) "" else n.label

    /** What [n] would do if activated, judged from its label, its view id and (when unlabeled) its child labels. */
    internal fun riskOf(n: SnapNode): String? =
        riskIn(ownLabel(n))
            ?: riskIn(n.viewId?.substringAfterLast('/')?.replace(Regex("([a-z])([A-Z])"), "$1 $2")?.replace('_', ' '))
            ?: childLabels(n).firstNotNullOfOrNull(::riskIn)

    /** Why a tap on nothing the reader knows is confirmed (see [classify]). */
    const val TAP_EMPTY = "tap an unnamed spot on the screen"

    /**
     * The innermost element of [snap] at (x, y), or null when nothing actionable is there. [ScreenSnapshot.nodes]
     * is every actionable element the reader kept; when the reader had to cut the list, a tap on an element it
     * dropped finds nothing here and [classify] asks the user ([TAP_EMPTY]) rather than allowing it.
     */
    fun hitTest(snap: ScreenSnapshot?, x: Int, y: Int): SnapNode? =
        snap?.nodes?.filter { it.bounds.contains(x, y) }?.minByOrNull { it.bounds.width.toLong() * it.bounds.height }

    /**
     * A risky word in the text of a small dialog window (its title and element labels) that one of [touched] sits in,
     * or null. Only windows the reader marked as dialogs (not covering the screen) count.
     */
    internal fun dialogRisk(snap: ScreenSnapshot?, touched: List<SnapNode>): String? {
        snap ?: return null
        for (w in touched.map { it.window }.distinct()) {
            val meta = snap.windows.getOrNull(w) ?: continue
            if (!meta.dialog) continue
            val text = (listOf(meta.title) + snap.nodes.filter { it.window == w && !it.password }.map { it.label }).joinToString("\n")
            riskIn(text)?.let { return it }
        }
        return null
    }

    /**
     * Whether a screenshot of [snap] may go to the model: not a never-touch app, not a hidden notification surface,
     * no password / code / PIN / captcha field on it, and nothing in its text that [redactCodes] would mask (a one-time
     * code the element list hides would be readable in the picture). [rawText]: the screen's text before redaction,
     * when the caller only has the redacted snapshot.
     */
    fun mayScreenshot(snap: ScreenSnapshot, blocklist: Set<String>, hideNotifications: Boolean, rawText: String = snap.text): Boolean =
        !isBlocked(snap.packageName, blocklist) &&
            !(hideNotifications && isNotificationSurface(snap.packageName)) &&
            snap.nodes.none { it.secret != null || it.password } &&
            redactCodes(rawText) == rawText && redactCodes(snap.text) == snap.text

    /** A swipe that barely moves is a tap. */
    fun isTapLike(s: AgentAction.Swipe) = kotlin.math.hypot((s.x2 - s.x1).toDouble(), (s.y2 - s.y1).toDouble()) < TAP_SLOP_PX

    /**
     * The elements [action] really lands on: [target], the [related] nodes (the clickable ancestor that receives a
     * tap, see [AgentExecutor.clickTarget]), what lies under a swipe's ends, and what lies inside a drawing box.
     * Coordinates are hit-tested against [snap], which callers pass fresh for swipes and drawings.
     */
    internal fun touched(action: AgentAction, target: SnapNode?, snap: ScreenSnapshot?, related: List<SnapNode>): List<SnapNode> {
        val base = when (action) {
            is AgentAction.Swipe -> {
                val start = target ?: hitTest(snap, action.x1, action.y1)
                if (isTapLike(action)) listOfNotNull(start) else listOfNotNull(start, hitTest(snap, action.x2, action.y2))
            }
            is AgentAction.Draw -> {
                val box = action.rect ?: target?.bounds
                val inside = if (box == null) emptyList() else snap?.nodes.orEmpty().filter { it != target && box.contains(it.bounds.centerX, it.bounds.centerY) }
                listOfNotNull(target ?: box?.let { hitTest(snap, it.centerX, it.centerY) }) + inside
            }
            else -> listOfNotNull(target)
        }
        return (base + related).distinct()
    }

    fun classify(
        action: AgentAction,
        target: SnapNode?,
        snapshot: ScreenSnapshot?,
        blocklist: Set<String>,
        alwaysConfirm: Boolean,
        /** Package an OpenApp would launch, resolved by the executor. */
        launchPackage: String? = null,
        /** Other elements the action lands on, e.g. the clickable ancestor that really receives a tap. */
        related: List<SnapNode> = emptyList(),
    ): Verdict {
        // Leaving, observing or planning is always fine.
        if (action is AgentAction.Done || action is AgentAction.AskUser || action is AgentAction.Wait || action is AgentAction.Look ||
            action is AgentAction.Plan || action is AgentAction.TakeOver) return Verdict.Allow
        if (action is AgentAction.Global && action.action in setOf("back", "home")) return Verdict.Allow

        if (action is AgentAction.OpenApp) {
            if (isBlocked(launchPackage, blocklist)) return Verdict.Block("${action.name} is on the agent's never-touch list (banking, payments, passwords).")
            return if (alwaysConfirm) Verdict.Confirm("open an app") else Verdict.Allow
        }

        val pkg = snapshot?.packageName
        val touched = touched(action, target, snapshot, related)
        // A merged snapshot spans windows: judge by the screen's top app AND the app each touched element is in,
        // so every rule below can only add friction.
        val pkgs = (listOf(pkg) + touched.map { it.pkg.ifBlank { null } }).filterNotNull().distinct()
        val titles = listOfNotNull(snapshot?.title) + touched.mapNotNull { snapshot?.windows?.getOrNull(it.window)?.title }
        if (pkgs.any { isBlocked(it, blocklist) }) return Verdict.Block("This app is on the agent's never-touch list (banking, payments, passwords).")
        if (pkgs.any { it in settingsPackages } && sensitiveTitles.any { t -> titles.any { it.lowercase().contains(t) } }) {
            return Verdict.Block("Security and account settings are off limits to the agent.")
        }
        if (touched.any { it.password }) return Verdict.Block("The agent never reads or types passwords. Please enter it yourself.")

        val moves = action is AgentAction.Scroll || action is AgentAction.Find
        // Permission prompts, the installer and the Settings screens that grant powers: looking and scrolling are
        // fine, but every tap, type or press there is the user's own.
        if (!moves && action !is AgentAction.Global && isUserTapOnly(pkgs, titles, snapshot)) return Verdict.Refuse(TAP_YOURSELF)
        val tapLike = action is AgentAction.Tap || action is AgentAction.LongPress || (action is AgentAction.Swipe && isTapLike(action))
        val reason = touched.firstNotNullOfOrNull(::riskOf) ?: riskIn(action.why)
        if (reason != null && !moves) return Verdict.Confirm(reason)
        if (tapLike) {
            // Nothing known under the tap (an empty spot, a window the reader doesn't list, the keyboard): we can't
            // say what it does, so the user decides. Taps on the keyboard window are the same unknown.
            if (touched.isEmpty()) return Verdict.Confirm(TAP_EMPTY)
            val point = (action as? AgentAction.Swipe)?.let { it.x1 to it.y1 } ?: touched.first().bounds.let { it.centerX to it.centerY }
            if (snapshot?.windows.orEmpty().any { it.kind == WindowKind.INPUT_METHOD && it.bounds?.contains(point.first, point.second) == true }) {
                return Verdict.Confirm(TAP_EMPTY)
            }
            // Inside a small dialog whose text talks of sending, paying, deleting…: any of its buttons may be the one
            // that does it ("Delete this chat?" → OK), whatever the tapped one is called.
            dialogRisk(snapshot, touched)?.let { return Verdict.Confirm(it) }
        }
        if (pkgs.any { it in settingsPackages }) {
            if (action is AgentAction.Swipe) return Verdict.Confirm("change a system setting")
            if (action is AgentAction.Tap || action is AgentAction.Type || action is AgentAction.LongPress || action is AgentAction.Draw) {
                return Verdict.Confirm("change a system setting")
            }
        }
        // An icon-only button in a chat or mail app may well be Send: without a name we can't tell, so ask.
        if (tapLike && pkgs.any(::isMessagingApp) && touched.isNotEmpty() &&
            touched.none { meaningful(ownLabel(it)) || it.viewId != null || childLabels(it).isNotEmpty() }
        ) return Verdict.Confirm("tap an unlabeled button")
        if (alwaysConfirm && !moves) return Verdict.Confirm("continue")
        return Verdict.Allow
    }

    /**
     * Voice mouse: classifies a click at the pointer (x, y) against a fresh [snap], judging the element under it like
     * any agent tap. Returns the verdict and that element (null when nothing actionable is there).
     */
    fun classifyPoint(action: AgentAction, x: Int, y: Int, snap: ScreenSnapshot?, blocklist: Set<String>, alwaysConfirm: Boolean): Pair<Verdict, SnapNode?> {
        val node = hitTest(snap, x, y)
        return classify(action, node, snap, blocklist, alwaysConfirm) to node
    }

    /** A friendly name for [pkg] when the system's app label isn't at hand. */
    fun appName(pkg: String?): String? {
        if (pkg.isNullOrBlank()) return null
        known[pkg]?.let { return it }
        val skip = setOf("com", "org", "net", "io", "ae", "android", "google", "apps", "app", "mobile", "samsung", "microsoft", "sec")
        val seg = pkg.split('.').lastOrNull { it.isNotBlank() && it.lowercase() !in skip } ?: return pkg
        return seg.replaceFirstChar { it.uppercase() }
    }

    private val known = mapOf(
        "com.whatsapp" to "WhatsApp", "com.whatsapp.w4b" to "WhatsApp Business", "org.telegram.messenger" to "Telegram",
        "com.google.android.gm" to "Gmail", "com.google.android.apps.messaging" to "Messages", "com.android.settings" to "Settings",
        "com.google.android.settings" to "Settings", "com.facebook.orca" to "Messenger", "com.facebook.katana" to "Facebook",
        "com.instagram.android" to "Instagram", "com.twitter.android" to "X", "im.thebot.messenger" to "BOTIM",
        "com.microsoft.office.outlook" to "Outlook", SYSTEM_UI to "the system",
        "com.google.android.permissioncontroller" to "a permission prompt", "com.android.permissioncontroller" to "a permission prompt",
        "com.google.android.packageinstaller" to "the app installer", "com.android.packageinstaller" to "the app installer",
    )

    /** The name of what [n] is, for the user: its own label, else its short child labels. */
    private fun nameOf(n: SnapNode?): String? {
        n ?: return null
        val own = ownLabel(n).substringBefore(" / ").replace('\n', ' ').trim()
        val name = if (meaningful(own)) own else childLabels(n).take(2).joinToString(" / ").ifBlank { null }
        return name?.let { if (it.length > 40) it.take(39) + "…" else it }
    }

    private fun quote(s: String, max: Int) = s.replace('\n', ' ').trim().let { if (it.length > max) it.take(max - 1) + "…" else it }

    /**
     * The confirm card / spoken question, e.g. "Send a message: tap “Send” in WhatsApp?". Built only from
     * policy-owned data: [reason] from [classify], the real label of the element the action lands on ([target], else
     * [related] or what a swipe/draw hit-tests to on [snapshot]), the app, and the literal text to type. The model's
     * `why` is deliberately not used: an injected model could call a Send tap "Save draft".
     */
    fun describe(
        action: AgentAction,
        target: SnapNode?,
        reason: String,
        snapshot: ScreenSnapshot? = null,
        /** The app's real name from the system, when the caller has it. */
        appLabel: String? = null,
        related: List<SnapNode> = emptyList(),
    ): String {
        val hit = touched(action, target, snapshot, related)
        val what = hit.firstNotNullOfOrNull(::nameOf)
        val step = when (action) {
            is AgentAction.Tap -> what?.let { "tap “$it”" } ?: "tap an unlabeled button"
            is AgentAction.LongPress -> what?.let { "long-press “$it”" } ?: "long-press an unlabeled button"
            is AgentAction.Type -> "type “${quote(action.text, 80)}”" + (what?.let { " into “$it”" } ?: "")
            is AgentAction.Swipe -> when {
                isTapLike(action) -> what?.let { "tap “$it”" } ?: "tap the screen"
                what != null -> "swipe from “$what”"
                else -> "swipe on the screen"
            }
            is AgentAction.Draw -> "draw" + (what?.let { " on “$it”" } ?: " on the screen")
            is AgentAction.OpenApp -> "open ${appLabel ?: action.name}"
            is AgentAction.Global -> "press ${action.action}"
            is AgentAction.Scroll -> "scroll ${action.direction}"
            else -> "continue"
        }
        val app = if (action is AgentAction.OpenApp || action is AgentAction.Global) null else appLabel ?: appName(snapshot?.packageName)
        val where = app?.let { " in $it" }.orEmpty()
        val sentence = if (reason == "continue" || reason == "open an app" || reason == step) "$step$where"
        else if (reason == TAP_EMPTY) "$reason$where"
        else "${reason.replaceFirstChar { it.uppercase() }}: $step$where"
        return sentence.replaceFirstChar { it.uppercase() } + "?"
    }

    // ---- What may reach the model ----

    private val codeWords = Regex(
        "(?i)\\b(code|codes|otp|passcode|pin|verification|verify|one[- ]time|2fa|tan)\\b|رمز|كود|التحقق|تحقق|کوڈ|تصدیق",
    )
    private val codeDigits = Regex("(?<![\\p{Nd}])\\p{Nd}(?:[ -]?\\p{Nd}){3,7}(?![\\p{Nd}])")

    /**
     * [text] with one-time codes masked: a 4–8 digit run (optionally split by a space or dash) on a line that
     * mentions a code, OTP or verification, or next to such a line ("Your code is 482913", "رمز التحقق ٤٨٢٩١٣").
     * Applied to everything read off the screen or notifications before it goes to the model.
     */
    fun redactCodes(text: String): String {
        if (text.isEmpty() || !codeWords.containsMatchIn(text)) return text
        val lines = text.split('\n')
        return lines.mapIndexed { i, line ->
            val near = (maxOf(0, i - 1)..minOf(lines.lastIndex, i + 1)).any { codeWords.containsMatchIn(lines[it]) }
            if (near) codeDigits.replace(line, "••••") else line
        }.joinToString("\n")
    }
}
