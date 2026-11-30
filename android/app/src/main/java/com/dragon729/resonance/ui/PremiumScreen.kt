package com.dragon729.resonance.ui

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.dragon729.resonance.data.Account
import com.dragon729.resonance.data.Api
import com.dragon729.resonance.data.ApiResult
import com.dragon729.resonance.data.AppConfig
import com.dragon729.resonance.data.Backend
import com.dragon729.resonance.data.Plan
import com.dragon729.resonance.data.Prefs
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

fun fmtIso(iso: String?): String {
    if (iso.isNullOrBlank() || iso == "null") return "–"
    return try { SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(Instant.parse(iso).toEpochMilli())) } catch (_: Exception) { iso }
}

fun fmtRemaining(ms: Long): String {
    val s = ms / 1000
    val d = s / 86400; val h = (s % 86400) / 3600; val m = (s % 3600) / 60
    return when { d > 0 -> "${d}d ${h}h"; h > 0 -> "${h}h ${m}m"; else -> "${m}m" }
}

/** Shared Razorpay flow: create order on OUR server → Checkout → verify on OUR server. Premium is never granted client-side. */
object PayFlow {
    fun run(act: MainActivity, orderPath: String, orderBody: JSONObject, verifyPath: String, failedPath: String, description: String,
            onBusy: (Boolean) -> Unit, onSuccess: (ApiResult) -> Unit) {
        onBusy(true)
        Api.call("POST", orderPath, orderBody) { o ->
            if (!o.ok || o.json == null) { onBusy(false); Dialogs.message(act, t("Payment could not start"), o.errorText()); return@call }
            val order = o.json
            Prefs.putStr("pending_order", order.optString("orderId"))
            act.startCheckout(order, description) { out ->
                if (out.success && out.orderId != null && out.paymentId != null && out.signature != null) {
                    val body = JSONObject().put("razorpay_order_id", out.orderId).put("razorpay_payment_id", out.paymentId).put("razorpay_signature", out.signature)
                    Api.call("POST", verifyPath, body) { v ->
                        onBusy(false)
                        if (v.ok) { Prefs.remove("pending_order"); onSuccess(v) }
                        else if (v.networkError) Dialogs.message(act, t("Payment received"), t("We could not confirm it yet because the network dropped. Open Premium and tap “Restore membership” in a minute – your payment is safe."))
                        else Dialogs.message(act, t("Payment could not be verified"), v.errorText() + " " + t("If money was deducted, it is refunded automatically or you can tap “Restore membership”."))
                    }
                } else {
                    val oid = out.orderId ?: order.optString("orderId")
                    val body = JSONObject().put("razorpay_order_id", oid).put("code", out.code.toString()).put("description", out.description ?: "").put("cancelled", out.cancelled)
                    Api.call("POST", failedPath, body) { }
                    Prefs.remove("pending_order")
                    onBusy(false)
                    toast(act, if (out.cancelled) t("Payment cancelled.") else t("Payment failed. You have not been charged, or any charge will be refunded."))
                }
            }
        }
    }
}

class PremiumScreen(act: MainActivity) : Screen(act) {
    override val title = "Premium"
    override val bgVariant = 0
    private lateinit var box: LinearLayout
    private var busy = false
    private var history: JSONObject? = null

    override fun build(): View = page {
        box = ctx.vbox(); add(box)
        render()
    }

    override fun onShow() {
        if (Account.isLoggedIn) Backend.refreshMe { render() }
        loadHistory()
    }

    override fun onDataChanged() { render() }
    override fun onPlayerChanged() { }

    private fun loadHistory() {
        if (!Account.isLoggedIn) return
        Api.call("GET", "/v1/payments/history") { r -> if (r.ok) { history = r.json; render() } }
    }

    private fun render() {
        if (!::box.isInitialized) return
        box.removeAllViews()
        val c = ctx
        // status
        val st = c.card(16)
        val prem = Account.isPremium
        st.background = if (prem) grad(withAlpha(C.GOLD, 0.30f), withAlpha(C.PURPLE, 0.25f), 18f) else rr(C.GLASS, 18f, C.STROKE, 1f)
        st.add(c.text(t(if (Account.unlimited) "DEVELOPER ACCESS" else if (prem) "PREMIUM ACTIVE" else "FREE PLAN"), 11f, C.GOLD, bold = true))
        if (Account.unlimited) {
            st.add(c.text(t("Unlimited premium access"), 20f, bold = true), t = 6)
            st.add(c.text(t("Full access to every feature. No expiry."), 13f, C.MUTED), t = 4)
        } else if (prem) {
            st.add(c.text("${fmtRemaining(Account.remainingMs)} ${t("remaining")}", 22f, bold = true), t = 6)
            st.add(c.text("${t("Expires")}: ${fmtIso(java.time.Instant.ofEpochMilli(Account.premiumUntilMs).toString())}", 13f, C.MUTED), t = 4)
        } else {
            st.add(c.text(t("Unlock the full spectrum"), 20f, bold = true), t = 6)
            st.add(c.text(t("All frequency ranges, full music and soundscape libraries, the mixer, advanced journeys, unlimited presets and insights."), 13f, C.MUTED), t = 4)
        }
        box.add(st)

        if (!Account.isLoggedIn) {
            val lc = c.card(14)
            lc.add(c.text(t("Sign in to buy Premium or redeem a key. Your membership is stored on your account, so you can restore it on any device."), 13f, C.MUTED))
            lc.add(c.goldButton("Sign in") { AuthDialog.show(ctx) { render() } }, t = 10)
            box.add(lc, t = 12)
        }

        // plans
        box.add(c.sectionTitle("MEMBERSHIP PLANS"), t = 20, b = 8)
        for (p in AppConfig.plans) box.add(planCard(p), b = 10)
        box.add(c.text(t("One-time purchases for the selected duration. There is no automatic renewal. Buying while Premium is active extends it from your current expiry date."), 11.5f, C.MUTED), t = 2)

        // key
        box.add(c.sectionTitle("HAVE A PREMIUM KEY?"), t = 22, b = 8)
        val kc = c.card(14)
        val key = EditText(c); key.hint = "XXXX-XXXX-XXXX-XXXX"; key.setTextColor(C.TEXT); key.setHintTextColor(C.MUTED); key.setSingleLine(true)
        key.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        kc.add(key)
        kc.add(c.goldButton("Redeem key") { redeem(key.text.toString().trim()) }, t = 10)
        box.add(kc)

        // restore
        box.add(c.ghostButton("Restore membership") { restore() }, t = 14)

        // history
        val h = history
        if (h != null) {
            box.add(c.sectionTitle("PURCHASE HISTORY"), t = 22, b = 8)
            val hc = c.card(14)
            val pays = h.optJSONArray("payments")
            var shown = 0
            if (pays != null) for (i in 0 until pays.length()) {
                val p = pays.getJSONObject(i)
                if (p.optString("type") != "subscription") continue
                shown++
                val r = c.hbox()
                val col = c.vbox()
                col.add(c.text("${p.optString("planId")}  ·  ₹${p.optInt("amountPaise") / 100}", 13.5f, medium = true))
                col.add(c.text(fmtIso(p.optString("createdAt")), 11.5f, C.MUTED), t = 2)
                r.add(col, w = 0, weight = 1f)
                val status = p.optString("status")
                r.add(c.badge(status.uppercase(), when (status) { "paid" -> C.GREEN; "failed", "cancelled" -> C.RED; else -> C.GOLD }))
                hc.add(r, b = 10)
            }
            val subs = h.optJSONArray("subscriptions")
            if (subs != null) for (i in 0 until subs.length()) {
                val s = subs.getJSONObject(i)
                if (s.optString("source") == "payment") continue
                shown++
                hc.add(c.text("${if (s.optString("source") == "redeem") t("Redeemed key") else t("Added by admin")}: +${s.optInt("days")} ${t("days")} · ${fmtIso(s.optString("createdAt"))}", 12.5f, C.MUTED), b = 8)
            }
            if (shown == 0) hc.add(c.text(t("No purchases yet."), 13f, C.MUTED))
            box.add(hc)
        }

        // support developer
        box.add(c.sectionTitle("SUPPORT THE DEVELOPER ❤️"), t = 22, b = 8)
        val sc = c.card(14)
        sc.add(c.text(t("Optional. Contributions help fund new features and server costs. They do not unlock Premium."), 13f, C.MUTED))
        sc.add(c.ghostButton("Support the Developer") { ctx.push(SupportScreen(ctx)) }, t = 10)
        box.add(sc)
    }

    private fun planCard(p: Plan): View {
        val c = ctx
        val card = c.card(14)
        val row = c.hbox()
        val col = c.vbox()
        col.add(c.text(p.label, 17f, bold = true))
        val perDay = if (p.days > 1) "₹${String.format("%.1f", p.amountPaise / 100.0 / p.days).trimEnd('0').trimEnd('.')} ${t("per day")}" else t("Try Premium for a day")
        col.add(c.text(perDay, 12f, C.MUTED), t = 3)
        if (p.id == "d30") col.add(c.badge("BEST VALUE", C.GOLD), t = 6)
        row.add(col, w = 0, weight = 1f)
        row.add(c.text("₹${p.rupees}", 24f, C.GOLD, bold = true), r = 14)
        row.add(c.goldButton(if (Account.isPremium && !Account.unlimited) "Renew" else "Buy") { buy(p) })
        card.add(row)
        return card
    }

    private fun buy(p: Plan) {
        if (busy) return
        if (Account.unlimited) { toast(ctx, t("Your developer account already has unlimited premium.")); return }
        if (!Account.isLoggedIn) { AuthDialog.show(ctx) { render() }; return }
        PayFlow.run(ctx, "/v1/payments/order", JSONObject().put("planId", p.id), "/v1/payments/verify", "/v1/payments/failed", "Premium – ${p.label}",
            { busy = it }) { v ->
            v.json?.optJSONObject("me")?.let { Account.setMe(it) } ?: Backend.refreshMe()
            Dialogs.message(ctx, t("Premium activated"), "${t("Thank you! Your membership is active until")} ${fmtIso(v.json?.optJSONObject("subscription")?.optString("expiresAt"))}.")
            loadHistory(); render()
        }
    }

    private fun redeem(key: String) {
        if (key.length < 8) { toast(ctx, t("Enter your premium key.")); return }
        if (!Account.isLoggedIn) { AuthDialog.show(ctx) { render() }; return }
        Api.call("POST", "/v1/redeem", JSONObject().put("key", key)) { r ->
            if (r.ok) {
                r.json?.optJSONObject("me")?.let { Account.setMe(it) } ?: Backend.refreshMe()
                Dialogs.message(ctx, t("Key redeemed"), "${t("Premium is active until")} ${fmtIso(r.json?.optJSONObject("subscription")?.optString("expiresAt"))}.")
                loadHistory(); render()
            } else Dialogs.message(ctx, t("Could not redeem"), if (r.code == 429) t("Too many attempts. Please wait a few minutes and try again.") else r.errorText(t("This key is not valid.")))
        }
    }

    private fun restore() {
        if (!Account.isLoggedIn) { AuthDialog.show(ctx) { render() }; return }
        Backend.refreshMe { r ->
            if (r.ok) { toast(ctx, if (Account.isPremium) t("Membership restored.") else t("No active membership found on this account.")); loadHistory(); render() }
            else toast(ctx, r.errorText())
        }
    }
}

class SupportScreen(act: MainActivity) : Screen(act) {
    override val title = "Support the Developer"
    override val bgVariant = 3
    private var amount = 20
    private lateinit var chipRow: LinearLayout
    private lateinit var custom: EditText
    private lateinit var message: EditText
    private lateinit var payBtn: TextView
    private lateinit var historyBox: LinearLayout
    private var busy = false

    override fun build(): View = page {
        val c = ctx
        add(headline("Support the Developer ❤️"))
        val intro = c.card(14)
        intro.add(c.text(t("Help us improve the experience. Your support helps us develop new features and keep improving the application. Thank you for supporting independent development!"), 13.5f))
        intro.add(c.text(t("Contributions are completely optional and do not unlock Premium. Premium is a separate purchase."), 12f, C.MUTED), t = 8)
        add(intro, t = 10)
        add(c.sectionTitle("CHOOSE AN AMOUNT"), t = 18, b = 8)
        chipRow = c.hbox()
        val hs = android.widget.HorizontalScrollView(c); hs.isHorizontalScrollBarEnabled = false; hs.addView(chipRow)
        add(hs)
        custom = EditText(c); custom.hint = t("Custom amount in ₹"); custom.setTextColor(C.TEXT); custom.setHintTextColor(C.MUTED); custom.setSingleLine(true)
        custom.inputType = InputType.TYPE_CLASS_NUMBER
        custom.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { val v = s?.toString()?.toIntOrNull(); if (v != null) { amount = v; renderChips(false); updatePay() } }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        add(custom, t = 10)
        message = EditText(c); message.hint = t("Message to the developer (optional)"); message.setTextColor(C.TEXT); message.setHintTextColor(C.MUTED)
        message.filters = arrayOf(android.text.InputFilter.LengthFilter(280)); message.minLines = 2
        add(message, t = 6)
        payBtn = c.goldButton("Contribute") { contribute() }
        add(payBtn, t = 14)
        add(c.sectionTitle("YOUR CONTRIBUTIONS"), t = 22, b = 8)
        historyBox = c.vbox(); add(historyBox)
        renderChips(true); updatePay(); loadHistory()
    }

    private fun renderChips(clearCustom: Boolean) {
        chipRow.removeAllViews()
        for (a in AppConfig.suggestedContribution) chipRow.add(ctx.chip("₹$a", amount == a) { amount = a; custom.setText(""); renderChips(true); updatePay() }, r = 8)
    }

    private fun updatePay() { payBtn.text = "${t("Contribute")} ₹$amount" }

    private fun contribute() {
        if (busy) return
        if (amount < AppConfig.minContribution || amount > AppConfig.maxContribution) { toast(ctx, "${t("Enter an amount between")} ₹${AppConfig.minContribution} ${t("and")} ₹${AppConfig.maxContribution}."); return }
        if (!Account.isLoggedIn) { AuthDialog.show(ctx) { }; return }
        val body = JSONObject().put("amountInr", amount)
        val m = message.text.toString().trim()
        if (m.isNotEmpty()) body.put("message", m)
        PayFlow.run(ctx, "/v1/contributions/order", body, "/v1/contributions/verify", "/v1/contributions/failed", "Support the developer", { busy = it }) {
            Dialogs.message(ctx, t("Thank you! ❤️"), t("Your contribution means a lot. It helps keep Resonance Studio growing."))
            message.setText(""); loadHistory()
        }
    }

    private fun loadHistory() {
        historyBox.removeAllViews()
        if (!Account.isLoggedIn) { historyBox.add(ctx.text(t("Sign in to see your contributions."), 13f, C.MUTED)); return }
        Api.call("GET", "/v1/contributions/history") { r ->
            historyBox.removeAllViews()
            val a = r.json?.optJSONArray("contributions")
            if (!r.ok || a == null || a.length() == 0) { historyBox.add(ctx.text(t("No contributions yet."), 13f, C.MUTED)); return@call }
            val card = ctx.card(14)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val row = ctx.hbox()
                val col = ctx.vbox()
                col.add(ctx.text("₹${o.optInt("amountPaise") / 100}", 14f, C.GOLD, bold = true))
                col.add(ctx.text(fmtIso(o.optString("createdAt")), 11.5f, C.MUTED), t = 2)
                row.add(col, w = 0, weight = 1f)
                row.add(ctx.badge(o.optString("status").uppercase(), if (o.optString("status") == "paid") C.GREEN else C.GOLD))
                card.add(row, b = if (i < a.length() - 1) 10 else 0)
            }
            historyBox.add(card)
        }
    }

    override fun onPlayerChanged() { }
}
