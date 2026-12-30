package drum.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Drum classes, same as the pipeline (MDB Drums classes). */
@Serializable
enum class Instrument(val gmNote: Int) {
    KD(36), SD(38), HH(42), TT(45), CY(49), OT(56);
}

/**
 * One hit. [beat] is the quantised grid position (in beats from beat 0) used for
 * notation and loops. [time] is the real onset in seconds, kept for feedback.
 */
@Serializable
data class ChartEvent(
    val time: Double,
    val beat: Double,
    val instrument: Instrument,
    val velocity: Int = 100,
)

/** Chart JSON v1, see docs/adr/0004-chart-format.md. */
@Serializable
data class Chart(
    val version: Int = SCHEMA_VERSION,
    val title: String = "",
    @SerialName("timeSignature") val timeSignature: List<Int> = listOf(4, 4),
    val tempoBpm: Double,
    val beats: List<Double>,
    val subdivision: Int = 4,
    val events: List<ChartEvent>,
) {
    init {
        require(version == SCHEMA_VERSION) { "unsupported chart version $version" }
        require(timeSignature.size == 2 && timeSignature[0] > 0) { "bad time signature" }
        require(beats.size >= 2) { "need at least two beats" }
        require(subdivision > 0) { "bad subdivision" }
    }

    val beatsPerBar: Int get() = timeSignature[0]
    val tempoMap: TempoMap by lazy { TempoMap(beats) }

    /** Number of bars needed to hold every event (at least 1). */
    val barCount: Int
        get() {
            val last = events.maxOfOrNull { it.beat } ?: 0.0
            return maxOf(1, (last / beatsPerBar).toInt() + 1)
        }

    /**
     * Bars to show while editing: the whole beat grid, so hits can also be added
     * after the last transcribed one.
     */
    val gridBars: Int get() = maxOf(barCount, (beats.size + beatsPerBar - 1) / beatsPerBar)

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 1

        private val json = Json {
            ignoreUnknownKeys = true // pipeline adds e.g. "config"
            encodeDefaults = true
        }

        fun fromJson(text: String): Chart = json.decodeFromString(serializer(), text)
    }
}
