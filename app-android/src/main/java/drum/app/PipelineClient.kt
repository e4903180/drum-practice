package drum.app

import drum.core.Chart
import drum.core.TutorReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** The server answered that this job can't give a song. Trying again won't help. */
class JobFailedException(message: String) : Exception(message)

/** Talks to pipeline/drumpipe/server.py running on the GPU PC. */
class PipelineClient(
    private val baseUrl: String,
    private val token: String?,
    private val pollMs: Long = 2000,
    private val retryMs: Long = 5000,
    /** Failed requests in a row before giving up: 60 × 5 s rides out a Wi-Fi drop or a server restart. */
    private val maxRetries: Int = 60,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun req(path: String) = Request.Builder().url(baseUrl.trimEnd('/') + path).apply {
        if (!token.isNullOrBlank()) header("Authorization", "Bearer $token")
    }

    /** Uploads a song and returns the server's job id. */
    suspend fun upload(fileName: String, open: () -> InputStream): String = withContext(Dispatchers.IO) {
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                open().use { sink.writeAll(it.source()) }
            }
        }
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, body).build()
        http.newCall(req("/jobs").post(multipart).build()).execute().use { r ->
            check(r.isSuccessful) { "上傳失敗：HTTP ${r.code} ${r.body?.string().orEmpty()}" }
            Json.parseToJsonElement(r.body!!.string()).jsonObject["id"]!!.jsonPrimitive.content
        }
    }

    /**
     * Waits for a job and downloads the results into [song]. Can be called again
     * for the same job, e.g. after the app was closed.
     *
     * @throws JobFailedException when the job is lost or failed on the server.
     * @throws IOException when the server stayed unreachable; the job may still finish there.
     */
    suspend fun fetch(id: String, song: Song, onStatus: (String) -> Unit) = withContext(Dispatchers.IO) {
        while (true) {
            val s = retrying(onStatus) {
                get("/jobs/$id") { r ->
                    try {
                        Json.parseToJsonElement(r.body!!.string()).jsonObject
                    } catch (e: IllegalArgumentException) { // e.g. a Wi-Fi login page
                        throw IOException("伺服器的回覆看不懂", e)
                    }
                }
            }
            when (s["status"]?.jsonPrimitive?.content) {
                "done" -> break
                "failed" -> throw JobFailedException("處理失敗：${s["error"]?.jsonPrimitive?.content}")
                "running" -> onStatus("分離鼓軌與轉錄中")
                else -> onStatus("排隊中")
            }
            delay(pollMs)
        }
        onStatus("下載結果")
        // The chart comes last: a song is in the library once it has a chart, so it is never half there.
        retrying(onStatus) { download("/jobs/$id/backing", song.backingFile) }
        retrying(onStatus) { download("/jobs/$id/drums", song.drumsFile) }
        retrying(onStatus) { download("/jobs/$id/chart", song.chartFile, ::checkChart) }
    }

    /** Written review of the tutor report. Throws with a message for the user when there is none. */
    suspend fun feedback(report: TutorReport): String = withContext(Dispatchers.IO) {
        val body = report.toJson().toRequestBody("application/json".toMediaType())
        http.newCall(req("/feedback").post(body).build()).execute().use { r ->
            when (r.code) {
                200 -> Unit
                401 -> error("伺服器 Token 不對")
                404, 503 -> error("伺服器還沒設定 AI 講評，上面的分析不受影響")
                429 -> error("今天的 AI 講評次數用完了")
                else -> error("AI 講評失敗：HTTP ${r.code}")
            }
            val o = Json.parseToJsonElement(r.body!!.string()).jsonObject
            val tips = o["tips"]!!.jsonArray.map { "• " + it.jsonPrimitive.content }
            (listOf(o["summary"]!!.jsonPrimitive.content) + tips + o["encouragement"]!!.jsonPrimitive.content).joinToString("\n")
        }
    }

    private suspend fun <T> retrying(onStatus: (String) -> Unit, request: () -> T): T {
        var failures = 0
        while (true) {
            try {
                return request()
            } catch (e: IOException) {
                if (++failures > maxRetries) throw e
                onStatus("重試中（${e.message}）")
                delay(retryMs)
            }
        }
    }

    private fun <T> get(path: String, read: (Response) -> T): T =
        http.newCall(req(path).build()).execute().use { r ->
            when {
                r.isSuccessful -> read(r)
                r.code == 401 -> throw IOException("伺服器不接受 Token，請檢查設定")
                r.code >= 500 -> throw IOException("伺服器錯誤：HTTP ${r.code}")
                r.code == 404 -> throw JobFailedException("伺服器上找不到這個工作，請重新加入歌曲")
                else -> throw JobFailedException("伺服器拒絕要求：HTTP ${r.code}")
            }
        }

    /** A chart this app can't open would crash the practice screen later. */
    private fun checkChart(file: File) {
        try {
            Chart.fromJson(file.readText()).tempoMap
        } catch (e: IllegalArgumentException) { // also covers SerializationException
            throw JobFailedException("伺服器的鼓譜格式不正確：${e.message}")
        }
    }

    private fun download(path: String, to: File, check: (File) -> Unit = {}): Unit = get(path) { r ->
        val tmp = File(to.path + ".part")
        tmp.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
        check(tmp)
        if (!tmp.renameTo(to)) throw IOException("無法儲存 ${to.name}")
    }
}
