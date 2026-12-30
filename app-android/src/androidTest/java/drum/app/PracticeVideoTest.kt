package drum.app

import android.Manifest
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import drum.core.Chart
import drum.core.ChartEvent
import drum.core.HitSource
import drum.core.Instrument
import drum.core.MarkKind
import drum.core.TakeHit
import drum.core.TakeReview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Records a take with the emulator's virtual camera and replays it. Checks the
 * whole path, not real-world delay: that needs a phone.
 */
@RunWith(AndroidJUnit4::class)
class PracticeVideoTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    private fun find(s: BySelector, ms: Long = 20_000) =
        device.wait(Until.findObject(s), ms) ?: run {
            shot("missing")
            error("not on screen: $s\n${whatIsOnScreen()}")
        }

    /** For the job log: is it the app, a system dialog or the launcher, and did something crash? */
    private fun whatIsOnScreen(): String {
        val texts = device.findObjects(By.textContains("")).mapNotNull { runCatching { it.text }.getOrNull() }
        val log = device.executeShellCommand("logcat -d -v brief AndroidRuntime:E ActivityManager:E ActivityTaskManager:I *:S")
        return "package ${device.currentPackageName}, texts $texts\n" + log.lines().takeLast(40).joinToString("\n")
    }

    private fun shot(name: String) {
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        device.takeScreenshot(File(dir, "$name.png"))
    }

    /** 40 s of clicks at 120 bpm. */
    private fun makeSong(): Song {
        val song = SongStore(context).create("video-test", "錄影測試")
        val sr = 44100
        val pcm = File(context.cacheDir, "clicks.pcm")
        pcm.outputStream().buffered().use { out ->
            for (i in 0 until sr * 40) {
                val t = (i % (sr / 2)).toDouble() / sr
                val s = (sin(2 * PI * 1000 * t) * exp(-t * 60) * 20000).toInt()
                out.write(s and 0xFF); out.write((s shr 8) and 0xFF)
            }
        }
        Wav.fromPcm(pcm, song.backingFile, sr, 0)
        val events = (0 until 64).flatMap { b ->
            listOfNotNull(
                ChartEvent(b * 0.5, b.toDouble(), Instrument.HH),
                ChartEvent(b * 0.5, b.toDouble(), if (b % 2 == 0) Instrument.KD else Instrument.SD),
            )
        }
        song.chartFile.writeText(Chart(title = "Test", tempoBpm = 120.0, beats = (0..80).map { it * 0.5 }, events = events).toJson())
        return song
    }

    @Test fun recordAndReplay() {
        // The cursor moves all the time, so the screen never gets idle.
        Configurator.getInstance().waitForIdleTimeout = 500
        val song = makeSong()
        val store = TakeStore(context, song)
        store.list().forEach { store.delete(it.first) }
        context.startActivity(
            context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        find(By.text("錄影測試")).click()
        find(By.desc("練習錄影")).click()
        find(By.desc("開始錄影").enabled(true))
        Thread.sleep(4000) // camera warm-up
        find(By.desc("開始錄影")).click()
        find(By.desc("停止錄影"))
        Thread.sleep(1000)
        find(By.desc("播放")).click()
        Thread.sleep(8000)
        shot("1-recording")
        find(By.desc("停止錄影")).click()
        find(By.text("練習錄影"), 30_000)

        val (files, take) = store.list().single()
        assertNotNull("no video", take.videoStartSec)
        assertTrue("video is empty", files.video.length() > 10_000)
        assertNotNull("no sound", take.audioStartSec)
        assertEquals("sound starts 0.5 s before the video", 0.5, take.videoStartSec!! - take.audioStartSec!!, 0.001)
        assertTrue("sound is too short", files.audio.length() > 44100L * 2 * 7)
        assertEquals("one steady pass: ${take.segments}", setOf(0), take.segments.map { it.pass }.toSet())
        val played = take.segments.sumOf { it.takeEnd - it.takeStart }
        assertTrue("played $played s", played > 6)

        // The emulator hears nothing, so put in known hits: on time, 60 ms early, 60 ms late, missed.
        val expected = TakeReview(take.copy(hits = emptyList())).marks.filter { it.instrument != Instrument.HH }
        val hits = expected.mapIndexedNotNull { i, m ->
            val off = when (i % 4) { 0 -> 0.0; 1 -> -0.06; 2 -> 0.06; else -> return@mapIndexedNotNull null }
            TakeHit(m.expectedSec!! + off, m.instrument, source = HitSource.MIDI)
        }
        val edited = take.copy(hits = hits)
        store.save(files, edited)
        val kinds = TakeReview(edited).marks.filter { it.instrument != Instrument.HH }.map { it.kind }
        assertEquals(listOf(MarkKind.ON_TIME, MarkKind.EARLY, MarkKind.LATE, MarkKind.MISS), kinds.take(4))

        // Reopen the list so it reads the edited take, then replay it.
        find(By.desc("返回")).click()
        find(By.desc("回放")).click()
        find(By.textContains("麥克風")).click()
        find(By.textContains("早 "))
        Thread.sleep(3000)
        find(By.desc("播放")).click()
        Thread.sleep(3500)
        shot("2-replay-playing")
        assertTrue("replay failed", device.findObject(By.textContains("播不出來")) == null)
        find(By.desc("播放")).click()
        find(By.desc("下一個失誤")).click()
        Thread.sleep(1500)
        shot("3-replay-next-problem")
        find(By.text("0.5×")).click()
        find(By.desc("同步和音量")).click()
        find(By.textContains("畫面校正"))
        shot("4-replay-sync")
    }

    @Test fun wavCutAndPad() {
        // Guards the timeline maths of the sound file: cutting and padding.
        val pcm = File(context.cacheDir, "a.pcm").apply { writeBytes(ByteArray(44100 * 2)) } // 1 s
        val wav = File(context.cacheDir, "a.wav")
        Wav.fromPcm(pcm, wav, 44100, 4410)
        assertTrue(abs(wav.length() - 44 - 44100 * 2 * 0.9) < 4)
        Wav.fromPcm(pcm, wav, 44100, -4410)
        assertTrue(abs(wav.length() - 44 - 44100 * 2 * 1.1) < 4)
    }
}
