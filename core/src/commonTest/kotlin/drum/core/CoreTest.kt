package drum.core

import kotlin.math.abs
import kotlin.test.*

private fun approx(expected: Double, actual: Double, eps: Double = 1e-9) =
    assertTrue(abs(expected - actual) < eps, "expected $expected, got $actual")

// 120 bpm, beat 0 at 0 s
private fun chart(vararg ev: Pair<Double, Instrument>) = Chart(
    title = "t", tempoBpm = 120.0, beats = (0..16).map { it * 0.5 },
    events = ev.map { (b, i) -> ChartEvent(b * 0.5, b, i) },
)

class TempoMapTest {
    private val tm = TempoMap(listOf(1.0, 1.5, 2.0, 3.0))

    @Test fun interpolatesBetweenBeats() {
        approx(0.5, tm.beatAt(1.25))
        approx(2.5, tm.beatAt(2.5)) // slower last beat
    }

    @Test fun extrapolatesAtEdges() {
        approx(-0.5, tm.beatAt(0.75))
        approx(4.0, tm.beatAt(4.0))
    }

    @Test fun timeAtIsInverseOfBeatAt() {
        for (t in listOf(0.2, 1.0, 1.3, 2.7, 5.0)) approx(t, tm.timeAt(tm.beatAt(t)))
    }

    @Test fun rejectsBadBeats() {
        assertFailsWith<IllegalArgumentException> { TempoMap(listOf(1.0)) }
        assertFailsWith<IllegalArgumentException> { TempoMap(listOf(1.0, 0.5)) }
    }
}

class ChartJsonTest {
    @Test fun parsesPipelineOutputAndIgnoresExtraKeys() {
        val json = """{"version":1,"title":"Rock","timeSignature":[4,4],"tempoBpm":110.0,
            "beats":[0.0,0.5,1.0],"subdivision":4,
            "events":[{"time":0.01,"beat":0.0,"instrument":"KD","velocity":90}],
            "config":{"separator":"demucs"}}"""
        val c = Chart.fromJson(json)
        assertEquals(Instrument.KD, c.events[0].instrument)
        assertEquals(c, Chart.fromJson(c.toJson()))
    }

    @Test fun rejectsUnknownVersion() {
        assertFails { Chart.fromJson("""{"version":2,"tempoBpm":1,"beats":[0,1],"events":[]}""") }
    }

    @Test fun barCount() {
        assertEquals(1, chart().barCount)
        assertEquals(2, chart(4.0 to Instrument.KD).barCount)
    }
}

class PracticeTest {
    @Test fun loopSnapsToBarsAndSeeksBack() {
        val s = PracticeSession(chart())
        val loop = s.setLoop(5.5, 4.2)
        assertEquals(LoopRegion(4.0, 8.0), loop)
        assertEquals(2.0 to 4.0, s.loopTimes())
        assertNull(s.seekIfNeeded(3.0))
        approx(2.0, s.seekIfNeeded(4.0)!!)
        approx(2.0, s.seekIfNeeded(0.5)!!)
        s.clearLoop()
        assertNull(s.seekIfNeeded(10.0))
    }

    @Test fun loopOverTheSongEndContinues() {
        val s = PracticeSession(chart()) // the last bar ends at 8 s, the audio already at 7.6 s
        assertNull(s.seekAtSongEnd(7.6)) // no loop: stop
        s.setLoop(12.0, 13.0)
        assertNull(s.seekIfNeeded(7.6))
        approx(6.0, s.seekAtSongEnd(7.6)!!)
        assertNull(s.seekAtSongEnd(5.0)) // the audio ends before the loop: don't seek forever
    }

    @Test fun neverSeeksBeforeTheAudio() {
        // the pipeline extends the grid to before 0 s
        val s = PracticeSession(Chart(tempoBpm = 120.0, beats = listOf(-0.3, 0.2, 0.7, 1.2, 1.7), events = emptyList()))
        s.setLoop(0.0, 1.0)
        assertEquals(0.0, s.startTime())
        assertEquals(0.0, s.seekIfNeeded(1.7))
        assertNull(s.seekIfNeeded(0.0))
    }

    @Test fun unsnappedLoop() {
        val s = PracticeSession(chart())
        assertEquals(LoopRegion(1.5, 2.5), s.setLoop(1.5, 2.5, snapToBars = false))
    }

    @Test fun speedLimits() {
        val s = PracticeSession(chart())
        s.setSpeed(0.5)
        assertEquals(0.5, s.speed)
        assertFailsWith<IllegalArgumentException> { s.setSpeed(3.0) }
    }

    @Test fun ticksAndCountIn() {
        val s = PracticeSession(chart())
        assertEquals(1920, s.alphaTabTickAt(1.0))
        assertEquals(listOf(0.0, 0.5, 1.0, 1.5), s.countInClicks(2.0))
    }
}

class ChartEditorTest {
    @Test fun toggleUndoRedo() {
        val ed = ChartEditor(chart(0.0 to Instrument.KD))
        assertTrue(ed.toggle(1.02, Instrument.SD)) // snaps to 1.0
        assertTrue(ed.hasHit(1.0, Instrument.SD))
        approx(0.5, ed.chart.events.first { it.instrument == Instrument.SD }.time)
        assertFalse(ed.toggle(1.0, Instrument.SD))
        assertFalse(ed.hasHit(1.0, Instrument.SD))
        ed.undo()
        assertTrue(ed.hasHit(1.0, Instrument.SD))
        ed.redo()
        assertFalse(ed.hasHit(1.0, Instrument.SD))
    }

    @Test fun reassignTomToSnare() {
        val ed = ChartEditor(chart(2.0 to Instrument.SD))
        ed.reassign(2.0, Instrument.SD, Instrument.TT)
        assertEquals(listOf(Instrument.TT), ed.chart.events.map { it.instrument })
        assertFailsWith<IllegalArgumentException> { ed.reassign(3.0, Instrument.SD, Instrument.TT) }
    }

    @Test fun clearRange() {
        val ed = ChartEditor(chart(0.0 to Instrument.KD, 1.0 to Instrument.HH, 2.0 to Instrument.HH))
        ed.clearRange(0.0, 1.5, Instrument.HH)
        assertEquals(listOf(0.0 to Instrument.KD, 2.0 to Instrument.HH), ed.chart.events.map { it.beat to it.instrument })
    }
}

class ChartEditorMoveTest {
    @Test fun movesOneHitAndItsTime() {
        val ed = ChartEditor(chart(1.0 to Instrument.TT, 1.0 to Instrument.HH))
        assertEquals(1.25, ed.move(1.0, Instrument.TT, 1))
        assertEquals(listOf(1.0 to Instrument.HH, 1.25 to Instrument.TT), ed.chart.events.map { it.beat to it.instrument })
        approx(0.625, ed.chart.events[1].time)
        ed.undo()
        assertTrue(ed.hasHit(1.0, Instrument.TT))
    }

    @Test fun refusesMovesThatLeaveTheChartOrEatAnotherHit() {
        val ed = ChartEditor(chart(0.0 to Instrument.KD, 0.25 to Instrument.KD, 19.75 to Instrument.CY))
        assertNull(ed.move(0.0, Instrument.KD, -1))
        assertNull(ed.move(0.0, Instrument.KD, 1))
        assertNull(ed.move(19.75, Instrument.CY, 1))
        assertNull(ed.move(3.0, Instrument.KD, 1)) // no hit there
        assertFalse(ed.canUndo)
    }

    @Test fun editsThatChangeNothingAddNoUndoStep() {
        val ed = ChartEditor(chart(0.0 to Instrument.KD))
        ed.clearRange(4.0, 8.0)
        ed.reassign(0.0, Instrument.KD, Instrument.KD)
        assertFalse(ed.canUndo)
    }

    @Test fun revertCanBeUndone() {
        // the pipeline orders by time, so drums on one step can be in any order
        val original = chart(0.0 to Instrument.HH, 0.0 to Instrument.KD)
        val ed = ChartEditor(original)
        ed.toggle(1.0, Instrument.CY)
        assertTrue(ed.differsFrom(original))
        ed.revertTo(original)
        assertFalse(ed.differsFrom(original))
        ed.undo()
        assertTrue(ed.hasHit(1.0, Instrument.CY))
    }
}

class StepSelectionTest {
    private val ed = ChartEditor(chart(1.0 to Instrument.SD, 1.0 to Instrument.HH, 2.0 to Instrument.KD))
    private val sel = StepSelection(ed)

    @Test fun selectingAStepPicksAHit() {
        sel.select(2.1)
        assertEquals(2.0 to Instrument.KD, sel.beat to sel.instrument)
        sel.select(3.0)
        assertNull(sel.instrument)
        sel.select(1.0)
        assertEquals(setOf(Instrument.SD, Instrument.HH), sel.instruments)
        assertEquals(Instrument.SD, sel.instrument)
    }

    @Test fun tapAddsThenPicks() {
        sel.select(1.0)
        assertTrue(sel.tap(Instrument.CY)) // not there yet: added
        assertEquals(Instrument.CY, sel.instrument)
        assertFalse(sel.tap(Instrument.HH)) // already there: only picked
        assertEquals(Instrument.HH, sel.instrument)
        assertEquals(3, sel.instruments.size)
    }

    @Test fun deleteMoveAndChangeFollowTheHit() {
        sel.select(1.0)
        assertTrue(sel.move(1))
        assertEquals(1.25 to Instrument.SD, sel.beat to sel.instrument)
        assertTrue(sel.changeTo(Instrument.TT))
        assertTrue(ed.hasHit(1.25, Instrument.TT))
        assertFalse(ed.hasHit(1.25, Instrument.SD))
        assertTrue(sel.delete())
        assertNull(sel.instrument)
        assertFalse(sel.delete())
    }

    @Test fun changeRefusesADrumAlreadyThere() {
        sel.select(1.0)
        assertFalse(sel.changeTo(Instrument.HH))
        assertEquals(2, sel.instruments.size)
    }

    @Test fun undoDropsAPickedHitThatIsGone() {
        sel.select(3.0)
        sel.tap(Instrument.TT)
        ed.undo()
        assertNull(sel.instrument)
        assertEquals(3.0, sel.beat)
    }
}

class AlphaTexTest {
    @Test fun rendersSimplestDurations() {
        val c = chart(
            0.0 to Instrument.KD, 0.0 to Instrument.HH, 0.5 to Instrument.HH, // eighths
            1.0 to Instrument.SD, // quarter
            2.0 to Instrument.HH, 2.25 to Instrument.HH, 2.75 to Instrument.KD, // sixteenths
        )
        val tex = AlphaTex.render(c)
        assertTrue("\\instrument percussion" in tex)
        assertTrue("\\articulation KD 36" in tex)
        assertTrue("\\clef neutral" in tex)
        val bar = tex.lines().last { it.isNotBlank() }
        assertEquals("(KD HH).8 HH.8 SD.4 HH.16 HH.16 r.16 KD.16 r.4", bar)
    }

    @Test fun emptyBarsAndBarLines() {
        val tex = AlphaTex.render(chart(4.0 to Instrument.CY))
        assertTrue(tex.trimEnd().endsWith("r.4 r.4 r.4 r.4 |\nCY.4 r.4 r.4 r.4"))
    }

    @Test fun editGridWritesEveryStep() {
        val bar = AlphaTex.render(chart(1.0 to Instrument.SD), editGrid = true).lines().first { "SD.16" in it }
            .removeSuffix(" |")
        assertEquals(16, bar.split(" ").size)
        assertEquals("SD.16", bar.split(" ")[4])
    }

    @Test fun editGridShowsBarsAfterTheLastHit() {
        val c = chart(1.0 to Instrument.SD) // 17 beats = 5 bars, hits only in the first
        assertEquals(0, AlphaTex.render(c).count { it == '|' })
        assertEquals(4, AlphaTex.render(c, editGrid = true).count { it == '|' })
    }
}
