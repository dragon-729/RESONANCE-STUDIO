package com.dragon729.resonance.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

class Plan(val id: String, val label: String, val days: Int, val amountPaise: Int) {
    val rupees: Int get() = amountPaise / 100
}

/** Server-driven configuration with safe offline defaults (prices are final: ₹2/10/40/80/99). */
object AppConfig {
    private const val DEFAULT = """{"maintenance":false,"maintenanceMessage":"","minAppVersionCode":1,
      "features":{"mixer":true,"journeys":true,"insights":true,"contributions":true,"redeem":true,"downloads":true},
      "freeLimits":{"freeBands":["delta","alpha"],"maxCustomPresets":3,"freePrecisionHz":0.5,"premiumPrecisionHz":0.01,
        "mixerPremiumOnly":true,"customJourneysPremiumOnly":true,"advancedInsightsPremiumOnly":true},
      "plans":[{"id":"d1","label":"1 Day","days":1,"amountPaise":200},{"id":"d3","label":"3 Days","days":3,"amountPaise":1000},
        {"id":"d7","label":"7 Days","days":7,"amountPaise":4000},{"id":"d15","label":"15 Days","days":15,"amountPaise":8000},
        {"id":"d30","label":"1 Month","days":30,"amountPaise":9900}],
      "contribution":{"suggestedInr":[5,10,20,50,100,200],"minInr":1,"maxInr":50000},"announcements":[]}"""

    var json: JSONObject = JSONObject(DEFAULT)
        private set

    fun load() {
        val cached = Prefs.str("config_cache", "")
        if (cached.isNotEmpty()) try { json = JSONObject(cached) } catch (_: Exception) { }
    }

    fun update(o: JSONObject) { json = o; Prefs.putStr("config_cache", o.toString()); Bus.fire() }

    val maintenance: Boolean get() = json.optBoolean("maintenance", false)
    val maintenanceMessage: String get() = json.optString("maintenanceMessage", "")
    val minAppVersion: Int get() = json.optInt("minAppVersionCode", 1)
    fun feature(name: String): Boolean = json.optJSONObject("features")?.optBoolean(name, true) ?: true
    private val limits: JSONObject get() = json.optJSONObject("freeLimits") ?: JSONObject()
    val freeBands: List<String> get() { val a = limits.optJSONArray("freeBands") ?: JSONArray(); return (0 until a.length()).map { a.getString(it) } }
    val maxCustomPresets: Int get() = limits.optInt("maxCustomPresets", 3)
    val freePrecision: Double get() = limits.optDouble("freePrecisionHz", 0.5)
    val premiumPrecision: Double get() = limits.optDouble("premiumPrecisionHz", 0.01)
    val mixerPremiumOnly: Boolean get() = limits.optBoolean("mixerPremiumOnly", true)
    val journeysPremiumOnly: Boolean get() = limits.optBoolean("customJourneysPremiumOnly", true)
    val insightsPremiumOnly: Boolean get() = limits.optBoolean("advancedInsightsPremiumOnly", true)

    val plans: List<Plan> get() {
        val a = json.optJSONArray("plans") ?: return emptyList()
        return (0 until a.length()).map { val o = a.getJSONObject(it); Plan(o.getString("id"), o.optString("label"), o.optInt("days"), o.optInt("amountPaise")) }
    }
    val suggestedContribution: List<Int> get() {
        val a = json.optJSONObject("contribution")?.optJSONArray("suggestedInr") ?: return listOf(5, 10, 20, 50, 100, 200)
        return (0 until a.length()).map { a.getInt(it) }
    }
    val minContribution: Int get() = json.optJSONObject("contribution")?.optInt("minInr", 1) ?: 1
    val maxContribution: Int get() = json.optJSONObject("contribution")?.optInt("maxInr", 50000) ?: 50000
    val announcements: List<Pair<String, String>> get() {
        val a = json.optJSONArray("announcements") ?: return emptyList()
        return (0 until a.length()).map { val o = a.getJSONObject(it); Pair(o.optString("title"), o.optString("body")) }
    }
}

/** Signed-in account + entitlements. The server is the source of truth; this is a cache for the UI. */
object Account {
    private var me: JSONObject? = null

    fun load() {
        val s = Prefs.str("me_cache", "")
        if (s.isNotEmpty()) try { me = JSONObject(s) } catch (_: Exception) { }
    }

    val isLoggedIn: Boolean get() = Prefs.str("access_token").isNotEmpty() || Prefs.str("refresh_token").isNotEmpty()
    val email: String get() = me?.optString("email", "") ?: ""
    val displayName: String get() = me?.optString("displayName", "")?.ifBlank { null } ?: email.substringBefore('@')
    val isAdmin: Boolean get() = me?.optString("role") == "admin"
    val unlimited: Boolean get() = me?.optBoolean("unlimited", false) ?: false

    val premiumUntilMs: Long get() {
        val s = me?.optString("premiumExpiresAt", "") ?: ""
        if (s.isBlank() || s == "null") return 0L
        return try { Instant.parse(s).toEpochMilli() } catch (_: Exception) { 0L }
    }

    val isPremium: Boolean get() = isLoggedIn && (unlimited || premiumUntilMs > System.currentTimeMillis())
    val remainingMs: Long get() = if (unlimited) Long.MAX_VALUE else maxOf(0L, premiumUntilMs - System.currentTimeMillis())

    fun setMe(o: JSONObject?) {
        me = o
        Prefs.putStr("me_cache", o?.toString())
        Bus.fire()
    }

    fun setSession(access: String?, refresh: String?) {
        Prefs.putStr("access_token", access); Prefs.putStr("refresh_token", refresh)
    }

    fun clear() { me = null; Prefs.remove("me_cache"); Prefs.remove("access_token"); Prefs.remove("refresh_token"); Bus.fire() }

    // ---- entitlements (UI gating; the server decides which audio URLs it serves)
    fun bandAllowed(id: String): Boolean = isPremium || AppConfig.freeBands.contains(id)
    val precision: Double get() = if (isPremium) AppConfig.premiumPrecision else AppConfig.freePrecision
    val maxPresets: Int get() = if (isPremium) Int.MAX_VALUE else AppConfig.maxCustomPresets
    val canMix: Boolean get() = isPremium || !AppConfig.mixerPremiumOnly
    val canCustomJourney: Boolean get() = isPremium || !AppConfig.journeysPremiumOnly
    val advancedInsights: Boolean get() = isPremium || !AppConfig.insightsPremiumOnly
    fun locked(premiumContent: Boolean): Boolean = premiumContent && !isPremium
}

object Catalog {
    @Volatile var data: CatalogData = CatalogData(emptyList(), emptyList(), emptyList())
        private set

    fun load(ctx: Context) {
        val cached = Prefs.str("catalog_cache", "")
        if (cached.isNotEmpty()) try { data = CatalogData.parse(JSONObject(cached)); if (data.tracks.isNotEmpty()) return } catch (_: Exception) { }
        try {
            val txt = ctx.assets.open("catalog.json").bufferedReader().use { it.readText() }
            data = CatalogData.parse(JSONObject(txt))
        } catch (_: Exception) { }
    }

    fun update(o: JSONObject) {
        val d = CatalogData.parse(o)
        if (d.tracks.isEmpty() && d.scapes.isEmpty()) return
        data = d
        Prefs.putStr("catalog_cache", o.toString())
        Bus.fire()
    }
}
