package com.cx.cakepet

import org.json.JSONObject
import kotlin.random.Random

/** Independent selection: receives eligible function IDs, never physical or animation state. */
internal object RuleEngine {
    fun select(eligible: List<String>, rules: List<JSONObject>, random: Random): List<String> {
        val selected = eligible.toMutableList()
        for (rule in rules) {
            selected.removeAll(EngineRegistry.strings(rule.optJSONArray("exclude")).toSet())
            for (group in EngineRegistry.objects(rule.optJSONArray("selection"))) {
                val entries = EngineRegistry.items(group.optJSONArray("functions"))
                val ids = entries.mapNotNull { when (it) {
                    is String -> it
                    is JSONObject -> it.optString("id").takeIf(String::isNotBlank)
                    else -> null
                } }
                val candidates = ids.filter { it in selected }
                if (candidates.isEmpty()) continue
                val winner = when (group.optString("type")) {
                    "priority" -> candidates.first()
                    "random" -> {
                        val weights = candidates.map { id ->
                            entries.filterIsInstance<JSONObject>().firstOrNull { it.optString("id") == id }
                                ?.optDouble("weight", 1.0)?.takeIf { it.isFinite() && it > 0 } ?: 1.0
                        }
                        var draw = random.nextDouble() * weights.sum()
                        candidates[weights.indexOfFirst { w -> draw -= w; draw < 0 }.let { if (it < 0) weights.lastIndex else it }]
                    }
                    else -> continue
                }
                selected.removeAll { it in candidates && it != winner }
            }
            val order = EngineRegistry.strings(rule.optJSONArray("order")).filter { it in selected }.distinct()
            val positions = selected.indices.filter { selected[it] in order }
            positions.forEachIndexed { i, pos -> selected[pos] = order[i] }
        }
        return selected
    }
}
