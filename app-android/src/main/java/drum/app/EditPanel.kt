package drum.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import drum.core.Instrument
import drum.core.StepSelection

internal val INSTRUMENT_LABEL = mapOf(
    Instrument.KD to "大鼓", Instrument.SD to "小鼓", Instrument.HH to "Hi-hat",
    Instrument.TT to "Tom", Instrument.CY to "銅鈸", Instrument.OT to "其他",
)

/**
 * Controls under the chart while correcting it. Two tools:
 * - select ([brush] null): tap a step, then add, delete, move or change its hits
 * - brush: every tap on the chart adds or removes the [brush] drum
 *
 * @param revision changes whenever the chart or the selection changes; both are
 *   plain objects from core, so Compose can't see that by itself.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditPanel(
    selection: StepSelection,
    revision: Any,
    brush: Instrument?,
    onBrush: (Instrument?) -> Unit,
    onSelectionChanged: () -> Unit,
    onChartChanged: () -> Unit,
    listenDrums: Boolean?, // null: this song has no drum stem
    onListenDrums: (Boolean) -> Unit,
    canRevert: Boolean,
    onRevert: () -> Unit,
) {
    var confirmRevert by remember { mutableStateOf(false) }
    // Reading core state inside key(revision) makes it re-read after each change.
    key(revision) {
        val present = selection.instruments
        val picked = selection.instrument

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = brush == null, onClick = { onBrush(null) }, label = { Text("選取修改") })
            FilterChip(selected = brush != null, onClick = { if (brush == null) onBrush(picked ?: Instrument.SD) },
                label = { Text("連續點寫") })
            if (listenDrums != null) {
                FilterChip(selected = listenDrums, onClick = { onListenDrums(!listenDrums) }, label = { Text("聽原曲鼓聲") })
            }
            if (canRevert) AssistChip(onClick = { confirmRevert = true }, label = { Text("還原成自動轉錄") })
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Instrument.entries.forEach { inst ->
                val on = if (brush != null) brush == inst else inst in present
                FilterChip(
                    selected = on,
                    enabled = brush != null || selection.beat != null,
                    onClick = {
                        if (brush != null) onBrush(inst)
                        else if (selection.tap(inst)) onChartChanged()
                        else onSelectionChanged()
                    },
                    label = { Text(INSTRUMENT_LABEL.getValue(inst)) },
                    leadingIcon = if (brush == null && inst == picked) {
                        { Icon(Icons.Filled.Check, "選取中", Modifier.size(FilterChipDefaults.IconSize)) }
                    } else null,
                )
            }
        }

        if (brush == null && picked != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(INSTRUMENT_LABEL.getValue(picked), Modifier.padding(end = 8.dp))
                IconButton(enabled = selection.canMove(-1), onClick = { if (selection.move(-1)) onChartChanged() }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "往前移一格")
                }
                IconButton(enabled = selection.canMove(1), onClick = { if (selection.move(1)) onChartChanged() }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "往後移一格")
                }
                Box {
                    var open by remember { mutableStateOf(false) }
                    TextButton(onClick = { open = true }) { Text("改成…") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        Instrument.entries.filter { it !in present }.forEach { to ->
                            DropdownMenuItem(text = { Text(INSTRUMENT_LABEL.getValue(to)) }, onClick = {
                                open = false
                                if (selection.changeTo(to)) onChartChanged()
                            })
                        }
                    }
                }
                IconButton(onClick = { if (selection.delete()) onChartChanged() }) {
                    Icon(Icons.Filled.Delete, "刪除")
                }
            }
        } else {
            Text(
                when {
                    brush != null -> "點鼓譜上的位置來新增或刪除${INSTRUMENT_LABEL.getValue(brush)}"
                    selection.beat == null -> "點鼓譜上的一格，再選要修改的鼓件"
                    else -> "這一格是空的，點鼓件來新增"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (confirmRevert) {
        AlertDialog(
            onDismissRequest = { confirmRevert = false },
            title = { Text("還原成自動轉錄的鼓譜？") },
            text = { Text("你對這首歌做的修正都會拿掉。離開這首歌之前還可以按復原。") },
            confirmButton = { TextButton(onClick = { confirmRevert = false; onRevert() }) { Text("還原") } },
            dismissButton = { TextButton(onClick = { confirmRevert = false }) { Text("取消") } },
        )
    }
}
