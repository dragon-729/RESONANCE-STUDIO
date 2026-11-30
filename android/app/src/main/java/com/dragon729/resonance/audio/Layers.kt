package com.dragon729.resonance.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * A generator that ADDS its output into the left/right buffers.
 * Layers never allocate in [render]; they run on the audio thread.
 */
abstract class Layer {
    abstract fun render(l: FloatArray, r: FloatArray, n: Int)
}

enum class ToneMode(val id: String, val label: String) {
    BINAURAL("binaural", "Binaural"),
    ISOCHRONIC("isochronic", "Isochronic"),
    MONAURAL("monaural", "Monaural");

    companion object {
        fun of(id: String?): ToneMode = values().firstOrNull { it.id == id } ?: BINAURAL
    }
}

/**
 * Real-time tone generator.
 * BINAURAL: left = carrier - beat/2, right = carrier + beat/2 (difference = beat Hz, needs headphones).
 * MONAURAL: both ears get the sum of the two tones (the beat is in the signal itself).
 * ISOCHRONIC: one carrier tone pulsed on/off at the beat rate.
 */
class ToneLayer(private val sr: Int) : Layer() {
    @Volatile var targetCarrier = 200.0
    @Volatile var targetBeat = 10.0
    @Volatile var mode = ToneMode.BINAURAL
    @Volatile var level = 0.30f
    /** Smoothing time for frequency changes (seconds). Longer for journeys. */
    @Volatile var glideSeconds = 0.05

    private var carrier = 200.0
    private var beat = 10.0
    private var phL = 0.0
    private var phR = 0.0
    private var phE = 0.0
    private var started = false

    fun snapTo(carrierHz: Double, beatHz: Double) {
        targetCarrier = carrierHz; targetBeat = beatHz; carrier = carrierHz; beat = beatHz
    }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        if (!started) { carrier = targetCarrier; beat = targetBeat; started = true }
        val k = 1.0 - exp(-1.0 / (sr * glideSeconds.coerceAtLeast(0.005)))
        val twoPiOverSr = Dsp.TWO_PI / sr
        val lv = level
        val m = mode
        for (i in 0 until n) {
            carrier += (targetCarrier - carrier) * k
            beat += (targetBeat - beat) * k
            when (m) {
                ToneMode.BINAURAL -> {
                    var fl = carrier - beat * 0.5
                    if (fl < 20.0) fl = 20.0
                    val fr = fl + beat
                    phL += twoPiOverSr * fl
                    phR += twoPiOverSr * fr
                    if (phL > Dsp.TWO_PI) phL -= Dsp.TWO_PI
                    if (phR > Dsp.TWO_PI) phR -= Dsp.TWO_PI
                    l[i] += sin(phL).toFloat() * lv
                    r[i] += sin(phR).toFloat() * lv
                }
                ToneMode.MONAURAL -> {
                    var fl = carrier - beat * 0.5
                    if (fl < 20.0) fl = 20.0
                    val fr = fl + beat
                    phL += twoPiOverSr * fl
                    phR += twoPiOverSr * fr
                    if (phL > Dsp.TWO_PI) phL -= Dsp.TWO_PI
                    if (phR > Dsp.TWO_PI) phR -= Dsp.TWO_PI
                    val s = (sin(phL) + sin(phR)).toFloat() * 0.5f * lv
                    l[i] += s
                    r[i] += s
                }
                ToneMode.ISOCHRONIC -> {
                    phL += twoPiOverSr * carrier
                    phE += twoPiOverSr * beat
                    if (phL > Dsp.TWO_PI) phL -= Dsp.TWO_PI
                    if (phE > Dsp.TWO_PI) phE -= Dsp.TWO_PI
                    val env = 0.5 * (1.0 - cos(phE))
                    val s = (sin(phL) * env).toFloat() * lv
                    l[i] += s
                    r[i] += s
                }
            }
        }
    }
}

/** Slowly breathing chord pad made of detuned sine voices. */
class PadLayer(private val sr: Int, root: Double, ratios: DoubleArray, private val level: Float, lfoHz: Double) : Layer() {
    private val count = ratios.size
    private val freqA = DoubleArray(count) { root * ratios[it] * 0.9992 }
    private val freqB = DoubleArray(count) { root * ratios[it] * 1.0008 }
    private val phA = DoubleArray(count)
    private val phB = DoubleArray(count)
    private val lfoPh = DoubleArray(count) { it * 1.7 }
    private val lfoInc = DoubleArray(count) { Dsp.TWO_PI * lfoHz * (0.6 + 0.35 * it) / sr }
    private val inc = Dsp.TWO_PI / sr
    private val norm = if (count == 0) 0f else level * 1.4f / count

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            var sl = 0f
            var sr2 = 0f
            for (v in 0 until count) {
                phA[v] += inc * freqA[v]; if (phA[v] > Dsp.TWO_PI) phA[v] -= Dsp.TWO_PI
                phB[v] += inc * freqB[v]; if (phB[v] > Dsp.TWO_PI) phB[v] -= Dsp.TWO_PI
                lfoPh[v] += lfoInc[v]; if (lfoPh[v] > Dsp.TWO_PI) lfoPh[v] -= Dsp.TWO_PI
                val amp = (0.65 + 0.35 * sin(lfoPh[v])).toFloat()
                val a = sin(phA[v]).toFloat() * amp
                val b = sin(phB[v]).toFloat() * amp
                sl += a * 0.8f + b * 0.2f
                sr2 += b * 0.8f + a * 0.2f
            }
            l[i] += sl * norm
            r[i] += sr2 * norm
        }
    }
}

/** Coloured noise bed. color: 0 white, 1 pink, 2 brown. */
class NoiseLayer(private val sr: Int, color: Int, cutoffHz: Double, private val level: Float, seed: Int = 7) : Layer() {
    private val kind = color
    private val pinkL = PinkNoise(seed * 31 + 1)
    private val pinkR = PinkNoise(seed * 31 + 2)
    private val brownL = BrownNoise(seed * 17 + 3)
    private val brownR = BrownNoise(seed * 17 + 4)
    private val rng = Rng(seed * 13 + 5)
    private val lpL = OnePole(sr, cutoffHz)
    private val lpR = OnePole(sr, cutoffHz)

    private fun sample(ch: Int): Float = when (kind) {
        0 -> rng.bipolar() * 0.5f
        1 -> if (ch == 0) pinkL.next() else pinkR.next()
        else -> if (ch == 0) brownL.next() else brownR.next()
    }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            l[i] += lpL.process(sample(0)) * level
            r[i] += lpR.process(sample(1)) * level
        }
    }

    companion object {
        fun colorOf(name: String?): Int = when (name) { "white" -> 0; "brown" -> 2; else -> 1 }
    }
}

/** Soft temple-bell strikes with inharmonic partials. density 0..1. */
class BellLayer(private val sr: Int, private val density: Float, private val level: Float, seed: Int = 11) : Layer() {
    private val rng = Rng(seed)
    private val notes = doubleArrayOf(392.0, 440.0, 523.25, 587.33, 659.25, 784.0)
    private val ratios = doubleArrayOf(1.0, 2.01, 2.76, 4.07)
    private val amps = floatArrayOf(1f, 0.45f, 0.25f, 0.12f)
    private val voices = 4
    private val vf = DoubleArray(voices)
    private val vph = Array(voices) { DoubleArray(4) }
    private val vamp = FloatArray(voices)
    private val vl = FloatArray(voices)
    private val vr = FloatArray(voices)
    private var wait = 0
    private val decay = exp(-1.0 / (sr * 1.7)).toFloat()
    private var nextVoice = 0

    private fun schedule() {
        val mean = (14.0 - 12.0 * density.coerceIn(0f, 1f)).coerceAtLeast(1.5)
        wait = (sr * mean * (0.5 + rng.unit())).toInt()
    }

    private fun strike() {
        val v = nextVoice; nextVoice = (nextVoice + 1) % voices
        val oct = if (rng.unit() < 0.3f) 0.5 else 1.0
        vf[v] = notes[(rng.unit() * notes.size).toInt().coerceIn(0, notes.size - 1)] * oct
        for (p in 0 until 4) vph[v][p] = 0.0
        vamp[v] = 0.35f + 0.25f * rng.unit()
        val pan = rng.unit()
        vl[v] = 1f - 0.7f * pan
        vr[v] = 0.3f + 0.7f * pan
    }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        if (density <= 0f) return
        for (i in 0 until n) {
            if (wait <= 0) { strike(); schedule() } else wait--
            var sl = 0f
            var sr2 = 0f
            for (v in 0 until voices) {
                val a = vamp[v]
                if (a < 0.0002f) continue
                var s = 0f
                for (p in 0 until 4) {
                    vph[v][p] += Dsp.TWO_PI * vf[v] * ratios[p] / sr
                    if (vph[v][p] > Dsp.TWO_PI) vph[v][p] -= Dsp.TWO_PI
                    s += sin(vph[v][p]).toFloat() * amps[p]
                }
                s *= a * 0.35f
                vamp[v] = a * decay
                sl += s * vl[v]
                sr2 += s * vr[v]
            }
            l[i] += sl * level
            r[i] += sr2 * level
        }
    }
}

/** Fixed output scaling so every soundscape sits at a similar loudness. */
class ScaledLayer(private val inner: Layer, private val factor: Float) : Layer() {
    private val tl = FloatArray(4096)
    private val tr = FloatArray(4096)
    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        var off = 0
        while (off < n) {
            val m = minOf(4096, n - off)
            for (i in 0 until m) { tl[i] = 0f; tr[i] = 0f }
            inner.render(tl, tr, m)
            for (i in 0 until m) { l[off + i] += tl[i] * factor; r[off + i] += tr[i] * factor }
            off += m
        }
    }
}

/** Parts rendered one after another into the same buffers. */
class CompositeLayer(private val parts: List<Layer>) : Layer() {
    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (p in parts) p.render(l, r, n)
    }
}

// ------------------------------------------------------------------ nature & ambience primitives

/** Wind: slow gusts modulate a low-passed pink noise. */
class WindLayer(private val sr: Int, private val level: Float, private val tone: Float, private val rustle: Float = 0f, seed: Int = 21) : Layer() {
    private val nl = PinkNoise(seed)
    private val nr = PinkNoise(seed + 1)
    private val lpL = OnePole(sr, 400.0)
    private val lpR = OnePole(sr, 400.0)
    private val hpStateL = OnePole(sr, 2500.0)
    private val hpStateR = OnePole(sr, 2500.0)
    private var pa = 0.0
    private var pb = 1.3
    private val ia = Dsp.TWO_PI * 0.047 / sr
    private val ib = Dsp.TWO_PI * 0.113 / sr
    private var tick = 0
    private var env = 0.5f

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            pa += ia; pb += ib
            if (pa > Dsp.TWO_PI) pa -= Dsp.TWO_PI
            if (pb > Dsp.TWO_PI) pb -= Dsp.TWO_PI
            if ((tick++ and 63) == 0) {
                env = (0.25 + 0.75 * (0.5 + 0.5 * sin(pa)) * (0.55 + 0.45 * sin(pb))).toFloat()
                val c = 220.0 + 900.0 * env * tone
                lpL.setCutoff(c); lpR.setCutoff(c * 1.07)
            }
            val xl = nl.next(); val xr = nr.next()
            var ol = lpL.process(xl) * 2.2f * env
            var or = lpR.process(xr) * 2.2f * env
            if (rustle > 0f) {
                // leaf rustle = high-passed noise that follows the gusts
                ol += (xl - hpStateL.process(xl)) * rustle * env * env
                or += (xr - hpStateR.process(xr)) * rustle * env * env
            }
            l[i] += ol * level
            r[i] += or * level
        }
    }
}

/** Rain: steady hiss plus random droplet bursts. */
class RainLayer(private val sr: Int, private val level: Float, intensity: Float, seed: Int = 33) : Layer() {
    private val rl = Rng(seed)
    private val rr = Rng(seed + 9)
    private val lpL = OnePole(sr, 6500.0)
    private val lpR = OnePole(sr, 6500.0)
    private val hpL = OnePole(sr, 900.0)
    private val hpR = OnePole(sr, 900.0)
    private val dropProb = (40.0 + 260.0 * intensity.coerceIn(0f, 1f)) / sr
    private val hiss = 0.22f + 0.3f * intensity.coerceIn(0f, 1f)
    private var dl = 0f
    private var dr = 0f

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            if (rl.unit() < dropProb) dl = maxOf(dl, rl.unit() * rl.unit() * 1.4f)
            if (rr.unit() < dropProb) dr = maxOf(dr, rr.unit() * rr.unit() * 1.4f)
            dl *= 0.9962f; dr *= 0.9962f
            val wl = rl.bipolar(); val wr = rr.bipolar()
            val bl = lpL.process(wl - hpL.process(wl))
            val br = lpR.process(wr - hpR.process(wr))
            l[i] += (bl * hiss + wl * dl * 0.35f) * level
            r[i] += (br * hiss + wr * dr * 0.35f) * level
        }
    }
}

/** Ocean: slow swells of filtered noise, left/right out of phase. */
class OceanLayer(private val sr: Int, private val level: Float, private val periodSec: Double = 10.5, seed: Int = 41) : Layer() {
    private val nl = PinkNoise(seed)
    private val nr = PinkNoise(seed + 5)
    private val bl = BrownNoise(seed + 7)
    private val lpL = OnePole(sr, 500.0)
    private val lpR = OnePole(sr, 500.0)
    private var phL = 0.0
    private var phR = 0.9
    private val inc = Dsp.TWO_PI / (periodSec * sr)
    private var tick = 0
    private var envL = 0f
    private var envR = 0f

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            phL += inc; phR += inc * 1.03
            if (phL > Dsp.TWO_PI) phL -= Dsp.TWO_PI
            if (phR > Dsp.TWO_PI) phR -= Dsp.TWO_PI
            if ((tick++ and 31) == 0) {
                val a = 0.5 + 0.5 * sin(phL)
                val b = 0.5 + 0.5 * sin(phR)
                envL = (0.12 + 0.88 * a * a).toFloat()
                envR = (0.12 + 0.88 * b * b).toFloat()
                lpL.setCutoff(260.0 + 2600.0 * envL)
                lpR.setCutoff(260.0 + 2600.0 * envR)
            }
            val rumble = bl.next() * 0.35f
            l[i] += (lpL.process(nl.next()) * 3f * envL + rumble) * level
            r[i] += (lpR.process(nr.next()) * 3f * envR + rumble) * level
        }
    }
}

/** Flowing water: band-limited noise with random bubbles. kind: 0 stream, 1 river, 2 waterfall. */
class WaterLayer(private val sr: Int, private val kind: Int, private val level: Float, seed: Int = 51) : Layer() {
    private val rl = Rng(seed)
    private val rr = Rng(seed + 3)
    private val hi = if (kind == 0) 3800.0 else if (kind == 1) 2800.0 else 5200.0
    private val lo = if (kind == 0) 700.0 else if (kind == 1) 320.0 else 90.0
    private val lpL = OnePole(sr, hi)
    private val lpR = OnePole(sr, hi)
    private val hpL = OnePole(sr, lo)
    private val hpR = OnePole(sr, lo)
    private val rumble = BrownNoise(seed + 11)
    private val bubbleProb = (if (kind == 0) 22.0 else if (kind == 1) 9.0 else 0.0) / sr
    private val bf = DoubleArray(2)
    private val bph = DoubleArray(2)
    private val bamp = FloatArray(2)
    private var tick = 0
    private var wob = 1f
    private var wobPh = 0.0

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            if ((tick++ and 255) == 0) { wobPh += 0.35; wob = (0.85 + 0.15 * sin(wobPh)).toFloat() }
            val wl = rl.bipolar(); val wr = rr.bipolar()
            var ol = lpL.process(wl) - hpL.process(wl)
            var or = lpR.process(wr) - hpR.process(wr)
            ol *= (if (kind == 2) 1.5f else 1.0f) * wob
            or *= (if (kind == 2) 1.5f else 1.0f) * wob
            if (kind == 2) { val b = rumble.next() * 0.6f; ol += b; or += b }
            for (c in 0 until 2) {
                if (bubbleProb > 0.0 && rl.unit() < bubbleProb && bamp[c] < 0.02f) {
                    bf[c] = 700.0 + 1700.0 * rl.unit(); bamp[c] = 0.25f + 0.25f * rl.unit()
                }
                if (bamp[c] > 0.001f) {
                    bf[c] *= 1.00035
                    bph[c] += Dsp.TWO_PI * bf[c] / sr
                    if (bph[c] > Dsp.TWO_PI) bph[c] -= Dsp.TWO_PI
                    val s = sin(bph[c]).toFloat() * bamp[c] * 0.5f
                    bamp[c] *= 0.9988f
                    if (c == 0) ol += s else or += s
                }
            }
            l[i] += ol * level
            r[i] += or * level
        }
    }
}

/** Birds: random multi-note chirps panned across the stereo field. */
class BirdLayer(private val sr: Int, private val level: Float, rate: Float, seed: Int = 61) : Layer() {
    private val rng = Rng(seed)
    private val eventProb = (0.25 + 0.9 * rate.coerceIn(0f, 1f)) / sr
    private var notesLeft = 0
    private var noteSamples = 0
    private var noteLen = 1
    private var gap = 0
    private var f0 = 3000.0
    private var f1 = 3500.0
    private var ph = 0.0
    private var vib = 0.0
    private var gl = 0.5f
    private var gr = 0.5f

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            if (notesLeft == 0 && noteSamples == 0) {
                if (rng.unit() < eventProb) {
                    notesLeft = 1 + (rng.unit() * 5).toInt()
                    val pan = rng.unit()
                    gl = 1f - 0.8f * pan; gr = 0.2f + 0.8f * pan
                    f0 = 2200.0 + 2800.0 * rng.unit()
                }
            }
            if (noteSamples == 0 && notesLeft > 0) {
                if (gap > 0) gap-- else {
                    noteLen = (sr * (0.06 + 0.12 * rng.unit())).toInt().coerceAtLeast(64)
                    noteSamples = noteLen
                    f1 = f0 * (0.8 + 0.5 * rng.unit())
                    notesLeft--
                    gap = (sr * (0.03 + 0.08 * rng.unit())).toInt()
                }
            }
            if (noteSamples > 0) {
                val t = 1.0 - noteSamples.toDouble() / noteLen
                vib += Dsp.TWO_PI * 38.0 / sr
                if (vib > Dsp.TWO_PI) vib -= Dsp.TWO_PI
                val f = (f0 + (f1 - f0) * t) * (1.0 + 0.012 * sin(vib))
                ph += Dsp.TWO_PI * f / sr
                if (ph > Dsp.TWO_PI) ph -= Dsp.TWO_PI
                val env = sin(PI * t).toFloat()
                val s = sin(ph).toFloat() * env * env * 0.5f
                l[i] += s * gl * level
                r[i] += s * gr * level
                noteSamples--
            }
        }
    }
}

/** Crickets: several voices with chirp groups of rapid pulses. */
class CricketLayer(private val sr: Int, private val level: Float, voiceCount: Int, seed: Int = 71) : Layer() {
    private val rng = Rng(seed)
    private val n = voiceCount.coerceIn(1, 8)
    private val freq = DoubleArray(n) { 4100.0 + 1100.0 * rng.unit() }
    private val ph = DoubleArray(n)
    private val chirpPh = DoubleArray(n) { rng.unit().toDouble() }
    private val chirpInc = DoubleArray(n) { (0.75 + 0.6 * rng.unit()) / sr }
    private val pulsePh = DoubleArray(n)
    private val pulseInc = DoubleArray(n) { (24.0 + 10.0 * rng.unit()) / sr }
    private val panL = FloatArray(n)
    private val panR = FloatArray(n)

    init {
        for (v in 0 until n) { val p = rng.unit(); panL[v] = 1f - 0.8f * p; panR[v] = 0.2f + 0.8f * p }
    }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            var sl = 0f
            var sr2 = 0f
            for (v in 0 until this.n) {
                chirpPh[v] += chirpInc[v]; if (chirpPh[v] >= 1.0) chirpPh[v] -= 1.0
                if (chirpPh[v] < 0.22) {
                    pulsePh[v] += pulseInc[v]; if (pulsePh[v] >= 1.0) pulsePh[v] -= 1.0
                    val p = 0.5 * (1.0 - cos(Dsp.TWO_PI * pulsePh[v]))
                    val edge = sin(PI * chirpPh[v] / 0.22)
                    ph[v] += Dsp.TWO_PI * freq[v] / sr
                    if (ph[v] > Dsp.TWO_PI) ph[v] -= Dsp.TWO_PI
                    val s = (sin(ph[v]) * p * edge).toFloat() * 0.12f
                    sl += s * panL[v]; sr2 += s * panR[v]
                }
            }
            l[i] += sl * level
            r[i] += sr2 * level
        }
    }
}

/** Distant frog croaks for marshland. */
class FrogLayer(private val sr: Int, private val level: Float, seed: Int = 81) : Layer() {
    private val rng = Rng(seed)
    private var left = 0
    private var total = 1
    private var wait = (sr * 2.0).toInt()
    private var f = 200.0
    private var ph = 0.0
    private var pulse = 0.0
    private var gl = 0.5f
    private var gr = 0.5f

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            if (left == 0) {
                if (wait > 0) wait-- else {
                    total = (sr * (0.35 + 0.35 * rng.unit())).toInt(); left = total
                    f = 150.0 + 120.0 * rng.unit()
                    wait = (sr * (2.5 + 6.0 * rng.unit())).toInt()
                    val p = rng.unit(); gl = 1f - 0.8f * p; gr = 0.2f + 0.8f * p
                }
                continue
            }
            val t = 1.0 - left.toDouble() / total
            pulse += Dsp.TWO_PI * 17.0 / sr
            if (pulse > Dsp.TWO_PI) pulse -= Dsp.TWO_PI
            ph += Dsp.TWO_PI * (f * (1.0 + 0.2 * t)) / sr
            if (ph > Dsp.TWO_PI) ph -= Dsp.TWO_PI
            val env = (sin(PI * t) * (0.5 + 0.5 * sin(pulse))).toFloat()
            val s = (sin(ph) + 0.4 * sin(2 * ph)).toFloat() * env * 0.25f
            l[i] += s * gl * level
            r[i] += s * gr * level
            left--
        }
    }
}

/** Night owl: soft hoot sequences. */
class OwlLayer(private val sr: Int, private val level: Float, seed: Int = 91) : Layer() {
    private val rng = Rng(seed)
    private var wait = (sr * 3.0).toInt()
    private var hoots = 0
    private var left = 0
    private var total = 1
    private var gapLeft = 0
    private var ph = 0.0
    private var f = 340.0
    private var gl = 0.5f
    private var gr = 0.5f

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            if (left == 0) {
                if (hoots == 0) {
                    if (wait > 0) { wait--; continue }
                    hoots = 2 + (rng.unit() * 3).toInt()
                    f = 300.0 + 80.0 * rng.unit()
                    val p = rng.unit(); gl = 1f - 0.8f * p; gr = 0.2f + 0.8f * p
                    wait = (sr * (7.0 + 8.0 * rng.unit())).toInt()
                }
                if (gapLeft > 0) { gapLeft--; continue }
                total = (sr * 0.38).toInt(); left = total; hoots--
                gapLeft = (sr * 0.22).toInt()
                continue
            }
            val t = 1.0 - left.toDouble() / total
            ph += Dsp.TWO_PI * f * (1.0 - 0.07 * t) / sr
            if (ph > Dsp.TWO_PI) ph -= Dsp.TWO_PI
            val env = (sin(PI * t).toDouble().pow(1.5)).toFloat()
            val s = (sin(ph) + 0.3 * sin(2 * ph)).toFloat() * env * 0.35f
            l[i] += s * gl * level
            r[i] += s * gr * level
            left--
        }
    }
}

/** Slow evolving harmonic drone (space / cosmic). */
class DroneLayer(private val sr: Int, root: Double, private val level: Float, private val harmonics: Int = 6) : Layer() {
    private val h = harmonics.coerceIn(1, 10)
    private val freq = DoubleArray(h) { root * (it + 1) * (1.0 + 0.0015 * ((it % 3) - 1)) }
    private val ph = DoubleArray(h)
    private val lfo = DoubleArray(h) { it * 2.1 }
    private val lfoInc = DoubleArray(h) { Dsp.TWO_PI / ((22.0 + 9.0 * it) * sr) }
    private val inc = Dsp.TWO_PI / sr

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            var sl = 0f
            var sr2 = 0f
            for (k in 0 until h) {
                ph[k] += inc * freq[k]; if (ph[k] > Dsp.TWO_PI) ph[k] -= Dsp.TWO_PI
                lfo[k] += lfoInc[k]; if (lfo[k] > Dsp.TWO_PI) lfo[k] -= Dsp.TWO_PI
                val amp = (0.55 + 0.45 * sin(lfo[k])).toFloat() / (k + 1)
                val s = sin(ph[k]).toFloat() * amp
                if (k % 2 == 0) { sl += s; sr2 += s * 0.55f } else { sr2 += s; sl += s * 0.55f }
            }
            l[i] += sl * level * 0.9f
            r[i] += sr2 * level * 0.9f
        }
    }
}

object ScapeFactory {
    /** Builds a soundscape from its kind. intensity/tone are 0..1. */
    fun build(kind: String, intensity: Float, tone: Float, sr: Int, seed: Int = 5): Layer {
        val factor = when (kind) {
            "ocean" -> 0.28f; "wind" -> 0.45f; "trees" -> 0.6f; "waterfall" -> 0.5f; "forest" -> 0.8f
            "crickets" -> 4f; "birds" -> 2f; "owl" -> 3f; "farm" -> 0.9f; "meadow" -> 0.85f; "marsh" -> 3f
            "space" -> 0.5f; "drone" -> 0.35f; "noise" -> 0.5f; else -> 1f
        }
        return ScaledLayer(buildRaw(kind, intensity, tone, sr, seed), factor)
    }

    private fun buildRaw(kind: String, intensity: Float, tone: Float, sr: Int, seed: Int): Layer {
        val i = intensity.coerceIn(0f, 1f)
        val t = tone.coerceIn(0f, 1f)
        return when (kind) {
            "rain" -> RainLayer(sr, 0.9f, i, seed)
            "ocean" -> CompositeLayer(listOf(OceanLayer(sr, 0.8f, 10.5, seed)))
            "wind" -> WindLayer(sr, 0.8f, t, 0f, seed)
            "trees" -> CompositeLayer(listOf(WindLayer(sr, 0.6f, t, 0.35f, seed), BirdLayer(sr, 0.12f, 0.2f, seed + 3)))
            "river" -> CompositeLayer(listOf(WaterLayer(sr, 1, 0.8f, seed)))
            "stream" -> WaterLayer(sr, 0, 0.7f, seed)
            "waterfall" -> WaterLayer(sr, 2, 0.7f, seed)
            "forest" -> CompositeLayer(listOf(WindLayer(sr, 0.45f, t, 0.25f, seed), BirdLayer(sr, 0.22f, 0.35f, seed + 3), NoiseLayer(sr, 2, 350.0, 0.08f, seed + 4)))
            "crickets" -> CricketLayer(sr, 1.0f, 3 + (i * 4).toInt(), seed)
            "birds" -> BirdLayer(sr, 0.9f, i, seed)
            "owl" -> CompositeLayer(listOf(OwlLayer(sr, 0.8f, seed), NoiseLayer(sr, 1, 600.0, 0.04f, seed + 1), CricketLayer(sr, 0.35f, 2, seed + 2)))
            "farm" -> CompositeLayer(listOf(WindLayer(sr, 0.35f, t, 0.1f, seed), BirdLayer(sr, 0.25f, 0.3f, seed + 3), CricketLayer(sr, 0.18f, 2, seed + 4)))
            "meadow" -> CompositeLayer(listOf(WindLayer(sr, 0.4f, t, 0.15f, seed), BirdLayer(sr, 0.2f, 0.4f, seed + 3), CricketLayer(sr, 0.2f, 3, seed + 4)))
            "marsh" -> CompositeLayer(listOf(CricketLayer(sr, 0.85f, 7, seed), FrogLayer(sr, 0.8f, seed + 1), WaterLayer(sr, 0, 0.1f, seed + 2)))
            "space" -> CompositeLayer(listOf(DroneLayer(sr, 55.0, 0.55f, 5), NoiseLayer(sr, 2, 260.0, 0.14f, seed + 1), WindLayer(sr, 0.15f, 0.2f, 0f, seed + 2)))
            "drone" -> DroneLayer(sr, 55.0, 0.8f, 8)
            "noise" -> NoiseLayer(sr, 1, 9000.0, 0.7f, seed)
            else -> NoiseLayer(sr, 1, 3000.0, 0.4f, seed)
        }
    }
}
