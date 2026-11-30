package com.dragon729.resonance.ui

import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.audio.Source
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Backend
import com.dragon729.resonance.data.Catalog
import com.dragon729.resonance.data.Scape
import com.dragon729.resonance.data.Track
import com.dragon729.resonance.data.UserData
import java.util.Calendar

fun fmtDuration(sec: Int): String {
    val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
}

fun fmtMinutes(totalSec: Long): String {
    val m = totalSec / 60
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
}

/** Shows an upgrade prompt and returns false when the account is not premium. */
fun Screen.requirePremium(feature: String): Boolean {
    if (Account.isPremium) return true
    Dialogs.confirm(ctx, t("Premium feature"), "$feature ${t("is part of Premium. Plans start at ₹2 for a day.")}", t("See plans")) { ctx.push(PremiumScreen(ctx)) }
    return false
}

/** Plays (or pauses, if it is already the current item) a track, respecting premium locks. */
fun Screen.playTrack(tr: Track) {
    if (Account.locked(tr.premium)) { requirePremium("\"${tr.title}\""); return }
    if (Player.source == Source.TRACK && Player.currentTrack?.id == tr.id) { Player.toggle(); return }
    Player.startTrack(tr)
}

fun Screen.playScape(s: Scape) {
    if (Account.locked(s.premium)) { requirePremium("\"${s.title}\""); return }
    if (Player.source == Source.SOUNDSCAPE && Player.currentScape?.id == s.id) { Player.toggle(); return }
    Player.startScape(s)
}

/** Time-of-day + listening-history based suggestions. */
fun recommendTracks(limit: Int): List<Track> {
    val all = Catalog.data.tracks
    if (all.isEmpty()) return emptyList()
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val byTime = when {
        hour >= 22 || hour < 5 -> "deep_sleep"
        hour < 12 -> "focus"
        hour < 18 -> "focus"
        else -> "relaxation"
    }
    val counts = HashMap<String, Int>()
    for (s in UserData.sessions.items) if (s.kind == "track" && s.refId != null) counts[s.refId] = (counts[s.refId] ?: 0) + 1
    val favCat = all.filter { counts.containsKey(it.id) }.groupBy { it.category }.maxByOrNull { e -> e.value.sumOf { counts[it.id] ?: 0 } }?.key
    val ordered = all.sortedWith(compareBy<Track> { if (it.category == byTime) 0 else if (it.category == favCat) 1 else 2 }
        .thenBy { if (Account.locked(it.premium)) 1 else 0 })
    return ordered.take(limit)
}

/** Sign-in has been removed; actions that need an account only show a message. */
object AuthDialog {
    fun show(act: MainActivity, onDone: () -> Unit = {}) {
        toast(act, t("This feature is currently unavailable."))
    }
}

fun LinearLayout.rowSpace(ctx: android.content.Context, h: Int = 12) { add(ctx.spacer(h)) }

fun Screen.headline(text: String, sub: String? = null): View {
    val c = ctx.vbox()
    c.add(ctx.text(t(text), 22f, bold = true))
    if (sub != null) c.add(ctx.text(t(sub), 13f, C.MUTED), t = 4)
    return c
}

fun centerRow(ctx: android.content.Context): LinearLayout { val r = ctx.hbox(); r.gravity = Gravity.CENTER; return r }
