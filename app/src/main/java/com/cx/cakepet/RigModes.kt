package com.cx.cakepet

import org.json.JSONArray
import org.json.JSONObject

/** Runtime projection only. Never serialize synthetic frame names into the role ZIP. */
internal object RigModes {
    private const val PREFIX = "@cakepet-rig/"
    fun token(res: String) = res.startsWith(PREFIX)
    fun name(res: String) = res.removePrefix(PREFIX).substringAfter('/')
    fun index(res: String) = res.removePrefix(PREFIX).substringBefore('/').toInt()
    fun skeletal(m: JSONObject) = m.has("motion") || m.has("keyframes") || m.optString("type") == "skeletal"
    private fun defaultStep(id: String) = when (id) {
        "walk", "roll" -> 2
        "run" -> 3
        else -> 0
    }
    val durations = linkedMapOf(
        "idle" to 4000,
        "walk" to 700,
        "run" to 400,
        "sit" to 4200,
        "loading" to 3600,
        "sleep" to 5400,
        "wake" to 900,
        "leftPaw" to 420,
        "rightPaw" to 420,
        "bothPaws" to 500,
        "drag" to 1600,
        "fall" to 2600,
        "purr" to 2000,
        "stretch" to 1300,
        "meow" to 1100,
        "roll" to 1250,
        "play" to 7500,
        "playMouse" to 5600,
        "playFeather" to 6600,
        "playFish" to 6400,
    )
    fun frames(name: String, m: JSONObject): JSONArray? {
        val motion = m.optString("motion")
        val keys = m.optJSONArray("keyframes")
        val raw = keys ?: m.optJSONArray("frames")
        if (motion.isNotEmpty()) {
            val duration = durations[motion] ?: return null
            return JSONArray().apply {
                for (ms in 0 until duration step 25) put(JSONObject()
                    .put("res", "$PREFIX${ms/25}/$name").put("delay", minOf(25, duration-ms))
                    .put("dx", m.optInt("dx", defaultStep(motion))).put("dy", m.optInt("dy")))
            }
        }
        raw ?: return null
        if (keys == null && (0 until raw.length()).none {
                raw.optJSONObject(it)?.optString("res")?.endsWith(".cp3d.json", true) == true
            }) return raw
        return JSONArray().apply {
            for (i in 0 until raw.length()) {
                val f = raw.optJSONObject(i) ?: return null
                if (keys != null || f.optString("res").endsWith(".cp3d.json", true)) {
                    val copy = JSONObject()
                    f.keys().forEach { copy.put(it, f.get(it)) }
                    put(copy.put("res", "$PREFIX$i/$name"))
                } else put(f)
            }
        }
    }
}
