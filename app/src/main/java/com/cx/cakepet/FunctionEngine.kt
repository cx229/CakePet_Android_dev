package com.cx.cakepet

import org.json.JSONObject
import kotlin.random.Random

/** One dispatcher per runtime object. No function ID is used as a persistent state. */
internal class FunctionEngine(
    root: JSONObject,
    private val registry: EngineRegistry,
    private val scope: String = "role",
    private val random: Random = Random.Default
) {
    private data class Definition(val id: String, val conditions: JSONObject,
                                  val actions: List<JSONObject>, val probability: Any?, val trigger: String)
    private val definitions = linkedMapOf<String, Definition>()
    private val rules = mutableListOf<JSONObject>()
    private val activeConditions = mutableMapOf<String, Boolean>()
    private val pending = java.util.ArrayDeque<Pair<String, Map<String, Any?>>>()
    private var dispatching = false

    init {
        root.optJSONObject("functions")?.let { fs ->
            for (id in fs.keys().asSequence().sorted()) {
                val f = fs.optJSONObject(id) ?: continue
                if (f.optString("scope", "role") != scope) continue
                val condition = f.optJSONObject("conditions") ?: continue
                val arr = f.optJSONArray("actions") ?: continue
                val actions = EngineRegistry.objects(arr)
                if (!ConditionEvaluator.valid(condition, registry) ||
                    actions.size != arr.length() || actions.isEmpty() ||
                    !actions.all(registry::supportsAction)) continue
                definitions[id] = Definition(id, condition, actions, f.opt("probability") ?: 1.0, f.optJSONObject("trigger")?.optString("mode").orEmpty())
            }
        }
        root.optJSONObject("rules")?.let { rs ->
            for (id in rs.keys().asSequence().sorted()) {
                val rule = rs.optJSONObject(id) ?: continue
                val condition = rule.optJSONObject("conditions") ?: continue
                if (ConditionEvaluator.valid(condition, registry)) rules += rule
            }
        }
    }

    fun dispatch(event: String, payload: Map<String, Any?> = emptyMap()) {
        require(event in registry.events) { "Unregistered event: $event" }
        pending.addLast(event to payload.toMap())
        if (dispatching) return
        dispatching = true
        try {
            var budget = 128
            while (pending.isNotEmpty() && budget-- > 0) {
                val (id, data) = pending.removeFirst()
                val ctx = FunctionContext(id, data, registry.variables.mapValues { it.value.read() })
                // Every candidate sees the same pre-action snapshot. OR branches
                // produce at most one execution of a function per dispatch.
                val stateScan = id == "state.scan"
                val stateContext = FunctionContext(null, emptyMap(), registry.variables.mapValues { it.value.read() })
                fun containsEvent(node: JSONObject): Boolean =
                    node.has("event") || listOf("all", "any").any { key ->
                        EngineRegistry.objects(node.optJSONArray(key)).any(::containsEvent)
                    } || (node.optJSONObject("not")?.let(::containsEvent) == true)
                val eligible = definitions.values.filter {
                    val condition = ConditionEvaluator.matches(it.conditions, ctx)
                    val state = ConditionEvaluator.matches(it.conditions, stateContext)
                    val prior = activeConditions[it.id] == true
                    if (stateScan) activeConditions[it.id] = state
                    val trigger = if (stateScan) state && !prior
                        else condition && (containsEvent(it.conditions) || !prior)
                    trigger && random.nextDouble() < (ctx.number(it.probability) ?: 0.0).coerceIn(0.0, 1.0)
                }.map { it.id }
                val matched = rules.filter { ConditionEvaluator.matches(it.getJSONObject("conditions"), ctx) }
                for (function in RuleEngine.select(eligible, matched, random)) {
                    for (action in definitions.getValue(function).actions) {
                        registry.actions.getValue(action.getString("type")).execute(action, ctx)
                    }
                }
            }
        } finally {
            pending.clear()
            dispatching = false
        }
    }
}
