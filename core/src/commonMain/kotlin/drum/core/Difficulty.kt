package drum.core

import kotlin.math.ceil

/** Five levels. [minScore] is the lowest score (0..100) of the level. */
enum class Level(val number: Int, val minScore: Double) {
    BEGINNER(1, 0.0), EASY(2, 20.0), MEDIUM(3, 35.0), HARD(4, 55.0), EXPERT(5, 75.0);

    companion object {
        fun of(score: Double): Level = entries.last { score >= it.minScore }
    }
}

/** What makes a chart hard. Each part is 0..1. */
data class Difficulty(
    val score: Double,
    val hands: Double,
    val kick: Double,
    val syncopation: Double,
    val variation: Double,
    val kit: Double,
    /** Busy-bar rates in notes per second, for display. */
    val handRate: Double,
    val kickRate: Double,
) {
    val level: Level get() = Level.of(score)
}

/**
 * Grades a chart from countable things: how fast the hands and the kick foot
 * move in the busy bars, how much falls off the beat, how often the pattern
 * changes, and how many parts of the kit are used. See ADR-0008.
 */
object DifficultyGrader {
    const val MIN_EVENTS = 8

    /** Null when there are too few notes to grade. */
    fun grade(chart: Chart, speed: Double = 1.0, bars: BarRange? = null): Difficulty? {
        require(speed > 0)
        val bpb = chart.beatsPerBar
        val events = chart.events.filter { bars == null || BarRange.barOf(it.beat, bpb) in bars }
        return if (events.size < MIN_EVENTS) null else rate(chart, events, speed)
    }

    private fun rate(chart: Chart, events: List<ChartEvent>, speed: Double = 1.0): Difficulty {
        val bpb = chart.beatsPerBar
        val byBar = events.groupBy { BarRange.barOf(it.beat, bpb) }
        val tm = chart.tempoMap
        fun busyRate(pick: (ChartEvent) -> Boolean): Double = byBar.map { (bar, ev) ->
            val sec = tm.timeAt(bar.toDouble() * bpb) - tm.timeAt((bar - 1.0) * bpb)
            ev.count(pick) / sec * speed
        }.busy()

        val handRate = busyRate { it.instrument != Instrument.KD }
        val kickRate = busyRate { it.instrument == Instrument.KD }
        val main = events.filter { it.instrument == Instrument.KD || it.instrument == Instrument.SD }
        val sync = if (main.isEmpty()) 0.0 else main.sumOf { offBeatWeight(it.beat) } / main.size
        val patterns = byBar.mapValues { (bar, ev) ->
            ev.map { it.instrument to ((it.beat - (bar - 1.0) * bpb) * GRID).toInt() }.toSet()
        }
        val pairs = patterns.keys.filter { (it + 1) in patterns }
        val changes = if (pairs.isEmpty()) 0.0
        else pairs.count { patterns[it] != patterns[it + 1] }.toDouble() / pairs.size

        val hands = scale(handRate, 3.0, 14.0)
        val kick = scale(kickRate, 1.0, 7.0)
        val syncopation = scale(sync, 0.0, 0.6)
        val kit = scale(events.map { it.instrument }.distinct().size.toDouble(), 2.0, 5.0)
        val score = 30 * hands + 25 * kick + 25 * syncopation + 10 * changes + 10 * kit
        return Difficulty(score, hands, kick, syncopation, changes, kit, handRate, kickRate)
    }

    /**
     * The hardest [length] bars in a row, or null when nothing can be graded.
     * Compares the average of single bars: grading a window as a whole would
     * prefer windows that mix one hard bar with a different easy one.
     */
    fun hardestBars(chart: Chart, length: Int = 4): BarRange? {
        if (chart.events.size < MIN_EVENTS) return null
        val n = chart.barCount
        if (n <= length) return BarRange(1, n)
        val byBar = chart.events.groupBy { BarRange.barOf(it.beat, chart.beatsPerBar) }
        val scores = (1..n).map { bar -> byBar[bar]?.let { rate(chart, it).score } ?: 0.0 }
        return (1..n - length + 1).maxBy { first -> scores.subList(first - 1, first - 1 + length).sum() }
            .let { BarRange(it, it + length - 1) }
    }

    private const val GRID = 24 // fits 16ths and triplets

    private fun offBeatWeight(beat: Double): Double {
        val f = beat - kotlin.math.floor(beat)
        return when {
            f < 0.01 || f > 0.99 -> 0.0
            kotlin.math.abs(f - 0.5) < 0.01 -> 0.5
            else -> 1.0
        }
    }

    private fun scale(v: Double, lo: Double, hi: Double) = ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0)

    /** 90th percentile: the busy bars, without one stray fill deciding the level. */
    private fun List<Double>.busy(): Double = sorted()[(ceil(size * 0.9).toInt() - 1).coerceAtLeast(0)]
}
