package com.cx.cakepet

import org.json.JSONObject
import kotlin.random.Random

/** Independent selection: receives eligible function IDs, never physical or animation state. */
internal object RuleEngine {
    private fun canonical(value: Any?): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") { k ->
            JSONObject.quote(k) + ":" + canonical(value.opt(k))
        }
        is org.json.JSONArray -> EngineRegistry.items(value).joinToString(",", "[", "]") { canonical(it) }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }
    private fun fact(node: JSONObject): String {
        val negated = node.optJSONObject("not")
        val compare = (negated ?: node).optJSONArray("compare")
        if (compare != null && compare.length() == 3 && compare.opt(2) is Boolean && compare.optString(1) in setOf("==", "!=")) {
            val value = (compare.optBoolean(2) == (compare.optString(1) == "==")) != (negated != null)
            return canonical(JSONObject().put("compare", org.json.JSONArray().put(compare.opt(0)).put("==").put(value)))
        }
        if (negated != null) return "{\"not\":" + fact(negated) + "}"
        for (kind in listOf("all", "any")) node.optJSONArray(kind)?.let { children ->
            return "{\"" + kind + "\":[" + EngineRegistry.objects(children).map(::fact).distinct().sorted().joinToString(",") + "]}"
        }
        return canonical(node)
    }
    private fun atoms(node: JSONObject): Set<String> =
        if (node.has("all")) EngineRegistry.objects(node.optJSONArray("all")).flatMap { atoms(it) }.toSet()
        else setOf(fact(node))
    /** A configured scene is a set of asserted facts, not a running pet.
     * Unknown facts remain unknown; no probabilities or object queries are executed.
     */
    fun sceneMatches(condition: JSONObject, scene: JSONObject): Boolean {
        val facts = atoms(scene)
        fun match(node: JSONObject): Boolean = when {
            fact(node) in facts -> true
            node.has("all") -> EngineRegistry.objects(node.optJSONArray("all")).all(::match)
            node.has("any") -> EngineRegistry.objects(node.optJSONArray("any")).any(::match)
            else -> false
        }
        return match(condition)
    }
    fun sameScene(a: JSONObject, b: JSONObject): Boolean = atoms(a) == atoms(b)
    fun effective(matched: List<JSONObject>): List<JSONObject> {
        return matched.filterIndexed { i, _ ->
            matched.indices.none { j -> j != i &&
                sceneMatches(matched[i].getJSONObject("conditions"), matched[j].getJSONObject("conditions")) &&
                !sceneMatches(matched[j].getJSONObject("conditions"), matched[i].getJSONObject("conditions")) }
        }
    }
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
