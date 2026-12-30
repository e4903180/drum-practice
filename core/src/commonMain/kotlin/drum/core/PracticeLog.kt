package drum.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One expected note of a logged pass. [offsetMs] is null when it was missed. */
@Serializable
data class LoggedNote(val beat: Double, val instrument: Instrument, val offsetMs: Double? = null)

/** A hit that matched nothing. [instrument] is null for the microphone. */
@Serializable
data class LoggedExtra(val beat: Double, val instrument: Instrument? = null)

/**
 * One practice pass, stored note by note rather than as a score, so later
 * versions of the analysis can be rerun on old practice.
 */
@Serializable
data class PassRecord(
    val version: Int = VERSION,
    val atEpochMs: Long,
    val source: HitSource,
    val speed: Double,
    val latencyMs: Double = 0.0,
    val beatsPerBar: Int,
    val fromBeat: Double,
    val toBeat: Double,
    val notes: List<LoggedNote>,
    val extras: List<LoggedExtra> = emptyList(),
) {
    val hitCount: Int get() = notes.count { it.offsetMs != null }
    val accuracy: Double get() = if (notes.isEmpty()) 0.0 else hitCount.toDouble() / notes.size
    val meanOffsetMs: Double get() = notes.mapNotNull { it.offsetMs }.meanOrZero()
    val offsetStdMs: Double get() = notes.mapNotNull { it.offsetMs }.sampleStd()
    val bars: BarRange get() = BarRange.ofBeats(fromBeat, toBeat, beatsPerBar)

    companion object {
        const val VERSION = 1

        fun of(pass: ScoredPass, chart: Chart, source: HitSource, atEpochMs: Long, latencyMs: Double = 0.0): PassRecord {
            val tm = chart.tempoMap
            return PassRecord(
                atEpochMs = atEpochMs, source = source, speed = pass.speed, latencyMs = latencyMs,
                beatsPerBar = chart.beatsPerBar, fromBeat = pass.fromBeat, toBeat = pass.toBeat,
                notes = pass.report.notes.map { LoggedNote(it.expected.beat, it.expected.instrument, it.offsetMs) },
                extras = pass.report.extraHits.map { LoggedExtra(tm.beatAt(it.songTime), it.instrument) },
            )
        }
    }
}

/** Bars as people count them: 1-based, both ends included. */
@Serializable
data class BarRange(val first: Int, val last: Int) {
    init {
        require(first >= 1 && last >= first) { "bad bar range $first..$last" }
    }

    val count: Int get() = last - first + 1
    fun fromBeat(beatsPerBar: Int): Double = (first - 1.0) * beatsPerBar
    fun toBeat(beatsPerBar: Int): Double = last.toDouble() * beatsPerBar
    operator fun contains(bar: Int): Boolean = bar in first..last

    companion object {
        /** Bars touched by [from] (inclusive) to [to] (exclusive). */
        fun ofBeats(from: Double, to: Double, beatsPerBar: Int): BarRange {
            val first = maxOf(1, barOf(from + EPS, beatsPerBar))
            return BarRange(first, maxOf(first, barOf(to - EPS, beatsPerBar)))
        }

        fun barOf(beat: Double, beatsPerBar: Int): Int = kotlin.math.floor(beat / beatsPerBar).toInt() + 1
        private const val EPS = 1e-4
    }
}

/** JSON Lines, one pass per line, so the app only ever appends. */
object PracticeLog {
    /** Shorter passes say too little and would clutter the history. */
    const val MIN_NOTES = 8

    private val json = Json { ignoreUnknownKeys = true }

    fun worthLogging(pass: ScoredPass): Boolean = pass.report.notes.size >= MIN_NOTES && pass.report.hitCount > 0

    fun encodeLine(record: PassRecord): String = json.encodeToString(PassRecord.serializer(), record)

    /** Skips lines it can't read: a line cut off by a crash, or a newer version. */
    fun parse(text: String): List<PassRecord> = text.lineSequence().filter { it.isNotBlank() }
        .mapNotNull { runCatching { json.decodeFromString(PassRecord.serializer(), it) }.getOrNull() }
        .filter { it.version == PassRecord.VERSION }
        .toList()
}

internal fun List<Double>.meanOrZero(): Double = if (isEmpty()) 0.0 else average()

internal fun List<Double>.sampleStd(): Double {
    if (size < 2) return 0.0
    val m = average()
    return kotlin.math.sqrt(sumOf { (it - m) * (it - m) } / (size - 1))
}
