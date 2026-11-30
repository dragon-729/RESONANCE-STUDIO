package com.dragon729.resonance.audio

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.dragon729.resonance.Notifier
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Backend
import com.dragon729.resonance.data.Bands
import com.dragon729.resonance.data.Catalog
import com.dragon729.resonance.data.Journey
import com.dragon729.resonance.data.Prefs
import com.dragon729.resonance.data.Scape
import com.dragon729.resonance.data.SessionRec
import com.dragon729.resonance.data.Stage
import com.dragon729.resonance.data.Track
import com.dragon729.resonance.data.UserData
import com.dragon729.resonance.data.newId
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

enum class Source { NONE, FREQUENCY, TRACK, SOUNDSCAPE, MIX, JOURNEY }

/** One row in the live mixer. */
class MixLayer(val slot: LayerSlot, val kind: String, val refId: String?, var label: String)

/**
 * Single source of truth for playback. Owns the synth engine, sleep timer, journeys, queue and
 * listening-session tracking. UI listens via [Listener]; the foreground service mirrors its state.
 */
object Player {
    interface Listener { fun onPlayerChanged() }

    private lateinit var app: Context
    lateinit var engine: AudioEngine
        private set
    private val main = Handler(Looper.getMainLooper())
    val listeners = CopyOnWriteArrayList<Listener>()
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var resumeOnFocusGain = false
    private var transitionToken = 0

    // ---- observable state
    var source = Source.NONE
        private set
    var title = ""
        private set
    var subtitle = ""
        private set
    var currentTrack: Track? = null
        private set
    var currentScape: Scape? = null
        private set
    var currentJourney: Journey? = null
        private set
    var stageIndex = 0
        private set
    var stageElapsedMs = 0L
        private set
    var elapsedMs = 0L
        private set
    var repeat = false
    val queue = ArrayList<String>()   // track ids
    val mixLayers = CopyOnWriteArrayList<MixLayer>()
    var errorMessage: String? = null
        private set

    // studio (dial) settings
    var beat = 10.0
        private set
    var carrier = 200.0
        private set
    var toneMode = ToneMode.BINAURAL
        private set
    var volume = 0.8f
        private set

    // sleep timer
    private var timerEndAt = 0L
    var timerTotalMs = 0L
        private set

    val isPlaying: Boolean get() = if (::engine.isInitialized) engine.isPlaying else false
    val hasSession: Boolean get() = source != Source.NONE
    val toneSlot: LayerSlot? get() = mixLayers.firstOrNull { it.kind == "tone" }?.slot

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        volume = Prefs.float("volume", 0.8f)
        beat = Prefs.str("studio_beat", "10.0").toDoubleOrNull() ?: 10.0
        carrier = Prefs.str("studio_carrier", "200.0").toDoubleOrNull() ?: 200.0
        toneMode = ToneMode.of(Prefs.str("studio_mode", "binaural"))
        engine = AudioEngine(Prefs.int("quality", 44100).let { if (it == 48000) 48000 else 44100 })
        engine.userVolume = volume
        engine.onParked = { main.post { onEngineParked() } }
        engine.onError = { msg -> main.post { errorMessage = msg; notifyChanged() } }
    }

    private fun notifyChanged() { for (l in listeners) try { l.onPlayerChanged() } catch (_: Exception) { } }

    // ------------------------------------------------------------------ studio dial

    fun setBeat(hz: Double) {
        beat = hz.coerceIn(Bands.MIN_HZ, Bands.MAX_HZ)
        Prefs.putStr("studio_beat", beat.toString())
        if (source == Source.FREQUENCY || source == Source.MIX || source == Source.TRACK) toneSlot?.let { (it.layer as ToneLayer).targetBeat = beat }
        notifyChanged()
    }

    fun setCarrier(hz: Double) {
        carrier = hz.coerceIn(100.0, 500.0)
        Prefs.putStr("studio_carrier", carrier.toString())
        toneSlot?.let { (it.layer as ToneLayer).targetCarrier = carrier }
        notifyChanged()
    }

    fun setToneMode(m: ToneMode) {
        toneMode = m
        Prefs.putStr("studio_mode", m.id)
        toneSlot?.let { (it.layer as ToneLayer).mode = m }
        notifyChanged()
    }

    fun setVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
        Prefs.putFloat("volume", volume)
        if (::engine.isInitialized) engine.userVolume = volume
        stream?.let { try { it.setVolume(volume, volume) } catch (_: Exception) { } }
        notifyChanged()
    }

    // ------------------------------------------------------------------ session builders

    private fun newTone(): MixLayer {
        val t = ToneLayer(engine.sampleRate)
        t.mode = toneMode
        t.snapTo(carrier, beat)
        val s = LayerSlot("tone", t); s.gain = 1f
        return MixLayer(s, "tone", null, "Binaural tone")
    }

    private fun resetLayers() {
        engine.clearLayers(); mixLayers.clear(); releaseStream()
    }

    private fun addLayer(l: MixLayer) { mixLayers.add(l); engine.addLayer(l.slot) }

    fun startFrequency() = transition {
        finishSession(false)
        resetLayers()
        addLayer(newTone())
        setSource(Source.FREQUENCY, "Custom frequency", Bands.of(beat).let { "${it.name} · ${it.tagline}" })
    }

    fun startTrack(t: Track) = transition {
        finishSession(false)
        resetLayers()
        val spec = Recipes.toneSpec(t.recipe)
        if (t.recipe != null) {
            beat = spec.beat; carrier = spec.carrier; toneMode = spec.mode
            val tone = Recipes.tone(engine.sampleRate, spec)
            val ts = LayerSlot("tone", tone); ts.gain = 1f
            addLayer(MixLayer(ts, "tone", null, "${spec.mode.label} tone"))
            Recipes.music(engine.sampleRate, t.recipe, t.id.hashCode())?.let {
                val ms = LayerSlot("music", it); ms.gain = 0.9f
                addLayer(MixLayer(ms, "music", t.id, "Music & ambience"))
            }
            for ((sid, g) in Recipes.scapeRefs(t.recipe)) {
                val sc = Catalog.data.scape(sid)
                val layer = Recipes.scape(engine.sampleRate, sc?.recipe, sid, sid.hashCode())
                val ss = LayerSlot("scape:$sid", layer); ss.gain = (g * 2.2f).coerceIn(0.1f, 1f)
                addLayer(MixLayer(ss, "scape", sid, sc?.title ?: sid))
            }
        }
        if (t.audioUrl != null) startStream(t.audioUrl)
        currentTrack = t
        UserData.addRecent("track", t.id)
        setSource(Source.TRACK, t.title, t.description)
    }

    fun startScape(s: Scape) = transition {
        finishSession(false)
        resetLayers()
        addScapeLayer(s)
        if (s.audioUrl != null && s.recipe == null) startStream(s.audioUrl)
        currentScape = s
        setSource(Source.SOUNDSCAPE, s.title, s.description)
    }

    private fun addScapeLayer(s: Scape): MixLayer {
        val layer = Recipes.scape(engine.sampleRate, s.recipe, s.id, s.id.hashCode())
        val slot = LayerSlot("scape:${s.id}", layer); slot.gain = 0.8f
        val ml = MixLayer(slot, "scape", s.id, s.title)
        addLayer(ml)
        return ml
    }

    /** Adds a soundscape to whatever is playing (mix). Starts a mix session when nothing plays. */
    fun addToMix(s: Scape) {
        if (mixLayers.any { it.slot.id == "scape:${s.id}" }) return
        if (!hasSession || source == Source.JOURNEY) {
            transition {
                finishSession(false); resetLayers(); addScapeLayer(s); setSource(Source.MIX, "Custom mix", s.title)
            }
            return
        }
        addScapeLayer(s)
        if (source == Source.SOUNDSCAPE || source == Source.FREQUENCY || source == Source.TRACK) {
            source = Source.MIX; title = "Custom mix"; subtitle = "${mixLayers.size} layers"
        }
        notifyChanged()
        Notifier.updatePlayback(app)
    }

    fun addToneToMix() {
        if (mixLayers.any { it.kind == "tone" }) return
        addLayer(newTone())
        if (!hasSession) { source = Source.MIX; title = "Custom mix"; subtitle = "Binaural tone" }
        notifyChanged()
    }

    fun addTrackMusicToMix(t: Track) {
        if (mixLayers.any { it.slot.id == "music:${t.id}" }) return
        val layer = Recipes.music(engine.sampleRate, t.recipe, t.id.hashCode()) ?: return
        val slot = LayerSlot("music:${t.id}", layer); slot.gain = 0.9f
        addLayer(MixLayer(slot, "music", t.id, t.title))
        if (!hasSession) { source = Source.MIX; title = "Custom mix"; subtitle = t.title }
        notifyChanged()
    }

    fun removeLayer(ml: MixLayer) {
        engine.removeLayer(ml.slot.id); mixLayers.remove(ml)
        if (mixLayers.isEmpty() && stream == null) stop() else notifyChanged()
    }

    fun layerChanged() = notifyChanged()

    /** Replays a saved mix (JSON array of layer descriptors). */
    fun startMix(name: String, layers: JSONArray) = transition {
        finishSession(false)
        resetLayers()
        for (i in 0 until layers.length()) {
            val o = layers.optJSONObject(i) ?: continue
            val kind = o.optString("kind")
            val ref = o.optString("refId")
            val ml: MixLayer? = when (kind) {
                "tone" -> {
                    beat = o.optDouble("beat", beat); carrier = o.optDouble("carrier", carrier); toneMode = ToneMode.of(o.optString("mode"))
                    newTone()
                }
                "scape" -> Catalog.data.scape(ref)?.let { addScapeLayer(it).also { m -> mixLayers.remove(m); engine.removeLayer(m.slot.id) } }
                "music" -> Catalog.data.track(ref)?.let { t ->
                    Recipes.music(engine.sampleRate, t.recipe, t.id.hashCode())?.let {
                        MixLayer(LayerSlot("music:${t.id}", it), "music", t.id, t.title)
                    }
                }
                else -> null
            }
            if (ml != null) {
                ml.slot.gain = o.optDouble("gain", 0.8).toFloat()
                ml.slot.muted = o.optBoolean("muted", false)
                ml.slot.loop = o.optBoolean("loop", true)
                addLayer(ml)
            }
        }
        setSource(Source.MIX, name, "${mixLayers.size} layers")
    }

    fun describeMix(): JSONArray {
        val a = JSONArray()
        for (l in mixLayers) {
            val o = JSONObject().put("kind", l.kind).put("refId", l.refId ?: JSONObject.NULL).put("gain", l.slot.gain.toDouble())
                .put("muted", l.slot.muted).put("loop", l.slot.loop)
            if (l.kind == "tone") o.put("beat", beat).put("carrier", carrier).put("mode", toneMode.id)
            a.put(o)
        }
        return a
    }

    fun startJourney(j: Journey) = transition {
        finishSession(false)
        resetLayers()
        addLayer(newTone().also { it.slot.gain = 1f; (it.slot.layer as ToneLayer).glideSeconds = 2.5 })
        currentJourney = j
        stageIndex = 0; stageElapsedMs = 0
        setSource(Source.JOURNEY, j.name, "")
        applyStage()
    }

    private fun applyStage() {
        val j = currentJourney ?: return
        val st = j.stages.getOrNull(stageIndex) ?: return
        subtitle = "Stage ${stageIndex + 1}/${j.stages.size} · ${st.name}"
        carrier = st.carrier
        toneSlot?.let { (it.layer as ToneLayer).targetCarrier = st.carrier }
        // swap the stage soundscape
        mixLayers.filter { it.kind == "scape" }.forEach { engine.removeLayer(it.slot.id); mixLayers.remove(it) }
        val sc = st.scapeId?.let { Catalog.data.scape(it) }
        if (sc != null) addScapeLayer(sc).slot.gain = 0.55f
        toneSlot?.gain = if (st.kind == "ambient") 0.35f else 1f
        beat = st.beatStart
        toneSlot?.let { (it.layer as ToneLayer).targetBeat = beat }
        notifyChanged()
        Notifier.updatePlayback(app)
    }

    val breathingActive: Boolean get() = source == Source.JOURNEY && currentJourney?.stages?.getOrNull(stageIndex)?.kind == "breathe"

    // ------------------------------------------------------------------ transport

    private fun setSource(s: Source, t: String, sub: String) {
        source = s; title = t; subtitle = sub; elapsedMs = 0; errorMessage = null
        if (s != Source.TRACK) currentTrack = null
        if (s != Source.SOUNDSCAPE) currentScape = null
        if (s != Source.JOURNEY) currentJourney = null
        sessionStart = System.currentTimeMillis(); sessionPlayedMs = 0
        begin()
    }

    private fun transition(setup: () -> Unit) {
        val token = ++transitionToken
        if (engine.isPlaying) {
            engine.pause(300)
            main.postDelayed({ if (token == transitionToken) setup() }, 340)
        } else setup()
    }

    private fun begin() {
        if (!requestFocus()) { errorMessage = "Another app is using audio right now"; notifyChanged(); return }
        fadingForTimer = false
        engine.userVolume = volume
        engine.duck = 1f
        engine.play(Prefs.int("fadeIn", 1500))
        stream?.let { try { it.start() } catch (_: Exception) { } }
        PlaybackService.start(app)
        startTicker()
        notifyChanged()
    }

    fun toggle() { if (isPlaying) pause() else resume() }

    fun pause(fadeMs: Int = 500) {
        if (!isPlaying) return
        engine.pause(fadeMs)
        stream?.let { try { if (it.isPlaying) it.pause() } catch (_: Exception) { } }
        notifyChanged()
        Notifier.updatePlayback(app)
    }

    fun resume() {
        if (!hasSession) { startFrequency(); return }
        begin()
    }

    fun stop() {
        transitionToken++
        finishSession(false)
        if (::engine.isInitialized) { engine.pause(350) }
        releaseStream()
        source = Source.NONE; title = ""; subtitle = ""; currentTrack = null; currentScape = null; currentJourney = null
        timerEndAt = 0; timerTotalMs = 0
        main.postDelayed({
            if (source == Source.NONE) { engine.clearLayers(); mixLayers.clear(); abandonFocus(); PlaybackService.stop(app) }
        }, 450)
        notifyChanged()
    }

    private fun onEngineParked() {
        stopTicker()
        if (fadingForTimer) { fadingForTimer = false; completeSession("Your listening timer ended."); return }
        notifyChanged()
        Notifier.updatePlayback(app)
    }

    // ------------------------------------------------------------------ timer

    fun setTimer(minutes: Int) {
        if (minutes <= 0) { timerEndAt = 0; timerTotalMs = 0 }
        else { timerTotalMs = minutes * 60_000L; timerEndAt = SystemClock.elapsedRealtime() + timerTotalMs }
        notifyChanged()
    }

    val timerRemainingMs: Long get() = if (timerEndAt == 0L) 0L else maxOf(0L, timerEndAt - SystemClock.elapsedRealtime())
    val timerActive: Boolean get() = timerEndAt != 0L

    // ------------------------------------------------------------------ ticking

    private var ticking = false
    private var lastTick = 0L
    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!ticking) return
            val now = SystemClock.elapsedRealtime()
            val dt = now - lastTick
            lastTick = now
            if (isPlaying) onTick(dt)
            main.postDelayed(this, 500)
        }
    }

    private fun startTicker() { if (!ticking) { ticking = true; lastTick = SystemClock.elapsedRealtime(); main.postDelayed(tickRunnable, 500) } }
    private fun stopTicker() { ticking = false; main.removeCallbacks(tickRunnable) }

    private fun onTick(dt: Long) {
        elapsedMs += dt; sessionPlayedMs += dt
        // sleep timer with automatic fade-out
        if (timerEndAt != 0L) {
            val rem = timerRemainingMs
            val fadeMs = Prefs.int("timerFade", 15000).toLong()
            if (rem <= 0L) { completeSession("Your listening timer ended."); return }
            if (rem <= fadeMs && !fadingForTimer) { fadingForTimer = true; engine.pause(rem.toInt().coerceAtLeast(500)) }
        }
        when (source) {
            Source.JOURNEY -> tickJourney(dt)
            Source.TRACK -> {
                val t = currentTrack
                if (t != null && t.durationSec > 0 && elapsedMs >= t.durationSec * 1000L) onTrackEnded()
            }
            else -> { }
        }
        notifyChanged()
    }

    private var fadingForTimer = false

    private fun onTrackEnded() {
        val t = currentTrack ?: return
        if (repeat) { finishSession(true); sessionStart = System.currentTimeMillis(); sessionPlayedMs = 0; elapsedMs = 0; return }
        finishSession(true)
        val next = queue.firstOrNull()?.let { Catalog.data.track(it) }
        if (next != null) { queue.removeAt(0); startTrack(next) } else completeSession("\"${t.title}\" finished.")
    }

    private fun tickJourney(dt: Long) {
        val j = currentJourney ?: return
        val st = j.stages.getOrNull(stageIndex) ?: return
        stageElapsedMs += dt
        val total = (st.minutes * 60_000.0).coerceAtLeast(1000.0)
        val p = (stageElapsedMs / total).coerceIn(0.0, 1.0)
        beat = st.beatStart + (st.beatEnd - st.beatStart) * p
        toneSlot?.let { (it.layer as ToneLayer).targetBeat = beat }
        if (stageElapsedMs >= total) {
            if (stageIndex + 1 < j.stages.size) { stageIndex++; stageElapsedMs = 0; applyStage() }
            else { finishSession(true); completeSession("Journey \"${j.name}\" completed.") }
        }
    }

    fun journeyProgress(): Float {
        val j = currentJourney ?: return 0f
        var done = 0.0
        for (i in 0 until stageIndex) done += j.stages[i].minutes * 60_000.0
        done += stageElapsedMs
        val total = j.totalMinutes * 60_000.0
        return if (total <= 0) 0f else (done / total).toFloat().coerceIn(0f, 1f)
    }

    private fun completeSession(message: String) {
        val wasJourney = source == Source.JOURNEY
        if (!wasJourney) finishSession(true)
        fadingForTimer = false
        if (Prefs.bool("notifyComplete", true)) Notifier.sessionComplete(app, message)
        stop()
    }

    // ------------------------------------------------------------------ listening sessions (insights)

    private var sessionStart = 0L
    private var sessionPlayedMs = 0L

    private fun finishSession(completed: Boolean) {
        if (source == Source.NONE) return
        val secs = (sessionPlayedMs / 1000).toInt()
        if (secs >= 15) {
            val kind = when (source) {
                Source.TRACK -> "track"; Source.SOUNDSCAPE -> "soundscape"; Source.MIX -> "mix"; Source.JOURNEY -> "journey"
                else -> "frequency"
            }
            val ref = when (source) { Source.TRACK -> currentTrack?.id; Source.SOUNDSCAPE -> currentScape?.id; Source.JOURNEY -> currentJourney?.id; else -> null }
            val cat = when (source) { Source.TRACK -> currentTrack?.category; Source.SOUNDSCAPE -> currentScape?.group; Source.JOURNEY -> "journey"; else -> Bands.of(beat).id }
            UserData.sessions.items.add(SessionRec(newId(), sessionStart, secs, kind, ref, cat, beat, completed))
            UserData.sessions.save()
            Backend.syncSessions()
        }
        sessionPlayedMs = 0
        sessionStart = System.currentTimeMillis()
    }

    // ------------------------------------------------------------------ audio focus

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        main.post {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> { resumeOnFocusGain = false; pause() }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { resumeOnFocusGain = isPlaying; pause(200) }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> engine.duck = 0.3f
                AudioManager.AUDIOFOCUS_GAIN -> { engine.duck = 1f; if (resumeOnFocusGain && hasSession) { resumeOnFocusGain = false; begin() } }
            }
        }
    }

    private fun requestFocus(): Boolean {
        val am = audioManager ?: return true
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs).setOnAudioFocusChangeListener(focusListener).setWillPauseWhenDucked(false).build()
        focusRequest = req
        return am.requestAudioFocus(req) != AudioManager.AUDIOFOCUS_REQUEST_FAILED
    }

    private fun abandonFocus() { focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) } }

    /** True when wired / USB / Bluetooth stereo output is connected (needed for binaural beats). */
    fun headphonesConnected(): Boolean {
        val am = audioManager ?: return false
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            when (it.type) {
                android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
                android.media.AudioDeviceInfo.TYPE_USB_DEVICE, android.media.AudioDeviceInfo.TYPE_BLE_HEADSET -> true
                else -> false
            }
        }
    }

    // ------------------------------------------------------------------ streamed audio (admin-uploaded files)

    private var stream: MediaPlayer? = null

    private fun startStream(url: String) {
        releaseStream()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            mp.setDataSource(url)
            mp.isLooping = true
            mp.setVolume(volume, volume)
            mp.setOnPreparedListener { p -> if (isPlaying) try { p.start() } catch (_: Exception) { } }
            mp.setOnErrorListener { _, _, _ -> main.post { errorMessage = "Could not stream this audio"; notifyChanged() }; true }
            mp.prepareAsync()
            stream = mp
        } catch (e: Exception) { errorMessage = "Could not stream this audio" }
    }

    private fun releaseStream() { try { stream?.release() } catch (_: Exception) { }; stream = null }

    // ------------------------------------------------------------------ misc

    fun enqueue(trackId: String) { if (!queue.contains(trackId)) { queue.add(trackId); notifyChanged() } }
    fun clearQueue() { queue.clear(); notifyChanged() }

    /** Re-creates the engine when the audio-quality setting changes (only while idle). */
    fun applyQuality() {
        if (hasSession) return
        val want = if (Prefs.int("quality", 44100) == 48000) 48000 else 44100
        if (engine.sampleRate != want) {
            engine.release()
            engine = AudioEngine(want)
            engine.userVolume = volume
            engine.onParked = { main.post { onEngineParked() } }
            engine.onError = { msg -> main.post { errorMessage = msg; notifyChanged() } }
        }
    }

    fun onTaskRemoved() { if (!isPlaying) stop() }

    /** Handles notification / service actions. */
    fun handleAction(action: String?) {
        when (action) {
            PlaybackService.ACTION_TOGGLE -> toggle()
            PlaybackService.ACTION_PAUSE -> pause()
            PlaybackService.ACTION_PLAY -> resume()
            PlaybackService.ACTION_STOP -> stop()
        }
    }

    fun readWave(dst: FloatArray) { if (::engine.isInitialized) engine.readWave(dst) }
    fun readSpectrum(dst: FloatArray) { if (::engine.isInitialized) engine.readSpectrum(dst) }
    fun currentBandId(): String = Bands.of(beat).id
    fun stageOrNull(): Stage? = currentJourney?.stages?.getOrNull(stageIndex)
    fun accountPremium(): Boolean = Account.isPremium
    @Suppress("unused") private fun unusedIntent() = Intent()
}
