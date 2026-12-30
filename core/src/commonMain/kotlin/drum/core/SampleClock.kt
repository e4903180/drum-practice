package drum.core

import kotlin.math.abs

/**
 * Maps microphone sample numbers to the monotonic clock (nanoseconds).
 *
 * The audio chip's clock and the system clock drift apart, by tens of ms over a
 * long session, so one reading at the start is not enough. Prefer the capture
 * timestamps of the audio system ([onTimestamp]). Without them, use the moments
 * at which reads return ([onRead]): those are only ever late, so the earliest
 * one of the last few seconds is the best estimate.
 */
class SampleClock(private val sampleRate: Int) {
    private var timestampOrigin: Long? = null
    private class Read(val nanos: Long, val origin: Long)
    private val reads = ArrayDeque<Read>() // origins increase, so the first is the smallest

    /** [samplesRead] samples had been read in total at [nanos]. Call after every read. */
    fun onRead(samplesRead: Long, nanos: Long) {
        val origin = nanos - toNanos(samplesRead)
        while (reads.isNotEmpty() && reads.last().origin >= origin) reads.removeLast()
        reads.addLast(Read(nanos, origin))
        while (nanos - reads.first().nanos > WINDOW_NANOS) reads.removeFirst()
    }

    /**
     * Sample [frame] was captured at [nanos]. Not used while it contradicts the
     * reads: some devices report nonsense, and after an overrun the system may
     * have counted samples that never reached us.
     */
    fun onTimestamp(frame: Long, nanos: Long) {
        val origin = nanos - toNanos(frame)
        val readOrigin = reads.firstOrNull()?.origin ?: return
        timestampOrigin = origin.takeIf { abs(it - readOrigin) <= MAX_DISAGREEMENT_NANOS }
    }

    /** When sample number [sample] was captured. Needs at least one [onRead]. */
    fun nanosAt(sample: Long): Long {
        val origin = timestampOrigin ?: reads.firstOrNull()?.origin ?: error("no samples read yet")
        return origin + toNanos(sample)
    }

    // Split so that it stays exact and can't overflow in long sessions.
    private fun toNanos(samples: Long): Long =
        samples / sampleRate * NANOS + samples % sampleRate * NANOS / sampleRate

    private companion object {
        const val NANOS = 1_000_000_000L
        const val WINDOW_NANOS = 5 * NANOS
        const val MAX_DISAGREEMENT_NANOS = 150_000_000L // more than a normal read delay
    }
}
