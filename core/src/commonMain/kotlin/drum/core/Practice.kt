package drum.core

import kotlin.math.floor

/** A-B section loop in beats, end exclusive. */
data class LoopRegion(val startBeat: Double, val endBeat: Double) {
    init {
        require(endBeat > startBeat) { "loop end must be after start" }
    }
}

/**
 * Practice transport logic shared by both apps. The platform player only
 * reports its position (song time) and performs seeks and rate changes. All
 * decisions live here so Android and iOS can't drift apart.
 */
class PracticeSession(val chart: Chart) {
    var speed: Double = 1.0
        private set
    var loop: LoopRegion? = null
        private set

    fun setSpeed(value: Double) {
        require(value in MIN_SPEED..MAX_SPEED) { "speed must be in $MIN_SPEED..$MAX_SPEED" }
        speed = value
    }

    /**
     * Set a loop from two beat positions picked on the chart (any order). When
     * [snapToBars] is true, the loop is widened to whole bars, which is what
     * drummers usually want.
     */
    fun setLoop(a: Double, b: Double, snapToBars: Boolean = true): LoopRegion {
        var start = minOf(a, b)
        var end = maxOf(a, b)
        if (snapToBars) {
            val bpb = chart.beatsPerBar.toDouble()
            start = floor(start / bpb) * bpb
            end = (floor(end / bpb) + 1) * bpb
        }
        if (end <= start) end = start + chart.beatsPerBar
        return LoopRegion(start, end).also { loop = it }
    }

    fun clearLoop() {
        loop = null
    }

    fun loopTimes(): Pair<Double, Double>? =
        loop?.let { chart.tempoMap.timeAt(it.startBeat) to chart.tempoMap.timeAt(it.endBeat) }

    /** Where playback should start: the loop start, or the song start. Never before the audio starts. */
    fun startTime(): Double = maxOf(0.0, loopTimes()?.first ?: 0.0)

    /**
     * Call on every player position update. Returns a time to seek to when the
     * position has passed the loop end (or is before the loop start), else null.
     */
    fun seekIfNeeded(positionSec: Double): Double? {
        val (start, end) = loopTimes() ?: return null
        return if (positionSec >= end || positionSec < start - EARLY_TOLERANCE_SEC) startTime() else null
    }

    /**
     * Call when the player reached the end of the audio at [positionSec]. A loop
     * over the last bar usually ends after the audio does, so [seekIfNeeded]
     * never sees its end. Returns the time to continue from, or null to stop.
     */
    fun seekAtSongEnd(positionSec: Double): Double? =
        startTime().takeIf { loop != null && it < positionSec }

    /** Beat under the playhead, for moving the chart cursor. */
    fun beatAt(positionSec: Double): Double = chart.tempoMap.beatAt(positionSec)

    /** alphaTab cursor position in MIDI ticks (960 per quarter note). */
    fun alphaTabTickAt(positionSec: Double): Int =
        maxOf(0, (beatAt(positionSec) * TICKS_PER_BEAT).toInt())

    /** Count-in click times (song time) before playing from [fromSec]: one bar. */
    fun countInClicks(fromSec: Double): List<Double> {
        val b = beatAt(fromSec)
        return (chart.beatsPerBar downTo 1).map { chart.tempoMap.timeAt(b - it) }
    }

    companion object {
        const val MIN_SPEED = 0.25
        const val MAX_SPEED = 2.0
        const val TICKS_PER_BEAT = 960
        private const val EARLY_TOLERANCE_SEC = 0.05
    }
}
