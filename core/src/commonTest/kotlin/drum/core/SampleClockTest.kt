package drum.core

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SampleClockTest {
    private val sr = 44100
    private val start = 5_000_000_000L

    /** A mic whose clock runs [ppm] slow, read in blocks of 512 that arrive 5 to 25 ms late. */
    private fun run(minutes: Int, ppm: Double, withTimestamps: Boolean): Double {
        val clock = SampleClock(sr)
        val rnd = Random(1)
        fun trueNanos(sample: Long) = start + (sample * 1e9 / sr * (1 + ppm / 1e6)).toLong()
        var n = 0L
        while (n < minutes * 60L * sr) {
            n += 512
            clock.onRead(n, trueNanos(n) + rnd.nextLong(5_000_000, 25_000_000))
            if (withTimestamps) clock.onTimestamp(n, trueNanos(n))
        }
        return abs(clock.nanosAt(n) - trueNanos(n)) / 1e6
    }

    @Test fun timestampsFollowADriftingClock() {
        assertTrue(run(20, ppm = 50.0, withTimestamps = true) < 0.1)
    }

    @Test fun readsAloneStayWithinTheSmallestReadDelay() {
        // one reading at the start would be 60 ms off by now
        assertTrue(run(20, ppm = 50.0, withTimestamps = false) < 6.0)
    }

    @Test fun ignoresNonsenseTimestamps() {
        val clock = SampleClock(sr)
        clock.onRead(44100, start + 1_000_000_000L)
        clock.onTimestamp(0, 0)
        assertEquals(start, clock.nanosAt(0))
        assertEquals(start + 500_000_000L, clock.nanosAt(22050))
    }

    @Test fun recoversAfterLostSamples() {
        // 1 s is lost after 10 s. The system counts it, but we never get to read it.
        val clock = SampleClock(sr)
        val lost = sr.toLong()
        fun trueNanos(frame: Long) = start + frame * 1_000_000_000L / sr
        var n = 0L
        while (n < 20L * sr) {
            n += 512
            val frame = if (n > 10L * sr) n + lost else n
            clock.onRead(n, trueNanos(frame) + 10_000_000)
            clock.onTimestamp(frame, trueNanos(frame))
        }
        assertTrue(abs(clock.nanosAt(n) - trueNanos(n + lost)) <= 10_000_000)
    }
}
