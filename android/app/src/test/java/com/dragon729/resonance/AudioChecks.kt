package com.dragon729.resonance

import com.dragon729.resonance.audio.AudioEngine
import com.dragon729.resonance.audio.Dsp
import com.dragon729.resonance.audio.Fft
import com.dragon729.resonance.audio.LayerSlot
import com.dragon729.resonance.audio.ScapeFactory
import com.dragon729.resonance.audio.ToneLayer
import com.dragon729.resonance.audio.ToneMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Plain-Kotlin audio checks (no Android runtime needed). Used by JUnit and runnable from main(). */
object AudioChecks {
    private const val SR = 44100

    /** Counts rising zero crossings → frequency estimate in Hz. */
    private fun freqOf(x: FloatArray, seconds: Double): Double {
        var c = 0
        for (i in 1 until x.size) if (x[i - 1] < 0f && x[i] >= 0f) c++
        return c / seconds
    }

    fun binauralLeftRightDifferByBeat(): String {
        val e = AudioEngine(SR)
        val tone = ToneLayer(SR)
        tone.mode = ToneMode.BINAURAL
        tone.level = 0.5f
        tone.snapTo(200.0, 20.0)   // left 190 Hz, right 210 Hz
        e.addLayer(LayerSlot("tone", tone).also { it.gain = 1f })
        e.userVolume = 1f
        val n = SR * 4
        val l = FloatArray(n); val r = FloatArray(n)
        e.renderOffline(n, l, r)
        val fl = freqOf(l, 4.0)
        val fr = freqOf(r, 4.0)
        check(abs(fl - 190.0) < 1.0) { "left channel should be 190 Hz, was $fl" }
        check(abs(fr - 210.0) < 1.0) { "right channel should be 210 Hz, was $fr" }
        check(abs((fr - fl) - 20.0) < 1.0) { "binaural difference should be 20 Hz" }
        return "left=%.1f Hz right=%.1f Hz diff=%.1f Hz".format(fl, fr, fr - fl)
    }

    fun spec200to220(): String {
        val e = AudioEngine(SR)
        val tone = ToneLayer(SR)
        tone.level = 0.5f
        tone.snapTo(210.0, 20.0)   // spec example: left 200 Hz, right 220 Hz
        e.addLayer(LayerSlot("tone", tone).also { it.gain = 1f })
        e.userVolume = 1f
        val n = SR * 4
        val l = FloatArray(n); val r = FloatArray(n)
        e.renderOffline(n, l, r)
        check(abs(freqOf(l, 4.0) - 200.0) < 1.0 && abs(freqOf(r, 4.0) - 220.0) < 1.0)
        return "200/220 Hz example OK"
    }

    fun monauralIsSameInBothEars(): String {
        val e = AudioEngine(SR)
        val tone = ToneLayer(SR)
        tone.mode = ToneMode.MONAURAL
        tone.snapTo(200.0, 10.0)
        e.addLayer(LayerSlot("tone", tone))
        val n = SR
        val l = FloatArray(n); val r = FloatArray(n)
        e.renderOffline(n, l, r)
        for (i in 0 until n) check(abs(l[i] - r[i]) < 1e-6f) { "monaural channels must match" }
        return "monaural identical in both channels"
    }

    fun isochronicPulsesAtBeatRate(): String {
        val e = AudioEngine(SR)
        val tone = ToneLayer(SR)
        tone.mode = ToneMode.ISOCHRONIC
        tone.level = 0.5f
        tone.snapTo(300.0, 5.0)
        e.addLayer(LayerSlot("tone", tone).also { it.gain = 1f })
        e.userVolume = 1f
        val n = SR * 4
        val l = FloatArray(n); val r = FloatArray(n)
        e.renderOffline(n, l, r)
        // envelope = |signal| low-passed; count envelope rising crossings of its mean
        val env = FloatArray(n)
        var y = 0f
        for (i in 0 until n) { y += 0.002f * (abs(l[i]) - y); env[i] = y }
        var mean = 0f
        for (i in SR until n) mean += env[i]
        mean /= (n - SR)
        var c = 0
        for (i in SR + 1 until n) if (env[i - 1] < mean && env[i] >= mean) c++
        val hz = c / 3.0
        check(abs(hz - 5.0) < 0.7) { "isochronic pulse rate should be 5 Hz, was $hz" }
        return "isochronic pulse rate %.2f Hz".format(hz)
    }

    fun everySoundscapeIsAudibleAndUnclipped(): String {
        val kinds = listOf("rain", "ocean", "wind", "trees", "river", "stream", "waterfall", "forest", "crickets", "birds", "owl", "farm", "meadow", "marsh", "space", "drone", "noise")
        val sb = StringBuilder()
        for (k in kinds) {
            val e = AudioEngine(SR)
            e.addLayer(LayerSlot(k, ScapeFactory.build(k, 0.6f, 0.5f, SR, 3)).also { it.gain = 1f })
            e.userVolume = 1f
            val n = SR * 12
            val l = FloatArray(n); val r = FloatArray(n)
            e.renderOffline(n, l, r)
            var peak = 0f
            for (i in 0 until n) {
                check(!l[i].isNaN() && !r[i].isNaN()) { "$k produced NaN" }
                peak = maxOf(peak, abs(l[i]), abs(r[i]))
            }
            val rms = Fft.rms(l, n)
            check(peak <= 1.0f) { "$k clipped: $peak" }
            check(rms > 0.02f) { "$k is silent (rms=$rms)" }
            sb.append("%s(rms=%.3f,peak=%.2f) ".format(k, rms, peak))
        }
        return sb.toString()
    }

    fun softClipNeverExceedsOne(): String {
        var x = -10f
        while (x <= 10f) { check(abs(Dsp.softClip(x)) <= 1.0f) { "softClip($x)" }; x += 0.01f }
        check(abs(Dsp.softClip(0.5f) - 0.5f) < 1e-6f)
        return "soft clip bounded"
    }

    fun fftFindsASineBin(): String {
        val f = Fft(512)
        val re = FloatArray(512) { sin(2.0 * PI * 32 * it / 512).toFloat() }
        val im = FloatArray(512)
        f.transform(re, im)
        var best = 0; var bv = 0f
        for (k in 1 until 256) { val m = re[k] * re[k] + im[k] * im[k]; if (m > bv) { bv = m; best = k } }
        check(best == 32) { "FFT peak at $best" }
        return "FFT peak bin 32"
    }

    fun glideAvoidsJumps(): String {
        val e = AudioEngine(SR)
        val tone = ToneLayer(SR)
        tone.level = 0.5f
        tone.snapTo(200.0, 4.0)
        e.addLayer(LayerSlot("tone", tone).also { it.gain = 1f })
        e.userVolume = 1f
        val n = SR
        val l = FloatArray(n); val r = FloatArray(n)
        e.renderOffline(n / 2, l, r)
        tone.targetBeat = 40.0; tone.targetCarrier = 400.0
        val l2 = FloatArray(n); val r2 = FloatArray(n)
        e.renderOffline(n, l2, r2)
        var maxStep = 0f
        for (i in 1 until n) maxStep = maxOf(maxStep, abs(l2[i] - l2[i - 1]))
        check(maxStep < 0.2f) { "frequency change produced a click ($maxStep)" }
        return "no click on frequency change (max step %.3f)".format(maxStep)
    }

    fun runAll(): List<String> = listOf(
        "binaural: " + binauralLeftRightDifferByBeat(), "spec: " + spec200to220(), "monaural: " + monauralIsSameInBothEars(),
        "isochronic: " + isochronicPulsesAtBeatRate(), "softclip: " + softClipNeverExceedsOne(), "fft: " + fftFindsASineBin(),
        "glide: " + glideAvoidsJumps(), "scapes: " + everySoundscapeIsAudibleAndUnclipped()
    )
}

fun main() { AudioChecks.runAll().forEach { println(it) } }
