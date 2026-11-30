package com.dragon729.resonance.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.data.Backend
import com.dragon729.resonance.data.Catalog
import com.dragon729.resonance.data.SessionRec
import com.dragon729.resonance.data.UserData
import com.dragon729.resonance.data.newId

/** Guided breathing exercise with an animated pacing circle. */
class BreathingScreen(act: MainActivity) : Screen(act) {
    override val title = "Breathing exercise"
    override val bgVariant = 2
    private lateinit var breath: BreathView
    private lateinit var startBtn: TextView
    private lateinit var info: TextView
    private lateinit var patternRow: LinearLayout
    private var pattern = 0
    private var startedAt = 0L
    private var cycles = 0
    private var withSound = true
    private var running = false

    private val patterns = listOf(
        Triple("Relax 4-4-6", floatArrayOf(4f, 4f, 6f, 2f), "Slow, even breathing"),
        Triple("Calm 4-7-8", floatArrayOf(4f, 7f, 8f, 1f), "Longer exhale"),
        Triple("Box 4-4-4", floatArrayOf(4f, 4f, 4f, 4f), "Even four-count box")
    )

    override fun build(): View = page {
        val c = ctx
        add(headline("Breathing exercise", "Follow the circle. Breathe in as it grows, hold, then breathe out as it shrinks."))
        breath = BreathView(c)
        breath.onCycle = { if (running) { cycles++; updateInfo() } }
        add(breath, t = 10)
        info = c.text("", 13f, C.MUTED, gravity = Gravity.CENTER)
        add(info, t = 6)
        patternRow = c.hbox()
        add(patternRow, t = 16)
        val snd = c.chip(t("Soft ambient sound"), withSound) { withSound = !withSound; renderPatterns() }
        add(snd, t = 10)
        startBtn = c.goldButton("Start") { toggle() }
        add(startBtn, t = 18)
        add(c.text(t("A simple relaxation exercise. If you feel dizzy or uncomfortable, stop and breathe normally."), 11.5f, C.MUTED), t = 14)
        renderPatterns(); updateInfo()
    }

    private fun renderPatterns() {
        patternRow.removeAllViews()
        patterns.forEachIndexed { i, p -> patternRow.add(ctx.chip(p.first, pattern == i) { if (!running) { pattern = i; renderPatterns(); updateInfo() } }, r = 8) }
    }

    private fun updateInfo() {
        info.text = if (running) "${t("Cycles")}: $cycles" else t(patterns[pattern].third)
    }

    private fun toggle() {
        if (!running) {
            val p = patterns[pattern].second
            breath.inhale = p[0]; breath.hold = p[1]; breath.exhale = p[2]; breath.rest = p[3]
            running = true; cycles = 0; startedAt = System.currentTimeMillis()
            breath.running = true
            startBtn.text = t("Stop")
            if (withSound) Catalog.data.scape("soft-wind")?.let { Player.startScape(it) }
        } else finish()
        updateInfo()
    }

    private fun finish() {
        running = false
        breath.running = false
        startBtn.text = t("Start")
        val secs = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
        if (secs >= 15) {
            UserData.sessions.items.add(SessionRec(newId(), startedAt, secs, "breathing", null, "breathing", 0.0, cycles >= 3))
            UserData.sessions.save(); Backend.syncSessions()
        }
        if (withSound) Player.stop()
        updateInfo()
    }

    override fun onHide() { if (running) finish() }
}
