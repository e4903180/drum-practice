package drum.app

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * Songs on their way from the server. Processing takes minutes, so this lives as
 * long as the app process, not a screen: opening another song or turning the
 * phone doesn't cancel it. The job id is saved with the song, so an import also
 * continues after the app was closed. Use on the main thread.
 */
object SongImports {
    private val scope: CoroutineScope = MainScope()
    private val active = HashSet<String>()

    /** Song id -> what to show: progress, or why it stopped. */
    val messages = mutableStateMapOf<String, String>()

    /** Goes up when the library changed. */
    var finished by mutableIntStateOf(0)
        private set

    fun add(context: Context, store: SongStore, uri: Uri, fileName: String, server: String, token: String) {
        (messages.keys - active).forEach { messages.remove(it) } // old failures
        val resolver = context.applicationContext.contentResolver
        val song = store.create(UUID.randomUUID().toString(), fileName.substringBeforeLast('.'))
        run(store, song) {
            show(song, "上傳中")
            val client = PipelineClient(server, token)
            val job = client.upload(fileName) { resolver.openInputStream(uri) ?: throw IOException("無法讀取檔案") }
            withContext(Dispatchers.IO) { store.saveJob(song, PendingJob(job, server)) }
            client.fetch(job, song) { show(song, it) }
        }
    }

    /** Continues imports that were cut off, and removes uploads that never reached the server. */
    fun resume(store: SongStore, token: String) {
        for (song in store.unfinished()) {
            if (song.id in active) continue
            val job = store.pendingJob(song)
            if (job == null) { store.delete(song); continue }
            run(store, song) { PipelineClient(job.server, token).fetch(job.id, song) { show(song, it) } }
        }
    }

    private fun show(song: Song, text: String) {
        scope.launch { if (song.id in active) messages[song.id] = "${song.title}：$text" }
    }

    private fun run(store: SongStore, song: Song, work: suspend () -> Unit) {
        active += song.id
        scope.launch {
            val problem = try {
                work()
                store.clearJob(song)
                null
            } catch (e: Exception) {
                if (e is IOException && store.pendingJob(song) != null) {
                    "還沒完成（${e.message}），下次打開歌曲列表時會繼續"
                } else {
                    store.delete(song)
                    "失敗：${e.message}"
                }
            }
            active -= song.id
            if (problem == null) messages -= song.id else messages[song.id] = "${song.title}：$problem"
            finished++
        }
    }
}
