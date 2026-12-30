package drum.core

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.*

/** 120 bpm, snare on every beat from 0 to 31. */
private val chart = Chart(
    tempoBpm = 120.0, beats = (0..32).map { it * 0.5 },
    events = (0 until 32).map { ChartEvent(it * 0.5, it.toDouble(), Instrument.SD) },
)

/** Plays a fake song into the builder, with ±4 ms position jitter like a real player. */
private class FakePlayer(seed: Int = 1) {
    val builder = TakeTimelineBuilder()
    private val rnd = Random(seed)
    var take = 0.0
    fun play(fromSong: Double, seconds: Double, speed: Double = 1.0, loop: Pair<Double, Double>? = null): Double {
        val t0 = take
        while (take - t0 < seconds) {
            builder.onPosition(take, fromSong + (take - t0) * speed + rnd.nextDouble(-0.004, 0.004), speed, loop)
            take += 0.016
        }
        return fromSong + (take - t0) * speed
    }
}

private fun sd(t: Double) = TakeHit(t, Instrument.SD, source = HitSource.MIDI)
private fun take(p: FakePlayer, hits: List<TakeHit>, latencyMs: Double = 0.0) =
    Take(createdAtMs = 0, durationSec = p.take, chart = chart, segments = p.builder.build(), hits = hits, latencyMs = latencyMs)

class TakeTimelineTest {
    @Test fun jitterStaysOneSegment() {
        val p = FakePlayer()
        p.take = 1.0
        p.play(0.0, 5.0)
        val s = p.builder.build().single()
        assertEquals(2.0, s.songAt(3.0), 0.003)
    }

    @Test fun oneOddSampleIsIgnored() {
        val b = TakeTimelineBuilder()
        for (i in 0 until 100) b.onPosition(i * 0.016, if (i == 50) 9.0 else i * 0.016, 1.0)
        assertEquals(1, b.build().size)
    }

    @Test fun pauseKeepsPassAndSeekStartsNewOne() {
        val p = FakePlayer()
        val at = p.play(0.0, 2.0)
        p.take += 3.0 // paused
        p.play(at, 2.0)
        p.play(10.0, 1.0) // seek
        assertEquals(listOf(0, 0, 1), p.builder.build().map { it.pass })
    }

    @Test fun speedChangeAndRefitKeepPass() {
        val p = FakePlayer()
        val at = p.play(0.0, 2.0)
        p.play(at, 40.0, speed = 0.25)
        val s = p.builder.build()
        assertEquals(setOf(0), s.map { it.pass }.toSet())
        assertEquals(3, s.size) // speed change, then one refit after 30 s
    }
}

class TakeReviewTest {
    @Test fun marksEarlyLateMissExtra() {
        val p = FakePlayer()
        p.take = 1.0 // playback started 1 s into the take
        p.play(0.0, 2.3)
        // notes at song 0, .5, 1, 1.5, 2 -> take 1, 1.5, 2, 2.5, 3
        val r = TakeReview(take(p, listOf(sd(1.0), sd(1.44), sd(2.06), sd(2.75), sd(3.0))))
        assertEquals(
            listOf(MarkKind.ON_TIME, MarkKind.EARLY, MarkKind.LATE, MarkKind.MISS, MarkKind.EXTRA, MarkKind.ON_TIME),
            r.marks.map { it.kind },
        )
        assertEquals(-60.0, r.marks[1].offsetMs!!, 3.0)
        assertEquals(1.44, r.marks[1].hitSec!!, 1e-3 * 3)
        assertEquals(0.8, r.passes.single().report.accuracy, 1e-9)
        assertEquals(1, r.passes.single().report.extraHits.size)
    }

    @Test fun loopPassesAreJudgedSeparatelyIncludingTheWrap() {
        val p = FakePlayer()
        val loop = 2.0 to 4.0 // beats 4..8, four notes
        val hits = ArrayList<TakeHit>()
        repeat(3) {
            val t0 = p.take
            // The first beat is hit 40 ms early, so before the wrap in passes 2 and 3.
            hits += listOf(sd(t0 - 0.04), sd(t0 + 0.5), sd(t0 + 1.0), sd(t0 + 1.5))
            p.play(2.0, 2.01, loop = loop) // the wrap is noticed 10 ms late
        }
        val r = TakeReview(take(p, hits))
        assertEquals(3, r.passes.size)
        for (x in r.passes) {
            assertEquals(4, x.report.notes.size)
            assertEquals(4, x.report.hitCount)
            assertEquals(0, x.report.extraHits.size)
        }
        assertEquals(3, r.marks.count { it.kind == MarkKind.EARLY && it.beat == 4.0 })
    }

    @Test fun lateFirstSampleStillCountsTheFirstNote() {
        val p = FakePlayer()
        p.play(2.03, 1.0) // seeked to the note at 2.0, first sample 30 ms later
        assertEquals(4.0, TakeReview(take(p, emptyList())).marks.first().beat)
    }

    @Test fun latencyShiftsHitsAndSong() {
        val p = FakePlayer()
        p.play(0.0, 3.0)
        val hits = listOf(0.0, 0.5, 1.0, 1.5, 2.0, 2.5).map { sd(it + 0.12) }
        val raw = take(p, hits)
        assertTrue(TakeReview(raw).marks.none { it.kind == MarkKind.ON_TIME })
        val r = TakeReview(raw, latencyMs = 120.0)
        assertTrue(r.marks.all { it.kind == MarkKind.ON_TIME })
        // The user heard song time 1.0 at take time 1.12, which is where the hit is.
        assertEquals(1.0, r.songAt(1.12)!!, 0.003)
        assertEquals(1.12, r.takeAt(2.0, 0)!!, 0.003)
    }

    @Test fun halfSpeedOffsetsAreRealMs() {
        val p = FakePlayer()
        p.play(0.0, 4.0, speed = 0.5) // notes every real second
        val r = TakeReview(take(p, listOf(sd(0.0), sd(1.06), sd(2.0), sd(3.0))))
        assertEquals(60.0, r.marks[1].offsetMs!!, 5.0)
        assertEquals(MarkKind.LATE, r.marks[1].kind)
    }

    @Test fun micChordAndPause() {
        val c = chart.copy(events = chart.events + ChartEvent(0.5, 1.0, Instrument.KD))
        val p = FakePlayer()
        val at = p.play(0.0, 0.9)
        val pausedHit = p.take + 1.0
        p.take += 2.0
        p.play(at, 0.5)
        val hits = listOf(0.0, 0.5, pausedHit).map { TakeHit(it, null, source = HitSource.MIC) }
        val r = TakeReview(take(p, hits).copy(chart = c))
        assertEquals(2, r.marks.count { it.beat == 1.0 && it.kind == MarkKind.ON_TIME })
        assertEquals(0, r.marks.count { it.kind == MarkKind.EXTRA }) // hits while paused don't count
        assertNull(r.songAt(pausedHit))
        assertEquals(1, r.passes.size)
    }

    @Test fun hitOnUnjudgedLastNoteIsNotExtra() {
        val p = FakePlayer()
        p.play(0.0, 1.05) // stop right after the note at 1.0
        val r = TakeReview(take(p, listOf(sd(0.0), sd(0.5), sd(0.98))))
        assertEquals(listOf(MarkKind.ON_TIME, MarkKind.ON_TIME), r.marks.map { it.kind })
    }

    @Test fun jsonRoundTripAndHelpers() {
        val p = FakePlayer()
        p.play(0.0, 2.3)
        val t = take(p, listOf(sd(0.0), TakeHit(1.06, null, source = HitSource.MIC))).copy(videoStartSec = 0.1)
        assertEquals(t, Take.fromJson(t.toJson()))
        val r = TakeReview(t)
        assertEquals(1.0, r.nextProblem(0.1)!!.beat)
        assertEquals(1.0, r.previousProblem(0.95)!!.beat)
        assertTrue(r.chartMarksJson(0).startsWith("""[{"tick":0,"kind":"ON_TIME","inst":"SD","ms":"""))
        assertEquals(r.marks.filter { it.timeSec in 0.4..1.2 }, r.marksBetween(0.4, 1.2))
        assertEquals(960, r.alphaTabTickAt(0.5), "cursor")
    }

    private fun assertEquals(expected: Int, actual: Int, what: String) =
        assertTrue(abs(expected - actual) <= 10, "$what: expected about $expected, got $actual")
}

class FollowSyncTest {
    @Test fun convergesWithoutSeeking() {
        for (startLag in listOf(0.2, -0.2, 0.05)) for (rate in listOf(0.5, 1.0)) {
            var target = 10.0
            var actual = target - startLag * rate
            var seeks = 0
            repeat(400) { // 6.4 s
                val f = when (val a = FollowSync.correct(target, actual, rate)) {
                    is FollowSync.Seek -> { seeks++; 1.0 }
                    is FollowSync.Rate -> a.factor
                }
                target += 0.016 * rate
                actual += 0.016 * rate * f
            }
            assertEquals(0, seeks)
            assertTrue(abs(target - actual) / rate < 0.015, "lag ${target - actual}")
        }
        assertEquals(FollowSync.Seek(5.0), FollowSync.correct(5.0, 4.0, 1.0))
    }
}
