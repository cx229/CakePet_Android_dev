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
        // A capture is an output, not an additional predicate.
        val comparable = JSONObject(node.toString())
        comparable.optJSONObject("proximity")?.remove("saveAs")
        comparable.optJSONObject("query")?.remove("saveAs")
        comparable.optJSONObject("signal")?.remove("capture")
        return canonical(comparable)
    }
    private fun atoms(node: JSONObject): Set<String> =
        if (node.has("all")) EngineRegistry.objects(node.optJSONArray("all")).flatMap { atoms(it) }.toSet()
        else setOf(fact(node))
    // Bounded authoring analysis. Unknown expressions are never treated as false.
    fun branches(node: JSONObject, limit: Int = 64): List<List<JSONObject>>? {
        if (node.has("timeRange") || node.has("timerState")) return RoleAutomation.expand(node)?.let { branches(it,limit) }
        if (node.optString("event") == "input.doubleTap") return listOf(listOf(JSONObject().put("event","input.clicks"),RoleAutomation.compare("event.count","==",2)))
        node.optJSONObject("signal")?.let { signal ->
            val event=signal.optString("event")
            val unit=if(event in setOf("physics.edgeEntered","physics.edgeLeft")) listOf(RoleAutomation.compare("event.unit","==",signal.optString("unit","rw"))) else emptyList()
            return listOf(listOf(JSONObject().put("event", event)) + unit + EngineRegistry.objects(signal.optJSONArray("filters")))
        }
        node.optJSONArray("any")?.let { array ->
            val result = mutableListOf<List<JSONObject>>()
            for (child in EngineRegistry.objects(array)) {
                result.addAll(branches(child, limit) ?: return null)
                if (result.size > limit) return null
            }
            return result
        }
        node.optJSONArray("all")?.let { array ->
            var result = listOf(emptyList<JSONObject>())
            for (child in EngineRegistry.objects(array)) {
                val next = branches(child, limit) ?: return null
                if (result.size.toLong() * next.size > limit) return null
                result = result.flatMap { a -> next.map { b -> a + b } }
            }
            return result
        }
        return listOf(listOf(node))
    }

    private data class Comparison(val key: String, val op: String, val value: Any)
    private fun comparison(node: JSONObject): Comparison? {
        val negated = node.optJSONObject("not")
        val arr = (negated ?: node).optJSONArray("compare") ?: return null
        val lhs = arr.opt(0) as? String ?: return null
        if (!lhs.startsWith("[") || !lhs.endsWith("]")) return null
        val rhs = arr.opt(2) ?: return null
        if (rhs !is Number && rhs !is Boolean && rhs !is String) return null
        if (rhs is String && rhs.startsWith("[") && rhs.endsWith("]")) return null
        if (negated != null && rhs !is Boolean) return null
        val raw = arr.optString(1)
        val op = if (negated == null) raw else when (raw) {
            "==" -> "!="; "!=" -> "=="; ">" -> "<="; ">=" -> "<"; "<" -> ">="; "<=" -> ">"; else -> return null
        }
        if (op !in setOf("==", "!=", ">", ">=", "<", "<=")) return null
        return if (rhs is Boolean && op == "!=") Comparison(lhs, "==", !rhs) else Comparison(lhs, op, rhs)
    }
    private fun opposite(a: JSONObject, b: JSONObject): Boolean =
        a.optJSONObject("not")?.let { fact(it) == fact(b) } == true ||
            b.optJSONObject("not")?.let { fact(it) == fact(a) } == true

    private fun accepts(op: String, x: Double, y: Double): Boolean = when (op) {
        "==" -> x == y; "!=" -> x != y; ">" -> x > y; ">=" -> x >= y; "<" -> x < y; "<=" -> x <= y; else -> false
    }
    // Checking representatives of intervals separated by the numeric boundaries is exact for simple comparisons.
    private fun numericPossible(a: Comparison, b: Comparison, invertB: Boolean): Boolean? {
        val x = (a.value as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val y = (b.value as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val lo = minOf(x,y); val hi = maxOf(x,y)
        val values = listOf(Math.nextDown(lo), lo, lo / 2.0 + hi / 2.0, hi, Math.nextUp(hi)).filter { it.isFinite() }
        return values.any { v -> accepts(a.op,v,x) && (accepts(b.op,v,y) != invertB) }
    }
    private fun implies(a: JSONObject, b: JSONObject): Boolean {
        if (fact(a) == fact(b)) return true
        if (a.has("proximity") && b.has("event") && eventId(a) == eventId(b)) return true
        val x = comparison(a) ?: return false
        val y = comparison(b) ?: return false
        if (x.key != y.key) return false
        if (x.op == "!=" && x.value is Number) return false
        numericPossible(x,y,true)?.let { return !it }
        if (x.value is Number || y.value is Number || x.value::class != y.value::class) return false
        if (x.op == "==" && y.op == "!=") return x.value != y.value
        return x.op == y.op && x.value == y.value
    }
    private fun eventId(node: JSONObject): String = node.optJSONObject("proximity")?.let {
        when (it.optString("mode")) { "leave" -> "role.nearLeft"; "enter" -> "role.nearEntered"; else -> "" }
    } ?: node.optJSONObject("signal")?.optString("event") ?: node.optString("event")
    private fun conflicts(a: JSONObject, b: JSONObject): Boolean {
        if (opposite(a,b)) return true
        val ae = eventId(a); val be = eventId(b)
        val ap = a.optJSONObject("proximity"); val bp = b.optJSONObject("proximity")
        if (ap != null && bp != null && ae.isNotBlank() && be.isNotBlank() &&
            (ap.optDouble("distance") != bp.optDouble("distance") || ap.optString("unit","rw") != bp.optString("unit","rw"))) return true
        if (ae.isNotBlank() && be.isNotBlank()) return ae != be
        val x = comparison(a) ?: return false
        val y = comparison(b) ?: return false
        if (x.key != y.key) return false
        numericPossible(x,y,false)?.let { return !it }
        if (x.value is Number || y.value is Number || x.value::class != y.value::class) return false
        return when {
            x.op == "==" && y.op == "==" -> x.value != y.value
            x.op == "==" && y.op == "!=" -> x.value == y.value
            x.op == "!=" && y.op == "==" -> x.value == y.value
            else -> false
        }
    }
    fun consistent(facts: List<JSONObject>): Boolean = facts.indices.none { i ->
        (i+1 until facts.size).any { j -> conflicts(facts[i],facts[j]) }
    }
    /** Empty outer list = known incompatible; empty inner list = already satisfied; otherwise alternative additions.
     * Unsupported logical expansions are retained as an unknown whole condition, not guessed.
     */
    fun additions(condition: JSONObject, scene: JSONObject, forDispatch: Boolean = false): List<List<JSONObject>> {
        val scenarios = branches(scene) ?: return listOf(listOf(condition))
        val alternatives = branches(condition) ?: return listOf(listOf(condition))
        val results = mutableListOf<List<JSONObject>>()
        for (facts in scenarios.filter(::consistent)) {
            val events = facts.map(::eventId).filter { it.isNotBlank() }
            val instant = events.any { (EngineRegistry.Catalog.eventDefinitions[it]?.dispatchPolicy ?: "event") == "event" }
            for (candidate in alternatives) {
                // State-only functions do not participate in ordinary instantaneous event dispatch.
                if (forDispatch && instant && candidate.none { eventId(it).isNotBlank() }) continue
                if (!consistent(facts + candidate)) continue
                val missing = candidate.filterNot { target -> facts.any { implies(it,target) } }
                if (missing.isEmpty()) return listOf(emptyList())
                if (results.none { old -> old.map(::fact).toSet() == missing.map(::fact).toSet() }) results.add(missing)
                if (results.size >= 64) return results
            }
        }
        return results
    }
    fun sceneMatches(condition: JSONObject, scene: JSONObject): Boolean {
        val scenarios = branches(scene)
        val alternatives = branches(condition)
        if (scenarios != null && alternatives != null) {
            val valid = scenarios.filter(::consistent)
            return valid.isNotEmpty() && valid.all { facts ->
                alternatives.any { needed -> needed.all { target -> facts.any { implies(it,target) } } }
            }
        }
        val facts = atoms(scene)
        fun match(node: JSONObject): Boolean = when {
            fact(node) in facts -> true
            node.has("all") -> EngineRegistry.objects(node.optJSONArray("all")).all(::match)
            node.has("any") -> EngineRegistry.objects(node.optJSONArray("any")).any(::match)
            else -> false
        }
        return match(condition)
    }
    fun sameScene(a: JSONObject, b: JSONObject): Boolean =
        atoms(a) == atoms(b) || (sceneMatches(a,b) && sceneMatches(b,a))
    fun effective(matched: List<JSONObject>): List<JSONObject> {
        return matched.filterIndexed { i, _ ->
            matched.indices.none { j -> j != i &&
                sceneMatches(matched[i].getJSONObject("conditions"), matched[j].getJSONObject("conditions")) &&
                (!sceneMatches(matched[j].getJSONObject("conditions"), matched[i].getJSONObject("conditions")) ||
                    (matched[i].optString("scope").isBlank() && matched[j].optString("scope").isNotBlank())) }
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
                val candidates = ids.filter { it in selected }.distinct()
                if (candidates.isEmpty()) continue
                val winner = when (group.optString("type")) {
                    "priority" -> candidates.first()
                    "random", "ranked" -> {
                        fun entry(id: String) = entries.filterIsInstance<JSONObject>().firstOrNull { it.optString("id") == id }
                        fun rank(id: String) = entry(id)?.optInt("priority", 1)?.coerceAtLeast(1) ?: 1
                        val pool = if (group.optString("type") == "ranked") {
                            val best = candidates.minOf(::rank)
                            candidates.filter { rank(it) == best }
                        } else candidates
                        val weights = pool.map { id -> entry(id)?.optDouble("weight", 1.0)?.takeIf { it.isFinite() && it > 0 } ?: 1.0 }
                        val max = weights.maxOrNull() ?: 1.0
                        val normalized = weights.map { it / max }
                        var draw = random.nextDouble() * normalized.sum()
                        pool[normalized.indexOfFirst { w -> draw -= w; draw < 0 }.let { if (it < 0) normalized.lastIndex else it }]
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
