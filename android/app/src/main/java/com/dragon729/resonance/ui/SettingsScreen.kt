package com.dragon729.resonance.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import com.dragon729.resonance.BuildConfig
import com.dragon729.resonance.Notifier
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Api
import com.dragon729.resonance.data.Backend
import com.dragon729.resonance.data.Prefs
import com.dragon729.resonance.data.UserData

class SettingsScreen(act: MainActivity) : Screen(act) {
    override val title = "Settings"
    override val bgVariant = 1
    private lateinit var box: LinearLayout

    override fun build(): View = page {
        box = ctx.vbox(); add(box)
        render()
    }

    override fun onDataChanged() { render() }
    override fun onPlayerChanged() { }

    private fun section(name: String): LinearLayout {
        val c = ctx
        box.add(c.sectionTitle(name), t = 18, b = 8)
        val card = c.card(14)
        box.add(card)
        return card
    }

    private fun row(card: LinearLayout, label: String, value: String? = null, last: Boolean = false, onClick: (() -> Unit)? = null) {
        val c = ctx
        val r = c.hbox()
        r.add(c.text(t(label), 14f, medium = true), w = 0, weight = 1f)
        if (value != null) r.add(c.text(value, 13f, C.GOLD, medium = true))
        r.pad(0, 12, 0, 12)
        if (onClick != null) r.onTap(onClick)
        card.add(r)
        if (!last) { val d = View(c); d.setBackgroundColor(C.STROKE); card.add(d, h = 1) }
    }

    private fun render() {
        if (!::box.isInitialized) return
        box.removeAllViews()
        val c = ctx

        // ---- account
        val acc = section("ACCOUNT")
        if (Account.isLoggedIn) {
            acc.add(c.text(Account.displayName, 16f, bold = true))
            acc.add(c.text(Account.email + if (Account.isAdmin) "  ·  ${t("Developer / admin")}" else "", 12.5f, C.MUTED), t = 3)
            acc.add(c.spacer(8))
            row(acc, "Rename display name") {
                Dialogs.input(ctx, t("Display name"), t("Name"), Account.displayName) { n ->
                    if (n.isNotBlank()) Api.call("PATCH", "/v1/me", org.json.JSONObject().put("displayName", n.take(40))) { r -> if (r.ok) Backend.refreshMe { render() } else toast(ctx, r.errorText()) }
                }
            }
            row(acc, "Back up presets, journeys & favourites") {
                Backend.backup { r -> toast(ctx, if (r.ok) t("Backup saved to your account.") else r.errorText()) }
            }
            row(acc, "Restore from backup") {
                Dialogs.confirm(ctx, t("Restore backup?"), t("This replaces your presets, journeys, mixes and favourites on this device."), t("Restore")) {
                    Backend.restore { r -> toast(ctx, if (r.ok) t("Backup restored.") else r.errorText()); render() }
                }
            }
            row(acc, "Sign out") { Dialogs.confirm(ctx, t("Sign out?"), t("Your premium status is stored on your account and returns when you sign in again."), t("Sign out")) { Backend.logout(); render() } }
            row(acc, "Delete my account", last = true) {
                Dialogs.confirm(ctx, t("Delete account?"), t("This permanently deletes your account, backups and listening history. Premium time is lost and payment records are anonymised."), t("Delete")) {
                    Api.call("DELETE", "/v1/me") { r -> if (r.ok) { Backend.logout(); UserData.wipeLocal(); toast(ctx, t("Account deleted.")); render() } else toast(ctx, r.errorText()) }
                }
            }
        } else {
            acc.add(c.text(t("Using Resonance Studio without an account. Sign in to buy Premium, redeem keys and back up your data."), 13f, C.MUTED))
            acc.add(c.goldButton("Sign in") { AuthDialog.show(ctx) { render() } }, t = 10)
        }

        // ---- premium
        val pr = section("PREMIUM MEMBERSHIP")
        row(pr, "Membership", if (Account.unlimited) "Developer" else if (Account.isPremium) "Active" else "Free") { ctx.push(PremiumScreen(ctx)) }
        row(pr, "Restore purchases", last = true) {
            if (!Account.isLoggedIn) AuthDialog.show(ctx) { render() }
            else Backend.refreshMe { r -> toast(ctx, if (!r.ok) r.errorText() else if (Account.isPremium) t("Membership restored.") else t("No active membership found on this account.")); render() }
        }

        // ---- audio
        val au = section("AUDIO")
        au.add(c.text("${t("Default volume")}: ${(Player.volume * 100).toInt()}%", 14f, medium = true))
        val vs = SliderView(c); vs.value = Player.volume
        vs.onChange = { v, _ -> Player.setVolume(v) }
        au.add(vs)
        au.add(c.text(t("Fade-in when starting"), 14f, medium = true), t = 10, b = 8)
        val fr = c.hbox()
        for ((label, ms) in listOf("0.5 s" to 500, "1.5 s" to 1500, "3 s" to 3000)) fr.add(c.chip(label, Prefs.int("fadeIn", 1500) == ms) { Prefs.putInt("fadeIn", ms); render() }, r = 8)
        au.add(fr)
        au.add(c.text(t("Fade-out before the sleep timer ends"), 14f, medium = true), t = 14, b = 8)
        val tr = c.hbox()
        for ((label, ms) in listOf("5 s" to 5000, "15 s" to 15000, "30 s" to 30000)) tr.add(c.chip(label, Prefs.int("timerFade", 15000) == ms) { Prefs.putInt("timerFade", ms); render() }, r = 8)
        au.add(tr)
        au.add(c.text(t("Audio quality"), 14f, medium = true), t = 14, b = 8)
        val qr = c.hbox()
        qr.add(c.chip("${t("Standard")} 44.1 kHz", Prefs.int("quality", 44100) != 48000) { Prefs.putInt("quality", 44100); Player.applyQuality(); render() }, r = 8)
        qr.add(c.chip("${t("High")} 48 kHz", Prefs.int("quality", 44100) == 48000) { Prefs.putInt("quality", 48000); Player.applyQuality(); render() }, r = 8)
        au.add(qr)
        au.add(c.spacer(6))
        val bgOn = Prefs.bool("bgPlayback", true)
        row(au, "Background playback", if (bgOn) "On" else "Off", last = true) { Prefs.putBool("bgPlayback", !bgOn); render() }

        // ---- appearance
        val ap = section("APPEARANCE & LANGUAGE")
        ap.add(c.text(t("Theme"), 14f, medium = true), b = 8)
        val th = c.hbox()
        th.add(c.chip(t("Dark"), Prefs.str("theme", "dark") != "light") { Prefs.putStr("theme", "dark"); ctx.recreate() }, r = 8)
        th.add(c.chip(t("Light"), Prefs.str("theme", "dark") == "light") { Prefs.putStr("theme", "light"); ctx.recreate() }, r = 8)
        ap.add(th)
        ap.add(c.text(t("Language"), 14f, medium = true), t = 14, b = 8)
        val lg = c.hbox()
        lg.add(c.chip("English", Prefs.str("language", "en") != "hi") { Prefs.putStr("language", "en"); ctx.recreate() }, r = 8)
        lg.add(c.chip("हिन्दी", Prefs.str("language", "en") == "hi") { Prefs.putStr("language", "hi"); ctx.recreate() }, r = 8)
        ap.add(lg)

        // ---- notifications
        val nt = section("NOTIFICATIONS")
        val remH = Prefs.int("remHour", -1); val remM = Prefs.int("remMin", 0)
        row(nt, "Daily focus reminder", if (remH >= 0) String.format("%02d:%02d", remH, remM) else "Off") {
            val h0 = if (remH >= 0) remH else 9
            TimePickerDialog(ctx, { _, h, m -> Prefs.putInt("remHour", h); Prefs.putInt("remMin", m); Notifier.scheduleReminder(ctx, h, m); ctx.ensureNotifPermission(); render() }, h0, remM, false).show()
        }
        if (remH >= 0) row(nt, "Turn reminder off") { Prefs.putInt("remHour", -1); Notifier.scheduleReminder(ctx, -1, 0); render() }
        val done = Prefs.bool("notifyComplete", true)
        row(nt, "Session completion notification", if (done) "On" else "Off", last = true) { Prefs.putBool("notifyComplete", !done); render() }

        // ---- privacy
        val pv = section("PRIVACY")
        pv.add(c.text(t("Your listening history is stored on this device and, when signed in, in your account. Audio is generated on your device and is never recorded."), 12.5f, C.MUTED))
        pv.add(c.spacer(6))
        row(pv, "Delete listening history") {
            Dialogs.confirm(ctx, t("Delete listening history?"), t("This removes your sessions from this device and from your account."), t("Delete")) {
                UserData.sessions.clear(); if (Account.isLoggedIn) Api.call("DELETE", "/v1/sessions") { }; toast(ctx, t("History deleted"))
            }
        }
        row(pv, "Delete data on this device", last = true) {
            Dialogs.confirm(ctx, t("Delete local data?"), t("Presets, journeys, mixes, favourites and history on this device will be removed."), t("Delete")) { UserData.wipeLocal(); toast(ctx, t("Local data deleted")) }
        }

        // ---- help & about
        val hp = section("HELP & ABOUT")
        row(hp, "Help & support") {
            Dialogs.message(ctx, t("Help & support"),
                t("• Use stereo headphones for binaural beats.\n• Premium not showing? Open Premium and tap “Restore membership”.\n• Keys: Premium → “Have a Premium Key?”.\n• The server may take up to a minute to wake up on free hosting.\n\nFound a bug? Report it on GitHub: github.com/dragon-729/resonance-studio/issues"))
        }
        row(hp, "Report an issue on GitHub") {
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/dragon-729/resonance-studio/issues"))) } catch (_: Exception) { toast(ctx, "github.com/dragon-729/resonance-studio") }
        }
        row(hp, "Medical disclaimer") { Dialogs.message(ctx, t("Medical disclaimer"), DISCLAIMER) }
        row(hp, "About", "v${BuildConfig.APP_VERSION}") {
            Dialogs.message(ctx, "Resonance Studio", "${t("Version")} ${BuildConfig.APP_VERSION}\n${t("Developer")}: ${BuildConfig.DEVELOPER}\nGitHub: ${BuildConfig.GITHUB_USER}\n\n${t("Audio is synthesised live on your device: binaural beats, isochronic tones, pads and soundscapes.")}")
        }
        row(hp, "Server", Api.baseUrl().removePrefix("https://"), last = true) {
            Dialogs.input(ctx, t("Backend URL"), "https://your-api.onrender.com", Prefs.str("api_override"), ok = "Save") { v ->
                Prefs.putStr("api_override", v.ifBlank { null })
                Api.call("GET", "/health", null, false) { r -> toast(ctx, if (r.ok) t("Server reachable ✓") else r.errorText()); Backend.refreshConfig(); Backend.refreshCatalog(); render() }
            }
        }
        box.add(c.text("Resonance Studio · ${BuildConfig.DEVELOPER} · github.com/${BuildConfig.GITHUB_USER}", 11.5f, C.MUTED, gravity = android.view.Gravity.CENTER), t = 22)
    }

    companion object {
        const val DISCLAIMER = "Resonance Studio provides audio experiences for relaxation, focus and meditation. " +
            "Frequencies such as delta, theta, alpha, beta and gamma are used here as listening experiences only. " +
            "They are NOT a medical treatment, are not proven to cure, treat or prevent any disease, and do not guarantee any improvement in sleep, focus, mood or cognition.\n\n" +
            "Binaural beats require stereo headphones. Keep the volume at a comfortable level. " +
            "Do not listen while driving or operating machinery. People with epilepsy, a seizure history, a pacemaker or other medical conditions, and anyone who is pregnant, should speak with a doctor before use. " +
            "Stop listening if you feel unwell.\n\nThis app does not replace professional medical advice."
    }
}
