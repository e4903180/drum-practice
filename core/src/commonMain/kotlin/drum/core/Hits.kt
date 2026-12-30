package drum.core

import kotlin.math.abs
import kotlin.math.sqrt

enum class HitSource { MIDI, MIC }

/**
 * One hit played by the user. [songTime] is in song seconds (player clock),
 * already corrected for input latency. [instrument] is null when the source
 * can't tell drums apart (microphone).
 */
data class Hit(
    val songTime: Double,
    val instrument: Instrument?,
    val velocity: Int = 100,
    val source: HitSource,
)

object MidiDrumMap {
    /** GM drum notes plus common e-drum extras (Roland/Yamaha/Alesis edge/rim notes). */
    fun instrumentFor(note: Int): Instrument = when (note) {
        35, 36 -> Instrument.KD
        37, 38, 39, 40 -> Instrument.SD
        22, 26, 42, 44, 46 -> Instrument.HH
        41, 43, 45, 47, 48, 50, 58 -> Instrument.TT
        49, 51, 52, 53, 55, 57, 59 -> Instrument.CY
        else -> Instrument.OT
    }

    /** Converts a MIDI note-on into a hit. Returns null for note-on with velocity 0 (= note-off). */
    fun hit(note: Int, velocity: Int, songTime: Double): Hit? =
        if (velocity <= 0) null else Hit(songTime, instrumentFor(note), velocity, HitSource.MIDI)
}

enum class Judgement { PERFECT, GOOD, OK, MISS }

data class NoteResult(val expected: ChartEvent, val hit: Hit?, val offsetMs: Double?, val judgement: Judgement)

data class PracticeReport(
    val notes: List<NoteResult>,
    val extraHits: List<Hit>,
) {
    val hitCount get() = notes.count { it.judgement != Judgement.MISS }
    /** Share of expected notes that were hit, 0..1. */
    val accuracy get() = if (notes.isEmpty()) 0.0 else hitCount.toDouble() / notes.size
    private val offsets get() = notes.mapNotNull { it.offsetMs }
    /** Negative = the player is early (rushing), positive = late (dragging). */
    val meanOffsetMs get() = offsets.takeIf { it.isNotEmpty() }?.average() ?: 0.0
    /** Timing spread: lower is steadier. */
    val offsetStdMs: Double
        get() {
            val o = offsets
            if (o.size < 2) return 0.0
            val m = o.average()
            return sqrt(o.sumOf { (it - m) * (it - m) } / (o.size - 1))
        }
    fun byInstrument(): Map<Instrument, Double> = notes.groupBy { it.expected.instrument }
        .mapValues { (_, n) -> n.count { it.judgement != Judgement.MISS }.toDouble() / n.size }
}

/**
 * Compares played hits with the chart. Windows are in real (wall-clock) ms, so
 * at half speed a 50 ms window covers 25 ms of song time.
 *
 * MIDI hits must match the instrument. Mic hits (no instrument) match any note
 * at that time, and one mic onset covers every note of a chord.
 */
class HitMatcher(
    private val perfectMs: Double = DEFAULT_PERFECT_MS,
    private val goodMs: Double = 50.0,
    private val okMs: Double = DEFAULT_OK_MS,
) {
    fun evaluate(
        chart: Chart,
        hits: List<Hit>,
        speed: Double = 1.0,
        fromBeat: Double = Double.NEGATIVE_INFINITY,
        toBeat: Double = Double.POSITIVE_INFINITY,
    ): PracticeReport {
        require(speed > 0)
        val expected = chart.events.filter { it.beat >= fromBeat && it.beat < toBeat }
            .sortedBy { it.time }
        // Expected time from the beat grid (the chart may have been edited).
        val tm = chart.tempoMap
        val expTime = expected.map { tm.timeAt(it.beat) }
        val window = okMs / 1000.0 * speed
        val sortedHits = hits.sortedBy { it.songTime }
        val used = BooleanArray(sortedHits.size)
        val usedAt = DoubleArray(sortedHits.size) // expected time a hit was matched to
        val results = ArrayList<NoteResult>(expected.size)

        for ((i, e) in expected.withIndex()) {
            val t = expTime[i]
            var best = -1
            var bestD = Double.MAX_VALUE
            for ((j, h) in sortedHits.withIndex()) {
                if (h.songTime < t - window) continue
                if (h.songTime > t + window) break
                if (h.instrument != null && h.instrument != e.instrument) continue
                // A used hit is only reusable by a mic onset covering another note of the same chord.
                if (used[j] && !(h.instrument == null && abs(usedAt[j] - t) < 1e-6)) continue
                val d = abs(h.songTime - t)
                if (d < bestD) { bestD = d; best = j }
            }
            if (best < 0) {
                results += NoteResult(e, null, null, Judgement.MISS)
            } else {
                used[best] = true
                usedAt[best] = t
                val h = sortedHits[best]
                val offMs = (h.songTime - t) / speed * 1000.0
                val a = abs(offMs)
                val j = when {
                    a <= perfectMs -> Judgement.PERFECT
                    a <= goodMs -> Judgement.GOOD
                    else -> Judgement.OK
                }
                results += NoteResult(e, h, offMs, j)
            }
        }
        val extra = sortedHits.filterIndexed { j, _ -> !used[j] }
        return PracticeReport(results, extra)
    }

    companion object {
        const val DEFAULT_PERFECT_MS = 25.0
        const val DEFAULT_OK_MS = 100.0
    }
}

/**
 * Input latency from a tap-along: the user taps with [clickTimes] (song time)
 * and we take the median offset of the nearest tap. Median, so a few wild taps
 * don't skew it.
 */
object LatencyCalibrator {
    fun estimateMs(clickTimes: List<Double>, tapTimes: List<Double>, maxMs: Double = 300.0): Double? {
        val offs = clickTimes.mapNotNull { c ->
            tapTimes.minByOrNull { abs(it - c) }?.let { (it - c) * 1000.0 }?.takeIf { abs(it) <= maxMs }
        }.sorted()
        if (offs.size < 4) return null
        val n = offs.size
        return if (n % 2 == 1) offs[n / 2] else (offs[n / 2 - 1] + offs[n / 2]) / 2
    }
}
