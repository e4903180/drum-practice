package drum.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import drum.core.AlphaTex
import drum.core.ChartEditor
import drum.core.Hit
import drum.core.PassRecord
import drum.core.PassTracker
import drum.core.PracticeLog
import drum.core.PracticeReport
import drum.core.ScoredPass
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import drum.core.Instrument
import drum.core.PracticeSession
import drum.core.StepSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

private enum class Mode { Play, Loop, Edit }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PracticeScreen(song: Song, store: SongStore, onBack: () -> Unit) {
    val context = LocalContext.current
    val editor = remember(song.id) { ChartEditor(song.loadChart()) }
    var chartVersion by remember { mutableIntStateOf(0) } // bumps after each edit
    // Edits never change the beat grid, so one session (speed, loop) lives for the whole screen.
    val session = remember(song.id) { PracticeSession(editor.chart) }
    var mode by remember { mutableStateOf(Mode.Play) }
    var speed by remember { mutableFloatStateOf(1f) }
    var playing by remember { mutableStateOf(false) }
    var loopFirstBeat by remember { mutableStateOf<Double?>(null) }
    var loopBars by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // Manual correction (EditPanel). brush = null: select a step, then edit it.
    val original = remember(song.id) { song.loadOriginalChart() }
    val selection = remember(song.id) { StepSelection(editor) }
    var selectionVersion by remember { mutableIntStateOf(0) }
    var brush by remember { mutableStateOf<Instrument?>(null) }
    var listenDrums by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var chartView by remember { mutableStateOf<ChartView?>(null) }

    fun chartChanged() { dirty = true; chartVersion++ }
    fun saveIfDirty() {
        if (!dirty) return
        try {
            store.saveChart(song, editor.chart)
            dirty = false
            saveError = null
        } catch (e: IOException) {
            saveError = "鼓譜沒有存成功：${e.message}" // stays dirty, so the next edit or exit retries
        }
    }
    // Save shortly after each edit, and at once when leaving the song or the app.
    LaunchedEffect(chartVersion) { delay(500); saveIfDirty() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { saveIfDirty() }
    DisposableEffect(song.id) { onDispose { saveIfDirty() } }

    val player = remember(song.id) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(song.backingFile.toURI().toString()))
            prepare()
        }
    }
    DisposableEffect(song.id) { onDispose { player.release() } }
    // While correcting, the drum stem can replace the drumless backing, at the same position.
    val audioFile = if (mode == Mode.Edit && listenDrums) song.drumsFile else song.backingFile
    LaunchedEffect(audioFile) {
        val item = MediaItem.fromUri(audioFile.toURI().toString())
        if (player.currentMediaItem != item) {
            player.setMediaItem(item, player.currentPosition)
            player.prepare()
        }
    }

    // Practice video: records the camera, the sound, the hits and the song position together.
    val takeStore = remember(song.id) { TakeStore(context, song) }
    val capture = remember(song.id) { TakeCapture(context, takeStore) }
    var showRecorder by remember { mutableStateOf(false) }
    var showTakes by remember { mutableStateOf(false) }
    DisposableEffect(song.id) { onDispose { capture.stop() } }

    // Scoring (feature 2 groundwork): hits from an e-drum (MIDI) or the mic.
    var input by remember { mutableStateOf<HitInput?>(null) }
    var inputError by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<PracticeReport?>(null) }
    val latencyMs = remember {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("latency_ms", 0)
    }
    val tracker = remember(song.id) { PassTracker(latencyMs.toDouble()) }
    val practiceHistory = remember(song.id) { PracticeHistory(song) }
    var history by remember(song.id) { mutableStateOf(emptyList<PassRecord>()) }
    var historyError by remember { mutableStateOf<String?>(null) }
    var showTutor by remember { mutableStateOf(false) }
    LaunchedEffect(song.id) {
        val old = withContext(Dispatchers.IO) { practiceHistory.load() }
        history = old + history // passes finished while loading stay last
    }
    fun finishPass(pass: ScoredPass) {
        report = pass.report
        val source = input?.source ?: return
        if (!PracticeLog.worthLogging(pass)) return
        val record = PassRecord.of(pass, editor.chart, source, System.currentTimeMillis(), latencyMs.toDouble())
        history = history + record
        try {
            practiceHistory.append(record)
        } catch (e: IOException) {
            historyError = "練習紀錄沒有存成功：${e.message}"
        }
    }
    fun position() = player.currentPosition / 1000.0
    /** Scores what was played so far and starts a new pass at [nextSec]. Uses the speed it was played at. */
    fun cutPass(nextSec: Double = position()) {
        if (input == null) return
        tracker.cut(editor.chart, position(), session.speed).forEach(::finishPass)
        tracker.start(nextSec)
    }
    fun seekTo(sec: Double) {
        val target = sec.coerceAtLeast(0.0)
        cutPass(nextSec = target)
        player.seekTo((target * 1000).toLong())
    }
    fun stopInput() {
        input?.stop()
        cutPass()
        input = null
    }
    fun startInput() {
        val midi = MidiHitInput(context)
        val inp: HitInput = if (midi.available()) midi else MicHitInput(capture::onAudio)
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        tracker.start(position()); report = null; inputError = null
        val onHit = { raw: RawHit ->
            capture.onHit(raw)
            main.post {
                // nanoTime of the hit -> song time, minus measured input latency
                val ageSec = (System.nanoTime() - raw.nanos) / 1e9
                val t = player.currentPosition / 1000.0 - (ageSec + latencyMs / 1000.0) * speed
                // hits while paused have no song time
                if (playing) tracker.add(Hit(t, raw.instrument, raw.velocity, raw.source))
            }
            Unit
        }
        val onError = { message: String ->
            main.post { if (input === inp) { stopInput(); inputError = message } }
            Unit
        }
        try {
            inp.start(onHit, onError)
            input = inp
        } catch (e: IllegalStateException) { // unplugged just now, or the mic is in use
            inp.stop()
            inputError = e.message
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startInput()
    }
    DisposableEffect(song.id) { onDispose { cutPass(); input?.stop() } } // keep the pass when leaving the screen

    // Re-render the chart when it changes or the edit grid toggles.
    LaunchedEffect(chartView, chartVersion, mode == Mode.Edit) {
        chartView?.render(AlphaTex.render(editor.chart, editGrid = mode == Mode.Edit))
        loopBars?.let { (a, b) -> chartView?.setLoopBars(a, b) }
    }
    LaunchedEffect(chartView, chartVersion, selectionVersion, mode, brush) {
        val beat = selection.beat.takeIf { mode == Mode.Edit && brush == null }
        chartView?.setSelection(beat?.let { (it * PracticeSession.TICKS_PER_BEAT).roundToInt() })
    }
    LaunchedEffect(speed) {
        if (session.speed != speed.toDouble()) cutPass() // one pass = one speed
        session.setSpeed(speed.toDouble())
        player.playbackParameters = PlaybackParameters(speed, 1f) // pitch stays the same
    }
    // Position loop: move the cursor and wrap at the loop end. ~60 Hz.
    LaunchedEffect(playing, session) {
        while (playing) {
            val pos = player.currentPosition / 1000.0
            if (player.isPlaying) capture.onPosition(pos, speed.toDouble(), session.loopTimes())
            val ended = player.playbackState == Player.STATE_ENDED
            val seekTo = if (ended) session.seekAtSongEnd(pos) else session.seekIfNeeded(pos)
            seekTo?.let {
                val end = session.loopTimes()?.second
                if (input != null && end != null && (ended || pos >= end)) {
                    // at the song end, the pass is only as long as the audio
                    tracker.wrap(editor.chart, it, minOf(pos, end), session.speed)?.let(::finishPass)
                } else cutPass(nextSec = it)
                player.seekTo((it * 1000).roundToInt().toLong())
            }
            if (input != null) tracker.poll(editor.chart, position(), session.speed)?.let(::finishPass)
            chartView?.setTick(session.alphaTabTickAt(pos))
            if (ended && seekTo == null) {
                playing = false
                player.pause() // or the next seek would start playing by itself
                cutPass()
            }
            delay(16)
        }
    }

    fun onBeatTapped(tick: Int) {
        val beat = tick.toDouble() / PracticeSession.TICKS_PER_BEAT
        when (mode) {
            Mode.Play -> seekTo(editor.chart.tempoMap.timeAt(beat))
            Mode.Loop -> {
                val first = loopFirstBeat
                if (first == null) {
                    loopFirstBeat = beat
                } else {
                    val loop = session.setLoop(first, beat)
                    val bpb = editor.chart.beatsPerBar
                    loopBars = (loop.startBeat / bpb).toInt() to (loop.endBeat / bpb).toInt()
                    chartView?.setLoopBars(loopBars!!.first, loopBars!!.second)
                    loopFirstBeat = null
                    seekTo(session.startTime())
                    mode = Mode.Play
                }
            }
            Mode.Edit -> {
                val b = brush
                if (b != null) {
                    editor.toggle(beat, b)
                    chartChanged()
                } else {
                    selection.select(beat)
                    selectionVersion++
                    // so that Play starts at the step being corrected
                    if (!playing) seekTo(editor.chart.tempoMap.timeAt(beat))
                }
            }
        }
    }

    if (showTakes) {
        TakesScreen(takeStore, onBack = { showTakes = false })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(song.title, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                actions = {
                    IconButton(enabled = !capture.busy, onClick = { showRecorder = !showRecorder }) {
                        Icon(Icons.Filled.Videocam, "練習錄影")
                    }
                    IconButton(enabled = !capture.busy, onClick = {
                        player.pause(); playing = false; showRecorder = false; showTakes = true
                    }) { Icon(Icons.Filled.VideoLibrary, "回放") }
                    IconButton(onClick = { showTutor = true }) { Icon(Icons.Filled.School, "家教") }
                    if (mode == Mode.Edit) {
                        IconButton(enabled = editor.canUndo, onClick = { editor.undo(); chartChanged() }) {
                            Icon(Icons.AutoMirrored.Filled.Undo, "復原")
                        }
                        IconButton(enabled = editor.canRedo, onClick = { editor.redo(); chartChanged() }) {
                            Icon(Icons.AutoMirrored.Filled.Redo, "重做")
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (mode == Mode.Edit) {
                    EditPanel(
                        selection = selection,
                        revision = chartVersion to selectionVersion,
                        brush = brush,
                        onBrush = { brush = it },
                        onSelectionChanged = { selectionVersion++ },
                        onChartChanged = ::chartChanged,
                        listenDrums = if (song.drumsFile.exists()) listenDrums else null,
                        onListenDrums = { listenDrums = it },
                        canRevert = editor.differsFrom(original),
                        onRevert = { editor.revertTo(original); chartChanged() },
                    )
                }
                saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                inputError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                historyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                report?.let { r ->
                    val tendency = when {
                        r.meanOffsetMs < -10 -> "偏快 ${(-r.meanOffsetMs).roundToInt()} ms"
                        r.meanOffsetMs > 10 -> "偏慢 ${r.meanOffsetMs.roundToInt()} ms"
                        else -> "時間點很準"
                    }
                    Text(
                        "上一遍：命中 ${(r.accuracy * 100).roundToInt()}%（${r.hitCount}/${r.notes.size}），$tendency，" +
                            "穩定度 ±${r.offsetStdMs.roundToInt()} ms，多打 ${r.extraHits.size} 下",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (mode == Mode.Loop) {
                    Text(if (loopFirstBeat == null) "點循環起點的小節" else "再點循環終點的小節",
                        style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("速度 ${(speed * 100).roundToInt()}%", Modifier.width(96.dp))
                    Slider(value = speed, onValueChange = { speed = (it * 20).roundToInt() / 20f },
                        valueRange = 0.5f..1.5f, steps = 19, modifier = Modifier.weight(1f))
                }
                // wraps: with a loop set, the chips don't fit on one line of a phone
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledIconButton(onClick = {
                        if (playing) player.pause() else {
                            if (player.playbackState == Player.STATE_ENDED) seekTo(session.startTime())
                            player.play()
                        }
                        playing = !playing
                    }) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "播放") }
                    FilterChip(selected = mode == Mode.Loop, onClick = {
                        mode = if (mode == Mode.Loop) Mode.Play else Mode.Loop; loopFirstBeat = null
                    }, label = { Text("設定循環") })
                    if (loopBars != null) {
                        AssistChip(onClick = {
                            session.clearLoop(); loopBars = null; chartView?.setLoopBars(null, null)
                        }, label = { Text("取消循環 ${loopBars!!.first + 1}–${loopBars!!.second} 小節") })
                    }
                    FilterChip(selected = input != null, enabled = !capture.busy, onClick = {
                        when {
                            input != null -> stopInput()
                            MidiHitInput(context).available() -> startInput()
                            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED -> startInput()
                            else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }, label = { Text(if (input != null) "評分中（${input!!.name}）" else "評分") })
                    FilterChip(selected = mode == Mode.Edit, enabled = !capture.busy, onClick = {
                        saveIfDirty()
                        mode = if (mode == Mode.Edit) Mode.Play else Mode.Edit
                    }, label = { Text("修正鼓譜") })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            ChartWebView(
                modifier = Modifier.fillMaxSize(),
                onBeatTapped = ::onBeatTapped,
                onReady = { chartView = it },
            )
            if (showRecorder) {
                RecordPanel(
                    capture = capture,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    onStart = {
                        if (mode == Mode.Edit) mode = Mode.Play
                        if (input == null) startInput()
                        input?.let { TakeCapture.Setup(editor.chart, latencyMs.toDouble(), it.name, it is MicHitInput) }
                    },
                    onSaved = { if (it) { player.pause(); playing = false; stopInput(); showRecorder = false; showTakes = true } },
                )
            }
        }
    }

    if (showTutor) {
        TutorSheet(editor.chart, history, onDismiss = { showTutor = false }, onApply = { step ->
            showTutor = false
            cutPass() // before the loop changes
            speed = step.speed.toFloat()
            val bpb = editor.chart.beatsPerBar
            val bars = step.bars
            if (bars == null) {
                session.clearLoop(); loopBars = null; chartView?.setLoopBars(null, null)
            } else {
                // setLoop widens to whole bars, so point inside the first and last bar.
                session.setLoop(bars.fromBeat(bpb) + 0.5, bars.toBeat(bpb) - 0.5)
                loopBars = (bars.first - 1) to bars.last
                chartView?.setLoopBars(bars.first - 1, bars.last)
            }
            seekTo(session.startTime())
        })
    }
}
