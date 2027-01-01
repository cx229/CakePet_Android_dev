package com.cx.cakepet

import org.json.JSONArray
import org.json.JSONObject

/** Food is a function with two event-bound action sections, not a second material catalog. */
internal object FoodLifecycle {
    const val CREATED = "object.created"
    const val EATEN = "food.eaten"
    fun event(id: String) = JSONObject().put("event", id)
    fun entries(root: JSONObject): List<Pair<String, JSONObject>> {
        val functions = root.optJSONObject("functions") ?: return emptyList()
        return functions.keys().asSequence().mapNotNull { id ->
            functions.optJSONObject(id)?.takeIf { it.optString("scope") == "food" }?.let { id to it }
        }.toList()
    }
    fun isLifecycle(fn: JSONObject) = fn.optString("scope") == "food" && fn.optBoolean("foodLifecycle")
    fun stageOrNull(fn: JSONObject, event: String): JSONObject? =
        EngineRegistry.objects(fn.optJSONArray("actions")).firstOrNull { it.optString("foodPhase") == event }
    fun stage(fn: JSONObject, event: String): JSONObject = stageOrNull(fn, event) ?: phase(event).also {
        val actions = fn.optJSONArray("actions") ?: JSONArray().also { array -> fn.put("actions", array) }
        actions.put(it)
    }
    fun stageLabel(event: String) = if (event == CREATED) "食物出现时" else "食物被吃时"
    fun eaterActions(root: JSONObject, fn: JSONObject): JSONArray? =
        stageOrNull(fn, EATEN)?.let { CompoundConditions.expandedEntry(root, it, "role").optJSONArray("actions") }
    private fun phase(id: String, actions: JSONArray = JSONArray()) = JSONObject()
        .put("type", ActionTree.SEQUENCE).put("foodPhase", id).put("conditions", event(id)).put("actions", actions)

    /** Convert only the editor's draft; do not overwrite installed player material automatically. */
    fun prepare(fn: JSONObject, preserveLegacyGrowth: Boolean = false): JSONObject {
        if (isLifecycle(fn)) {
            listOf(CREATED, EATEN).forEach { id ->
                val section = stage(fn, id)
                section.put("type", ActionTree.SEQUENCE).put("conditions", event(id))
                if (section.optJSONArray("actions") == null) section.put("actions", JSONArray())
            }
            return fn
        }
        val oldActions = fn.optJSONArray("actions") ?: JSONArray()
        val oldCondition = fn.optJSONObject("conditions")
        val simple = oldCondition == null || oldCondition.optString("event") == CREATED ||
            oldCondition.optJSONArray("all")?.length() == 0
        val created = if (simple || oldActions.length() == 0) oldActions else JSONArray()
            .put(JSONObject().put("type", ActionTree.SEQUENCE).put("conditions", oldCondition).put("actions", oldActions))
        val eaten = JSONArray()
        if (preserveLegacyGrowth) eaten.put(JSONObject().put("type", "size.add")
            .put("value", "[event.foodOwner.config.feedGrowFactor]")
            .put("conditions", RoleAutomation.compare("event.foodOwner.config.feedGrowEnabled", "==", true)))
        fn.put("foodLifecycle", true).put("scope", "food").put("probability", 1.0)
            .put("conditions", JSONObject().put("any", JSONArray().put(event(CREATED)).put(event(EATEN))))
            .put("actions", JSONArray().put(phase(CREATED, created)).put(phase(EATEN, eaten)))
        fn.remove("continuation")
        return fn
    }
    fun needsLegacyGrowth(root: JSONObject): Boolean = entries(root).any { (_, fn) ->
        !isLifecycle(fn) || fn.toString().contains("event.foodOwner.config.feedGrow")
    }
    fun weightKey(packId: String, functionId: String) = "$packId/$functionId"
    fun weight(config: PetConfigData, packId: String, functionId: String): Int =
        (config.feedingFoodWeights[weightKey(packId, functionId)]
            ?: config.feedingFoodWeights[weightKey(packId,FoodArt.definition(functionId))]
            ?: 1).coerceIn(0, 100)
    fun choose(candidates: List<Pair<String, JSONObject>>, config: PetConfigData, packId: String): Pair<String, JSONObject>? {
        val eligible = candidates.filter { weight(config, packId, it.first) > 0 }
        val total = eligible.sumOf { weight(config, packId, it.first).toLong() }
        if (total <= 0) return null
        var draw = kotlin.random.Random.nextLong(total)
        for (candidate in eligible) {
            draw -= weight(config, packId, candidate.first).toLong()
            if (draw < 0) return candidate
        }
        return null
    }
    /** An authored food with no display animation cannot produce a visible food instance. */
    fun spawnCandidates(root: JSONObject): List<Pair<String, JSONObject>> = entries(root).filter { (_, fn) ->
        FunctionSwitches.effective(root, fn) &&
            ActionTree.leaves(if (isLifecycle(fn)) stageOrNull(fn, CREATED)?.optJSONArray("actions") else fn.optJSONArray("actions"))
                .any { it.optString("type") == "animation.set" }
    }
}
