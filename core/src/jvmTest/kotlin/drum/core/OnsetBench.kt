package drum.core

import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.test.Test

/**
 * Mic onset bench on MDB Drums drum stems (all drums merged, ±50 ms).
 * Runs only when DRUM_DATA is set:
 *   DRUM_DATA=~/data/MDBDrums ./gradlew :core:jvmTest --tests drum.core.OnsetBench
 * Writes bench/runs/onset-<config>/results.jsonl and report.md.
 */
class OnsetBench {
    @Test fun run() {
        val data = System.getenv("DRUM_DATA") ?: return
        val root = File(data, "MDB Drums")
        val ratio = System.getenv("ONSET_RATIO")?.toDouble() ?: 1.2
        val delta = System.getenv("ONSET_DELTA")?.toDouble() ?: 0.05
        val name = "onset-r$ratio-d$delta"
        val runDir = File(System.getProperty("user.dir"), "../bench/runs/$name").apply { mkdirs() }
        val results = File(runDir, "results.jsonl").apply { writeText("") }
        val fs = ArrayList<Double>()
        val wavs = File(root, "audio/drum_only").listFiles()!!.filter { it.name.endsWith("_Drum.wav") }.sorted()
        for (wav in wavs) {
            val track = wav.name.removeSuffix("_Drum.wav")
            val (y, sr) = readMono(wav)
            val det = OnsetDetector(sr, ratio = ratio, delta = delta)
            val est = ArrayList<Double>()
            var i = 0
            while (i < y.size) { val n = minOf(512, y.size - i); est += det.process(y.copyOfRange(i, i + n)); i += n }
            val ref = mergeClose(File(root, "annotations/class/${track}_class.txt").readLines()
                .mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull() }.sorted())
            val (f, p, r) = fMeasure(ref, est)
            fs += f
            results.appendText("""{"track":"$track","f":$f,"p":$p,"r":$r,"n_ref":${ref.size},"n_est":${est.size}}""" + "\n")
        }
        val mean = fs.average()
        File(runDir, "report.md").writeText(
            "Config: {\"detector\":\"OnsetDetector\",\"frameSize\":1024,\"hop\":256,\"ratio\":$ratio,\"delta\":$delta," +
                "\"input\":\"drum_only\",\"merge\":0.03,\"window\":0.05} (matches app defaults: ${ratio == 1.2 && delta == 0.05})\n\n" +
                "Tracks: ${fs.size}\n\nMean onset F (all drums merged): ${"%.3f".format(mean)}\n")
        println("$name mean F = ${"%.3f".format(mean)}")
    }

    private fun mergeClose(t: List<Double>, gap: Double = 0.03): List<Double> {
        val out = ArrayList<Double>()
        for (x in t) if (out.isEmpty() || x - out.last() > gap) out += x
        return out
    }

    private fun fMeasure(ref: List<Double>, est: List<Double>, w: Double = 0.05): Triple<Double, Double, Double> {
        val used = BooleanArray(est.size)
        var hits = 0
        for (r in ref) {
            var best = -1; var bd = Double.MAX_VALUE
            for ((k, e) in est.withIndex()) if (!used[k] && kotlin.math.abs(e - r) <= w && kotlin.math.abs(e - r) < bd) { bd = kotlin.math.abs(e - r); best = k }
            if (best >= 0) { used[best] = true; hits++ }
        }
        val p = if (est.isEmpty()) 0.0 else hits.toDouble() / est.size
        val r = if (ref.isEmpty()) 0.0 else hits.toDouble() / ref.size
        return Triple(if (p + r == 0.0) 0.0 else 2 * p * r / (p + r), p, r)
    }

    private fun readMono(f: File): Pair<FloatArray, Int> {
        val src = AudioSystem.getAudioInputStream(f)
        val fmt = src.format
        val target = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, fmt.sampleRate, 16, fmt.channels, fmt.channels * 2, fmt.sampleRate, false)
        val bytes = AudioSystem.getAudioInputStream(target, src).readAllBytes()
        val ch = fmt.channels
        val n = bytes.size / (2 * ch)
        val y = FloatArray(n)
        for (i in 0 until n) {
            var s = 0f
            for (c in 0 until ch) {
                val o = (i * ch + c) * 2
                s += ((bytes[o].toInt() and 0xff) or (bytes[o + 1].toInt() shl 8)).toShort() / 32768f
            }
            y[i] = s / ch
        }
        return y to fmt.sampleRate.toInt()
    }
}
