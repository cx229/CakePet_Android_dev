package com.cx.cakepet

import org.json.JSONObject
import kotlin.math.roundToInt

/** Reference sizes are a ratio, never the dimensions of an image. */
internal object PackSpace {
    fun normalize(root: JSONObject) {
        if (root.optInt("sourceRes", 0) > 0) return
        val source = 1000
        val logical = root.optInt("anchorRes", 128).coerceAtLeast(1)
        val ratio = source.toDouble() / logical
        val modes = root.optJSONObject("modes")
        modes?.keys()?.forEach { key ->
            val frames = modes.optJSONObject(key)?.optJSONArray("frames") ?: return@forEach
            for (i in 0 until frames.length()) {
                val frame = frames.optJSONObject(i) ?: continue
                val x = frame.opt("anchorX") as? Number
                val y = frame.opt("anchorY") as? Number
                if (x != null && x.toDouble() >= 0) frame.put("anchorX", (x.toDouble() * ratio).roundToInt())
                if (y != null) frame.put("anchorY", (y.toDouble() * ratio).roundToInt())
            }
        }
        root.put("sourceRes", source)
    }
}
