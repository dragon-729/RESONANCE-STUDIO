package com.dragon729.resonance.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/** Tiny wrapper around app-private SharedPreferences. */
object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(ctx: Context) { sp = ctx.applicationContext.getSharedPreferences("resonance_prefs", Context.MODE_PRIVATE) }
    fun str(k: String, d: String = ""): String = sp.getString(k, d) ?: d
    fun putStr(k: String, v: String?) { sp.edit().apply { if (v == null) remove(k) else putString(k, v) }.apply() }
    fun bool(k: String, d: Boolean = false) = sp.getBoolean(k, d)
    fun putBool(k: String, v: Boolean) { sp.edit().putBoolean(k, v).apply() }
    fun int(k: String, d: Int = 0) = sp.getInt(k, d)
    fun putInt(k: String, v: Int) { sp.edit().putInt(k, v).apply() }
    fun float(k: String, d: Float = 0f) = sp.getFloat(k, d)
    fun putFloat(k: String, v: Float) { sp.edit().putFloat(k, v).apply() }
    fun long(k: String, d: Long = 0L) = sp.getLong(k, d)
    fun putLong(k: String, v: Long) { sp.edit().putLong(k, v).apply() }
    fun remove(k: String) { sp.edit().remove(k).apply() }
    fun clearAll() { sp.edit().clear().apply() }
}

/** Persisted list of JSON-serialisable items. */
class JsonStore<T>(private val key: String, private val from: (JSONObject) -> T, private val to: (T) -> JSONObject, private val cap: Int = 500) {
    private var cache: MutableList<T>? = null
    val items: MutableList<T>
        get() {
            var c = cache
            if (c == null) {
                c = ArrayList()
                try {
                    val a = JSONArray(Prefs.str(key, "[]"))
                    for (i in 0 until a.length()) try { c.add(from(a.getJSONObject(i))) } catch (_: Exception) { }
                } catch (_: Exception) { }
                cache = c
            }
            return c
        }
    fun save() {
        val a = JSONArray()
        val list = items
        val start = if (list.size > cap) list.size - cap else 0
        for (i in start until list.size) a.put(to(list[i]))
        Prefs.putStr(key, a.toString())
    }
    fun toJsonArray(): JSONArray { val a = JSONArray(); items.forEach { a.put(to(it)) }; return a }
    fun replaceAll(arr: JSONArray?) {
        items.clear()
        if (arr != null) for (i in 0 until arr.length()) try { items.add(from(arr.getJSONObject(i))) } catch (_: Exception) { }
        save()
    }
    fun clear() { items.clear(); save() }
}

class SavedMix(val id: String, var name: String, val layers: JSONArray) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("layers", layers)
    companion object { fun from(o: JSONObject) = SavedMix(o.optString("id", newId()), o.optString("name", "Mix"), o.optJSONArray("layers") ?: JSONArray()) }
}

object UserData {
    val presets = JsonStore("presets", { Preset.from(it) }, { it.toJson() }, 200)
    val journeys = JsonStore("journeys", { Journey.from(it) }, { it.toJson() }, 200)
    val mixes = JsonStore("mixes", { SavedMix.from(it) }, { it.toJson() }, 200)
    val sessions = JsonStore("sessions", { SessionRec.from(it) }, { it.toJson() }, 5000)

    // favourites: "track:<id>", "scape:<id>", "preset:<id>"
    private fun favSet(): MutableSet<String> {
        val s = LinkedHashSet<String>()
        try { val a = JSONArray(Prefs.str("favourites", "[]")); for (i in 0 until a.length()) s.add(a.getString(i)) } catch (_: Exception) { }
        return s
    }
    fun isFav(kind: String, id: String) = favSet().contains("$kind:$id")
    fun toggleFav(kind: String, id: String): Boolean {
        val s = favSet(); val k = "$kind:$id"
        val now = if (s.contains(k)) { s.remove(k); false } else { s.add(k); true }
        Prefs.putStr("favourites", JSONArray(s.toList()).toString())
        return now
    }
    fun favourites(): List<Pair<String, String>> = favSet().mapNotNull {
        val i = it.indexOf(':'); if (i < 0) null else Pair(it.substring(0, i), it.substring(i + 1))
    }
    fun setFavourites(list: List<Pair<String, String>>) { Prefs.putStr("favourites", JSONArray(list.map { "${it.first}:${it.second}" }).toString()) }

    // recently played "track:<id>"
    fun recent(): List<String> = try { val a = JSONArray(Prefs.str("recent", "[]")); (0 until a.length()).map { a.getString(it) } } catch (_: Exception) { emptyList() }
    fun addRecent(kind: String, id: String) {
        val l = ArrayList(recent()); val k = "$kind:$id"
        l.remove(k); l.add(0, k)
        Prefs.putStr("recent", JSONArray(l.take(20)).toString())
    }

    fun backupJson(): JSONObject = JSONObject()
        .put("presets", presets.toJsonArray()).put("journeys", journeys.toJsonArray()).put("mixes", mixes.toJsonArray())
        .put("favourites", JSONArray().also { a -> favourites().forEach { a.put(JSONObject().put("kind", it.first).put("itemId", it.second)) } })
        .put("settings", JSONObject().put("volume", Prefs.float("volume", 0.8f).toDouble()).put("theme", Prefs.str("theme", "dark")).put("bgTheme", Prefs.int("bgTheme", 0))
            .put("language", Prefs.str("language", "en")).put("fadeIn", Prefs.int("fadeIn", 1500)).put("quality", Prefs.int("quality", 44100)))

    fun restoreJson(o: JSONObject) {
        presets.replaceAll(o.optJSONArray("presets"))
        journeys.replaceAll(o.optJSONArray("journeys"))
        mixes.replaceAll(o.optJSONArray("mixes"))
        val fa = o.optJSONArray("favourites")
        if (fa != null) setFavourites((0 until fa.length()).mapNotNull { i -> fa.optJSONObject(i)?.let { Pair(it.optString("kind"), it.optString("itemId")) } })
        val s = o.optJSONObject("settings")
        if (s != null) {
            if (s.has("volume")) Prefs.putFloat("volume", s.optDouble("volume", 0.8).toFloat())
            if (s.has("theme")) Prefs.putStr("theme", s.optString("theme", "dark"))
            if (s.has("bgTheme")) Prefs.putInt("bgTheme", s.optInt("bgTheme", 0))
            if (s.has("language")) Prefs.putStr("language", s.optString("language", "en"))
            if (s.has("fadeIn")) Prefs.putInt("fadeIn", s.optInt("fadeIn", 1500))
            if (s.has("quality")) Prefs.putInt("quality", s.optInt("quality", 44100))
        }
    }

    fun wipeLocal() { presets.clear(); journeys.clear(); mixes.clear(); sessions.clear(); Prefs.remove("favourites"); Prefs.remove("recent") }
}

/** Minimal change bus so screens can refresh when account/config/catalog change. */
object Bus {
    val listeners = CopyOnWriteArrayList<() -> Unit>()
    fun fire() { for (l in listeners) try { l() } catch (_: Exception) { } }
}
