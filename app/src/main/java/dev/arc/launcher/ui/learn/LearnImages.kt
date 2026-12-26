package dev.arc.launcher.ui.learn

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import dev.arc.launcher.data.learn.LearnRepository
import dev.arc.launcher.ui.theme.LocalArc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Thumbnails for the hub: decoded off the main thread, downsampled to [MAX_EDGE_PX], kept in a small in-memory LRU
 * (8 MB) on top of the repository's capped disk cache. Only images that are actually composed are ever fetched.
 */
object LearnImages {
    private const val MAX_EDGE_PX = 720
    private val memory = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun cached(url: String): ImageBitmap? = memory.get(url)

    /** Test hook: put a ready bitmap in the memory cache (screenshots run without network). */
    fun prime(url: String, bitmap: ImageBitmap) { memory.put(url, bitmap) }

    suspend fun load(repo: LearnRepository, url: String): ImageBitmap? {
        memory.get(url)?.let { return it }
        val bytes = repo.imageBytes(url) ?: return null
        return withContext(Dispatchers.Default) { decode(bytes) }?.also { memory.put(url, it) }
    }

    internal fun decode(bytes: ByteArray): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE_PX) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }.getOrNull()
}

/** Remote picture with a quiet placeholder while it loads (or when offline). */
@Composable
fun LearnImage(url: String?, repo: LearnRepository, description: String, shape: Shape, modifier: Modifier = Modifier) {
    val c = LocalArc.current
    val image by produceState(url?.let(LearnImages::cached), url) {
        if (url != null && value == null) value = LearnImages.load(repo, url)
    }
    val img = image
    if (img != null) {
        Image(img, description, modifier.clip(shape), contentScale = ContentScale.Crop)
    } else {
        Box(modifier.clip(shape).background(c.accent.copy(alpha = .08f)))
    }
}
