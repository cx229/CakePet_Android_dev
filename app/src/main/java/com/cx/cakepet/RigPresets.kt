package com.cx.cakepet

import android.content.Context
import org.json.JSONObject

internal object RigPresets {
    fun palettes(ctx: Context): JSONObject = ctx.assets.open("CatTemplates.json").bufferedReader().use {
        JSONObject(it.readText())
    }

    fun apply(ctx: Context, root: JSONObject, name: String) {
        val palettes = palettes(ctx)
        val palette = palettes.getJSONObject(name)
        val form = root.optJSONObject("appearance") ?: JSONObject().also { root.put("appearance", it) }
        form.put("model", "baisu/2").put("preset", name)
        for (field in listOf("faceStyle", "bow", "earTag", "visor", "shades", "scarf", "eyeStyle", "stripeStyle", "stripeTipColor", "eyeFill", "eyeRimColor","eyeLineColor","eyeAccentColor","lightEars","glowTail","brushTail", "highlightColor", "bell", "stars", "skinName",
            "dragonHorns", "jadeScales", "jadeEars", "jadeTail", "crownHorns", "cloudEarring",
            "tasselCollar", "goldGuard", "darkEars", "cloudTail", "fireflyClip", "goldRibbon", "nightFlower", "moonHook", "petalCollar", "iceFlower", "starPatch","rubyDrop","starCollar","brassRing","seafoamTail","songHalo","featherWings","starCape","lilacTail","rangerHat","crescentCollar","whiteTip",
            "jadeBeads","windCharm","knotCharm","silkHat","trailScarf","jadeStreak","indigoTail",
            "mouthStyle","mouthColor","outingMouth","innerEar","innerEarColor","innerEarAccentColor","whiskers",
            "forehead","chinStyle","chestStyle","chestColor","pawStyle","pawColor","detailStyle","tipStyle","cheekFur","earShape","faceContour")) form.remove(field)
        palette.keys().forEach { form.put(it, palette.get(it)) }
        val still = root.optJSONObject("modes")?.optJSONObject("外出")?.optJSONArray("frames")?.optJSONObject(0)
        if (still != null && palettes.keys().asSequence().any { still.optString("res") == "外出/$it.png" })
            if(ctx.assets.list("baishu-rig/外出")?.contains(palette.getString("still")+".png")==true)
                still.put("res", "外出/${palette.getString("still")}.png")
    }
}

/** One static thumbnail per template. Never start an animation loop for the whole catalog. */
internal class PresetThumbnail(private val app: Context) {
    private val raw by lazy {
        app.assets.open("baishu-rig/modes.jsonc").bufferedReader().use { it.readText() }
    }
    private val images = mutableMapOf<String, android.graphics.Bitmap>()
    suspend fun load(key: String): android.graphics.Bitmap? {
        images[key]?.let { return it }
        val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                val doc = JSONObject(raw).put("decodeTarget", 144)
                RigPresets.apply(app, doc, key)
                val mode = doc.getJSONObject("modes").getJSONObject("静坐")
                val res = requireNotNull(RigModes.frames("静坐", mode)).getJSONObject(0).getString("res")
                RigPack(app, "baishu-rig", RoleSource.ASSETS, doc).render(res, now = 1000L)
            }.onFailure { android.util.Log.w("PresetThumbnail", "无法预览模板 $key", it) }.getOrNull()
        }
        if (bitmap != null) images[key] = bitmap
        return bitmap
    }
}
