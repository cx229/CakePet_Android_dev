package com.cx.cakepet

import org.json.JSONObject
import org.json.JSONArray

/** The executable capability directory. IDs are registered here, not in a second manifest.
 * Bindings refer to existing engine operations; display metadata can be read by the editor later.
 */
internal class EngineRegistry {
    fun isPresentation(id: String): Boolean = id in Catalog.presentationActions
    fun isRestriction(id: String): Boolean = id in Catalog.restrictionActions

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

        fun ownPropertyGroup(scope: String) = when (scope) { "role" -> "角色属性"; "food" -> "食物属性"; "preview" -> "预览属性"; else -> "自身属性" }
        fun ownSettingGroup(scope: String) = when (scope) { "role" -> "角色设置"; "food" -> "食物设置"; "preview" -> "预览设置"; else -> "自身设置" }
        fun conditionGroupOrder(scope: String) = listOf("逻辑组合", "自定义变量", "玩家交互", "角色状态", "移动与位置", "角色交互", "食物交互", ownPropertyGroup(scope), ownSettingGroup(scope), "时间与计时", "系统环境", "动画与碎碎念", "角色生命周期")
        fun actionGroupOrder(scope: String) = listOf("动画与碎碎念", "自定义变量", ownPropertyGroup(scope), "移动与物理", "食物交互", "角色操作", "时间与计时", ownSettingGroup(scope), "反馈")
        fun eventGroup(d: Capability): String = when (d.category) {
            "input", "menu" -> "玩家交互"
            "physics" -> if (d.id in setOf("physics.edgeEntered","physics.edgeLeft","physics.bounce")) "移动与位置" else "角色状态"
            "roleInteraction" -> if (d.id.startsWith("movement.")) "移动与位置" else "角色交互"
            "config" -> "角色设置"
            "time" -> "时间与计时"
            "environment" -> "系统环境"
            "food" -> "食物交互"
            "animation" -> "动画与碎碎念"
            "object" -> "食物生命周期"
            "preview" -> "预览生命周期"
            else -> "角色生命周期"
        }
        fun variableGroup(d: Capability, scope: String): String = when {
            d.category == "input" || d.id=="self.dragging" -> "玩家交互"
            d.id=="self.config.alpha" || d.id=="self.facing" -> ownPropertyGroup(scope)
            d.id=="self.animation" -> "动画与碎碎念"
            d.category == "time" -> "时间与计时"
            d.category == "environment" -> "系统环境"
            d.switchValue || d.id.startsWith("self.config.") || d.id.startsWith("self.bounds.") -> ownSettingGroup(scope)
            d.id in setOf("self.foodLureActive", "self.forageTravelActive", "self.forageAvailable", "self.foodCount", "self.foragePath") -> "食物交互"
            d.id == "self.roleCount" -> "角色交互"
            d.id in setOf("self.x","self.y","self.xRatio","self.yRatio","self.vx","self.vy","self.speed","self.relativeVx","self.relativeVy","self.facing","self.snapSide","self.climbSide","self.gravitySide","self.target","self.targetDistance","self.targetMoving") || d.id.startsWith("self.edge") -> "移动与位置"
            d.type == "boolean" && d.scopes == listOf("role") -> "角色状态"
            else -> ownPropertyGroup(scope)
        }
        fun actionGroup(d: Capability, scope: String): String = when (d.id) {
            "animation.set", "thinking.set", "animation.reselect" -> "动画与碎碎念"
            "movement.forage", "movement.forageStop", "food.forageAbandon", "facing.food" -> "食物交互"
            "role.freeze","role.returnHome","menu.open" -> "角色操作"
            else -> when (d.category) {
                "physics", "movement", "velocity" -> "移动与物理"
                "food" -> "食物交互"
                "size", "facing", "property" -> ownPropertyGroup(scope)
                "vibration" -> "反馈"
                "variable" -> "自定义变量"
                "config" -> ownSettingGroup(scope)
                "time" -> "时间与计时"
                else -> "角色操作"
            }
        }
        // Legacy IDs remain executable, but duplicate and internal entries are not
        // repeated in the ordinary authoring catalog.
        val hiddenVariables = setOf("self.previewSource","self.relativeVx","self.relativeVy","self.edgeLeft","self.edgeRight","self.edgeTop","self.edgeBottom","self.config.scale","self.targetDistance","self.config.forageEnabled","self.timers","self.appPackage","self.appName","self.timeMinute","self")
        fun variableName(d: Capability): String = d.name.substringBefore("（")
        fun variableUnit(id: String): String = when {
            id in setOf("self.vx","self.vy","self.speed") || id.endsWith(".vx") || id.endsWith(".vy") -> "px/s"
            id.endsWith(".viewWidth") || id.endsWith(".viewHeight") || id.endsWith(".x") || id.endsWith(".y") -> "px"
            id.endsWith(".alpha") -> "%"
            id in setOf("self.xRatio","self.yRatio","self.config.leapProbability") -> "%"
            id == "self.relativeVx" -> "rw/s"
            id == "self.relativeVy" -> "rh/s"
            id in setOf("self.edgeLeft","self.edgeRight","self.edgeTop","self.edgeBottom") -> "rw"
            id.startsWith("self.edge") || id in setOf("self.x","self.y","self.viewWidth","self.viewHeight") || id.endsWith(".distancePx") -> "px"
            id in setOf("self.holdSeconds","self.sinceInteraction","self.sinceAppeared","self.appSeconds") -> "s"
            id in setOf("self.battery","self.config.alpha", "self.config.thinkingAlpha") -> "%"
            id == "self.config.maxSpeed" -> "px/s"
            id == "self.config.snapThreshold" -> "px"
            id == "self.config.gravity" -> "px/s²"
            id.startsWith("self.config.") && (id.contains("Time") || id.contains("Period") || id.contains("Empty")) -> "s"
            else -> ""
        }
        fun unitAlternatives(id: String): List<String> = when (id) {
            "self.vx","self.relativeVx" -> listOf("self.vx","self.relativeVx")
            "self.vy","self.relativeVy" -> listOf("self.vy","self.relativeVy")
            "self.edgeLeft","self.edgeLeftPx" -> listOf("self.edgeLeftPx","self.edgeLeft")
            "self.edgeRight","self.edgeRightPx" -> listOf("self.edgeRightPx","self.edgeRight")
            "self.edgeTop","self.edgeTopPx" -> listOf("self.edgeTopPx","self.edgeTop")
            "self.edgeBottom","self.edgeBottomPx" -> listOf("self.edgeBottomPx","self.edgeBottom")
            else -> listOf(id)
        }
        fun captureFields(event: String): List<Parameter> {
            val fields = eventDefinitions[event]?.parameters.orEmpty()
            val keys = when (event) {
                "input.dragEnd" -> setOf("vx","vy","snapSide")
                "input.holdReleased" -> setOf("seconds")
                "physics.bounce" -> setOf("side","speed")
                "physics.throwEnded" -> setOf("landingSide")
                "food.consumed", "food.unreachable" -> setOf("food","food.art","food.definitionId","food.mode","food.packName")
                "movement.targetReached","movement.targetLost" -> setOf("target")
                "config.changed" -> setOf("oldValue","newValue")
                "environment.appChanged" -> setOf("oldPackage","package")
                "environment.batteryChanged" -> setOf("battery")
                else -> emptySet()
            }
            return fields.filter { it.id in keys }
        }

        fun booleanValueLabel(id: String, value: Boolean): String =
            if (variableDefinitions[id.removeSurrounding("[", "]")]?.switchValue == true) {
                if (value) "开" else "关"
            } else if (value) "是" else "否"

        val presentationActions = setOf("animation.set", "thinking.set")
        // These state-owned actions suspend capabilities, never write settings.
        val restrictionActions = setOf("food.forageSuppress", "food.refreshSuppress")
        val resourceLabels = linkedMapOf("animation" to "动画", "thinking" to "碎碎念",
            "system:size" to "角色大小", "system:velocity" to "移动速度", "system:facing" to "朝向")
        fun resource(action: JSONObject): String? = when (action.optString("type")) {
            "animation.set" -> "animation"
            "thinking.set" -> "thinking"
            "size.add", "size.subtract", "size.set", "size.multiply", "size.reset" -> "system:size"
            "velocity.set" -> "system:velocity"
            "facing.food", "facing.target", "facing.randomize", "facing.reverse", "facing.set" -> "system:facing"
            "movement.approach", "movement.retreat", "movement.targetStop", "movement.position", "movement.stop", "movement.forage", "movement.forageStop", "physics.leapTo", "physics.leap" -> "system:velocity"
            "config.set" -> "setting:" + action.optString("setting")
            "variable.set", "variable.clear" -> "variable:" + action.optString("variable").removePrefix("self.vars.")
            else -> null
        }
        /** Authoring diagnostics only; no runtime state or execution. */
        fun inspectFunction(fn: JSONObject, variables: JSONObject?): List<String> {
            if (FoodLifecycle.isLifecycle(fn)) {
                return listOf(FoodLifecycle.CREATED, FoodLifecycle.EATEN).flatMap { event ->
                    val stage = FoodLifecycle.stageOrNull(fn, event)
                    if (stage == null) listOf("缺少"+FoodLifecycle.stageLabel(event)) else {
                        val probe = JSONObject().put("scope", if (event == FoodLifecycle.EATEN) "role" else "food")
                            .put("foodEffect", event == FoodLifecycle.EATEN).put("conditions", FoodLifecycle.event(event))
                            .put("actions", stage.optJSONArray("actions") ?: JSONArray())
                        inspectFunction(probe, variables).filterNot { it == "未配置行为" }
                    }
                }.distinct()
            }
            val issues = mutableListOf<String>()
            val scope = fn.optString("scope", "role")
            val registry = EngineRegistry()
            eventDefinitions.values.filter { scope in it.scopes || (fn.optBoolean("foodEffect") && it.id == FoodLifecycle.EATEN) }.forEach { registry.event(it.id) }
            variableDefinitions.values.filter { scope in it.scopes }.forEach { registry.variable(it.id) { null } }
            variables?.keys()?.forEach { id -> registry.userVariable("self.vars.$id", id) { null } }
            if (scope == "role") { registry.bindFoodQuery { emptyList() }; registry.bindRoleQuery { emptyList() } }
            val condition = fn.optJSONObject("conditions")
            if (condition == null || !ConditionEvaluator.valid(condition, registry)) issues.add("条件结构或引用不受支持")
            if (fn.has("continuation") && fn.optJSONObject("continuation")?.let { ConditionEvaluator.valid(it, registry) } != true) issues.add("持续动画条件不受支持")
            val actions = fn.optJSONArray("actions")
            if (RoleSettingCapabilities.hasInitialization(condition) && ActionTree.leaves(actions).any { it.optString("type") !in RoleSettingCapabilities.initializationActions }) issues.add("实例初始化仅支持修改角色设置和大小")
            if (actions == null || actions.length() == 0) issues.add("未配置行为")
            if(actions!=null && !ActionTree.valid(actions, { action, _ ->
                val def=actionDefinitions[action.optString("type")]
                if(def==null || scope !in def.scopes) { issues.add("行为不适用于当前对象"); false }
                else {
                    val absent=def.parameters.filter { it.required && (!action.has(it.id) || action.isNull(it.id)) }
                    if(absent.isNotEmpty()) issues.add("${def.name}：缺少 "+absent.joinToString("、") { parameterLabel(it.id) })
                    val missingVariable=action.optString("type") in setOf("variable.set","variable.clear") &&
                        variables?.has(action.optString("variable").removePrefix("self.vars."))!=true
                    if(missingVariable) issues.add("${def.name}：变量不存在")
                    absent.isEmpty() && !missingVariable
                }
            }, { guard, locals -> ConditionEvaluator.valid(guard,registry,locals).also { if(!it) issues.add("行为执行条件不受支持") } },
                condition?.let(ConditionEvaluator::queryOutputs).orEmpty())) {
                if(issues.isEmpty()) issues.add("行为组合结构无效")
            }
            return issues
        }

        fun help(id: String): String {
            if (id.startsWith("self.config.")) RoleSettingCapabilities.help(id.removePrefix("self.config."))?.let { return it }
            return helpCore(id)
        }
        private fun helpCore(id: String): String = when (id) {
            "role.nearEntered" -> "其他角色进入设定距离范围时触发，可保存本次遇到的角色。"
            "role.nearLeft" -> "其他角色离开设定距离范围时触发。"
            "physics.edgeEntered" -> "角色进入指定活动边缘的距离范围时触发。"
            "physics.edgeLeft" -> "角色离开指定活动边缘的距离范围时触发。"
            "movement.position" -> "向活动范围内指定位置移动。横向和纵向位置均以活动范围的百分比表示；无法到达时停止。"
            "input.clicks" -> "连续点击同一角色，达到指定点击次数时匹配。一次连击按最终次数判断。"
            "input.holdReached" -> "持续按住角色，达到指定时长时触发。"
            "input.holdReleased" -> "持续按住角色达到指定时长后，在松手时触发。拖动不属于长按。"
            "timer.ended" -> "指定名称的倒计时归零时触发一次。"
            "timer.start" -> "开始指定名称的倒计时，时长以秒为单位。再次开始同名倒计时会重新计时。"
            "menu.open" -> "打开当前角色的菜单。"
            "role.instanceCreated" -> "每个角色首次创建时执行一次，用于设置初始大小和角色设置。"
            "config.changed" -> "指定角色设置的值发生变化时触发，可按修改前后的值筛选。"
            "config.set" -> "修改当前角色的设置，修改结果同步至设置页。"
            "self.name" -> "当前角色的名称，可由玩家单独修改。"
            "self.foodName" -> "当前食物的名称。"
            "food.name.set" -> "为当前食物设置名称。"
            "self.packName" -> "当前角色使用的素材包名称。"
            "self.targetMoving" -> "角色当前是否正在向目标靠近或远离。"
            "facing.target" -> "根据目标对象所在的位置调整角色朝向。"
            "movement.approach" -> "向目标对象靠近，直到达到设定间距；间距指双方之间的距离。"
            "movement.retreat" -> "远离目标对象，直到达到设定间距；间距指双方之间的距离。"
            "movement.targetStop" -> "结束当前靠近或远离目标的移动。"
            "physics.leapTo" -> "向目标对象附近可以落脚的边缘飞跃。"
            "input.doubleTap" -> "连续点击角色两次时触发。"
            "input.tap" -> "在预览中单击角色时触发。"
            "menu.actionSelected" -> "玩家选择角色菜单中的动作时触发，可根据所选动作区分反应。"
            "input.dragStart" -> "开始拖动角色时触发。"
            "input.dragEnd" -> "松开正在拖动的角色时触发，可读取松手速度和可吸附边缘。"
            "state.scan" -> "持续检查条件，在条件从不满足变为满足时执行；显式使用持续检查事件时可重复执行。"
            "animation.selection" -> "角色需要选择下一段动画时触发。"
            "physics.rollEntered" -> "角色开始抛掷或进入翻滚时触发。"
            "role.initialized" -> "角色本次出现并开始活动时触发。"
            "role.reset" -> "角色归位时触发。"
            "state.resume" -> "角色恢复常规活动时触发。"
            "config.movementChanged" -> "角色移动相关设置发生变化时触发。"
            "food.consumed" -> "角色吃到食物时触发。连续添加「设置动画」可依次播放进食和后续反应，同一行为里的多个动画则随机选一段。"
            "food.lureLost" -> "正在吸引角色或角色正在前往的食物目标消失、失效或结束吸引时触发。"
            "food.unreachable" -> "角色到达距离当前食物最近的位置后，持续够不着食物达到设定时长时触发一次。"
            "food.forageAbandon" -> "放弃当前觅食目标。在该食物位置改变前，不再主动前往该食物。"
            "food.forageSuppress" -> "条件满足期间禁用自动觅食，不修改自动觅食开关。"
            "food.refreshSuppress" -> "条件满足期间停止自动刷新食物，不修改投食开关。已有食物和主动投食不受影响。"
            "food.forageRequested" -> "角色准备寻找觅食目标时触发。"
            "physics.throwEnded" -> "本次抛掷结束时触发。若在活动边缘结束，可读取对应边缘。"
            "physics.bounce" -> "角色在边界发生反弹时触发，可读取反弹边缘和速度。"
            "physics.snapEntered" -> "角色进入吸附状态时触发。"
            "physics.leapStarted" -> "角色开始飞跃时触发。"
            "food.forageStarted" -> "角色开始向觅食目标移动时触发。"
            "food.lureStarted" -> "食物开始吸引角色时触发。"
            "physics.leapLanded" -> "角色飞跃到达目标边缘时触发。"
            "object.created" -> "食物出现时触发。"
            "food.eaten" -> "当前食物被角色吃掉时触发，行为由吃掉该食物的角色执行。"
            "preview.started" -> "角色开始预览时触发。"
            "self.scale" -> "角色当前的大小倍率，1 为原始大小。"
            "self.climbing" -> "角色当前是否正在攀岩。"
            "self.speed" -> "角色当前的移动快慢，综合横向和纵向速度计算，单位为像素每秒。"
            "self.vy" -> "纵向速度，单位为像素每秒。负值向上，正值向下。"
            "self.bounds.scaleMax" -> "角色大小设置中的最大倍率。"
            "self.visible" -> "角色当前是否可见。"
            "self.config.autoForage" -> "角色设置中是否开启了自动觅食。"
            "self.relativeVx" -> "横向速度，以每秒移动的角色显示宽度数表示。负值向左，正值向右。"
            "self.idle" -> "角色未吸附，未被拖动、抛掷或飞跃，且没有正在进行的食物吸引或觅食表现。待机时仍可移动。"
            "self.interactionReady" -> "角色未被拖动、抛掷或飞跃，可以接受一般互动。"
            "self.snapIdle" -> "角色吸附在活动边缘，且未被拖动、抛掷、飞跃或食物吸引。"
            "self.foragePath" -> "当前角色设置中的觅食路径。\n\n设置路径：主设置 › 觅食 › 觅食路径"
            "self.config.forageEnabled" -> "角色当前的设置是否允许自动觅食。"
            "self.vx" -> "横向速度，单位为像素每秒。负值向左，正值向右。"
            "self.viewWidth" -> "角色当前的显示宽度，单位为像素。"
            "self.foodLureActive" -> "角色当前是否受到食物吸引。"
            "self.forageTravelActive" -> "角色当前是否正在向觅食目标移动。"
            "self.forageAvailable" -> "当前是否存在角色可以前往觅食的食物。"
            "self.config.leapEnabled" -> "角色设置中是否开启了飞跃。"
            "self.config.leapProbability" -> "角色设置中的飞跃触发概率。"
            "self.snapped" -> "角色当前是否吸附在活动边缘。"
            "self.dragging" -> "角色当前是否正在被拖动。"
            "self.throwing" -> "角色当前是否处于抛掷状态。"
            "self.flying" -> "角色当前是否处于飞跃状态。"
            "self.config.moveEnabled" -> "角色设置中是否开启了移动功能。"
            "self.config.throwEnabled" -> "角色设置中是否开启了抛掷。"
            "self.config.throwCoeff" -> "角色设置中的抛掷速度系数。"
            "self.config.wallClimb" -> "角色设置中是否开启了攀岩。"
            "self.config.bounceVibrate" -> "角色设置中是否开启了边界反弹振动。"
            "self" -> "当前食物对象，可用于引用自身。"
            "self.previewStyle", "self.previewSource" -> "当前首页角色卡片的展示方式：普通、静止或已召唤。"
            "self.previewPatEnabled" -> "当前预览是否允许点击互动。"
            "physics.detach" -> "让角色退出吸附状态。"
            "physics.climbExit" -> "结束当前攀爬状态。"
            "physics.leapStop" -> "停止当前飞跃。"
            "movement.forageStop" -> "停止当前觅食移动。"
            "movement.drag" -> "设置角色的拖动状态。"
            "size.subtract" -> "从当前大小倍率中减去指定数值，受大小下限限制。"
            "size.set" -> "将角色大小调整为指定倍率，受大小阈值限制。"
            "size.reset" -> "将角色恢复为软件设定的默认大小倍率。"
            "facing.reverse" -> "反转角色当前朝向。"
            "size.add" -> "在当前大小倍率上增加指定数值，受角色大小设置约束。"
            "size.multiply" -> "将当前大小乘以指定倍率，结果受角色大小设置约束。"
            "size.modify" -> "调整角色大小，可设置固定倍率、增加、减少、按倍率缩放或恢复默认值。结果受大小上下限约束。"
            "facing.modify" -> "设置角色朝左、朝右、随机、反转或朝向指定对象。"
            "facing.set" -> "将角色朝向设置为指定方向。"
            "food.lure.start" -> "让指定食物吸引角色。"
            "movement.forage" -> "让角色向指定食物移动。"
            "physics.leap" -> "向指定边缘或随机其他边缘飞跃，受攀岩与飞跃设置限制。"
            "food.lure.stop" -> "结束当前食物吸引，并恢复常规活动。"
            "facing.food" -> "根据提供的食物位置调整角色朝向。"
            "animation.set" -> "从所选动画中选择播放，可设置是否打断当前动画和避免重复。"
            "thinking.set" -> "设置碎碎念内容和播放策略，支持轮播、持续或不播放。"
            "physics.attach" -> "让角色吸附到指定边缘。选择最近可吸附边时，从角色设置允许吸附的边缘中选择最近位置。"
            "physics.throw" -> "根据指定速度及系数启动抛掷。"
            "physics.roll" -> "让角色进入翻滚状态。"
            "animation.reselect" -> "重新选择角色接下来播放的动画。"
            "velocity.set" -> "设置角色的横向和纵向速度。"
            "physics.climb" -> "让角色在指定边缘进入攀爬状态。"
            "facing.randomize" -> "随机选择角色朝向。"
            "vibration.play" -> "触发指定时长的振动。"
            "vibration.bounce" -> "根据提供的反弹速度触发振动反馈。"
            "food.consume" -> "消耗指定食物对象。"
            "variable.set" -> "修改自定义变量的值，可直接设置或通过数值运算修改。"
            "variable.clear" -> "清除当前实例中指定变量的记录。"
            "event.mode" -> "本次菜单操作选择的动作。"
            "event.food" -> "本次事件涉及的食物对象。"
            "event.relativeX" -> "事件中食物相对于角色的横向位置。"
            "event.relativeY" -> "事件中食物相对于角色的纵向位置。"
            "event.foodOwner.config.feedGrowEnabled" -> "食物所属角色的投食成长开关。"
            "event.foodOwner.config.feedGrowFactor" -> "食物所属角色设置的投食成长倍率。"
            "event.canSnap" -> "本次拖动结束时是否具备吸附条件。"
            "event.snapSide" -> "本次拖动结束时可吸附的边缘。"
            "event.vx" -> "本次拖动释放时的横向速度。"
            "event.vy" -> "本次拖动释放时的纵向速度。"
            "event.landingSide" -> "本次抛掷结束时所在的活动边缘。"
            "event.side" -> "本次反弹发生的边缘。"
            "event.speed" -> "本次反弹的速度。"
            "event.role" -> "本次相遇或离开的具体角色，可直接作为行为目标。"
            "event.role.name" -> "本次互动角色的实例名称，默认使用素材包名称。"
            "event.role.packName" -> "本次互动角色使用的素材包名称。"
            "event.role.distance" -> "两者显示边界之间的距离，以自身角色宽度为单位。"
            "event.food.name" -> "本次吃到的食物名称。"
            "event.food.art" -> "本次食物外观"
            "event.food.definitionId" -> "食物功能 ID"
            "event.food.mode" -> "食物动画"
            "event.food.packName" -> "食物素材包"
            "event.food.ownerName" -> "本次吃到的食物所属角色的名称。"
            "property.name" -> "对象的名称，可用于筛选目标。"
            "property.packName" -> "角色使用的素材包名称。"
            "property.scale" -> "角色当前大小倍率。"
            "property.object" -> "查询得到的对象本身。"
            "property.x" -> "对象的横向坐标，单位为像素。"
            "property.y" -> "对象的纵向坐标，单位为像素。"
            "property.relativeX" -> "对象相对于角色的横向位置。"
            "property.relativeY" -> "对象相对于角色的纵向位置。"
            "property.held" -> "食物当前是否被拖动或持有。"
            "property.distance" -> "对象与当前角色之间的距离，按所选对象和距离单位计算。"
            "time.minute" -> "手机时间到达指定时刻时触发，可指定星期。"
            "time.dateChanged" -> "手机日期发生变化时触发。"
            "environment.appEntered" -> "切换到指定前台应用时触发，需要开启无障碍服务。"
            "environment.appLeft" -> "离开指定前台应用时触发，需要开启无障碍服务。"
            "environment.appChanged" -> "手机前台应用发生切换时触发，需要开启无障碍服务。"
            "environment.keyboardShown" -> "输入法弹出时触发。"
            "environment.keyboardHidden" -> "输入法收起时触发。"
            "environment.orientationChanged" -> "屏幕方向发生变化时触发。"
            "environment.screenOn" -> "手机亮屏时触发。"
            "environment.screenOff" -> "手机熄屏时触发。"
            "environment.chargingStarted" -> "手机开始充电时触发。"
            "environment.chargingStopped" -> "手机停止充电时触发。"
            "environment.batteryChanged" -> "手机剩余电量发生变化时触发。"
            "physics.snapExited" -> "角色脱离吸附边缘时触发。"
            "physics.climbStarted" -> "角色开始沿边缘攀爬时触发。"
            "physics.climbEnded" -> "角色结束攀爬时触发。"
            "movement.targetReached" -> "向目标移动时，达到设定间距后触发。"
            "movement.targetLost" -> "移动目标失去或不可用时触发。"
            "self.pressed" -> "角色是否正被按住，且尚未开始拖动。"
            "self.holdSeconds" -> "本次持续按住角色的时间，单位为秒。"
            "self.sinceInteraction" -> "距离上一次与角色互动经过的时间，单位为秒。"
            "self.sinceAppeared" -> "角色从本次出现至今经过的时间，单位为秒。"
            "self.timeMinute" -> "手机当前时间，可按时、分设置比较值。"
            "self.weekday" -> "手机当前日期对应的星期。"
            "self.date" -> "手机当前日期。"
            "self.timers" -> "当前角色的倒计时，可按名称查看状态和剩余时间。"
            "self.appPackage" -> "当前前台应用的包名，需要开启无障碍服务。"
            "self.appName" -> "当前前台应用的名称，需要开启无障碍服务。"
            "self.appSeconds" -> "停留在当前前台应用的时间，单位为秒，需要开启无障碍服务。"
            "self.keyboard" -> "输入法当前是否弹出。"
            "self.orientation" -> "手机当前的屏幕方向。"
            "self.screenOn" -> "手机当前是否亮屏。"
            "self.battery" -> "手机剩余电量，以百分比表示。"
            "self.charging" -> "手机当前是否正在充电。"
            "self.darkMode" -> "手机系统当前是否开启深色模式。"
            "self.x" -> "角色当前的横向坐标，单位为像素。"
            "self.y" -> "角色当前的纵向坐标，单位为像素。"
            "self.xRatio" -> "角色在横向活动范围内的位置，0% 为最左侧，100% 为最右侧。"
            "self.yRatio" -> "角色在纵向活动范围内的位置，0% 为最上方，100% 为最下方。"
            "self.facing" -> "角色当前面向的方向。"
            "self.snapSide" -> "角色当前吸附的活动边缘。"
            "self.climbSide" -> "角色当前攀爬的活动边缘。"
            "self.gravitySide" -> "当前重力作用的方向。"
            "self.edgeLeft" -> "角色与左侧活动边缘的间距，单位为角色显示宽度。"
            "self.edgeRight" -> "角色与右侧活动边缘的间距，单位为角色显示宽度。"
            "self.edgeTop" -> "角色与上侧活动边缘的间距，单位为角色显示宽度。"
            "self.edgeBottom" -> "角色与下侧活动边缘的间距，单位为角色显示宽度。"
            "self.animation" -> "角色当前播放的动画。"
            "self.target" -> "角色当前的移动目标，可以读取对象属性或将其作为行为目标。"
            "self.targetDistance" -> "角色与当前移动目标的距离。"
            "self.roleCount" -> "当前其他可见角色的数量。"
            "self.foodCount" -> "当前可见食物的数量。"
            "self.relativeVy" -> "纵向速度，以每秒移动的角色显示高度数表示。负值向上，正值向下。"
            "self.edgeLeftPx" -> "角色与左侧活动边缘的间距，单位为像素。"
            "self.edgeRightPx" -> "角色与右侧活动边缘的间距，单位为像素。"
            "self.edgeTopPx" -> "角色与上侧活动边缘的间距，单位为像素。"
            "self.edgeBottomPx" -> "角色与下侧活动边缘的间距，单位为像素。"
            "self.viewHeight" -> "角色当前的显示高度，单位为像素。"
            "timer.stop" -> "结束指定倒计时并清零剩余时间。"
            "timer.pause" -> "暂停指定倒计时，保留剩余时间。"
            "timer.resume" -> "继续已暂停的倒计时，从剩余时间开始计时。"
            "role.freeze" -> "将角色当前画面保存为定格画面。"
            "role.returnHome" -> "让角色回到设置中的召唤位置。"
            "movement.stop" -> "结束当前目标移动和觅食移动，并在可自由活动时停下。"
            "food.create" -> "投放当前角色的食物。"
            "leap.modify" -> "向随机其他边缘、指定边缘或对象附近的边缘飞跃。"
            "property.ownerName" -> "该食物所属角色的名称。"
            "property.viewWidth" -> "对象当前的显示宽度，单位为像素。"
            "property.viewHeight" -> "对象当前的显示高度，单位为像素。"
            "property.distancePx" -> "对象与当前角色之间的间距，单位为像素。"
            "property.alpha" -> "对象当前的透明度，以百分比表示。"
            "property.vx" -> "对象当前的横向速度，单位为像素每秒。负值向左，正值向右。"
            "property.vy" -> "对象当前的纵向速度，单位为像素每秒。负值向上，正值向下。"
            "property.facing" -> "对象当前面向的方向。"
            "property.snapped" -> "对象当前是否吸附在活动边缘。"
            "property.dragging" -> "对象当前是否正在被拖动。"
            "property.throwing" -> "对象当前是否处于抛掷状态。"
            "property.flying" -> "对象当前是否处于飞跃状态。"
            "property.climbing" -> "对象当前是否正在攀岩。"
            "property.inActivityRange" -> "对象是否位于当前角色的活动范围内。"
            "property.routeDistance" -> "沿活动边缘到达食物的路径距离。"
            "event.seconds" -> "本次长按持续的时间，单位为秒。"
            "event.count" -> "本次连续点击角色的次数。"
            "event.minute" -> "本次事件发生时的手机时间。"
            "event.weekday" -> "本次事件发生时的星期。"
            "event.timer" -> "本次结束的倒计时名称。"
            "event.package" -> "本次切换后前台应用的包名。"
            "event.oldPackage" -> "本次切换前前台应用的包名。"
            "event.orientation" -> "本次变化后的屏幕方向。"
            "event.battery" -> "本次变化后的剩余电量百分比。"
            "event.setting" -> "本次发生变化的角色设置。"
            "event.oldValue" -> "本次角色设置修改前的值。"
            "event.newValue" -> "本次角色设置修改后的值。"
            "event.target" -> "本次到达或失去的移动目标。"
            "event.target.name" -> "本次移动目标的名称。"
            "event.target.packName" -> "本次目标角色使用的素材包名称。"
            "event.target.distance" -> "本次事件中角色与移动目标之间的距离。"
            "event.role.scale" -> "本次互动角色的大小倍率。"
            "event.role.viewWidth" -> "本次互动角色的显示宽度，单位为像素。"
            "event.role.snapped" -> "本次互动角色的吸附状态。"
            "event.role.dragging" -> "本次互动角色的拖动状态。"
            "event.role.throwing" -> "本次互动角色的抛掷状态。"
            "event.role.flying" -> "本次互动角色的飞跃状态。"
            "event.role.climbing" -> "本次互动角色的攀岩状态。"
            "event.role.relativeX" -> "本次互动角色相对于当前角色的横向位置。"
            "event.role.relativeY" -> "本次互动角色相对于当前角色的纵向位置。"
            "event.range" -> "本次角色距离事件使用的判断范围。"
            "event.edge" -> "本次距离事件对应的活动边缘。"
            "event.threshold" -> "本次边缘距离事件使用的距离阈值。"
            "event.unit" -> "本次边缘距离事件使用的距离单位。"
            else -> "暂无说明。"
        }

        fun choiceLabel(id: String): String = when(id) {
            "cycle" -> "轮播"; "hold" -> "持续"; "off" -> "不播放"
            "randomOtherWall" -> "随机其他边缘"; "food" -> "食物"
            else -> id
        }
        fun parameterLabel(id: String): String = when(id) {
            "food.art" -> "食物外观"
            "food.definitionId" -> "食物功能 ID"
            "food.packName" -> "食物素材包"
            "food.mode" -> "食物动画"
            "role" -> "本次互动角色"; "role.name" -> "对方角色名称"; "role.packName" -> "对方素材包名称"; "role.scale" -> "对方大小"; "role.distance" -> "对方距离（角色宽度）"; "role.viewWidth" -> "对方显示宽度"; "role.snapped" -> "对方吸附状态"; "role.dragging" -> "对方拖动状态"; "role.throwing" -> "对方抛掷状态"; "role.flying" -> "对方飞跃状态"; "role.climbing" -> "对方攀岩状态"; "role.relativeX" -> "对方相对横向位置"; "role.relativeY" -> "对方相对纵向位置"; "range" -> "互动范围（角色宽度）"; "food.name" -> "食物名称"; "food.ownerName" -> "食物所属角色名称"; "name" -> "名称"; "ownerName" -> "所属角色名称"; "packName" -> "素材包名称"; "scale" -> "大小"; "viewWidth" -> "显示宽度"; "distance" -> "间距（角色宽度）"; "snapped" -> "吸附状态"; "dragging" -> "拖动状态"; "throwing" -> "抛掷状态"; "flying" -> "飞跃状态"; "climbing" -> "攀岩状态";
            "mode" -> "所选动画"; "modes" -> "动画"; "interrupt" -> "打断当前动画"; "avoidCurrent" -> "避免重复当前动画"
            "policy" -> "播放策略"; "pool" -> "碎碎念"; "target" -> "目标"; "side" -> "边缘"
            "vx" -> "横向速度"; "vy" -> "纵向速度"; "coefficient" -> "系数"; "x" -> "横向位置或速度"; "y" -> "纵向位置或速度"
            "value" -> "值"; "limit" -> "上限"; "enabled" -> "启用"; "speed" -> "速度"
            "canSnap" -> "可以吸附"; "snapSide" -> "吸附边缘"; "landingSide" -> "落地边缘"; "relativeX" -> "相对横向位置"; "relativeY" -> "相对纵向位置"; "food" -> "食物"; "foodOwner.config.feedGrowEnabled" -> "食物所属角色的投食放大开关"; "foodOwner.config.feedGrowFactor" -> "食物所属角色的投食放大倍率"
            "edge" -> "活动边缘"; "threshold" -> "距离"
            "target.name" -> "目标名称"; "target.packName" -> "目标素材包名称"; "target.distance" -> "目标距离"
            "xRatio" -> "横向位置"; "yRatio" -> "纵向位置"
            "count" -> "点击次数"; "seconds" -> "时长"; "timer" -> "倒计时名称"; "minute" -> "一天中的分钟"; "weekday" -> "星期"; "package" -> "应用包名"; "oldPackage" -> "原应用包名"; "battery" -> "电量"; "orientation" -> "屏幕方向"
            "setting" -> "设置项"; "oldValue" -> "修改前的值"; "newValue" -> "修改后的值"; "operation" -> "修改方式"
            "variable" -> "变量"; "objectType" -> "对象类型"; "resume" -> "恢复动画选择"; "duration" -> "时长"
            else -> id
        }
    
        val roleEventFields = listOf(Parameter("role", "object"), Parameter("role.name", "string"), Parameter("role.packName", "string"), Parameter("role.scale", "number"), Parameter("role.distance", "number"), Parameter("role.snapped", "boolean"), Parameter("role.dragging", "boolean"), Parameter("role.throwing", "boolean"), Parameter("role.flying", "boolean"), Parameter("role.climbing", "boolean"), Parameter("role.viewWidth", "number"), Parameter("role.relativeX", "number"), Parameter("role.relativeY", "number"), Parameter("range", "number"))
        val eventDefinitions = listOf(
            Capability("input.clicks", "点击角色", listOf("role"), "input", parameters = listOf(Parameter("count", "number"))),
            Capability("input.holdReached", "长按角色", listOf("role"), "input", parameters = listOf(Parameter("seconds", "number"))),
            Capability("input.holdReleased", "长按后松手", listOf("role"), "input", parameters = listOf(Parameter("seconds", "number"))),
            Capability("time.minute", "到达指定时间", listOf("role"), "time", parameters = listOf(Parameter("minute", "number"), Parameter("weekday", "number"))),
            Capability("time.dateChanged", "日期变化", listOf("role"), "time"),
            Capability("timer.ended", "倒计时结束", listOf("role"), "time", parameters = listOf(Parameter("timer", "string"))),
            Capability("environment.appEntered", "进入指定应用", listOf("role"), "environment", parameters = listOf(Parameter("package", "string"))),
            Capability("environment.appLeft", "离开指定应用", listOf("role"), "environment", parameters = listOf(Parameter("package", "string"))),
            Capability("environment.appChanged", "应用发生切换", listOf("role"), "environment", parameters = listOf(Parameter("oldPackage", "string"), Parameter("package", "string"))),
            Capability("environment.keyboardShown", "输入法弹出", listOf("role"), "environment"),
            Capability("environment.keyboardHidden", "输入法收起", listOf("role"), "environment"),
            Capability("environment.orientationChanged", "屏幕方向变化", listOf("role"), "environment", parameters = listOf(Parameter("orientation", "string"))),
            Capability("environment.screenOn", "手机亮屏", listOf("role"), "environment"),
            Capability("environment.screenOff", "手机熄屏", listOf("role"), "environment"),
            Capability("environment.chargingStarted", "开始充电", listOf("role"), "environment"),
            Capability("environment.chargingStopped", "停止充电", listOf("role"), "environment"),
            Capability("environment.batteryChanged", "电量变化", listOf("role"), "environment", parameters = listOf(Parameter("battery", "number"))),
            Capability("physics.edgeEntered", "靠近边缘", listOf("role"), "physics", parameters=listOf(Parameter("edge","string"),Parameter("threshold","number"),Parameter("unit","string",false))),
            Capability("physics.edgeLeft", "远离边缘", listOf("role"), "physics", parameters=listOf(Parameter("edge","string"),Parameter("threshold","number"),Parameter("unit","string",false))),
            Capability("physics.snapExited", "退出吸附", listOf("role"), "physics"),
            Capability("physics.climbStarted", "开始攀岩", listOf("role"), "physics"),
            Capability("physics.climbEnded", "结束攀岩", listOf("role"), "physics"),
            Capability("movement.targetReached", "到达目标", listOf("role"), "roleInteraction", parameters = listOf(Parameter("target", "object"),Parameter("target.name","string",false),Parameter("target.packName","string",false),Parameter("target.distance","number",false))),
            Capability("movement.targetLost", "失去目标", listOf("role"), "roleInteraction", parameters = listOf(Parameter("target", "object"),Parameter("target.name","string",false),Parameter("target.packName","string",false),Parameter("target.distance","number",false))),
            Capability("role.instanceCreated", "首次创建角色时", listOf("role"), "role"),
            Capability("config.changed", "角色设置变化", listOf("role"), "config", parameters = listOf(Parameter("setting", "string"), Parameter("oldValue", "value"), Parameter("newValue", "value"))),
            Capability("role.observed","围观伙伴",listOf("role"),"roleInteraction",parameters=roleEventFields+Parameter("action","string")),
            Capability("role.meet","短暂相聚",listOf("role"),"roleInteraction",parameters=roleEventFields+Parameter("position","string")),
            Capability("role.stroll","结伴散步",listOf("role"),"roleInteraction",parameters=roleEventFields+Parameter("position","string")),
            Capability("role.nearEntered", "遇到角色", listOf("role"), "roleInteraction", parameters = roleEventFields),
            Capability("role.nearLeft", "角色离开", listOf("role"), "roleInteraction", parameters = roleEventFields),
            Capability("input.doubleTap", "双击", listOf("role"), "input", "", listOf()),
            Capability("menu.actionSelected", "选择菜单动作", listOf("role"), "menu", "", listOf(Parameter("mode", "string", true, listOf(), null))),
            Capability("input.dragStart", "开始拖动", listOf("role"), "input", "", listOf()),
            Capability("state.scan", "持续检查条件", listOf("role"), "state", "", listOf(), dispatchPolicy = "scan"),
            Capability("animation.selection", "选择下一段动画", listOf("role", "preview"), "animation", "", listOf(), dispatchPolicy = "selection"),
            Capability("physics.rollEntered", "开始抛掷", listOf("role"), "physics", "", listOf(), dispatchPolicy = "refresh"),
            Capability("role.initialized", "角色出现时", listOf("role"), "role", "", listOf(), dispatchPolicy = "refresh"),
            Capability("role.reset", "角色归位时", listOf("role"), "role", "", listOf(), dispatchPolicy = "refresh"),
            Capability("state.resume", "恢复活动时", listOf("role"), "state", "", listOf(), dispatchPolicy = "refresh"),
            Capability("config.movementChanged", "移动设置变化", listOf("role"), "config", "", listOf(), dispatchPolicy = "refresh"),
            Capability("food.consumed", "吃到食物", listOf("role"), "food", "", listOf(Parameter("food", "object", true, listOf(), null), Parameter("food.name", "string", false), Parameter("food.art","string",false),Parameter("food.definitionId","string",false),Parameter("food.mode","string",false),Parameter("food.packName","string",false),Parameter("food.ownerName", "string", false), Parameter("relativeX", "number", true, listOf(), null), Parameter("relativeY", "number", true, listOf(), null), Parameter("foodOwner.config.feedGrowEnabled", "boolean", true, listOf(), null), Parameter("foodOwner.config.feedGrowFactor", "number", true, listOf(), null))),
            Capability("food.lureLost", "失去食物吸引", listOf("role"), "food", "", listOf()),
            Capability("food.forageRequested", "尝试寻找食物", listOf("role"), "food", "", listOf(), dispatchPolicy = "refresh"),
            Capability("input.dragEnd", "结束拖动", listOf("role"), "input", "", listOf(Parameter("canSnap", "boolean", true, listOf(), null), Parameter("snapSide", "edge", false, listOf(), null), Parameter("vx", "number", true, listOf(), null), Parameter("vy", "number", true, listOf(), null))),
            Capability("physics.throwEnded", "抛掷落地", listOf("role"), "physics", "", listOf(Parameter("landingSide", "edge", false, listOf(), null))),
            Capability("physics.bounce", "边界反弹", listOf("role"), "physics", "", listOf(Parameter("side", "edge", true, listOf(), null), Parameter("speed", "number", true, listOf(), null))),
            Capability("physics.snapEntered", "进入吸附", listOf("role"), "physics", "", listOf()),
            Capability("physics.leapStarted", "开始飞跃", listOf("role"), "physics"),
            Capability("food.forageStarted", "开始觅食", listOf("role"), "food"),
            Capability("food.unreachable", "当前食物长期不可达", listOf("role"), "food", parameters = listOf(Parameter("seconds","number"), Parameter("food","object"), Parameter("food.name","string",false), Parameter("food.art","string",false),Parameter("food.definitionId","string",false),Parameter("food.mode","string",false),Parameter("food.packName","string",false),Parameter("food.ownerName","string",false))),
            Capability("food.lureStarted", "开始吸引", listOf("role"), "food"),
            Capability("physics.leapLanded", "飞跃落地", listOf("role"), "physics", "", listOf()),
            Capability("object.created", "食物出现时", listOf("food"), "object", "", listOf()),
            Capability("food.eaten", "食物被吃时", listOf("food"), "food", parameters = listOf(Parameter("role", "object"), Parameter("role.name", "string"), Parameter("role.packName", "string"), Parameter("role.scale", "number"), Parameter("food", "object", false), Parameter("food.name", "string", false), Parameter("food.art","string",false),Parameter("food.definitionId","string",false),Parameter("food.mode","string",false),Parameter("food.packName","string",false),Parameter("food.ownerName", "string", false), Parameter("relativeX", "number", false), Parameter("relativeY", "number", false), Parameter("foodOwner.config.feedGrowEnabled", "boolean"), Parameter("foodOwner.config.feedGrowFactor", "number"))),
            Capability("preview.started", "开始预览", listOf("preview"), "preview", "", listOf(), dispatchPolicy = "refresh"),
            Capability("input.tap", "单击", listOf("preview","role"), "input", "", listOf())
        ).associateBy { it.id }
        val variableDefinitions = listOf(
            Capability("self.pressed", "按住状态", listOf("role"), "input", "boolean"),
            Capability("self.holdSeconds", "按住时长", listOf("role"), "input", "number"),
            Capability("self.sinceInteraction", "未互动时长", listOf("role"), "input", "number"),
            Capability("self.sinceAppeared", "已出现时长", listOf("role"), "time", "number"),
            Capability("self.timeMinute", "当前时间", listOf("role"), "time", "number"),
            Capability("self.weekday", "星期", listOf("role"), "time", "number"),
            Capability("self.date", "当前日期", listOf("role"), "time", "string"),
            Capability("self.timers", "倒计时", listOf("role"), "time", "object"),
            Capability("self.appPackage", "当前应用包名", listOf("role"), "environment", "string"),
            Capability("self.appName", "当前应用", listOf("role"), "environment", "string"),
            Capability("self.appSeconds", "应用停留时长", listOf("role"), "environment", "number"),
            Capability("self.keyboard", "输入法状态", listOf("role"), "environment", "boolean"),
            Capability("self.orientation", "屏幕方向", listOf("role"), "environment", "string"),
            Capability("self.screenOn", "亮屏状态", listOf("role"), "environment", "boolean"),
            Capability("self.battery", "当前电量", listOf("role"), "environment", "number"),
            Capability("self.charging", "充电状态", listOf("role"), "environment", "boolean"),
            Capability("self.darkMode", "系统深色模式", listOf("role"), "environment", "boolean"),
            Capability("self.x", "横向位置", listOf("role"), "self", "number"),
            Capability("self.y", "纵向位置", listOf("role"), "self", "number"),
            Capability("self.xRatio", "横向位置比例", listOf("role"), "self", "number"),
            Capability("self.yRatio", "纵向位置比例", listOf("role"), "self", "number"),
            Capability("self.facing", "朝向", listOf("role"), "self", "string"),
            Capability("self.snapSide", "吸附边缘", listOf("role"), "self", "number"),
            Capability("self.climbSide", "攀岩边缘", listOf("role"), "self", "number"),
            Capability("self.gravitySide", "重力方向", listOf("role"), "self", "number"),
            Capability("self.edgeLeft", "距左边缘", listOf("role"), "self", "number"),
            Capability("self.edgeRight", "距右边缘", listOf("role"), "self", "number"),
            Capability("self.edgeTop", "距上边缘", listOf("role"), "self", "number"),
            Capability("self.edgeBottom", "距下边缘", listOf("role"), "self", "number"),
            Capability("self.animation", "当前动画", listOf("role"), "self", "string"),
            Capability("self.target", "当前移动目标", listOf("role"), "self", "object"),
            Capability("self.targetDistance", "当前目标距离", listOf("role"), "self", "number"),
            Capability("self.roleCount", "其他可见角色数量", listOf("role"), "self", "number"),
            Capability("self.foodCount", "可见食物数量", listOf("role"), "self", "number"),
            Capability("self.name", "角色名称", listOf("role"), "self", "string"),
            Capability("self.packName", "素材包名称", listOf("role"), "self", "string"),
            Capability("self.targetMoving", "正在向目标移动", listOf("role"), "self", "boolean"),
            Capability("self.scale", "大小", listOf("role"), "self", "number"),
            Capability("self.climbing", "攀岩状态", listOf("role"), "self", "boolean"),
            Capability("self.speed", "合速度", listOf("role"), "self", "number"),
            Capability("self.vy", "纵向速度", listOf("role"), "self", "number"),
            Capability("self.bounds.scaleMax", "大小上限", listOf("role"), "self", "number", listOf()),
            Capability("self.visible", "可见状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.relativeVx", "横向速度", listOf("role"), "self", "number", listOf()),
            Capability("self.relativeVy", "纵向速度", listOf("role"), "self", "number"),
            Capability("self.edgeLeftPx", "距左边缘", listOf("role"), "self", "number"),
            Capability("self.edgeRightPx", "距右边缘", listOf("role"), "self", "number"),
            Capability("self.edgeTopPx", "距上边缘", listOf("role"), "self", "number"),
            Capability("self.edgeBottomPx", "距下边缘", listOf("role"), "self", "number"),
            Capability("self.viewHeight", "显示高度", listOf("role"), "self", "number"),
            Capability("self.platform","运行平台",listOf("role","preview","food"),"self","string",listOf()),
            Capability("self.idle", "普通待机状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.interactionReady", "可交互状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.snapIdle", "吸附待机状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.foragePath", "觅食路径", listOf("role"), "food", "string"),
            Capability("self.config.forageEnabled", "可自动觅食", listOf("role"), "self", "boolean", listOf()),
            Capability("self.vx", "横向速度", listOf("role"), "self", "number", listOf()),
            Capability("self.viewWidth", "显示宽度", listOf("role"), "self", "number", listOf()),
            Capability("self.foodLureActive", "吸引状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.forageTravelActive", "觅食状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.forageAvailable", "存在觅食目标", listOf("role"), "self", "boolean", listOf()),
            Capability("self.snapped", "吸附状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.dragging", "拖动状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.throwing", "抛掷状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.flying", "飞跃状态", listOf("role"), "self", "boolean", listOf()),
            Capability("self.foodName", "食物名称", listOf("food"), "self", "string"),
            Capability("self", "自身", listOf("food"), "self", "object", listOf()),
            // Older 1.20 packs use this name in conditions, rules and action values.
            Capability("self.previewSource", "首页展示方式（旧版）", listOf("preview"), "self", "string"),
            Capability("self.previewStyle", "首页展示方式", listOf("preview"), "self", "string", listOf()),
            Capability("self.previewPatEnabled", "预览交互", listOf("preview"), "self", "boolean", listOf(), switchValue = true)
        ).plus(RoleSettingCapabilities.variables()).associateBy { it.id }
        val actionDefinitions = listOf(
            Capability("timer.start", "开始倒计时", listOf("role"), "time", parameters = listOf(Parameter("timer", "string"), Parameter("seconds", "number"))),
            Capability("timer.stop", "停止倒计时", listOf("role"), "time", parameters = listOf(Parameter("timer", "string"))),
            Capability("timer.pause", "暂停倒计时", listOf("role"), "time", parameters = listOf(Parameter("timer", "string"))),
            Capability("timer.resume", "恢复倒计时", listOf("role"), "time", parameters = listOf(Parameter("timer", "string"))),
            Capability("menu.open", "打开角色菜单", listOf("role"), "menu"),
            Capability("role.freeze", "生成定格画面", listOf("role"), "property"),
            Capability("role.returnHome", "角色归位", listOf("role"), "property"),
            Capability("movement.position", "移动到指定位置", listOf("role"), "movement", parameters = listOf(Parameter("xRatio","number"),Parameter("yRatio","number"),Parameter("speed","number",false,defaultValue="1"))),
            Capability("movement.stop", "停止移动", listOf("role"), "movement"),
            Capability("food.create", "投放食物", listOf("role"), "food"),
            Capability("config.set", "修改角色设置", listOf("role"), "config", parameters = listOf(Parameter("setting", "string"), Parameter("operation", "string"), Parameter("value", "value", false))),
            Capability("food.name.set", "设置食物名称", listOf("food"), "property", parameters = listOf(Parameter("name", "string"))),
            Capability("facing.target", "朝向对象", listOf("role"), "facing", parameters = listOf(Parameter("target", "object"))),
            Capability("movement.approach", "靠近对象", listOf("role"), "movement", parameters = listOf(Parameter("target", "object"), Parameter("distance", "number", false, defaultValue = "0.5"), Parameter("speed", "number", false, defaultValue = "1"))),
            Capability("movement.retreat", "远离对象", listOf("role"), "movement", parameters = listOf(Parameter("target", "object"), Parameter("distance", "number", false, defaultValue = "2"), Parameter("speed", "number", false, defaultValue = "1"))),
            Capability("movement.targetStop", "停止目标移动", listOf("role"), "movement"),
            Capability("physics.leapTo", "向对象飞跃", listOf("role"), "physics", parameters = listOf(Parameter("target", "object"))),
            Capability("physics.detach", "退出吸附", listOf("role"), "physics", "", listOf()),
            Capability("physics.climbExit", "退出攀岩", listOf("role"), "physics", "", listOf()),
            Capability("physics.leapStop", "停止飞跃", listOf("role"), "physics", "", listOf()),
            Capability("movement.forageStop", "停止觅食", listOf("role"), "movement", "", listOf()),
            Capability("food.forageAbandon", "放弃当前觅食目标", listOf("role"), "food"),
            Capability("food.forageSuppress", "禁用自动觅食", listOf("role"), "food"),
            Capability("food.refreshSuppress", "禁用食物自动刷新", listOf("role"), "food"),
            Capability("movement.drag", "拖动", listOf("role"), "movement", "", listOf(Parameter("enabled", "boolean", true, listOf(), null))),
            Capability("size.subtract", "缩小角色", listOf("role"), "size", parameters = listOf(Parameter("value", "number"))),
            Capability("size.set", "设置角色大小", listOf("role"), "size", parameters = listOf(Parameter("value", "number"))),
            Capability("size.reset", "恢复默认大小", listOf("role"), "size"),
            Capability("facing.reverse", "反转朝向", listOf("role"), "facing"),
            Capability("size.add", "增加大小", listOf("role"), "size", parameters = listOf(Parameter("value", "number"))),
            Capability("size.multiply", "按倍率缩放", listOf("role"), "size", parameters = listOf(Parameter("value", "number"))),
            Capability("facing.set", "设置朝向", listOf("role"), "facing", parameters = listOf(Parameter("direction", "enum", choices = listOf("left", "right")))),
            Capability("food.lure.start", "开始吸引", listOf("role"), "food", "", listOf(Parameter("target", "object", true, listOf(), null))),
            Capability("movement.forage", "开始觅食", listOf("role"), "movement", "", listOf(Parameter("target", "object", true, listOf(), null))),
            Capability("physics.leap", "飞跃", listOf("role"), "physics", "", listOf(Parameter("target", "enum", true, listOf("randomOtherWall","bottom","left","right","top"), null))),
            Capability("food.lure.stop", "停止吸引", listOf("role"), "food", "", listOf(Parameter("resume", "boolean", false, listOf(), "false"))),
            Capability("facing.food", "朝向食物", listOf("role"), "facing", "", listOf(Parameter("x", "number", true, listOf(), null), Parameter("y", "number", true, listOf(), null))),
            Capability("animation.set", "设置动画", listOf("role", "preview", "food"), "animation", "", listOf(Parameter("modes", "animationPool", true, listOf(), null), Parameter("interrupt", "boolean", false, listOf(), "false"), Parameter("avoidCurrent", "boolean", false, listOf(), "false"))),
            Capability("thinking.set", "设置碎碎念", listOf("role"), "thinking", "", listOf(Parameter("policy", "enum", false, listOf("cycle", "hold", "off"), "cycle"), Parameter("pool", "thinkingPool", false, listOf(), null))),
            Capability("physics.attach", "吸附", listOf("role"), "physics", "", listOf(Parameter("side", "edge", true, listOf(), "-1"))),
            Capability("physics.throw", "抛掷", listOf("role"), "physics", "", listOf(Parameter("vx", "number", true, listOf(), null), Parameter("vy", "number", true, listOf(), null), Parameter("coefficient", "number", false, listOf(), "1"))),
            Capability("physics.roll", "翻滚", listOf("role"), "physics", "", listOf()),
            Capability("animation.reselect", "重新选择动画", listOf("role"), "animation", "", listOf()),
            Capability("velocity.set", "设置速度", listOf("role"), "velocity", "", listOf(Parameter("x", "number", true, listOf(), null), Parameter("y", "number", true, listOf(), null))),
            Capability("physics.climb", "攀岩", listOf("role"), "physics", "", listOf(Parameter("side", "edge", true, listOf(), null))),
            Capability("facing.randomize", "随机朝向", listOf("role"), "facing", "", listOf()),
            Capability("vibration.play", "振动", listOf("role"), "vibration", "", listOf(Parameter("duration", "number", false, listOf(), "30"))),
            Capability("vibration.bounce", "反弹振动", listOf("role"), "vibration", "", listOf(Parameter("speed", "number", true, listOf(), null))),
            Capability("food.consume", "消耗食物", listOf("role"), "food", "", listOf(Parameter("target", "object", true, listOf(), null))),
            Capability("variable.set", "修改变量", listOf("role", "preview", "food"), "variable", "", listOf(Parameter("variable", "variable", true, listOf(), null), Parameter("value", "value", true, listOf(), null))),
            Capability("variable.clear", "清除变量", listOf("role", "preview", "food"), "variable", "", listOf(Parameter("variable", "variable", true, listOf(), null)))
        ).associateBy { it.id }
        val foodProperties = listOf(Parameter("object", "object"), Parameter("name", "string"), Parameter("ownerName", "string"), Parameter("x", "number"),
            Parameter("y", "number"), Parameter("relativeX", "number"), Parameter("relativeY", "number"),
            Parameter("held", "boolean"), Parameter("distance", "number"),
            Parameter("routeDistance", "number"), Parameter("inActivityRange", "boolean"))
        val roleProperties = listOf(Parameter("object", "object"), Parameter("name", "string"), Parameter("packName", "string"), Parameter("scale", "number"), Parameter("viewWidth", "number"), Parameter("x", "number"), Parameter("y", "number"), Parameter("relativeX", "number"), Parameter("relativeY", "number"), Parameter("distance", "number"), Parameter("snapped", "boolean"), Parameter("dragging", "boolean"), Parameter("throwing", "boolean"), Parameter("flying", "boolean"), Parameter("climbing", "boolean"), Parameter("inActivityRange", "boolean"))
        val objectProperties = (foodProperties + roleProperties).distinctBy { it.id }
        fun publicProperties(kind: String): List<Parameter> {
            val common = listOf(Parameter("distancePx","number"),Parameter("viewHeight","number"),Parameter("viewWidth","number"),Parameter("alpha","number"))
            val role = roleProperties + common + listOf(Parameter("vx","number"),Parameter("vy","number"),Parameter("facing","string"))
            val food = foodProperties + common
            val base = when(kind) {
                "role" -> role
                "food" -> food
                "target" -> role.filter { it.id in setOf("name","x","y","distancePx") }
                else -> role.filter { r -> food.any { it.id==r.id && it.type==r.type } }
            }
            return base.filter { it.id !in setOf("object","distance","routeDistance","relativeX","relativeY","inActivityRange") }.distinctBy { it.id }
        }
        val roleSelectors = mapOf<String, (List<Map<String, Any?>>) -> Map<String, Any?>?>("nearest" to { list -> list.minByOrNull { (it["distance"] as? Number)?.toDouble() ?: Double.MAX_VALUE } })
        val foodSelectors = mapOf<String, (List<Map<String, Any?>>) -> Map<String, Any?>?>(
            "nearest" to { list -> list.minByOrNull { (it["distancePx"] as? Number)?.toDouble() ?: Double.MAX_VALUE } },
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
    fun bindRoleQuery(read: () -> List<Map<String, Any?>>) { query("role", read, Catalog.roleSelectors) }
    fun supportsAction(a: JSONObject): Boolean {
        val entry = actions[a.optString("type")] ?: return false
        return entry.required.all { a.has(it) && !a.isNull(it) }
    }
    // The animation owner decides whether its current reaction chain is protected.
    internal var isPresentationProtected: (() -> Boolean)? = null
    // Engine-owned completion is independent of the authored interrupt option.
    internal var isEngineReactionActive: (() -> Boolean)? = null
    internal var playIdle: ((List<String>, JSONObject, Double) -> Boolean)? = null
    internal var animationSerial: (() -> Long)? = null
    internal var releaseAnimation: (() -> Unit)? = null
    internal var releaseThinking: (() -> Unit)? = null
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
    fun stage(name: String, value: Any?) {
        if (name.isBlank()) return
        val key = name.removePrefix("self.vars.")
        writes[key] = value
        updatedValues["self.vars.$key"] = value
    }
    fun updateSharedValue(key: String, value: Any?) {
        if (key.removePrefix("self.vars.") !in writes) updateValue(key, value)
    }
    fun applyWrites(save: (String, Any?) -> Unit) {
        val pending = writes.toMap()
        writes.clear()
        pending.forEach(save)
    }
    fun bind(key: String, value: Any?) { bindings[key] = value }
    fun query(id: String) = queries[id]
    private fun bound(key: String): Pair<Boolean, Any?> {
        val parts = key.split('.')
        if (!bindings.containsKey(parts.first())) return false to null
        var result = bindings[parts.first()]
        for (part in parts.drop(1)) {
            val obj=result as? Map<*, *> ?: return false to null
            if(!obj.containsKey(part)) return false to null
            result=obj[part]
        }
        return true to result
    }
    private fun registered(key: String): Pair<Boolean, Any?> {
        if (updatedValues.containsKey(key)) return true to updatedValues[key]
        if (values.containsKey(key)) return true to values[key]
        val prefix = (values.keys + updatedValues.keys).filter { key.startsWith("$it.") }.maxByOrNull { it.length } ?: return false to null
        var result = if (updatedValues.containsKey(prefix)) updatedValues[prefix] else values[prefix]
        for (part in key.removePrefix("$prefix.").split('.')) {
            val obj = result as? Map<*, *> ?: return false to null
            if (!obj.containsKey(part)) return false to null
            result = obj[part]
        }
        return true to result
    }
    fun value(raw: Any?): Any? = resolveValue(raw, 0)
    private fun resolveValue(raw: Any?, depth: Int): Any? {
        if (depth > 16) return null
        if (raw == null || raw == JSONObject.NULL) return null
        if (raw is String && raw.startsWith("[") && raw.endsWith("]")) {
            val key = raw.substring(1, raw.length - 1)
            val local = bound(key)
            return if (local.first) local.second else if (key.startsWith("event.")) payload[key.removePrefix("event.")] else registered(key).second
        }
        if (raw is JSONObject && raw.has("objectTarget")) {
            val target = raw.optJSONObject("objectTarget") ?: return null
            val source = queries[target.optString("source")] ?: return null
            val key = target.optString("match","nearest")
            val name = target.optString("value")
            return source.read().filter {
                when(key) { "name" -> it["name"]==name; "pack" -> it["packName"]==name; else -> true }
            }.filter {
                (!target.optBoolean("heldOnly") || it["held"]==true) &&
                    (!target.optBoolean("reachableOnly") || it["inActivityRange"]==true)
            }.minByOrNull { (it["distancePx"] as? Number)?.toDouble() ?: Double.POSITIVE_INFINITY }
        }
        if (raw is JSONObject && raw.has("random")) {
            val range = raw.optJSONObject("random") ?: return null
            fun bound(key: String): Double? {
                val operand = range.opt(key)
                if (operand !is Number && !(operand is String && operand.startsWith("[") && operand.endsWith("]"))) return null
                return number(operand)
            }
            val min = bound("min") ?: return null
            val max = bound("max") ?: return null
            if (min > max) return null
            if (range.optBoolean("integer")) {
                val low = kotlin.math.ceil(min)
                val high = kotlin.math.floor(max)
                if (low > high || low < -9007199254740991.0 || high > 9007199254740991.0) return null
                return kotlin.random.Random.nextLong(low.toLong(), high.toLong() + 1)
            }
            if (min == max) return min
            val t = kotlin.random.Random.nextDouble()
            return (min * (1.0 - t) + max * t).takeIf { it.isFinite() }
        }
        if (raw is JSONObject && raw.has("calc")) {
            val calc = raw.optJSONObject("calc") ?: return null
            val left = (resolveValue(calc.opt("left"), depth + 1) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
            val right = (resolveValue(calc.opt("right"), depth + 1) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
            return arithmetic(calc.optString("op"), left, right)
        }
        // Legacy multiplication is retained for authored material.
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
    companion object {
        fun arithmetic(op: String, left: Double, right: Double): Double? {
            if (!left.isFinite() || !right.isFinite()) return null
            return (when (op) {
                "+" -> left + right
                "-" -> left - right
                "*" -> left * right
                "/" -> if (right == 0.0) return null else left / right
                else -> return null
            }).takeIf { it.isFinite() }
        }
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
        node.has("timeRange") || node.has("timerState") -> RoleAutomation.expand(node)?.let { matches(it,ctx) } == true
        node.has("proximity") -> {
            val p = node.optJSONObject("proximity")
            if (p == null) false else {
                val mode = p.optString("mode")
                val unit = p.optString("unit", "rw")
                val distance = p.optDouble("distance")
                fun accepts(candidate: Map<*, *>): Boolean = targetMatches(p, candidate, ctx)
                if (mode == "inside") {
                    val source = ctx.query("role")
                    val candidates = source?.read().orEmpty().asSequence().filter {
                        accepts(it) && ((it[if (unit == "px") "distancePx" else "distance"] as? Number)?.toDouble() ?: Double.POSITIVE_INFINITY) <= distance
                    }
                    val save = p.optString("saveAs")
                    if (save.isBlank()) candidates.any()
                    else candidates.minByOrNull { (it["distancePx"] as? Number)?.toDouble() ?: Double.POSITIVE_INFINITY }?.let {
                        ctx.stage(save, it); true
                    } ?: false
                } else {
                    val event = if (mode == "leave") "role.nearLeft" else "role.nearEntered"
                    val obj = ctx.payload["role"] as? Map<*, *>
                    val matched = ctx.event == event && ctx.payload["unit"].let { it ?: "rw" } == unit &&
                        (ctx.payload["range"] as? Number)?.toDouble() == distance && obj != null && accepts(obj)
                    if (matched) {
                        ctx.matchedEvent = true
                        p.optString("saveAs").takeIf { it.isNotBlank() }?.let { ctx.stage(it, obj) }
                    }
                    matched
                }
            }
        }
        node.has("signal") -> node.optJSONObject("signal")?.let { signal ->
            val event = signal.optString("event")
            val filters = EngineRegistry.objects(signal.optJSONArray("filters"))
            val branch = ctx.fork()
            val unitMatches = event !in setOf("physics.edgeEntered","physics.edgeLeft") || signal.optString("unit","rw") == (ctx.payload["unit"] ?: "rw")
            val matched = ctx.event == event && unitMatches && filters.all { matches(it, branch) }
            if (matched) {
                branch.matchedEvent = true
                signal.optJSONObject("capture")?.let { captures ->
                    captures.keys().forEach { field ->
                        if (branch.payload.containsKey(field)) branch.stage(captures.optString(field), branch.payload[field])
                    }
                }
                ctx.commit(branch)
            }
            matched
        } ?: false
        node.has("event") -> (ctx.event == node.optString("event") || (node.optString("event") == "input.doubleTap" && ctx.event == "input.clicks" && (ctx.payload["count"] as? Number)?.toInt() == 2)).also { if (it) ctx.matchedEvent = true }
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
                val output = q.optString("output")
                val save = q.optString("saveAs")
                if (output.isBlank() && save.isBlank()) candidates.isNotEmpty()
                else {
                    val selected = selector(candidates)
                    if (selected == null) false else {
                        if (output.isNotBlank()) ctx.bind(output, selected)
                        if (save.isNotBlank()) ctx.stage(save, selected)
                        true
                    }
                }
            }
        }
        node.has("compare") -> {
            val a = node.optJSONArray("compare")
            if (a == null || a.length() != 3) false else {
                val left = a.opt(0); val right = a.opt(2)
                if ((left is String && !ctx.hasReference(left)) ||
                    (right is String && !ctx.hasReference(right))) false
                else if (left is String && left.startsWith("[self.app") && ctx.value(left) == null) false
                else compare(ctx.value(left), a.optString(1), ctx.value(right))
            }
        }
        else -> false
    }
    private fun targetMatches(p: JSONObject, obj: Map<*, *>, ctx: FunctionContext): Boolean {
        val value = ctx.value(p.opt("target"))
        return when (p.optString("targetType", "any")) {
            "name" -> value is String && value == obj["name"]
            "pack" -> value is String && value == obj["packName"]
            "object" -> value is Map<*, *> && value["object"] != null && value["object"] === obj["object"]
            else -> true
        }
    }
    private fun compare(a: Any?, op: String, b: Any?): Boolean {
        val x = (a as? Number)?.toDouble()
        val y = (b as? Number)?.toDouble()
        val equal = if (x != null && y != null) x == y else if (a is Map<*, *> && b is Map<*, *> && a["object"] != null && b["object"] != null) a["object"] === b["object"] else a == b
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
        fun operand(value: Any?, depth: Int = 0): Boolean {
            if (depth > 16) return false
            if (value is String && value.startsWith("[") && value.endsWith("]")) {
                val key = value.substring(1, value.length - 1)
                if(key.startsWith("self.vars.")) return registry.variables.keys.any {
                    it.startsWith("self.vars.") && (key==it || key.startsWith("$it."))
                }
                return key.substringBefore('.') in locals || key in registry.variables || registry.variables.keys.any { key.startsWith("$it.") } || (key.startsWith("event.") &&
                    registry.events.values.any { key.removePrefix("event.") in it.fields })
            }
            if (value is JSONObject) {
                if (value.has("objectTarget")) {
                    val target = value.optJSONObject("objectTarget") ?: return false
                    return target.optString("source") in registry.queries && target.optString("match","nearest") in setOf("nearest","name","pack")
                }
                if (value.has("calc")) {
                    val calc = value.optJSONObject("calc") ?: return false
                    return calc.optString("op") in setOf("+", "-", "*", "/") && calc.has("left") && calc.has("right") && operand(calc.opt("left"), depth + 1) && operand(calc.opt("right"), depth + 1)
                }
                val parts = value.optString("expression").split("*")
                return parts.size == 2 && operand(parts[0].trim()) && parts[1].trim().toDoubleOrNull() != null
            }
            return true
        }
        return when {
            node.has("timeRange") || node.has("timerState") -> RoleAutomation.expand(node)?.let { valid(it,registry,locals) } == true
            node.has("proximity") -> node.optJSONObject("proximity")?.let {
                it.optString("mode") in setOf("enter", "leave", "inside") &&
                    it.optString("unit","rw") in setOf("px","rw") &&
                    it.optDouble("distance").let { d -> d.isFinite() && d >= 0.0 } &&
                    it.optString("targetType","any") in setOf("any","name","pack","object") &&
                    operand(it.opt("target")) &&
                    (it.optString("saveAs").isBlank() || "self.vars."+it.optString("saveAs") in registry.variables) &&
                    (if (it.optString("mode") == "inside") "role" in registry.queries else "role.nearEntered" in registry.events)
            } == true
            node.has("signal") -> node.optJSONObject("signal")?.let { signal ->
                signal.optString("event") in registry.events && EngineRegistry.items(signal.optJSONArray("filters")).all { it is JSONObject && it.has("compare") && valid(it, registry, locals) } &&
                    (signal.optJSONObject("capture")?.let { captures -> captures.keys().asSequence().all { field ->
                        field in registry.events[signal.optString("event")]!!.fields && "self.vars."+captures.optString(field) in registry.variables
                    } } ?: true)
            } == true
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
                alias.isNotBlank() && q.optString("select") in source.selectors &&
                    (q.optString("saveAs").isBlank() || "self.vars."+q.optString("saveAs") in registry.variables) &&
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
