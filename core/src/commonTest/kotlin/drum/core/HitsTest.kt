package drum.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.*

private fun chart120(vararg ev: Pair<Double, Instrument>) = Chart(
    tempoBpm = 120.0, beats = (0..32).map { it * 0.5 },
    events = ev.map { (b, i) -> ChartEvent(b * 0.5, b, i) },
)

class HitMatcherTest {
    private val m = HitMatcher()

    @Test fun midiMustMatchInstrument() {
        val c = chart120(0.0 to Instrument.KD, 1.0 to Instrument.SD)
        val hits = listOf(
            Hit(0.01, Instrument.KD, source = HitSource.MIDI),
            Hit(0.50, Instrument.HH, source = HitSource.MIDI), // wrong drum
        )
        val r = m.evaluate(c, hits)
        assertEquals(listOf(Judgement.PERFECT, Judgement.MISS), r.notes.map { it.judgement })
        assertEquals(1, r.extraHits.size)
        assertEquals(0.5, r.accuracy)
        assertEquals(10.0, r.notes[0].offsetMs!!, 1e-6)
    }

    @Test fun micOnsetCoversChord() {
        val c = chart120(0.0 to Instrument.KD, 0.0 to Instrument.HH, 1.0 to Instrument.SD)
        val hits = listOf(Hit(-0.03, null, source = HitSource.MIC), Hit(0.56, null, source = HitSource.MIC))
        val r = m.evaluate(c, hits)
        assertEquals(listOf(Judgement.GOOD, Judgement.GOOD, Judgement.OK), r.notes.map { it.judgement })
        assertTrue(r.extraHits.isEmpty())
        assertEquals(listOf(-30.0, -30.0, 60.0), r.notes.map { kotlin.math.round(it.offsetMs!!) })
    }

    @Test fun windowsScaleWithSpeed() {
        val c = chart120(0.0 to Instrument.SD)
        // at half speed, 0.04 s of song time is 80 ms of real time -> OK, not GOOD
        val r = m.evaluate(c, listOf(Hit(0.04, Instrument.SD, source = HitSource.MIDI)), speed = 0.5)
        assertEquals(Judgement.OK, r.notes[0].judgement)
        assertEquals(80.0, r.notes[0].offsetMs!!, 1e-6)
    }

    @Test fun rangeAndStats() {
        val c = chart120(0.0 to Instrument.SD, 1.0 to Instrument.SD, 2.0 to Instrument.SD, 8.0 to Instrument.SD)
        val hits = listOf(0.02, 0.52, 1.02).map { Hit(it, Instrument.SD, source = HitSource.MIDI) }
        val r = m.evaluate(c, hits, fromBeat = 0.0, toBeat = 4.0)
        assertEquals(3, r.notes.size)
        assertEquals(20.0, r.meanOffsetMs, 1e-6)
        assertEquals(0.0, r.offsetStdMs, 1e-6)
        assertEquals(mapOf(Instrument.SD to 1.0), r.byInstrument())
    }

    @Test fun midiMap() {
        assertEquals(Instrument.HH, MidiDrumMap.instrumentFor(26))
        assertEquals(Instrument.TT, MidiDrumMap.instrumentFor(58))
        assertNull(MidiDrumMap.hit(38, 0, 1.0))
    }

    @Test fun latencyMedian() {
        val clicks = (0 until 8).map { it * 0.5 }
        val taps = clicks.map { it + 0.08 } + listOf(10.0)
        assertEquals(80.0, LatencyCalibrator.estimateMs(clicks, taps)!!, 1e-6)
        assertNull(LatencyCalibrator.estimateMs(clicks.take(2), taps))
    }
}

class OnsetDetectorTest {
    @Test fun fftOfSine() {
        val n = 64
        val re = DoubleArray(n) { sin(2 * PI * 4 * it / n) }
        val im = DoubleArray(n)
        OnsetDetector.fft(re, im)
        val mags = (0 until n / 2).map { kotlin.math.hypot(re[it], im[it]) }
        assertEquals(4, mags.indices.maxBy { mags[it] })
    }

    @Test fun findsSyntheticHitsInNoiseFloor() {
        val sr = 44100
        val rnd = Random(1)
        val y = FloatArray(sr * 3) { (rnd.nextDouble(-1.0, 1.0) * 0.002).toFloat() }
        val times = listOf(0.5, 0.75, 1.0, 1.5, 1.625, 2.25)
        for (t in times) {
            val s = (t * sr).toInt()
            for (k in 0 until 4000) {
                val env = kotlin.math.exp(-k / 600.0)
                y[s + k] += (rnd.nextDouble(-1.0, 1.0) * 0.6 * env).toFloat()
            }
        }
        val det = OnsetDetector(sr)
        val found = ArrayList<Double>()
        // feed in odd-sized blocks like a real audio callback
        var i = 0
        while (i < y.size) {
            val n = minOf(441, y.size - i)
            found += det.process(y.copyOfRange(i, i + n))
            i += n
        }
        assertEquals(times.size, found.size, "found $found")
        for ((a, b) in times.zip(found)) assertTrue(abs(a - b) < 0.02, "expected $a got $b")
    }
}
