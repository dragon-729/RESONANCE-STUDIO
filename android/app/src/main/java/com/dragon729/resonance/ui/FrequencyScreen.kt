package com.dragon729.resonance.ui

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.audio.Source
import com.dragon729.resonance.audio.ToneMode
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Band
import com.dragon729.resonance.data.Bands
import com.dragon729.resonance.data.Preset
import com.dragon729.resonance.data.UserData
import com.dragon729.resonance.data.newId

class FrequencyScreen(act: MainActivity) : Screen(act) {
    override val title = "Frequency Generator"
    override val bgVariant = 3
    private lateinit var big: TextView
    private lateinit var bandInfo: TextView
    private lateinit var slider: SliderView
    private lateinit var precision: TextView
    private lateinit var carrierLabel: TextView
    private lateinit var carrierSlider: SliderView
    private lateinit var modeRow: LinearLayout
    private lateinit var previewBtn: TextView
    private lateinit var vol: SliderView
    private lateinit var presetBox: LinearLayout
    private lateinit var input: EditText
    private var lastMode: ToneMode? = null

    private class BuiltIn(val name: String, val bandId: String, val beat: Double, val carrier: Double, val desc: String)
    private val builtIns = listOf(
        BuiltIn("Deep Rest", "delta", 2.0, 150.0, "Delta – sleep and relaxation. A slow 2 Hz beat often used for winding down."),
        BuiltIn("Inner Calm", "theta", 6.0, 200.0, "Theta – meditation and creativity. A 6 Hz beat often used for quiet reflection."),
        BuiltIn("Calm Focus", "alpha", 10.0, 220.0, "Alpha – calm and relaxed attention. A 10 Hz beat often used for light study."),
        BuiltIn("Active Focus", "beta", 18.0, 250.0, "Beta – active concentration. An 18 Hz beat often used for work sessions."),
        BuiltIn("Gamma Explorer", "gamma", 40.0, 260.0, "Gamma – higher-frequency audio experiences. A 40 Hz beat for exploratory listening.")
    )

    override fun build(): View = page {
        val c = ctx
        add(headline("Frequency Generator", "Fine-tune the beat, carrier and audio type. Everything is generated live on your device."))

        // current value
        val cur = c.card(16)
        big = c.text("", 40f, gravity = Gravity.CENTER); big.typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
        bandInfo = c.text("", 13f, C.MUTED, gravity = Gravity.CENTER)
        cur.add(big); cur.add(bandInfo, t = 6)
        slider = SliderView(c)
        slider.onChange = { v, user -> if (user) applyHz(DialView.sliderToHz(v), false) }
        cur.add(slider, t = 10)
        val adj = centerRow(c)
        adj.add(c.iconButton(Glyph.MINUS, 44) { nudge(-1) }, w = dp(44), h = dp(44))
        precision = c.text("", 12f, C.GOLD, medium = true, gravity = Gravity.CENTER)
        precision.background = rr(C.GLASS, 16f, C.STROKE, 1f); precision.pad(14, 8, 14, 8)
        precision.onTap { FreqRules.nextStep(); refresh() }
        adj.add(precision, l = 12, r = 12)
        adj.add(c.iconButton(Glyph.PLUS, 44) { nudge(1) }, w = dp(44), h = dp(44))
        cur.add(adj, t = 8)
        // manual input
        val man = c.hbox()
        input = EditText(c); input.hint = t("Enter Hz (0.5–100)"); input.setTextColor(C.TEXT); input.setHintTextColor(C.MUTED); input.setSingleLine(true)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        man.add(input, w = 0, weight = 1f)
        man.add(c.ghostButton("Set") { setManual() }, l = 8)
        cur.add(man, t = 8)
        add(cur, t = 14)

        // carrier + mode + volume
        val ctl = c.card(16)
        carrierLabel = c.text("", 13f, medium = true)
        ctl.add(carrierLabel)
        carrierSlider = SliderView(c)
        carrierSlider.onChange = { v, user -> if (user) Player.setCarrier(Math.round((100.0 + 400.0 * v) / 5.0) * 5.0) }
        ctl.add(carrierSlider)
        ctl.add(c.text(t("AUDIO TYPE"), 10.5f, C.MUTED, medium = true), t = 10, b = 8)
        modeRow = c.hbox(); ctl.add(modeRow)
        ctl.add(c.text(t("Volume"), 13f, medium = true), t = 14)
        vol = SliderView(c); vol.value = Player.volume
        vol.onChange = { v, user -> if (user) Player.setVolume(v) }
        ctl.add(vol)
        add(ctl, t = 12)

        // preview + reset
        val act2 = c.hbox()
        previewBtn = c.goldButton("Live preview") { togglePreview() }
        act2.add(previewBtn, w = 0, weight = 1f, r = 8)
        act2.add(c.ghostButton("Reset") { reset() }, w = 0, weight = 1f, l = 8)
        add(act2, t = 12)

        // bands
        add(c.sectionTitle("FREQUENCY RANGES"), t = 22, b = 8)
        for (b in Bands.all) add(bandCard(c, b), b = 8)

        // presets
        add(c.sectionTitle("PRESETS & CREATE TONE"), t = 18, b = 4)
        add(c.text(t("Save the current frequency, carrier, audio type and volume as your own tone. Rename, favourite or delete it any time."), 12.5f, C.MUTED), b = 10)
        add(c.goldButton("Save current as preset") { savePreset() })
        presetBox = c.vbox()
        add(presetBox, t = 12)
        renderPresets()

        add(c.text(t("These presets are audio experiences inspired by common frequency ranges. They have not been clinically validated and are not a medical treatment."), 11.5f, C.MUTED), t = 18)
        refresh()
    }

    private fun bandCard(c: MainActivity, b: Band): View {
        val card = c.hbox()
        card.background = rr(C.GLASS, 16f, C.STROKE, 1f); card.pad(14)
        val dot = View(c); dot.background = rr(b.color, 6f)
        card.add(dot, w = dp(6), h = dp(44), r = 12)
        val col = c.vbox()
        val top = c.hbox()
        top.add(c.text("${b.name}  ${b.label}", 14f, b.color, bold = true))
        if (!Account.bandAllowed(b.id)) top.add(c.badge("PREMIUM", C.GOLD), l = 8)
        col.add(top)
        col.add(c.text(t(b.tagline), 13f, medium = true), t = 3)
        col.add(c.text(t(b.desc), 12f, C.MUTED), t = 3)
        card.add(col, w = 0, weight = 1f)
        card.onTap {
            if (!Account.bandAllowed(b.id)) { requirePremium("${b.name} ${t("range")}"); return@onTap }
            applyHz(when (b.id) { "delta" -> 2.0; "theta" -> 6.0; "alpha" -> 10.0; "beta" -> 20.0; else -> 40.0 }, false)
        }
        return card
    }

    private fun applyHz(raw: Double, fromInput: Boolean) {
        if (Player.source == Source.JOURNEY) { toast(ctx, t("The frequency follows the journey while it plays.")); return }
        val (clamped, locked) = FreqRules.clampToAllowed(raw.coerceIn(Bands.MIN_HZ, Bands.MAX_HZ))
        if (locked && fromInput) toast(ctx, "${Bands.of(raw).name} ${t("is a Premium range. Upgrade to unlock the full spectrum.")}")
        Player.setBeat(FreqRules.round(clamped))
    }

    private fun nudge(dir: Int) { applyHz(Player.beat + dir * FreqRules.step(), true) }

    private fun setManual() {
        val v = input.text.toString().trim().toDoubleOrNull()
        if (v == null || v < Bands.MIN_HZ || v > Bands.MAX_HZ) { toast(ctx, t("Enter a frequency between 0.5 and 100 Hz.")); return }
        applyHz(v, true)
        input.setText("")
    }

    private fun togglePreview() {
        if (Player.isPlaying && Player.source == Source.FREQUENCY) Player.stop()
        else Player.startFrequency()
    }

    private fun reset() {
        Player.setBeat(10.0); Player.setCarrier(200.0); Player.setToneMode(ToneMode.BINAURAL)
        toast(ctx, t("Reset to 10 Hz · 200 Hz carrier · Binaural"))
    }

    private fun savePreset() {
        val maxP = Account.maxPresets
        if (UserData.presets.items.size >= maxP) {
            if (!Account.isPremium) { requirePremium(t("More than") + " $maxP " + t("custom presets")); return }
        }
        Dialogs.input(ctx, t("Name your tone"), t("e.g. Evening calm"), "${Bands.of(Player.beat).name.lowercase().replaceFirstChar { it.uppercase() }} ${FreqRules.fmt(Player.beat)} Hz") { name ->
            if (name.isBlank()) return@input
            UserData.presets.items.add(Preset(newId(), name.take(40), Player.beat, Player.carrier, Player.toneMode.id, Player.volume))
            UserData.presets.save()
            renderPresets()
            toast(ctx, t("Preset saved"))
        }
    }

    private fun renderPresets() {
        presetBox.removeAllViews()
        for (b in builtIns) {
            val locked = !Account.bandAllowed(b.bandId)
            val row = ctx.card(12)
            val top = ctx.hbox()
            val col = ctx.vbox()
            col.add(ctx.text(b.name, 14f, bold = true))
            col.add(ctx.text("${FreqRules.fmt(b.beat)} Hz · ${b.carrier.toInt()} Hz carrier", 12f, C.GOLD), t = 2)
            top.add(col, w = 0, weight = 1f)
            if (locked) top.add(ctx.badge("PREMIUM", C.GOLD)) else top.add(ctx.iconButton(Glyph.PLAY, 38, C.ON_GOLD, C.GOLD) { applyPreset(b.beat, b.carrier, ToneMode.BINAURAL, Player.volume) }, w = dp(38), h = dp(38))
            row.add(top)
            row.add(ctx.text(b.desc, 12f, C.MUTED), t = 6)
            if (locked) row.onTap { requirePremium(b.name) }
            presetBox.add(row, b = 8)
        }
        val list = UserData.presets.items.sortedByDescending { it.favourite }
        for (p in list) {
            val row = ctx.card(12)
            val top = ctx.hbox()
            val col = ctx.vbox()
            col.add(ctx.text(p.name, 14f, bold = true))
            col.add(ctx.text("${FreqRules.fmt(p.beat)} Hz · ${p.carrier.toInt()} Hz · ${ToneMode.of(p.mode).label}", 12f, C.GOLD), t = 2)
            top.add(col, w = 0, weight = 1f)
            top.add(ctx.iconButton(if (p.favourite) Glyph.HEART else Glyph.HEART_O, 36, if (p.favourite) C.RED else C.TEXT) {
                p.favourite = !p.favourite; UserData.presets.save(); renderPresets()
            }, w = dp(36), h = dp(36), r = 6)
            top.add(ctx.iconButton(Glyph.PLAY, 36, C.ON_GOLD, C.GOLD) {
                val (cl, locked) = FreqRules.clampToAllowed(p.beat)
                if (locked) requirePremium("${Bands.of(p.beat).name} ${t("range")}") else applyPreset(cl, p.carrier, ToneMode.of(p.mode), p.volume)
            }, w = dp(36), h = dp(36))
            row.add(top)
            val acts = ctx.hbox()
            acts.add(ctx.text(t("Rename"), 12.5f, C.MUTED, medium = true).also { tv ->
                tv.onTap { Dialogs.input(ctx, t("Rename preset"), t("Name"), p.name) { n -> if (n.isNotBlank()) { p.name = n.take(40); UserData.presets.save(); renderPresets() } } }
            }, r = 18)
            acts.add(ctx.text(t("Delete"), 12.5f, C.RED, medium = true).also { tv ->
                tv.onTap { Dialogs.confirm(ctx, t("Delete preset?"), p.name, t("Delete")) { UserData.presets.items.remove(p); UserData.presets.save(); renderPresets() } }
            })
            row.add(acts, t = 8)
            presetBox.add(row, b = 8)
        }
    }

    private fun applyPreset(beat: Double, carrier: Double, mode: ToneMode, volume: Float) {
        Player.setCarrier(carrier); Player.setToneMode(mode); Player.setBeat(beat); Player.setVolume(volume)
        Player.startFrequency()
    }

    override fun onPlayerChanged() { refresh() }
    override fun onDataChanged() { }

    private fun refresh() {
        if (!::big.isInitialized) return
        val b = Bands.of(Player.beat)
        big.text = "${FreqRules.fmt(Player.beat)} Hz"
        bandInfo.text = "${b.name} · ${t(b.tagline)}"; bandInfo.setTextColor(b.color)
        slider.accent = b.color
        slider.value = DialView.hzToSlider(Player.beat)
        precision.text = "${t("Step")} ${FreqRules.fmt(FreqRules.step())} Hz" + if (Account.isPremium) "  ·  0.01 Hz ${t("fine control")}" else "  ·  ${t("Premium: 0.01 Hz")}"
        carrierLabel.text = "${t("Carrier frequency")}: ${Player.carrier.toInt()} Hz"
        carrierSlider.value = ((Player.carrier - 100.0) / 400.0).toFloat()
        if (lastMode != Player.toneMode || modeRow.childCount == 0) {
            lastMode = Player.toneMode
            modeRow.removeAllViews()
            for (m in ToneMode.values()) modeRow.add(ctx.chip(t(m.label), Player.toneMode == m) { Player.setToneMode(m) }, r = 8)
        }
        val previewing = Player.isPlaying && Player.source == Source.FREQUENCY
        previewBtn.text = t(if (previewing) "Stop preview" else "Live preview")
        vol.value = Player.volume
    }
}
