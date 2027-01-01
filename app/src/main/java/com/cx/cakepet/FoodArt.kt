package com.cx.cakepet

import android.content.Context
import org.json.JSONObject

/** The food definition stays shared. Only selection and weight use the qualified ID. */
internal object FoodArt {
    val stock=listOf("白酥","芝麻酥","milk","糯米团","雪花酥","狼咪","咖啡喵","萤绒绒","焦糖糕","冰糕","薄荷猫","谐乐小喵","不死途")
    fun image(root:JSONObject, id:String):JSONObject? {
        val list=root.optJSONArray("foodImages")?:return null
        for(i in 0 until list.length())list.optJSONObject(i)?.let { if(it.optString("id")==id)return it }
        return null
    }
    fun selected(root:JSONObject):List<String> {
        val form=root.optJSONObject("appearance")?:return emptyList()
        if(!form.optBoolean("skeletonEnabled",true))return emptyList()
        val list=form.optJSONArray("foodChoices")?:return emptyList()
        return (0 until list.length()).map {list.optString(it)}.distinct().filter {
            it in stock || it.startsWith("custom-") && image(root,it)!=null
        }
    }
    fun defaultArt(root:JSONObject):String {
        val form=root.optJSONObject("appearance")?:return ""
        if(!form.optString("model").startsWith("baisu/")||!form.optBoolean("skeletonEnabled",true))return ""
        return form.optString("foodChoice").ifEmpty {form.optString("foodArt").ifEmpty {
            when(val preset=form.optString("preset","白酥")){
                "元咪"->"milk"
                "黑酥"->"白酥"
                "月咪","腾咪"->"糯米团"
                else->preset
            }
        }}
    }
    fun label(ctx:Context,root:JSONObject,id:String):String = if(id in stock)
        CatProfiles.propLabels(ctx,listOf(id)).first() else image(root,id)?.optString("name")?:id
    fun options(root:JSONObject, entries:List<Pair<String,JSONObject>>):List<Pair<String,JSONObject>> {
        val arts=selected(root)
        if(arts.isEmpty())return entries
        return entries.flatMap { entry->
            if(entry.first=="f022") arts.map { "f022@$it" to entry.second } else listOf(entry)
        }
    }
    fun definition(key:String) = if(key.startsWith("f022@")) "f022" else key
    fun art(key:String) = if(key.startsWith("f022@"))key.substringAfter('@') else ""
    val fields=listOf("art","definitionId","mode","packName")
    fun facts(food:Map<*,*>?):Map<String,Any?> = fields.associate { "food.$it" to food?.get(it) }
}

/** Only the source can resolve its own artwork. Never interpret a foreign relative path in the eater's pack. */
internal data class MealLook(val art:String,val source:RigPack)
