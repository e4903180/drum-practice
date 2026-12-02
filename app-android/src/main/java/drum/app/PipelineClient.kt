package drum.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Talks to pipeline/drumpipe/server.py running on the GPU PC. */
class PipelineClient(private val baseUrl: String, private val token: String?) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun req(path: String) = Request.Builder().url(baseUrl.trimEnd('/') + path).apply {
        if (!token.isNullOrBlank()) header("Authorization", "Bearer $token")
    }

    /** Upload a song, wait for processing, download results into [song]. */
    suspend fun process(
        fileName: String,
        open: () -> InputStream,
        song: Song,
        onStatus: (String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        onStatus("上傳中")
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                open().use { sink.writeAll(it.source()) }
            }
        }
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, body).build()
        val id = http.newCall(req("/jobs").post(multipart).build()).execute().use { r ->
            check(r.isSuccessful) { "上傳失敗：HTTP ${r.code} ${r.body?.string().orEmpty()}" }
            Json.parseToJsonElement(r.body!!.string()).jsonObject["id"]!!.jsonPrimitive.content
        }
        while (true) {
            val s = http.newCall(req("/jobs/$id").build()).execute().use { r ->
                check(r.isSuccessful) { "查詢失敗：HTTP ${r.code}" }
                Json.parseToJsonElement(r.body!!.string()).jsonObject
            }
            when (s["status"]?.jsonPrimitive?.content) {
                "done" -> break
                "failed" -> error("處理失敗：${s["error"]?.jsonPrimitive?.content}")
                "running" -> onStatus("分離鼓軌與轉錄中")
                else -> onStatus("排隊中")
            }
            delay(2000)
        }
        onStatus("下載結果")
        download("/jobs/$id/chart", song.chartFile)
        download("/jobs/$id/backing", song.backingFile)
        download("/jobs/$id/drums", song.drumsFile)
    }

    private fun download(path: String, to: File) {
        http.newCall(req(path).build()).execute().use { r ->
            check(r.isSuccessful) { "下載失敗 $path：HTTP ${r.code}" }
            val tmp = File(to.path + ".part")
            tmp.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
            tmp.renameTo(to)
        }
    }
}
