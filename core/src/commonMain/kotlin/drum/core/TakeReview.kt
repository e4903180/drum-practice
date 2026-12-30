package drum.core

import kotlin.math.abs
import kotlin.math.round

enum class MarkKind { ON_TIME, EARLY, LATE, MISS, EXTRA }

/**
 * One thing to show in the replay. Times are take seconds. A miss has no
 * [hitSec], an extra hit has no [expectedSec].
 */
data class ReviewMark(
    val pass: Int,
    val kind: MarkKind,
    /** Null for extra mic hits, where the drum is unknown. */
    val instrument: Instrument?,
    val expectedSec: Double?,
    val hitSec: Double?,
    /** Chart position of the note, or of the hit itself for an extra. */
    val beat: Double,
    /** Chart position where the hit really landed. */
    val hitBeat: Double?,
    val offsetMs: Double?,
) {
    val timeSec: Double get() = expectedSec ?: hitSec!!
}

data class PassResult(val pass: Int, val startSec: Double, val endSec: Double, val speed: Double, val report: PracticeReport)

/**
 * Turns a [Take] into what the replay shows: where the song was at each moment,
 * and every note marked on time, early, late, missed or extra, per loop pass.
 */
class TakeReview(
    val take: Take,
    latencyMs: Double = take.latencyMs,
    private val matcher: HitMatcher = HitMatcher(),
    private val windowSec: Double = HitMatcher.DEFAULT_OK_MS / 1000.0,
    private val onTimeMs: Double = HitMatcher.DEFAULT_PERFECT_MS,
) {
    private val latencySec = latencyMs / 1000.0
    private val tempo = take.chart.tempoMap
    private val segments = take.segments

    val marks: List<ReviewMark>
    val passes: List<PassResult>

    init {
        val outMarks = ArrayList<ReviewMark>()
        val notesByPass = LinkedHashMap<Int, ArrayList<NoteResult>>()
        val extrasByPass = HashMap<Int, ArrayList<Hit>>()
        // Latency-corrected time of each hit, on the timeline's axis.
        val hitAt = take.hits.map { it.takeSec - latencySec }
        val used = BooleanArray(take.hits.size)
        val ranges = segments.indices.map { songRange(it) }

        for ((i, seg) in segments.withIndex()) {
            val (from, to) = ranges[i]
            val notes = notesByPass.getOrPut(seg.pass) { ArrayList() }
            if (to <= from) continue
            // Around a loop wrap a hit can belong to either side: the first beat
            // hit early comes before the wrap. So offer hits just outside the
            // segment too, placed as if the song had kept going.
            val cand = take.hits.indices.filter {
                !used[it] && hitAt[it] >= seg.takeAt(from) - windowSec && hitAt[it] <= seg.takeAt(to) + windowSec
            }
            val asHits = cand.map { k ->
                val h = take.hits[k]
                Hit(seg.songAt(hitAt[k]), h.instrument, h.velocity, h.source)
            }
            val r = matcher.evaluate(take.chart, asHits, seg.speed, tempo.beatAt(from) - EPS, tempo.beatAt(to) - EPS)
            for (n in r.notes) {
                notes += n
                val expected = seg.takeAt(tempo.timeAt(n.expected.beat)) + latencySec
                val off = n.offsetMs
                n.hit?.let { h -> used[cand[asHits.indexOfFirst { it === h }]] = true }
                outMarks += ReviewMark(
                    pass = seg.pass,
                    kind = when {
                        off == null -> MarkKind.MISS
                        off < -onTimeMs -> MarkKind.EARLY
                        off > onTimeMs -> MarkKind.LATE
                        else -> MarkKind.ON_TIME
                    },
                    instrument = n.expected.instrument,
                    expectedSec = expected,
                    hitSec = off?.let { expected + it / 1000.0 },
                    beat = n.expected.beat,
                    hitBeat = n.hit?.let { tempo.beatAt(it.songTime) },
                    offsetMs = off,
                )
            }
        }
        // Whatever no pass could use is an extra hit, unless nothing was playing
        // or it fell in the unjudged edge of a pass.
        for ((k, h) in take.hits.withIndex()) {
            if (used[k]) continue
            val i = segments.indices.firstOrNull { hitAt[k] >= segments[it].takeStart && hitAt[k] <= segments[it].takeEnd } ?: continue
            val seg = segments[i]
            val song = seg.songAt(hitAt[k])
            val (from, to) = ranges[i]
            val edge = if (isCutEnd(i)) windowSec * seg.speed else 0.0
            if (song < from || song > to - edge) continue
            extrasByPass.getOrPut(seg.pass) { ArrayList() } += Hit(song, h.instrument, h.velocity, h.source)
            val beat = tempo.beatAt(song)
            outMarks += ReviewMark(seg.pass, MarkKind.EXTRA, h.instrument, null, h.takeSec, beat, beat, null)
        }
        marks = outMarks.sortedBy { it.timeSec }
        passes = segments.groupBy { it.pass }.map { (p, segs) ->
            PassResult(
                p, segs.first().takeStart + latencySec, segs.last().takeEnd + latencySec, segs.first().speed,
                PracticeReport(notesByPass[p].orEmpty(), extrasByPass[p].orEmpty()),
            )
        }.filter { it.report.notes.isNotEmpty() || it.report.extraHits.isNotEmpty() }
    }

    /** True when the song stops or jumps at the end of segment [i], other than at the loop end. */
    private fun isCutEnd(i: Int): Boolean {
        val seg = segments[i]
        if (segments.getOrNull(i + 1)?.pass == seg.pass) return false
        val le = seg.loopEnd ?: return true
        return seg.songEnd < le - EDGE_SEC * seg.speed
    }

    /** Song range whose notes count for segment [i]. */
    private fun songRange(i: Int): Pair<Double, Double> {
        val seg = segments[i]
        val prev = segments.getOrNull(i - 1)?.takeIf { it.pass == seg.pass }
        val ls = seg.loopStart
        val from = when {
            // No gap and no overlap between segments of one pass.
            prev != null -> prev.songEnd
            // The first position sample arrives a little after playback starts,
            // so reach back or the first note would be dropped.
            ls != null && seg.songStart - ls in -EDGE_SEC..(EDGE_SEC * 1.5 * maxOf(1.0, seg.speed)) -> ls
            else -> seg.songStart - START_REACH_SEC * seg.speed
        }
        val next = segments.getOrNull(i + 1)?.takeIf { it.pass == seg.pass }
        val to = when {
            next != null -> seg.songEnd
            !isCutEnd(i) -> seg.loopEnd!!
            // The player had no full chance to hit notes right before the stop.
            else -> seg.songEnd - windowSec * seg.speed
        }
        return from to to
    }

    /** Song time heard at [takeSec], or null while nothing was playing. */
    fun songAt(takeSec: Double): Double? = segmentAt(takeSec)?.songAt(takeSec - latencySec)

    /** Playback speed at [takeSec], or null while nothing was playing. */
    fun speedAt(takeSec: Double): Double? = segmentAt(takeSec)?.speed

    fun beatAt(takeSec: Double): Double? = songAt(takeSec)?.let(tempo::beatAt)

    /** Chart cursor for [takeSec]. While paused it stays where the song stopped. */
    fun alphaTabTickAt(takeSec: Double): Int {
        val t = takeSec - latencySec
        val seg = segments.lastOrNull { it.takeStart <= t } ?: segments.firstOrNull() ?: return 0
        val song = seg.songAt(t.coerceIn(seg.takeStart, seg.takeEnd))
        return maxOf(0, (tempo.beatAt(song) * PracticeSession.TICKS_PER_BEAT).toInt())
    }

    /** Take time where the chart position [beat] was played in [pass], for tap-to-seek. */
    fun takeAt(beat: Double, pass: Int): Double? {
        val song = tempo.timeAt(beat)
        val segs = segments.filter { it.pass == pass }
        val seg = segs.firstOrNull { song >= it.songStart - EDGE_SEC && song <= it.songEnd } ?: return null
        return seg.takeAt(song) + latencySec
    }

    fun passAt(takeSec: Double): PassResult? =
        passes.lastOrNull { it.startSec <= takeSec } ?: passes.firstOrNull()

    /** Marks inside a time window, for the scrolling hit lane. */
    fun marksBetween(fromSec: Double, toSec: Double): List<ReviewMark> {
        var lo = 0
        var hi = marks.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (marks[mid].timeSec < fromSec) lo = mid + 1 else hi = mid
        }
        val out = ArrayList<ReviewMark>()
        while (lo < marks.size && marks[lo].timeSec <= toSec) out += marks[lo++]
        return out
    }

    fun nextProblem(afterSec: Double): ReviewMark? =
        marks.firstOrNull { it.kind != MarkKind.ON_TIME && it.timeSec > afterSec + PROBLEM_STEP_SEC }

    fun previousProblem(beforeSec: Double): ReviewMark? =
        marks.lastOrNull { it.kind != MarkKind.ON_TIME && it.timeSec < beforeSec - PROBLEM_STEP_SEC }

    /** Marks of one pass for `setMarks()` in web/chart.html (shared by both apps). */
    fun chartMarksJson(pass: Int): String = marks.filter { it.pass == pass }.joinToString(",", "[", "]") { m ->
        val tick = round(m.beat * PracticeSession.TICKS_PER_BEAT).toInt()
        val ms = m.offsetMs?.let { round(it).toInt().toString() } ?: "null"
        """{"tick":$tick,"kind":"${m.kind.name}","inst":${m.instrument?.let { "\"${it.name}\"" } ?: "null"},"ms":$ms}"""
    }

    private fun segmentAt(takeSec: Double): TakeSegment? {
        val t = takeSec - latencySec
        return segments.lastOrNull { it.takeStart <= t }?.takeIf { t <= it.takeEnd }
    }

    companion object {
        private const val EPS = 1e-6
        private const val EDGE_SEC = 0.1
        private const val START_REACH_SEC = 0.06
        private const val PROBLEM_STEP_SEC = 0.02
    }
}

/**
 * Keeps a second player (the backing track) in step with the main one (video +
 * recorded sound). Small drift is removed by playing slightly faster or slower,
 * because a seek is audible and itself lands late. Large drift needs a seek.
 */
object FollowSync {
    sealed interface Action
    data class Seek(val toSec: Double) : Action
    /** Multiply the nominal rate by [factor]. 1.0 = in step. */
    data class Rate(val factor: Double) : Action

    /** [targetSec] and [actualSec] are song time, [rate] is song seconds per real second. */
    fun correct(targetSec: Double, actualSec: Double, rate: Double): Action {
        val lag = (targetSec - actualSec) / rate // real seconds, positive = follower is behind
        if (abs(lag) > SEEK_SEC) return Seek(targetSec)
        if (abs(lag) < OK_SEC) return Rate(1.0)
        // Steps of 2 %, so the rate isn't changed on every tick.
        val steps = round(lag * GAIN / STEP).coerceIn(-MAX_STEPS, MAX_STEPS)
        val s = if (steps == 0.0) (if (lag > 0) 1.0 else -1.0) else steps
        return Rate(1.0 + s * STEP)
    }

    private const val SEEK_SEC = 0.25
    private const val OK_SEC = 0.012
    private const val GAIN = 0.6
    private const val STEP = 0.02
    private const val MAX_STEPS = 4.0
}
