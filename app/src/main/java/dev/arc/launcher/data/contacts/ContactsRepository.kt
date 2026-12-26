package dev.arc.launcher.data.contacts

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.util.LruCache
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A video-call entry another app (WhatsApp, Meet…) added to a contact: its data row and MIME type. */
data class VideoCall(val uri: Uri, val mime: String, val app: String)

/**
 * The phone's contacts for the arc's Contacts mode. Read on IO, only the columns shown, only after READ_CONTACTS is
 * granted; a [ContentObserver] reloads (debounced) when contacts change. Nothing leaves this phone: the list is never
 * handed to the Muse, the agent or any network call.
 */
class ContactsRepository(private val context: Context, private val scope: CoroutineScope) {
    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())
    /** Starred first, then A–Z ([ContactOrder.sort]). Empty while not allowed. */
    val contacts: StateFlow<List<Contact>> = _contacts

    private val _granted = MutableStateFlow(hasPermission())
    /** READ_CONTACTS granted right now (re-checked on every return home and after the prompt). */
    val granted: StateFlow<Boolean> = _granted

    private val _loaded = MutableStateFlow(false)
    /** The first read finished (so an empty list means "No contacts", not "still reading"). */
    val loaded: StateFlow<Boolean> = _loaded

    val prefs = ContactPrefs(context)
    private val loadLock = Mutex()
    private var observer: ContentObserver? = null
    private var reload: Job? = null
    @Volatile private var frozen = false

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun canCall() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    /** Re-checks the permission: starts reading and observing when it was just granted, forgets everything when revoked. */
    fun refreshAccess() {
        if (frozen) return
        val now = hasPermission()
        _granted.value = now
        if (now) {
            if (observer == null) {
                val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) = scheduleReload()
                }
                runCatching { context.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, o) }
                    .onSuccess { observer = o }
                scope.launch(Dispatchers.IO) { load() }
            }
        } else {
            stopObserving()
            _contacts.value = emptyList()
            _loaded.value = false
        }
    }

    /** Edits come in bursts (a sync touches many rows): one read half a second after the last change. */
    private fun scheduleReload() {
        reload?.cancel()
        reload = scope.launch(Dispatchers.IO) {
            delay(DEBOUNCE_MS)
            load()
        }
    }

    private suspend fun load() = loadLock.withLock {
        if (!hasPermission() || frozen) return@withLock
        val list = runCatching { queryContacts(context) }.getOrNull() ?: return@withLock
        _contacts.value = ContactOrder.sort(list)
        _loaded.value = true
    }

    /** The contact's phone numbers, in chooser order (default first, then last used). Call off the main thread. */
    suspend fun numbers(contact: Contact): List<PhoneNumber> = withContext(Dispatchers.IO) {
        NumberOrder.sort(numbersForTest?.invoke(contact) ?: queryNumbers(context, contact.id), prefs.lastNumber(contact))
    }

    /** Tests: a contact's raw numbers instead of the provider's. */
    @VisibleForTesting
    var numbersForTest: ((Contact) -> List<PhoneNumber>)? = null

    /**
     * A video-call entry for the contact, when an installed app (WhatsApp, Meet, Signal…) registered one: the same rows
     * the phone's own contacts app shows as "Video call". Null when none. Call off the main thread.
     */
    suspend fun videoCall(contact: Contact): VideoCall? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID, ContactsContract.Data.MIMETYPE),
                "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} LIKE ?",
                arrayOf(contact.id.toString(), "%video%"),
                null,
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val mime = c.getString(1).orEmpty()
                val app = when {
                    "whatsapp" in mime -> "WhatsApp"
                    "tachyon" in mime || "meet" in mime -> "Meet"
                    "signal" in mime -> "Signal"
                    "telegram" in mime -> "Telegram"
                    else -> ""
                }
                VideoCall(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, c.getLong(0)), mime, app)
            }
        }.getOrNull()
    }

    private fun stopObserving() {
        observer?.let { runCatching { context.contentResolver.unregisterContentObserver(it) } }
        observer = null
        reload?.cancel()
    }

    fun close() = stopObserving()

    /** Screenshot and unit tests: a fixed list, as if read from the provider (and no provider reads afterwards). */
    @VisibleForTesting
    fun publishForTest(list: List<Contact>, granted: Boolean = true) {
        frozen = true
        stopObserving()
        _granted.value = granted
        _contacts.value = if (granted) ContactOrder.sort(list) else emptyList()
        _loaded.value = granted
    }

    companion object {
        const val DEBOUNCE_MS = 500L

        /** Callable contacts only (HAS_PHONE_NUMBER), five columns. */
        fun queryContacts(context: Context): List<Contact> {
            val out = ArrayList<Contact>()
            context.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(
                    ContactsContract.Contacts._ID,
                    ContactsContract.Contacts.LOOKUP_KEY,
                    ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                    ContactsContract.Contacts.STARRED,
                    ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
                ),
                "${ContactsContract.Contacts.HAS_PHONE_NUMBER} = 1",
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(2)?.trim().orEmpty()
                    if (name.isEmpty()) continue
                    out += Contact(c.getLong(0), c.getString(1).orEmpty(), name, c.getInt(3) == 1, c.getString(4))
                }
            }
            return out
        }

        /** A contact's raw phone numbers (provider order). Call off the main thread. */
        fun queryNumbers(context: Context, contactId: Long): List<PhoneNumber> {
            val raw = ArrayList<PhoneNumber>()
            runCatching {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.LABEL,
                        ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
                        ContactsContract.CommonDataKinds.Phone.IS_PRIMARY,
                    ),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(contactId.toString()),
                    null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val number = c.getString(0)?.trim().orEmpty()
                        if (number.isEmpty()) continue
                        val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, c.getInt(1), c.getString(2)).toString()
                        raw += PhoneNumber(number, label, primary = c.getInt(3) == 1 || c.getInt(4) == 1)
                    }
                }
            }
            return raw
        }
    }
}

/**
 * Round contact photos at arc-icon size: decoded off the main thread from the provider's thumbnail (sub-sampled, then
 * scaled and circle-cropped once), kept in a small LRU beside the app icons. Dropped on memory pressure.
 */
object ContactPhotos {
    private val cache = object : LruCache<String, ImageBitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    private val decode = Dispatchers.IO.limitedParallelism(2)

    private fun key(c: Contact, px: Int) = "${c.key}|${c.photoUri}|$px"

    fun cached(c: Contact, px: Int): ImageBitmap? {
        if (c.photoUri == null) return null
        cache.get(key(c, px))?.let { return it }
        // Screenshot tests only (empty in the app): a fake photo, cropped at whatever size the arc asks for.
        return testSources[c.key]?.let { circle(it, px).asImageBitmap().also { b -> cache.put(key(c, px), b) } }
    }

    private val testSources = HashMap<String, Bitmap>()

    suspend fun load(context: Context, c: Contact, px: Int): ImageBitmap? {
        val uri = c.photoUri ?: return null
        cached(c, px)?.let { return it }
        return withContext(decode) {
            runCatching { render(context, Uri.parse(uri), px) }.getOrNull()?.also { cache.put(key(c, px), it) }
        }
    }

    private fun render(context: Context, uri: Uri, px: Int): ImageBitmap? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
        val src = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        return circle(src, px).asImageBitmap()
    }

    /** Centre-cropped to a circle of [px]. */
    fun circle(src: Bitmap, px: Int): Bitmap {
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val side = minOf(src.width, src.height).toFloat()
        val scale = px / side
        val m = Matrix().apply {
            postTranslate(-(src.width - side) / 2f, -(src.height - side) / 2f)
            postScale(scale, scale)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
        }
        Canvas(out).drawCircle(px / 2f, px / 2f, px / 2f, paint)
        return out
    }

    fun trim() = cache.evictAll()

    /** Screenshot tests: a photo as if decoded from the provider (at any size). */
    @VisibleForTesting
    fun putForTest(c: Contact, bitmap: Bitmap) {
        testSources[c.key] = bitmap
    }
}
