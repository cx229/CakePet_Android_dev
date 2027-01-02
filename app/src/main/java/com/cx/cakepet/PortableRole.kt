package com.cx.cakepet

import org.json.JSONObject

/** 1.30 role ZIP recommendations use the Windows field names. Never import device policy. */
internal object PortableRole {
    private val keys=mapOf("Throw" to "throwEnabled","GravityEnabled" to "gravityEnabled",
        "BounceEnabled" to "reboundEnabled","Move" to "moveEnabled","Climb" to "wallClimb","Leap" to "leapEnabled",
        "Forage" to "autoForage","Feed" to "feedingEnabled","Snap" to "snapEnabled","Grow" to "feedGrowEnabled",
        "Thinking" to "thinkingEnabled","ForageLeap" to "forageLeap","ForageLeapProbability" to "forageLeapProbability",
        "ForageStrategy" to "forageStrategy","ForageMinDistance" to "forageMinDistance","ForageLandingRange" to "forageLandingRange",
        "ForageLandingLimit" to "forageLandingLimit","ForageLeapInterval" to "forageLeapInterval","AutoFeed" to "autoFeed")
    private val groups=mapOf("param" to "values","function" to "functions","module" to "modules","config" to "settings")
    fun read(rec:JSONObject, fallback:String=""):JSONObject {
        val state=JSONObject()
        val id=rec.optString("ProfileId").ifBlank{fallback}
        if(id.isBlank())return state
        state.put("selected",id)
        val bucket=state.child("profiles").child(id)
        val all=runCatching{JSONObject(rec.optString("ProfileData","{}"))}.getOrDefault(JSONObject())
        for(profile in all.ids()){
            val data=all.obj(profile)
            val target=state.child("profiles").child(profile)
            for(k in data.ids()){
                val name=groups[k.substringBefore('.')] ?: continue
                target.child(name).put(k.substringAfter('.'),data.opt(k))
            }
        }
        for((win,local) in keys)if(rec.has(win))bucket.child("settings").put(local,rec.opt(win))
        return state
    }
    fun merge(state:JSONObject,rec:JSONObject,fallback:String) {
        val incoming=read(rec,fallback)
        if(incoming.has("selected"))state.put("selected",incoming.getString("selected"))
        for(k in incoming.obj("profiles").ids()){
            val source=incoming.obj("profiles").obj(k)
            val target=state.child("profiles").child(k)
            for(group in groups.values)for(key in source.obj(group).ids())
                target.child(group).put(key,source.obj(group).get(key))
        }
    }
    fun write(b:Behavior130,config:PetConfigData):JSONObject {
        val result=JSONObject().put("ProfileId",b.id)
        val all=JSONObject()
        for(profile in b.state.obj("profiles").ids()){
            val data=all.child(profile)
            for((prefix,name) in groups){
                val values=b.state.obj("profiles").obj(profile).obj(name)
                for(k in values.ids())data.put("$prefix.$k",values.opt(k))
            }
        }
        result.put("ProfileData",all.toString())
        result.put("Scale",config.scale.toDouble()).put("Opacity",config.alpha.toDouble())
        for((win,local) in keys){
            val v=RoleSettingCapabilities.entries[local]?.read?.invoke(config) ?: b.settings.opt(local)
            result.put(win,v)
        }
        result.put("ForageLeapProbability",config.forageLeapProbability.toDouble())
        return result
    }
}
