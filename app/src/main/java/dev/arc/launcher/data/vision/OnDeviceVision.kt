package dev.arc.launcher.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One image label from the on-device labeler ("Dog", 0.92). */
data class VisionLabel(val text: String, val confidence: Float)

/** One decoded barcode / QR code. [kind] is a short human word ("link", "Wi-Fi", "product code", …). */
data class VisionBarcode(val value: String, val kind: String)

/**
 * What the phone itself could see in a photo, without the internet: printed text (OCR), a few labels and any
 * barcodes. Used both as hints for the vision model and as the whole answer when offline.
 */
data class VisionHints(
    val text: String = "",
    val labels: List<VisionLabel> = emptyList(),
    val barcodes: List<VisionBarcode> = emptyList(),
) {
    val isEmpty get() = text.isBlank() && labels.isEmpty() && barcodes.isEmpty()
    val hasText get() = text.isNotBlank()

    /** Labels worth mentioning: confident ones, best first, at most [max]. */
    fun topLabels(max: Int = 5, minConfidence: Float = MIN_LABEL_CONFIDENCE): List<VisionLabel> =
        labels.filter { it.confidence >= minConfidence }.sortedByDescending { it.confidence }
            .distinctBy { it.text.lowercase() }.take(max)

    /**
     * The hints as a compact block for the model's prompt. Text read by OCR is quoted and capped; the model is
     * told it may contain errors. Empty string when there is nothing.
     */
    fun formatForPrompt(maxText: Int = MAX_PROMPT_TEXT): String = buildString {
        if (hasText) {
            val t = cleanOcr(text)
            append("Text read on the phone (OCR, may contain errors):\n\"\"\"\n")
            append(if (t.length > maxText) t.take(maxText).trimEnd() + " …" else t)
            append("\n\"\"\"\n")
        }
        val top = topLabels()
        if (top.isNotEmpty()) {
            append("On-device image labels: ")
            append(top.joinToString(", ") { "${it.text} (${(it.confidence * 100).toInt()}%)" })
            append('\n')
        }
        if (barcodes.isNotEmpty()) {
            append("Barcodes: ")
            append(barcodes.take(3).joinToString("; ") { "${it.kind}: ${it.value.take(200)}" })
            append('\n')
        }
    }.trimEnd()

    companion object {
        const val MIN_LABEL_CONFIDENCE = 0.6f
        const val MAX_PROMPT_TEXT = 1500

        /** OCR lines joined back into readable text: trims each line, drops empty lines, collapses spaces. */
        fun cleanOcr(raw: String): String = raw.lines()
            .map { it.replace(Regex("[ \\t]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }
}

/** Runs the on-device analysis. The production one is [MlKitVision]; tests pass a fake. */
fun interface VisionAnalyzer {
    suspend fun analyze(bitmap: Bitmap): VisionHints
}

/**
 * Free, offline helpers from Google ML Kit (Play-services "thin" variants: the models live in Google Play
 * services and are downloaded on demand, so the APK stays small).
 *
 * Text recognition uses the Latin-script recognizer. ML Kit's on-device text recognition v2 supports Latin,
 * Chinese, Devanagari, Japanese and Korean scripts only: **Arabic script is not supported**, so Arabic text is
 * left to the vision model (online). Each step fails soft: a missing model (still downloading, or a phone without
 * Play services) simply yields no hints for that step.
 */
class MlKitVision(private val stepTimeoutMs: Long = STEP_TIMEOUT_MS) : VisionAnalyzer {
    private val text by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val labeler by lazy { ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.5f).build()) }
    private val scanner by lazy { BarcodeScanning.getClient() }

    override suspend fun analyze(bitmap: Bitmap): VisionHints = coroutineScope {
        val image = InputImage.fromBitmap(bitmap, 0)
        val ocr = async { step("ocr") { text.process(image).await().text } }
        val labels = async {
            step("labels") { labeler.process(image).await().map { VisionLabel(it.text, it.confidence) } }
        }
        val codes = async {
            step("barcodes") {
                scanner.process(image).await().mapNotNull { b ->
                    val v = (b.displayValue ?: b.rawValue)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    VisionBarcode(v, barcodeKind(b.valueType))
                }
            }
        }
        VisionHints(ocr.await().orEmpty(), labels.await().orEmpty(), codes.await().orEmpty())
    }

    private suspend fun <T> step(name: String, block: suspend () -> T): T? =
        withTimeoutOrNull(stepTimeoutMs) {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "on-device $name unavailable: ${e.javaClass.simpleName}")
                null
            }
        }

    /**
     * Asks Google Play services to download the OCR/barcode models now (best effort), so the first photo
     * already gets on-device hints. Safe to call repeatedly.
     */
    fun prefetch(context: Context) {
        runCatching {
            val apis = listOf<Any>(text, scanner, labeler).filterIsInstance<OptionalModuleApi>()
            if (apis.isEmpty()) return
            val req = ModuleInstallRequest.newBuilder().apply { apis.forEach { addApi(it) } }.build()
            ModuleInstall.getClient(context.applicationContext).installModules(req)
        }
    }

    fun close() {
        runCatching { text.close() }
        runCatching { labeler.close() }
        runCatching { scanner.close() }
    }

    companion object {
        private const val TAG = "AndyVision"
        const val STEP_TIMEOUT_MS = 6_000L

        fun barcodeKind(type: Int): String = when (type) {
            Barcode.TYPE_URL -> "link"
            Barcode.TYPE_WIFI -> "Wi-Fi"
            Barcode.TYPE_PRODUCT, Barcode.TYPE_ISBN -> "product code"
            Barcode.TYPE_CONTACT_INFO -> "contact"
            Barcode.TYPE_PHONE -> "phone number"
            Barcode.TYPE_EMAIL -> "email"
            Barcode.TYPE_SMS -> "text message"
            Barcode.TYPE_GEO -> "location"
            Barcode.TYPE_CALENDAR_EVENT -> "event"
            else -> "code"
        }
    }
}

/** Awaits a Play-services [Task] without the kotlinx-coroutines-play-services dependency. */
internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWith(Result.failure(it)) }
    addOnCanceledListener { cont.cancel() }
}
