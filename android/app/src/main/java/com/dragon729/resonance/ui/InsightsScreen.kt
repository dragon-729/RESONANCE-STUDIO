package com.dragon729.resonance.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Api
import com.dragon729.resonance.data.Catalog
import com.dragon729.resonance.data.SessionRec
import com.dragon729.resonance.data.UserData
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Personal listening dashboard built from the sessions stored on this device (and synced when signed in). */
class InsightsScreen(act: MainActivity) : Screen(act) {
    override val isTab = true
    override val bgVariant = 1
    override val title = "Insights"
    private lateinit var box: LinearLayout
    private var range = 0   // 0 daily, 1 weekly, 2 monthly

    override fun build(): View = page {
        add(headline("Your listening insights", "Stored privately on your device. You can delete your history at any time."))
        box = ctx.vbox()
        add(box, t = 12)
        render()
    }

    private fun startOfDay(ms: Long): Long {
        val c = Calendar.getInstance(); c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun render() {
        box.removeAllViews()
        val c = ctx
        val all = UserData.sessions.items
        val now = System.currentTimeMillis()
        val today0 = startOfDay(now)
        val total = all.sumOf { it.durationSec.toLong() }
        val todaySec = all.filter { it.startedAt >= today0 }.sumOf { it.durationSec.toLong() }

        // streak: consecutive days (ending today or yesterday) with a session
        val days = HashSet<Long>(); for (s in all) days.add(startOfDay(s.startedAt))
        var streak = 0
        var d = today0
        if (!days.contains(d)) d -= 86_400_000L
        while (days.contains(d)) { streak++; d -= 86_400_000L }
        val journeys = all.count { it.kind == "journey" && it.completed }

        val tiles = c.hbox()
        tiles.add(tile("Total listening time", fmtMinutes(total)), w = 0, weight = 1f, r = 6)
        tiles.add(tile("Today", fmtMinutes(todaySec)), w = 0, weight = 1f, l = 6)
        box.add(tiles)
        val tiles2 = c.hbox()
        tiles2.add(tile("Listening streak", "$streak ${t(if (streak == 1) "day" else "days")}"), w = 0, weight = 1f, r = 6)
        tiles2.add(tile("Completed journeys", "$journeys"), w = 0, weight = 1f, l = 6)
        box.add(tiles2, t = 12)

        if (!Account.advancedInsights) {
            val lock = c.card(14); lock.background = rr(withAlpha(C.GOLD, 0.12f), 16f, C.GOLD, 1f)
            lock.add(c.text(t("Charts, favourite categories and most-played tracks are part of Premium."), 13.5f, bold = true))
            lock.add(c.goldButton("See Premium plans") { ctx.push(PremiumScreen(ctx)) }, t = 10)
            box.add(lock, t = 16)
        } else {
            val seg = c.hbox()
            listOf("Daily", "Weekly", "Monthly").forEachIndexed { i, n -> seg.add(c.chip(t(n), range == i) { range = i; render() }, r = 8) }
            box.add(seg, t = 18)
            val card = c.card(14)
            val chart = BarChartView(c)
            val (vals, labels, caption) = series(all, today0)
            chart.values = vals; chart.labels = labels
            card.add(c.text(caption, 12f, C.MUTED))
            card.add(chart, t = 8)
            box.add(card, t = 10)

            // categories
            val catSec = HashMap<String, Long>()
            for (s in all) {
                val key = labelFor(s)
                catSec[key] = (catSec[key] ?: 0L) + s.durationSec
            }
            val palette = intArrayOf(C.GOLD, C.PURPLE, C.BLUE, C.GREEN, C.RED, 0xFF58C7F0.toInt(), 0xFFB58AF5.toInt())
            val sorted = catSec.entries.sortedByDescending { it.value }.take(6)
            box.add(c.sectionTitle("FAVOURITE CATEGORIES"), t = 20, b = 8)
            val cc = c.card(14)
            if (sorted.isEmpty()) cc.add(c.text(t("Play something to see your favourite categories."), 13f, C.MUTED))
            else {
                val dn = DonutView(c)
                dn.segs = sorted.mapIndexed { i, e -> DonutView.Seg(e.key, e.value.toFloat(), palette[i % palette.size]) }
                dn.centerTop = fmtMinutes(total); dn.centerBottom = t("total")
                val r = c.hbox()
                r.add(dn, w = dp(150), h = dp(150))
                val leg = c.vbox()
                sorted.forEachIndexed { i, e ->
                    val lr = c.hbox()
                    val dot = View(c); dot.background = rr(palette[i % palette.size], 5f)
                    lr.add(dot, w = dp(10), h = dp(10), r = 8)
                    lr.add(c.text("${e.key}  ${fmtMinutes(e.value)}", 12.5f))
                    leg.add(lr, b = 6)
                }
                r.add(leg, w = 0, weight = 1f, l = 14)
                cc.add(r)
            }
            box.add(cc)

            // most played
            box.add(c.sectionTitle("MOST-PLAYED TRACKS"), t = 20, b = 8)
            val counts = HashMap<String, Long>()
            for (s in all) if (s.kind == "track" && s.refId != null) counts[s.refId] = (counts[s.refId] ?: 0L) + s.durationSec
            val top = counts.entries.sortedByDescending { it.value }.take(5)
            val tc = c.card(14)
            if (top.isEmpty()) tc.add(c.text(t("No tracks played yet."), 13f, C.MUTED))
            top.forEachIndexed { i, e ->
                val title = Catalog.data.track(e.key)?.title ?: e.key
                val r = c.hbox()
                r.add(c.text("${i + 1}", 13f, C.GOLD, bold = true), w = dp(22))
                r.add(c.text(title, 13.5f, medium = true), w = 0, weight = 1f)
                r.add(c.text(fmtMinutes(e.value), 12.5f, C.MUTED))
                tc.add(r, b = if (i < top.size - 1) 10 else 0)
            }
            box.add(tc)
        }

        // history
        box.add(c.sectionTitle("SESSION HISTORY"), t = 20, b = 8)
        val hc = c.card(14)
        val recent = all.sortedByDescending { it.startedAt }.take(20)
        if (recent.isEmpty()) hc.add(c.text(t("Your sessions will appear here."), 13f, C.MUTED))
        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
        recent.forEachIndexed { i, s ->
            val r = c.hbox()
            val col = c.vbox()
            col.add(c.text(titleFor(s), 13.5f, medium = true))
            col.add(c.text(fmt.format(Date(s.startedAt)), 11.5f, C.MUTED), t = 2)
            r.add(col, w = 0, weight = 1f)
            r.add(c.text(fmtMinutes(s.durationSec.toLong()).let { if (s.durationSec < 60) "${s.durationSec}s" else it }, 12.5f, C.GOLD, medium = true))
            hc.add(r, b = if (i < recent.size - 1) 10 else 0)
        }
        box.add(hc)
        if (recent.isNotEmpty()) box.add(c.ghostButton("Delete listening history") { confirmDelete() }, t = 14)
    }

    private fun tile(label: String, value: String): View {
        val c = ctx
        val b = c.card(14)
        b.add(c.text(t(label), 11.5f, C.MUTED, medium = true))
        b.add(c.text(value, 22f, C.GOLD, bold = true), t = 6)
        return b
    }

    private fun labelFor(s: SessionRec): String = when (s.kind) {
        "track" -> Catalog.data.categories.firstOrNull { it.id == s.category }?.title ?: "Music"
        "soundscape" -> "Soundscapes"
        "journey" -> "Journeys"
        "mix" -> "Mixes"
        "breathing" -> "Breathing"
        else -> "Frequency"
    }

    private fun titleFor(s: SessionRec): String = when (s.kind) {
        "track" -> Catalog.data.track(s.refId)?.title ?: "Track"
        "soundscape" -> Catalog.data.scape(s.refId)?.title ?: "Soundscape"
        "journey" -> com.dragon729.resonance.data.Journey.builtins.firstOrNull { it.id == s.refId }?.name ?: UserData.journeys.items.firstOrNull { it.id == s.refId }?.name ?: "Journey"
        "mix" -> "Custom mix"
        "breathing" -> "Breathing exercise"
        else -> "Frequency ${FreqRules.fmt(s.frequencyHz)} Hz"
    }

    private fun series(all: List<SessionRec>, today0: Long): Triple<FloatArray, List<String>, String> {
        val day = 86_400_000L
        when (range) {
            0 -> {
                val v = FloatArray(7); val lb = ArrayList<String>()
                val f = SimpleDateFormat("EEE", Locale.getDefault())
                for (i in 0 until 7) {
                    val d0 = today0 - (6 - i) * day
                    v[i] = all.filter { it.startedAt >= d0 && it.startedAt < d0 + day }.sumOf { it.durationSec }.toFloat() / 60f
                    lb.add(f.format(Date(d0)).take(3))
                }
                return Triple(v, lb, t("Minutes per day · last 7 days"))
            }
            1 -> {
                val v = FloatArray(4); val lb = ArrayList<String>()
                for (i in 0 until 4) {
                    val w0 = today0 - (3 - i) * 7 * day - 6 * day
                    val w1 = w0 + 7 * day
                    v[i] = all.filter { it.startedAt >= w0 && it.startedAt < w1 }.sumOf { it.durationSec }.toFloat() / 60f
                    lb.add(if (i == 3) t("This wk") else "-${3 - i}w")
                }
                return Triple(v, lb, t("Minutes per week · last 4 weeks"))
            }
            else -> {
                val v = FloatArray(6); val lb = ArrayList<String>()
                val f = SimpleDateFormat("MMM", Locale.getDefault())
                for (i in 0 until 6) {
                    val c0 = Calendar.getInstance(); c0.timeInMillis = today0
                    c0.set(Calendar.DAY_OF_MONTH, 1); c0.add(Calendar.MONTH, -(5 - i))
                    val m0 = c0.timeInMillis
                    val c1 = Calendar.getInstance(); c1.timeInMillis = m0; c1.add(Calendar.MONTH, 1)
                    val m1 = c1.timeInMillis
                    v[i] = all.filter { it.startedAt >= m0 && it.startedAt < m1 }.sumOf { it.durationSec }.toFloat() / 60f
                    lb.add(f.format(Date(m0)))
                }
                return Triple(v, lb, t("Minutes per month · last 6 months"))
            }
        }
    }

    private fun confirmDelete() {
        Dialogs.confirm(ctx, t("Delete listening history?"), t("This removes your sessions from this device and from your account."), t("Delete")) {
            UserData.sessions.clear()
            if (Account.isLoggedIn) Api.call("DELETE", "/v1/sessions") { }
            render()
            toast(ctx, t("History deleted"))
        }
    }

    override fun onShow() { render() }
    override fun onPlayerChanged() { }
}
