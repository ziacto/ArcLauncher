@file:OptIn(ExperimentalLayoutApi::class)

package dev.arc.launcher.ui.contacts

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.arc.launcher.data.ai.ConsentKind
import dev.arc.launcher.data.contacts.CallPlanner
import dev.arc.launcher.data.contacts.CallRoute
import dev.arc.launcher.data.contacts.Contact
import dev.arc.launcher.data.contacts.ContactPhotos
import dev.arc.launcher.data.contacts.ContactsRepository
import dev.arc.launcher.data.contacts.NumberOrder
import dev.arc.launcher.data.contacts.PhoneNumber
import dev.arc.launcher.data.contacts.VideoCall
import dev.arc.launcher.data.guard.PrivacyReport
import dev.arc.launcher.ui.GlassLevel
import dev.arc.launcher.ui.GlassOrb
import dev.arc.launcher.ui.HudChip
import dev.arc.launcher.ui.HudText
import dev.arc.launcher.ui.HudToast
import dev.arc.launcher.ui.consent.ArcSheetDialog
import dev.arc.launcher.ui.consent.rememberConsentGate
import dev.arc.launcher.ui.drawGlassOrb
import dev.arc.launcher.ui.glassSurface
import dev.arc.launcher.ui.theme.ArcColors
import dev.arc.launcher.ui.theme.ArcIcons
import dev.arc.launcher.ui.theme.LocalArc
import dev.arc.launcher.ui.theme.LocalGlass
import dev.arc.launcher.ui.theme.Mono
import dev.arc.launcher.ui.theme.Sans
import dev.arc.launcher.ui.theme.Space
import dev.arc.launcher.ui.theme.currentSkin
import kotlinx.coroutines.launch

// ------------------------------------------------------------------------------------------------ avatar

/** The avatar's tone: one of four palette tones picked by the name, so the same person keeps the same colour. */
internal fun avatarTone(contact: Contact, c: ArcColors): Color {
    val tones = listOf(c.accent, c.secondary, lerp(c.accent, c.secondary, .5f), lerp(c.accent, c.text, .45f))
    return tones[Math.floorMod(contact.name.hashCode(), tones.size)]
}

/**
 * A contact on the arc: the round photo (decoded off the main thread at this size, from [ContactPhotos]) or a tinted
 * initial in the palette, in the same glass orb as the app icons; starred contacts carry a small star. [glow] is the
 * press ring, as for app icons.
 */
@Composable
fun ContactAvatar(contact: Contact, size: Dp, modifier: Modifier = Modifier, glow: Float = 0f) {
    val c = LocalArc.current
    val glass = LocalGlass.current && currentSkin().glass
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val photo = produceState(ContactPhotos.cached(contact, px), contact.key, contact.photoUri, px) {
        if (contact.photoUri != null && value == null) value = ContactPhotos.load(ctx, contact, px)
    }
    val tone = avatarTone(contact, c)
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val star = rememberVectorPainter(Icons.Filled.Star)
    Spacer(
        modifier.size(size).drawWithCache {
            val r = this.size.minDimension / 2f
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val initial = measurer.measure(
                contact.initial,
                TextStyle(fontFamily = Sans, fontSize = (size.value * .42f).sp, fontWeight = FontWeight.SemiBold, color = lerp(tone, Color.White, .25f)),
            )
            val fill = Brush.radialGradient(
                listOf(tone.copy(alpha = .42f), tone.copy(alpha = .16f)),
                center = center + Offset(-r * .3f, -r * .35f), radius = r * 1.5f,
            )
            val orb = if (glass) GlassOrb(center, r, c, .9f, density) else null
            val ringW = 1.5.dp.toPx()
            val badgeR = r * .3f
            val badgeAt = Offset(this.size.width - badgeR * .9f, badgeR * .9f)
            val starTint = ColorFilter.tint(c.bg)
            onDrawBehind {
                // Read in the draw phase: a photo that decodes late only redraws.
                val img = photo.value
                if (img != null) {
                    drawImage(img, filterQuality = FilterQuality.Medium)
                    if (orb != null) drawGlassOrb(orb, fill = false) else drawCircle(c.accent.copy(alpha = .55f), r - ringW / 2f, style = Stroke(ringW))
                } else {
                    drawCircle(c.bg.copy(alpha = .6f), r)
                    drawCircle(fill, r)
                    drawCircle(tone.copy(alpha = .75f), r - ringW / 2f, style = Stroke(ringW))
                    drawText(initial, topLeft = center - Offset(initial.size.width / 2f, initial.size.height / 2f))
                    if (orb != null) drawGlassOrb(orb, fill = false, rim = false)
                }
                if (glow > 0f) {
                    drawCircle(c.secondary.copy(alpha = .25f * glow), r + 5.dp.toPx() * glow)
                    drawCircle(c.secondary.copy(alpha = glow), r + 3.dp.toPx() * glow, style = Stroke(2.dp.toPx()))
                }
                if (contact.starred) {
                    drawCircle(c.bg, badgeR + 1.5.dp.toPx(), badgeAt)
                    drawCircle(c.accent, badgeR, badgeAt)
                    val s = badgeR * 1.3f
                    translate(badgeAt.x - s / 2f, badgeAt.y - s / 2f) {
                        with(star) { draw(Size(s, s), colorFilter = starTint) }
                    }
                }
            }
        }
    )
}

// ------------------------------------------------------------------------------------------------ permission card

/**
 * Contacts mode without the contacts permission: a calm glass card in the arc's place, with "Allow contacts" (the
 * explainer, then the system prompt, or Settings once Android stops asking) and "Open dialer".
 */
@Composable
fun ContactsPermissionCard(onAllow: () -> Unit, onDialer: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    Column(
        modifier
            .glassSurface(level = GlassLevel.Card)
            .padding(Space.l),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(rememberVectorPainter(ArcIcons.Contacts), null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(c.accent))
            Spacer(Modifier.width(Space.s))
            HudText("CONTACTS", color = c.accent, size = 10.sp, spacing = 1.6.sp)
        }
        BasicText(
            "Anyone, one tap away",
            Modifier.padding(top = Space.s),
            style = TextStyle(fontFamily = currentSkin().font, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp),
        )
        BasicText(
            "Allow contacts to see them here. They stay on this phone.",
            Modifier.padding(top = Space.xs),
            style = TextStyle(fontFamily = Sans, color = c.textDim, fontSize = 13.sp, lineHeight = 18.sp),
        )
        HudChip("ALLOW CONTACTS", Modifier.padding(top = Space.l).fillMaxWidth().heightIn(min = 48.dp), primary = true, onClick = onAllow)
        HudChip("OPEN DIALER", Modifier.padding(top = Space.s).fillMaxWidth(), color = c.text, icon = ArcIcons.Dialpad, onClick = onDialer)
    }
}

// ------------------------------------------------------------------------------------------------ sheets

/** Header shared by the chooser and the menu: the avatar, the name and a kicker. */
@Composable
private fun ContactHeader(contact: Contact, kicker: String) {
    val c = LocalArc.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
        ContactAvatar(contact, 52.dp)
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            HudText(kicker, color = c.accent, size = 10.sp, spacing = 1.6.sp)
            BasicText(
                contact.name,
                Modifier.padding(top = 2.dp),
                style = TextStyle(fontFamily = currentSkin().font, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Medium, lineHeight = 25.sp),
                maxLines = 2,
            )
        }
    }
}

/** What a picked number is for. */
enum class NumberPurpose(val kicker: String, val icon: ImageVector) {
    CALL("CALL · CHOOSE A NUMBER", Icons.Filled.Call),
    MESSAGE("MESSAGE · CHOOSE A NUMBER", ArcIcons.Sms),
    WHATSAPP("WHATSAPP · CHOOSE A NUMBER", ArcIcons.Chat),
}

/** The several-numbers chooser: number and label per row, the default first, the last used marked. */
@Composable
fun NumberChooserContent(contact: Contact, numbers: List<PhoneNumber>, lastUsed: String?, purpose: NumberPurpose, onPick: (PhoneNumber) -> Unit) {
    val c = LocalArc.current
    val last = lastUsed?.let(NumberOrder::normalize)
    ContactHeader(contact, purpose.kicker)
    Column(Modifier.padding(top = Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        numbers.forEach { n ->
            val tag = when {
                n.primary -> "DEFAULT"
                NumberOrder.normalize(n.number) == last -> "LAST USED"
                else -> null
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .glassSurface(level = GlassLevel.Chip, selected = tag != null)
                    .clickable(role = Role.Button) { onPick(n) }
                    .semantics(mergeDescendants = true) { contentDescription = "${n.label} ${n.number}" + (tag?.let { ", ${it.lowercase()}" } ?: "") }
                    .padding(horizontal = Space.l, vertical = Space.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HudText(n.label.uppercase().ifBlank { "PHONE" }, color = c.textDim, size = 10.sp, spacing = 1.4.sp)
                        if (tag != null) HudText("  ·  $tag", color = c.accent, size = 10.sp, spacing = 1.4.sp)
                    }
                    BasicText(
                        n.number,
                        Modifier.padding(top = 2.dp),
                        style = TextStyle(fontFamily = Mono, color = c.text, fontSize = 16.sp, letterSpacing = .5.sp),
                    )
                }
                Box(
                    Modifier.size(36.dp).background(c.accent.copy(alpha = .16f), CircleShape).border(1.dp, c.accent.copy(alpha = .5f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(rememberVectorPainter(purpose.icon), null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(c.accent))
                }
            }
        }
    }
}

/** What the long-press menu can offer for one contact (WhatsApp and video only when an app can take them). */
data class ContactMenu(
    val contact: Contact,
    val numbers: List<PhoneNumber>,
    val whatsApp: String? = null,
    val video: VideoCall? = null,
)

enum class ContactAction { CALL, MESSAGE, WHATSAPP, VIDEO, OPEN }

/** The long-press menu: call first and solid, then message, WhatsApp, video call and the contact itself. */
@Composable
fun ContactMenuContent(menu: ContactMenu, onAction: (ContactAction) -> Unit) {
    val c = LocalArc.current
    val hasNumber = menu.numbers.isNotEmpty()
    val kicker = buildString {
        append(if (menu.contact.starred) "FAVOURITE" else "CONTACT")
        if (hasNumber) append(" · ").append(menu.numbers.first().number)
    }
    ContactHeader(menu.contact, kicker)
    if (hasNumber) {
        HudChip("CALL", Modifier.padding(top = Space.l).fillMaxWidth().heightIn(min = 52.dp), icon = Icons.Filled.Call, primary = true) { onAction(ContactAction.CALL) }
    }
    FlowRow(
        Modifier.padding(top = Space.s).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.gap),
        verticalArrangement = Arrangement.spacedBy(Space.gap),
    ) {
        if (hasNumber) HudChip("MESSAGE", icon = ArcIcons.Sms) { onAction(ContactAction.MESSAGE) }
        if (hasNumber && menu.whatsApp != null) HudChip("WHATSAPP", icon = ArcIcons.Chat) { onAction(ContactAction.WHATSAPP) }
        if (menu.video != null) {
            HudChip(if (menu.video.app.isNotBlank()) "VIDEO · ${menu.video.app.uppercase()}" else "VIDEO CALL", icon = ArcIcons.Videocam) { onAction(ContactAction.VIDEO) }
        }
        HudChip("OPEN CONTACT", color = c.text, icon = ArcIcons.ContactCard) { onAction(ContactAction.OPEN) }
    }
}

// ------------------------------------------------------------------------------------------------ flow

/**
 * Tap and long-press on a contact: one tap opens the dialer with the number filled in (the user presses call), several
 * numbers open the chooser first, long-press opens the menu. A direct call (ACTION_CALL) happens only when the user
 * turned on "Call directly from the arc" ([ContactPrefs.callDirect]); that switch is the only place CALL_PHONE is asked.
 */
@Stable
class ContactCalls internal constructor(
    private val ctx: Context,
    private val repo: ContactsRepository,
    private val launch: (suspend () -> Unit) -> Unit,
) {
    internal class Choose(val contact: Contact, val numbers: List<PhoneNumber>, val purpose: NumberPurpose)

    internal var choosing by mutableStateOf<Choose?>(null)
    internal var menu by mutableStateOf<ContactMenu?>(null)
    private val prefs get() = repo.prefs

    fun tap(contact: Contact) = launch {
        val numbers = repo.numbers(contact)
        when {
            numbers.isEmpty() -> HudToast.show(ctx, "${contact.name} has no phone number")
            numbers.size == 1 -> call(contact, numbers[0].number)
            else -> choosing = Choose(contact, numbers, NumberPurpose.CALL)
        }
    }

    fun longPress(contact: Contact) = launch {
        val numbers = repo.numbers(contact)
        menu = ContactMenu(contact, numbers, CallPlanner.installedWhatsApp(ctx), repo.videoCall(contact))
    }

    internal fun picked(choose: Choose, n: PhoneNumber) {
        choosing = null
        prefs.setLastNumber(choose.contact, n.number)
        when (choose.purpose) {
            NumberPurpose.CALL -> call(choose.contact, n.number)
            NumberPurpose.MESSAGE -> start(CallPlanner.messageIntent(n.number))
            NumberPurpose.WHATSAPP -> menuWhatsApp?.let { start(CallPlanner.whatsAppIntent(n.number, it)) }
        }
    }

    private var menuWhatsApp: String? = null

    internal fun action(m: ContactMenu, a: ContactAction) {
        menu = null
        fun withNumber(purpose: NumberPurpose, run: (String) -> Unit) {
            when (m.numbers.size) {
                0 -> Unit
                1 -> { prefs.setLastNumber(m.contact, m.numbers[0].number); run(m.numbers[0].number) }
                else -> choosing = Choose(m.contact, m.numbers, purpose)
            }
        }
        menuWhatsApp = m.whatsApp
        when (a) {
            ContactAction.CALL -> withNumber(NumberPurpose.CALL) { call(m.contact, it) }
            ContactAction.MESSAGE -> withNumber(NumberPurpose.MESSAGE) { start(CallPlanner.messageIntent(it)) }
            ContactAction.WHATSAPP -> m.whatsApp?.let { pkg -> withNumber(NumberPurpose.WHATSAPP) { start(CallPlanner.whatsAppIntent(it, pkg)) } }
            ContactAction.VIDEO -> m.video?.let { start(Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, it.mime).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            ContactAction.OPEN -> start(CallPlanner.openContactIntent(m.contact))
        }
    }

    /** Dial by default, call only when opted in ([CallPlanner.route]). */
    fun call(contact: Contact, number: String) {
        prefs.setLastNumber(contact, number)
        when (CallPlanner.route(prefs.callDirect, repo.canCall())) {
            CallRoute.CALL -> start(CallPlanner.callIntent(number))
            CallRoute.DIAL -> start(CallPlanner.dialIntent(number))
        }
    }

    private fun start(i: Intent) {
        runCatching { ctx.startActivity(i) }.onFailure { HudToast.show(ctx, "No app on this phone can do that") }
    }
}

/** [ContactCalls] for the arc, with its number chooser and menu mounted as glass sheets. */
@Composable
fun rememberContactCalls(repo: ContactsRepository): ContactCalls {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val calls = remember(repo) { ContactCalls(ctx, repo) { block -> scope.launch { block() } } }
    calls.choosing?.let { ch ->
        ArcSheetDialog(onDismiss = { calls.choosing = null }) {
            NumberChooserContent(ch.contact, ch.numbers, repo.prefs.lastNumber(ch.contact), ch.purpose) { calls.picked(ch, it) }
        }
    }
    calls.menu?.let { m ->
        ArcSheetDialog(onDismiss = { calls.menu = null }) { ContactMenuContent(m) { calls.action(m, it) } }
    }
    return calls
}

/**
 * The contacts permission, asked in context: the one-line explainer, then the system prompt; once Android stops
 * showing the prompt (refused twice), "Allow" opens AI Andy's page in Settings instead.
 */
@Stable
class ContactsAccess internal constructor(val ask: () -> Unit)

@Composable
fun rememberContactsAccess(repo: ContactsRepository): ContactsAccess {
    val ctx = LocalContext.current
    val gate = rememberConsentGate(ConsentKind.CONTACTS)
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { repo.refreshAccess() }
    return remember(repo, gate) {
        ContactsAccess {
            val activity = ctx.findActivity()
            val blocked = repo.prefs.contactsAsked && activity != null &&
                !activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)
            if (blocked) {
                HudToast.show(ctx, "Turn on Contacts in Permissions")
                runCatching { ctx.startActivity(PrivacyReport.appDetailsIntent(ctx)) }
            } else {
                gate.ask {
                    repo.prefs.contactsAsked = true
                    request.launch(Manifest.permission.READ_CONTACTS)
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
