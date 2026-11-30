package com.dragon729.resonance.ui

import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.audio.Source
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Catalog
import com.dragon729.resonance.data.Scape
import com.dragon729.resonance.data.Track
import com.dragon729.resonance.data.UserData

class LibraryScreen(act: MainActivity) : Screen(act) {
    override val isTab = true
    override val bgVariant = 1
    override val title = "Library"
    private var tab = Prefs0.tab
    private var query = ""
    private var category = "all"
    private lateinit var listBox: LinearLayout
    private lateinit var tabRow: LinearLayout
    private lateinit var chipScroll: HorizontalScrollView
    private lateinit var chipRow: LinearLayout
    private lateinit var queueBar: LinearLayout

    object Prefs0 { var tab = 0 }

    override fun build(): View {
        val c = ctx
        val root = c.vbox()
        root.pad(16, 6, 16, 0)
        tabRow = c.hbox()
        root.add(tabRow)
        val search = EditText(c)
        search.hint = t("Search")
        search.setTextColor(C.TEXT); search.setHintTextColor(C.MUTED); search.setSingleLine(true)
        search.background = rr(C.GLASS, 14f, C.STROKE, 1f)
        search.pad(14, 10, 14, 10)
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { query = s?.toString()?.trim()?.lowercase() ?: ""; render() }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        root.add(search, t = 10)
        chipScroll = HorizontalScrollView(c); chipScroll.isHorizontalScrollBarEnabled = false
        chipRow = c.hbox(); chipScroll.addView(chipRow)
        root.add(chipScroll, t = 10)
        queueBar = c.hbox()
        root.add(queueBar, t = 6)
        val sv = android.widget.ScrollView(c); sv.isVerticalScrollBarEnabled = false
        listBox = c.vbox(); listBox.pad(0, 6, 0, 20)
        sv.addView(listBox)
        root.add(sv, h = 0, weight = 1f)
        renderTabs(); render()
        return root
    }

    private fun renderTabs() {
        tabRow.removeAllViews()
        listOf("Music", "Soundscapes", "Favourites").forEachIndexed { i, n ->
            tabRow.add(ctx.chip(t(n), tab == i) { tab = i; Prefs0.tab = i; category = "all"; renderTabs(); render() }, r = 8)
        }
    }

    private fun render() {
        updaters.clear()
        listBox.removeAllViews()
        chipRow.removeAllViews()
        val c = ctx
        val data = Catalog.data
        // category chips
        if (tab == 0) {
            chipRow.add(c.chip(t("All"), category == "all") { category = "all"; render() }, r = 8)
            for (cat in data.trackCategories) chipRow.add(c.chip(cat.title, category == cat.id) { category = cat.id; render() }, r = 8)
            chipScroll.visibility = View.VISIBLE
        } else if (tab == 1) {
            chipRow.add(c.chip(t("All"), category == "all") { category = "all"; render() }, r = 8)
            for (cat in data.scapeGroups) chipRow.add(c.chip(cat.title, category == cat.id) { category = cat.id; render() }, r = 8)
            chipScroll.visibility = View.VISIBLE
        } else chipScroll.visibility = View.GONE

        // queue bar
        queueBar.removeAllViews()
        if (Player.queue.isNotEmpty() && tab == 0) {
            queueBar.add(c.text("${t("Queue")}: ${Player.queue.size} ${t("tracks")}", 12.5f, C.GOLD, medium = true), w = 0, weight = 1f)
            queueBar.add(c.text(t("Clear"), 12.5f, C.MUTED, medium = true).also { it.onTap { Player.clearQueue(); render() } })
        }

        when (tab) {
            0 -> renderTracks(data.tracks)
            1 -> renderScapes(data.scapes)
            else -> renderFavourites()
        }
    }

    private fun matchTrack(t: Track) = (category == "all" || t.category == category) &&
        (query.isEmpty() || t.title.lowercase().contains(query) || t.description.lowercase().contains(query) || t.category.replace('_', ' ').contains(query))

    private fun matchScape(s: Scape) = (category == "all" || s.group == category) &&
        (query.isEmpty() || s.title.lowercase().contains(query) || s.description.lowercase().contains(query) || s.group.contains(query))

    private fun renderTracks(all: List<Track>) {
        if (query.isEmpty() && category == "all") {
            val recent = UserData.recent().filter { it.startsWith("track:") }.mapNotNull { Catalog.data.track(it.removePrefix("track:")) }.take(4)
            if (recent.isNotEmpty()) {
                listBox.add(ctx.sectionTitle("RECENTLY PLAYED"), b = 8)
                for (tr in recent) listBox.add(trackRow(tr), b = 8)
                listBox.add(ctx.sectionTitle("ALL TRACKS"), t = 10, b = 8)
            }
        }
        val items = all.filter { matchTrack(it) }
        if (items.isEmpty()) listBox.add(ctx.text(t("No tracks match your search."), 14f, C.MUTED), t = 20)
        for (tr in items) listBox.add(trackRow(tr), b = 8)
    }

    private fun renderScapes(all: List<Scape>) {
        // live mix panel
        val layers = Player.mixLayers.filter { it.kind == "scape" }
        if (layers.isNotEmpty() && (Player.source == Source.SOUNDSCAPE || Player.source == Source.MIX)) {
            val p = ctx.card(14)
            p.add(ctx.text(t("NOW MIXING"), 10.5f, C.GOLD, medium = true))
            for (l in layers) {
                val r = ctx.hbox()
                r.add(ctx.text(l.label, 13f, medium = true), w = dp(110))
                val s = SliderView(ctx); s.value = l.slot.gain
                s.onChange = { v, _ -> l.slot.gain = v }
                r.add(s, w = 0, weight = 1f)
                r.add(ctx.iconButton(Glyph.CLOSE, 30, C.MUTED) { Player.removeLayer(l); render() }, w = dp(30), h = dp(30))
                p.add(r, t = 6)
            }
            listBox.add(p, b = 12)
        }
        val items = all.filter { matchScape(it) }
        if (items.isEmpty()) listBox.add(ctx.text(t("No soundscapes match your search."), 14f, C.MUTED), t = 20)
        for (s in items) listBox.add(scapeRow(s), b = 8)
    }

    private fun renderFavourites() {
        val favs = UserData.favourites()
        var any = false
        for ((kind, id) in favs) {
            if (kind == "track") Catalog.data.track(id)?.let { if (matchTrack(it)) { listBox.add(trackRow(it), b = 8); any = true } }
            if (kind == "scape") Catalog.data.scape(id)?.let { if (matchScape(it)) { listBox.add(scapeRow(it), b = 8); any = true } }
        }
        if (!any) listBox.add(ctx.text(t("Tap the heart on any track or soundscape to save it here."), 14f, C.MUTED), t = 20)
    }

    private fun rowShell(art: ArtView, title: String, desc: String, meta: String, premium: Boolean, favKind: String, id: String,
                         isCurrent: () -> Boolean, onPlay: () -> Unit, extra: View?): LinearLayout {
        val c = ctx
        val row = c.hbox()
        row.background = rr(C.GLASS, 16f, C.STROKE, 1f)
        row.pad(10)
        row.add(art, w = dp(60), h = dp(60), r = 12)
        val col = c.vbox()
        val titleRow = c.hbox()
        val tt = c.text(title, 14.5f, bold = true); tt.maxLines = 1; tt.ellipsize = TextUtils.TruncateAt.END
        titleRow.add(tt, w = 0, weight = 1f)
        titleRow.add(c.badge(if (premium) "PREMIUM" else "FREE", if (premium) C.GOLD else C.GREEN), l = 6)
        col.add(titleRow)
        val d = c.text(desc, 12f, C.MUTED); d.maxLines = 1; d.ellipsize = TextUtils.TruncateAt.END
        col.add(d, t = 3)
        col.add(c.text(meta, 11f, C.PURPLE, medium = true), t = 3)
        row.add(col, w = 0, weight = 1f)
        val acts = c.vbox(); acts.gravity = Gravity.CENTER
        val top = c.hbox()
        val fav = c.iconButton(if (UserData.isFav(favKind, id)) Glyph.HEART else Glyph.HEART_O, 32, if (UserData.isFav(favKind, id)) C.RED else C.MUTED, 0) {}
        fav.onTap {
            val now = UserData.toggleFav(favKind, id)
            fav.set(if (now) Glyph.HEART else Glyph.HEART_O, if (now) C.RED else C.MUTED)
            if (tab == 2) render()
        }
        top.add(fav, w = dp(32), h = dp(32))
        if (extra != null) top.add(extra, w = dp(32), h = dp(32), l = 2)
        acts.add(top)
        val play = c.iconButton(Glyph.PLAY, 38, C.ON_GOLD, C.GOLD) { onPlay() }
        acts.add(play, w = dp(38), h = dp(38), t = 4)
        row.add(acts, l = 6)
        row.onTap { onPlay() }
        updaters.add {
            val cur = isCurrent()
            play.set(if (cur && Player.isPlaying) Glyph.PAUSE else Glyph.PLAY, C.ON_GOLD)
            row.background = if (cur) rr(withAlpha(C.GOLD, 0.10f), 16f, C.GOLD, 1f) else rr(C.GLASS, 16f, C.STROKE, 1f)
        }
        return row
    }

    private fun trackRow(t: Track): View {
        val c = ctx
        val locked = Account.locked(t.premium)
        val art = ArtView(c, t.art1, t.art2, t.id.hashCode(), locked)
        val q = c.iconButton(Glyph.QUEUE, 32, C.MUTED, 0) { Player.enqueue(t.id); toast(c, "${t.title} ${t("added to queue")}"); }
        val cat = Catalog.data.categories.firstOrNull { it.id == t.category }?.title ?: t.category
        val row = rowShell(art, t.title, t.description, "$cat · ${fmtDuration(t.durationSec)}", t.premium, "track", t.id,
            { Player.source == Source.TRACK && Player.currentTrack?.id == t.id }, { playTrack(t) }, q)
        updaters.forEach { it() }
        return row
    }

    private fun scapeRow(s: Scape): View {
        val c = ctx
        val locked = Account.locked(s.premium)
        val art = ArtView(c, s.art1, s.art2, s.id.hashCode(), locked)
        val add = c.iconButton(Glyph.PLUS, 32, C.MUTED, 0) {
            if (locked) { requirePremium("\"${s.title}\""); return@iconButton }
            if (!Account.canMix && Player.mixLayers.isNotEmpty()) { requirePremium(t("Mixing several sounds")); return@iconButton }
            Player.addToMix(s); render()
        }
        val grp = Catalog.data.categories.firstOrNull { it.id == s.group }?.title ?: s.group
        val row = rowShell(art, s.title, s.description, "$grp · ${t("loops continuously")}", s.premium, "scape", s.id,
            { Player.mixLayers.any { it.slot.id == "scape:${s.id}" } && Player.isPlaying }, { playScape(s) }, add)
        updaters.forEach { it() }
        return row
    }

    override fun onPlayerChanged() {
        for (u in updaters) u()
    }

    override fun onDataChanged() { renderTabs(); render() }
}
