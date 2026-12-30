package drum.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** Traditional Chinese wording for the tutor, shared so Android and iOS say the same thing. */
object TutorText {
    fun drum(i: Instrument): String = when (i) {
        Instrument.KD -> "大鼓"
        Instrument.SD -> "小鼓"
        Instrument.HH -> "Hi-hat"
        Instrument.TT -> "Tom"
        Instrument.CY -> "銅鈸"
        Instrument.OT -> "其他"
    }

    fun level(l: Level): String = when (l) {
        Level.BEGINNER -> "入門"
        Level.EASY -> "初級"
        Level.MEDIUM -> "中級"
        Level.HARD -> "進階"
        Level.EXPERT -> "高手"
    }.let { "Lv ${l.number} $it" }

    /** Why the chart has this level, hardest part first. */
    fun reasons(d: Difficulty): List<String> = listOf(
        30 * d.hands to "手部每秒約 ${d.handRate.roundToInt()} 下",
        25 * d.kick to "大鼓每秒約 ${d.kickRate.roundToInt()} 下",
        25 * d.syncopation to "切分音多",
        10 * d.variation to "節奏型常變化",
        10 * d.kit to "用到的鼓件多",
    ).filter { it.first >= 5 }.sortedByDescending { it.first }.take(3).map { it.second }

    fun bars(b: BarRange): String = if (b.count == 1) "第 ${b.first} 小節" else "第 ${b.first}–${b.last} 小節"

    fun finding(f: Finding, latencyMs: Double = 0.0): String {
        val ms = "${abs(f.value).roundToInt()} ms"
        val pct = "${(f.value * 100).roundToInt()}%"
        val drum = f.instrument?.let(::drum).orEmpty()
        val bars = f.bars?.let(::bars).orEmpty()
        return when (f.kind) {
            FindingKind.ALL_LATE ->
                if (latencyMs == 0.0) "整體偏慢 $ms。還沒設定輸入延遲，也可能是延遲造成的" else "整體偏慢 $ms"
            FindingKind.ALL_EARLY -> "整體偏快 $ms"
            FindingKind.DRUM_LATE -> "${drum}比其他鼓件慢 $ms"
            FindingKind.DRUM_EARLY -> "${drum}比其他鼓件快 $ms"
            FindingKind.DRUM_MISSED -> "${drum}漏了 $pct"
            FindingKind.BARS_MISSED -> "${bars}漏了 $pct"
            FindingKind.BARS_UNSTEADY -> "${bars}時間點不穩，±$ms"
            FindingKind.UNSTEADY -> "整體時間點不穩，±$ms"
            FindingKind.EXTRA_HITS -> "多打的音偏多，約是譜上音符的 $pct"
        }
    }

    fun step(s: NextStep): String {
        val speed = "${(s.speed * 100).roundToInt()}%"
        val where = s.bars?.let(::bars) ?: "整首"
        val base = when (s.kind) {
            StepKind.START -> "先用 $speed 速度打一遍，再看哪裡要加強"
            StepKind.SLOW_DOWN -> "放慢到 $speed，練$where"
            StepKind.LOOP_BARS -> "維持 $speed，循環練$where"
            StepKind.REPEAT -> "維持 $speed，再打一遍$where"
            StepKind.SPEED_UP -> "連續兩遍都很穩，加到 $speed，練$where"
            StepKind.WHOLE_SONG -> "這段原速已經穩了，用 $speed 打整首"
            StepKind.DONE -> "整首原速都穩了，可以換下一首"
        }
        return s.focus?.takeIf { s.kind != StepKind.DONE }?.let { "$base，特別注意${drum(it)}" } ?: base
    }
}
