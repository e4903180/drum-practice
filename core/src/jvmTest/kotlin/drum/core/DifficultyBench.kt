package drum.core

import java.io.File
import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test

/**
 * Difficulty levels of the 23 MDB Drums tracks, from the human annotations
 * (hits and beats), so transcription errors play no part. Needs only the
 * annotations folder. Runs only when DRUM_DATA is set:
 *   DRUM_DATA=~/data/MDBDrums ./gradlew :core:jvmTest --tests drum.core.DifficultyBench
 * With DRUM_CHARTS=<folder of <track>.json charts from the pipeline> it also
 * shows how much transcription errors move the level.
 * Writes bench/runs/difficulty/results.jsonl and report.md.
 *
 * There are no difficulty labels for this set. [EXPECTED] is a guess from the
 * style alone, written down before the first run. It catches nonsense, it is
 * not ground truth.
 */
class DifficultyBench {
    @Test fun run() {
        val data = System.getenv("DRUM_DATA") ?: return
        val dir = File(data, "MDB Drums/annotations")
        val runDir = File(System.getProperty("user.dir"), "../bench/runs/difficulty").apply { mkdirs() }
        val rows = EXPECTED.map { (track, expected) ->
            val chart = chart(File(dir, "class/MusicDelta_${track}_class.txt"), File(dir, "beats/MusicDelta_${track}_MIX.beats"))
            Row(track, expected, chart, DifficultyGrader.grade(chart)!!)
        }.sortedBy { it.d.score }
        File(runDir, "results.jsonl").writeText(rows.joinToString("") { r ->
            """{"track":"${r.track}","level":${r.d.level.number},"score":${r.d.score},"expected":${r.expected},"d":"${r.d}"}""" + "\n"
        })
        val near = rows.count { abs(it.d.level.number - it.expected) <= 1 }
        val exact = rows.count { it.d.level.number == it.expected }
        val pipeline = System.getenv("DRUM_CHARTS")?.let { d ->
            rows.associate { r -> r.track to DifficultyGrader.grade(Chart.fromJson(File(d, "MusicDelta_${r.track}.json").readText()))?.level?.number }
        }
        val report = buildString {
            appendLine("Config: {\"input\":\"annotations\",\"subdivision\":4,\"grader\":\"DifficultyGrader\",\"speed\":1.0} (grader and grid match the app defaults; hits and beats are human annotations, not the pipeline's)")
            appendLine("\nTracks: ${rows.size}. Same level as guessed from the style: $exact, within one level: $near. Rank correlation: ${f2(spearman(rows))}\n")
            pipeline?.let { p ->
                val diff = rows.mapNotNull { r -> p[r.track]?.let { it - r.d.level.number } }
                appendLine("Level from the pipeline's chart: same for ${diff.count { it == 0 }}, off by one for ${diff.count { abs(it) == 1 }}, off by more for ${diff.count { abs(it) > 1 }}. Mean shift ${f2(diff.average())}\n")
            }
            appendLine("| Track | bpm | hits | score | level | guess | hands/s | kick/s | hands | kick | sync | change | kit | at 70% | hardest | pipeline |")
            appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
            for (r in rows) with(r.d) {
                appendLine("| ${r.track} | ${r.chart.tempoBpm.toInt()} | ${r.chart.events.size} | ${f1(score)} | ${level.number} | ${r.expected} | " +
                    "${f1(handRate)} | ${f1(kickRate)} | ${f2(hands)} | ${f2(kick)} | ${f2(syncopation)} | ${f2(variation)} | ${f2(kit)} | " +
                    "${DifficultyGrader.grade(r.chart, 0.7)!!.level.number} | ${DifficultyGrader.hardestBars(r.chart)?.let { "${it.first}-${it.last}" }} | ${pipeline?.get(r.track) ?: "-"} |")
            }
        }
        File(runDir, "report.md").writeText(report)
        println(report)
    }

    private class Row(val track: String, val expected: Int, val chart: Chart, val d: Difficulty)

    private fun columns(f: File) = f.readLines().map { it.trim().split(Regex("\\s+")) }.filter { it.size >= 2 }

    private fun chart(hits: File, beatFile: File): Chart {
        val b = columns(beatFile).map { it[0].toDouble() to it[1].toInt() }
        // Start the grid on a bar line at or before the first hit, like the pipeline does.
        val period = b[1].first - b[0].first
        val lead = (b[0].second - 1) + 4
        val beats = (lead downTo 1).map { b[0].first - it * period } + b.map { it.first }
        val tm = TempoMap(beats)
        val events = columns(hits).map { (t, i) -> ChartEvent(t.toDouble(), round(tm.beatAt(t.toDouble()) * 4) / 4, Instrument.valueOf(i)) }
            .filter { it.beat >= 0 }.distinctBy { it.beat to it.instrument }
        val gaps = beats.zipWithNext { x, y -> y - x }.sorted()
        return Chart(tempoBpm = 60 / gaps[gaps.size / 2], beats = beats, events = events)
    }

    private fun spearman(rows: List<Row>): Double {
        fun ranks(v: List<Double>) = v.map { x -> v.count { it < x } + (v.count { it == x } + 1) / 2.0 }
        val a = ranks(rows.map { it.d.score }); val b = ranks(rows.map { it.expected.toDouble() })
        val ma = a.average(); val mb = b.average()
        return a.indices.sumOf { (a[it] - ma) * (b[it] - mb) } /
            kotlin.math.sqrt(a.sumOf { (it - ma) * (it - ma) } * b.sumOf { (it - mb) * (it - mb) })
    }

    private fun f1(x: Double) = "%.1f".format(x)
    private fun f2(x: Double) = "%.2f".format(x)

    private companion object {
        val EXPECTED = listOf(
            "Beatles" to 1, "Rock" to 2, "Country1" to 1, "Britpop" to 2, "Shadows" to 2, "Reggae" to 2, "80sRock" to 1,
            "Grunge" to 2, "Disco" to 2, "Rockabilly" to 2, "Punk" to 3, "Gospel" to 3, "Zeppelin" to 3, "Hendrix" to 3,
            "FunkJazz" to 4, "FusionJazz" to 4, "LatinJazz" to 4, "BebopJazz" to 4, "FreeJazz" to 5, "SpeedMetal" to 5,
            "SwingJazz" to 3, "CoolJazz" to 3, "ModalJazz" to 3,
        )
    }
}
