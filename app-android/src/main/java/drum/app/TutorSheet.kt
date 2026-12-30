package drum.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import drum.core.Chart
import drum.core.DifficultyGrader
import drum.core.HitSource
import drum.core.NextStep
import drum.core.PassRecord
import drum.core.PracticeLog
import drum.core.StepKind
import drum.core.Tutor
import drum.core.TutorReport
import drum.core.TutorText
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/** Practice history of one song: songs/<id>/practice.jsonl, append only. Deleted with the song. */
class PracticeHistory(song: Song) {
    private val file = File(song.dir, "practice.jsonl")

    fun load(): List<PassRecord> = if (file.exists()) PracticeLog.parse(file.readText()) else emptyList()

    fun append(record: PassRecord) {
        // Start with a newline if a crash cut the last line, so this record stays readable.
        val broken = file.length() > 0 && file.inputStream().use { it.skip(file.length() - 1); it.read() } != '\n'.code
        file.appendText((if (broken) "\n" else "") + PracticeLog.encodeLine(record) + "\n")
    }
}

/** Level, weak spots, next step and recent passes. [onApply] sets speed and loop. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TutorSheet(chart: Chart, history: List<PassRecord>, onApply: (NextStep) -> Unit, onDismiss: () -> Unit) {
    val report = remember(chart, history) { Tutor.review(chart, history) }
    val difficulty = remember(chart) { DifficultyGrader.grade(chart) }
    val hardest = remember(chart) { DifficultyGrader.hardestBars(chart) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("難度") {
                if (difficulty == null) Text("音符太少，無法分級") else {
                    Text(TutorText.level(difficulty.level), style = MaterialTheme.typography.titleMedium)
                    val why = TutorText.reasons(difficulty)
                    if (why.isNotEmpty()) Text(why.joinToString("、"))
                    hardest?.let { Text("最難的是${TutorText.bars(it)}") }
                    Text("依鼓譜計算。自動轉譜有錯時可能差一級，修正鼓譜後會更新", style = MaterialTheme.typography.bodySmall)
                }
            }
            Section("下一步") {
                Text(TutorText.step(report.next))
                if (report.next.kind != StepKind.DONE) Button(onClick = { onApply(report.next) }) { Text("套用速度和循環") }
            }
            if (report.passes > 0) {
                Section("最近 ${report.passes} 遍") {
                    if (report.source == HitSource.MIC) {
                        Text("麥克風分不出鼓件，個別鼓件只看單獨出現的音", style = MaterialTheme.typography.bodySmall)
                    }
                    if (report.findings.isEmpty()) Text("沒有明顯的弱點")
                    report.findings.forEach { Text("• " + TutorText.finding(it, report.latencyMs)) }
                }
                AiFeedback(report)
                Section("練習紀錄") { history.takeLast(10).asReversed().forEach { PassLine(it) } }
            } else {
                Text("按「評分」並打一遍之後，這裡會列出弱點和練習紀錄")
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun PassLine(p: PassRecord) {
    val time = remember(p.atEpochMs) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(p.atEpochMs)) }
    Text(
        "$time　${TutorText.bars(p.bars)}　${(p.speed * 100).roundToInt()}%　命中 ${(p.accuracy * 100).roundToInt()}%　±${p.offsetStdMs.roundToInt()} ms",
        style = MaterialTheme.typography.bodySmall,
    )
}

/** Optional text written by Claude on the user's own server. Asked for only on tap. */
@Composable
private fun AiFeedback(report: TutorReport) {
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val scope = rememberCoroutineScope()
    var text by remember(report) { mutableStateOf<String?>(null) }
    var busy by remember(report) { mutableStateOf(false) }
    Section("AI 講評（選用）") {
        text?.let { Text(it) }
        OutlinedButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                text = try {
                    PipelineClient(prefs.getString("server", "").orEmpty(), prefs.getString("token", "")).feedback(report)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.message ?: "連不到伺服器"
                } finally {
                    busy = false
                }
            }
        }) { Text(if (busy) "產生中…" else "請 AI 講評") }
        Text("只會送出上面的統計數字，不含歌名和錄音", style = MaterialTheme.typography.bodySmall)
    }
}
