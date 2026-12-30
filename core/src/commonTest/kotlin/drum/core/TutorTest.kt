package drum.core

import kotlin.random.Random
import kotlin.test.*

private const val SPB = 0.5 // 120 bpm

private fun chart(bars: Int, bpm: Double = 120.0, pattern: (Int) -> List<Pair<Double, Instrument>>): Chart {
    val s = 60 / bpm
    return Chart(
        tempoBpm = bpm, beats = (0..bars * 4).map { it * s },
        events = (0 until bars).flatMap { b -> pattern(b).map { (p, i) -> ChartEvent((b * 4 + p) * s, b * 4 + p, i) } },
    )
}

private val ROCK = (0 until 8).map { it * 0.5 to Instrument.HH } +
    listOf(0.0 to Instrument.KD, 2.0 to Instrument.KD, 1.0 to Instrument.SD, 3.0 to Instrument.SD)

private fun rock(bars: Int = 8) = chart(bars) { ROCK }

/** Plays [c] with [offsetMs] per note (null = miss). */
private fun play(
    c: Chart, speed: Double = 1.0, source: HitSource = HitSource.MIDI, bars: BarRange = BarRange(1, c.barCount),
    extras: Int = 0, offsetMs: (ChartEvent) -> Double?,
) = PassRecord(
    atEpochMs = 0, source = source, speed = speed, beatsPerBar = 4,
    fromBeat = bars.fromBeat(4), toBeat = bars.toBeat(4),
    notes = c.events.filter { BarRange.barOf(it.beat, 4) in bars }.map { LoggedNote(it.beat, it.instrument, offsetMs(it)) },
    extras = List(extras) { LoggedExtra(0.0) },
)

class PassTrackerTest {
    private val c = chart(4) { listOf(0.0, 1.0, 2.0, 3.0, 3.75).map { it to Instrument.SD } }
    private val loopEnd = 4 * SPB
    private fun hit(t: Double) = Hit(t, Instrument.SD, source = HitSource.MIDI)
    private fun PracticeReport.offsets() = notes.map { n -> n.offsetMs?.let { kotlin.math.round(it) } }

    @Test fun hitsAroundTheWrapGoToTheRightPass() {
        val t = PassTracker(latencyMs = 80.0)
        t.start(0.0)
        listOf(0.0, 0.5, 1.0, 1.5).forEach { t.add(hit(it)) }
        t.add(hit(loopEnd - 0.02)) // early first note of the next pass
        assertNull(t.wrap(c, 0.0, loopEnd, 1.0))
        t.add(hit(-0.095)) // last note (at -0.125 on the new clock), 30 ms late, reported after the wrap
        assertNull(t.poll(c, 0.05, 1.0)) // too soon
        val first = assertNotNull(t.poll(c, 0.3, 1.0))
        assertEquals(listOf<Double?>(0.0, 0.0, 0.0, 0.0, 30.0), first.report.offsets())
        assertTrue(first.report.extraHits.isEmpty())
        assertNull(t.poll(c, 0.4, 1.0)) // only once

        listOf(0.5, 1.0, 1.5, 1.875).forEach { t.add(hit(it)) }
        val second = t.cut(c, loopEnd, 1.0).single()
        assertEquals(listOf<Double?>(-20.0, 0.0, 0.0, 0.0, 0.0), second.report.offsets())
    }

    @Test fun onlyThePlayedPartIsScored() {
        val t = PassTracker()
        t.start(0.6) // after the second note
        listOf(1.0, 1.5).forEach { t.add(hit(it)) }
        val p = t.cut(c, 1.6, 1.0).single()
        assertEquals(listOf(2.0, 3.0), p.report.notes.map { it.expected.beat })
        assertEquals(1.0, p.report.accuracy)
    }

    @Test fun silenceIsNotAPass() {
        val t = PassTracker()
        t.start(0.0)
        t.wrap(c, 0.0, loopEnd, 1.0)
        assertNull(t.poll(c, 1.0, 1.0))
        assertTrue(t.cut(c, 1.0, 1.0).isEmpty())
    }

    @Test fun wrongHitsAreExtraExactlyOnce() {
        val t = PassTracker()
        t.start(0.0)
        listOf(0.0, 0.25, 0.5).forEach { t.add(hit(it)) } // 0.25 matches nothing
        t.wrap(c, 0.0, loopEnd, 1.0)
        assertEquals(1, t.poll(c, 0.5, 1.0)!!.report.extraHits.size)
        t.add(hit(0.5))
        assertEquals(0, t.cut(c, 0.7, 1.0).single().report.extraHits.size)
    }

    @Test fun worksAtHalfSpeedAndOverManyWraps() {
        val t = PassTracker()
        t.start(0.0)
        repeat(5) { n ->
            // 40 ms late in real time = 20 ms of song time at half speed
            listOf(0.0, 0.5, 1.0, 1.5, 1.875).forEach { t.add(hit(it + 0.02)) }
            t.wrap(c, 0.0, loopEnd, 0.5)
            val p = assertNotNull(t.poll(c, 0.2, 0.5), "pass $n")
            assertEquals(List<Double?>(5) { 40.0 }, p.report.offsets())
        }
    }
}

class PracticeLogTest {
    @Test fun roundTripSkipsBrokenLines() {
        val r = play(rock(1)) { if (it.instrument == Instrument.KD) null else 5.0 }.copy(extras = listOf(LoggedExtra(1.5)))
        val line = PracticeLog.encodeLine(r)
        assertFalse('\n' in line)
        val newer = line.replace("\"atEpochMs\"", "\"version\":99,\"atEpochMs\"")
        assertEquals(listOf(r, r), PracticeLog.parse("$line\n${line.dropLast(9)}\n$newer\n\n$line"))
    }

    @Test fun recordFromAScoredPass() {
        val c = rock(2)
        val t = PassTracker()
        t.start(0.0)
        c.events.filter { it.instrument != Instrument.SD }.forEach { t.add(Hit(it.time + 0.01, it.instrument, source = HitSource.MIDI)) }
        val pass = t.cut(c, 4.0, 1.0).single()
        assertTrue(PracticeLog.worthLogging(pass))
        val r = PassRecord.of(pass, c, HitSource.MIDI, 7)
        assertEquals(BarRange(1, 2), r.bars)
        assertEquals(24, r.notes.size)
        assertEquals(20.0 / 24, r.accuracy, 1e-9)
        assertEquals(10.0, r.meanOffsetMs, 1e-6)
    }

    @Test fun barRanges() {
        assertEquals(BarRange(1, 1), BarRange.ofBeats(0.0, 4.0, 4))
        assertEquals(BarRange(2, 3), BarRange.ofBeats(5.0, 8.5, 4))
        assertEquals(8.0 to 12.0, BarRange(3, 3).let { it.fromBeat(4) to it.toBeat(4) })
    }
}

class DifficultyTest {
    private fun level(c: Chart, speed: Double = 1.0) = DifficultyGrader.grade(c, speed)!!.level

    @Test fun levelsOfTypicalGrooves() {
        assertEquals(Level.BEGINNER, level(rock()))
        val offbeatKick = chart(8) { b -> ROCK + (2.5 to Instrument.KD) + if (b % 4 == 0) listOf(0.0 to Instrument.CY) else emptyList() }
        assertEquals(Level.EASY, level(offbeatKick))
        val funk = chart(8, 100.0) { b ->
            (0 until 16).map { it * 0.25 to Instrument.HH } +
                listOf(0.0, 0.75, 2.5, if (b % 2 == 0) 3.25 else 3.75).map { it to Instrument.KD } +
                listOf(1.0, 1.75, 2.25, 3.0).map { it to Instrument.SD } + if (b == 0) listOf(0.0 to Instrument.CY) else emptyList()
        }
        assertEquals(Level.HARD, level(funk)) // ghost notes, and the kick moves every bar
        val sixteenths = chart(8, 100.0) { b ->
            (0 until 16).map { it * 0.25 to Instrument.HH } + listOf(0.0, 0.75, 2.25, 2.5).map { it to Instrument.KD } +
                listOf(1.0, 3.0).map { it to Instrument.SD } + if (b % 4 == 3) listOf(3.5 to Instrument.TT, 3.75 to Instrument.TT) else emptyList()
        }
        assertEquals(Level.MEDIUM, level(sixteenths))
        val metal = chart(8, 180.0) { b ->
            (0 until 16).map { it * 0.25 to Instrument.KD } + (0 until 8).map { it * 0.5 to Instrument.CY } +
                listOf(1.0 to Instrument.SD, 3.0 to Instrument.SD, (if (b % 2 == 0) 3.5 else 3.75) to Instrument.TT)
        }
        assertTrue(level(metal) >= Level.HARD)
        assertTrue(DifficultyGrader.grade(metal, 0.5)!!.score < DifficultyGrader.grade(metal)!!.score)
    }

    @Test fun findsTheHardBars() {
        val c = chart(12) { b -> if (b in 6..7) (0 until 16).map { it * 0.25 to Instrument.SD } else ROCK }
        assertEquals(BarRange(7, 8), DifficultyGrader.hardestBars(c, 2))
    }

    @Test fun tooShortToGrade() {
        val c = chart(1) { listOf(0.0 to Instrument.KD) }
        assertNull(DifficultyGrader.grade(c))
        assertNull(DifficultyGrader.hardestBars(c))
    }
}

class TutorTest {
    private val c = rock()
    private fun kinds(vararg p: PassRecord) = Tutor.findings(p.toList()).map { it.kind }
    private fun jitter(seed: Int, ms: Double): () -> Double = Random(seed).let { r -> { (r.nextDouble() * 2 - 1) * ms } }

    @Test fun lateKickIsFoundOnceAndNotBlamedOnLatency() {
        val j = jitter(1, 12.0)
        val f = Tutor.findings(listOf(play(c) { j() + if (it.instrument == Instrument.KD) 32.0 else 2.0 }))
        val drum = f.single { it.instrument != null }
        assertEquals(FindingKind.DRUM_LATE to Instrument.KD, drum.kind to drum.instrument)
        assertEquals(30.0, drum.value, 5.0)
        assertTrue(f.none { it.kind == FindingKind.ALL_LATE })
    }

    @Test fun constantDelayIsOverallNotPerDrum() {
        val j = jitter(2, 12.0)
        assertEquals(listOf(FindingKind.ALL_LATE), kinds(play(c) { 45.0 + j() }))
    }

    @Test fun steadyPlayingHasNoFindings() {
        // Chance alone may produce a finding in at most 1% of passes.
        val falseAlarms = (0 until 2000).count { seed ->
            val j = jitter(seed, 25.0)
            kinds(play(c) { j() }).isNotEmpty()
        }
        println("false alarms: $falseAlarms of 2000")
        assertTrue(falseAlarms <= 20, "$falseAlarms of 2000")
    }

    @Test fun missedAndUnsteadyBars() {
        val j = jitter(3, 10.0)
        val f = Tutor.findings(listOf(play(c) {
            when (BarRange.barOf(it.beat, 4)) {
                3, 4 -> if (it.beat % 1.0 == 0.5) null else j()
                7 -> if (it.beat % 1.0 == 0.5) 60.0 else -60.0
                else -> j()
            }
        }))
        assertEquals(BarRange(3, 4), f.single { it.kind == FindingKind.BARS_MISSED }.bars)
        assertEquals(BarRange(7, 7), f.single { it.kind == FindingKind.BARS_UNSTEADY }.bars)
    }

    @Test fun micJudgesDrumsOnlyOnNotesThatStandAlone() {
        // Kick and snare always coincide with the hat, so the mic knows nothing about them.
        val f = Tutor.findings(listOf(play(c, source = HitSource.MIC) { if (it.instrument == Instrument.KD) null else 0.0 }))
        assertTrue(f.none { it.instrument == Instrument.KD })
        val midi = Tutor.findings(listOf(play(c) { if (it.instrument == Instrument.KD) null else 0.0 }))
        assertEquals(Instrument.KD, midi.single { it.kind == FindingKind.DRUM_MISSED }.instrument)
    }

    @Test fun extraHits() = assertEquals(listOf(FindingKind.EXTRA_HITS), kinds(play(c, extras = 20) { 0.0 }))

    @Test fun nextSteps() {
        fun next(vararg p: PassRecord) = Tutor.review(c, p.toList()).next
        val clean = { _: ChartEvent -> 3.0 }
        assertEquals(NextStep(StepKind.START, 1.0), next())
        assertEquals(StepKind.REPEAT, next(play(c, 0.8, offsetMs = clean)).kind)
        assertEquals(NextStep(StepKind.SPEED_UP, 0.85), next(play(c, 0.8, offsetMs = clean), play(c, 0.8, offsetMs = clean)))
        assertEquals(StepKind.DONE, next(play(c, offsetMs = clean), play(c, offsetMs = clean)).kind)
        val part = play(c, bars = BarRange(1, 4), offsetMs = clean)
        assertEquals(NextStep(StepKind.WHOLE_SONG, 1.0), next(part, part))
        // bars 5-6 fall apart, the rest is fine
        val weak = play(c, 0.9) { if (BarRange.barOf(it.beat, 4) in 5..6 && it.beat % 1.0 == 0.5) null else 0.0 }
        assertEquals(StepKind.LOOP_BARS to BarRange(5, 6), next(weak).let { it.kind to it.bars })
        // half of everything missed
        var n = 0
        val poor = play(c, 0.6) { if (n++ % 2 == 0) null else 0.0 }
        assertEquals(StepKind.SLOW_DOWN to 0.5, next(poor).let { it.kind to it.speed })
        assertEquals(StepKind.REPEAT, next(poor.copy(speed = 0.5)).kind) // the slider ends here
    }

    @Test fun micAndMidiAreNotMixed() {
        val r = Tutor.review(c, listOf(play(c) { null }, play(c, source = HitSource.MIC) { 0.0 }))
        assertEquals(1, r.passes)
        assertEquals(1.0, r.accuracy)
    }

    @Test fun wording() {
        assertEquals("第 5–6 小節漏了 33%", TutorText.finding(Finding(FindingKind.BARS_MISSED, 0.333, 24, bars = BarRange(5, 6))))
        assertTrue("延遲" in TutorText.finding(Finding(FindingKind.ALL_LATE, 45.0, 90)))
        assertEquals("放慢到 80%，練第 3 小節，特別注意大鼓",
            TutorText.step(NextStep(StepKind.SLOW_DOWN, 0.8, BarRange(3, 3), Instrument.KD)))
    }
}
