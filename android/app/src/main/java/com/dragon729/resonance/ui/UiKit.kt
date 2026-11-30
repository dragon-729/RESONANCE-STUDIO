package com.dragon729.resonance.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Theme colours (switchable dark/light) and fixed brand accents. */
object C {
    const val GOLD = 0xFFE9A93F.toInt()
    const val GOLD_DARK = 0xFFB97F22.toInt()
    const val PURPLE = 0xFF8655E8.toInt()
    const val BLUE = 0xFF647CFF.toInt()
    const val GREEN = 0xFF4FC3A1.toInt()
    const val RED = 0xFFE5634D.toInt()
    var dark = true
    var BG = 0xFF080B12.toInt()
    var BG2 = 0xFF151922.toInt()
    var TEXT = 0xFFFFFFFF.toInt()
    var MUTED = 0xFF969AA5.toInt()
    var GLASS = 0x14FFFFFF
    var STROKE = 0x22FFFFFF
    var ON_GOLD = 0xFF1A1205.toInt()
    fun apply(isDark: Boolean) {
        dark = isDark
        if (isDark) { BG = 0xFF080B12.toInt(); BG2 = 0xFF151922.toInt(); TEXT = 0xFFFFFFFF.toInt(); MUTED = 0xFF969AA5.toInt(); GLASS = 0x14FFFFFF; STROKE = 0x22FFFFFF }
        else { BG = 0xFFF6F3EC.toInt(); BG2 = 0xFFFFFFFF.toInt(); TEXT = 0xFF14161C.toInt(); MUTED = 0xFF5F6472.toInt(); GLASS = 0x0F000000; STROKE = 0x24000000 }
    }
}

object Ui {
    var density = 1f
    var lang = "en"
}

fun dp(v: Int): Int = (v * Ui.density + 0.5f).toInt()
fun dpf(v: Float): Float = v * Ui.density

/** Translation lookup: Hindi strings fall back to English when missing. */
fun t(s: String): String = if (Ui.lang == "hi") (I18n.hi[s] ?: s) else s

fun toast(ctx: Context, msg: String) { Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }

fun rr(color: Int, radiusDp: Float, strokeColor: Int = 0, strokeDp: Float = 0f): GradientDrawable {
    val g = GradientDrawable()
    g.setColor(color)
    g.cornerRadius = dpf(radiusDp)
    if (strokeDp > 0f) g.setStroke(max(1, dp(strokeDp.toInt())), strokeColor)
    return g
}

fun grad(c1: Int, c2: Int, radiusDp: Float, angle: GradientDrawable.Orientation = GradientDrawable.Orientation.LEFT_RIGHT): GradientDrawable {
    val g = GradientDrawable(angle, intArrayOf(c1, c2))
    g.cornerRadius = dpf(radiusDp)
    return g
}

fun withAlpha(color: Int, a: Float): Int = Color.argb((a * 255).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

// ------------------------------------------------------------------------------------- builders

fun Context.text(s: CharSequence, size: Float = 14f, color: Int = C.TEXT, bold: Boolean = false, medium: Boolean = false, gravity: Int = Gravity.START): TextView {
    val v = TextView(this)
    v.text = s
    v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    v.setTextColor(color)
    v.gravity = gravity
    v.typeface = when {
        bold -> Typeface.create("sans-serif", Typeface.BOLD)
        medium -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
        else -> Typeface.create("sans-serif", Typeface.NORMAL)
    }
    v.includeFontPadding = false
    return v
}

fun Context.vbox(): LinearLayout = LinearLayout(this).also { it.orientation = LinearLayout.VERTICAL }
fun Context.hbox(): LinearLayout = LinearLayout(this).also { it.orientation = LinearLayout.HORIZONTAL; it.gravity = Gravity.CENTER_VERTICAL }

/** Default width: wrap content inside horizontal rows, full width inside vertical columns. */
const val AUTO_WIDTH = Int.MIN_VALUE

fun LinearLayout.add(v: View, w: Int = AUTO_WIDTH, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f,
                     l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0, gravity: Int = -1): View {
    val width = if (w != AUTO_WIDTH) w else if (orientation == LinearLayout.HORIZONTAL) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
    val lp = LinearLayout.LayoutParams(width, h, weight)
    lp.setMargins(dp(l), dp(t), dp(r), dp(b))
    if (gravity != -1) lp.gravity = gravity
    addView(v, lp)
    return v
}

fun View.pad(l: Int, t: Int, r: Int, b: Int) { setPadding(dp(l), dp(t), dp(r), dp(b)) }
fun View.pad(all: Int) { setPadding(dp(all), dp(all), dp(all), dp(all)) }

fun View.onTap(action: () -> Unit) { isClickable = true; setOnClickListener { action() } }

fun Context.spacer(hDp: Int): View = View(this).also { it.minimumHeight = dp(hDp) }

fun Context.card(padDp: Int = 16): LinearLayout {
    val c = vbox()
    c.background = rr(C.GLASS, 22f, C.STROKE, 1f)
    c.pad(padDp)
    return c
}

fun Context.sectionTitle(s: String): TextView = text(t(s), 13f, C.MUTED, medium = true).also { it.letterSpacing = 0.08f }

fun Context.goldButton(label: String, onClick: () -> Unit): TextView {
    val b = text(t(label), 15f, C.ON_GOLD, bold = true, gravity = Gravity.CENTER)
    b.background = grad(C.GOLD, 0xFFF4C46A.toInt(), 24f)
    b.pad(22, 14, 22, 14)
    b.onTap(onClick)
    return b
}

fun Context.ghostButton(label: String, onClick: () -> Unit): TextView {
    val b = text(t(label), 14f, C.TEXT, medium = true, gravity = Gravity.CENTER)
    b.background = rr(0, 24f, C.STROKE, 1f)
    b.pad(16, 11, 16, 11)
    b.onTap(onClick)
    return b
}

fun Context.chip(label: String, selected: Boolean, accent: Int = C.GOLD, onClick: () -> Unit): TextView {
    val b = text(label, 13f, if (selected) C.ON_GOLD else C.TEXT, medium = true, gravity = Gravity.CENTER)
    b.background = if (selected) rr(accent, 20f) else rr(C.GLASS, 20f, C.STROKE, 1f)
    b.pad(16, 10, 16, 10)
    b.onTap(onClick)
    return b
}

fun Context.badge(label: String, color: Int): TextView {
    val b = text(label, 10f, color, bold = true, gravity = Gravity.CENTER)
    b.background = rr(withAlpha(color, 0.16f), 8f)
    b.pad(7, 3, 7, 3)
    return b
}

fun Context.iconButton(g: Glyph, sizeDp: Int = 44, tint: Int = C.TEXT, bg: Int = C.GLASS, onClick: () -> Unit): GlyphView {
    val v = GlyphView(this, g, tint)
    v.background = rr(bg, (sizeDp / 2).toFloat())
    v.pad(sizeDp / 4)
    v.minimumWidth = dp(sizeDp); v.minimumHeight = dp(sizeDp)
    v.onTap(onClick)
    return v
}

// ------------------------------------------------------------------------------------- dialogs

object Dialogs {
    private fun style(d: AlertDialog) { d.window?.setBackgroundDrawable(rr(C.BG2, 20f, C.STROKE, 1f)) }

    fun message(ctx: Context, title: String, msg: String, ok: String = "OK") {
        val v = ctx.vbox(); v.pad(20, 18, 20, 8)
        v.add(ctx.text(title, 18f, bold = true))
        v.add(ctx.text(msg, 14f, C.MUTED), t = 10)
        val d = AlertDialog.Builder(ctx).setView(v).setPositiveButton(t(ok), null).create()
        d.show(); style(d); tintButtons(d)
    }

    fun confirm(ctx: Context, title: String, msg: String, ok: String, onOk: () -> Unit) {
        val v = ctx.vbox(); v.pad(20, 18, 20, 8)
        v.add(ctx.text(title, 18f, bold = true))
        v.add(ctx.text(msg, 14f, C.MUTED), t = 10)
        val d = AlertDialog.Builder(ctx).setView(v).setPositiveButton(t(ok)) { _, _ -> onOk() }.setNegativeButton(t("Cancel"), null).create()
        d.show(); style(d); tintButtons(d)
    }

    fun input(ctx: Context, title: String, hint: String, initial: String = "", numeric: Boolean = false, password: Boolean = false, ok: String = "Save", onOk: (String) -> Unit) {
        val v = ctx.vbox(); v.pad(20, 18, 20, 4)
        v.add(ctx.text(title, 18f, bold = true))
        val e = EditText(ctx)
        e.setText(initial); e.hint = hint
        e.setTextColor(C.TEXT); e.setHintTextColor(C.MUTED)
        e.inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        else if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        v.add(e, t = 10)
        val d = AlertDialog.Builder(ctx).setView(v).setPositiveButton(t(ok)) { _, _ -> onOk(e.text.toString().trim()) }.setNegativeButton(t("Cancel"), null).create()
        d.show(); style(d); tintButtons(d)
    }

    fun choose(ctx: Context, title: String, items: List<String>, onPick: (Int) -> Unit) {
        val v = ctx.vbox(); v.pad(8, 14, 8, 8)
        v.add(ctx.text(title, 18f, bold = true), l = 12, r = 12, b = 6)
        val sv = android.widget.ScrollView(ctx)
        val col = ctx.vbox()
        sv.addView(col)
        var dlg: AlertDialog? = null
        items.forEachIndexed { i, s ->
            val row = ctx.text(s, 15f, C.TEXT, medium = true)
            row.pad(14, 13, 14, 13)
            row.onTap { dlg?.dismiss(); onPick(i) }
            col.add(row)
        }
        v.add(sv, h = min(dp(380), dp(52) * items.size + dp(8)))
        dlg = AlertDialog.Builder(ctx).setView(v).setNegativeButton(t("Cancel"), null).create()
        dlg.show(); style(dlg); tintButtons(dlg)
    }

    fun custom(ctx: Context, view: View, positive: String?, onOk: (() -> Boolean)?): AlertDialog {
        val b = AlertDialog.Builder(ctx).setView(view)
        if (positive != null) b.setPositiveButton(t(positive), null)
        b.setNegativeButton(t("Close"), null)
        val d = b.create()
        d.show(); style(d); tintButtons(d)
        if (positive != null && onOk != null) d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (onOk()) d.dismiss() }
        return d
    }

    private fun tintButtons(d: AlertDialog) {
        d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(C.GOLD)
        d.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(C.MUTED)
    }
}

// ------------------------------------------------------------------------------------- glyphs

enum class Glyph { PLAY, PAUSE, STOP, PLUS, MINUS, REPEAT, TIMER, WAVE, MUSIC, LEAF, MIXER, ROUTE, CHART, CROWN, GEAR, BACK, HEART, HEART_O, LOCK, CHECK, CLOSE, SEARCH, TRASH, HEADPHONES, USER, KEY, QUEUE, SAVE, EDIT, BREATH }

/** Small vector-style icon drawn with Canvas (no external icon packs). */
class GlyphView(ctx: Context, var glyph: Glyph, var tint: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    fun set(g: Glyph, color: Int = tint) { glyph = g; tint = color; invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        val d = dp(24)
        setMeasuredDimension(resolveSize(max(d, suggestedMinimumWidth), w), resolveSize(max(d, suggestedMinimumHeight), h))
    }

    override fun onDraw(c: Canvas) {
        val s = min(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom).toFloat()
        if (s <= 0f) return
        val k = s / 24f
        c.save()
        c.translate(paddingLeft + (width - paddingLeft - paddingRight - s) / 2f, paddingTop + (height - paddingTop - paddingBottom - s) / 2f)
        c.scale(k, k)
        p.color = tint
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = 2f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) { p.style = Paint.Style.STROKE; c.drawLine(x1, y1, x2, y2, p) }
        fun poly(vararg v: Float, close: Boolean = false, fill: Boolean = false) {
            path.reset(); path.moveTo(v[0], v[1])
            var i = 2
            while (i < v.size) { path.lineTo(v[i], v[i + 1]); i += 2 }
            if (close) path.close()
            p.style = if (fill) Paint.Style.FILL else Paint.Style.STROKE
            c.drawPath(path, p)
        }
        fun box(l: Float, t: Float, r: Float, b: Float, fill: Boolean) { rect.set(l, t, r, b); p.style = if (fill) Paint.Style.FILL else Paint.Style.STROKE; c.drawRoundRect(rect, 1.5f, 1.5f, p) }
        fun circle(x: Float, y: Float, r: Float, fill: Boolean) { p.style = if (fill) Paint.Style.FILL else Paint.Style.STROKE; c.drawCircle(x, y, r, p) }
        when (glyph) {
            Glyph.PLAY -> poly(8f, 5f, 8f, 19f, 19f, 12f, close = true, fill = true)
            Glyph.PAUSE -> { box(6f, 5f, 10.5f, 19f, true); box(13.5f, 5f, 18f, 19f, true) }
            Glyph.STOP -> box(6f, 6f, 18f, 18f, true)
            Glyph.PLUS -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
            Glyph.MINUS -> line(5f, 12f, 19f, 12f)
            Glyph.REPEAT -> { poly(5f, 12f, 5f, 8f, 18f, 8f); poly(15f, 5f, 18f, 8f, 15f, 11f); poly(19f, 12f, 19f, 16f, 6f, 16f); poly(9f, 13f, 6f, 16f, 9f, 19f) }
            Glyph.TIMER -> { circle(12f, 13.5f, 7f, false); line(12f, 13.5f, 12f, 9.5f); line(10f, 3.5f, 14f, 3.5f) }
            Glyph.WAVE -> { line(4f, 11f, 4f, 13f); line(8f, 8f, 8f, 16f); line(12f, 4f, 12f, 20f); line(16f, 7f, 16f, 17f); line(20f, 10f, 20f, 14f) }
            Glyph.MUSIC -> { circle(8.5f, 17f, 3f, true); line(11.5f, 17f, 11.5f, 5f); poly(11.5f, 5f, 18f, 8f) }
            Glyph.LEAF -> { path.reset(); path.moveTo(5f, 19f); path.cubicTo(5f, 9f, 12f, 4f, 19f, 5f); path.cubicTo(19f, 12f, 15f, 19f, 5f, 19f); p.style = Paint.Style.STROKE; c.drawPath(path, p); line(5f, 19f, 12f, 12f) }
            Glyph.MIXER -> { line(6f, 4f, 6f, 20f); line(12f, 4f, 12f, 20f); line(18f, 4f, 18f, 20f); circle(6f, 9f, 2.6f, true); circle(12f, 15f, 2.6f, true); circle(18f, 11f, 2.6f, true) }
            Glyph.ROUTE -> { circle(6f, 18f, 2.6f, false); circle(18f, 6f, 2.6f, false); poly(8f, 16f, 11f, 12f, 13f, 14f, 16f, 8f) }
            Glyph.CHART -> { box(4.5f, 13f, 8.5f, 20f, true); box(10f, 8f, 14f, 20f, true); box(15.5f, 4f, 19.5f, 20f, true) }
            Glyph.CROWN -> poly(4f, 18f, 4f, 8f, 9f, 12.5f, 12f, 5.5f, 15f, 12.5f, 20f, 8f, 20f, 18f, close = true)
            Glyph.GEAR -> {
                circle(12f, 12f, 3.2f, false); circle(12f, 12f, 7f, false)
                for (i in 0 until 8) { val a = Math.toRadians(i * 45.0); line(12f + (7f * Math.cos(a)).toFloat(), 12f + (7f * Math.sin(a)).toFloat(), 12f + (10f * Math.cos(a)).toFloat(), 12f + (10f * Math.sin(a)).toFloat()) }
            }
            Glyph.BACK -> poly(15f, 5f, 8f, 12f, 15f, 19f)
            Glyph.HEART, Glyph.HEART_O -> {
                path.reset(); path.moveTo(12f, 20.5f); path.cubicTo(4f, 14.5f, 2.5f, 9.5f, 5.5f, 6.5f); path.cubicTo(8f, 4.5f, 11f, 5.5f, 12f, 8f)
                path.cubicTo(13f, 5.5f, 16f, 4.5f, 18.5f, 6.5f); path.cubicTo(21.5f, 9.5f, 20f, 14.5f, 12f, 20.5f); path.close()
                p.style = if (glyph == Glyph.HEART) Paint.Style.FILL else Paint.Style.STROKE; c.drawPath(path, p)
            }
            Glyph.LOCK -> { box(6f, 11f, 18f, 20f, true); rect.set(8f, 4f, 16f, 14f); p.style = Paint.Style.STROKE; c.drawArc(rect, 180f, 180f, false, p); line(8f, 9f, 8f, 11f); line(16f, 9f, 16f, 11f) }
            Glyph.CHECK -> poly(5f, 12.5f, 10f, 17f, 19f, 7f)
            Glyph.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            Glyph.SEARCH -> { circle(10.5f, 10.5f, 6f, false); line(15f, 15f, 20f, 20f) }
            Glyph.TRASH -> { box(7f, 8f, 17f, 20f, false); line(5f, 8f, 19f, 8f); line(10f, 5f, 14f, 5f); line(10f, 11f, 10f, 17f); line(14f, 11f, 14f, 17f) }
            Glyph.HEADPHONES -> { rect.set(4f, 3f, 20f, 19f); p.style = Paint.Style.STROKE; c.drawArc(rect, 180f, 180f, false, p); line(4f, 11f, 4f, 15f); line(20f, 11f, 20f, 15f); box(3f, 13f, 7f, 20f, true); box(17f, 13f, 21f, 20f, true) }
            Glyph.USER -> { circle(12f, 8f, 4f, false); rect.set(5f, 14f, 19f, 28f); p.style = Paint.Style.STROKE; c.drawArc(rect, 180f, 180f, false, p) }
            Glyph.KEY -> { circle(8f, 12f, 4f, false); line(12f, 12f, 21f, 12f); line(18f, 12f, 18f, 15.5f); line(21f, 12f, 21f, 14.5f) }
            Glyph.QUEUE -> { line(4f, 7f, 14f, 7f); line(4f, 12f, 14f, 12f); line(4f, 17f, 10f, 17f); line(17f, 14f, 17f, 20f); line(14f, 17f, 20f, 17f) }
            Glyph.SAVE -> { line(12f, 4f, 12f, 15f); poly(7f, 10f, 12f, 15f, 17f, 10f); line(5f, 19.5f, 19f, 19.5f) }
            Glyph.EDIT -> poly(5f, 19f, 6.5f, 13.5f, 16f, 4f, 20f, 8f, 10.5f, 17.5f, close = true)
            Glyph.BREATH -> { circle(12f, 12f, 8f, false); circle(12f, 12f, 4f, false) }
        }
        c.restore()
    }
}

// ------------------------------------------------------------------------------------- slider

class SliderView(ctx: Context) : View(ctx) {
    var value = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var accent = C.GOLD
    var enabledLook = true
    /** (value, fromUser) */
    var onChange: ((Float, Boolean) -> Unit)? = null
    var onRelease: (() -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var dragging = false

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(resolveSize(dp(120), w), dp(36)) }

    override fun onDraw(c: Canvas) {
        val pad = dpf(14f)
        val cy = height / 2f
        val th = dpf(5f)
        val x0 = pad; val x1 = width - pad
        p.style = Paint.Style.FILL
        p.color = C.STROKE
        rect.set(x0, cy - th / 2, x1, cy + th / 2); c.drawRoundRect(rect, th, th, p)
        val x = x0 + (x1 - x0) * value
        p.color = if (enabledLook) accent else C.MUTED
        rect.set(x0, cy - th / 2, x, cy + th / 2); c.drawRoundRect(rect, th, th, p)
        p.color = if (enabledLook) accent else C.MUTED
        c.drawCircle(x, cy, dpf(if (dragging) 11f else 9f), p)
        p.color = C.BG
        c.drawCircle(x, cy, dpf(3.5f), p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val pad = dpf(14f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragging = true; parent?.requestDisallowInterceptTouchEvent(true); update(e.x, pad) }
            MotionEvent.ACTION_MOVE -> update(e.x, pad)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = false; invalidate(); onRelease?.invoke() }
        }
        return true
    }

    private fun update(x: Float, pad: Float) {
        val v = ((x - pad) / (width - 2 * pad)).coerceIn(0f, 1f)
        value = v
        onChange?.invoke(v, true)
    }
}

// ------------------------------------------------------------------------------------- artwork

/** Original generated artwork (gradient + soft rings + waveform) for tracks and soundscapes. */
class ArtView(ctx: Context, private val c1: Int, private val c2: Int, private val seed: Int, var locked: Boolean = false) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var shader: Shader? = null
    private val lock = GlyphView(ctx, Glyph.LOCK, 0xFFFFFFFF.toInt())

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), c1, c2, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val r = dpf(12f)
        p.style = Paint.Style.FILL
        p.shader = shader
        rect.set(0f, 0f, w, h)
        c.drawRoundRect(rect, r, r, p)
        p.shader = null
        val s = Math.abs(seed)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dpf(1.2f)
        p.color = 0x44FFFFFF
        val cx = w * (0.3f + (s % 5) * 0.1f); val cy = h * (0.35f + (s % 3) * 0.12f)
        for (i in 1..3) c.drawCircle(cx, cy, min(w, h) * 0.18f * i, p)
        p.strokeWidth = dpf(2f)
        p.color = 0x88FFFFFF.toInt()
        val bars = 7
        for (i in 0 until bars) {
            val x = w * 0.18f + (w * 0.64f) * i / (bars - 1)
            val amp = (0.12f + 0.28f * (((s shr i) and 7) / 7f)) * h
            c.drawLine(x, h * 0.72f - amp / 2, x, h * 0.72f + amp / 2, p)
        }
        if (locked) {
            p.style = Paint.Style.FILL
            p.color = 0x99000000.toInt()
            c.drawRoundRect(rect, r, r, p)
            val ic = min(w, h) * 0.42f
            lock.layout(0, 0, ic.toInt(), ic.toInt())
            c.save(); c.translate((w - ic) / 2, (h - ic) / 2); lock.draw(c); c.restore()
        }
    }
}

fun Context.linear(): FrameLayout = FrameLayout(this)

fun absf(v: Float) = abs(v)
