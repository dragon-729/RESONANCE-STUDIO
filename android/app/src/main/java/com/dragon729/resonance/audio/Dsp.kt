package com.dragon729.resonance.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Small allocation-free DSP toolbox used by the real-time audio engine. */
object Dsp {
    const val TWO_PI = 2.0 * PI

    /** Transparent below 0.8, smooth saturation above – prevents hard clipping. */
    fun softClip(x: Float): Float {
        val a = abs(x)
        if (a < 0.8f) return x
        val over = (a - 0.8f) / 0.2f
        val t = if (over >= 3f) 1f else over * (27f + over * over) / (27f + 9f * over * over)
        val y = 0.8f + 0.2f * t
        return if (x < 0f) -y else y
    }

    fun lpCoef(cutoffHz: Double, sampleRate: Int): Float {
        val fc = cutoffHz.coerceIn(5.0, sampleRate * 0.45)
        return (1.0 - exp(-TWO_PI * fc / sampleRate)).toFloat()
    }

    fun bandOf(hz: Double): Int = when {
        hz < 4.0 -> 0
        hz < 8.0 -> 1
        hz < 13.0 -> 2
        hz < 30.0 -> 3
        else -> 4
    }
}

/** xorshift32 random generator – fast, deterministic, no allocation. */
class Rng(seed: Int) {
    private var s: Int = if (seed == 0) 0x1234567 else seed
    fun next(): Int {
        var x = s
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        s = x
        return x
    }
    /** Uniform in [-1, 1). */
    fun bipolar(): Float = next() * (1f / 2147483648f)
    /** Uniform in [0, 1). */
    fun unit(): Float = (next() ushr 8) * (1f / 16777216f)
    fun range(lo: Float, hi: Float): Float = lo + (hi - lo) * unit()
}

/** One-pole low-pass filter. */
class OnePole(private val sampleRate: Int, cutoffHz: Double) {
    private var a = Dsp.lpCoef(cutoffHz, sampleRate)
    private var y = 0f
    fun setCutoff(hz: Double) { a = Dsp.lpCoef(hz, sampleRate) }
    fun process(x: Float): Float { y += a * (x - y); return y }
}

class PinkNoise(seed: Int) {
    private val rng = Rng(seed)
    private var b0 = 0f
    private var b1 = 0f
    private var b2 = 0f
    fun next(): Float {
        val w = rng.bipolar()
        b0 = 0.99765f * b0 + w * 0.0990460f
        b1 = 0.96300f * b1 + w * 0.2965164f
        b2 = 0.57000f * b2 + w * 1.0526913f
        return (b0 + b1 + b2 + w * 0.1848f) * 0.25f
    }
}

class BrownNoise(seed: Int) {
    private val rng = Rng(seed)
    private var b = 0f
    fun next(): Float {
        b = (b + 0.02f * rng.bipolar()) / 1.02f
        return b * 3.2f
    }
}

/** In-place radix-2 FFT used for the real spectrum visualisation. */
class Fft(val size: Int) {
    private val cosT = FloatArray(size / 2)
    private val sinT = FloatArray(size / 2)
    private val rev = IntArray(size)
    init {
        require(size >= 4 && (size and (size - 1)) == 0) { "size must be a power of two" }
        for (i in 0 until size / 2) {
            cosT[i] = cos(2.0 * PI * i / size).toFloat()
            sinT[i] = (-sin(2.0 * PI * i / size)).toFloat()
        }
        var bits = 0
        while ((1 shl bits) < size) bits++
        for (i in 0 until size) {
            var r = 0
            var v = i
            for (b in 0 until bits) { r = (r shl 1) or (v and 1); v = v shr 1 }
            rev[i] = r
        }
    }

    fun transform(re: FloatArray, im: FloatArray) {
        for (i in 0 until size) {
            val j = rev[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= size) {
            val half = len / 2
            val step = size / len
            var i = 0
            while (i < size) {
                var k = 0
                for (j in i until i + half) {
                    val wr = cosT[k]
                    val wi = sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr
                    im[j + half] = im[j] - xi
                    re[j] += xr
                    im[j] += xi
                    k += step
                }
                i += len
            }
            len = len shl 1
        }
    }

    companion object {
        /** Magnitude (0..1-ish) → dB-scaled 0..1 for display. */
        fun toDisplay(mag: Float): Float {
            val db = 20f * log10(mag + 1e-6f)
            return ((db + 78f) / 58f).coerceIn(0f, 1f)
        }
        fun rms(buf: FloatArray, n: Int): Float {
            var s = 0.0
            for (i in 0 until n) s += buf[i] * buf[i]
            return if (n == 0) 0f else sqrt(s / n).toFloat()
        }
    }
}
