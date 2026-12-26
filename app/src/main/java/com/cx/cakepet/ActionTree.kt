package com.cx.cakepet

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/** Actions are ordered nodes. Group nodes have the same optional guard as leaves. */
internal object ActionTree {
    const val SEQUENCE = "actions.sequence"
    const val PRIORITY = "actions.priority"
    const val RANDOM = "actions.random"
    val kinds = listOf(SEQUENCE, PRIORITY, RANDOM)
    fun isGroup(node: JSONObject) = node.optString("type") in kinds
    fun label(type: String) = when(type) {
        SEQUENCE -> "顺序执行"
        PRIORITY -> "按优先顺序选择"
        RANDOM -> "随机选择"
        else -> "行为组合"
    }
    fun help(type: String) = when(type) {
        SEQUENCE -> "依次判断并执行内部行为。前面的变量修改会影响后面的条件。"
        PRIORITY -> "从上到下选择第一个满足自身执行条件的行为。"
        RANDOM -> "从满足自身执行条件的行为中按权重选择一个。"
        else -> ""
    }
    fun children(node: JSONObject): List<JSONObject> = EngineRegistry.objects(node.optJSONArray("actions"))
    fun nodes(array: JSONArray?): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        fun visit(items: JSONArray?, depth: Int) {
            if (depth > 48) return
            EngineRegistry.objects(items).forEach { node ->
                out.add(node)
                if(isGroup(node)) visit(node.optJSONArray("actions"), depth + 1)
            }
        }
        visit(array,0)
        return out
    }
    fun leaves(array: JSONArray?) = nodes(array).filterNot(::isGroup)
    fun valid(array: JSONArray?, leaf: (JSONObject, Set<String>) -> Boolean,
              guard: (JSONObject, Set<String>) -> Boolean, locals: Set<String> = emptySet()): Boolean {
        var budget=8192
        fun visit(items: JSONArray?, available: Set<String>, depth: Int): Boolean {
            if(items==null || depth>48) return false
            return EngineRegistry.items(items).all { raw ->
                if(raw !is JSONObject || --budget<0) false else {
                    val condition=raw.optJSONObject("conditions")
                    val conditionValid=!raw.has("conditions") || (condition!=null && guard(condition,available))
                    val local=available + (condition?.let(ConditionEvaluator::queryOutputs).orEmpty())
                    conditionValid && if(isGroup(raw)) visit(raw.optJSONArray("actions"),local,depth+1) else leaf(raw,local)
                }
            }
        }
        return visit(array,locals,0)
    }
    /** Compile only supported branches. Never modify the authored manifest.
     * An invalid guard discards its own subtree, not its siblings. */
    fun runtimeActions(array: JSONArray?, leaf: (JSONObject, Set<String>) -> Boolean,
                       guard: (JSONObject, Set<String>) -> Boolean,
                       locals: Set<String> = emptySet()): List<JSONObject> {
        var budget=8192
        fun visit(items: JSONArray?, available: Set<String>, depth: Int): List<JSONObject> {
            if(items==null || depth>48) return emptyList()
            return EngineRegistry.items(items).mapNotNull { raw ->
                if(raw !is JSONObject || --budget<0) return@mapNotNull null
                val condition=raw.optJSONObject("conditions")
                if(raw.has("conditions") && (condition==null || !guard(condition,available))) return@mapNotNull null
                val local=available+condition?.let(ConditionEvaluator::queryOutputs).orEmpty()
                if(isGroup(raw)) {
                    val children=visit(raw.optJSONArray("actions"),local,depth+1)
                    if(children.isEmpty()) null else JSONObject().apply {
                        raw.keys().forEach { key -> if(key!="actions") put(key,raw.opt(key)) }
                        put("actions",JSONArray().apply { children.forEach { put(it) } })
                    }
                } else raw.takeIf { leaf(it,local) }
            }
        }
        return visit(array,locals,0)
    }
    fun weight(node: JSONObject): Double =
        node.optDouble("weight",1.0).takeIf { it.isFinite() && it>0.0 } ?: 1.0
    fun <T> choose(items: List<T>, random: Random, weight: (T)->Double): T? {
        if(items.isEmpty()) return null
        val max=items.maxOf(weight)
        val weights=items.map { weight(it)/max }
        var draw=random.nextDouble()*weights.sum()
        val index=weights.indexOfFirst { draw-=it; draw<0 }
        return items[if(index<0) items.lastIndex else index]
    }
    fun remove(array: JSONArray, target: JSONObject): Boolean {
        for (i in 0 until array.length()) {
            val node=array.optJSONObject(i) ?: continue
            if(node===target) { array.remove(i); return true }
            if(isGroup(node) && node.optJSONArray("actions")?.let { remove(it,target) }==true) return true
        }
        return false
    }
    fun removeAnimation(array: JSONArray?, mode: String) {
        if(array==null) return
        leaves(array).filter { it.optString("type")=="animation.set" }.forEach { node ->
            val old=EngineRegistry.strings(node.optJSONArray("modes"))
            if(mode in old) {
                val remaining=old.filter { it!=mode }
                if(remaining.isEmpty()) remove(array,node)
                else node.put("modes",JSONArray().apply { remaining.forEach { put(it) } })
            }
        }
    }
}
