package com.dragon729.resonance.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.audio.Source
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Journey
import com.dragon729.resonance.data.Stage
import com.dragon729.resonance.data.UserData
import com.dragon729.resonance.data.newId

/** Guided multi-stage journeys (built-in + custom). */
class JourneysScreen(act: MainActivity) : Screen(act) {
    override val isTab = true
    override val bgVariant = 3
    override val title = "Journeys"
    private lateinit var activeBox: LinearLayout
    private lateinit var listBox: LinearLayout
    private var progressBar: View? = null
    private var stageLabel: TextView? = null
    private var lastKey = ""

    private val kinds = listOf("relax" to "Relaxation", "alpha" to "Alpha experience", "beta" to "Beta experience", "theta" to "Theta experience",
        "delta" to "Delta experience", "gamma" to "Gamma experience", "breathe" to "Breathing session", "ambient" to "Gentle ambient audio", "cooldown" to "Cooldown")

    override fun build(): View = page {
        val c = ctx
        add(headline("Audio Journeys", "Multi-stage sessions that move through frequency ranges automatically."))
        activeBox = c.vbox(); add(activeBox, t = 12)
        add(c.sectionTitle("JOURNEYS"), t = 18, b = 8)
        listBox = c.vbox(); add(listBox)
        add(c.goldButton("Create custom journey") { editJourney(null) }, t = 12)
        add(c.text(t("Journeys are audio experiences for relaxation and focus, not medical treatment."), 11.5f, C.MUTED), t = 16)
        renderActive(); renderList()
    }

    private fun renderActive() {
        activeBox.removeAllViews()
        progressBar = null; stageLabel = null
        val j = Player.currentJourney
        if (Player.source != Source.JOURNEY || j == null) return
        val c = ctx
        val card = c.card(14)
        card.background = rr(withAlpha(C.GOLD, 0.10f), 18f, C.GOLD, 1f)
        card.add(c.text(t("NOW PLAYING"), 10.5f, C.GOLD, medium = true))
        card.add(c.text(j.name, 17f, bold = true), t = 4)
        val sl = c.text("", 13f, C.MUTED); stageLabel = sl
        card.add(sl, t = 4)
        val pb = object : View(c) {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            val r = android.graphics.RectF()
            override fun onDraw(cv: android.graphics.Canvas) {
                p.color = C.STROKE; r.set(0f, 0f, width.toFloat(), height.toFloat()); cv.drawRoundRect(r, height / 2f, height / 2f, p)
                p.color = C.GOLD; r.set(0f, 0f, width * Player.journeyProgress(), height.toFloat()); cv.drawRoundRect(r, height / 2f, height / 2f, p)
            }
        }
        progressBar = pb
        card.add(pb, h = dp(6), t = 10)
        val st = c.hbox()
        st.add(c.goldButton(if (Player.isPlaying) "Pause" else "Resume") { Player.toggle(); renderActive() }, w = 0, weight = 1f, r = 6)
        st.add(c.ghostButton("Stop") { Player.stop(); renderActive() }, w = 0, weight = 1f, l = 6)
        card.add(st, t = 12)
        if (Player.breathingActive) {
            card.add(c.text(t("Breathing stage: inhale 4 s · hold 4 s · exhale 6 s"), 12.5f, C.PURPLE, medium = true), t = 10)
        }
        activeBox.add(card)
        updateActive()
    }

    private fun updateActive() {
        val j = Player.currentJourney ?: return
        val st = Player.stageOrNull()
        stageLabel?.text = "${t("Stage")} ${Player.stageIndex + 1}/${j.stages.size}: ${st?.name ?: ""} · ${FreqRules.fmt(Player.beat)} Hz"
        progressBar?.invalidate()
    }

    private fun renderList() {
        listBox.removeAllViews()
        val all = ArrayList<Journey>(Journey.builtins); all.addAll(UserData.journeys.items)
        for (j in all) listBox.add(journeyCard(j), b = 10)
    }

    private fun journeyCard(j: Journey): View {
        val c = ctx
        val custom = !j.builtin && UserData.journeys.items.contains(j)
        val locked = Account.locked(j.premium)
        val card = c.card(14)
        val top = c.hbox()
        val col = c.vbox()
        val tr = c.hbox()
        tr.add(c.text(j.name, 16f, bold = true))
        tr.add(c.badge(if (j.premium) "PREMIUM" else if (custom) "CUSTOM" else "FREE", if (j.premium) C.GOLD else if (custom) C.PURPLE else C.GREEN), l = 8)
        col.add(tr)
        col.add(c.text("${j.totalMinutes.toInt()} min · ${j.stages.size} ${t("stages")}", 12f, C.PURPLE, medium = true), t = 3)
        top.add(col, w = 0, weight = 1f)
        top.add(c.iconButton(Glyph.PLAY, 42, C.ON_GOLD, C.GOLD) { start(j, locked) }, w = dp(42), h = dp(42))
        card.add(top)
        if (j.description.isNotBlank()) card.add(c.text(j.description, 12.5f, C.MUTED), t = 6)
        for ((i, s) in j.stages.withIndex()) card.add(c.text("${i + 1}. ${s.name} – ${fmtMin(s.minutes)}", 12.5f), t = if (i == 0) 8 else 3)
        if (custom) {
            val acts = c.hbox()
            acts.add(c.text(t("Edit"), 12.5f, C.GOLD, medium = true).also { it.onTap { editJourney(j) } }, r = 18)
            acts.add(c.text(t("Delete"), 12.5f, C.RED, medium = true).also { it.onTap { Dialogs.confirm(ctx, t("Delete journey?"), j.name, t("Delete")) { UserData.journeys.items.remove(j); UserData.journeys.save(); renderList() } } })
            card.add(acts, t = 10)
        }
        return card
    }

    private fun fmtMin(m: Double) = if (m == m.toInt().toDouble()) "${m.toInt()} min" else String.format("%.1f min", m)

    private fun start(j: Journey, locked: Boolean) {
        if (locked) { requirePremium("\"${j.name}\""); return }
        Player.startJourney(j)
        ctx.window.decorView.postDelayed({ renderActive() }, 450)
    }

    private fun editJourney(existing: Journey?) {
        if (!Account.canCustomJourney) { requirePremium(t("Custom journeys")); return }
        val c = ctx
        val j = existing ?: Journey(newId(), "My journey", "", mutableListOf(Stage.template("relax", 5.0), Stage.template("alpha", 10.0)))
        val work = j.stages.map { Stage(it.name, it.kind, it.beatStart, it.beatEnd, it.minutes, it.carrier, it.scapeId) }.toMutableList()
        var name = j.name
        val v = c.vbox(); v.pad(18, 16, 18, 6)
        v.add(c.text(t(if (existing == null) "New journey" else "Edit journey"), 19f, bold = true))
        val nameBtn = c.text("${t("Name")}: $name", 14f, C.GOLD, medium = true)
        v.add(nameBtn, t = 10)
        val sv = android.widget.ScrollView(c)
        val box = c.vbox(); sv.addView(box)
        v.add(sv, h = dp(330), t = 8)
        fun redraw() {
            box.removeAllViews()
            work.forEachIndexed { i, s ->
                val r = c.hbox(); r.background = rr(C.GLASS, 12f, C.STROKE, 1f); r.pad(10)
                val col = c.vbox()
                col.add(c.text("${i + 1}. ${s.name}", 13.5f, medium = true))
                col.add(c.text("${FreqRules.fmt(s.beatStart)}→${FreqRules.fmt(s.beatEnd)} Hz", 11.5f, C.PURPLE), t = 2)
                r.add(col, w = 0, weight = 1f)
                r.add(c.iconButton(Glyph.MINUS, 30, C.TEXT, 0) { if (s.minutes > 1.0) { s.minutes -= if (s.minutes > 10) 5.0 else 1.0; redraw() } }, w = dp(30), h = dp(30))
                r.add(c.text(fmtMin(s.minutes), 12.5f, C.GOLD, medium = true, gravity = android.view.Gravity.CENTER), w = dp(60))
                r.add(c.iconButton(Glyph.PLUS, 30, C.TEXT, 0) { if (s.minutes < 120.0) { s.minutes += if (s.minutes >= 10) 5.0 else 1.0; redraw() } }, w = dp(30), h = dp(30))
                r.add(c.iconButton(Glyph.CLOSE, 30, C.RED, 0) { if (work.size > 1) { work.removeAt(i); redraw() } }, w = dp(30), h = dp(30))
                box.add(r, b = 6)
            }
            box.add(c.ghostButton("Add stage") {
                Dialogs.choose(c, t("Stage type"), kinds.map { t(it.second) }) { k -> work.add(Stage.template(kinds[k].first, 5.0)); redraw() }
            }, t = 4)
        }
        redraw()
        nameBtn.onTap { Dialogs.input(c, t("Journey name"), t("Name"), name) { n -> if (n.isNotBlank()) { name = n.take(40); nameBtn.text = "${t("Name")}: $name" } } }
        Dialogs.custom(c, v, "Save") {
            j.name = name
            j.stages.clear(); j.stages.addAll(work)
            if (existing == null) UserData.journeys.items.add(j)
            UserData.journeys.save()
            renderList()
            true
        }
    }

    override fun onPlayerChanged() {
        val key = "${Player.source}:${Player.currentJourney?.id}:${Player.isPlaying}"
        if (key != lastKey) { lastKey = key; renderActive() } else updateActive()
    }
    override fun onShow() { lastKey = ""; renderActive() }
}
