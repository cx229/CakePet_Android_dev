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
            "tasselCollar", "goldGuard", "darkEars", "cloudTail", "fireflyClip", "goldRibbon", "nightFlower", "moonHook", "petalCollar", "iceFlower", "starPatch","rubyDrop","starCollar","brassRing","seafoamTail","songHalo","featherWings","starCape","lilacTail","rangerHat","crescentCollar","whiteTip")) form.remove(field)
        palette.keys().forEach { form.put(it, palette.get(it)) }
        val still = root.optJSONObject("modes")?.optJSONObject("外出")?.optJSONArray("frames")?.optJSONObject(0)
        if (still != null && palettes.keys().asSequence().any { still.optString("res") == "外出/$it.png" })
            if(ctx.assets.list("baishu-rig/外出")?.contains(palette.getString("still")+".png")==true)
                still.put("res", "外出/${palette.getString("still")}.png")
    }
}
