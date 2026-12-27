package com.cx.cakepet

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import java.util.WeakHashMap

/** One sample per normal page refresh, independent of actual food spawning. */
internal object SettingsNames {
    private val templates = WeakHashMap<TextView, String>()
    fun foodNames(activity: Activity, roleId: String): List<String> {
        val functions = MaterialFunctionSupport.read(activity, roleId)?.optJSONObject("functions") ?: return emptyList()
        return functions.keys().asSequence().mapNotNull { id ->
            functions.optJSONObject(id)?.takeIf { it.optString("scope") == "food" }
                ?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct().toList()
    }
    fun refresh(activity: Activity, roleId: String) {
        val short = RoleStore.resolveShortName(activity, roleId)
        val food = foodNames(activity, roleId).randomOrNull() ?: "?"
        fun walk(view: View) {
            if (view is TextView && view !is EditText) {
                val original = templates[view] ?: view.text.toString()
                if (original.contains("「芝麻酥」") || original.contains("「白酥」") ||
                    original.contains("「酥」") || original.contains("「支鱼」") || original.contains("小鱼干")) {
                    templates[view] = original
                    // Replace in one pass so names containing a placeholder are not substituted again.
                    view.text = Regex("「(?:芝麻酥|白酥|酥|支鱼)」|小鱼干").replace(original) { match ->
                        when (match.value) {
                            "「支鱼」", "小鱼干" -> "「$food」"
                            else -> "「$short」"
                        }
                    }
                }
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(activity.window.decorView)
    }
}
