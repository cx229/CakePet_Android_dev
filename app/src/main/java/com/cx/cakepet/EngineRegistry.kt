package com.cx.cakepet

import org.json.JSONObject
import org.json.JSONArray

/** The executable capability directory. IDs are registered here, not in a second manifest.
 * Bindings refer to existing engine operations; display metadata can be read by the editor later.
 */
internal class EngineRegistry {
    data class Event(val name: String, val fields: Set<String>)
    data class Variable(val name: String, val read: () -> Any?)
    data class Action(val name: String, val required: Set<String>,
                      val execute: (JSONObject, FunctionContext) -> Unit)
    val events = linkedMapOf<String, Event>()
    val variables = linkedMapOf<String, Variable>()
    val actions = linkedMapOf<String, Action>()
    data class QuerySource(val read: () -> List<Map<String, Any?>>, val selectors: Map<String, (List<Map<String, Any?>>) -> Map<String, Any?>?>)
    val queries = linkedMapOf<String, QuerySource>()
    fun query(id: String, read: () -> List<Map<String, Any?>>, selectors: Map<String, (List<Map<String, Any?>>) -> Map<String, Any?>?>) {
        check(queries.put(id, QuerySource(read, selectors)) == null)
    }
    fun event(id: String, name: String, vararg fields: String) {
        check(events.put(id, Event(name, fields.toSet())) == null) { "Duplicate event: $id" }
    }
    fun variable(id: String, name: String, read: () -> Any?) {
        check(variables.put(id, Variable(name, read)) == null) { "Duplicate variable: $id" }
    }
    fun action(id: String, name: String, vararg required: String,
               execute: (JSONObject, FunctionContext) -> Unit) {
        check(actions.put(id, Action(name, required.toSet(), execute)) == null) { "Duplicate action: $id" }
    }
    fun supportsAction(a: JSONObject): Boolean {
        val entry = actions[a.optString("type")] ?: return false
        return entry.required.all { a.has(it) && !a.isNull(it) }
    }
    fun bindAnimation(play: (List<String>, Boolean, Boolean) -> Unit) {
        action("animation.set", "更新动画", "modes") { a, _ ->
            play(strings(a.optJSONArray("modes")), a.optBoolean("interrupt", false), a.optBoolean("avoidCurrent", false))
        }
    }
    companion object {
        fun items(a: JSONArray?): List<Any?> =
            if (a == null) emptyList() else (0 until a.length()).map { a.opt(it) }
        fun objects(a: JSONArray?): List<JSONObject> = items(a).filterIsInstance<JSONObject>()
        fun strings(a: JSONArray?): List<String> = items(a).filterIsInstance<String>()
    }
}

internal class FunctionContext(
    val event: String?,
    val payload: Map<String, Any?>,
    private val values: Map<String, Any?>,
    private val queries: Map<String, EngineRegistry.QuerySource> = emptyMap(),
    private val bindings: MutableMap<String, Any?> = linkedMapOf()
) {
    var matchedEvent = false
    private val writes = linkedMapOf<String, Any?>()
    fun fork() = FunctionContext(event, payload, values, queries, LinkedHashMap(bindings)).also {
        it.matchedEvent = matchedEvent
        it.writes.putAll(writes)
    }
    fun commit(other: FunctionContext) {
        bindings.clear(); bindings.putAll(other.bindings)
        writes.clear(); writes.putAll(other.writes)
        matchedEvent = other.matchedEvent
    }
    fun stage(name: String, value: Any?) { writes[name] = value }
    fun applyWrites(save: (String, Any?) -> Unit) { writes.forEach(save) }
    fun bind(key: String, value: Any?) { bindings[key] = value }
    fun query(id: String) = queries[id]
    private fun bound(key: String): Pair<Boolean, Any?> {
        val parts = key.split('.')
        if (!bindings.containsKey(parts.first())) return false to null
        var result = bindings[parts.first()]
        for (part in parts.drop(1)) result = (result as? Map<*, *>)?.get(part)
        return true to result
    }
    private fun registered(key: String): Pair<Boolean, Any?> {
        if (values.containsKey(key)) return true to values[key]
        val prefix = values.keys.filter { key.startsWith("$it.") }.maxByOrNull { it.length } ?: return false to null
        var result = values[prefix]
        for (part in key.removePrefix("$prefix.").split('.')) result = (result as? Map<*, *>)?.get(part)
        return true to result
    }
    fun value(raw: Any?): Any? {
        if (raw == null || raw == JSONObject.NULL) return null
        if (raw is String && raw.startsWith("[") && raw.endsWith("]")) {
            val key = raw.substring(1, raw.length - 1)
            val local = bound(key)
            return if (local.first) local.second else if (key.startsWith("event.")) payload[key.removePrefix("event.")] else registered(key).second
        }
        // Only a bounded multiply of one existing numeric variable and a constant is
        // required by the current drag thresholds. Never evaluate arbitrary code.
        if (raw is JSONObject && raw.has("expression")) {
            val parts = raw.optString("expression").split("*")
            if (parts.size != 2) return null
            val left = value(parts[0].trim()) as? Number ?: return null
            val right = parts[1].trim().toDoubleOrNull() ?: return null
            return (left.toDouble() * right).takeIf { it.isFinite() }
        }
        return raw
    }
    fun number(raw: Any?): Double? = (value(raw) as? Number)?.toDouble()?.takeIf { it.isFinite() }
    fun hasReference(raw: String): Boolean {
        if (!raw.startsWith("[") || !raw.endsWith("]")) return true
        val key = raw.substring(1, raw.length - 1)
        return bound(key).first || (if (key.startsWith("event.")) payload.containsKey(key.removePrefix("event.")) else registered(key).first)
    }
}

internal object ConditionEvaluator {
    fun matches(node: JSONObject, ctx: FunctionContext): Boolean = when {
        node.has("event") -> (ctx.event == node.optString("event")).also { if (it) ctx.matchedEvent = true }
        node.has("all") -> node.optJSONArray("all")?.let { a ->
            val branch = ctx.fork()
            EngineRegistry.items(a).all { it is JSONObject && matches(it, branch) }.also { if (it) ctx.commit(branch) }
        } ?: false
        node.has("any") -> node.optJSONArray("any")?.let { a ->
            val successful = EngineRegistry.objects(a).mapNotNull {
                val branch = ctx.fork()
                if (matches(it, branch)) branch else null
            }
            val winner = successful.firstOrNull { it.matchedEvent } ?: successful.firstOrNull()
            if (winner != null) ctx.commit(winner)
            winner != null
        } ?: false
        node.has("not") -> node.optJSONObject("not")?.let { !matches(it, ctx.fork()) } ?: false
        node.has("query") -> {
            val q = node.optJSONObject("query")
            val source = q?.let { ctx.query(it.optString("source")) }
            val where = q?.optJSONObject("where")
            val selector = q?.let { source?.selectors?.get(it.optString("select")) }
            if (q == null || source == null || where == null || selector == null) false else {
                val candidates = source.read().filter { candidate ->
                    val local = ctx.fork()
                    local.bind(q.optString("as"), candidate)
                    matches(where, local)
                }
                val selected = selector(candidates)
                if (selected == null) false else {
                    ctx.bind(q.optString("output"), selected)
                    q.optString("saveAs").takeIf { it.isNotBlank() }?.let { ctx.stage(it, selected) }
                    true
                }
            }
        }
        node.has("compare") -> {
            val a = node.optJSONArray("compare")
            if (a == null || a.length() != 3) false else {
                val left = a.opt(0); val right = a.opt(2)
                if ((left is String && !ctx.hasReference(left)) ||
                    (right is String && !ctx.hasReference(right))) false
                else compare(ctx.value(left), a.optString(1), ctx.value(right))
            }
        }
        else -> false
    }
    private fun compare(a: Any?, op: String, b: Any?): Boolean {
        val x = (a as? Number)?.toDouble()
        val y = (b as? Number)?.toDouble()
        val equal = if (x != null && y != null) x == y else a == b
        return when (op) {
            "==" -> equal
            "!=" -> !equal
            "<" -> x != null && y != null && x < y
            "<=" -> x != null && y != null && x <= y
            ">" -> x != null && y != null && x > y
            ">=" -> x != null && y != null && x >= y
            else -> false
        }
    }
    fun valid(node: JSONObject, registry: EngineRegistry, locals: Set<String> = emptySet()): Boolean {
        if (node.length() != 1) return false
        fun operand(value: Any?): Boolean {
            if (value is String && value.startsWith("[") && value.endsWith("]")) {
                val key = value.substring(1, value.length - 1)
                return key.substringBefore('.') in locals || key in registry.variables || registry.variables.keys.any { key.startsWith("$it.") } || (key.startsWith("event.") &&
                    registry.events.values.any { key.removePrefix("event.") in it.fields })
            }
            if (value is JSONObject) {
                val parts = value.optString("expression").split("*")
                return parts.size == 2 && operand(parts[0].trim()) && parts[1].trim().toDoubleOrNull() != null
            }
            return true
        }
        return when {
            node.has("event") -> node.optString("event") in registry.events
            node.has("all") || node.has("any") -> {
                val arr = node.optJSONArray(if (node.has("all")) "all" else "any") ?: return false
                EngineRegistry.items(arr).all { it is JSONObject && valid(it, registry, locals) }
            }
            node.has("not") -> node.optJSONObject("not")?.let { valid(it, registry, locals) } ?: false
            node.has("query") -> {
                val q = node.optJSONObject("query") ?: return false
                val source = registry.queries[q.optString("source")] ?: return false
                val alias = q.optString("as")
                val output = q.optString("output")
                alias.isNotBlank() && output.isNotBlank() && q.optString("select") in source.selectors &&
                    (q.optJSONObject("where")?.let { valid(it, registry, locals + alias) } == true)
            }
            node.has("compare") -> {
                val a = node.optJSONArray("compare") ?: return false
                a.length() == 3 && a.optString(1) in setOf("==","!=","<","<=",">",">=") &&
                    operand(a.opt(0)) && operand(a.opt(2))
            }
            else -> false
        }
    }
}
