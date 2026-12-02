package drum.app

import android.content.Context
import drum.core.Chart
import java.io.File

/** A processed song on the phone: filesDir/songs/<id>/{chart.json, backing.wav, drums.wav, title.txt}. */
data class Song(val id: String, val title: String, val dir: File) {
    val chartFile get() = File(dir, "chart.json")
    val backingFile get() = File(dir, "backing.wav")
    val drumsFile get() = File(dir, "drums.wav")
    fun loadChart(): Chart = Chart.fromJson(chartFile.readText())
}

class SongStore(context: Context) {
    private val root = File(context.filesDir, "songs").apply { mkdirs() }

    fun list(): List<Song> = root.listFiles().orEmpty()
        .filter { File(it, "chart.json").exists() }
        .map { Song(it.name, File(it, "title.txt").takeIf { f -> f.exists() }?.readText() ?: it.name, it) }
        .sortedBy { it.title.lowercase() }

    fun create(id: String, title: String): Song {
        val dir = File(root, id).apply { mkdirs() }
        File(dir, "title.txt").writeText(title)
        return Song(id, title, dir)
    }

    fun saveChart(song: Song, chart: Chart) {
        val tmp = File(song.dir, "chart.json.tmp")
        tmp.writeText(chart.toJson())
        tmp.renameTo(song.chartFile)
    }

    fun delete(song: Song) {
        song.dir.deleteRecursively()
    }
}
