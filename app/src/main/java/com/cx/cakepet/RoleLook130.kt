package com.cx.cakepet

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray

/** Store only overrides. Unedited fields, frames and newly added actions inherit material updates. */
internal object RoleLook130 {
    private val fields=listOf("appearance","wardrobe","foodImages","modes")
    private fun same(a:Any?,b:Any?)=a?.toString()==b?.toString()
    fun delta(original:JSONObject,edited:JSONObject):JSONObject {
        val changes=JSONArray()
        fun visit(path:JSONArray,a:Any?,b:Any?){
            if(same(a,b))return
            fun nested(k:Any)=JSONArray(path.toString()).put(k)
            when{
                a is JSONObject && b is JSONObject -> for(k in (a.ids()+b.ids()).distinct())visit(nested(k),a.opt(k),b.opt(k))
                a is JSONArray && b is JSONArray && a.length()==b.length() ->
                    for(i in 0 until a.length())visit(nested(i),a.opt(i),b.opt(i))
                else -> changes.put(JSONObject().put("path",path).put("value",b))
            }
        }
        for(k in fields)visit(JSONArray().put(k),original.opt(k),edited.opt(k))
        return JSONObject().put("changes",changes)
    }
    fun apply(root:JSONObject,look:JSONObject):JSONObject {
        for(change in EngineRegistry.objects(look.optJSONArray("changes"))){
            val path=change.optJSONArray("path") ?: continue
            if(path.optString(0) !in fields || path.length()>64)continue
            var target:Any?=root
            for(i in 0 until path.length()-1)target=when(val t=target){
                is JSONObject->t.opt(path.optString(i))
                is JSONArray->t.opt(path.optInt(i,-1))
                else->null
            }
            val end=path.length()-1
            when(val t=target){
                is JSONObject->t.put(path.getString(end),change.opt("value"))
                is JSONArray->if(path.optInt(end,-1) in 0 until t.length())t.put(path.getInt(end),change.get("value"))
            }
        }
        return root
    }
    fun project(ctx:Context,role:String,base:String,doc:JSONObject):JSONObject {
        val state=Behavior130.read(ctx,role,base)
        return Behavior130(apply(doc,state.obj("look")),state).project()
    }
}
