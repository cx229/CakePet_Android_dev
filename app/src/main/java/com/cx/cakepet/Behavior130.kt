package com.cx.cakepet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.ids() = keys().asSequence().toList()
internal fun JSONObject.names(key:String) = EngineRegistry.strings(optJSONArray(key))
internal fun JSONObject.obj(key:String) = optJSONObject(key) ?: JSONObject()
internal fun JSONObject.child(key:String) = optJSONObject(key) ?: JSONObject().also { put(key,it) }

/** Resolve a private projection. The exportable document retains other platforms and inactive profiles. */
internal class Behavior130(val doc:JSONObject, val state:JSONObject) {
    val spec = doc.obj("behavior")
    val profiles = spec.obj("profiles")
    val modules = spec.obj("modules")
    val parameters = spec.obj("parameters")
    val choices = profiles.ids().filter { supported(profiles.obj(it)) }
    val id = listOf(state.optString("selected"),spec.optString("default")).firstOrNull { it in choices }
        ?: choices.firstOrNull().orEmpty()
    val profile = profiles.obj(id)
    val options = state.child("profiles").child(id)
    val hidden = profile.names("hide")
    val localModules = modules.ids().filter { supported(modules.obj(it)) }
    val active = localModules.filter { options.obj("modules").optBoolean(it,
        !profile.has("modules") || it in profile.names("modules")) }
    val values = JSONObject()
    val settings = JSONObject(profile.obj("settings").toString()).apply {
        val saved=options.obj("settings")
        for(k in saved.ids())put(k,saved.get(k))
    }
    private val managed=modules.ids().flatMap { modules.obj(it).names("functions") }.toSet()
    private val included=active.flatMap { modules.obj(it).names("functions") }.toSet()
    init {
        for(key in parameters.ids()){
            val p=parameters.obj(key)
            if(!supported(p))continue
            val raw=options.obj("values").opt(key) ?: profile.obj("values").opt(key) ?: p.opt("default")
            val value:Any=when(p.optString("type")){
                "boolean"->raw as? Boolean ?: p.optBoolean("default")
                "string"->raw?.toString()?.takeIf { p.names("options").isEmpty() || it in p.names("options") } ?: p.optString("default")
                "number"->{
                    val min=p.optDouble("min",-1e9)
                    val max=p.optDouble("max",1e9).coerceAtLeast(min)
                    ((raw as? Number)?.toDouble() ?: p.optDouble("default",0.0)).coerceIn(min,max)
                }
                else->continue
            }
            values.put(key,value)
        }
    }
    fun supported(entry:JSONObject)=FunctionSwitches.local(entry) && entry.names("requires").all {
        it in setOf("role.observed","behavior.profiles","input.tap","input.clicks","rig","eyes.gaze") || it.startsWith("mount.")
    }
    fun available(key:String) = key !in managed || key in included
    fun visible(page:JSONObject)=supported(page) && (!page.has("modules") || page.names("modules").any { it in active })
    fun enabled(key:String)=options.obj("functions").optBoolean(key,doc.obj("functions").obj(key).optBoolean("enabled",true))
    fun project():JSONObject {
        if(!doc.has("behavior"))return doc
        val root=JSONObject(doc.toString())
        val functions=root.obj("functions")
        fun screen(list:JSONArray?) {
            if(list==null)return
            for(i in list.length()-1 downTo 0){
                val a=list.optJSONObject(i) ?: continue
                if(!supported(a))list.remove(i) else screen(a.optJSONArray("actions"))
            }
        }
        for(key in functions.ids()){
            val fn=functions.obj(key)
            if(!available(key)||!supported(fn))functions.remove(key)
            else {fn.put("enabled",enabled(key));screen(fn.optJSONArray("actions"))}
        }
        val rhythm=root.obj("variables").obj("mood").optJSONObject("idleRhythm")
        if(rhythm!=null){
            fun set(param:String,key:String,scale:Double=1.0){
                if(values.has(param))rhythm.put(key,values.getDouble(param)*scale)
            }
            set("activity","accentChance");set("restAfter","restAfterMs",1000.0)
            set("sleep","sleepChance");set("again","againChance");set("walkChance","walkChance")
            if(values.has("activityGap")){
                val gap=values.getDouble("activityGap")*1000
                rhythm.put("steadyMs",JSONArray().put((gap*.7).toLong()).put((gap*1.3).toLong()))
            }
        }
        root.put("_params",values).put("_profile",id).put("_settings",settings)
        return root
    }
    companion object {
        private fun prefs(ctx:Context)=ctx.getSharedPreferences("cakepet.behavior.130",Context.MODE_PRIVATE)
        fun read(ctx:Context,role:String,base:String):JSONObject =
            runCatching {JSONObject(prefs(ctx).getString("$role/$base","{}") ?: "{}")}.getOrDefault(JSONObject())
        fun store(ctx:Context,role:String,base:String,data:JSONObject,refresh:Boolean=true){
            prefs(ctx).edit().putString("$role/$base",data.toString()).apply()
            if(!refresh)return
            RolePackEditing.invalidateImported(listOf(base))
            PetService.instance?.refreshMaterialPack(base)
        }
        fun load(ctx:Context,role:String):Pair<String,Behavior130>? {
            val d=RoleStore.descriptorForInstance(ctx,role) ?: return null
            val data=openPackResource(ctx,d.rootPath,d.source,"modes.jsonc")?.bufferedReader()?.use { parseJsonc(it.readText()) } ?: return null
            return d.rootPath to Behavior130(data, read(ctx,role,d.rootPath))
        }
    }
}
