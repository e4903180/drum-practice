package drum.core

import java.io.File
import kotlin.test.*

/** The server's tests read the same file, so app and server can't drift apart. */
class TutorContractTest {
    @Test fun reportMatchesTheFixtureUsedByTheServer() {
        val report = TutorReport(
            level = 3, levelAtSpeed = 2, source = HitSource.MIDI, passes = 2, notes = 192, accuracy = 0.9,
            meanOffsetMs = 12.5, offsetStdMs = 24.0, speed = 0.8, latencyMs = 0.0,
            findings = listOf(
                Finding(FindingKind.BARS_MISSED, 0.33, 24, bars = BarRange(5, 6)),
                Finding(FindingKind.DRUM_LATE, 22.0, 30, instrument = Instrument.KD),
            ),
            next = NextStep(StepKind.LOOP_BARS, 0.8, BarRange(5, 6), Instrument.KD),
        )
        val fixture = File("../pipeline/tests/data/tutor_report.json").readText().trim()
        assertEquals(fixture, report.toJson())
    }
}
