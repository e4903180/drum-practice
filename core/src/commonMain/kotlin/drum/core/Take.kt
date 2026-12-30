package drum.core

import kotlin.math.abs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A recorded practice take. Everything is on one axis, "take seconds": the
 * device's monotonic clock, 0 = when the user pressed record. See ADR-0007.
 *
 * Hits keep their raw timestamp. [latencyMs] is applied when reviewing, so a
 * better calibration can be used on an old take.
 */
@Serializable
data class Take(
    val version: Int = SCHEMA_VERSION,
    val createdAtMs: Long,
    val durationSec: Double,
    /** The chart as it was while recording. Later edits don't change old takes. */
    val chart: Chart,
    val segments: List<TakeSegment>,
    val hits: List<TakeHit>,
    val latencyMs: Double = 0.0,
    val inputName: String = "",
    /** Take time of the first video frame, null when there is no video. */
    val videoStartSec: Double? = null,
    /** Take time of the first audio sample, null when there is no audio. */
    val audioStartSec: Double? = null,
) {
    init {
        require(version == SCHEMA_VERSION) { "unsupported take version $version" }
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 1
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun fromJson(text: String): Take = json.decodeFromString(serializer(), text)
    }
}

@Serializable
data class TakeHit(
    val takeSec: Double,
    val instrument: Instrument?,
    val velocity: Int = 100,
    val source: HitSource,
)

/**
 * A stretch of the take where the song played without a break at one speed.
 * [pass] goes up each time the song position jumps (loop wrap or seek).
 */
@Serializable
data class TakeSegment(
    val takeStart: Double,
    val takeEnd: Double,
    val songStart: Double,
    val speed: Double,
    val pass: Int,
    val loopStart: Double? = null,
    val loopEnd: Double? = null,
) {
    fun songAt(takeSec: Double): Double = songStart + (takeSec - takeStart) * speed
    fun takeAt(songSec: Double): Double = takeStart + (songSec - songStart) / speed
    val songEnd: Double get() = songAt(takeEnd)
}

/**
 * Builds the take → song mapping from player position samples (about 60 per
 * second, only while audio is really playing). Player positions jitter by some
 * ms, so each segment is placed by the median of its samples. A pause, a seek
 * or a loop wrap shows up as a lasting jump and starts a new segment.
 */
class TakeTimelineBuilder {
    private class Open(val speed: Double, val pass: Int, val loop: Pair<Double, Double>?) {
        val takes = ArrayList<Double>()
        val offsets = ArrayList<Double>() // song - speed * take
        fun add(take: Double, song: Double) {
            takes += take
            offsets += song - speed * take
        }

        /** Median over the latest samples, cheap enough for every tick. */
        fun recentOffset(): Double = median(offsets.subList(maxOf(0, offsets.size - RECENT), offsets.size))
        fun close(): TakeSegment {
            val start = takes.first()
            return TakeSegment(start, takes.last(), median(offsets) + speed * start, speed, pass, loop?.first, loop?.second)
        }
    }

    private class Sample(val take: Double, val song: Double)

    private val done = ArrayList<TakeSegment>()
    private var open: Open? = null
    private val suspects = ArrayList<Sample>()

    fun onPosition(takeSec: Double, songSec: Double, speed: Double, loop: Pair<Double, Double>? = null) {
        require(speed > 0)
        val cur = open
        if (cur == null || cur.speed != speed || cur.loop != loop) {
            suspects.clear()
            startSegment(listOf(Sample(takeSec, songSec)), speed, loop)
            return
        }
        if (takeSec <= cur.takes.last()) return
        if (abs(songSec - speed * takeSec - cur.recentOffset()) <= JUMP_SEC) {
            suspects.clear()
            if (takeSec - cur.takes.first() > MAX_SEGMENT_SEC) {
                // Fresh fit now and then, so clock drift can't build up.
                startSegment(listOf(Sample(takeSec, songSec)), speed, loop)
            } else {
                cur.add(takeSec, songSec)
            }
            return
        }
        // One odd sample is jitter. A few that agree with each other are a jump.
        val s = suspects.lastOrNull()
        if (s != null && abs((songSec - s.song) - speed * (takeSec - s.take)) > JUMP_SEC) suspects.clear()
        suspects += Sample(takeSec, songSec)
        if (suspects.size >= SAMPLES_TO_CONFIRM) {
            startSegment(suspects.toList(), speed, loop)
            suspects.clear()
        }
    }

    private fun startSegment(samples: List<Sample>, speed: Double, loop: Pair<Double, Double>?) {
        val prev = open?.close()?.also { done += it }
        val first = samples.first()
        val pass = when {
            prev == null -> 0
            // Same place in the song (pause, speed change, refit): still the same pass.
            abs(first.song - prev.songEnd) <= CONTINUE_SEC * maxOf(1.0, speed) -> prev.pass
            else -> prev.pass + 1
        }
        open = Open(speed, pass, loop).also { o -> samples.forEach { o.add(it.take, it.song) } }
    }

    fun build(): List<TakeSegment> = done + listOfNotNull(open?.close())

    companion object {
        private const val JUMP_SEC = 0.030
        private const val CONTINUE_SEC = 0.1
        private const val SAMPLES_TO_CONFIRM = 3
        private const val RECENT = 31
        private const val MAX_SEGMENT_SEC = 30.0

        internal fun median(v: List<Double>): Double {
            val s = v.sorted()
            val n = s.size
            return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
        }
    }
}
