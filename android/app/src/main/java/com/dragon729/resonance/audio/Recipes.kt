package com.dragon729.resonance.audio

import org.json.JSONObject

/** Turns catalog recipes (JSON) into live audio layers. */
object Recipes {
    class ToneSpec(val mode: ToneMode, val carrier: Double, val beat: Double, val level: Float)

    fun toneSpec(recipe: JSONObject?): ToneSpec {
        val r = recipe ?: JSONObject()
        return ToneSpec(
            ToneMode.of(r.optString("mode", "binaural")),
            r.optDouble("carrier", 200.0).coerceIn(60.0, 900.0),
            r.optDouble("beat", 10.0).coerceIn(0.5, 100.0),
            r.optDouble("toneGain", 0.30).toFloat().coerceIn(0f, 0.6f)
        )
    }

    fun tone(sr: Int, spec: ToneSpec): ToneLayer {
        val t = ToneLayer(sr)
        t.mode = spec.mode
        t.level = spec.level
        t.snapTo(spec.carrier, spec.beat)
        return t
    }

    /** Pad + noise + bells part of a track recipe, or null when the recipe has none. */
    fun music(sr: Int, recipe: JSONObject?, seed: Int): Layer? {
        val r = recipe ?: return null
        val parts = ArrayList<Layer>()
        val pad = r.optJSONObject("pad")
        if (pad != null && pad.optDouble("gain", 0.0) > 0.0) {
            val ch = pad.optJSONArray("chord")
            val ratios = if (ch == null || ch.length() == 0) doubleArrayOf(1.0, 1.5, 2.0) else DoubleArray(ch.length()) { ch.optDouble(it, 1.0) }
            parts.add(PadLayer(sr, pad.optDouble("root", 110.0).coerceIn(30.0, 600.0), ratios, pad.optDouble("gain", 0.2).toFloat().coerceIn(0f, 0.6f), pad.optDouble("lfo", 0.04)))
        }
        val noise = r.optJSONObject("noise")
        if (noise != null && noise.optDouble("gain", 0.0) > 0.0) {
            parts.add(NoiseLayer(sr, NoiseLayer.colorOf(noise.optString("color")), noise.optDouble("cutoff", 900.0), noise.optDouble("gain", 0.05).toFloat().coerceIn(0f, 0.6f), seed))
        }
        val bells = r.optDouble("bells", 0.0).toFloat()
        if (bells > 0f) parts.add(BellLayer(sr, bells, 0.7f, seed + 5))
        return if (parts.isEmpty()) null else CompositeLayer(parts)
    }

    /** (soundscape id, gain) pairs referenced by a track recipe. */
    fun scapeRefs(recipe: JSONObject?): List<Pair<String, Float>> {
        val a = recipe?.optJSONArray("scapes") ?: return emptyList()
        val out = ArrayList<Pair<String, Float>>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            out.add(Pair(o.optString("id"), o.optDouble("gain", 0.3).toFloat()))
        }
        return out
    }

    fun scape(sr: Int, recipe: JSONObject?, fallbackKind: String, seed: Int): Layer {
        val kind = recipe?.optString("kind", fallbackKind) ?: fallbackKind
        return ScapeFactory.build(kind, (recipe?.optDouble("intensity", 0.6) ?: 0.6).toFloat(), (recipe?.optDouble("tone", 0.5) ?: 0.5).toFloat(), sr, seed)
    }
}
