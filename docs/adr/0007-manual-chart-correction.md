# ADR-0007: Manual chart correction: select a step, then edit it

Status: accepted (2026-12-30)

## Context
Toms and cymbals transcribe poorly (ADR-0003), so the chart has to be corrected on the phone. The MVP could only add or remove one chosen drum by tapping the chart. It had no way to move a hit or change its drum, it lost all edits on the system back gesture or if the app was killed, and it could not add anything after the last transcribed bar.

## Decision
- Two tools. **Select** (default): tap a grid step, it is highlighted, then add, delete, move by one step, or change the drum with buttons. **Brush**: the old behaviour, one tap adds or removes the chosen drum. Brush is quicker for writing many hits of one drum.
- The edit rules live in core: `ChartEditor.move/canMove/revertTo` and `StepSelection` (selected step and hit). A move that would land on the same drum is refused, because it would silently drop a hit.
- A moved hit gets the time of its new grid step, the same as an added hit. Scoring already uses the grid time.
- Edit mode shows the whole beat grid (`Chart.gridBars`), including empty bars after the last hit.
- Android saves 500 ms after each edit and immediately when leaving the song or the app. The automatic transcription is kept as `chart.original.json` from the first edit on, so the user can go back to it after the undo history (in memory, 200 steps) is gone.
- In edit mode the drum stem can replace the drumless backing, so the user can hear what was really played.

## Options considered
- Drag notes on the chart: a 16th step is about 18 px wide on a 400 px screen, too small to drag precisely, and dragging conflicts with scrolling.
- A separate piano-roll editor: easier targets, but a second view to build on both platforms. Reconsider if the notation proves awkward on a real phone.
- Saving the undo history: more format to maintain; the kept original covers the main need.

## Consequences
- `web/chart.html` gets `setSelection(tick|null)`. iOS can ignore it until its edit UI is updated; the calls it already uses are unchanged.
- Charts are still limited to the 16th grid. Triplets and velocity can't be edited yet.
- Not yet tried on a real phone.
