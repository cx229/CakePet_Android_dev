package com.cx.cakepet

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** Only authored, role-local settings. UI, runtime and initialization share this vocabulary. */
internal object RoleSettingCapabilities {
    data class Setting(val key: String, val label: String, val type: String, val bound: String = key,
                       val factor: Float = 1f, val side: String = "",
                       val read: (PetConfigData) -> Any, val write: (PetConfigData, Any) -> PetConfigData)
    val entries = listOf(
        Setting("moveEnabled", "移动开关", "boolean", read = { it.moveEnabled }, write = { c,v -> c.copy(moveEnabled = v as Boolean) }),
        Setting("gravityEnabled", "重力开关", "boolean", read = { it.gravityEnabled }, write = { c,v -> c.copy(gravityEnabled = v as Boolean) }),
        Setting("tiltGravity", "体感重力", "boolean", read = { it.tiltGravity }, write = { c,v -> c.copy(tiltGravity = v as Boolean) }),
        Setting("gravityTop", "上方重力", "boolean", read = { it.gravityTop }, write = { c,v -> c.copy(gravityTop = v as Boolean) }),
        Setting("gravityBottom", "下方重力", "boolean", read = { it.gravityBottom }, write = { c,v -> c.copy(gravityBottom = v as Boolean) }),
        Setting("gravityLeft", "左方重力", "boolean", read = { it.gravityLeft }, write = { c,v -> c.copy(gravityLeft = v as Boolean) }),
        Setting("gravityRight", "右方重力", "boolean", read = { it.gravityRight }, write = { c,v -> c.copy(gravityRight = v as Boolean) }),
        Setting("reboundEnabled", "反弹开关", "boolean", read = { it.reboundEnabled }, write = { c,v -> c.copy(reboundEnabled = v as Boolean) }),
        Setting("reboundTop", "上边反弹", "boolean", read = { it.reboundTop }, write = { c,v -> c.copy(reboundTop = v as Boolean) }),
        Setting("reboundBottom", "下边反弹", "boolean", read = { it.reboundBottom }, write = { c,v -> c.copy(reboundBottom = v as Boolean) }),
        Setting("reboundLeft", "左边反弹", "boolean", read = { it.reboundLeft }, write = { c,v -> c.copy(reboundLeft = v as Boolean) }),
        Setting("reboundRight", "右边反弹", "boolean", read = { it.reboundRight }, write = { c,v -> c.copy(reboundRight = v as Boolean) }),
        Setting("bounceVibrate", "反弹振动", "boolean", read = { it.bounceVibrate }, write = { c,v -> c.copy(bounceVibrate = v as Boolean) }),
        Setting("snapEnabled", "吸附开关", "boolean", read = { it.snapEnabled }, write = { c,v -> c.copy(snapEnabled = v as Boolean) }),
        Setting("snapTop", "上边吸附", "boolean", read = { it.snapTop }, write = { c,v -> c.copy(snapTop = v as Boolean) }),
        Setting("snapBottom", "下边吸附", "boolean", read = { it.snapBottom }, write = { c,v -> c.copy(snapBottom = v as Boolean) }),
        Setting("snapLeft", "左边吸附", "boolean", read = { it.snapLeft }, write = { c,v -> c.copy(snapLeft = v as Boolean) }),
        Setting("snapRight", "右边吸附", "boolean", read = { it.snapRight }, write = { c,v -> c.copy(snapRight = v as Boolean) }),
        Setting("throwEnabled", "抛掷开关", "boolean", read = { it.throwEnabled }, write = { c,v -> c.copy(throwEnabled = v as Boolean) }),
        Setting("wallClimb", "攀岩开关", "boolean", read = { it.wallClimb }, write = { c,v -> c.copy(wallClimb = v as Boolean) }),
        Setting("leapEnabled", "飞跃开关", "boolean", read = { it.leapEnabled }, write = { c,v -> c.copy(leapEnabled = v as Boolean) }),
        Setting("autoForage", "自动觅食开关", "boolean", read = { it.autoForage }, write = { c,v -> c.copy(autoForage = v as Boolean) }),
        Setting("forageLeap", "飞跃觅食开关", "boolean", read = { it.forageLeap }, write = { c,v -> c.copy(forageLeap = v as Boolean) }),
        Setting("feedingEnabled", "食物刷新开关", "boolean", read = { it.feedingEnabled }, write = { c,v -> c.copy(feedingEnabled = v as Boolean) }),
        Setting("feedingAutoExpire", "食物自动过期", "boolean", read = { it.feedingAutoExpire }, write = { c,v -> c.copy(feedingAutoExpire = v as Boolean) }),
        Setting("feedingFullScreen", "全屏刷新食物", "boolean", read = { it.feedingFullScreen }, write = { c,v -> c.copy(feedingFullScreen = v as Boolean) }),
        Setting("feedingEdgeRefresh", "边缘刷新食物", "boolean", read = { it.feedingEdgeRefresh }, write = { c,v -> c.copy(feedingEdgeRefresh = v as Boolean) }),
        Setting("feedGrowEnabled", "投食变大开关", "boolean", read = { it.feedGrowEnabled }, write = { c,v -> c.copy(feedGrowEnabled = v as Boolean) }),
        Setting("thinkingEnabled", "碎碎念开关", "boolean", read = { it.thinkingEnabled }, write = { c,v -> c.copy(thinkingEnabled = v as Boolean) }),
        Setting("thinkingFlashIn", "碎碎念淡入", "boolean", read = { it.thinkingFlashIn }, write = { c,v -> c.copy(thinkingFlashIn = v as Boolean) }),
        Setting("thinkingFlashOut", "碎碎念淡出", "boolean", read = { it.thinkingFlashOut }, write = { c,v -> c.copy(thinkingFlashOut = v as Boolean) }),
        Setting("scale", "大小", "number", "scale", 1f, read = { it.scale }, write = { c,v -> c.copy(scale = (v as Number).toFloat()) }),
        Setting("alpha", "透明度", "number", "alpha", 100f, read = { it.alpha * 100f }, write = { c,v -> c.copy(alpha = (v as Number).toFloat() / 100f) }),
        Setting("gravity", "重力强度", "number", "gravity", 1f, read = { it.gravity }, write = { c,v -> c.copy(gravity = (v as Number).toFloat()) }),
        Setting("reboundRatio", "反弹系数", "number", "rebound", 1f, read = { it.reboundRatio }, write = { c,v -> c.copy(reboundRatio = (v as Number).toFloat()) }),
        Setting("maxSpeed", "最大速度", "number", "maxSpeed", 1f, read = { it.maxSpeed }, write = { c,v -> c.copy(maxSpeed = (v as Number).toFloat()) }),
        Setting("throwCoeff", "抛掷系数", "number", "throwCoeff", 1f, read = { it.throwCoeff }, write = { c,v -> c.copy(throwCoeff = (v as Number).toFloat()) }),
        Setting("snapThreshold", "吸附距离", "number", "snapThreshold", 1f, read = { it.snapThreshold }, write = { c,v -> c.copy(snapThreshold = (v as Number).toFloat()) }),
        Setting("leapProbability", "飞跃概率", "number", "leapProbability", 1f, read = { it.leapProbability }, write = { c,v -> c.copy(leapProbability = (v as Number).toFloat()) }),
        Setting("forageMultiplier", "觅食移动倍率", "number", "forageMultiplier", 1f, read = { it.forageMultiplier }, write = { c,v -> c.copy(forageMultiplier = (v as Number).toFloat()) }),
        Setting("feedingFishScale", "食物大小", "number", "feedScale", 1f, read = { it.feedingFishScale }, write = { c,v -> c.copy(feedingFishScale = (v as Number).toFloat()) }),
        Setting("feedingFishAlpha", "食物透明度", "number", "feedAlpha", 1f, read = { it.feedingFishAlpha }, write = { c,v -> c.copy(feedingFishAlpha = (v as Number).toFloat()) }),
        Setting("feedingMaxCount", "食物数量上限", "number", "feedMaxCount", 1f, read = { it.feedingMaxCount }, write = { c,v -> c.copy(feedingMaxCount = (v as Number).toInt()) }),
        Setting("feedingExpireTime", "食物过期时间", "number", "feedExpire", 1f, read = { it.feedingExpireTime }, write = { c,v -> c.copy(feedingExpireTime = (v as Number).toInt()) }),
        Setting("feedGrowFactor", "投食变大系数", "number", "feedGrow", 1f, read = { it.feedGrowFactor }, write = { c,v -> c.copy(feedGrowFactor = (v as Number).toFloat()) }),
        Setting("thinkingTextSize", "碎碎念字号", "number", "thinkingTextSize", 1f, read = { it.thinkingTextSize }, write = { c,v -> c.copy(thinkingTextSize = (v as Number).toFloat()) }),
        Setting("thinkingAlpha", "碎碎念透明度", "number", "thinkingAlpha", 100f, read = { it.thinkingAlpha * 100f }, write = { c,v -> c.copy(thinkingAlpha = (v as Number).toFloat() / 100f) }),
        Setting("thinkingOffset", "碎碎念偏移", "number", "thinkingOffset", 1f, read = { it.thinkingOffset }, write = { c,v -> c.copy(thinkingOffset = (v as Number).toFloat()) }),
        Setting("feedingPeriodMin", "食物刷新最短时间", "number", "feedPeriod", side = "A", read = { it.feedingPeriodMin }, write = { c,v -> c.copy(feedingPeriodMin = (v as Number).toInt().coerceAtMost(c.feedingPeriodMax)) }),
        Setting("feedingPeriodMax", "食物刷新最长时间", "number", "feedPeriod", side = "B", read = { it.feedingPeriodMax }, write = { c,v -> c.copy(feedingPeriodMax = (v as Number).toInt().coerceAtLeast(c.feedingPeriodMin)) }),
        Setting("thinkingEmptyMin", "碎碎念最短空白时间", "number", "thinkingEmpty", side = "A", read = { it.thinkingEmptyMin }, write = { c,v -> c.copy(thinkingEmptyMin = (v as Number).toInt().coerceAtMost(c.thinkingEmptyMax)) }),
        Setting("thinkingEmptyMax", "碎碎念最长空白时间", "number", "thinkingEmpty", side = "B", read = { it.thinkingEmptyMax }, write = { c,v -> c.copy(thinkingEmptyMax = (v as Number).toInt().coerceAtLeast(c.thinkingEmptyMin)) })
    ).associateBy { it.key }
    private val settingPaths = mapOf(
        "moveEnabled" to "移动 › 动动动 › 移动",
        "maxSpeed" to "移动 › 动动动 › 最大速度",
        "gravityEnabled" to "移动 › 重重重 › 重力",
        "tiltGravity" to "移动 › 重重重 › 体感重力",
        "gravity" to "移动 › 重重重 › 重力强度",
        "gravityTop" to "移动 › 重重重 › 四边重力 › 上",
        "gravityBottom" to "移动 › 重重重 › 四边重力 › 下",
        "gravityLeft" to "移动 › 重重重 › 四边重力 › 左",
        "gravityRight" to "移动 › 重重重 › 四边重力 › 右",
        "reboundEnabled" to "移动 › 弹弹弹 › 边缘反弹",
        "bounceVibrate" to "移动 › 弹弹弹 › 反弹振动",
        "reboundRatio" to "移动 › 弹弹弹 › 反弹系数",
        "reboundTop" to "移动 › 弹弹弹 › 四边弹力 › 上",
        "reboundBottom" to "移动 › 弹弹弹 › 四边弹力 › 下",
        "reboundLeft" to "移动 › 弹弹弹 › 四边弹力 › 左",
        "reboundRight" to "移动 › 弹弹弹 › 四边弹力 › 右",
        "throwEnabled" to "移动 › 抛抛抛 › 抛掷",
        "throwCoeff" to "移动 › 抛抛抛 › 抛掷系数",
        "wallClimb" to "移动 › 攀攀攀 › 攀岩走壁",
        "autoForage" to "觅食 › 自动觅食",
        "forageLeap" to "觅食 › 飞跃觅食",
        "forageMultiplier" to "觅食 › 觅食速度加成",
        "leapEnabled" to "移动 › 攀攀攀 › 飞跃",
        "leapProbability" to "移动 › 攀攀攀 › 飞跃概率",
        "snapEnabled" to "吸附边缘 › 吸附边缘",
        "snapTop" to "吸附边缘 › 四边吸附 › 上",
        "snapBottom" to "吸附边缘 › 四边吸附 › 下",
        "snapLeft" to "吸附边缘 › 四边吸附 › 左",
        "snapRight" to "吸附边缘 › 四边吸附 › 右",
        "snapThreshold" to "吸附边缘 › 吸附距离",
        "scale" to "显示 › 大小",
        "alpha" to "显示-交互 › 交互 › 透明度",
        "feedingEnabled" to "投食 › 食物刷新",
        "feedingFishScale" to "投食 › 投食 › 大小",
        "feedingFishAlpha" to "投食 › 投食 › 透明度",
        "feedingFullScreen" to "投食 › 刷新范围 › 全屏范围",
        "feedingEdgeRefresh" to "投食 › 刷新范围 › 边缘刷新",
        "feedGrowEnabled" to "投食 › 投食变大 › 投喂变大",
        "feedGrowFactor" to "投食 › 投食变大 › 变大系数",
        "feedingMaxCount" to "投食 › 随机掉落 › 最大数量",
        "feedingPeriodMin" to "投食 › 随机掉落 › 频率（最短）",
        "feedingPeriodMax" to "投食 › 随机掉落 › 频率（最长）",
        "feedingAutoExpire" to "投食 › 自动过期",
        "feedingExpireTime" to "投食 › 自动过期 › 过期时间",
        "thinkingEnabled" to "底部消息 › 碎碎念 › 底部消息",
        "thinkingTextSize" to "底部消息 › 显示 › 字号",
        "thinkingAlpha" to "底部消息 › 显示 › 透明度",
        "thinkingOffset" to "底部消息 › 显示 › 位置偏移",
        "thinkingEmptyMin" to "底部消息 › 显示 › 频率（最短）",
        "thinkingEmptyMax" to "底部消息 › 显示 › 频率（最长）",
        "thinkingFlashIn" to "底部消息 › 闪回 › 文字闪现",
        "thinkingFlashOut" to "底部消息 › 闪回 › 文字闪回"
    )
    fun help(key: String, modify: Boolean = false): String? {
        val setting = entries[key] ?: return null
        val action = if (modify) "修改" else "读取"
        val path = settingPaths[key] ?: return null
        return "$action"+"当前角色设置中的「"+setting.label+"」。\n\n设置路径：主设置 › "+path
    }
    fun group(setting:Setting):String = when {
        setting.key=="scale" || setting.key=="alpha" -> "角色外观"
        setting.key.startsWith("snap") -> "吸附"
        setting.key.startsWith("gravity") || setting.key=="tiltGravity" -> "重力"
        setting.key.startsWith("rebound") || setting.key=="bounceVibrate" -> "反弹"
        setting.key.startsWith("throw") -> "抛掷"
        setting.key in setOf("wallClimb","leapEnabled","leapProbability") -> "攀岩与飞跃"
        setting.key in setOf("autoForage","forageMultiplier","forageLeap") -> "自动觅食"
        setting.key.startsWith("feed") -> "投食"
        setting.key.startsWith("thinking") -> "碎碎念"
        else -> "移动"
    }
    fun variables() = entries.values.map { EngineRegistry.Capability("self.config." + it.key, it.label, listOf("role"), "config", it.type, switchValue = it.type == "boolean") }
    fun bindReads(registry: EngineRegistry, read: () -> PetConfigData) {
        entries.values.forEach { setting -> registry.variable("self.config." + setting.key) { setting.read(read()) } }
    }
    data class Limits(val low: Float, val high: Float, val default: Any)
    fun limits(bounds: PetBounds, setting: Setting): Limits? {
        if (setting.key=="alpha") return Limits(0f,100f,ConfigDefaults.ALPHA*100f)
        val page = when(setting.bound) {
            "autoForage","forageLeap","forageMultiplier" -> SettingsPage.FORAGE
            "scale" -> SettingsPage.MAIN
            "snapEnabled","snapTop","snapBottom","snapLeft","snapRight","snapThreshold" -> SettingsPage.SNAP
            "feedScale","feedAlpha","feedMaxCount","feedExpire","feedGrow","feedPeriod","feedingEnabled","feedingAutoExpire","feedingFullScreen","feedingEdgeRefresh","feedGrowEnabled" -> SettingsPage.FEEDING
            "thinkingEnabled","thinkingFlashIn","thinkingFlashOut","thinkingTextSize","thinkingAlpha","thinkingOffset","thinkingEmpty" -> SettingsPage.THINKING
            else -> SettingsPage.MOVEMENT
        }
        for (page in listOf(page)) {
            val p = bounds.getBlocking(page)
            p.switches.firstOrNull { it.key == setting.bound }?.let { return Limits(0f, 1f, it.default) }
            p.sliders.firstOrNull { it.key == setting.bound }?.let { return Limits(it.from, it.to, it.default) }
            p.duals.firstOrNull { it.key == setting.bound }?.let {
                return if (setting.side == "A") Limits(it.fromA,it.toA,it.defaultA) else Limits(it.fromB,it.toB,it.defaultB)
            }
        }
        return null
    }
    fun apply(current: PetConfigData, key: String, operation: String, raw: Any?, limits: Limits?): PetConfigData {
        val def = entries[key] ?: return current
        val old = def.read(current)
        val value: Any = when {
            operation == "reset" -> limits?.default ?: def.read(PetConfigData())
            operation == "toggle" -> !(old as? Boolean ?: return current)
            def.type == "boolean" -> raw as? Boolean ?: return current
            else -> {
                val n = (raw as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return current
                val previous = (old as Number).toDouble()
                when (operation) { "add" -> previous+n; "subtract" -> previous-n; "multiply" -> previous*n; else -> n }
            }
        }
        val safe = if (def.type == "number") {
            val number = (value as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: return current
            if (limits == null) return current
            number.coerceIn(limits.low, limits.high.coerceAtLeast(limits.low))
        } else value
        val next=def.write(current, safe)
        return when(key) {
            "gravityLeft" -> if(next.gravityLeft) next.copy(gravityRight=false) else next
            "gravityRight" -> if(next.gravityRight) next.copy(gravityLeft=false) else next
            "gravityTop" -> if(next.gravityTop) next.copy(gravityBottom=false) else next
            "gravityBottom" -> if(next.gravityBottom) next.copy(gravityTop=false) else next
            else -> next
        }
    }
    fun hasInitialization(node: JSONObject?): Boolean {
        if(node==null) return false
        if(node.optString("event")=="role.instanceCreated") return true
        return listOf("all","any").any { field -> EngineRegistry.objects(node.optJSONArray(field)).any(::hasInitialization) }
    }
    val initializationActions = setOf("config.set","size.set","size.add","size.subtract","size.multiply","size.reset")
    /** Creation is not a render event. Use the normal selector with only supported non-visual actions. */
    fun initialize(ctx: Context, instanceId: String) {
        val authored = MaterialFunctionSupport.read(ctx, instanceId) ?: return
        val root = CompoundConditions.expandedRoot(FunctionSwitches.runtime(authored))
        if (!FunctionAvailability.isConfigured(root)) return
        val functions=root.optJSONObject("functions") ?: return
        val filtered=JSONObject()
        functions.keys().forEach { id ->
            val fn=functions.optJSONObject(id) ?: return@forEach
            if(fn.optString("scope","role")=="role" && hasInitialization(fn.optJSONObject("conditions")) &&
                ActionTree.leaves(fn.optJSONArray("actions")).all { it.optString("type") in initializationActions }) filtered.put(id,fn)
        }
        if(filtered.length()==0) return
        val initRoot=JSONObject().put("functions",filtered).put("rules",root.optJSONObject("rules") ?: JSONObject()).put("variables",root.optJSONObject("variables") ?: JSONObject())
        val config = PetConfig.forRole(ctx, instanceId)
        val bounds = PetBounds.forRole(ctx, instanceId)
        var value = config.getBlocking()
        val registry = EngineRegistry()
        registry.event("role.instanceCreated")
        bindReads(registry) { value }
        registry.variable("self.scale") { value.scale }
        registry.variable("self.name") { RoleStore.resolveDisplayName(ctx, instanceId) }
        registry.variable("self.packName") { RoleStore.descriptorForInstance(ctx,instanceId)?.displayName }
        registry.action("config.set") { a,c ->
            val key = a.optString("setting")
            val def = entries[key] ?: return@action
            value = apply(value,key,a.optString("operation","set"),c.value(a.opt("value")),limits(bounds,def))
            c.updateValue("self.config.$key",def.read(value))
            c.updateValue("self.scale", value.scale)
        }
        listOf("size.set","size.add","size.subtract","size.multiply","size.reset").forEach { id ->
            registry.action(id) { a,c ->
                value = apply(value,"scale",id.substringAfter('.'),c.value(a.opt("value")),limits(bounds,entries.getValue("scale")))
                c.updateValue("self.scale",value.scale)
                c.updateValue("self.config.scale",value.scale)
            }
        }
        FunctionEngine(initRoot, registry).dispatch("role.instanceCreated")
        runBlocking { config.update { value } }
    }
}
