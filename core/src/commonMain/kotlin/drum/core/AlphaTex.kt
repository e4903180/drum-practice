package drum.core

import kotlin.math.round

/**
 * Renders a chart as alphaTex for alphaTab's percussion staff (shown in a
 * WebView). Syntax verified against @coderline/alphatab 1.6.3:
 * `\instrument percussion` plus `\articulation <name> <GM note>`, and chords as
 * `(KD HH).16`.
 *
 * Each beat is written with the simplest durations that keep every hit:
 * a quarter if only the downbeat is hit, eighths if only 8th positions are hit,
 * otherwise sixteenths. Needs subdivision 4 (16th grid) or 2 (8th grid).
 */
object AlphaTex {
    /**
     * @param editGrid write every grid step (all 16ths), so each step is a
     *   tappable beat in alphaTab while editing, and every bar of the beat
     *   grid, also the empty ones after the last hit.
     */
    fun render(chart: Chart, editGrid: Boolean = false): String {
        require(chart.subdivision == 4 || chart.subdivision == 2) {
            "alphaTex rendering supports subdivision 2 or 4, got ${chart.subdivision}"
        }
        val sub = chart.subdivision
        val bpb = chart.beatsPerBar
        // step index -> instruments hit there
        val steps = HashMap<Int, MutableSet<Instrument>>()
        for (e in chart.events) {
            val step = round(e.beat * sub).toInt()
            if (step >= 0) steps.getOrPut(step) { mutableSetOf() }.add(e.instrument)
        }
        val sb = StringBuilder()
        sb.append("\\title \"").append(escape(chart.title)).append("\"\n")
        sb.append("\\tempo ").append(round(chart.tempoBpm).toInt().coerceAtLeast(1)).append("\n.\n")
        sb.append("\\track \"Drums\"\n\\instrument percussion\n")
        for (i in Instrument.entries) sb.append("\\articulation ${i.name} ${i.gmNote}\n")
        sb.append("\\ts ${chart.timeSignature[0]} ${chart.timeSignature[1]}\n\\clef neutral\n")

        val bars = (0 until if (editGrid) chart.gridBars else chart.barCount).map { bar ->
            (0 until bpb).joinToString(" ") { beatInBar ->
                renderBeat((bar * bpb + beatInBar) * sub, sub, steps, editGrid)
            }
        }
        sb.append(bars.joinToString(" |\n"))
        sb.append("\n")
        return sb.toString()
    }

    private fun renderBeat(firstStep: Int, sub: Int, steps: Map<Int, Set<Instrument>>, editGrid: Boolean): String {
        val hits = (0 until sub).map { steps[firstStep + it] }
        val used = hits.indices.filter { hits[it] != null }
        val dur = if (sub == 4) 16 else 8
        if (editGrid) return hits.joinToString(" ") { h -> h?.let { "${chord(it)}.$dur" } ?: "r.$dur" }
        return when {
            used.isEmpty() -> "r.4"
            used == listOf(0) -> "${chord(hits[0]!!)}.4"
            sub == 2 || used.all { it % 2 == 0 } -> {
                val stride = sub / 2
                (0 until 2).joinToString(" ") { k -> hits[k * stride]?.let { "${chord(it)}.8" } ?: "r.8" }
            }
            else -> hits.joinToString(" ") { h -> h?.let { "${chord(it)}.16" } ?: "r.16" }
        }
    }

    private fun chord(set: Set<Instrument>): String =
        set.sortedBy { it.ordinal }.let { s -> if (s.size == 1) s[0].name else s.joinToString(" ", "(", ")") { it.name } }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
}
