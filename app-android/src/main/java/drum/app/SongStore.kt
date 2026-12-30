package drum.app

import android.content.Context
import drum.core.Chart
import java.io.File
import java.io.IOException

/** A processed song on the phone: filesDir/songs/<id>/{chart.json, chart.original.json (once edited), backing.wav, drums.wav, title.txt}. */
data class Song(val id: String, val title: String, val dir: File) {
    val chartFile get() = File(dir, "chart.json")
    val backingFile get() = File(dir, "backing.wav")
    val drumsFile get() = File(dir, "drums.wav")
    /** The automatic transcription, kept from the first manual edit on. */
    val originalChartFile get() = File(dir, "chart.original.json")
    fun loadChart(): Chart = Chart.fromJson(chartFile.readText())
    fun loadOriginalChart(): Chart =
        if (originalChartFile.exists()) Chart.fromJson(originalChartFile.readText()) else loadChart()
}

/** A job on [server] whose result is not on the phone yet. */
data class PendingJob(val id: String, val server: String)

class SongStore(context: Context) {
    private val root = File(context.filesDir, "songs").apply { mkdirs() }

    fun list(): List<Song> = root.listFiles().orEmpty()
        .filter { File(it, "chart.json").exists() }
        .map { Song(it.name, File(it, "title.txt").takeIf { f -> f.exists() }?.readText() ?: it.name, it) }
        .sortedBy { it.title.lowercase() }

    fun find(id: String): Song? = list().find { it.id == id }

    fun create(id: String, title: String): Song {
        val dir = File(root, id).apply { mkdirs() }
        File(dir, "title.txt").writeText(title)
        return Song(id, title, dir)
    }

    /** @throws IOException if the chart could not be written (the old one is then still there). */
    fun saveChart(song: Song, chart: Chart) {
        if (!song.originalChartFile.exists()) {
            val copy = File(song.dir, "chart.original.json.tmp")
            song.chartFile.copyTo(copy, overwrite = true)
            if (!copy.renameTo(song.originalChartFile)) throw IOException("cannot keep the original chart")
        }
        val tmp = File(song.dir, "chart.json.tmp")
        tmp.writeText(chart.toJson())
        if (!tmp.renameTo(song.chartFile)) throw IOException("cannot replace chart.json")
    }

    /** Songs whose import has not finished: they have a folder but no chart. */
    fun unfinished(): List<Song> = root.listFiles().orEmpty()
        .filter { it.isDirectory && !File(it, "chart.json").exists() }
        .map { Song(it.name, File(it, "title.txt").takeIf { f -> f.exists() }?.readText() ?: it.name, it) }

    fun saveJob(song: Song, job: PendingJob) = File(song.dir, "job.txt").writeText("${job.id}\n${job.server}")

    fun pendingJob(song: Song): PendingJob? = File(song.dir, "job.txt").takeIf { it.exists() }
        ?.readLines()?.takeIf { it.size == 2 }?.let { (id, server) -> PendingJob(id, server) }

    fun clearJob(song: Song) { File(song.dir, "job.txt").delete() }

    fun delete(song: Song) {
        song.dir.deleteRecursively()
    }
}
