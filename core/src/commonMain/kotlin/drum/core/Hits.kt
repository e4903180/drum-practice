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
 *
 * Notes and hits are paired in time order so that as many notes as possible are
 * hit, and among those pairings the one with the smallest timing errors wins.
 * Taking the nearest hit note by note is not enough: on fast hi-hats the next
 * note is inside the window, so one missed note would shift all that follow.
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
        // Expected time from the beat grid (the chart may have been edited).
        val tm = chart.tempoMap
        val expected = chart.events.filter { it.beat >= fromBeat && it.beat < toBeat }
            .sortedWith(compareBy({ it.beat }, { it.instrument.ordinal }))
        val expTime = expected.map { tm.timeAt(it.beat) }
        val window = okMs / 1000.0 * speed
        val sortedHits = hits.sortedBy { it.songTime }
        val hitOf = IntArray(expected.size) { -1 }
        val used = BooleanArray(sortedHits.size)

        // Hits that know their drum: one hit per note, drum by drum.
        for (inst in Instrument.entries) {
            val notes = expected.indices.filter { expected[it].instrument == inst }
            val own = sortedHits.indices.filter { sortedHits[it].instrument == inst }
            pair(notes.map { expTime[it] }, own.map { sortedHits[it].songTime }, window) { n, h ->
                hitOf[notes[n]] = own[h]
                used[own[h]] = true
            }
        }
        // Mic hits: one hit per chord, for the notes that are still open.
        val chords = expected.indices.filter { hitOf[it] < 0 }.groupBy { expected[it].beat }.values.toList()
        val mic = sortedHits.indices.filter { sortedHits[it].instrument == null }
        pair(chords.map { expTime[it[0]] }, mic.map { sortedHits[it].songTime }, window) { c, h ->
            for (n in chords[c]) hitOf[n] = mic[h]
            used[mic[h]] = true
        }

        val results = expected.indices.map { i ->
            if (hitOf[i] < 0) return@map NoteResult(expected[i], null, null, Judgement.MISS)
            val h = sortedHits[hitOf[i]]
            val offMs = (h.songTime - expTime[i]) / speed * 1000.0
            val a = abs(offMs)
            val j = when {
                a <= perfectMs -> Judgement.PERFECT
                a <= goodMs -> Judgement.GOOD
                else -> Judgement.OK
            }
            NoteResult(expected[i], h, offMs, j)
        }
        return PracticeReport(results, sortedHits.filterIndexed { j, _ -> !used[j] })
    }

    /** Best in-order pairing of two ascending time lists. Reports (note index, hit index) pairs. */
    private fun pair(notes: List<Double>, hits: List<Double>, window: Double, onPair: (Int, Int) -> Unit) {
        if (notes.isEmpty() || hits.isEmpty()) return
        val w = hits.size + 1
        // best[h]: value of the best pairing of the notes so far with the first h hits
        var prev = DoubleArray(w)
        var cur = DoubleArray(w)
        val step = ByteArray((notes.size + 1) * w) // how each cell was reached
        for (n in 1..notes.size) {
            cur[0] = 0.0
            step[n * w] = SKIP_NOTE
            for (h in 1 until w) {
                var v = prev[h]
                var s = SKIP_NOTE
                if (cur[h - 1] > v) { v = cur[h - 1]; s = SKIP_HIT }
                val d = abs(hits[h - 1] - notes[n - 1])
                if (d <= window) {
                    // One more pair always outweighs the timing error, which is at most 1 per pair.
                    val m = prev[h - 1] + PAIR_VALUE - d / window
                    if (m > v) { v = m; s = PAIR }
                }
                cur[h] = v
                step[n * w + h] = s
            }
            val t = prev; prev = cur; cur = t
        }
        var n = notes.size
        var h = hits.size
        while (n > 0 && h > 0) when (step[n * w + h]) {
            PAIR -> { onPair(n - 1, h - 1); n--; h-- }
            SKIP_HIT -> h--
            else -> n--
        }
    }

    companion object {
        const val DEFAULT_PERFECT_MS = 25.0
        const val DEFAULT_OK_MS = 100.0
    }
}

// HitMatcher.pair
private const val PAIR_VALUE = 1e6
private const val SKIP_NOTE: Byte = 0
private const val SKIP_HIT: Byte = 1
private const val PAIR: Byte = 2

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
