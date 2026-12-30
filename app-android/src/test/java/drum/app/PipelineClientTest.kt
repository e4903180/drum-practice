package drum.app

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class PipelineClientTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private lateinit var song: Song
    private lateinit var client: PipelineClient
    private val chart = """{"version":1,"tempoBpm":120.0,"beats":[0.0,0.5],"events":[]}"""

    @Before fun setUp() {
        server.start()
        song = Song("s", "歌", tmp.root)
        client = PipelineClient(server.url("/").toString(), "secret", pollMs = 1, retryMs = 1, maxRetries = 3)
    }

    @After fun tearDown() = server.shutdown()

    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    private fun dropConnection() = server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
    private fun fetch() = runBlocking { client.fetch("j", song) {} }

    @Test fun uploadSendsTheFileAndToken() {
        reply("""{"id":"abc"}""")
        assertEquals("abc", runBlocking { client.upload("小幸運.mp3") { "DATA".byteInputStream() } })
        val r = server.takeRequest()
        assertEquals("Bearer secret", r.getHeader("Authorization"))
        val body = r.body.readUtf8()
        assertTrue("DATA" in body && "小幸運.mp3" in body)
    }

    @Test fun survivesNetworkDropsAndServerErrors() {
        reply("""{"status":"queued"}""")
        dropConnection()
        reply("", 502)
        reply("<html>please log in</html>")
        reply("""{"status":"done"}""")
        reply("BACKING")
        dropConnection()
        reply("DRUMS")
        reply(chart)
        fetch()
        assertEquals("BACKING", song.backingFile.readText())
        assertEquals("DRUMS", song.drumsFile.readText())
        assertEquals(2, song.loadChart().beats.size)
    }

    @Test fun unreachableServerIsAnIoErrorAndLeavesNoChart() {
        reply("""{"status":"done"}""")
        reply("BACKING")
        repeat(4) { reply("", 503) }
        assertThrows(IOException::class.java) { fetch() }
        assertFalse(song.chartFile.exists()) // so the library doesn't list it
    }

    @Test fun lostAndFailedJobsAreFinal() {
        reply("", 404)
        assertThrows(JobFailedException::class.java) { fetch() }
        reply("""{"status":"failed","error":"no drums"}""")
        val e = assertThrows(JobFailedException::class.java) { fetch() }
        assertTrue("no drums" in e.message!!)
    }

    @Test fun refusesAChartTheAppCannotOpen() {
        for (bad in listOf("not json", chart.replace("[0.0,0.5]", "[]"), chart.replace("[0.0,0.5]", "[0.5,0.0]"))) {
            reply("""{"status":"done"}"""); reply("B"); reply("D"); reply(bad)
            assertThrows(JobFailedException::class.java) { fetch() }
            assertFalse(song.chartFile.exists())
        }
    }
}
