package drum.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import drum.core.Chart
import drum.core.Take
import drum.core.TakeHit
import drum.core.TakeSegment
import drum.core.TakeTimelineBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedOutputStream

/**
 * Records one take: camera video (without sound), mic sound, hits and song
 * position, all stamped with System.nanoTime() relative to the start.
 *
 * The sound comes from our own mic stream and not from CameraX, because the
 * onset detector needs the mic at the same time and its samples have exact
 * timestamps. See ADR-0009.
 */
class TakeCapture(private val context: Context, private val store: TakeStore) {
    class Setup(val chart: Chart, val latencyMs: Double, val inputName: String, val inputIsMic: Boolean)

    private class Active(val setup: Setup, val files: TakeFiles, val createdAtMs: Long, val startNanos: Long) {
        val timeline = TakeTimelineBuilder()
        val hits = ArrayList<TakeHit>()
        val pcm = BufferedOutputStream(files.rawAudio.outputStream())
        var audioStartNanos: Long? = null
        var audioSamples = 0L
        var audioClosed = false
        var videoStartNanos: Long? = null
        val videoDone = CompletableDeferred<Boolean>()
        var recording: Recording? = null
        var extraMic: MicHitInput? = null
        fun sec(nanos: Long) = (nanos - startNanos) / 1e9
    }

    /** Recording or still saving. */
    var busy by mutableStateOf(false)
        private set
    var recordingSinceNanos by mutableStateOf<Long?>(null)
        private set
    /** Result of the last take: null, or a message when it wasn't saved or is incomplete. */
    var message by mutableStateOf<String?>(null)
        private set
    /** Goes up each time a take was saved. */
    var savedCount by mutableIntStateOf(0)
        private set

    @Volatile private var active: Active? = null
    // Not tied to the screen, so leaving it still saves the take.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun start(video: VideoCapture<Recorder>, setup: Setup) {
        if (busy) return
        message = null
        val now = System.currentTimeMillis()
        val a = Active(setup, store.create(now), now, System.nanoTime())
        busy = true
        recordingSinceNanos = a.startNanos
        active = a
        // With an e-drum the mic is free: use it for the sound of the room.
        if (!setup.inputIsMic && granted(context, Manifest.permission.RECORD_AUDIO)) {
            val mic = MicHitInput(::onAudio)
            try {
                mic.start(onHit = {}, onError = { message = it })
                a.extraMic = mic
            } catch (e: IllegalStateException) { // the video and the hits still work without it
                message = e.message
            }
        }
        a.recording = video.output.prepareRecording(context, FileOutputOptions.Builder(a.files.video).build())
            .start(ContextCompat.getMainExecutor(context)) { ev -> onVideoEvent(a, ev) }
    }

    private fun onVideoEvent(a: Active, ev: VideoRecordEvent) {
        val nanos = System.nanoTime()
        when (ev) {
            is VideoRecordEvent.Finalize -> {
                a.videoDone.complete(ev.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA && a.files.video.length() > 0)
                // The camera can end by itself: app in the background, storage full.
                if (active === a) {
                    if (ev.hasError()) message = "錄影中斷，已保留中斷前的部分"
                    stop()
                }
            }
            else -> {
                // Now minus the recorded length = when the first frame was taken, plus
                // encoder and event delay. The smallest value has the least delay.
                val recorded = ev.recordingStats.recordedDurationNanos
                if (recorded > 0) a.videoStartNanos = minOf(a.videoStartNanos ?: Long.MAX_VALUE, nanos - recorded)
            }
        }
    }

    /** Any thread. */
    fun onHit(raw: RawHit) {
        val a = active ?: return
        synchronized(a) { a.hits += TakeHit(a.sec(raw.nanos), raw.instrument, raw.velocity, raw.source) }
    }

    /** Mic thread. */
    fun onAudio(block: FloatArray, count: Int, startNanos: Long) {
        val a = active ?: return
        synchronized(a) {
            if (a.audioClosed) return
            val first = a.audioStartNanos ?: startNanos.also { a.audioStartNanos = it }
            // The WAV has no timestamps, so lost samples become silence, or all later sound would be early.
            val due = first + (a.audioSamples * 1e9 / MicHitInput.SAMPLE_RATE).toLong()
            val lost = (startNanos - due) * MicHitInput.SAMPLE_RATE / 1_000_000_000L
            if (lost > MicHitInput.SAMPLE_RATE / 10) {
                a.pcm.write(ByteArray(lost.toInt() * 2))
                a.audioSamples += lost
            }
            a.audioSamples += count
            for (i in 0 until count) {
                val s = (block[i].coerceIn(-1f, 1f) * 32767f).toInt()
                a.pcm.write(s and 0xFF)
                a.pcm.write((s shr 8) and 0xFF)
            }
        }
    }

    /** Main thread, every player position update while audio is playing. */
    fun onPosition(songSec: Double, speed: Double, loop: Pair<Double, Double>?) {
        val a = active ?: return
        a.timeline.onPosition(a.sec(System.nanoTime()), songSec, speed, loop)
    }

    fun stop() {
        val a = active ?: return
        active = null
        val endNanos = System.nanoTime()
        recordingSinceNanos = null
        a.recording?.stop()
        scope.launch {
            try {
                val hasVideo = withTimeoutOrNull(10_000) { a.videoDone.await() } ?: false
                withContext(Dispatchers.IO) { a.extraMic?.stop() }
                val segments = a.timeline.build()
                if (segments.isEmpty()) {
                    withContext(Dispatchers.IO) { synchronized(a) { a.audioClosed = true; a.pcm.close() }; store.delete(a.files) }
                    message = "錄影時沒有播放伴奏，沒有鼓譜可以對照，所以沒有存檔"
                    return@launch
                }
                withContext(Dispatchers.IO) { save(a, segments, endNanos, hasVideo) }
                if (!hasVideo) message = "影像沒有錄到，只存了聲音和鼓點"
                savedCount++
            } catch (e: Exception) {
                message = "存檔失敗：${e.message}"
            } finally {
                busy = false
            }
        }
    }

    private fun save(a: Active, segments: List<TakeSegment>, endNanos: Long, hasVideo: Boolean) {
        val hits = synchronized(a) {
            a.audioClosed = true
            a.pcm.close()
            a.hits.toList()
        }
        val videoStart = if (hasVideo) a.sec(a.videoStartNanos ?: a.startNanos) else null
        var audioStart = a.audioStartNanos?.let(a::sec)
        if (audioStart != null) {
            // Cut the sound to start a fixed time before the video, so the replay
            // can move one against the other without going below zero.
            val wanted = videoStart?.minus(AUDIO_LEAD_SEC) ?: audioStart
            val skip = Math.round((wanted - audioStart) * MicHitInput.SAMPLE_RATE)
            Wav.fromPcm(a.files.rawAudio, a.files.audio, MicHitInput.SAMPLE_RATE, skip)
            audioStart += skip.toDouble() / MicHitInput.SAMPLE_RATE
        }
        a.files.rawAudio.delete()
        store.save(
            a.files,
            Take(
                createdAtMs = a.createdAtMs, durationSec = a.sec(endNanos), chart = a.setup.chart,
                segments = segments, hits = hits, latencyMs = a.setup.latencyMs, inputName = a.setup.inputName,
                videoStartSec = videoStart, audioStartSec = audioStart,
            ),
        )
    }

    companion object {
        const val AUDIO_LEAD_SEC = 0.5
    }
}

internal fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/**
 * Small camera preview over the chart with record/stop. [onStart] turns the hit
 * input on and returns what the take needs to remember, or null if the input failed.
 */
@SuppressLint("SourceLockedOrientationActivity")
@Composable
fun RecordPanel(
    capture: TakeCapture,
    modifier: Modifier = Modifier,
    onStart: () -> TakeCapture.Setup?,
    onSaved: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val hasMidi = remember { MidiHitInput(context).available() }
    fun ready() = granted(context, Manifest.permission.CAMERA) &&
        (hasMidi || granted(context, Manifest.permission.RECORD_AUDIO))
    var allowed by remember { mutableStateOf(ready()) }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = ready(); asked = true
    }
    LaunchedEffect(Unit) {
        val missing = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).filterNot { granted(context, it) }
        if (missing.isNotEmpty()) ask.launch(missing.toTypedArray())
    }

    var front by remember { mutableStateOf(true) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val previewView = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val video = remember {
        VideoCapture.withOutput(
            Recorder.Builder().setQualitySelector(
                QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)),
            ).build(),
        )
    }
    DisposableEffect(allowed, front) {
        var provider: ProcessCameraProvider? = null
        var disposed = false
        if (allowed) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (disposed) return@addListener
                try {
                    val p = future.get().also { provider = it }
                    val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                    val other = if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                    val preview = Preview.Builder().build().apply { surfaceProvider = previewView.surfaceProvider }
                    p.unbindAll()
                    p.bindToLifecycle(activity, if (p.hasCamera(wanted)) wanted else other, preview, video)
                    cameraError = null
                } catch (e: Exception) {
                    cameraError = "相機打不開：${e.message}"
                }
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose {
            disposed = true
            capture.stop()
            provider?.unbindAll()
        }
    }

    val recordingSince = capture.recordingSinceNanos
    val view = LocalView.current
    // The phone stands untouched during a take: keep the screen on, and don't let a
    // rotation restart the activity.
    DisposableEffect(recordingSince != null) {
        val before = activity.requestedOrientation
        if (recordingSince != null) {
            view.keepScreenOn = true
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        }
        onDispose {
            view.keepScreenOn = false
            activity.requestedOrientation = before
        }
    }
    val savedAtOpen = remember { capture.savedCount }
    LaunchedEffect(capture.savedCount) { if (capture.savedCount > savedAtOpen) onSaved(true) }

    var elapsed by remember { mutableIntStateOf(0) }
    LaunchedEffect(recordingSince) {
        while (recordingSince != null) {
            elapsed = ((System.nanoTime() - recordingSince) / 1_000_000_000L).toInt()
            delay(250)
        }
    }

    ElevatedCard(modifier.width(168.dp)) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (allowed) {
                AndroidView({ previewView }, Modifier.fillMaxWidth().height(200.dp))
            } else if (asked) {
                Text("需要相機和麥克風權限才能錄影，請到系統設定開啟。", style = MaterialTheme.typography.bodySmall)
            }
            (cameraError ?: capture.message)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (recordingSince == null) {
                    IconButton(enabled = allowed && cameraError == null && !capture.busy, onClick = { onStart()?.let { capture.start(video, it) } }) {
                        Icon(Icons.Filled.FiberManualRecord, "開始錄影", tint = Color(0xFFC62828))
                    }
                    IconButton(enabled = !capture.busy, onClick = { front = !front }) {
                        Icon(Icons.Filled.Cameraswitch, "換鏡頭")
                    }
                } else {
                    IconButton(onClick = { capture.stop() }) { Icon(Icons.Filled.Stop, "停止錄影") }
                    Text("%d:%02d".format(elapsed / 60, elapsed % 60))
                }
            }
            Text(
                when {
                    recordingSince != null -> "按播放開始打，打完按停止"
                    capture.busy -> "存檔中…"
                    hasMidi -> "輸入：電子鼓"
                    else -> "請戴耳機聽伴奏，麥克風才不會收到"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
