package drum.core

/**
 * Converts between song time (seconds) and beat position using the beat times
 * from the pipeline. Between beats it interpolates linearly. Before the first
 * and after the last beat it extrapolates with the edge beat period. Same maths
 * as `time_to_beat` in pipeline/drumpipe/chart.py.
 */
class TempoMap(private val beats: List<Double>) {
    init {
        require(beats.size >= 2) { "need at least two beats" }
        for (i in 1 until beats.size) require(beats[i] > beats[i - 1]) { "beats must increase" }
    }

    private val firstPeriod = beats[1] - beats[0]
    private val lastPeriod = beats[beats.size - 1] - beats[beats.size - 2]

    fun beatAt(time: Double): Double {
        if (time <= beats.first()) return (time - beats.first()) / firstPeriod
        if (time >= beats.last()) return beats.size - 1 + (time - beats.last()) / lastPeriod
        var lo = 0
        var hi = beats.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (beats[mid] <= time) lo = mid else hi = mid
        }
        return lo + (time - beats[lo]) / (beats[hi] - beats[lo])
    }

    fun timeAt(beat: Double): Double {
        if (beat <= 0.0) return beats.first() + beat * firstPeriod
        val last = beats.size - 1
        if (beat >= last) return beats.last() + (beat - last) * lastPeriod
        val i = beat.toInt()
        return beats[i] + (beat - i) * (beats[i + 1] - beats[i])
    }
}
