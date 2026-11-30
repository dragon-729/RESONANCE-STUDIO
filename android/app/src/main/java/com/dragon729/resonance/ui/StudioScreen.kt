package com.dragon729.resonance.ui

import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.dragon729.resonance.BuildConfig
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.audio.Source
import com.dragon729.resonance.audio.ToneMode
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.AppConfig
import com.dragon729.resonance.data.Bands
import com.dragon729.resonance.data.Prefs
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Shared frequency rules used by the dial and the generator screen. */
object FreqRules {
    fun steps(): List<Double> = if (Account.isPremium) listOf(0.01, 0.1, 0.5, 1.0) else listOf(0.5, 1.0, 5.0)

    fun step(): Double {
        val s = Prefs.str("freq_step", "").toDoubleOrNull()
        val list = steps()
        return if (s != null && list.contains(s)) s else list.first { it >= Account.precision }
    }

    fun nextStep() {
        val list = steps(); val i = list.indexOf(step())
        Prefs.putStr("freq_step", list[(i + 1) % list.size].toString())
    }

    fun round(hz: Double): Double {
        val st = step()
        return (Math.round(hz / st) * st).coerceIn(Bands.MIN_HZ, Bands.MAX_HZ)
    }

    /** Moves a value out of a locked band to the nearest allowed value. Returns Pair(value, wasLocked). */
    fun clampToAllowed(hz: Double): Pair<Double, Boolean> {
        val b = Bands.of(hz)
        if (Account.bandAllowed(b.id)) return Pair(hz, false)
        var best = hz; var bd = Double.MAX_VALUE
        for (a in Bands.all) {
            if (!Account.bandAllowed(a.id)) continue
            val v = hz.coerceIn(a.lo, a.hi - 0.01)
            val d = abs(v - hz)
            if (d < bd) { bd = d; best = v }
        }
        return Pair(best, true)
    }

    fun fmt(hz: Double): String = if (hz < 10) String.format("%.2f", hz) else if (hz < 100) String.format("%.2f", hz).trimEnd('0').trimEnd('.') else "100"
}

class StudioScreen(act: MainActivity) : Screen(act) {
    override val isTab = true
    override val bgVariant = 0
    override val title = "Studio"
    private lateinit var dial: DialView
    private lateinit var bandLabel: TextView
    private lateinit var stepLabel: TextView
    private lateinit var playBtn: GlyphView
    private lateinit var repeatBtn: GlyphView
    private lateinit var timerBtn: LinearLayout
    private lateinit var timerLabel: TextView
    private lateinit var nowTitle: TextView
    private lateinit var nowSub: TextView
    private lateinit var elapsedLabel: TextView
    private lateinit var vol: SliderView
    private lateinit var vis: VisualizerView
    private lateinit var modeRow: LinearLayout
    private lateinit var headphoneNote: TextView
    private var lockedToastShown = false
    private var lastPlaying = false
    private var lastMode: ToneMode? = null

    override fun build(): View = page {
        val c = ctx
        if (AppConfig.maintenance && !Account.isAdmin) {
            val b = c.card(12); b.background = rr(withAlpha(C.RED, 0.15f), 14f, C.RED, 1f)
            b.add(c.text(AppConfig.maintenanceMessage.ifBlank { t("Maintenance in progress. Some online features may be unavailable.") }, 13f))
            add(b, b = 10)
        }
        if (BuildConfig.APP_VERSION_CODE < AppConfig.minAppVersion) {
            val b = c.card(12); b.background = rr(withAlpha(C.GOLD, 0.15f), 14f, C.GOLD, 1f)
            b.add(c.text(t("A newer version of Resonance Studio is available. Please update for the best experience."), 13f))
            add(b, b = 10)
        }
        for ((title, body) in AppConfig.announcements.take(1)) {
            val b = c.card(12); b.add(c.text(title, 14f, C.GOLD, bold = true)); b.add(c.text(body, 13f, C.MUTED), t = 4)
            add(b, b = 10)
        }

        bandLabel = c.text("", 13f, C.MUTED, gravity = Gravity.CENTER)
        add(bandLabel, t = 2)

        dial = DialView(c)
        dial.bandLocked = { i -> !Account.bandAllowed(Bands.all[i].id) }
        dial.onFreq = { raw -> onDialFreq(raw) }
        dial.onRelease = { lockedToastShown = false }
        add(dial, w = -1, h = -2)

        // fine adjust row
        val adj = centerRow(c)
        adj.add(c.iconButton(Glyph.MINUS, 44) { nudge(-1) }, w = dp(44), h = dp(44))
        stepLabel = c.text("", 12f, C.GOLD, medium = true, gravity = Gravity.CENTER)
        stepLabel.background = rr(C.GLASS, 16f, C.STROKE, 1f); stepLabel.pad(14, 8, 14, 8)
        stepLabel.onTap { FreqRules.nextStep(); refresh() }
        adj.add(stepLabel, l = 14, r = 14)
        adj.add(c.iconButton(Glyph.PLUS, 44) { nudge(1) }, w = dp(44), h = dp(44))
        add(adj, t = 2)

        // transport
        val tr = hbox2(c)
        repeatBtn = c.iconButton(Glyph.REPEAT, 48) { Player.repeat = !Player.repeat; refresh() }
        tr.add(repeatBtn, w = dp(48), h = dp(48))
        playBtn = c.iconButton(Glyph.PLAY, 76, C.ON_GOLD, C.GOLD) { togglePlay() }
        tr.add(playBtn, w = dp(76), h = dp(76), l = 26, r = 26)
        timerBtn = c.vbox(); timerBtn.gravity = Gravity.CENTER
        timerBtn.add(c.iconButton(Glyph.TIMER, 48) { chooseTimer() }, w = dp(48), h = dp(48))
        tr.add(timerBtn)
        add(tr, t = 14)
        timerLabel = c.text("", 12f, C.GOLD, medium = true, gravity = Gravity.CENTER)
        add(timerLabel, t = 6)

        // volume
        val vr = c.hbox()
        vr.add(c.text(t("Volume"), 12f, C.MUTED, medium = true), w = dp(60))
        vol = SliderView(c); vol.value = Player.volume
        vol.onChange = { v, user -> if (user) Player.setVolume(v) }
        vr.add(vol, w = 0, weight = 1f)
        add(vr, t = 10)

        // now playing
        val now = c.card(14)
        nowTitle = c.text("", 16f, bold = true)
        nowSub = c.text("", 12.5f, C.MUTED)
        elapsedLabel = c.text("", 12f, C.GOLD, medium = true)
        now.add(c.text(t("NOW PLAYING"), 10.5f, C.MUTED, medium = true))
        now.add(nowTitle, t = 6); now.add(nowSub, t = 3); now.add(elapsedLabel, t = 8)
        vis = VisualizerView(c)
        now.add(vis, t = 10)
        add(now, t = 16)

        // audio mode
        add(c.sectionTitle("AUDIO MODE"), t = 18, b = 8)
        modeRow = c.hbox()
        add(modeRow)
        headphoneNote = c.text("", 12f, C.MUTED)
        add(headphoneNote, t = 10)

        // quick access
        add(c.sectionTitle("TOOLS"), t = 18, b = 8)
        val tools = c.hbox()
        tools.add(toolTile(c, Glyph.WAVE, "Frequency Generator") { ctx.push(FrequencyScreen(ctx)) }, w = 0, weight = 1f, r = 6)
        tools.add(toolTile(c, Glyph.BREATH, "Breathing exercise") { ctx.push(BreathingScreen(ctx)) }, w = 0, weight = 1f, l = 6)
        add(tools)

        // recommendations
        val rec = recommendTracks(6)
        if (rec.isNotEmpty()) {
            add(c.sectionTitle("SUGGESTED FOR YOU"), t = 18, b = 8)
            val hs = HorizontalScrollView(c); hs.isHorizontalScrollBarEnabled = false
            val row = c.hbox(); hs.addView(row)
            for (tr2 in rec) {
                val col = c.vbox()
                val art = ArtView(c, tr2.art1, tr2.art2, tr2.id.hashCode(), Account.locked(tr2.premium))
                col.add(art, w = dp(112), h = dp(112))
                col.add(c.text(tr2.title, 12.5f, medium = true).also { it.maxLines = 1; it.ellipsize = android.text.TextUtils.TruncateAt.END }, w = dp(112), t = 6)
                col.onTap { playTrack(tr2) }
                row.add(col, r = 12)
            }
            add(hs)
        }

        val note = c.text(t("These are audio experiences for relaxation and focus, not a medical treatment. They are not proven to treat any condition."), 11.5f, C.MUTED)
        add(note, t = 22)
        refresh()
    }

    private fun hbox2(c: MainActivity): LinearLayout { val r = c.hbox(); r.gravity = Gravity.CENTER; return r }

    private fun toolTile(c: MainActivity, g: Glyph, label: String, onClick: () -> Unit): View {
        val b = c.card(14); b.gravity = Gravity.CENTER_HORIZONTAL
        b.add(GlyphView(c, g, C.GOLD), w = dp(28), h = dp(28), gravity = Gravity.CENTER_HORIZONTAL)
        b.add(c.text(t(label), 12.5f, medium = true, gravity = Gravity.CENTER), t = 8)
        b.onTap(onClick)
        return b
    }

    private fun onDialFreq(raw: Double) {
        if (Player.source == Source.JOURNEY) { if (!lockedToastShown) { lockedToastShown = true; toast(ctx, t("The frequency follows the journey while it plays.")) }; return }
        val (clamped, wasLocked) = FreqRules.clampToAllowed(raw)
        if (wasLocked && !lockedToastShown) { lockedToastShown = true; toast(ctx, "${Bands.of(raw).name} ${t("is a Premium range. Upgrade to unlock the full spectrum.")}") }
        val hz = FreqRules.round(clamped)
        Player.setBeat(hz)
    }

    private fun nudge(dir: Int) {
        if (Player.source == Source.JOURNEY) return
        val raw = Player.beat + dir * FreqRules.step()
        val (clamped, wasLocked) = FreqRules.clampToAllowed(raw.coerceIn(Bands.MIN_HZ, Bands.MAX_HZ))
        if (wasLocked) toast(ctx, "${Bands.of(raw).name} ${t("is a Premium range. Upgrade to unlock the full spectrum.")}")
        Player.setBeat(FreqRules.round(clamped))
    }

    private fun togglePlay() {
        if (AppConfig.maintenance && !Account.isAdmin && false) return
        if (!Player.hasSession) {
            val (c, _) = FreqRules.clampToAllowed(Player.beat)
            if (c != Player.beat) Player.setBeat(c)
            Player.startFrequency()
        } else Player.toggle()
    }

    private fun chooseTimer() {
        val opts = listOf(0, 5, 10, 15, 20, 30, 45, 60, 90, 120)
        Dialogs.choose(ctx, t("Sleep timer"), opts.map { if (it == 0) t("Off") else "$it min" }) { i -> Player.setTimer(opts[i]) }
    }

    override fun onShow() { refresh() }

    override fun onPlayerChanged() { refresh() }

    private fun refresh() {
        if (!::dial.isInitialized) return
        val playing = Player.isPlaying
        dial.freq = Player.beat
        dial.playing = playing
        vis.active = playing
        val b = Bands.of(Player.beat)
        bandLabel.text = "${b.name} · ${b.label} · ${t(b.tagline)}"
        bandLabel.setTextColor(b.color)
        stepLabel.text = "${t("Step")} ${FreqRules.fmt(FreqRules.step())} Hz"
        playBtn.set(if (playing) Glyph.PAUSE else Glyph.PLAY, C.ON_GOLD)
        repeatBtn.set(Glyph.REPEAT, if (Player.repeat) C.GOLD else C.TEXT)
        vol.value = Player.volume
        dial.progress = when {
            Player.timerActive && Player.timerTotalMs > 0 -> 1f - Player.timerRemainingMs.toFloat() / Player.timerTotalMs
            Player.source == Source.TRACK && Player.currentTrack != null -> (Player.elapsedMs / (Player.currentTrack!!.durationSec * 1000f)).coerceIn(0f, 1f)
            Player.source == Source.JOURNEY -> Player.journeyProgress()
            else -> -1f
        }
        timerLabel.text = if (Player.timerActive) "${t("Timer")}  ${fmtDuration((Player.timerRemainingMs / 1000).toInt())}" else ""
        if (Player.hasSession) {
            nowTitle.text = Player.title
            nowSub.text = Player.subtitle
            elapsedLabel.text = "${fmtDuration((Player.elapsedMs / 1000).toInt())}" + (Player.currentTrack?.let { " / ${fmtDuration(it.durationSec)}" } ?: "")
        } else {
            nowTitle.text = t("Custom frequency")
            nowSub.text = "${FreqRules.fmt(Player.beat)} Hz · ${Player.toneMode.label} · ${t("Tap play to start")}"
            elapsedLabel.text = ""
        }
        // mode chips
        if (lastMode != Player.toneMode || modeRow.childCount == 0) {
            lastMode = Player.toneMode
            modeRow.removeAllViews()
            for (m in ToneMode.values()) modeRow.add(ctx.chip(t(m.label), Player.toneMode == m) { Player.setToneMode(m) }, r = 8)
        }
        if (playing != lastPlaying || headphoneNote.text.isEmpty()) {
            lastPlaying = playing
            val hp = Player.headphonesConnected()
            headphoneNote.text = when {
                Player.toneMode != ToneMode.BINAURAL -> t("Isochronic and monaural tones can also be heard on speakers.")
                hp -> t("Headphones detected. Binaural beats need stereo headphones – one tone in each ear.")
                else -> t("Use stereo headphones for binaural beats – one tone in each ear. Speakers cannot produce the effect.")
            }
        }
    }
}
