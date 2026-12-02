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
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import drum.core.AlphaTex
import drum.core.ChartEditor
import drum.core.Instrument
import drum.core.PracticeSession
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class Mode { Play, Loop, Edit }

private val INSTRUMENT_LABEL = mapOf(
    Instrument.KD to "大鼓", Instrument.SD to "小鼓", Instrument.HH to "Hi-hat",
    Instrument.TT to "Tom", Instrument.CY to "銅鈸", Instrument.OT to "其他",
)

@OptIn(ExperimentalMaterial3Api::class)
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
    var editInstrument by remember { mutableStateOf(Instrument.SD) }
    var dirty by remember { mutableStateOf(false) }
    var chartView by remember { mutableStateOf<ChartView?>(null) }

    val player = remember(song.id) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(song.backingFile.toURI().toString()))
            prepare()
        }
    }
    DisposableEffect(song.id) { onDispose { player.release() } }

    // Re-render the chart when it changes or the edit grid toggles.
    LaunchedEffect(chartView, chartVersion, mode == Mode.Edit) {
        chartView?.render(AlphaTex.render(editor.chart, editGrid = mode == Mode.Edit))
        loopBars?.let { (a, b) -> chartView?.setLoopBars(a, b) }
    }
    LaunchedEffect(speed) {
        session.setSpeed(speed.toDouble())
        player.playbackParameters = PlaybackParameters(speed, 1f) // pitch stays the same
    }
    // Position loop: move the cursor and wrap at the loop end. ~60 Hz.
    LaunchedEffect(playing, session) {
        while (playing) {
            val pos = player.currentPosition / 1000.0
            session.seekIfNeeded(pos)?.let { player.seekTo((it * 1000).roundToInt().toLong()) }
            chartView?.setTick(session.alphaTabTickAt(pos))
            if (player.playbackState == Player.STATE_ENDED) playing = false
            delay(16)
        }
    }

    fun onBeatTapped(tick: Int) {
        val beat = tick.toDouble() / PracticeSession.TICKS_PER_BEAT
        when (mode) {
            Mode.Play -> player.seekTo((editor.chart.tempoMap.timeAt(beat) * 1000).toLong().coerceAtLeast(0))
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
                    player.seekTo((session.startTime() * 1000).toLong().coerceAtLeast(0))
                    mode = Mode.Play
                }
            }
            Mode.Edit -> {
                editor.toggle(beat, editInstrument)
                dirty = true
                chartVersion++
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(song.title, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (dirty) store.saveChart(song, editor.chart)
                        onBack()
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                actions = {
                    if (mode == Mode.Edit) {
                        IconButton(enabled = editor.canUndo, onClick = { editor.undo(); dirty = true; chartVersion++ }) {
                            Icon(Icons.AutoMirrored.Filled.Undo, "復原")
                        }
                        IconButton(enabled = editor.canRedo, onClick = { editor.redo(); dirty = true; chartVersion++ }) {
                            Icon(Icons.AutoMirrored.Filled.Redo, "重做")
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (mode == Mode.Edit) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Instrument.entries.forEach { inst ->
                            FilterChip(selected = editInstrument == inst, onClick = { editInstrument = inst },
                                label = { Text(INSTRUMENT_LABEL.getValue(inst)) })
                        }
                    }
                    Text("點鼓譜上的位置來新增或刪除這個鼓件", style = MaterialTheme.typography.bodySmall)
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledIconButton(onClick = {
                        if (playing) player.pause() else {
                            if (player.playbackState == Player.STATE_ENDED) player.seekTo((session.startTime() * 1000).toLong())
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
                    FilterChip(selected = mode == Mode.Edit, onClick = {
                        if (mode == Mode.Edit && dirty) { store.saveChart(song, editor.chart); dirty = false }
                        mode = if (mode == Mode.Edit) Mode.Play else Mode.Edit
                    }, label = { Text("修正鼓譜") })
                }
            }
        },
    ) { pad ->
        ChartWebView(
            modifier = Modifier.padding(pad).fillMaxSize(),
            onBeatTapped = ::onBeatTapped,
            onReady = { chartView = it },
        )
    }
}
