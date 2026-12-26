package com.cx.cakepet

import org.json.JSONArray
import org.json.JSONObject

/** Pack-local named predicates. Runtime compiles references to the existing condition tree. */
internal object CompoundConditions {
    const val FIELD = "compoundConditions"
    fun reference(id: String) = JSONObject().put("compound", id)
    fun definition(root: JSONObject, id: String): JSONObject? = root.optJSONObject(FIELD)?.optJSONObject(id)

    fun expand(root: JSONObject, node: JSONObject, scope: String = "all"): JSONObject {
        var budget = 16384
        val active = mutableSetOf<String>()
        fun visit(value: Any?, depth: Int): Any? {
            require(depth <= 64 && --budget >= 0) { "复合条件层级或规模过大" }
            return when (value) {
                is JSONObject -> {
                    if (value.has("compound")) {
                        val id = value.optString("compound")
                        require(value.length()==1 && id.isNotBlank() && active.add(id)) { "复合条件循环引用：$id" }
                        val def = definition(root,id) ?: error("复合条件不存在：$id")
                        require(scope=="all" || def.optString("scope","role")==scope) { "复合条件不适用于当前对象：$id" }
                        val body = def.optJSONObject("conditions") ?: error("复合条件缺少内部条件：$id")
                        require(body.length()==1 && !(body.optJSONArray("all")?.length()==0 || body.optJSONArray("any")?.length()==0)) { "复合条件为空：$id" }
                        val resolved = visit(body,depth+1)
                        active.remove(id)
                        resolved
                    } else JSONObject().apply { value.keys().forEach { k -> put(k,visit(value.opt(k),depth+1)) } }
                }
                is JSONArray -> JSONArray().apply { for(i in 0 until value.length()) put(visit(value.opt(i),depth+1)) }
                else -> value
            }
        }
        return visit(node,0) as JSONObject
    }
    fun expandedCondition(root: JSONObject, node: JSONObject, scope: String = "all"): JSONObject =
        runCatching { expand(root,node,scope) }.getOrElse { JSONObject().put("invalidCompound",it.message ?: "复合条件无效") }

    // Only compile authored functions/rules; do not clone frames, resources or text pools at load time.
    fun expandedEntry(root: JSONObject, entry: JSONObject, scope: String = entry.optString("scope","all")): JSONObject {
        val result = JSONObject()
        entry.keys().forEach { k ->
            val v=entry.opt(k)
            when {
                k in setOf("conditions","continuation") && v is JSONObject -> result.put(k,expandedCondition(root,v,scope))
                k=="actions" && v is JSONArray -> result.put(k,JSONArray().apply {
                    for(i in 0 until v.length()) {
                        val action=v.optJSONObject(i)
                        if(action==null) put(v.opt(i))
                        else {
                            val copy=JSONObject()
                            action.keys().forEach { field ->
                                val raw=action.opt(field)
                                copy.put(field,if(field=="conditions" && raw is JSONObject) expandedCondition(root,raw,scope) else raw)
                            }
                            put(copy)
                        }
                    }
                })
                else -> result.put(k,v)
            }
        }
        return result
    }
    fun expandedRoot(root: JSONObject): JSONObject {
        val result=JSONObject()
        root.keys().forEach { k ->
            val v=root.opt(k)
            if(k in setOf("functions","rules") && v is JSONObject) {
                val entries=JSONObject()
                v.keys().forEach { id ->
                    val item=v.optJSONObject(id)
                    entries.put(id,if(item==null) v.opt(id) else expandedEntry(root,item,item.optString("scope",if(k=="functions") "role" else "all")))
                }
                result.put(k,entries)
            } else result.put(k,v)
        }
        return result
    }
    fun containsReference(value:Any?):Boolean = when(value) {
        is JSONObject -> value.has("compound") || value.keys().asSequence().any { containsReference(value.opt(it)) }
        is JSONArray -> (0 until value.length()).any { containsReference(value.opt(it)) }
        else -> false
    }
    fun dependentIds(root:JSONObject,id:String):Set<String> {
        val result=linkedSetOf(id)
        val defs=root.optJSONObject(FIELD) ?: return result
        do {
            val before=result.size
            defs.keys().forEach { key ->
                if(key !in result && result.any { references(defs.opt(key),it)>0 }) result.add(key)
            }
        } while(result.size!=before)
        return result
    }
    fun references(value: Any?, id: String): Int = when(value) {
        is JSONObject -> if(value.optString("compound")==id) 1 else value.keys().asSequence().sumOf { references(value.opt(it),id) }
        is JSONArray -> (0 until value.length()).sumOf { references(value.opt(it),id) }
        else -> 0
    }

    // Legacy engine facts remain readable. Their expanded predicates let the settings
    // projection recognize the same authored intent without depending on template IDs.
    fun legacyPredicate(key: String): JSONObject? {
        val ready=listOf("dragging","throwing","flying").map { RoleAutomation.compare("self.$it","==",false) }
        val facts=when(key) {
            "self.interactionReady" -> ready
            "self.idle" -> ready+listOf(RoleAutomation.compare("self.snapped","==",false),RoleAutomation.compare("self.foodLureActive","==",false),RoleAutomation.compare("self.forageTravelActive","==",false))
            "self.snapIdle" -> ready+listOf(RoleAutomation.compare("self.snapped","==",true),RoleAutomation.compare("self.foodLureActive","==",false))
            else -> return null
        }
        return JSONObject().put("all",JSONArray().apply { facts.forEach { put(it) } })
    }
}
