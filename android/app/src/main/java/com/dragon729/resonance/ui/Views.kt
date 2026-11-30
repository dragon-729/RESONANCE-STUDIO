package com.dragon729.resonance.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.data.Bands
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Circular frequency dial (0.5–100 Hz on a logarithmic 270° arc). Dragging around the ring changes the frequency.
 * The glow ring follows the REAL output level of the audio engine.
 */
class DialView(ctx: Context) : View(ctx) {
    var freq = 10.0
        set(v) { field = v.coerceIn(Bands.MIN_HZ, Bands.MAX_HZ); invalidate() }
    var progress = -1f          // 0..1 session/timer progress ring, <0 hides
    var playing = false
        set(v) { field = v; if (v) postInvalidateOnAnimation() else invalidate() }
    var bandLocked: (Int) -> Boolean = { false }
    var onFreq: ((Double) -> Unit)? = null
    var onRelease: (() -> Unit)? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val start = 135f
    private val sweep = 270f
    private val span = ln(Bands.MAX_HZ / Bands.MIN_HZ)
    private var level = 0f
    private var lastFrame = 0L
    private val numFace = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val medFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private fun fracOf(hz: Double): Float = (ln(hz / Bands.MIN_HZ) / span).toFloat().coerceIn(0f, 1f)
    private fun hzOf(f: Float): Double = Bands.MIN_HZ * Math.exp(f * span)

    override fun onMeasure(w: Int, h: Int) {
        val s = resolveSize(dp(320), w)
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat()
        val cx = w / 2f; val cy = height / 2f
        val stroke = dpf(14f)
        val r = w / 2f - dpf(26f)
        rect.set(cx - r, cy - r, cx + r, cy + r)

        // real playback level → glow
        if (playing) { val target = min(1f, Player.engine.rms * 3.2f); level += (target - level) * 0.25f } else level += (0f - level) * 0.2f
        if (level > 0.01f) {
            p.style = Paint.Style.FILL
            val gr = (r * (0.62f + 0.12f * level)).coerceAtLeast(1f)
            p.shader = RadialGradient(cx, cy, gr, intArrayOf(withAlpha(C.PURPLE, 0.30f * level + 0.06f), 0x00000000), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, gr, p)
            p.shader = null
        }

        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = stroke
        // base track
        p.color = C.STROKE
        c.drawArc(rect, start, sweep, false, p)
        // band segments
        val f = floatArrayOf(0f, fracOf(4.0), fracOf(8.0), fracOf(13.0), fracOf(30.0), 1f)
        val cur = fracOf(freq)
        for (i in 0 until 5) {
            val a0 = f[i]; val a1 = f[i + 1]
            val col = Bands.all[i].color
            val locked = bandLocked(i)
            val gap = 0.004f
            // dim full segment
            p.color = withAlpha(col, if (locked) 0.18f else 0.34f)
            p.strokeCap = Paint.Cap.BUTT
            c.drawArc(rect, start + sweep * (a0 + gap), sweep * (a1 - a0 - 2 * gap), false, p)
            // bright part up to the current value
            if (!locked && cur > a0) {
                p.color = col
                c.drawArc(rect, start + sweep * (a0 + gap), sweep * (min(cur, a1) - a0 - gap), false, p)
            }
        }
        // ticks + band letters
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = dpf(1.5f)
        p.color = C.MUTED
        for (i in 1..4) {
            val ang = Math.toRadians((start + sweep * f[i]).toDouble())
            c.drawLine(cx + ((r - stroke) * cos(ang)).toFloat(), cy + ((r - stroke) * sin(ang)).toFloat(), cx + ((r - stroke * 1.5f) * cos(ang)).toFloat(), cy + ((r - stroke * 1.5f) * sin(ang)).toFloat(), p)
        }
        // optional progress ring (inner)
        if (progress >= 0f) {
            val r2 = r - stroke * 2.2f
            rect.set(cx - r2, cy - r2, cx + r2, cy + r2)
            p.strokeWidth = dpf(3f); p.color = C.STROKE
            c.drawArc(rect, start, sweep, false, p)
            p.color = C.GOLD
            c.drawArc(rect, start, sweep * progress.coerceIn(0f, 1f), false, p)
            rect.set(cx - r, cy - r, cx + r, cy + r)
        }
        // thumb
        val ang = Math.toRadians((start + sweep * cur).toDouble())
        val tx = cx + (r * cos(ang)).toFloat(); val ty = cy + (r * sin(ang)).toFloat()
        p.style = Paint.Style.FILL
        p.color = withAlpha(C.GOLD, 0.25f + 0.25f * level)
        c.drawCircle(tx, ty, dpf(20f) + dpf(6f) * level, p)
        p.color = C.GOLD
        c.drawCircle(tx, ty, dpf(11f), p)
        p.color = C.BG
        c.drawCircle(tx, ty, dpf(4f), p)

        // centre text
        val band = Bands.of(freq)
        p.style = Paint.Style.FILL
        p.textAlign = Paint.Align.CENTER
        p.typeface = numFace
        p.color = C.TEXT
        p.textSize = dpf(52f)
        val label = if (freq < 10) String.format("%.2f", freq) else if (freq < 100) String.format("%.1f", freq) else "100"
        c.drawText(label, cx, cy + dpf(6f), p)
        p.typeface = medFace
        p.textSize = dpf(15f); p.color = C.MUTED
        c.drawText("Hz", cx, cy + dpf(28f), p)
        p.textSize = dpf(14f); p.color = band.color; p.letterSpacing = 0.15f
        c.drawText(band.name, cx, cy - dpf(44f), p)
        p.letterSpacing = 0f

        if (playing) {
            // cap at ~30 fps to keep battery usage low
            if (now - lastFrame >= 28) { lastFrame = now; postInvalidateOnAnimation() } else postInvalidateDelayed(16)
        } else if (level > 0.01f) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cx = width / 2f; val cy = height / 2f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val dx = e.x - cx; val dy = e.y - cy
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    // only grab touches near the ring so the centre stays free
                    if (sqrt(dx * dx + dy * dy) < width * 0.28f) return false
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                var a = (deg - start + 360f) % 360f
                if (a > sweep) a = if (a - sweep < (360f - sweep) / 2f) sweep else 0f
                onFreq?.invoke(hzOf(a / sweep))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { onRelease?.invoke(); return true }
        }
        return super.onTouchEvent(e)
    }

    companion object {
        fun sliderToHz(v: Float): Double = Bands.MIN_HZ * (Bands.MAX_HZ / Bands.MIN_HZ).pow(v.toDouble())
        fun hzToSlider(hz: Double): Float = (ln(hz / Bands.MIN_HZ) / ln(Bands.MAX_HZ / Bands.MIN_HZ)).toFloat().coerceIn(0f, 1f)
    }
}

/** Spectrum bars driven by the real FFT of the audio output. */
class VisualizerView(ctx: Context) : View(ctx) {
    private val n = 32
    private val raw = FloatArray(n)
    private val smooth = FloatArray(n)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var shader: Shader? = null
    private var last = 0L
    var active = false
        set(v) { field = v; if (v) postInvalidateOnAnimation() }

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(resolveSize(dp(300), w), dp(84)) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shader = android.graphics.LinearGradient(0f, h.toFloat(), 0f, 0f, C.PURPLE, C.GOLD, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (active) Player.readSpectrum(raw) else java.util.Arrays.fill(raw, 0f)
        var any = false
        for (i in 0 until n) {
            val t = raw[i]
            smooth[i] += (t - smooth[i]) * (if (t > smooth[i]) 0.5f else 0.12f)
            if (smooth[i] > 0.01f) any = true
        }
        val w = width.toFloat(); val h = height.toFloat()
        val gap = dpf(3f)
        val bw = (w - gap * (n - 1)) / n
        p.style = Paint.Style.FILL
        p.shader = shader
        for (i in 0 until n) {
            val bh = max(dpf(3f), smooth[i] * h)
            val x = i * (bw + gap)
            rect.set(x, h - bh, x + bw, h)
            c.drawRoundRect(rect, bw / 2f, bw / 2f, p)
        }
        p.shader = null
        if (active || any) { if (now - last >= 30) { last = now; postInvalidateOnAnimation() } else postInvalidateDelayed(16) }
    }
}

/** Slowly drifting colour glows behind each section. Animates at low frame-rate and only while audio plays. */
class BackgroundView(ctx: Context) : View(ctx) {
    var variant = 0
        set(v) { field = v; rebuild(); invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var s1: Shader? = null
    private var s2: Shader? = null
    private var s3: Shader? = null
    private var last = 0L
    var animate = false
        set(v) { field = v; if (v) postInvalidateOnAnimation() }

    private fun palette(): IntArray = when (variant) {
        1 -> intArrayOf(C.BLUE, C.PURPLE, C.GOLD)
        2 -> intArrayOf(C.GREEN, C.BLUE, C.PURPLE)
        3 -> intArrayOf(C.PURPLE, C.GOLD, C.BLUE)
        else -> intArrayOf(C.GOLD, C.PURPLE, C.BLUE)
    }

    private fun rebuild() {
        val w = width.toFloat(); if (w <= 0f) return
        val pal = palette()
        val a = if (C.dark) 0.30f else 0.22f
        val rad = w * 0.75f
        s1 = RadialGradient(0f, 0f, rad, intArrayOf(withAlpha(pal[0], a), 0), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        s2 = RadialGradient(0f, 0f, rad, intArrayOf(withAlpha(pal[1], a), 0), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        s3 = RadialGradient(0f, 0f, rad * 0.8f, intArrayOf(withAlpha(pal[2], a * 0.8f), 0), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { rebuild() }

    override fun onDraw(c: Canvas) {
        c.drawColor(C.BG)
        val w = width.toFloat(); val h = height.toFloat()
        val t = SystemClock.uptimeMillis() / 1000.0
        p.style = Paint.Style.FILL
        fun blob(s: Shader?, x: Float, y: Float) { if (s == null) return; p.shader = s; c.save(); c.translate(x, y); c.drawCircle(0f, 0f, w * 0.75f, p); c.restore() }
        blob(s1, (w * (0.2 + 0.1 * sin(t * 0.11))).toFloat(), (h * (0.12 + 0.05 * cos(t * 0.09))).toFloat())
        blob(s2, (w * (0.95 + 0.08 * cos(t * 0.07))).toFloat(), (h * (0.5 + 0.08 * sin(t * 0.08))).toFloat())
        blob(s3, (w * (0.1 + 0.1 * sin(t * 0.06))).toFloat(), (h * (0.95 + 0.04 * cos(t * 0.1))).toFloat())
        p.shader = null
        if (animate) { val now = SystemClock.uptimeMillis(); if (now - last >= 50) { last = now; postInvalidateOnAnimation() } else postInvalidateDelayed(30) }
    }
}

/** Simple rounded bar chart (values in minutes). */
class BarChartView(ctx: Context) : View(ctx) {
    var values = FloatArray(0)
        set(v) { field = v; invalidate() }
    var labels: List<String> = emptyList()
        set(v) { field = v; invalidate() }
    var accent = C.GOLD
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(resolveSize(dp(300), w), dp(170)) }

    private fun fmt(m: Float): String = if (m >= 60f) String.format("%.1fh", m / 60f) else "${m.toInt()}m"

    override fun onDraw(c: Canvas) {
        val n = values.size
        if (n == 0) return
        val w = width.toFloat(); val h = height.toFloat()
        val top = dpf(18f); val bottom = dpf(22f)
        val maxV = max(1f, values.maxOrNull() ?: 1f)
        val gap = dpf(8f)
        val bw = (w - gap * (n + 1)) / n
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        for (i in 0 until n) {
            val x = gap + i * (bw + gap)
            val bh = max(dpf(3f), (h - top - bottom) * values[i] / maxV)
            rect.set(x, h - bottom - bh, x + bw, h - bottom)
            p.style = Paint.Style.FILL
            p.color = if (values[i] == maxV && maxV > 1f) accent else withAlpha(accent, 0.45f)
            c.drawRoundRect(rect, dpf(6f), dpf(6f), p)
            p.textSize = dpf(10f); p.color = C.MUTED
            if (i < labels.size) c.drawText(labels[i], x + bw / 2, h - dpf(6f), p)
            if (values[i] > 0f) { p.color = C.TEXT; p.textSize = dpf(10f); c.drawText(fmt(values[i]), x + bw / 2, h - bottom - bh - dpf(4f), p) }
        }
    }
}

class DonutView(ctx: Context) : View(ctx) {
    class Seg(val label: String, val value: Float, val color: Int)
    var segs: List<Seg> = emptyList()
        set(v) { field = v; invalidate() }
    var centerTop = ""
    var centerBottom = ""
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onMeasure(w: Int, h: Int) { val s = min(resolveSize(dp(170), w), dp(170)); setMeasuredDimension(s, s) }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val st = dpf(18f)
        rect.set(st, st, w - st, w - st)
        p.style = Paint.Style.STROKE; p.strokeWidth = st
        val total = segs.sumOf { it.value.toDouble() }.toFloat()
        if (total <= 0f) { p.color = C.STROKE; c.drawArc(rect, 0f, 360f, false, p) }
        else {
            var a = -90f
            for (s in segs) { val sw = 360f * s.value / total; p.color = s.color; c.drawArc(rect, a + 1.5f, max(0.5f, sw - 3f), false, p); a += sw }
        }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
        p.color = C.TEXT; p.textSize = dpf(22f); p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        c.drawText(centerTop, w / 2, w / 2 + dpf(4f), p)
        p.color = C.MUTED; p.textSize = dpf(11f); p.typeface = Typeface.DEFAULT
        c.drawText(centerBottom, w / 2, w / 2 + dpf(22f), p)
    }
}

/** Breathing guide: circle grows on inhale, holds, shrinks on exhale. */
class BreathView(ctx: Context) : View(ctx) {
    var running = false
        set(v) { field = v; startAt = SystemClock.uptimeMillis(); if (v) postInvalidateOnAnimation() else invalidate() }
    var inhale = 4f
    var hold = 4f
    var exhale = 6f
    var rest = 2f
    private var startAt = 0L
    var phaseLabel = ""
        private set
    var onCycle: (() -> Unit)? = null
    private var lastCycle = 0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(w: Int, h: Int) { val s = resolveSize(dp(280), w); setMeasuredDimension(s, s) }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val cx = w / 2; val cy = height / 2f
        val maxR = w / 2f - dpf(12f); val minR = maxR * 0.45f
        var scale = 0f
        phaseLabel = if (running) "" else "Ready"
        if (running) {
            val t = (SystemClock.uptimeMillis() - startAt) / 1000f
            val cycle = inhale + hold + exhale + rest
            val cn = (t / cycle).toInt()
            if (cn != lastCycle) { lastCycle = cn; onCycle?.invoke() }
            val x = t % cycle
            fun ease(v: Float) = (0.5f - 0.5f * cos(Math.PI * v.coerceIn(0f, 1f))).toFloat()
            when {
                x < inhale -> { scale = ease(x / inhale); phaseLabel = "Inhale" }
                x < inhale + hold -> { scale = 1f; phaseLabel = "Hold" }
                x < inhale + hold + exhale -> { scale = 1f - ease((x - inhale - hold) / exhale); phaseLabel = "Exhale" }
                else -> { scale = 0f; phaseLabel = "Rest" }
            }
        }
        val r = (minR + (maxR - minR) * scale).coerceAtLeast(1f)
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(cx, cy, r, intArrayOf(withAlpha(C.PURPLE, 0.55f), withAlpha(C.GOLD, 0.15f)), floatArrayOf(0.3f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p)
        p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dpf(2f); p.color = C.GOLD
        c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dpf(1f); p.color = C.STROKE
        c.drawCircle(cx, cy, maxR, p)
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.color = C.TEXT; p.textSize = dpf(22f)
        p.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        c.drawText(t(phaseLabel), cx, cy + dpf(8f), p)
        if (running) postInvalidateOnAnimation()
    }
}
