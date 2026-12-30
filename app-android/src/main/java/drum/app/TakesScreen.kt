package drum.app

import android.content.Context
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import drum.core.AlphaTex
import drum.core.FollowSync
import drum.core.Instrument
import drum.core.MarkKind
import drum.core.PassResult
import drum.core.PracticeSession
import drum.core.Take
import drum.core.TakeReview
import kotlinx.coroutines.delay
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt

private val MARK_COLOR = mapOf(
    MarkKind.ON_TIME to Color(0xFF2E7D32), MarkKind.EARLY to Color(0xFF1565C0), MarkKind.LATE to Color(0xFFE65100),
    MarkKind.MISS to Color(0xFFC62828), MarkKind.EXTRA to Color(0xFF6A1B9A),
)

/** List of recorded takes for a song. Tapping one opens the replay. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TakesScreen(store: TakeStore, onBack: () -> Unit) {
    var takes by remember { mutableStateOf(store.list()) }
    var open by remember { mutableStateOf<Pair<TakeFiles, Take>?>(null) }
    var toDelete by remember { mutableStateOf<TakeFiles?>(null) }

    open?.let { (files, take) ->
        ReplayScreen(files, take, onBack = { open = null })
        return
    }
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text("練習錄影") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        })
    }) { pad ->
        Column(Modifier.padding(pad)) {
            if (takes.isEmpty()) {
                Text("還沒有錄影。回到練習畫面按攝影機圖示，錄一遍後就能在這裡回放。", Modifier.padding(16.dp))
            }
            LazyColumn {
                items(takes, key = { it.first.dir.name }) { t ->
                    val (files, take) = t
                    ListItem(
                        headlineContent = {
                            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(take.createdAtMs)))
                        },
                        supportingContent = {
                            Text("${take.durationSec.roundToInt()} 秒，${take.inputName}，${files.sizeBytes / 1_000_000} MB")
                        },
                        trailingContent = { IconButton(onClick = { toDelete = files }) { Icon(Icons.Filled.Delete, "刪除") } },
                        modifier = Modifier.clickable { open = t },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
    toDelete?.let { files ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("刪除這段錄影？") },
            text = { Text("影片和這次的打點紀錄都會刪掉，無法復原。") },
            confirmButton = {
                TextButton(onClick = { store.delete(files); takes = store.list(); toDelete = null }) { Text("刪除") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("取消") } },
        )
    }
}

/**
 * Video and recorded sound as one source, so ExoPlayer keeps them together.
 * Position 0 = take time [baseSec].
 */
@androidx.annotation.OptIn(UnstableApi::class)
private fun takeSource(context: Context, files: TakeFiles, take: Take, baseSec: Double): MediaSource? {
    val factory = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context))
    fun source(f: File) = factory.createMediaSource(MediaItem.fromUri(f.toURI().toString()))
    val video = take.videoStartSec?.takeIf { files.video.exists() }?.let { source(files.video) }
    val audioStart = take.audioStartSec?.takeIf { files.audio.exists() }
    val audio = audioStart?.let {
        val clipUs = ((baseSec - it) * 1_000_000).toLong().coerceAtLeast(0)
        ClippingMediaSource(source(files.audio), clipUs, C.TIME_END_OF_SOURCE)
    }
    return if (video != null && audio != null) MergingMediaSource(true, true, video, audio) else video ?: audio
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplayScreen(files: TakeFiles, take: Take, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val song = remember(files) { Song(files.dir.parentFile!!.name, "", File(context.filesDir, "songs/${files.dir.parentFile!!.name}")) }
    val review = remember(take) { TakeReview(take) }
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    // How much earlier the first video frame really is than we estimated. A property of the phone's camera.
    var videoShiftMs by remember { mutableIntStateOf(prefs.getInt("video_shift_ms", 0)) }
    val baseSec = (take.videoStartSec?.minus(videoShiftMs / 1000.0)) ?: take.audioStartSec ?: 0.0

    var chartView by remember { mutableStateOf<ChartView?>(null) }
    var takeSec by remember { mutableDoubleStateOf(baseSec) }
    var playing by remember { mutableStateOf(false) }
    var rate by remember { mutableFloatStateOf(1f) }
    var backingVolume by remember { mutableFloatStateOf(0.6f) }
    var aspect by remember { mutableFloatStateOf(9f / 16f) }
    var showSettings by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val main = remember(files) {
        ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(size: VideoSize) {
                    if (size.width > 0 && size.height > 0) aspect = size.width * size.pixelWidthHeightRatio / size.height
                }

                override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                    error = "這段錄影播不出來：${e.errorCodeName}"
                }
            })
        }
    }
    val backing = remember(files) {
        ExoPlayer.Builder(context).build().apply {
            if (song.backingFile.exists()) {
                setMediaItem(MediaItem.fromUri(song.backingFile.toURI().toString()))
                prepare()
            }
        }
    }
    DisposableEffect(files) { onDispose { main.release(); backing.release() } }

    fun seekTo(sec: Double) {
        val t = sec.coerceIn(baseSec, maxOf(baseSec, take.durationSec))
        main.seekTo(((t - baseSec) * 1000).toLong())
        takeSec = t
    }
    LaunchedEffect(baseSec) {
        val at = takeSec
        val src = takeSource(context, files, take, baseSec)
        if (src == null) {
            error = "找不到這段錄影的檔案"
        } else {
            setSource(main, src)
            seekTo(at)
        }
    }
    LaunchedEffect(rate) { main.playbackParameters = PlaybackParameters(rate, 1f) }
    LaunchedEffect(backingVolume) { backing.volume = backingVolume }

    // The video is the master clock. The chart, the lane and the backing track follow it.
    LaunchedEffect(files, baseSec) {
        var holdUntil = 0L
        while (true) {
            if (main.playbackState == Player.STATE_READY || main.playbackState == Player.STATE_ENDED) {
                takeSec = baseSec + main.currentPosition / 1000.0
            }
            playing = main.playWhenReady && main.playbackState != Player.STATE_ENDED
            val target = review.songAt(takeSec)
            if (!main.isPlaying || target == null || target < 0) {
                if (backing.playWhenReady) backing.pause()
            } else {
                val nominal = review.speedAt(takeSec)!! * rate
                val now = System.nanoTime()
                if (!backing.playWhenReady) {
                    backing.seekTo((target * 1000).toLong())
                    backing.playbackParameters = PlaybackParameters(nominal.toFloat(), 1f)
                    backing.play()
                    holdUntil = now + 300_000_000L
                } else if (backing.isPlaying && now >= holdUntil) {
                    when (val a = FollowSync.correct(target, backing.currentPosition / 1000.0, nominal)) {
                        is FollowSync.Seek -> {
                            backing.seekTo((a.toSec * 1000).toLong())
                            holdUntil = now + 300_000_000L
                        }
                        is FollowSync.Rate -> {
                            val r = (nominal * a.factor).toFloat()
                            if (abs(backing.playbackParameters.speed - r) > 1e-4) {
                                backing.playbackParameters = PlaybackParameters(r, 1f)
                            }
                        }
                    }
                }
            }
            chartView?.setTick(review.alphaTabTickAt(takeSec))
            delay(16)
        }
    }

    val pass = review.passAt(takeSec)
    LaunchedEffect(chartView) { chartView?.render(AlphaTex.render(take.chart)) }
    LaunchedEffect(chartView, pass?.pass) { chartView?.setMarks(pass?.let { review.chartMarksJson(it.pass) } ?: "[]") }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("回放") }, navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            }, actions = {
                IconButton(onClick = { showSettings = true }) { Icon(Icons.Filled.Tune, "同步和音量") }
            })
        },
        bottomBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 6.dp)) {
                HitLane(review, takeSec, onScrub = { main.pause(); seekTo(it) })
                Slider(
                    value = takeSec.toFloat(), onValueChange = { seekTo(it.toDouble()) },
                    valueRange = baseSec.toFloat()..maxOf(baseSec + 0.1, take.durationSec).toFloat(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = { review.previousProblem(takeSec + PREROLL_SEC)?.let { seekTo(it.timeSec - PREROLL_SEC) } }) {
                        Icon(Icons.Filled.SkipPrevious, "上一個失誤")
                    }
                    FilledIconButton(onClick = {
                        if (playing) main.pause() else {
                            if (main.playbackState == Player.STATE_ENDED) seekTo(baseSec)
                            main.play()
                        }
                    }) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "播放") }
                    IconButton(onClick = { review.nextProblem(takeSec + PREROLL_SEC)?.let { seekTo(it.timeSec - PREROLL_SEC) } }) {
                        Icon(Icons.Filled.SkipNext, "下一個失誤")
                    }
                    listOf(1f, 0.5f, 0.25f).forEach { r ->
                        FilterChip(selected = rate == r, onClick = { rate = r }, label = { Text("${r.toString().removeSuffix(".0")}×") })
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            error?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
            if (take.videoStartSec != null) {
                Box(Modifier.fillMaxWidth().height(220.dp).background(Color.Black), contentAlignment = Alignment.Center) {
                    AndroidView(
                        factory = { SurfaceView(it).also(main::setVideoSurfaceView) },
                        modifier = Modifier.fillMaxHeight().aspectRatio(aspect, matchHeightConstraintsFirst = true),
                    )
                }
            }
            if (review.passes.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    review.passes.forEachIndexed { i, p ->
                        FilterChip(selected = p == pass, onClick = { seekTo(p.startSec) },
                            label = { Text("第 ${i + 1} 遍 ${(p.report.accuracy * 100).roundToInt()}%") })
                    }
                }
            }
            pass?.let { Text(summary(review, it), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium) }
            ChartWebView(
                modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
                onBeatTapped = { tick ->
                    pass?.let { p -> review.takeAt(tick.toDouble() / PracticeSession.TICKS_PER_BEAT, p.pass)?.let(::seekTo) }
                },
                onReady = { chartView = it },
            )
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("同步和音量") },
            text = {
                Column {
                    Text("伴奏音量 ${(backingVolume * 100).roundToInt()}%")
                    Slider(backingVolume, { backingVolume = it })
                    if (take.videoStartSec != null) {
                        Text("畫面校正 ${if (videoShiftMs > 0) "+" else ""}$videoShiftMs ms")
                        // Applied on release, because each change reloads the source.
                        var v by remember { mutableFloatStateOf(videoShiftMs.toFloat()) }
                        Slider(v, { v = (it / 10).roundToInt() * 10f }, valueRange = -300f..300f, onValueChangeFinished = {
                            videoShiftMs = v.roundToInt()
                            prefs.edit().putInt("video_shift_ms", videoShiftMs).apply()
                        })
                        Text("畫面比聲音晚就往右調，比聲音早就往左調。這支手機調一次就好。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("完成") } },
        )
    }
}

private const val PREROLL_SEC = 1.0

@androidx.annotation.OptIn(UnstableApi::class)
private fun setSource(player: ExoPlayer, source: MediaSource) {
    player.setMediaSource(source)
    player.prepare()
}

private fun summary(review: TakeReview, p: PassResult): String {
    val n = review.marks.filter { it.pass == p.pass }.groupingBy { it.kind }.eachCount()
    fun c(k: MarkKind) = n[k] ?: 0
    val speed = if (p.speed == 1.0) "" else "（速度 ${(p.speed * 100).roundToInt()}%）"
    return "準 ${c(MarkKind.ON_TIME)}　早 ${c(MarkKind.EARLY)}　晚 ${c(MarkKind.LATE)}　" +
        "漏 ${c(MarkKind.MISS)}　多打 ${c(MarkKind.EXTRA)}$speed"
}

/**
 * Scrolling lane, one row per drum. Grey ring = where the note should be,
 * coloured dot = where it was hit, so the gap between them is the timing error.
 */
@Composable
private fun HitLane(review: TakeReview, takeSec: Double, onScrub: (Double) -> Unit) {
    val rows = remember(review) {
        val used = review.marks.mapNotNull { it.instrument }.toSet()
        // The last row holds extra hits from the mic, where the drum is unknown.
        val known: List<Instrument?> = Instrument.entries.filter { it in used }
        if (review.marks.any { it.instrument == null }) known + null else known
    }
    val text = rememberTextMeasurer()
    val now by rememberUpdatedState(takeSec)
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = MaterialTheme.colorScheme.surface
    val rowH = 22.dp
    val pxPerSec = 150.dp
    Canvas(
        Modifier.fillMaxWidth().height(rowH * maxOf(1, rows.size)).clipToBounds().pointerInput(review) {
            var at = 0.0
            detectHorizontalDragGestures(onDragStart = { at = now }) { change, dx ->
                change.consume()
                at -= dx / pxPerSec.toPx()
                onScrub(at)
            }
        },
    ) {
        val scale = pxPerSec.toPx()
        val h = rowH.toPx()
        val playX = size.width * 0.4f
        fun x(sec: Double) = (playX + (sec - takeSec) * scale).toFloat()
        val small = TextStyle(fontSize = 9.sp)
        for (i in rows.indices) {
            drawLine(ink.copy(alpha = 0.15f), Offset(0f, (i + 0.5f) * h), Offset(size.width, (i + 0.5f) * h))
        }
        drawLine(ink, Offset(playX, 0f), Offset(playX, size.height), 2.dp.toPx())
        val span = size.width / scale
        for (m in review.marksBetween(takeSec - span * 0.4 - 0.3, takeSec + span * 0.6 + 0.3)) {
            val y = (rows.indexOf(m.instrument) + 0.5f) * h
            val color = MARK_COLOR.getValue(m.kind)
            m.expectedSec?.let { drawCircle(ink.copy(alpha = 0.5f), 6.dp.toPx(), Offset(x(it), y), style = Stroke(1.5.dp.toPx())) }
            val hit = m.hitSec
            when {
                m.kind == MarkKind.MISS -> {
                    val c = Offset(x(m.expectedSec!!), y)
                    val r = 5.dp.toPx()
                    drawLine(color, c + Offset(-r, -r), c + Offset(r, r), 2.5.dp.toPx())
                    drawLine(color, c + Offset(-r, r), c + Offset(r, -r), 2.5.dp.toPx())
                }
                m.kind == MarkKind.EXTRA -> {
                    val c = Offset(x(hit!!), y)
                    val r = 4.dp.toPx()
                    rotate(45f, c) {
                        drawRect(color, c - Offset(r, r), Size(2 * r, 2 * r))
                    }
                }
                hit != null -> drawCircle(color, 4.dp.toPx(), Offset(x(hit), y))
            }
            if (m.kind == MarkKind.EARLY || m.kind == MarkKind.LATE) {
                val label = (if (m.kind == MarkKind.EARLY) "早" else "晚") + abs(m.offsetMs!!).roundToInt()
                val lx = x(maxOf(m.expectedSec!!, hit!!)) + 8.dp.toPx()
                if (lx > 0 && lx < size.width - 1) drawText(text.measure(label, small.copy(color = color)), topLeft = Offset(lx, y - h * 0.32f))
            }
        }
        rows.forEachIndexed { i, inst ->
            val label = text.measure(inst?.let { INSTRUMENT_LABEL.getValue(it) } ?: "多打", small.copy(color = ink))
            val top = (i + 0.5f) * h - label.size.height / 2f
            // a solid background, so marks scroll away under the label
            drawRect(paper, Offset(0f, i * h), Size(label.size.width + 6.dp.toPx(), h))
            drawText(label, topLeft = Offset(2f, top))
        }
    }
}
