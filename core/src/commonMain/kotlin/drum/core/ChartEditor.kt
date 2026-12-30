package drum.core

import kotlin.math.abs
import kotlin.math.round

/**
 * Manual chart correction (toms and cymbals transcribe poorly). Every edit
 * makes a new immutable [Chart] and can be undone and redone.
 */
class ChartEditor(initial: Chart) {
    var chart: Chart = initial
        private set
    private val undoStack = ArrayDeque<Chart>()
    private val redoStack = ArrayDeque<Chart>()

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    /** Snap a beat position to this chart's grid. */
    fun snap(beat: Double): Double = round(beat * chart.subdivision) / chart.subdivision

    fun hasHit(beat: Double, instrument: Instrument): Boolean =
        chart.events.any { it.instrument == instrument && same(it.beat, snap(beat)) }

    /** Add a hit at the grid step, or remove it if one is there. Returns true if added. */
    fun toggle(beat: Double, instrument: Instrument, velocity: Int = 100): Boolean {
        val b = snap(beat)
        require(b >= 0) { "beat must be >= 0" }
        val existing = chart.events.filter { it.instrument == instrument && same(it.beat, b) }
        return if (existing.isNotEmpty()) {
            apply(chart.events - existing.toSet())
            false
        } else {
            val e = ChartEvent(chart.tempoMap.timeAt(b), b, instrument, velocity)
            apply(chart.events + e)
            true
        }
    }

    /** Change the instrument of a hit (e.g. a tom transcribed as snare). */
    fun reassign(beat: Double, from: Instrument, to: Instrument) {
        val b = snap(beat)
        val target = chart.events.firstOrNull { it.instrument == from && same(it.beat, b) }
            ?: throw IllegalArgumentException("no $from hit at beat $b")
        val rest = chart.events - target
        val merged = if (rest.any { it.instrument == to && same(it.beat, b) }) rest
        else rest + target.copy(instrument = to)
        apply(merged)
    }

    /**
     * True if [move] would succeed: there is a hit at [beat], the target step is
     * inside the chart, and the same drum isn't already hit there (moving onto
     * it would silently drop one of the two hits).
     */
    fun canMove(beat: Double, instrument: Instrument, steps: Int): Boolean {
        val to = snap(beat) + steps.toDouble() / chart.subdivision
        return steps != 0 && to >= 0 && to < chart.gridBars * chart.beatsPerBar &&
            hasHit(beat, instrument) && !hasHit(to, instrument)
    }

    /**
     * Move a hit by [steps] grid steps (negative = earlier). Its time becomes the
     * time of the new step. Returns the new beat, or null if [canMove] is false.
     */
    fun move(beat: Double, instrument: Instrument, steps: Int): Double? {
        if (!canMove(beat, instrument, steps)) return null
        val from = snap(beat)
        val to = snap(from + steps.toDouble() / chart.subdivision)
        apply(chart.events.map {
            if (it.instrument == instrument && same(it.beat, from)) it.copy(beat = to, time = chart.tempoMap.timeAt(to))
            else it
        })
        return to
    }

    /** True if the hits differ from [original]. The order of events doesn't matter. */
    fun differsFrom(original: Chart): Boolean = chart.events.toSet() != original.events.toSet()

    /** Go back to the events of [original] (the automatic transcription). Can be undone. */
    fun revertTo(original: Chart) = apply(original.events)

    /** Remove every hit of one instrument in [fromBeat, toBeat). */
    fun clearRange(fromBeat: Double, toBeat: Double, instrument: Instrument? = null) {
        apply(chart.events.filterNot {
            it.beat >= fromBeat && it.beat < toBeat && (instrument == null || it.instrument == instrument)
        })
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(chart)
        chart = prev
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(chart)
        chart = next
    }

    private fun apply(events: List<ChartEvent>) {
        val sorted = events.sortedWith(compareBy({ it.beat }, { it.instrument.ordinal }))
        if (sorted.toSet() == chart.events.toSet()) return // nothing changed: no empty undo step
        undoStack.addLast(chart)
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        chart = chart.copy(events = sorted)
    }

    private fun same(a: Double, b: Double) = abs(a - b) < 1e-6

    companion object {
        const val MAX_UNDO = 200
    }
}
