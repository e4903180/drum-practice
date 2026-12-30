package drum.core

/**
 * What the user has selected while correcting a chart: one grid step, and one of
 * the hits on it. Shared by both platforms, so tapping behaves the same. The
 * picked hit is checked against the chart on every read, so undo can't leave a
 * hit selected that no longer exists.
 */
class StepSelection(private val editor: ChartEditor) {
    var beat: Double? = null
        private set
    private var picked: Instrument? = null

    /** Drums hit on the selected step. */
    val instruments: Set<Instrument>
        get() = beat?.let { b -> Instrument.entries.filter { editor.hasHit(b, it) }.toSet() } ?: emptySet()

    /** The hit that [delete], [move] and [changeTo] act on. */
    val instrument: Instrument? get() = picked?.takeIf { it in instruments }

    fun select(beat: Double) {
        this.beat = editor.snap(beat)
        picked = instruments.firstOrNull()
    }

    fun clear() {
        beat = null
        picked = null
    }

    /** Add [inst] to the selected step if it isn't there, and pick it. Returns true if added. */
    fun tap(inst: Instrument): Boolean {
        val b = beat ?: return false
        val add = !editor.hasHit(b, inst)
        if (add) editor.toggle(b, inst)
        picked = inst
        return add
    }

    fun delete(): Boolean {
        val b = beat ?: return false
        val i = instrument ?: return false
        editor.toggle(b, i)
        picked = instruments.firstOrNull()
        return true
    }

    fun canMove(steps: Int): Boolean {
        val b = beat ?: return false
        return instrument?.let { editor.canMove(b, it, steps) } ?: false
    }

    fun move(steps: Int): Boolean {
        val b = beat ?: return false
        val i = instrument ?: return false
        beat = editor.move(b, i, steps) ?: return false
        return true
    }

    /** Change the picked hit to another drum. False if that drum is already on this step. */
    fun changeTo(to: Instrument): Boolean {
        val b = beat ?: return false
        val from = instrument ?: return false
        if (to in instruments) return false
        editor.reassign(b, from, to)
        picked = to
        return true
    }
}
