package com.cx.cakepet

import org.json.JSONObject
import org.json.JSONArray

/** The executable capability directory. IDs are registered here, not in a second manifest.
 * Bindings refer to existing engine operations; display metadata can be read by the editor later.
 */
internal class EngineRegistry {
    fun isPresentation(id: String): Boolean = id in Catalog.presentationActions

    data class Parameter(val id: String, val type: String, val required: Boolean = true,
                         val choices: List<String> = emptyList(), val defaultValue: String? = null)
    data class Capability(val id: String, val name: String, val scopes: List<String>,
                          val category: String, val type: String = "", val parameters: List<Parameter> = emptyList(),
                          val dispatchPolicy: String = "event", val switchValue: Boolean = false)
    object Catalog {
        val settingModules = mapOf(
            "移动" to setOf("self.config.moveEnabled", "self.idle", "config.movementChanged", "velocity.set"),
            "重力" to setOf("physics.rollEntered", "physics.throwEnded", "physics.bounce", "physics.leapLanded"),
            "抛掷" to setOf("physics.rollEntered", "physics.throwEnded", "self.throwing", "self.config.throwEnabled", "self.config.throwCoeff", "physics.throw", "physics.roll"),
            "攀爬" to setOf("physics.climb", "physics.climbExit", "self.config.wallClimb", "physics.leap", "physics.leapStarted", "physics.leapLanded", "movement.forage", "self.forageTravelActive"),
            "飞跃" to setOf("physics.leap", "physics.leapStarted", "physics.leapLanded", "physics.leapStop", "self.flying", "self.config.leapEnabled", "self.config.leapProbability"),
            "自动觅食" to setOf("food.forageRequested", "food.forageStarted", "movement.forage", "movement.forageStop", "self.forageTravelActive", "self.forageAvailable", "self.config.autoForage", "self.config.forageEnabled"),
            "吸附" to setOf("physics.snapEntered", "physics.attach", "physics.detach", "self.snapped", "self.snapIdle"),
            "投食" to setOf("food.consumed", "food.lureStarted", "food.lureLost", "food.lure.start", "food.lure.stop", "food.consume", "self.foodLureActive", "object.created", "facing.food"),
            "反弹振动" to setOf("physics.bounce", "vibration.bounce", "self.config.bounceVibrate")
        )

        fun booleanValueLabel(id: String, value: Boolean): String =
            if (variableDefinitions[id.removeSurrounding("[", "]")]?.switchValue == true) {
                if (value) "开" else "关"
            } else if (value) "是" else "否"

        val presentationActions = setOf("animation.set", "thinking.set")
        val resourceLabels = linkedMapOf("animation" to "动画", "thinking" to "碎碎念",
            "system:size" to "角色大小", "system:velocity" to "移动速度", "system:facing" to "朝向")
        fun resource(action: JSONObject): String? = when (action.optString("type")) {
            "animation.set" -> "animation"
            "thinking.set" -> "thinking"
            "size.add", "size.subtract", "size.set", "size.reset" -> "system:size"
            "velocity.set" -> "system:velocity"
            "facing.food", "facing.randomize", "facing.reverse" -> "system:facing"
            "variable.set", "variable.clear" -> "variable:" + action.optString("variable").removePrefix("self.vars.")
            else -> null
        }
        /** Authoring diagnostics only; no runtime state or execution. */
        fun inspectFunction(fn: JSONObject, variables: JSONObject?): List<String> {
            val issues = mutableListOf<String>()
            val scope = fn.optString("scope", "role")
            val registry = EngineRegistry()
            eventDefinitions.values.filter { scope in it.scopes }.forEach { registry.event(it.id) }
            variableDefinitions.values.filter { scope in it.scopes }.forEach { registry.variable(it.id) { null } }
            variables?.keys()?.forEach { id -> registry.userVariable("self.vars.$id", id) { null } }
            if (scope == "role") registry.bindFoodQuery { emptyList() }
            val condition = fn.optJSONObject("conditions")
            if (condition == null || !ConditionEvaluator.valid(condition, registry)) issues.add("条件结构或引用不受支持")
            if (fn.has("continuation") && fn.optJSONObject("continuation")?.let { ConditionEvaluator.valid(it, registry) } != true) issues.add("持续动画条件不受支持")
            val actions = fn.optJSONArray("actions")
            if (actions == null || actions.length() == 0) issues.add("未配置行为")
            EngineRegistry.items(actions).forEachIndexed { index, item ->
                val action = item as? JSONObject
                val def = action?.let { actionDefinitions[it.optString("type")] }
                if (action == null || def == null || scope !in def.scopes) issues.add("行为 ${index + 1} 不适用于当前对象")
                else {
                    if (action.has("conditions") && action.optJSONObject("conditions")?.let { ConditionEvaluator.valid(it, registry, condition?.let(ConditionEvaluator::queryOutputs).orEmpty()) } != true) issues.add("${def.name}：执行条件不受支持")
                    val absent = def.parameters.filter { it.required && (!action.has(it.id) || action.isNull(it.id)) }
                    if (absent.isNotEmpty()) issues.add("${def.name}：缺少 " + absent.joinToString("、") { parameterLabel(it.id) })
                    if (action.optString("type") in setOf("variable.set", "variable.clear") &&
                        variables?.has(action.optString("variable").removePrefix("self.vars.")) != true)
                        issues.add("${def.name}：变量不存在")
                }
            }
            return issues
        }

        fun choiceLabel(id: String): String = when(id) {
            "cycle" -> "轮播"; "hold" -> "持续"; "off" -> "不播放"
            "randomOtherWall" -> "随机其他边缘"; "food" -> "食物"
            else -> id
        }
        fun parameterLabel(id: String): String = when(id) {
            "mode" -> "所选动画"; "modes" -> "动画"; "interrupt" -> "打断当前动画"; "avoidCurrent" -> "避免重复当前动画"
            "policy" -> "播放策略"; "pool" -> "碎碎念"; "target" -> "目标"; "side" -> "边缘"
            "vx" -> "横向速度"; "vy" -> "纵向速度"; "coefficient" -> "系数"; "x" -> "横向位置或速度"; "y" -> "纵向位置或速度"
            "value" -> "值"; "limit" -> "上限"; "enabled" -> "启用"; "speed" -> "速度"
            "canSnap" -> "可以吸附"; "snapSide" -> "吸附边缘"; "landingSide" -> "落地边缘"; "relativeX" -> "相对横向位置"; "relativeY" -> "相对纵向位置"; "food" -> "食物"; "foodOwner.config.feedGrowEnabled" -> "食物所属角色的投食放大开关"; "foodOwner.config.feedGrowFactor" -> "食物所属角色的投食放大倍率"
            "variable" -> "变量"; "objectType" -> "对象类型"; "resume" -> "恢复动画选择"; "duration" -> "时长（ms）"
            else -> id
        }
    
        val eventDefinitions = listOf(
            Capability("input.doubleTap", "双击", listOf("role"), "input", "", listOf()),
            Capability("menu.actionSelected", "选择菜单动作", listOf("role"), "menu", "", listOf(Parameter("mode", "string", true, listOf(), null))),
            Capability("input.dragStart", "开始拖动", listOf("role"), "input", "", listOf()),
            Capability("state.scan", "状态检查", listOf("role"), "state", "", listOf(), dispatchPolicy = "scan"),
            Capability("animation.selection", "动画选择", listOf("role", "preview"), "animation", "", listOf(), dispatchPolicy = "selection"),
            Capability("physics.rollEntered", "开始抛掷", listOf("role"), "physics", "", listOf(), dispatchPolicy = "refresh"),
            Capability("role.initialized", "角色初始化", listOf("role"), "role", "", listOf(), dispatchPolicy = "refresh"),
            Capability("role.reset", "复位", listOf("role"), "role", "", listOf(), dispatchPolicy = "refresh"),
            Capability("state.resume", "状态恢复", listOf("role"), "state", "", listOf(), dispatchPolicy = "refresh"),
            Capability("config.movementChanged", "移动设置变化", listOf("role"), "config", "", listOf(), dispatchPolicy = "refresh"),
            Capability("food.consumed", "吃到食物", listOf("role"), "food", "", listOf(Parameter("food", "object", true, listOf(), null), Parameter("relativeX", "number", true, listOf(), null), Parameter("relativeY", "number", true, listOf(), null), Parameter("foodOwner.config.feedGrowEnabled", "boolean", true, listOf(), null), Parameter("foodOwner.config.feedGrowFactor", "number", true, listOf(), null))),
            Capability("food.lureLost", "吸引落空", listOf("role"), "food", "", listOf()),
            Capability("food.forageRequested", "觅食请求", listOf("role"), "food", "", listOf()),
            Capability("input.dragEnd", "拖动结束", listOf("role"), "input", "", listOf(Parameter("canSnap", "boolean", true, listOf(), null), Parameter("snapSide", "edge", false, listOf(), null), Parameter("vx", "number", true, listOf(), null), Parameter("vy", "number", true, listOf(), null))),
            Capability("physics.throwEnded", "抛掷结束", listOf("role"), "physics", "", listOf(Parameter("landingSide", "edge", false, listOf(), null))),
            Capability("physics.bounce", "边界反弹", listOf("role"), "physics", "", listOf(Parameter("side", "edge", true, listOf(), null), Parameter("speed", "number", true, listOf(), null))),
            Capability("physics.snapEntered", "进入吸附", listOf("role"), "physics", "", listOf()),
            Capability("physics.leapStarted", "开始飞跃", listOf("role"), "physics"),
            Capability("food.forageStarted", "开始觅食", listOf("role"), "food"),
            Capability("food.lureStarted", "开始吸引", listOf("role"), "food"),
            Capability("physics.leapLanded", "飞跃落地", listOf("role"), "physics", "", listOf()),
            Capability("object.created", "食物创建", listOf("food"), "object", "", listOf()),
            Capability("preview.started", "开始预览", listOf("preview"), "preview", "", listOf(), dispatchPolicy = "refresh"),
            Capability("input.tap", "单击", listOf("preview"), "input", "", listOf())
        ).associateBy { it.id }
        val variableDefinitions = listOf(
            Capability("self.scale", "当前大小", listOf("role"), "self", "number"),
            Capability("self.climbing", "攀岩状态", listOf("role"), "self", "boolean"),
            Capability("self.vy", "纵向速度", listOf("role"), "self", "number"),
            Capability("self.bounds.scaleMax", "大小上限", listOf("role"), "self", "number", listOf()),
            Capability("self.visible", "可见", listOf("role"), "self", "boolean", listOf()),
            Capability("self.config.autoForage", "自动觅食开关", listOf("role"), "self", "boolean", listOf(), switchValue = true),
            Capability("self.relativeVx", "横向速度（角色宽度/秒）", listOf("role"), "self", "number", listOf()),
            Capability("self.idle", "普通待机状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.interactionReady", "可交互状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.snapIdle", "吸附待机状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.config.forageEnabled", "可自动觅食", listOf("role"), "self", "boolean", listOf()),
            Capability("self.vx", "横向速度", listOf("role"), "self", "number", listOf()),
            Capability("self.viewWidth", "显示宽度", listOf("role"), "self", "number", listOf()),
            Capability("self.foodLureActive", "吸引状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.forageTravelActive", "觅食状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.forageAvailable", "存在觅食目标", listOf("role"), "self", "boolean", listOf()),
            Capability("self.config.leapEnabled", "飞跃开关", listOf("role"), "self", "boolean", listOf(), switchValue = true),
            Capability("self.config.leapProbability", "飞跃概率", listOf("role"), "self", "number", listOf()),
            Capability("self.snapped", "吸附状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.dragging", "拖动状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.throwing", "抛掷状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.flying", "飞跃状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.config.moveEnabled", "移动开关", listOf("role"), "self", "boolean", listOf(), switchValue = true),
            Capability("self.config.throwEnabled", "抛掷开关", listOf("role"), "self", "boolean", listOf(), switchValue = true),
            Capability("self.config.throwCoeff", "抛掷系数", listOf("role"), "self", "number", listOf()),
            Capability("self.config.wallClimb", "攀岩开关", listOf("role"), "self", "boolean", listOf(), switchValue = true),
            Capability("self.config.bounceVibrate", "反弹振动开关", listOf("role"), "self", "boolean", listOf(), switchValue = true),
            Capability("self", "自身", listOf("food"), "self", "object", listOf()),
            Capability("self.previewSource", "预览来源", listOf("preview"), "self", "string", listOf()),
            Capability("self.previewPatEnabled", "预览交互", listOf("preview"), "self", "boolean", listOf(), switchValue = true)
        ).associateBy { it.id }
        val actionDefinitions = listOf(
            Capability("physics.detach", "退出吸附", listOf("role"), "physics", "", listOf()),
            Capability("physics.climbExit", "退出攀爬", listOf("role"), "physics", "", listOf()),
            Capability("physics.leapStop", "停止飞跃", listOf("role"), "physics", "", listOf()),
            Capability("movement.forageStop", "停止觅食", listOf("role"), "movement", "", listOf()),
            Capability("movement.drag", "拖动", listOf("role"), "movement", "", listOf(Parameter("enabled", "boolean", true, listOf(), null))),
            Capability("size.subtract", "缩小角色", listOf("role"), "size", parameters = listOf(Parameter("value", "number"))),
            Capability("size.set", "设置角色大小", listOf("role"), "size", parameters = listOf(Parameter("value", "number"))),
            Capability("size.reset", "恢复默认大小", listOf("role"), "size"),
            Capability("facing.reverse", "反转朝向", listOf("role"), "facing"),
            Capability("size.add", "增加大小", listOf("role"), "size", "", listOf(Parameter("value", "number", true, listOf(), null), Parameter("limit", "number", true, listOf(), null))),
            Capability("food.lure.start", "开始吸引", listOf("role"), "food", "", listOf(Parameter("target", "object", true, listOf(), null))),
            Capability("movement.forage", "开始觅食", listOf("role"), "movement", "", listOf(Parameter("target", "object", true, listOf(), null))),
            Capability("physics.leap", "飞跃", listOf("role"), "physics", "", listOf(Parameter("target", "enum", true, listOf("randomOtherWall"), null))),
            Capability("food.lure.stop", "停止吸引", listOf("role"), "food", "", listOf(Parameter("resume", "boolean", false, listOf(), "false"))),
            Capability("facing.food", "朝向食物", listOf("role"), "facing", "", listOf(Parameter("x", "number", true, listOf(), null), Parameter("y", "number", true, listOf(), null))),
            Capability("animation.set", "设置动画", listOf("role", "preview", "food"), "animation", "", listOf(Parameter("modes", "animationPool", true, listOf(), null), Parameter("interrupt", "boolean", false, listOf(), "false"), Parameter("avoidCurrent", "boolean", false, listOf(), "false"))),
            Capability("thinking.set", "设置碎碎念", listOf("role"), "thinking", "", listOf(Parameter("policy", "enum", false, listOf("cycle", "hold", "off"), "cycle"), Parameter("pool", "thinkingPool", false, listOf(), null))),
            Capability("physics.attach", "吸附", listOf("role"), "physics", "", listOf(Parameter("side", "edge", true, listOf(), null))),
            Capability("physics.throw", "抛掷", listOf("role"), "physics", "", listOf(Parameter("vx", "number", true, listOf(), null), Parameter("vy", "number", true, listOf(), null), Parameter("coefficient", "number", true, listOf(), null))),
            Capability("physics.roll", "翻滚", listOf("role"), "physics", "", listOf()),
            Capability("animation.reselect", "重新选择动画", listOf("role"), "animation", "", listOf()),
            Capability("velocity.set", "设置速度", listOf("role"), "velocity", "", listOf(Parameter("x", "number", true, listOf(), null), Parameter("y", "number", true, listOf(), null))),
            Capability("physics.climb", "攀爬", listOf("role"), "physics", "", listOf(Parameter("side", "edge", true, listOf(), null))),
            Capability("facing.randomize", "随机朝向", listOf("role"), "facing", "", listOf()),
            Capability("vibration.play", "振动", listOf("role"), "vibration", "", listOf(Parameter("duration", "number", false, listOf(), "30"))),
            Capability("vibration.bounce", "反弹振动", listOf("role"), "vibration", "", listOf(Parameter("speed", "number", true, listOf(), null))),
            Capability("food.consume", "消耗食物", listOf("role"), "food", "", listOf(Parameter("target", "object", true, listOf(), null))),
            Capability("variable.set", "修改变量", listOf("role", "preview", "food"), "variable", "", listOf(Parameter("variable", "variable", true, listOf(), null), Parameter("value", "value", true, listOf(), null))),
            Capability("variable.clear", "清除变量", listOf("role", "preview", "food"), "variable", "", listOf(Parameter("variable", "variable", true, listOf(), null)))
        ).associateBy { it.id }
        val foodProperties = listOf(Parameter("object", "object"), Parameter("x", "number"),
            Parameter("y", "number"), Parameter("relativeX", "number"), Parameter("relativeY", "number"),
            Parameter("held", "boolean"), Parameter("distance", "number"),
            Parameter("routeDistance", "number"), Parameter("inActivityRange", "boolean"))
        val foodSelectors = mapOf<String, (List<Map<String, Any?>>) -> Map<String, Any?>?>(
            "nearest" to { list -> list.minByOrNull { (it["distance"] as? Number)?.toDouble() ?: Double.MAX_VALUE } },
            "shortestWallRoute" to { list -> list.minByOrNull { (it["routeDistance"] as? Number)?.toDouble() ?: Double.MAX_VALUE } }
        )
    }
    data class Event(val name: String, val fields: Set<String>)
    data class Variable(val name: String, val read: () -> Any?)
    data class Action(val name: String, val required: Set<String>,
                      val execute: (JSONObject, FunctionContext) -> Unit)
    val events = linkedMapOf<String, Event>()
    val variables = linkedMapOf<String, Variable>()
    val actions = linkedMapOf<String, Action>()
    data class QuerySource(val read: () -> List<Map<String, Any?>>, val selectors: Map<String, (List<Map<String, Any?>>) -> Map<String, Any?>?>)
    val queries = linkedMapOf<String, QuerySource>()
    fun query(id: String, read: () -> List<Map<String, Any?>>, selectors: Map<String, (List<Map<String, Any?>>) -> Map<String, Any?>?>) {
        check(queries.put(id, QuerySource(read, selectors)) == null)
    }
    fun event(id: String) {
        val d = Catalog.eventDefinitions.getValue(id)
        check(events.put(id, Event(d.name, d.parameters.map { it.id }.toSet())) == null)
    }
    fun variable(id: String, read: () -> Any?) {
        val d = Catalog.variableDefinitions.getValue(id)
        check(variables.put(id, Variable(d.name, read)) == null)
    }
    fun userVariable(id: String, name: String, read: () -> Any?) {
        check(variables.put(id, Variable(name, read)) == null)
    }
    fun action(id: String, execute: (JSONObject, FunctionContext) -> Unit) {
        val d = Catalog.actionDefinitions.getValue(id)
        check(actions.put(id, Action(d.name, d.parameters.filter { it.required }.map { it.id }.toSet(), execute)) == null)
    }
    fun bindFoodQuery(read: () -> List<Map<String, Any?>>) {
        query("food", read, Catalog.foodSelectors)
    }
    fun supportsAction(a: JSONObject): Boolean {
        val entry = actions[a.optString("type")] ?: return false
        return entry.required.all { a.has(it) && !a.isNull(it) }
    }
    // The animation owner decides whether its current reaction chain is protected.
    internal var isPresentationProtected: (() -> Boolean)? = null
    internal var appendThinking: ((JSONObject) -> Unit)? = null
    internal var appendAnimation: ((List<String>, Boolean, Boolean) -> Unit)? = null
    fun bindAnimation(play: (List<String>, Boolean, Boolean) -> Unit) {
        action("animation.set") { a, context ->
            play(animationModes(a, context), a.optBoolean("interrupt", false), a.optBoolean("avoidCurrent", false))
        }
    }
    companion object {
        /** A manual menu choice narrows an authored pool, not the other actions of its function. */
        fun animationModes(action: JSONObject, context: FunctionContext): List<String> {
            val modes = strings(action.optJSONArray("modes"))
            val chosen = if (context.event == "menu.actionSelected") context.payload["mode"] as? String else null
            return if (chosen != null && chosen in modes) listOf(chosen) else modes
        }
        fun items(a: JSONArray?): List<Any?> =
            if (a == null) emptyList() else (0 until a.length()).map { a.opt(it) }
        fun objects(a: JSONArray?): List<JSONObject> = items(a).filterIsInstance<JSONObject>()
        fun strings(a: JSONArray?): List<String> = items(a).filterIsInstance<String>()
    }
}

internal class FunctionContext(
    val event: String?,
    val payload: Map<String, Any?>,
    private val values: Map<String, Any?>,
    private val queries: Map<String, EngineRegistry.QuerySource> = emptyMap(),
    private val bindings: MutableMap<String, Any?> = linkedMapOf()
) {
    var matchedEvent = false
    private val writes = linkedMapOf<String, Any?>()
    private val updatedValues = linkedMapOf<String, Any?>()
    fun updateValue(key: String, value: Any?) { updatedValues[key] = value }
    fun fork() = FunctionContext(event, payload, values, queries, LinkedHashMap(bindings)).also {
        it.matchedEvent = matchedEvent
        it.writes.putAll(writes)
        it.updatedValues.putAll(updatedValues)
    }
    fun commit(other: FunctionContext) {
        bindings.clear(); bindings.putAll(other.bindings)
        writes.clear(); writes.putAll(other.writes)
        updatedValues.clear(); updatedValues.putAll(other.updatedValues)
        matchedEvent = other.matchedEvent
    }
    fun stage(name: String, value: Any?) { writes[name] = value }
    fun applyWrites(save: (String, Any?) -> Unit) { writes.forEach(save) }
    fun bind(key: String, value: Any?) { bindings[key] = value }
    fun query(id: String) = queries[id]
    private fun bound(key: String): Pair<Boolean, Any?> {
        val parts = key.split('.')
        if (!bindings.containsKey(parts.first())) return false to null
        var result = bindings[parts.first()]
        for (part in parts.drop(1)) result = (result as? Map<*, *>)?.get(part)
        return true to result
    }
    private fun registered(key: String): Pair<Boolean, Any?> {
        if (updatedValues.containsKey(key)) return true to updatedValues[key]
        if (values.containsKey(key)) return true to values[key]
        val prefix = (values.keys + updatedValues.keys).filter { key.startsWith("$it.") }.maxByOrNull { it.length } ?: return false to null
        var result = if (updatedValues.containsKey(prefix)) updatedValues[prefix] else values[prefix]
        for (part in key.removePrefix("$prefix.").split('.')) result = (result as? Map<*, *>)?.get(part)
        return true to result
    }
    fun value(raw: Any?): Any? {
        if (raw == null || raw == JSONObject.NULL) return null
        if (raw is String && raw.startsWith("[") && raw.endsWith("]")) {
            val key = raw.substring(1, raw.length - 1)
            val local = bound(key)
            return if (local.first) local.second else if (key.startsWith("event.")) payload[key.removePrefix("event.")] else registered(key).second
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
        return bound(key).first || (if (key.startsWith("event.")) payload.containsKey(key.removePrefix("event.")) else registered(key).first)
    }
}

internal object ConditionEvaluator {
    fun matches(node: JSONObject, ctx: FunctionContext): Boolean = when {
        node.has("event") -> (ctx.event == node.optString("event")).also { if (it) ctx.matchedEvent = true }
        node.has("all") -> node.optJSONArray("all")?.let { a ->
            val branch = ctx.fork()
            EngineRegistry.items(a).all { it is JSONObject && matches(it, branch) }.also { if (it) ctx.commit(branch) }
        } ?: false
        node.has("any") -> node.optJSONArray("any")?.let { a ->
            val successful = EngineRegistry.objects(a).mapNotNull {
                val branch = ctx.fork()
                if (matches(it, branch)) branch else null
            }
            val winner = successful.firstOrNull { it.matchedEvent } ?: successful.firstOrNull()
            if (winner != null) ctx.commit(winner)
            winner != null
        } ?: false
        node.has("not") -> node.optJSONObject("not")?.let { !matches(it, ctx.fork()) } ?: false
        node.has("query") -> {
            val q = node.optJSONObject("query")
            val source = q?.let { ctx.query(it.optString("source")) }
            val where = q?.optJSONObject("where")
            val selector = q?.let { source?.selectors?.get(it.optString("select")) }
            if (q == null || source == null || where == null || selector == null) false else {
                val candidates = source.read().filter { candidate ->
                    val local = ctx.fork()
                    local.bind(q.optString("as"), candidate)
                    matches(where, local)
                }
                val selected = selector(candidates)
                if (selected == null) false else {
                    ctx.bind(q.optString("output"), selected)
                    q.optString("saveAs").takeIf { it.isNotBlank() }?.let { ctx.stage(it, selected) }
                    true
                }
            }
        }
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
    fun queryOutputs(node: JSONObject): Set<String> {
        node.optJSONObject("query")?.let { return setOf(it.optString("output")).filter { id -> id.isNotBlank() }.toSet() }
        if (node.has("all")) return EngineRegistry.objects(node.optJSONArray("all")).flatMap { queryOutputs(it) }.toSet()
        if (node.has("any")) {
            val branches = EngineRegistry.objects(node.optJSONArray("any")).map { queryOutputs(it) }
            return branches.reduceOrNull { a, b -> a intersect b }.orEmpty()
        }
        return emptySet()
    }
    fun valid(node: JSONObject, registry: EngineRegistry, locals: Set<String> = emptySet()): Boolean {
        if (node.length() != 1) return false
        fun operand(value: Any?): Boolean {
            if (value is String && value.startsWith("[") && value.endsWith("]")) {
                val key = value.substring(1, value.length - 1)
                return key.substringBefore('.') in locals || key in registry.variables || registry.variables.keys.any { key.startsWith("$it.") } || (key.startsWith("event.") &&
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
                if (node.has("all")) {
                    val available = locals.toMutableSet()
                    EngineRegistry.items(arr).all { child ->
                        if (child !is JSONObject || !valid(child, registry, available)) false
                        else { available.addAll(queryOutputs(child)); true }
                    }
                } else EngineRegistry.items(arr).all { it is JSONObject && valid(it, registry, locals) }
            }
            node.has("not") -> node.optJSONObject("not")?.let { valid(it, registry, locals) } ?: false
            node.has("query") -> {
                val q = node.optJSONObject("query") ?: return false
                val source = registry.queries[q.optString("source")] ?: return false
                val alias = q.optString("as")
                val output = q.optString("output")
                alias.isNotBlank() && output.isNotBlank() && q.optString("select") in source.selectors &&
                    (q.optJSONObject("where")?.let { valid(it, registry, locals + alias) } == true)
            }
            node.has("compare") -> {
                val a = node.optJSONArray("compare") ?: return false
                a.length() == 3 && a.optString(1) in setOf("==","!=","<","<=",">",">=") &&
                    operand(a.opt(0)) && operand(a.opt(2))
            }
            else -> false
        }
    }
}
