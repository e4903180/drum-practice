package drum.app

import android.content.Context
import drum.core.Take
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One recorded take on disk: take.json, video.mp4 and audio.wav (either may be missing). */
class TakeFiles(val dir: File) {
    val json get() = File(dir, "take.json")
    val video get() = File(dir, "video.mp4")
    val audio get() = File(dir, "audio.wav")
    val rawAudio get() = File(dir, "audio.pcm") // only while recording
    val sizeBytes get() = dir.listFiles().orEmpty().sumOf { it.length() }
}

/**
 * Takes of one song, in noBackupFilesDir: practice videos stay on the phone and
 * are never part of Android's cloud backup.
 */
class TakeStore(context: Context, val song: Song) {
    private val root = File(context.noBackupFilesDir, "takes/${song.id}")

    /** Newest first. A take without take.json never finished saving and is skipped. */
    fun list(): List<Pair<TakeFiles, Take>> = root.listFiles().orEmpty().map { TakeFiles(it) }
        .mapNotNull { f -> runCatching { f to Take.fromJson(f.json.readText()) }.getOrNull() }
        .sortedByDescending { it.second.createdAtMs }

    fun create(nowMs: Long): TakeFiles = TakeFiles(File(root, nowMs.toString()).apply { mkdirs() })

    fun save(files: TakeFiles, take: Take) {
        val tmp = File(files.dir, "take.json.tmp")
        tmp.writeText(take.toJson())
        check(tmp.renameTo(files.json)) { "無法寫入 ${files.json}" }
    }

    fun delete(files: TakeFiles) {
        files.dir.deleteRecursively()
    }
}

object Wav {
    /**
     * Makes a 16-bit mono WAV from raw PCM. [skipSamples] > 0 drops samples from
     * the start, < 0 adds silence there.
     */
    fun fromPcm(pcm: File, wav: File, sampleRate: Int, skipSamples: Long) {
        val skipBytes = skipSamples.coerceAtLeast(0) * 2
        val padBytes = (-skipSamples).coerceAtLeast(0) * 2
        val body = (pcm.length() - skipBytes).coerceAtLeast(0) / 2 * 2
        val data = padBytes + body
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + data).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(sampleRate); putInt(sampleRate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(data.toInt())
        }
        wav.outputStream().buffered().use { out ->
            out.write(header.array())
            val zeros = ByteArray(8192)
            var pad = padBytes
            while (pad > 0) {
                val n = minOf(pad, zeros.size.toLong()).toInt()
                out.write(zeros, 0, n)
                pad -= n
            }
            RandomAccessFile(pcm, "r").use { src ->
                src.seek(minOf(skipBytes, pcm.length()))
                val buf = ByteArray(65536)
                var left = body
                while (left > 0) {
                    val n = src.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    left -= n
                }
            }
        }
    }
}
