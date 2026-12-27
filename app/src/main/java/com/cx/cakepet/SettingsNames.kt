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
        activity.findViewById<TextView>(R.id.tv_title_sub)?.text = RoleStore.resolveDisplayName(activity, roleId)
        val food = foodNames(activity, roleId).randomOrNull() ?: "?"
        fun walk(view: View) {
            if (view is TextView && view !is EditText) {
                val original = templates[view] ?: view.text.toString()
                if (original.contains("{role}") || original.contains("{food}")) {
                    templates[view] = original
                    // Replace in one pass so names containing a placeholder are not substituted again.
                    view.text = Regex("""\{(?:role|food)\}""").replace(original) { match ->
                        if (match.value == "{food}") food else short
                    }
                }
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(activity.window.decorView)
    }
}
