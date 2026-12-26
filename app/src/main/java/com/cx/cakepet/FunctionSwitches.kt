package com.cx.cakepet

import org.json.JSONObject

/** Authored switches are independent of rule and resource references. */
internal object FunctionSwitches {
    fun disabledGroups(root: JSONObject): Set<String> =
        EngineRegistry.strings(root.optJSONArray("disabledFunctionGroups")).toSet()
    fun ownEnabled(function: JSONObject): Boolean = function.optBoolean("enabled", true)
    fun effective(root: JSONObject, function: JSONObject): Boolean =
        ownEnabled(function) && EngineRegistry.strings(function.optJSONArray("groups")).none { it in disabledGroups(root) }
}
