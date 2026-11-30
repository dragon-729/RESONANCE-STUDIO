package com.dragon729.resonance.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.exp

/** One mixable layer: generator + user controls. */
class LayerSlot(val id: String, val layer: Layer) {
    @Volatile var gain = 0.8f
    @Volatile var muted = false
    @Volatile var paused = false
    /** When false the layer plays once for [maxSeconds] and then fades out. */
    @Volatile var loop = true
    @Volatile var maxSeconds = 0.0
    internal var cur = 0f
    internal var framesPlayed = 0L
    val finished: Boolean get() = !loop && maxSeconds > 0.0 && cur <= 0.0005f && endedFlag
    @Volatile internal var endedFlag = false
}

/**
 * Real-time stereo synth engine. Renders float blocks on a dedicated thread and streams 16-bit PCM
 * into an [AudioTrack]. When paused the thread parks (no CPU wake-ups) to save battery.
 */
class AudioEngine(val sampleRate: Int = 44100) {
    private val slots = CopyOnWriteArrayList<LayerSlot>()
    private val block = 1024
    private val mixL = FloatArray(block)
    private val mixR = FloatArray(block)
    private val tmpL = FloatArray(block)
    private val tmpR = FloatArray(block)
    private val pcm = ShortArray(block * 2)

    @Volatile var userVolume = 0.8f
    @Volatile var duck = 1f
    @Volatile private var wantPlay = false
    @Volatile private var alive = true
    @Volatile private var fadeTarget = 0f
    @Volatile private var fadeStep = 1f / (sampleRate * 0.5f)
    private var fade = 0f
    private var vol = 0f

    private val lock = Object()
    private var thread: Thread? = null
    private var track: AudioTrack? = null

    /** Called (from the audio thread) after a fade-out finished and the engine parked. */
    @Volatile var onParked: (() -> Unit)? = null
    @Volatile var onError: ((String) -> Unit)? = null

    // visualisation taps (real output)
    private val waveSize = 512
    private val wave = FloatArray(waveSize)
    @Volatile private var wavePos = 0
    private val fftSize = 512
    private val fft = Fft(fftSize)
    private val fre = FloatArray(fftSize)
    private val fim = FloatArray(fftSize)
    private val ring = FloatArray(fftSize)
    private var ringPos = 0
    private var fftCounter = 0
    val bands = 32
    @Volatile private var spectrum = FloatArray(bands)
    @Volatile var peakL = 0f
        private set
    @Volatile var peakR = 0f
        private set
    @Volatile var rms = 0f
        private set

    val isPlaying: Boolean get() = wantPlay
    val layerSlots: List<LayerSlot> get() = slots

    fun addLayer(slot: LayerSlot) { slots.add(slot) }
    fun removeLayer(id: String) { slots.removeAll { it.id == id } }
    fun clearLayers() { slots.clear() }
    fun slot(id: String): LayerSlot? = slots.firstOrNull { it.id == id }

    @Synchronized
    private fun ensureThread() {
        if (thread != null) return
        thread = Thread({ loop() }, "resonance-audio").also {
            it.priority = Thread.MAX_PRIORITY
            it.isDaemon = true
            it.start()
        }
    }

    private fun createTrack(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val bufBytes = maxOf(minBuf * 2, block * 2 * 2 * 4)
        val b = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
        return b.build()
    }

    /** Start (or resume) playback with a fade-in. */
    fun play(fadeInMs: Int = 800) {
        synchronized(lock) {
            fadeStep = 1f / (sampleRate * (fadeInMs.coerceAtLeast(10) / 1000f))
            fadeTarget = 1f
            wantPlay = true
            ensureThread()
            lock.notifyAll()
        }
    }

    /** Fade out then park the thread. */
    fun pause(fadeOutMs: Int = 600) {
        synchronized(lock) {
            if (!wantPlay) return
            fadeStep = 1f / (sampleRate * (fadeOutMs.coerceAtLeast(10) / 1000f))
            fadeTarget = 0f
            wantPlay = false
            lock.notifyAll()
        }
    }

    fun release() {
        alive = false
        synchronized(lock) { wantPlay = false; lock.notifyAll() }
        try { thread?.join(1500) } catch (_: InterruptedException) { }
        thread = null
    }

    private fun loop() {
        var t: AudioTrack? = null
        try {
            t = createTrack()
            track = t
            t.play()
            while (alive) {
                if (!wantPlay && fade <= 0.0005f) {
                    // parked: silence the device and sleep until play() is called
                    try { t.pause(); t.flush() } catch (_: IllegalStateException) { }
                    fade = 0f
                    onParked?.invoke()
                    synchronized(lock) { while (!wantPlay && alive) lock.wait() }
                    if (!alive) break
                    t.play()
                    continue
                }
                renderBlock()
                var off = 0
                while (off < block * 2 && alive) {
                    val w = t.write(pcm, off, block * 2 - off)
                    if (w < 0) { onError?.invoke("Audio output error ($w)"); alive = false; break }
                    off += w
                }
            }
        } catch (e: Exception) {
            onError?.invoke(e.message ?: "Audio engine failure")
        } finally {
            try { t?.stop() } catch (_: Exception) { }
            try { t?.release() } catch (_: Exception) { }
            track = null
        }
    }

    private fun renderBlock() {
        for (i in 0 until block) { mixL[i] = 0f; mixR[i] = 0f }
        for (s in slots) {
            val target = if (s.muted || s.paused || s.endedFlag) 0f else s.gain
            if (target <= 0f && s.cur <= 0.0005f) { s.cur = 0f; continue }
            for (i in 0 until block) { tmpL[i] = 0f; tmpR[i] = 0f }
            s.layer.render(tmpL, tmpR, block)
            // per-layer gain smoothing (no zipper noise on mute / volume changes)
            var g = s.cur
            val k = 1f - exp(-1.0 / (sampleRate * 0.04)).toFloat()
            for (i in 0 until block) {
                g += (target - g) * k
                mixL[i] += tmpL[i] * g
                mixR[i] += tmpR[i] * g
            }
            s.cur = g
            s.framesPlayed += block
            if (!s.loop && s.maxSeconds > 0.0 && s.framesPlayed / sampleRate.toDouble() >= s.maxSeconds) s.endedFlag = true
        }
        var pl = 0f
        var pr = 0f
        var sumSq = 0.0
        val master = userVolume * userVolume * duck
        val kv = 1f - exp(-1.0 / (sampleRate * 0.03)).toFloat()
        var seed = (fftCounter * 2654435761L).toInt() or 1
        for (i in 0 until block) {
            // fade ramp (linear in gain) and smoothed master volume
            if (fade < fadeTarget) { fade += fadeStep; if (fade > fadeTarget) fade = fadeTarget }
            else if (fade > fadeTarget) { fade -= fadeStep; if (fade < fadeTarget) fade = fadeTarget }
            vol += (master - vol) * kv
            val gain = vol * fade
            val l = Dsp.softClip(mixL[i] * gain)
            val r = Dsp.softClip(mixR[i] * gain)
            // TPDF dither (±1 LSB) keeps quiet fades free from quantisation grit
            seed = seed * 1664525 + 1013904223
            val d1 = (seed ushr 16) / 65536f
            seed = seed * 1664525 + 1013904223
            val d2 = (seed ushr 16) / 65536f
            val dither = (d1 - d2) / 32768f
            pcm[i * 2] = ((l + dither).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            pcm[i * 2 + 1] = ((r + dither).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            val al = if (l < 0) -l else l
            val ar = if (r < 0) -r else r
            if (al > pl) pl = al
            if (ar > pr) pr = ar
            val m = (l + r) * 0.5f
            sumSq += m * m
            ring[ringPos] = m
            ringPos = (ringPos + 1) and (fftSize - 1)
            if ((i and 1) == 0) { wave[wavePos] = m; wavePos = (wavePos + 1) and (waveSize - 1) }
        }
        peakL = pl; peakR = pr
        rms = Math.sqrt(sumSq / block).toFloat()
        if (++fftCounter % 2 == 0) computeSpectrum()
    }

    private fun computeSpectrum() {
        for (i in 0 until fftSize) {
            val w = (0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / fftSize)).toFloat()
            fre[i] = ring[(ringPos + i) and (fftSize - 1)] * w
            fim[i] = 0f
        }
        fft.transform(fre, fim)
        val out = FloatArray(bands)
        val binHz = sampleRate.toDouble() / fftSize
        val lo = 40.0
        val hi = 9000.0
        for (b in 0 until bands) {
            val f0 = lo * Math.pow(hi / lo, b.toDouble() / bands)
            val f1 = lo * Math.pow(hi / lo, (b + 1.0) / bands)
            var i0 = (f0 / binHz).toInt().coerceIn(1, fftSize / 2 - 1)
            var i1 = (f1 / binHz).toInt().coerceIn(i0, fftSize / 2 - 1)
            var mx = 0f
            for (k in i0..i1) {
                val mag = Math.sqrt((fre[k] * fre[k] + fim[k] * fim[k]).toDouble()).toFloat() * 4f / fftSize
                if (mag > mx) mx = mag
            }
            out[b] = Fft.toDisplay(mx)
        }
        spectrum = out
    }

    /** Copies the latest output waveform (oldest → newest). */
    fun readWave(dst: FloatArray) {
        val start = wavePos
        for (i in dst.indices) dst[i] = wave[(start + (i * waveSize / dst.size)) and (waveSize - 1)]
    }

    fun readSpectrum(dst: FloatArray) {
        val s = spectrum
        for (i in dst.indices) dst[i] = if (i < s.size) s[i] else 0f
    }

    /** Offline render used by unit tests (no AudioTrack): mixes layers exactly as playback does. */
    fun renderOffline(frames: Int, outL: FloatArray, outR: FloatArray) {
        var done = 0
        while (done < frames) {
            val n = minOf(block, frames - done)
            for (i in 0 until n) { mixL[i] = 0f; mixR[i] = 0f }
            for (s in slots) {
                for (i in 0 until n) { tmpL[i] = 0f; tmpR[i] = 0f }
                s.layer.render(tmpL, tmpR, n)
                val g = if (s.muted || s.paused) 0f else s.gain
                for (i in 0 until n) { mixL[i] += tmpL[i] * g; mixR[i] += tmpR[i] * g }
            }
            for (i in 0 until n) {
                outL[done + i] = Dsp.softClip(mixL[i] * userVolume)
                outR[done + i] = Dsp.softClip(mixR[i] * userVolume)
            }
            done += n
        }
    }
}
