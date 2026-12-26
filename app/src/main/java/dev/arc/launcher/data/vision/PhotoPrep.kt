package dev.arc.launcher.data.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import dev.arc.launcher.data.ai.ImagePart
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** A photo ready to analyse and send: upright, at most [PhotoPrep.MAX_SIDE] px, JPEG at most ~[PhotoPrep.MAX_BYTES]. */
class PreparedPhoto(val bitmap: Bitmap, val jpeg: ByteArray) {
    val width get() = bitmap.width
    val height get() = bitmap.height
    fun toImagePart() = ImagePart("image/jpeg", Base64.encodeToString(jpeg, Base64.NO_WRAP))
}

/** Downscaling and compression for camera photos (pure size maths split out for tests). */
object PhotoPrep {
    const val MAX_SIDE = 1024
    const val MAX_BYTES = 200_000

    /** Output size keeping the aspect ratio, so the longer side is at most [maxSide] (never upscales). */
    fun targetSize(w: Int, h: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        require(w > 0 && h > 0) { "empty image" }
        val longest = max(w, h)
        if (longest <= maxSide) return w to h
        val s = maxSide.toFloat() / longest
        return max(1, (w * s).roundToInt()) to max(1, (h * s).roundToInt())
    }

    /** Largest power-of-two decoder subsample that still leaves the longer side ≥ [maxSide] (cheap first pass). */
    fun sampleSize(w: Int, h: Int, maxSide: Int = MAX_SIDE): Int {
        var s = 1
        while (max(w, h) / (s * 2) >= maxSide) s *= 2
        return s
    }

    /** JPEG qualities tried in order until the photo fits [MAX_BYTES]. */
    val QUALITIES = listOf(85, 75, 65, 55, 45, 35)

    /** EXIF orientation → clockwise degrees. */
    fun rotationFor(exifOrientation: Int): Int = when (exifOrientation) {
        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
        else -> 0
    }

    /** Decodes [file] (EXIF-rotated, subsampled), scales it and compresses it. Null when it isn't an image. */
    fun prepare(file: File, maxSide: Int = MAX_SIDE, maxBytes: Int = MAX_BYTES): PreparedPhoto? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) }
        val raw = BitmapFactory.decodeFile(file.path, opts) ?: return null
        val degrees = runCatching {
            rotationFor(ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
        }.getOrDefault(0)
        return prepare(raw, maxSide, maxBytes, degrees)
    }

    /** Scales/rotates [src] and compresses it under [maxBytes] (lowering quality, then size, as needed). */
    fun prepare(src: Bitmap, maxSide: Int = MAX_SIDE, maxBytes: Int = MAX_BYTES, rotateDegrees: Int = 0): PreparedPhoto {
        var bmp = scaled(src, maxSide)
        if (rotateDegrees % 360 != 0) {
            val m = Matrix().apply { postRotate(rotateDegrees.toFloat()) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp && bmp !== src) bmp.recycle()
            bmp = r
        }
        var side = max(bmp.width, bmp.height)
        while (true) {
            for (q in QUALITIES) {
                val bytes = compress(bmp, q)
                if (bytes.size <= maxBytes) return PreparedPhoto(bmp, bytes)
            }
            if (side <= 256) return PreparedPhoto(bmp, compress(bmp, QUALITIES.last()))
            side = (side * 0.75f).roundToInt()
            bmp = scaled(bmp, side)
        }
    }

    private fun scaled(src: Bitmap, maxSide: Int): Bitmap {
        val (w, h) = targetSize(src.width, src.height, maxSide)
        return if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun compress(bmp: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
}
