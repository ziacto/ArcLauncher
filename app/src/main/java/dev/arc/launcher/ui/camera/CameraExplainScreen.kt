package dev.arc.launcher.ui.camera

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.arc.launcher.data.vision.CameraExplainer
import dev.arc.launcher.data.vision.Explanation
import dev.arc.launcher.data.vision.MlKitVision
import dev.arc.launcher.data.vision.PhotoPrep
import dev.arc.launcher.data.vision.PreparedPhoto
import dev.arc.launcher.data.vision.VisionPrompts
import dev.arc.launcher.data.voice.VoiceHooks
import dev.arc.launcher.lockPortraitOnPhones
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Public entry points for "Andy, what am I looking at?". [open] launches the camera screen (system camera →
 * photo → spoken answer); [CameraExplainer.explainFile] answers about a photo without UI.
 */
object CameraExplain {
    const val EXTRA_QUESTION = "dev.arc.launcher.camera.QUESTION"

    fun open(context: Context, question: String? = null) {
        val i = Intent(context, CameraExplainActivity::class.java)
            .putExtra(EXTRA_QUESTION, question)
        if (context !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
    }

    /** Explains the photo at [photo] (deleted afterwards). See [CameraExplainer.explainFile]. */
    suspend fun explain(context: Context, photo: File, question: String = VisionPrompts.DEFAULT_QUESTION): Explanation =
        CameraExplainer.explainFile(context, photo, question)
}

class CameraExplainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lockPortraitOnPhones()
        val question = intent.getStringExtra(CameraExplain.EXTRA_QUESTION)
        setContent { CameraExplainScreen(question, onClose = ::finish) }
    }
}

// ---- State -----------------------------------------------------------------------------------------

/** Holds the photo across rotation; deletes the temp file and frees ML Kit when the screen goes away. */
class CameraExplainViewModel(app: Application) : AndroidViewModel(app) {
    private val analyzer = MlKitVision().also { it.prefetch(app) }
    private val explainer = CameraExplainer.forApp(app, analyzer)
    val lang: String = CameraExplainer.defaultLanguage(app)

    var photoFile: File? = null
        private set
    var photo by mutableStateOf<PreparedPhoto?>(null)
        private set
    var answer by mutableStateOf<Explanation?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var question by mutableStateOf(VisionPrompts.DEFAULT_QUESTION)
        private set
    /** Set once the first capture was launched, so rotation doesn't reopen the camera. */
    var captureStarted = false
    private var job: Job? = null

    /** A fresh temp file under cache/shared/ (the existing FileProvider's path); the previous one is deleted. */
    fun newCaptureFile(): File {
        deletePhoto()
        val dir = File(getApplication<Application>().cacheDir, "shared").apply { mkdirs() }
        return File(dir, "andy_camera_${System.currentTimeMillis()}.jpg").also { photoFile = it }
    }

    fun onCaptured(ok: Boolean, initialQuestion: String?) {
        val f = photoFile
        if (!ok || f == null || !f.isFile || f.length() == 0L) {
            deletePhoto()
            return
        }
        question = initialQuestion?.takeIf { it.isNotBlank() } ?: VisionPrompts.DEFAULT_QUESTION
        launchAnswer {
            val p = withContext(Dispatchers.Default) { PhotoPrep.prepare(f) }
            f.delete() // the downscaled copy in memory is all we need; nothing stays on disk
            photoFile = null
            photo = p
            p?.let { explainer.explain(it, question, lang) }
        }
    }

    fun ask(q: String) {
        val p = photo ?: return
        question = q
        launchAnswer { explainer.explain(p, q, lang, answer?.hints) }
    }

    fun readText() { val p = photo ?: return; launchAnswer { explainer.readText(p, lang, answer) } }

    fun translate() { val p = photo ?: return; launchAnswer { explainer.translate(p, lang, answer) } }

    fun more() {
        val p = photo ?: return
        val prev = answer ?: return
        launchAnswer { explainer.more(p, lang, prev) }
    }

    fun repeat() { answer?.let { speak(it.spoken) } }

    private fun launchAnswer(block: suspend () -> Explanation?) {
        job?.cancel()
        busy = true
        job = viewModelScope.launch {
            try {
                block()?.let {
                    answer = it
                    speak(it.spoken)
                }
            } finally {
                busy = false
            }
        }
    }

    private fun speak(text: String) {
        runCatching { VoiceHooks.muse?.say(text) }
    }

    private fun deletePhoto() {
        photoFile?.delete()
        photoFile = null
    }

    override fun onCleared() {
        job?.cancel()
        deletePhoto()
        analyzer.close()
    }
}

// ---- UI --------------------------------------------------------------------------------------------

private object Cam {
    val Bg = Color.Black
    val Ink = Color.White
    val Dim = Color(0xFFBDBDBD)
    val Panel = Color(0xFF1C1C1C)
    val Line = Color(0xFF5A5A5A)
    val Accent = Color(0xFFFFD600) // black on this: 15:1
}

/** The few UI strings, in English and Arabic (the launcher's two main languages). */
internal object CamText {
    private fun ar(lang: String) = lang.startsWith("ar")
    fun title(l: String) = if (ar(l)) "ماذا أرى؟" else "What am I looking at?"
    fun looking(l: String) = if (ar(l)) "أنظر…" else "Looking…"
    fun readText(l: String) = if (ar(l)) "اقرأ النص" else "Read the text"
    fun translate(l: String) = if (ar(l)) "ترجم" else "Translate"
    fun more(l: String) = if (ar(l)) "أخبرني المزيد" else "Tell me more"
    fun askVoice(l: String) = if (ar(l)) "اسأل بصوتك" else "Ask by voice"
    fun again(l: String) = if (ar(l)) "صورة جديدة" else "Take another photo"
    fun repeat(l: String) = if (ar(l)) "كرّر" else "Say it again"
    fun close(l: String) = if (ar(l)) "إغلاق" else "Close"
    fun photo(l: String) = if (ar(l)) "الصورة التي التقطتها" else "The photo you took"
    fun noCamera(l: String) = if (ar(l)) "لم أجد تطبيق كاميرا." else "No camera app found."
    fun takePhoto(l: String) = if (ar(l)) "التقط صورة" else "Take a photo"
    fun source(l: String) = if (ar(l)) "المصدر: " else "Source: "
}

private fun style(size: TextUnit, color: Color = Cam.Ink, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size, color = color, fontWeight = weight, lineHeight = size * 1.3f)

@Composable
fun CameraExplainScreen(initialQuestion: String?, onClose: () -> Unit, vm: CameraExplainViewModel = viewModel()) {
    val context = LocalContext.current
    val l = vm.lang
    var cameraMissing by androidx.compose.runtime.remember { mutableStateOf(false) }

    val capture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        vm.onCaptured(ok, initialQuestion)
        if (!ok && vm.photo == null) onClose() // cancelled the very first shot: nothing to show
    }
    val listen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) vm.ask(text)
    }

    fun takePhoto() {
        val f = vm.newCaptureFile()
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        try {
            capture.launch(uri)
        } catch (e: ActivityNotFoundException) {
            cameraMissing = true
        }
    }

    fun askByVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, l)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, CamText.title(l))
        runCatching { listen.launch(i) }
    }

    LaunchedEffect(Unit) {
        if (!vm.captureStarted) {
            vm.captureStarted = true
            takePhoto()
        }
    }

    Column(
        Modifier.fillMaxSize().background(Cam.Bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                CamText.title(l),
                Modifier.weight(1f).semantics { heading() },
                style = style(26.sp, weight = FontWeight.Bold),
            )
            CamButton(CamText.close(l), Modifier, minHeight = 56) { onClose() }
        }

        vm.photo?.let { p ->
            Image(
                p.bitmap.asImageBitmap(),
                contentDescription = CamText.photo(l),
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.Fit,
            )
        }

        val status = when {
            cameraMissing -> CamText.noCamera(l)
            vm.busy -> CamText.looking(l)
            else -> vm.answer?.spoken
        }
        if (status != null) {
            BasicText(
                status,
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                style = style(24.sp),
            )
        }
        if (!vm.busy) vm.answer?.let { a ->
            BasicText(CamText.source(l) + a.source, style = style(15.sp, Cam.Dim))
            // An AI answer can be reported from here (Play AI-generated content); offline answers aren't AI-written.
            if (!a.offline) androidx.compose.runtime.CompositionLocalProvider(
                dev.arc.launcher.ui.theme.LocalArc provides dev.arc.launcher.ui.theme.ArcColors(Cam.Accent, bg = Cam.Bg, text = Cam.Ink, textDim = Cam.Dim),
            ) {
                dev.arc.launcher.ui.muse.ReportAnswerAction(a.spoken, dev.arc.launcher.data.ai.ReportSource.CAMERA, large = true)
            }
            // Offline answer because no AI is connected: say so, with a way to connect (same line as elsewhere).
            if (a.offline && androidx.compose.runtime.remember { !dev.arc.launcher.ui.AiConnect.isConnected(context) }) {
                androidx.compose.runtime.CompositionLocalProvider(
                    dev.arc.launcher.ui.theme.LocalArc provides dev.arc.launcher.ui.theme.ArcColors(Cam.Accent, bg = Cam.Bg, text = Cam.Ink, textDim = Cam.Dim),
                ) {
                    dev.arc.launcher.ui.AiNeededNotice(dev.arc.launcher.ui.AiConnect.CAMERA, large = true, onConnect = {
                        dev.arc.launcher.data.agent.LauncherCommands.sink?.openPanel("ai")
                        onClose()
                    })
                }
            }
        }

        if (vm.photo != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CamButton(CamText.readText(l), Modifier.weight(1f)) { vm.readText() }
                CamButton(CamText.translate(l), Modifier.weight(1f)) { vm.translate() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CamButton(CamText.more(l), Modifier.weight(1f)) { vm.more() }
                CamButton(CamText.repeat(l), Modifier.weight(1f)) { vm.repeat() }
            }
            CamButton(CamText.askVoice(l), Modifier.fillMaxWidth(), accent = true) { askByVoice() }
        }
        CamButton(if (vm.photo == null) CamText.takePhoto(l) else CamText.again(l), Modifier.fillMaxWidth()) { takePhoto() }
        Spacer(Modifier.size(8.dp))
    }
}

/** A big, high-contrast button (≥ 72 dp tall) that TalkBack reads as one item. */
@Composable
private fun CamButton(title: String, modifier: Modifier, accent: Boolean = false, minHeight: Int = 72, onClick: () -> Unit) {
    val bg = if (accent) Cam.Accent else Cam.Panel
    val ink = if (accent) Color.Black else Cam.Ink
    Column(
        modifier
            .heightIn(min = minHeight.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .then(if (accent) Modifier else Modifier.border(2.dp, Cam.Line, RoundedCornerShape(14.dp)))
            .semantics(mergeDescendants = true) { contentDescription = title }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(title, style = style(20.sp, ink, FontWeight.Bold))
    }
}
