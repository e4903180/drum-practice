package drum.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streaming drum onset detector for the microphone (acoustic kits).
 * Log-magnitude spectral flux with an adaptive threshold. Pure Kotlin, so it
 * runs the same on Android, iOS and in the JVM bench.
 *
 * Feed mono PCM with [process]. It returns onset times in seconds since the
 * first sample fed. The caller maps those to song time and subtracts latency.
 */
class OnsetDetector(
    val sampleRate: Int,
    val frameSize: Int = 1024,
    val hop: Int = 256,
    /** threshold = mean of recent flux * [ratio] + [delta] */
    val ratio: Double = 1.2,
    val delta: Double = 0.05,
    val minGapSec: Double = 0.03,
    private val historyFrames: Int = 20,
) {
    init {
        require(frameSize > 0 && frameSize and (frameSize - 1) == 0) { "frameSize must be a power of two" }
        require(hop in 1..frameSize)
    }

    private val window = DoubleArray(frameSize) { 0.5 - 0.5 * cos(2 * PI * it / frameSize) }
    private val buf = DoubleArray(frameSize)
    private var filled = 0
    private var samplesSeen = 0L
    private var prevMag: DoubleArray? = null
    private val history = ArrayDeque<Double>()
    private var lastOnset = -1e9
    private val re = DoubleArray(frameSize)
    private val im = DoubleArray(frameSize)
    // peak picking needs one frame of look-ahead
    private var prevFlux = 0.0
    private var prevPrevFlux = 0.0
    private var prevFluxTime = 0.0
    private var prevThreshold = Double.MAX_VALUE

    fun process(samples: FloatArray, count: Int = samples.size): List<Double> {
        val out = ArrayList<Double>()
        for (i in 0 until count) {
            if (filled < frameSize) {
                buf[filled++] = samples[i].toDouble()
            }
            samplesSeen++
            if (filled == frameSize) {
                analyse(out)
                // slide by hop
                buf.copyInto(buf, 0, hop, frameSize)
                filled = frameSize - hop
            }
        }
        return out
    }

    private fun analyse(out: MutableList<Double>) {
        for (k in 0 until frameSize) { re[k] = buf[k] * window[k]; im[k] = 0.0 }
        fft(re, im)
        val bins = frameSize / 2
        val mag = DoubleArray(bins) { ln(1.0 + 100.0 * sqrt(re[it] * re[it] + im[it] * im[it])) }
        val prev = prevMag
        var flux = 0.0
        if (prev != null) for (k in 0 until bins) flux += max(0.0, mag[k] - prev[k])
        prevMag = mag
        flux /= bins
        // time of this frame's centre
        val t = (samplesSeen - frameSize / 2).toDouble() / sampleRate

        // prevFlux is a peak if it's above both neighbours and its threshold
        // Wait until the threshold has some history; the first frames always look like an onset.
        val warm = history.size >= historyFrames
        if (warm && prevFlux > prevPrevFlux && prevFlux >= flux && prevFlux > prevThreshold &&
            prevFluxTime - lastOnset >= minGapSec
        ) {
            out += prevFluxTime
            lastOnset = prevFluxTime
        }
        val mean = if (history.isEmpty()) 0.0 else history.average()
        prevPrevFlux = prevFlux
        prevFlux = flux
        prevFluxTime = t
        prevThreshold = mean * ratio + delta
        history.addLast(flux)
        if (history.size > historyFrames) history.removeFirst()
    }

    companion object {
        /** In-place iterative radix-2 FFT. */
        fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) {
                    var t = re[i]; re[i] = re[j]; re[j] = t
                    t = im[i]; im[i] = im[j]; im[j] = t
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2 * PI / len
                val wr = cos(ang); val wi = sin(ang)
                var i = 0
                while (i < n) {
                    var cr = 1.0; var ci = 0.0
                    for (k in 0 until len / 2) {
                        val a = i + k; val b = a + len / 2
                        val xr = re[b] * cr - im[b] * ci
                        val xi = re[b] * ci + im[b] * cr
                        re[b] = re[a] - xr; im[b] = im[a] - xi
                        re[a] += xr; im[a] += xi
                        val nr = cr * wr - ci * wi
                        ci = cr * wi + ci * wr; cr = nr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}
