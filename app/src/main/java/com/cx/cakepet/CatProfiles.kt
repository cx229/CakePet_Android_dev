package com.cx.cakepet

import android.content.Context
import org.json.JSONObject

/** Package credits are independent of later changes to the selected skin. */
internal object CatProfiles {
    private fun profiles(ctx: Context) =
        ctx.assets.open("CatProfiles.json").bufferedReader().use { JSONObject(it.readText()) }

    fun display(ctx: Context, key: String) = profiles(ctx).optJSONObject(key)?.optString("displayName", key) ?: key
    fun shortName(ctx: Context, key: String) = profiles(ctx).getJSONObject(key).getString("shortName")
    @Volatile private var propNames:Map<String,String>? = null
    fun propLabels(ctx: Context, keys: List<String>): List<String> {
        val table = propNames ?: profiles(ctx).let { data ->
            data.keys().asSequence().associateWith { data.getJSONObject(it).getString("propName") }
        }.also { propNames=it }
        return keys.map { if (it.isEmpty()) "默认" else table[if (it == "milk") "元咪" else it] ?: it }
    }

    fun apply(ctx: Context, root: JSONObject, preset: String) {
        val data = profiles(ctx).getJSONObject(preset)
        for (key in listOf("authors", "note", "usage")) root.put(key, data.get(key))
    }

    // Only the original, unedited metadata shared by the old templates qualifies.
    fun upgradeStock(ctx: Context, root: JSONObject): Boolean {
        val authors = root.optJSONArray("authors") ?: return false
        if (authors.length() != 1 || authors.optString(0) != "兰源" ||
            root.optString("usage") != "functions 定义独立功能的条件与行为。行为支持顺序执行、按优先顺序选择、随机选择及嵌套执行条件；compoundConditions 定义可复用条件，rules 描述同一条件场景的功能执行关系。") return false
        val preset = when (root.optString("note")) {
            "白酥：CakePet 通用模板角色。使用 1.21 条件与嵌套行为配置，动画帧和碎碎念资源保持独立。" ->
                if (root.isNull("appearance")) "白酥" else return false
            "白酥的骨骼版。在「形象」中调整所有动作共用的身体比例。",
            "猫形骨骼模板。在「形象」中调整所有动作共用的外观与挂件。" -> {
                val form = root.optJSONObject("appearance") ?: return false
                if (form.optString("model") != "baisu/2") return false
                form.optString("preset", "白酥")
            }
            else -> return false
        }
        val profile = profiles(ctx).optJSONObject(preset) ?: return false
        for (key in listOf("authors", "note", "usage")) root.put(key, profile.get(key))
        return true
    }
}
