package com.cx.cakepet

import org.json.JSONObject
import org.json.JSONArray

/** Read-only projection for existing material/settings screens, never a runtime chooser. */
internal object FunctionAvailability {
    fun isConfigured(root:JSONObject):Boolean =
        root.optString("version").split('.').let { version ->
            val major=version.getOrNull(0)?.toIntOrNull() ?: 0
            val minor=version.getOrNull(1)?.toIntOrNull() ?: 0
            major>1 || (major==1 && minor>=20)
        } ||
            (root.optString("version")!=RolePackMigration.SOURCE_VERSION && root.optJSONObject("functions")?.let { fs ->
                fs.keys().asSequence().any { fs.optJSONObject(it)?.optJSONArray("actions") != null }
            }==true)
    /** Settings links are queries over authored capabilities, never built-in function IDs. */
    private data class Facts(val events: Set<String>, val refs: Set<String>, val actions: Set<String>, val scope: String, val condition: JSONObject)
    /** Food effects run on the eater, but must not be advertised as the food display or a role capability. */
    private fun displayFunction(fn: JSONObject): JSONObject = if (!FoodLifecycle.isLifecycle(fn)) fn else
        JSONObject().put("scope","food").put("conditions",FoodLifecycle.event(FoodLifecycle.CREATED))
            .put("actions",FoodLifecycle.stageOrNull(fn,FoodLifecycle.CREATED)?.optJSONArray("actions") ?: JSONArray())
    private fun facts(authored: JSONObject): Facts {
        val fn=displayFunction(authored)
        val events=linkedSetOf<String>(); val refs=linkedSetOf<String>()
        fun visit(value: Any?) {
            when(value) {
                is JSONObject -> {
                    value.optString("event").takeIf { it.isNotBlank() }?.let(events::add)
                    if(value.optString("type")=="config.set") value.optString("setting").takeIf { it.isNotBlank() }?.let { refs.add("self.config.$it") }
                    value.optJSONArray("compare")?.let { compare -> if(compare.optString(0)=="[event.setting]" && compare.optString(1)=="==") refs.add("self.config."+compare.optString(2)) }
                    value.keys().forEach { visit(value.opt(it)) }
                }
                is org.json.JSONArray -> (0 until value.length()).forEach { visit(value.opt(it)) }
                is String -> Regex("\\[([^\\]]+)\\]").findAll(value).forEach { refs.add(it.groupValues[1]) }
            }
        }
        val condition=fn.optJSONObject("conditions") ?: JSONObject()
        visit(condition); visit(fn.opt("actions")); visit(fn.opt("probability")); visit(fn.opt("continuation"))
        return Facts(events,refs,ActionTree.leaves(fn.optJSONArray("actions")).map { it.optString("type") }.toSet(),fn.optString("scope","role"),condition)
    }
    private data class ActionFacts(val action: JSONObject, val facts: Facts)
    private fun actionFacts(authored: JSONObject): List<ActionFacts> {
        val fn=displayFunction(authored)
        val out=mutableListOf<ActionFacts>()
        fun visit(array: JSONArray?, inherited: JSONObject, depth: Int) {
            if(depth>48) return
            EngineRegistry.objects(array).forEach { action ->
                val condition=action.optJSONObject("conditions")?.let { guard ->
                    JSONObject().put("all",JSONArray().put(inherited).put(guard))
                } ?: inherited
                if(ActionTree.isGroup(action)) visit(action.optJSONArray("actions"),condition,depth+1)
                else {
                    val node=JSONObject().put("scope",fn.optString("scope","role")).put("conditions",condition)
                        .put("actions",JSONArray().put(action))
                    out.add(ActionFacts(action,facts(node)))
                }
            }
        }
        visit(fn.optJSONArray("actions"),fn.optJSONObject("conditions") ?: JSONObject().put("all",JSONArray()),0)
        return out
    }
    private fun matchingModes(root: JSONObject, fn: JSONObject, path: String): List<String> =
        actionFacts(CompoundConditions.expandedEntry(root,fn,fn.optString("scope","role")))
            .filter { it.action.optString("type")=="animation.set" && matches(it.facts,path) }
            .flatMap { EngineRegistry.strings(it.action.optJSONArray("modes")) }.distinct()

    private fun comparison(node: JSONObject, key: String, value: Any): Boolean {
        val a=node.optJSONArray("compare")
        if(a!=null && a.optString(0)=="[$key]" && a.optString(1)=="==" && a.opt(2)==value) return true
        return listOf("all","any").any { field -> EngineRegistry.objects(node.optJSONArray(field)).any { comparison(it,key,value) } } ||
            EngineRegistry.objects(node.optJSONObject("signal")?.optJSONArray("filters")).any { comparison(it,key,value) }
    }
    private fun containsEvent(node: JSONObject, event: String): Boolean =
        node.optString("event") == event || listOf("all","any").any { key ->
            EngineRegistry.objects(node.optJSONArray(key)).any { containsEvent(it,event) }
        }
    private fun matches(f: Facts, path: String): Boolean {
        fun event(vararg ids: String)=ids.any { it in f.events }
        fun action(vararg ids: String)=ids.any { it in f.actions }
        fun ref(vararg ids: String)=ids.any { it in f.refs }
        fun eq(key:String,value:Any)=comparison(f.condition,key,value) ||
            (value==true && CompoundConditions.legacyPredicate(key)?.let { RuleEngine.sceneMatches(it,f.condition) }==true)
        fun snapped(value:Boolean)=eq("self.snapped",value)
        if (path.startsWith("module:")) {
            val ids = EngineRegistry.Catalog.settingModules[path.removePrefix("module:")] ?: return false
            return ids.any { it in f.events || it in f.refs || it in f.actions }
        }
        val animation=action("animation.set")
        val doubleTap=event("input.doubleTap") || event("input.clicks") && eq("event.count",2)
        val drag=eq("self.dragging",true)
        fun speed(op:String, value:Double):Boolean = RuleEngine.branches(f.condition).orEmpty().flatten().any { node ->
            val a=node.optJSONArray("compare")
            a!=null && a.optString(0)=="[self.relativeVx]" && a.optString(1)==op && a.optDouble(2)==value
        }
        return when(path) {
            "standby/pool" -> f.scope=="role" && animation && (eq("self.idle",true) || event("role.initialized")) && !eq("self.config.moveEnabled",false)
            "standby/static_pool" -> f.scope=="role" && animation && (eq("self.idle",true) || event("role.initialized")) && !eq("self.config.moveEnabled",true)
            "touch/roll" -> animation && (event("physics.rollEntered") || eq("self.throwing",true))
            "touch/jump_down" -> event("physics.throwEnded")
            "touch/lift_up" -> drag
            "touch/lift_up/slow" -> drag && animation && speed(">",-1.5) && speed("<",1.5)
            "touch/lift_up/left_medium" -> drag && animation && speed(">",-3.5) && speed("<=",-1.5)
            "touch/lift_up/left_fast" -> drag && animation && speed("<=",-3.5)
            "touch/lift_up/right_medium" -> drag && animation && speed(">=",1.5) && speed("<",3.5)
            "touch/lift_up/right_fast" -> drag && animation && speed(">=",3.5)
            "snap/snap_head" -> event("physics.snapEntered")
            "snap/pool" -> animation && (eq("self.snapIdle",true) || snapped(true) && event("animation.selection","state.resume"))
            "snap/pat_head/pat_head" -> doubleTap && snapped(true)
            "pat_head/pat_head" -> doubleTap && !snapped(true)
            "snap/feed/lure" -> snapped(true) && (action("food.lure.start") || event("food.lureStarted") || eq("self.foodLureActive",true))
            "feed/lure" -> !snapped(true) && (action("food.lure.start") || event("food.lureStarted") || eq("self.foodLureActive",true))
            "snap/feed/lure_fail" -> snapped(true) && event("food.lureLost")
            "feed/lure_fail" -> !snapped(true) && event("food.lureLost")
            "snap/feed/eat" -> snapped(true) && event("food.consumed")
            "feed/eat" -> !snapped(true) && event("food.consumed")
            "feed/food" -> f.scope=="food" && event("object.created") && animation
            "climb/leap/leap" -> (action("physics.leap") || event("physics.leapStarted") || eq("self.flying",true))
            "climb/leap/landing" -> event("physics.leapLanded")
            "climb/forage/move" -> action("movement.forage") || event("food.forageStarted") || eq("self.forageTravelActive",true)
            "preview/display", "menu/preview" -> f.scope=="preview" && animation && ref("self.previewStyle","self.previewSource") && !event("input.tap")
            "preview/interaction" -> f.scope=="preview" && event("input.tap")
            "menu/summoned" -> f.scope=="preview" && (eq("self.previewStyle","summoned") || eq("self.previewSource","summoned"))
            "menu/pool" -> f.scope=="role" && animation && containsEvent(f.condition,"menu.actionSelected")
            else -> if(path.startsWith("touch/lift_up/")) eq("self.dragging",true) && animation else when(path.substringBefore('/')) {
                "standby" -> eq("self.idle",true) || event("role.initialized","role.reset","state.resume")
                "touch" -> event("input.dragStart","input.dragEnd","physics.throwEnded","physics.rollEntered") || ref("self.dragging","self.throwing","self.config.throwEnabled") || action("physics.throw","physics.roll","movement.drag")
                "snap" -> event("physics.snapEntered") || ref("self.snapped","self.snapIdle") || action("physics.attach","physics.detach")
                "feed" -> event("food.consumed","food.lureLost","food.lureStarted") || ref("self.foodLureActive") || action("food.lure.start","food.consume","size.add") || f.scope=="food"
                "climb" -> action("physics.climb","physics.climbExit","physics.leap","movement.forage") || ref("self.config.wallClimb","self.config.leapEnabled","self.config.autoForage","self.config.forageEnabled")
                "menu" -> f.scope=="preview" || event("menu.actionSelected")
                "pat_head" -> event("input.doubleTap","input.tap")
                else -> false
            }
        }
    }
    fun related(root: JSONObject, paths: Collection<String>): List<String> {
        val functions=root.optJSONObject("functions") ?: return emptyList()
        return functions.keys().asSequence().filter { id ->
            val fn=functions.optJSONObject(id) ?: return@filter false
            val f=facts(CompoundConditions.expandedEntry(root,fn,fn.optString("scope","role")))
            val presetLinks=when(id) {
                "f001","f003" -> listOf("移动","抛掷")
                "f008","f009","f_roll_wind","f_roll_speed" -> listOf("移动","抛掷","重力")
                "f016","f017" -> listOf("移动","飞跃","自动觅食")
                "f018","f_food_unreachable" -> listOf("自动觅食")
                "f010" -> listOf("吸附")
                "f020","f021","f023" -> listOf("自动觅食","投食","吸附")
                else -> emptyList()
            }
            paths.isEmpty() || presetLinks.any { "module:$it" in paths } || paths.any { path ->
                if(path.startsWith("module:") || path !in legacyPaths && !path.startsWith("preview/")) matches(f,path) || actionFacts(CompoundConditions.expandedEntry(root,fn,fn.optString("scope","role"))).any { matches(it.facts,path) }
                else actionFacts(CompoundConditions.expandedEntry(root,fn,fn.optString("scope","role"))).any { matches(it.facts,path) }
            }
        }.toList()
    }
    private val legacyPaths=listOf("standby/pool","standby/static_pool","touch/roll","touch/jump_down","touch/lift_up/slow","touch/lift_up/left_medium","touch/lift_up/left_fast","touch/lift_up/right_medium","touch/lift_up/right_fast","snap/snap_head","snap/pool","snap/pat_head/pat_head","pat_head/pat_head","snap/feed/lure","feed/lure","snap/feed/lure_fail","feed/lure_fail","snap/feed/eat","feed/eat","feed/food","climb/leap/leap","climb/leap/landing","climb/forage/move","menu/preview","menu/summoned","menu/pool")
    fun project(root: JSONObject): Map<List<String>, List<String>> = projectLocal(FunctionSwitches.runtime(root))
    private fun projectLocal(root: JSONObject): Map<List<String>, List<String>> {
        val functions=root.optJSONObject("functions") ?: return emptyMap()
        return legacyPaths.associate { path ->
            path.split("/") to related(root,listOf(path)).flatMap { id ->
                functions.optJSONObject(id)?.let { matchingModes(root,it,path) }.orEmpty()
            }.distinct()
        }.filterValues { it.isNotEmpty() }
    }
    /** Menu items retain their authoring function ID even when modes are shared. */
    fun menuActions(root: JSONObject): List<Pair<String,String>> = menuActionsLocal(FunctionSwitches.runtime(root))
    private fun menuActionsLocal(root: JSONObject): List<Pair<String,String>> {
        val functions = root.optJSONObject("functions") ?: return emptyList()
        return related(root,listOf("menu/pool")).filter { id -> functions.optJSONObject(id)?.let { FunctionSwitches.effective(root,it) } == true }.flatMap { id ->
            ActionTree.leaves(functions.optJSONObject(id)?.optJSONArray("actions"))
                .filter { it.optString("type") == "animation.set" }
                .flatMap { EngineRegistry.strings(it.optJSONArray("modes")) }.distinct().map { id to it }
        }
    }
    fun displayFrames(root: JSONObject): List<JSONObject> {
        val modes = root.optJSONObject("modes") ?: return emptyList()
        val functions = root.optJSONObject("functions")
        val roleModes = linkedSetOf<String>()
        val otherModes = linkedSetOf<String>()
        functions?.keys()?.forEach { id ->
            val fn = functions.optJSONObject(id) ?: return@forEach
            if(!FunctionSwitches.local(fn))return@forEach
            fun addModes(actions: JSONArray?, target: MutableSet<String>) {
                ActionTree.leaves(actions).filter { it.optString("type") == "animation.set" }
                    .forEach { target.addAll(EngineRegistry.strings(it.optJSONArray("modes"))) }
            }
            if (FoodLifecycle.isLifecycle(fn)) {
                addModes(FoodLifecycle.stageOrNull(fn,FoodLifecycle.CREATED)?.optJSONArray("actions"),otherModes)
                addModes(FoodLifecycle.stageOrNull(fn,FoodLifecycle.EATEN)?.optJSONArray("actions"),roleModes)
            } else addModes(fn.optJSONArray("actions"),if (fn.optString("scope", "role") == "role") roleModes else otherModes)
        }
        val all = modes.keys().asSequence().toList()
        return (roleModes + all.filter { it !in otherModes } + all).flatMap { id ->
            EngineRegistry.objects(modes.optJSONObject(id)?.let { RigModes.frames(id, it) }).filter { it.optString("res").isNotBlank() }
        }
    }
    fun initialModes(root: JSONObject): List<String> = initialModesLocal(FunctionSwitches.runtime(root))
    private fun initialModesLocal(root: JSONObject): List<String> {
        val functions = root.optJSONObject("functions") ?: return emptyList()
        val normal = related(root,listOf("standby/pool")).filter { id -> functions.optJSONObject(id)?.let { FunctionSwitches.effective(root,it) } == true }.flatMap { id ->
            functions.optJSONObject(id)?.let { matchingModes(root,it,"standby/pool") }.orEmpty()
        }.distinct()
        if (normal.isNotEmpty()) return normal
        fun containsStart(node: JSONObject): Boolean =
            node.optString("event") == "role.initialized" ||
                listOf("all", "any").any { key -> EngineRegistry.objects(node.optJSONArray(key)).any(::containsStart) }
        return functions.keys().asSequence().mapNotNull { functions.optJSONObject(it) }
            .filter { FunctionSwitches.effective(root,it) && it.optString("scope","role") == "role" && CompoundConditions.expandedEntry(root,it,"role").optJSONObject("conditions")?.let(::containsStart) == true }
            .flatMap { ActionTree.leaves(it.optJSONArray("actions")).asSequence() }
            .filter { it.optString("type") == "animation.set" }
            .flatMap { EngineRegistry.strings(it.optJSONArray("modes")).asSequence() }.distinct().toList()
    }
}
