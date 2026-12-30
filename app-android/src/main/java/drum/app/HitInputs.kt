package drum.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import drum.core.HitSource
import drum.core.Instrument
import drum.core.MidiDrumMap
import drum.core.OnsetDetector
import drum.core.SampleClock

/** A raw hit from an input, timestamped with System.nanoTime(). */
data class RawHit(val nanos: Long, val instrument: Instrument?, val velocity: Int, val source: HitSource)

interface HitInput {
    val name: String
    val source: HitSource
    /**
     * [onHit] and [onError] can come from any thread. After [onError] (a message
     * for the user) no more hits come, and the caller should [stop].
     * @throws IllegalStateException with a message for the user when it can't start.
     */
    fun start(onHit: (RawHit) -> Unit, onError: (String) -> Unit)
    fun stop()
}

/** USB/BLE e-drum over android.media.midi. Uses the first device with an output port. */
class MidiHitInput(context: Context) : HitInput {
    private val mm = context.getSystemService(Context.MIDI_SERVICE) as MidiManager?
    private var device: MidiDevice? = null
    private var port: MidiOutputPort? = null
    private var stopped = false
    private var unplugged: MidiManager.DeviceCallback? = null
    override val name = "電子鼓（MIDI）"
    override val source = HitSource.MIDI

    fun available(): Boolean = devices().isNotEmpty()

    @Suppress("DEPRECATION") // getDevices() is fine down to minSdk 26
    private fun devices(): List<MidiDeviceInfo> = mm?.devices?.filter { it.outputPortCount > 0 }.orEmpty()

    @Suppress("DEPRECATION") // registerDeviceCallback(callback, handler), see getDevices()
    override fun start(onHit: (RawHit) -> Unit, onError: (String) -> Unit) {
        val info = devices().firstOrNull() ?: error("沒有找到 MIDI 裝置")
        val main = Handler(Looper.getMainLooper())
        unplugged = object : MidiManager.DeviceCallback() {
            override fun onDeviceRemoved(removed: MidiDeviceInfo) {
                if (removed.id == info.id && !stopped) onError("電子鼓的連線中斷了")
            }
        }.also { mm!!.registerDeviceCallback(it, main) }
        mm!!.openDevice(info, { dev ->
            if (stopped) { dev?.close(); return@openDevice } // stopped while it was opening
            if (dev == null) { onError("無法開啟 MIDI 裝置"); return@openDevice }
            device = dev
            val out = dev.openOutputPort(0)
            if (out == null) { onError("MIDI 裝置正被其他 App 使用"); return@openDevice }
            port = out.also { p ->
                p.connect(object : MidiReceiver() {
                    override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                        var i = offset
                        val end = offset + count
                        while (i + 2 < end) {
                            val status = msg[i].toInt() and 0xF0
                            if (status == 0x90) {
                                val note = msg[i + 1].toInt() and 0x7F
                                val vel = msg[i + 2].toInt() and 0x7F
                                if (vel > 0) {
                                    // timestamp is System.nanoTime() based; 0 means "now"
                                    val t = if (timestamp > 0) timestamp else System.nanoTime()
                                    onHit(RawHit(t, MidiDrumMap.instrumentFor(note), vel, HitSource.MIDI))
                                }
                                i += 3
                            } else if (status in listOf(0x80, 0xA0, 0xB0, 0xE0)) {
                                i += 3
                            } else {
                                i += 1 // running status / sysex / realtime bytes: skip
                            }
                        }
                    }
                })
            }
        }, main)
    }

    override fun stop() {
        stopped = true
        unplugged?.let { mm?.unregisterDeviceCallback(it) }
        unplugged = null
        port?.close(); device?.close()
        port = null; device = null
    }
}

/** Mono float samples and the nanoTime of the first one. Called on the mic thread. */
typealias AudioTap = (block: FloatArray, count: Int, startNanos: Long) -> Unit

/**
 * Acoustic kit through the phone mic, with the shared OnsetDetector. Use headphones for the backing.
 * [audioTap] gets the same samples, so a take's sound and its hits share one clock.
 */
class MicHitInput(private val audioTap: AudioTap? = null) : HitInput {
    override val name = "麥克風（原聲鼓）"
    override val source = HitSource.MIC
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // caller checks RECORD_AUDIO
    override fun start(onHit: (RawHit) -> Unit, onError: (String) -> Unit) {
        val sr = SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.UNPROCESSED, sr, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, sr / 2 * Float.SIZE_BYTES), // room for a 0.5 s stall
        )
        try {
            check(rec.state == AudioRecord.STATE_INITIALIZED)
            rec.startRecording()
            check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) // e.g. another app holds the mic
        } catch (e: IllegalStateException) {
            rec.release()
            throw IllegalStateException("無法使用麥克風，可能正被其他 App 使用", e)
        }
        running = true
        thread = Thread {
            val det = OnsetDetector(sr)
            val block = FloatArray(512)
            // Detector time (seconds since the first sample) -> nanoTime, see SampleClock.
            val clock = SampleClock(sr)
            val stamp = AudioTimestamp()
            var samples = 0L
            while (running) {
                val n = rec.read(block, 0, block.size, AudioRecord.READ_BLOCKING)
                if (n < 0) { // the mic is gone; reading again would fail forever
                    if (running) onError("麥克風中斷了（錯誤 $n）")
                    break
                }
                if (n == 0) continue
                samples += n
                clock.onRead(samples, System.nanoTime())
                if (rec.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                    clock.onTimestamp(stamp.framePosition, stamp.nanoTime)
                }
                audioTap?.invoke(block, n, clock.nanosAt(samples - n))
                for (t in det.process(block, n)) {
                    onHit(RawHit(clock.nanosAt((t * sr).toLong()), null, 100, HitSource.MIC))
                }
            }
            rec.stop()
            rec.release()
        }.apply { name = "mic-onsets"; start() }
    }

    override fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    companion object {
        const val SAMPLE_RATE = 44100
    }
}
