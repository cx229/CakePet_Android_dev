package com.cx.cakepet

import org.json.JSONObject

/** Authored switches are independent of rule and resource references. */
internal object FunctionSwitches {
    val platforms = linkedMapOf("all" to "通用", "windows" to "仅 Windows", "android" to "仅 Android")
    fun target(fn: JSONObject) = fn.optString("platform").ifEmpty { "all" }
    fun local(fn: JSONObject) = when(target(fn)) { "all","android" -> true; else -> false }

    // Runtime projection only. Keep the original entries and order for export.
    fun runtime(root: JSONObject): JSONObject {
        val functions=root.optJSONObject("functions") ?: return root
        val excluded=functions.keys().asSequence().filter { functions.optJSONObject(it)?.let(::local)==false }.toSet()
        if(excluded.isEmpty())return root
        val copy=JSONObject()
        root.keys().forEach { key -> copy.put(key,root.opt(key)) }
        val active=JSONObject()
        functions.keys().forEach { id -> if(id !in excluded)active.put(id,functions.opt(id)) }
        copy.put("functions",active)
        root.optJSONObject("rules")?.let { rules ->
            val filtered=JSONObject()
            rules.keys().forEach { id ->
                val rule=rules.optJSONObject(id) ?: return@forEach
                val refs=EngineRegistry.strings(rule.optJSONArray("order")) + EngineRegistry.strings(rule.optJSONArray("exclude")) +
                    EngineRegistry.objects(rule.optJSONArray("selection")).flatMap { group ->
                        EngineRegistry.items(group.optJSONArray("functions")).mapNotNull {
                            if(it is JSONObject)it.optString("id") else it as? String
                        }
                    }
                if(refs.isEmpty() || refs.any { it !in excluded })filtered.put(id,rule)
            }
            copy.put("rules",filtered)
        }
        return copy
    }
    fun disabledGroups(root: JSONObject): Set<String> =
        EngineRegistry.strings(root.optJSONArray("disabledFunctionGroups")).toSet()
    fun ownEnabled(function: JSONObject): Boolean = function.optBoolean("enabled", true)
    fun effective(root: JSONObject, function: JSONObject): Boolean =
        local(function) && ownEnabled(function) && EngineRegistry.strings(function.optJSONArray("groups")).none { it in disabledGroups(root) }
}
