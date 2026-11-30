package com.dragon729.resonance.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.dragon729.resonance.BuildConfig
import com.dragon729.resonance.CrashLog
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.AppConfig
import com.dragon729.resonance.data.Backend
import com.dragon729.resonance.data.Bus
import com.dragon729.resonance.data.Prefs
import com.razorpay.Checkout
import com.razorpay.PaymentData
import com.razorpay.PaymentResultWithDataListener
import org.json.JSONObject

abstract class Screen(val act: MainActivity) {
    val ctx: MainActivity get() = act
    open val title: String = ""
    open val bgVariant: Int = 0
    open val isTab: Boolean = false
    /** Runs on every player state change; keep cheap. */
    val updaters = ArrayList<() -> Unit>()
    abstract fun build(): View
    open fun onShow() {}
    open fun onHide() {}
    open fun onPlayerChanged() { for (u in updaters) u() }
    open fun onDataChanged() {}

    /** Vertical scroll container with standard page padding. */
    fun page(content: LinearLayout.() -> Unit): ScrollView {
        val sv = ScrollView(act)
        sv.isVerticalScrollBarEnabled = false
        val col = act.vbox()
        col.pad(16, 8, 16, 24)
        col.content()
        sv.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        return sv
    }
}

class PayOutcome(val success: Boolean, val orderId: String?, val paymentId: String?, val signature: String?, val code: Int, val description: String?) {
    val cancelled: Boolean get() = !success && code == 0
}

class MainActivity : Activity(), PaymentResultWithDataListener {
    private companion object {
        /** Page where users download the newest APK. */
        const val UPDATE_URL = "https://github.com/dragon-729/RESONANCE-STUDIO/releases/latest"
    }

    private lateinit var bg: BackgroundView
    private lateinit var column: LinearLayout
    private lateinit var header: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var mini: LinearLayout
    private lateinit var miniTitle: TextView
    private lateinit var miniSub: TextView
    private lateinit var miniPlay: GlyphView
    private lateinit var nav: LinearLayout
    private val navItems = ArrayList<Pair<GlyphView, TextView>>()
    private val stack = ArrayList<Screen>()
    private var tabIndex = 0
    private var current: Screen? = null
    private var pendingPay: ((PayOutcome) -> Unit)? = null
    private var askedNotif = false
    private var playingBefore = false

    private val playerListener = object : Player.Listener {
        override fun onPlayerChanged() {
            current?.onPlayerChanged()
            updateMini()
            bg.animate = Player.isPlaying
            if (Player.isPlaying && !playingBefore) ensureNotifPermission()
            playingBefore = Player.isPlaying
        }
    }
    private val busListener: () -> Unit = { runOnUiThread { current?.onDataChanged(); updateMini(); checkForceUpdate() } }

    private var started = false
    private var updateBlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchApp()
    }

    /** Starts the UI. If anything throws, the error is shown on screen (with Copy/Share) instead of the app silently closing. */
    private fun launchApp() {
        val pending = CrashLog.pending(this)
        if (pending != null) {
            started = false
            CrashLog.show(this, pending) { launchApp() }
            return
        }
        try {
            startApp()
            started = true
            attach()
            checkForceUpdate()
        } catch (t: Throwable) {
            started = false
            CrashLog.record(this, t)
            CrashLog.show(this, CrashLog.report(t)) { launchApp() }
        }
    }

    // ---- force update

    /** Blocks the app when this build is older than the server's minimum supported version code. */
    private fun checkForceUpdate() {
        val outdated = BuildConfig.APP_VERSION_CODE < AppConfig.minAppVersion
        if (outdated && !updateBlocked) {
            updateBlocked = true
            Player.stop()
            showUpdateScreen()
        } else if (!outdated && updateBlocked) {
            updateBlocked = false
            recreate()
        }
    }

    private fun showUpdateScreen() {
        val box = vbox()
        box.gravity = Gravity.CENTER
        box.pad(28, 28, 28, 28)
        box.setBackgroundColor(C.BG)
        box.add(text("Update required", 24f, bold = true, gravity = Gravity.CENTER))
        box.add(text("A new version of Resonance Studio is available. Please update to continue using the app.", 15f, C.MUTED, gravity = Gravity.CENTER), t = 12)
        box.add(goldButton("Update now") { openUpdatePage() }, t = 24)
        setContentView(box)
    }

    private fun openUpdatePage() {
        try {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(UPDATE_URL)))
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "Could not open the download page.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun startApp() {
        Ui.density = resources.displayMetrics.density
        Ui.lang = Prefs.str("language", "en")
        C.apply(Prefs.str("theme", "dark") != "light")
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            // decorView creates the DecorView first, so it is not null here
            window.decorView.windowInsetsController?.setSystemBarsAppearance(
                if (C.dark) 0 else lightBars,
                lightBars
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        try { Checkout.preload(applicationContext) } catch (_: Throwable) { }
        buildFrame()
        showTab(0)
        Backend.refreshConfig()
        Backend.refreshCatalog()
        if (Account.isLoggedIn) Backend.refreshMe()
        Backend.syncSessions()
    }

    private fun buildFrame() {
        val root = FrameLayout(this)
        root.setBackgroundColor(C.BG)
        bg = BackgroundView(this)
        root.addView(bg, FrameLayout.LayoutParams(-1, -1))
        column = vbox()
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        header = hbox()
        header.pad(16, 10, 12, 6)
        column.add(header)
        content = FrameLayout(this)
        column.add(content, h = 0, weight = 1f)
        mini = hbox()
        mini.background = rr(C.BG2, 16f, C.STROKE, 1f)
        mini.pad(14, 8, 8, 8)
        val txt = vbox()
        miniTitle = text("", 14f, bold = true); miniTitle.maxLines = 1; miniTitle.ellipsize = android.text.TextUtils.TruncateAt.END
        miniSub = text("", 12f, C.MUTED); miniSub.maxLines = 1; miniSub.ellipsize = android.text.TextUtils.TruncateAt.END
        txt.add(miniTitle); txt.add(miniSub, t = 2)
        mini.add(txt, w = 0, weight = 1f)
        miniPlay = iconButton(Glyph.PAUSE, 40, C.ON_GOLD, C.GOLD) { Player.toggle() }
        mini.add(miniPlay, w = dp(40), h = dp(40))
        mini.add(iconButton(Glyph.STOP, 40) { Player.stop() }, w = dp(40), h = dp(40), l = 8)
        mini.onTap { showTab(0) }
        column.add(mini, l = 12, r = 12, b = 6)
        mini.visibility = View.GONE
        nav = hbox()
        nav.setBackgroundColor(withAlpha(C.BG2, 0.96f))
        val tabs = listOf("Studio" to Glyph.WAVE, "Library" to Glyph.MUSIC, "Mixer" to Glyph.MIXER, "Journeys" to Glyph.ROUTE, "Insights" to Glyph.CHART)
        tabs.forEachIndexed { i, (name, g) ->
            val item = vbox(); item.gravity = Gravity.CENTER; item.pad(0, 8, 0, 8)
            val gv = GlyphView(this, g, C.MUTED)
            val lb = text(t(name), 10.5f, C.MUTED, medium = true, gravity = Gravity.CENTER)
            item.add(gv, w = dp(24), h = dp(24), gravity = Gravity.CENTER_HORIZONTAL)
            item.add(lb, t = 3)
            item.onTap { stack.clear(); showTab(i) }
            nav.add(item, w = 0, weight = 1f)
            navItems.add(Pair(gv, lb))
        }
        column.add(nav)
        root.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            column.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(root)
    }

    // ---- navigation

    private fun tabScreen(i: Int): Screen = when (i) {
        0 -> StudioScreen(this)
        1 -> LibraryScreen(this)
        2 -> MixerScreen(this)
        3 -> JourneysScreen(this)
        else -> InsightsScreen(this)
    }

    fun showTab(i: Int) {
        tabIndex = i
        stack.clear()
        display(tabScreen(i))
    }

    fun push(s: Screen) { current?.let { stack.add(it) }; display(s, keepStack = true) }

    fun pop(): Boolean {
        if (stack.isEmpty()) return false
        val prev = stack.removeAt(stack.size - 1)
        display(prev, keepStack = true)
        return true
    }

    private fun display(s: Screen, keepStack: Boolean = false) {
        current?.onHide()
        current = s
        content.removeAllViews()
        content.addView(s.build(), FrameLayout.LayoutParams(-1, -1))
        bg.variant = s.bgVariant
        buildHeader(s)
        for ((i, p) in navItems.withIndex()) {
            val active = s.isTab && i == tabIndex
            p.first.set(p.first.glyph, if (active) C.GOLD else C.MUTED)
            p.second.setTextColor(if (active) C.GOLD else C.MUTED)
        }
        s.onShow()
        updateMini()
        bg.animate = Player.isPlaying
    }

    private fun buildHeader(s: Screen) {
        header.removeAllViews()
        if (!s.isTab) {
            header.add(iconButton(Glyph.BACK, 40) { onBackPressed() }, w = dp(40), h = dp(40), r = 12)
            header.add(text(t(s.title), 20f, bold = true), w = 0, weight = 1f)
        } else {
            val logo = GlyphView(this, Glyph.WAVE, C.GOLD)
            header.add(logo, w = dp(26), h = dp(26), r = 10)
            val col = vbox()
            col.add(text("Resonance Studio", 18f, bold = true))
            header.add(col, w = 0, weight = 1f)
            if (Account.isPremium) header.add(badge(if (Account.unlimited) "DEVELOPER" else "PREMIUM", C.GOLD), r = 10)
            header.add(iconButton(Glyph.CROWN, 40, C.GOLD) { push(PremiumScreen(this)) }, w = dp(40), h = dp(40), r = 8)
            header.add(iconButton(Glyph.GEAR, 40) { push(SettingsScreen(this)) }, w = dp(40), h = dp(40))
        }
    }

    private fun updateMini() {
        val show = Player.hasSession && current?.isTab == true && tabIndex != 0 || (Player.hasSession && current?.isTab == false)
        mini.visibility = if (show) View.VISIBLE else View.GONE
        miniTitle.text = Player.title
        miniSub.text = Player.subtitle
        miniPlay.set(if (Player.isPlaying) Glyph.PAUSE else Glyph.PLAY, C.ON_GOLD)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (updateBlocked) { moveTaskToBack(true); return }
        if (!pop()) {
            if (tabIndex != 0) showTab(0) else moveTaskToBack(true)
        }
    }

    override fun onStart() {
        super.onStart()
        if (!started) return
        attach()
    }

    private var attached = false
    private fun attach() {
        if (attached) return
        attached = true
        Player.listeners.add(playerListener)
        Bus.listeners.add(busListener)
        playingBefore = Player.isPlaying
        updateMini()
    }

    override fun onStop() {
        if (!started) { super.onStop(); return }
        if (!Prefs.bool("bgPlayback", true) && Player.isPlaying && !isChangingConfigurations) Player.pause()
        Player.listeners.remove(playerListener)
        Bus.listeners.remove(busListener)
        attached = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!started) return
        checkForceUpdate()
        Backend.refreshConfig()
        bg.animate = Player.isPlaying
        if (Account.isLoggedIn) Backend.refreshMe()
        current?.onPlayerChanged()
    }

    // ---- permissions

    fun ensureNotifPermission() {
        if (askedNotif || Build.VERSION.SDK_INT < 33) return
        askedNotif = true
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
        }
    }

    // ---- Razorpay

    /** Opens Razorpay Checkout for an order created by OUR backend. The result must still be verified server-side. */
    fun startCheckout(order: JSONObject, description: String, onResult: (PayOutcome) -> Unit) {
        pendingPay = onResult
        try {
            val co = Checkout()
            co.setKeyID(order.getString("keyId"))
            val opts = JSONObject()
            opts.put("name", "Resonance Studio")
            opts.put("description", description)
            opts.put("order_id", order.getString("orderId"))
            opts.put("currency", order.optString("currency", "INR"))
            opts.put("amount", order.getInt("amountPaise"))
            val theme = JSONObject(); theme.put("color", "#E9A93F"); opts.put("theme", theme)
            if (Account.email.isNotBlank()) { val pre = JSONObject(); pre.put("email", Account.email); opts.put("prefill", pre) }
            co.open(this, opts)
        } catch (e: Exception) {
            pendingPay = null
            onResult(PayOutcome(false, order.optString("orderId"), null, null, -1, e.message ?: "Could not open checkout"))
        }
    }

    override fun onPaymentSuccess(razorpayPaymentId: String?, data: PaymentData?) {
        val cb = pendingPay; pendingPay = null
        cb?.invoke(PayOutcome(true, data?.orderId, razorpayPaymentId ?: data?.paymentId, data?.signature, 0, null))
    }

    override fun onPaymentError(code: Int, response: String?, data: PaymentData?) {
        val cb = pendingPay; pendingPay = null
        cb?.invoke(PayOutcome(false, data?.orderId, data?.paymentId, null, code, response))
    }

    fun versionLabel(): String = "v${BuildConfig.APP_VERSION}"
    fun maintenanceBlocked(): Boolean = AppConfig.maintenance && !Account.isAdmin
}
