package drum.core

/** One scored stretch of playing. Beats are chart beats, [toBeat] exclusive. */
data class ScoredPass(
    val report: PracticeReport,
    val fromBeat: Double,
    val toBeat: Double,
    val speed: Double,
)

/**
 * Collects hits while the song plays and cuts them into passes.
 *
 * A loop wrap needs care: a hit just before the wrap can be an early first note
 * of the next pass, and a hit on the last note can arrive after the wrap (input
 * latency). So hits are kept on an "unwrapped" clock that keeps counting across
 * wraps, and a finished pass is scored a moment later, in [poll].
 *
 * Only the played part is scored: a pass that starts or ends in the middle of
 * the loop doesn't report the rest as missed.
 */
class PassTracker(latencyMs: Double = 0.0, private val matcher: HitMatcher = HitMatcher()) {
    private class Open(val startSec: Double, val endSec: Double, val offsetSec: Double)

    /** Real time to wait after a wrap before scoring: match window + latency + a bit of slack. */
    private val graceSec = (WINDOW_MS + latencyMs + 50.0) / 1000.0
    private var hits = ArrayList<Hit>() // songTime on the unwrapped clock
    private var offsetSec = 0.0
    private var startSec = 0.0
    private var pending: Open? = null

    /** Start collecting at [positionSec]. Drops anything collected before. */
    fun start(positionSec: Double) {
        hits.clear()
        pending = null
        offsetSec = 0.0
        startSec = positionSec
    }

    /** [hit].songTime is the plain song time, as reported by the player. */
    fun add(hit: Hit) {
        hits += hit.copy(songTime = hit.songTime + offsetSec)
    }

    /** Call when the player jumps from the loop end back to the loop start. */
    fun wrap(chart: Chart, loopStartSec: Double, loopEndSec: Double, speed: Double): ScoredPass? {
        val unfinished = pending?.let { score(chart, it, speed) }
        pending = Open(startSec, loopEndSec, offsetSec)
        offsetSec += loopEndSec - loopStartSec
        startSec = loopStartSec
        return unfinished
    }

    /** Call on every position update. Returns the finished pass once it can be scored. */
    fun poll(chart: Chart, positionSec: Double, speed: Double): ScoredPass? {
        val p = pending ?: return null
        if (positionSec < startSec + graceSec * speed) return null
        pending = null
        return score(chart, p, speed)
    }

    /**
     * Ends the current pass at [positionSec] (stop, seek or speed change) and
     * returns what can be scored, oldest first. Continue with [start].
     */
    fun cut(chart: Chart, positionSec: Double, speed: Double): List<ScoredPass> {
        val first = pending?.let { score(chart, it, speed) }
        pending = null
        val last = if (positionSec > startSec) score(chart, Open(startSec, positionSec, offsetSec), speed) else null
        hits.clear()
        return listOfNotNull(first, last)
    }

    private fun score(chart: Chart, p: Open, speed: Double): ScoredPass? {
        val window = WINDOW_MS / 1000.0 * speed
        val end = p.offsetSec + p.endSec
        val (mine, later) = hits.partition { it.songTime < end + window }
        val tm = chart.tempoMap
        // The epsilon keeps a note exactly on the boundary on the right side after time -> beat rounding.
        val from = tm.beatAt(p.startSec) - BEAT_EPS
        val to = tm.beatAt(p.endSec) - BEAT_EPS
        val report = matcher.evaluate(chart, mine.map { it.copy(songTime = it.songTime - p.offsetSec) }, speed, from, to)
        // An unmatched hit near the end may belong to the first note of the next pass.
        val (keep, extra) = report.extraHits.partition { it.songTime >= p.endSec - window }
        hits = ArrayList(keep.map { it.copy(songTime = it.songTime + p.offsetSec) } + later)
        if (mine.size == keep.size || report.notes.isEmpty()) return null // nothing played
        return ScoredPass(report.copy(extraHits = extra), from + BEAT_EPS, to + BEAT_EPS, speed)
    }

    private companion object {
        const val WINDOW_MS = 100.0 // HitMatcher's widest window
        const val BEAT_EPS = 1e-6
    }
}
