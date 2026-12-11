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
    private val values: Map<String, Any?>
) {
    fun value(raw: Any?): Any? {
        if (raw == null || raw == JSONObject.NULL) return null
        if (raw is String && raw.startsWith("[") && raw.endsWith("]")) {
            val key = raw.substring(1, raw.length - 1)
            return if (key.startsWith("event.")) payload[key.removePrefix("event.")] else values[key]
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
        return if (key.startsWith("event.")) payload.containsKey(key.removePrefix("event.")) else values.containsKey(key)
    }
}

internal object ConditionEvaluator {
    fun matches(node: JSONObject, ctx: FunctionContext): Boolean = when {
        node.has("event") -> ctx.event == node.optString("event")
        node.has("all") -> node.optJSONArray("all")?.let { a ->
            EngineRegistry.items(a).all { it is JSONObject && matches(it, ctx) }
        } ?: false
        node.has("any") -> node.optJSONArray("any")?.let { a ->
            EngineRegistry.items(a).any { it is JSONObject && matches(it, ctx) }
        } ?: false
        node.has("not") -> node.optJSONObject("not")?.let { !matches(it, ctx) } ?: false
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
    fun valid(node: JSONObject, registry: EngineRegistry): Boolean {
        if (node.length() != 1) return false
        fun operand(value: Any?): Boolean {
            if (value is String && value.startsWith("[") && value.endsWith("]")) {
                val key = value.substring(1, value.length - 1)
                return key in registry.variables || (key.startsWith("event.") &&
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
                EngineRegistry.items(arr).all { it is JSONObject && valid(it, registry) }
            }
            node.has("not") -> node.optJSONObject("not")?.let { valid(it, registry) } ?: false
            node.has("compare") -> {
                val a = node.optJSONArray("compare") ?: return false
                a.length() == 3 && a.optString(1) in setOf("==","!=","<","<=",">",">=") &&
                    operand(a.opt(0)) && operand(a.opt(2))
            }
            else -> false
        }
    }
}
