package com.cx.cakepet

import org.json.JSONObject

/** Read-only projection for existing material/settings screens, never a runtime chooser. */
internal object FunctionAvailability {
    fun isConfigured(root: JSONObject): Boolean = root.optJSONObject("functions")?.let { fs ->
        fs.keys().asSequence().any { fs.optJSONObject(it)?.optJSONArray("actions") != null }
    } == true || root.optString("version").substringBefore('.') == "2"
    private val paths = mapOf(
        "f001" to listOf("standby","pool"), "f002" to listOf("standby","static_pool"),
        "f003" to listOf("touch","lift_up","slow"), "f004" to listOf("touch","lift_up","left_medium"),
        "f005" to listOf("touch","lift_up","left_fast"), "f006" to listOf("touch","lift_up","right_medium"),
        "f007" to listOf("touch","lift_up","right_fast"), "f008" to listOf("touch","roll"),
        "f009" to listOf("touch","jump_down"), "f010" to listOf("snap","snap_head"),
        "f011" to listOf("snap","pool"), "f012" to listOf("snap","pat_head","pat_head"),
        "f013" to listOf("snap","feed","lure"), "f014" to listOf("snap","feed","lure_fail"),
        "f015" to listOf("snap","feed","eat"), "f016" to listOf("climb","leap","leap"),
        "f017" to listOf("climb","leap","landing"), "f018" to listOf("climb","forage","move"),
        "f019" to listOf("pat_head","pat_head"), "f020" to listOf("feed","lure"),
        "f021" to listOf("feed","lure_fail"), "f022" to listOf("feed","food"),
        "f023" to listOf("feed","eat"), "f024" to listOf("menu","preview"),
        "f025" to listOf("menu","summoned")
    )
    fun project(root: JSONObject): Map<List<String>, List<String>> {
        val functions = root.optJSONObject("functions") ?: return emptyMap()
        val out = linkedMapOf<List<String>, List<String>>()
        for ((id, path) in paths) {
            val actions = EngineRegistry.objects(functions.optJSONObject(id)?.optJSONArray("actions"))
            val modes = actions.filter { it.optString("type") == "animation.set" }
                .flatMap { EngineRegistry.strings(it.optJSONArray("modes")) }.distinct()
            if (modes.isNotEmpty()) out[path] = modes
        }
        return out
    }
    fun initialModes(root: JSONObject): List<String> {
        val functions = root.optJSONObject("functions") ?: return emptyList()
        fun containsStart(node: JSONObject): Boolean =
            node.optString("event") == "role.initialized" ||
                listOf("all", "any").any { key -> EngineRegistry.objects(node.optJSONArray(key)).any(::containsStart) }
        return functions.keys().asSequence().mapNotNull { functions.optJSONObject(it) }
            .filter { it.optString("scope","role") == "role" && it.optJSONObject("conditions")?.let(::containsStart) == true }
            .flatMap { EngineRegistry.objects(it.optJSONArray("actions")).asSequence() }
            .filter { it.optString("type") == "animation.set" }
            .flatMap { EngineRegistry.strings(it.optJSONArray("modes")).asSequence() }.distinct().toList()
    }
}
