package com.dragon729.resonance.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.dragon729.resonance.audio.MixLayer
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.audio.Source
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Catalog
import com.dragon729.resonance.data.SavedMix
import com.dragon729.resonance.data.UserData
import com.dragon729.resonance.data.newId

/** Layer-based mixer: binaural tone + music beds + soundscapes, each with volume, mute, pause and loop. */
class MixerScreen(act: MainActivity) : Screen(act) {
    override val isTab = true
    override val bgVariant = 2
    override val title = "Mixer"
    private lateinit var layerBox: LinearLayout
    private lateinit var savedBox: LinearLayout
    private var lastCount = -1

    override fun build(): View = page {
        val c = ctx
        add(headline("Audio Mixer", "Combine a binaural tone, music beds and nature sounds. Every layer has its own volume, mute, pause and loop."))
        if (!Account.canMix) {
            val lock = c.card(14); lock.background = rr(withAlpha(C.GOLD, 0.12f), 16f, C.GOLD, 1f)
            lock.add(c.text(t("The custom mixer is part of Premium."), 14f, bold = true))
            lock.add(c.text(t("You can still preview one layer at a time from the Library."), 12.5f, C.MUTED), t = 4)
            lock.add(c.goldButton("See Premium plans") { ctx.push(PremiumScreen(ctx)) }, t = 10)
            add(lock, t = 12)
        }
        val bar = c.hbox()
        bar.add(c.goldButton("Add layer") { addLayerDialog() }, w = 0, weight = 1f, r = 6)
        bar.add(c.ghostButton("Save mix") { saveMix() }, w = 0, weight = 1f, l = 6)
        add(bar, t = 14)
        layerBox = c.vbox()
        add(layerBox, t = 12)
        add(c.sectionTitle("SAVED MIXES"), t = 20, b = 8)
        savedBox = c.vbox()
        add(savedBox)
        renderLayers(); renderSaved()
    }

    private fun addLayerDialog() {
        if (!Account.canMix) { requirePremium(t("The custom mixer")); return }
        val items = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        items.add(t("Binaural tone")); acts.add { Player.addToneToMix(); renderLayers() }
        for (s in Catalog.data.scapes) {
            items.add("${s.title}  ·  ${t("soundscape")}")
            acts.add { if (Account.locked(s.premium)) requirePremium("\"${s.title}\"") else { Player.addToMix(s); renderLayers() } }
        }
        for (tr in Catalog.data.tracks.filter { it.recipe?.has("pad") == true }) {
            items.add("${tr.title}  ·  ${t("music bed")}")
            acts.add { if (Account.locked(tr.premium)) requirePremium("\"${tr.title}\"") else { Player.addTrackMusicToMix(tr); renderLayers() } }
        }
        Dialogs.choose(ctx, t("Add layer"), items) { i -> acts[i]() }
    }

    private fun saveMix() {
        if (Player.mixLayers.isEmpty()) { toast(ctx, t("Add at least one layer first.")); return }
        Dialogs.input(ctx, t("Name your mix"), t("e.g. Rainy night"), "") { name ->
            if (name.isBlank()) return@input
            UserData.mixes.items.add(SavedMix(newId(), name.take(40), Player.describeMix()))
            UserData.mixes.save(); renderSaved(); toast(ctx, t("Mix saved"))
        }
    }

    private fun renderLayers() {
        layerBox.removeAllViews()
        lastCount = Player.mixLayers.size
        if (Player.mixLayers.isEmpty()) {
            layerBox.add(ctx.text(t("No layers yet. Tap “Add layer” to start building a mix."), 13.5f, C.MUTED), t = 6)
            return
        }
        for (l in Player.mixLayers) layerBox.add(layerCard(l), b = 10)
        val transport = ctx.hbox()
        transport.gravity = Gravity.CENTER
        val play = ctx.goldButton(if (Player.isPlaying) "Pause all" else "Play mix") { Player.toggle() }
        transport.add(play, w = 0, weight = 1f, r = 6)
        transport.add(ctx.ghostButton("Clear") { Player.stop(); renderLayers() }, w = 0, weight = 1f, l = 6)
        layerBox.add(transport, t = 4)
    }

    private fun layerCard(l: MixLayer): View {
        val c = ctx
        val card = c.card(12)
        val top = c.hbox()
        val col = c.vbox()
        col.add(c.text(l.label, 14.5f, bold = true))
        col.add(c.text(when (l.kind) { "tone" -> t("Binaural tone"); "music" -> t("Music bed"); else -> t("Soundscape") }, 11.5f, C.PURPLE, medium = true), t = 2)
        top.add(col, w = 0, weight = 1f)
        top.add(c.iconButton(Glyph.CLOSE, 32, C.MUTED, 0) { Player.removeLayer(l); renderLayers() }, w = dp(32), h = dp(32))
        card.add(top)
        val s = SliderView(c); s.value = l.slot.gain
        s.onChange = { v, _ -> l.slot.gain = v }
        card.add(s, t = 6)
        val row = c.hbox()
        val mute = c.chip(t(if (l.slot.muted) "Muted" else "Mute"), l.slot.muted, C.RED) {}
        mute.onTap { l.slot.muted = !l.slot.muted; Player.layerChanged(); renderLayers() }
        val pause = c.chip(t(if (l.slot.paused) "Paused" else "Pause"), l.slot.paused, C.BLUE) {}
        pause.onTap { l.slot.paused = !l.slot.paused; Player.layerChanged(); renderLayers() }
        val loop = c.chip(t(if (l.slot.loop) "Loop on" else "Play once"), l.slot.loop, C.GREEN) {}
        loop.onTap {
            l.slot.loop = !l.slot.loop
            // "play once" layers fade out after 10 minutes
            if (!l.slot.loop) l.slot.maxSeconds = 600.0 else { l.slot.maxSeconds = 0.0 }
            Player.layerChanged(); renderLayers()
        }
        row.add(mute, r = 8); row.add(pause, r = 8); row.add(loop)
        card.add(row, t = 4)
        return card
    }

    private fun renderSaved() {
        savedBox.removeAllViews()
        val list = UserData.mixes.items
        if (list.isEmpty()) { savedBox.add(ctx.text(t("Your saved mixes will appear here."), 13.5f, C.MUTED)); return }
        for (m in list) {
            val row = ctx.card(12)
            val top = ctx.hbox()
            val col = ctx.vbox()
            col.add(ctx.text(m.name, 14.5f, bold = true))
            col.add(ctx.text("${m.layers.length()} ${t("layers")}", 12f, C.MUTED), t = 2)
            top.add(col, w = 0, weight = 1f)
            top.add(ctx.iconButton(Glyph.TRASH, 36, C.RED, 0) { Dialogs.confirm(ctx, t("Delete mix?"), m.name, t("Delete")) { UserData.mixes.items.remove(m); UserData.mixes.save(); renderSaved() } }, w = dp(36), h = dp(36), r = 6)
            top.add(ctx.iconButton(Glyph.PLAY, 38, C.ON_GOLD, C.GOLD) {
                if (!Account.canMix) requirePremium(t("Saved mixes")) else { Player.startMix(m.name, m.layers); ctx.window.decorView.postDelayed({ renderLayers() }, 500) }
            }, w = dp(38), h = dp(38))
            row.add(top)
            savedBox.add(row, b = 8)
        }
    }

    override fun onPlayerChanged() {
        if (Player.mixLayers.size != lastCount) renderLayers()
    }
    override fun onShow() { renderLayers() }
}
