package drum.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sqrt

enum class FindingKind {
    /** Everything is early/late by about the same amount. [Finding.value] = ms, late is positive. */
    ALL_EARLY, ALL_LATE,
    /** One drum is early/late compared with the others. value = ms difference. */
    DRUM_EARLY, DRUM_LATE,
    /** One drum is missed often. value = share missed, 0..1. */
    DRUM_MISSED,
    /** These bars are missed more than the rest. value = share missed. */
    BARS_MISSED,
    /** Timing in these bars swings more than in the rest. value = spread in ms. */
    BARS_UNSTEADY,
    /** Timing swings everywhere. value = spread in ms. */
    UNSTEADY,
    /** Many hits that aren't in the chart. value = extra hits per expected note. */
    EXTRA_HITS,
}

/** Something to work on. [samples] is how many notes it is based on. */
@Serializable
data class Finding(
    val kind: FindingKind,
    val value: Double,
    val samples: Int,
    val instrument: Instrument? = null,
    val bars: BarRange? = null,
)

enum class StepKind {
    /** No practice yet: where to start. */
    START,
    SLOW_DOWN,
    /** Loop the weak bars at the same speed. */
    LOOP_BARS,
    /** Same again. */
    REPEAT,
    SPEED_UP,
    /** This part is done at full speed: play the whole song. */
    WHOLE_SONG,
    /** The whole song is clean at full speed. */
    DONE,
}

/** What to do next. [bars] null = whole song. */
@Serializable
data class NextStep(
    val kind: StepKind,
    val speed: Double,
    val bars: BarRange? = null,
    val focus: Instrument? = null,
)

/** The tutor's view of recent practice. Also the request body of `POST /feedback` on the server. */
@Serializable
data class TutorReport(
    val version: Int = 1,
    val level: Int?,
    val levelAtSpeed: Int?,
    val source: HitSource?,
    val passes: Int,
    val notes: Int,
    val accuracy: Double,
    val meanOffsetMs: Double,
    val offsetStdMs: Double,
    val speed: Double?,
    val latencyMs: Double,
    val findings: List<Finding>,
    val next: NextStep,
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    private companion object {
        val json = Json { encodeDefaults = true }
    }
}

/**
 * Rule-based tutor: works offline and always gives the same answer for the same
 * practice. Thresholds and reasons are in ADR-0008.
 *
 * A microphone can't tell drums apart and one onset covers a whole chord, so
 * with mic input per-drum findings use only notes that stand alone.
 */
object Tutor {
    /** Old practice shouldn't outvote today's. */
    const val RECENT_PASSES = 5

    private const val MIN_SPEED = 0.5 // the app's slider range
    private const val MIN_DRUM_NOTES = 8
    private const val MIN_BAR_NOTES = 4
    private const val MAX_BAR_FINDINGS = 3
    private const val OVERALL_MS = 20.0
    private const val DRUM_MS = 12.0
    private const val SIGMAS = 3.0 // several drums are tested at once, so be stricter than usual
    private const val UNSTEADY_MS = 35.0
    private const val CLEAN_ACCURACY = 0.95
    private const val CLEAN_STD_MS = 30.0

    /** [history] is oldest first, all from this [chart]'s song. */
    fun review(chart: Chart, history: List<PassRecord>): TutorReport {
        val last = history.lastOrNull()
        // Mic and MIDI measure differently, so don't mix them.
        val recent = history.filter { it.source == last?.source }.takeLast(RECENT_PASSES)
        val notes = recent.flatMap { it.notes }
        val offsets = notes.mapNotNull { it.offsetMs }
        val findings = findings(recent)
        return TutorReport(
            level = DifficultyGrader.grade(chart)?.level?.number,
            levelAtSpeed = last?.let { DifficultyGrader.grade(chart, it.speed)?.level?.number },
            source = last?.source,
            passes = recent.size,
            notes = notes.size,
            accuracy = if (notes.isEmpty()) 0.0 else offsets.size.toDouble() / notes.size,
            meanOffsetMs = offsets.meanOrZero(),
            offsetStdMs = offsets.sampleStd(),
            speed = last?.speed,
            latencyMs = last?.latencyMs ?: 0.0,
            findings = findings,
            next = nextStep(chart, recent, findings),
        )
    }

    fun findings(passes: List<PassRecord>): List<Finding> {
        val all = passes.flatMap { it.notes }
        val offsets = all.mapNotNull { it.offsetMs }
        if (all.size < PracticeLog.MIN_NOTES || offsets.size < 2) return emptyList()
        val mean = offsets.average()
        val std = offsets.sampleStd()
        val missShare = 1 - offsets.size.toDouble() / all.size
        val out = ArrayList<Finding>()

        out += barFindings(passes, mean, std, missShare)
        out += drumFindings(passes)
        if (offsets.size >= MIN_DRUM_NOTES && abs(mean) >= OVERALL_MS && abs(mean) > SIGMAS * std / sqrt(offsets.size.toDouble())) {
            out += Finding(if (mean > 0) FindingKind.ALL_LATE else FindingKind.ALL_EARLY, mean, offsets.size)
        }
        if (std >= UNSTEADY_MS) out += Finding(FindingKind.UNSTEADY, std, offsets.size)
        val extra = passes.sumOf { it.extras.size }.toDouble() / all.size
        if (extra >= 0.15) out += Finding(FindingKind.EXTRA_HITS, extra, all.size)
        return out
    }

    /** Notes whose result says something about their own drum. */
    private fun attributable(p: PassRecord): List<LoggedNote> {
        if (p.source == HitSource.MIDI) return p.notes
        val perBeat = p.notes.groupingBy { it.beat }.eachCount()
        return p.notes.filter { perBeat[it.beat] == 1 }
    }

    private fun drumFindings(passes: List<PassRecord>): List<Finding> {
        val byDrum = passes.flatMap(::attributable).groupBy { it.instrument }
        val out = ArrayList<Finding>()
        for ((drum, notes) in byDrum) {
            if (notes.size < MIN_DRUM_NOTES) continue
            val miss = notes.count { it.offsetMs == null }.toDouble() / notes.size
            if (miss >= 0.2) out += Finding(FindingKind.DRUM_MISSED, miss, notes.size, drum)

            // Compared with the other drums, so a wrong latency setting can't cause it.
            val own = notes.mapNotNull { it.offsetMs }
            val rest = byDrum.filterKeys { it != drum }.values.flatten().mapNotNull { it.offsetMs }
            if (own.size < MIN_DRUM_NOTES || rest.size < MIN_DRUM_NOTES) continue
            val diff = own.average() - rest.average()
            val se = sqrt(own.sampleStd().let { it * it } / own.size + rest.sampleStd().let { it * it } / rest.size)
            if (abs(diff) >= DRUM_MS && abs(diff) > SIGMAS * se) {
                out += Finding(if (diff > 0) FindingKind.DRUM_LATE else FindingKind.DRUM_EARLY, diff, own.size, drum)
            }
        }
        // With two drums, "A late" and "B early" are the same fact: keep the one further from the click.
        val timing = out.filter { it.kind == FindingKind.DRUM_LATE || it.kind == FindingKind.DRUM_EARLY }
        if (timing.size == 2 && timing[0].kind != timing[1].kind) {
            val away = timing.associateWith { f -> abs(byDrum.getValue(f.instrument!!).mapNotNull { it.offsetMs }.average()) }
            out -= timing.minBy { away.getValue(it) }
        }
        return out.sortedByDescending { if (it.kind == FindingKind.DRUM_MISSED) it.value * 100 else abs(it.value) }
    }

    private class BarStat(val bar: Int, val kind: FindingKind, val value: Double, val samples: Int, val badness: Double)

    private fun barFindings(passes: List<PassRecord>, mean: Double, std: Double, missShare: Double): List<Finding> {
        val byBar = passes.flatMap { p -> p.notes.map { BarRange.barOf(it.beat, p.beatsPerBar) to it } }
            .groupBy({ it.first }, { it.second })
        if (byBar.size < 2) return emptyList() // nothing to compare with
        val bad = byBar.mapNotNull { (bar, notes) ->
            if (notes.size < MIN_BAR_NOTES) return@mapNotNull null
            val off = notes.mapNotNull { it.offsetMs }
            val miss = 1 - off.size.toDouble() / notes.size
            // Around the overall mean, so a bar that rushes as a whole counts too.
            val spread = if (off.size < MIN_BAR_NOTES) 0.0 else sqrt(off.sumOf { (it - mean) * (it - mean) } / off.size)
            when {
                miss >= max(0.25, missShare + 0.1) -> BarStat(bar, FindingKind.BARS_MISSED, miss, notes.size, 1 + miss)
                spread >= max(UNSTEADY_MS, 1.3 * std) -> BarStat(bar, FindingKind.BARS_UNSTEADY, spread, off.size, spread / 100)
                else -> null
            }
        }.sortedBy { it.bar }
        // Neighbouring bars with the same problem become one finding.
        val groups = ArrayList<MutableList<BarStat>>()
        for (b in bad) {
            val g = groups.lastOrNull()?.last()
            if (g != null && g.bar == b.bar - 1 && g.kind == b.kind) groups.last() += b else groups += mutableListOf(b)
        }
        return groups.sortedByDescending { g -> g.maxOf { it.badness } }.take(MAX_BAR_FINDINGS).map { g ->
            val n = g.sumOf { it.samples }
            Finding(g[0].kind, g.sumOf { it.value * it.samples } / n, n, bars = BarRange(g.first().bar, g.last().bar))
        }
    }

    private fun nextStep(chart: Chart, recent: List<PassRecord>, findings: List<Finding>): NextStep {
        val last = recent.lastOrNull() ?: return NextStep(StepKind.START, startSpeed(chart))
        val whole = last.bars.first <= firstBar(chart) && last.bars.last >= chart.barCount
        val here = if (whole) null else last.bars
        val focus = findings.firstOrNull { it.instrument != null }?.instrument
        // Only bars in the part just played, at most 4 so the loop stays short.
        val weak = findings.firstOrNull { it.bars != null && it.bars.first in last.bars }?.bars
            ?.let { BarRange(it.first, minOf(it.last, it.first + 3)) }

        if (last.accuracy < 0.85 && last.speed > MIN_SPEED + 1e-6) {
            val drop = if (last.accuracy < 0.7) 0.15 else 0.10
            return NextStep(StepKind.SLOW_DOWN, step(last.speed - drop), weak ?: here, focus)
        }
        if (weak != null && last.bars.count > weak.count) return NextStep(StepKind.LOOP_BARS, step(last.speed), weak, focus)

        // One clean pass can be luck, two in a row is progress.
        val streak = recent.reversed().takeWhile {
            it.accuracy >= CLEAN_ACCURACY && it.offsetStdMs <= CLEAN_STD_MS && it.bars == last.bars && abs(it.speed - last.speed) < 0.01
        }.size
        return when {
            streak < 2 -> NextStep(StepKind.REPEAT, step(last.speed), here, focus)
            last.speed < 0.99 -> NextStep(StepKind.SPEED_UP, minOf(1.0, step(last.speed + 0.05)), here, focus)
            whole -> NextStep(StepKind.DONE, step(last.speed), null, focus)
            else -> NextStep(StepKind.WHOLE_SONG, 1.0, null, focus)
        }
    }

    private fun firstBar(chart: Chart): Int =
        chart.events.minOfOrNull { BarRange.barOf(it.beat, chart.beatsPerBar) } ?: 1

    /** Slow a hard song down until it is one level easier, but not below 60%. */
    private fun startSpeed(chart: Chart): Double {
        val level = DifficultyGrader.grade(chart)?.level ?: return 1.0
        if (level.number <= 2) return 1.0
        return listOf(0.9, 0.8, 0.7).firstOrNull { DifficultyGrader.grade(chart, it)!!.level.number < level.number } ?: 0.6
    }

    /** The speed slider moves in steps of 5%. */
    private fun step(speed: Double): Double = round(speed * 20).coerceIn(10.0, 30.0) / 20
}
