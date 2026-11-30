package com.dragon729.resonance.data

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class Band(val id: String, val name: String, val lo: Double, val hi: Double, val tagline: String, val desc: String, val color: Int) {
    val label: String get() = "${fmt(lo)}–${fmt(hi)} Hz"
    private fun fmt(v: Double) = if (v == v.toInt().toDouble()) v.toInt().toString() else v.toString()
}

object Bands {
    val all = listOf(
        Band("delta", "DELTA", 0.5, 4.0, "Sleep and relaxation", "Very slow beats often used for winding down and sleep routines.", 0xFF647CFF.toInt()),
        Band("theta", "THETA", 4.0, 8.0, "Meditation and creativity", "Slow beats often used for meditation, daydreaming and creative sessions.", 0xFF8655E8.toInt()),
        Band("alpha", "ALPHA", 8.0, 13.0, "Calm and relaxed attention", "Gentle beats often used for calm, relaxed attention and light study.", 0xFF4FC3A1.toInt()),
        Band("beta", "BETA", 13.0, 30.0, "Active concentration", "Faster beats often used for active concentration and work sessions.", 0xFFE9A93F.toInt()),
        Band("gamma", "GAMMA", 30.0, 100.0, "Higher-frequency audio experiences", "High-frequency beats for exploratory listening experiences.", 0xFFE5634D.toInt())
    )
    const val MIN_HZ = 0.5
    const val MAX_HZ = 100.0
    fun of(hz: Double): Band = all.firstOrNull { hz < it.hi } ?: all.last()
    fun byId(id: String?): Band? = all.firstOrNull { it.id == id }
}

fun parseColor(hex: String?, fallback: Int): Int = try { Color.parseColor(hex) } catch (e: Exception) { fallback }

class Track(
    val id: String, val title: String, val category: String, val description: String, val band: String,
    val durationSec: Int, val premium: Boolean, val art1: Int, val art2: Int, val recipe: JSONObject?, val audioUrl: String?
) {
    companion object {
        fun from(o: JSONObject): Track {
            val art = o.optJSONArray("art")
            return Track(
                o.getString("id"), o.optString("title", o.getString("id")), o.optString("category", "relaxation"),
                o.optString("description", ""), o.optString("band", "alpha"), o.optInt("durationSec", 1800),
                o.optBoolean("premium", false),
                parseColor(art?.optString(0), 0xFF2A1B5E.toInt()), parseColor(art?.optString(1), 0xFFE9A93F.toInt()),
                o.optJSONObject("recipe"), if (o.isNull("audioUrl")) null else o.optString("audioUrl").ifBlank { null }
            )
        }
    }
}

class Scape(
    val id: String, val title: String, val group: String, val description: String, val premium: Boolean,
    val art1: Int, val art2: Int, val recipe: JSONObject?, val audioUrl: String?
) {
    companion object {
        fun from(o: JSONObject): Scape {
            val art = o.optJSONArray("art")
            return Scape(
                o.getString("id"), o.optString("title", o.getString("id")), o.optString("group", "nature"),
                o.optString("description", ""), o.optBoolean("premium", false),
                parseColor(art?.optString(0), 0xFF10271C.toInt()), parseColor(art?.optString(1), 0xFF58C7F0.toInt()),
                o.optJSONObject("recipe"), if (o.isNull("audioUrl")) null else o.optString("audioUrl").ifBlank { null }
            )
        }
    }
}

class Category(val id: String, val title: String, val sort: Int, val kind: String)

class CatalogData(val categories: List<Category>, val tracks: List<Track>, val scapes: List<Scape>) {
    fun track(id: String?): Track? = tracks.firstOrNull { it.id == id }
    fun scape(id: String?): Scape? = scapes.firstOrNull { it.id == id }
    val trackCategories: List<Category> get() = categories.filter { it.kind == "track" }.sortedBy { it.sort }
    val scapeGroups: List<Category> get() = categories.filter { it.kind == "soundscape" }.sortedBy { it.sort }

    companion object {
        fun parse(root: JSONObject): CatalogData {
            val cats = ArrayList<Category>()
            val ca = root.optJSONArray("categories") ?: JSONArray()
            for (i in 0 until ca.length()) {
                val c = ca.getJSONObject(i)
                cats.add(Category(c.getString("id"), c.optString("title", c.getString("id")), c.optInt("sort", i), c.optString("kind", "track")))
            }
            val ts = ArrayList<Track>()
            val ta = root.optJSONArray("tracks") ?: JSONArray()
            for (i in 0 until ta.length()) try { ts.add(Track.from(ta.getJSONObject(i))) } catch (_: Exception) { }
            val ss = ArrayList<Scape>()
            val sa = root.optJSONArray("soundscapes") ?: JSONArray()
            for (i in 0 until sa.length()) try { ss.add(Scape.from(sa.getJSONObject(i))) } catch (_: Exception) { }
            return CatalogData(cats, ts, ss)
        }
    }
}

fun newId(): String = UUID.randomUUID().toString()

// ----------------------------------------------------------------------------- user content

class Preset(val id: String, var name: String, var beat: Double, var carrier: Double, var mode: String, var volume: Float, var favourite: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("beat", beat).put("carrier", carrier)
        .put("mode", mode).put("volume", volume.toDouble()).put("favourite", favourite)
    companion object {
        fun from(o: JSONObject) = Preset(o.optString("id", newId()), o.optString("name", "Preset"), o.optDouble("beat", 10.0),
            o.optDouble("carrier", 200.0), o.optString("mode", "binaural"), o.optDouble("volume", 0.8).toFloat(), o.optBoolean("favourite", false))
    }
}

class Stage(var name: String, var kind: String, var beatStart: Double, var beatEnd: Double, var minutes: Double, var carrier: Double = 200.0, var scapeId: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("kind", kind).put("beatStart", beatStart).put("beatEnd", beatEnd)
        .put("minutes", minutes).put("carrier", carrier).put("scapeId", scapeId ?: JSONObject.NULL)
    companion object {
        fun from(o: JSONObject) = Stage(o.optString("name", "Stage"), o.optString("kind", "alpha"), o.optDouble("beatStart", 10.0),
            o.optDouble("beatEnd", 10.0), o.optDouble("minutes", 5.0), o.optDouble("carrier", 200.0),
            if (o.isNull("scapeId")) null else o.optString("scapeId").ifBlank { null })
        /** Stage templates by kind. */
        fun template(kind: String, minutes: Double): Stage = when (kind) {
            "relax" -> Stage("Relaxation", kind, 10.0, 8.0, minutes, 200.0, "soft-wind")
            "alpha" -> Stage("Alpha experience", kind, 10.0, 10.0, minutes, 220.0)
            "beta" -> Stage("Beta experience", kind, 16.0, 18.0, minutes, 250.0)
            "theta" -> Stage("Theta experience", kind, 6.0, 5.5, minutes, 200.0)
            "delta" -> Stage("Delta experience", kind, 2.5, 1.5, minutes, 150.0)
            "gamma" -> Stage("Gamma experience", kind, 38.0, 40.0, minutes, 260.0)
            "breathe" -> Stage("Breathing session", kind, 8.0, 8.0, minutes, 200.0, "soft-wind")
            "ambient" -> Stage("Ambient", kind, 5.0, 4.0, minutes, 180.0, "space-atmosphere")
            else -> Stage("Cooldown", "cooldown", 12.0, 8.0, minutes, 210.0, "soft-wind")
        }
    }
}

class Journey(val id: String, var name: String, var description: String, val stages: MutableList<Stage>, val builtin: Boolean = false, val premium: Boolean = false) {
    val totalMinutes: Double get() = stages.sumOf { it.minutes }
    fun toJson(): JSONObject {
        val a = JSONArray(); stages.forEach { a.put(it.toJson()) }
        return JSONObject().put("id", id).put("name", name).put("description", description).put("stages", a)
    }
    companion object {
        fun from(o: JSONObject): Journey {
            val st = ArrayList<Stage>()
            val a = o.optJSONArray("stages") ?: JSONArray()
            for (i in 0 until a.length()) st.add(Stage.from(a.getJSONObject(i)))
            return Journey(o.optString("id", newId()), o.optString("name", "Journey"), o.optString("description", ""), st)
        }
        val builtins: List<Journey> = listOf(
            Journey("j-focus", "Focus Journey", "Ease in, reach an active beta state, then cool down.", mutableListOf(
                Stage("Relaxation", "relax", 10.0, 9.0, 5.0, 200.0, "soft-wind"),
                Stage("Alpha experience", "alpha", 10.0, 10.5, 5.0, 220.0),
                Stage("Beta experience", "beta", 15.0, 18.0, 20.0, 250.0),
                Stage("Cooldown", "cooldown", 12.0, 8.0, 5.0, 210.0, "soft-wind")), true, false),
            Journey("j-sleep", "Sleep Journey", "Wind down from relaxation through theta into deep delta.", mutableListOf(
                Stage("Relaxation", "relax", 10.0, 8.0, 5.0, 200.0, "rain"),
                Stage("Theta experience", "theta", 6.5, 5.0, 10.0, 190.0, "rain"),
                Stage("Delta experience", "delta", 3.0, 1.5, 20.0, 150.0, "ocean-waves"),
                Stage("Gentle ambient audio", "ambient", 2.0, 1.5, 30.0, 140.0, "space-atmosphere")), true, false),
            Journey("j-meditation", "Meditation Journey", "Breathing, ambient meditation, relaxation and a gentle finish.", mutableListOf(
                Stage("Breathing session", "breathe", 8.0, 8.0, 5.0, 200.0, "soft-wind"),
                Stage("Ambient meditation", "theta", 6.0, 5.5, 15.0, 200.0, "forest"),
                Stage("Relaxation audio", "relax", 9.0, 8.0, 7.0, 210.0, "gentle-stream"),
                Stage("Session completion", "cooldown", 10.0, 8.0, 3.0, 210.0, "soft-wind")), true, true)
        )
    }
}

class SessionRec(val id: String, val startedAt: Long, var durationSec: Int, val kind: String, val refId: String?, val category: String?, val frequencyHz: Double, var completed: Boolean, var synced: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("startedAt", startedAt).put("durationSec", durationSec).put("kind", kind)
        .put("refId", refId ?: JSONObject.NULL).put("category", category ?: JSONObject.NULL).put("frequencyHz", frequencyHz)
        .put("completed", completed).put("synced", synced)
    companion object {
        fun from(o: JSONObject) = SessionRec(o.optString("id", newId()), o.optLong("startedAt"), o.optInt("durationSec"), o.optString("kind", "frequency"),
            if (o.isNull("refId")) null else o.optString("refId"), if (o.isNull("category")) null else o.optString("category"),
            o.optDouble("frequencyHz", 0.0), o.optBoolean("completed"), o.optBoolean("synced"))
    }
}
