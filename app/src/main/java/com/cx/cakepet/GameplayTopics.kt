package com.cx.cakepet

import org.json.JSONObject

/** Phone navigation and search share the same platform-filtered material model. */
internal data class PlayTopic(val id:String,val title:String,val owner:String?,val pages:List<JSONObject>,
    val functions:List<String>,val demos:List<JSONObject>){
    val note get()=pages.map{it.optString("note")}.firstOrNull{it.isNotBlank()}.orEmpty()
    fun keys(b:Behavior130)=pages.flatMap{it.names("keys")}.distinct().filter{b.values.has(it)&&it !in b.hidden}
    fun matches(b:Behavior130,q:String):Boolean {
        val names=listOf(title,note)+pages.map{it.optString("name")}+
            keys(b).map{b.parameters.obj(it).optString("name")}+
            functions.map{b.doc.obj("functions").obj(it).optString("name")}+demos.flatMap{it.names("clips")+listOf(it.optString("title"),it.optString("partner"))}
        return names.any{it.contains(q.trim(),true)}
    }
    companion object {
        fun all(b:Behavior130):List<PlayTopic> = buildList {
            val pages=EngineRegistry.objects(b.spec.optJSONArray("pages")).filter(b::supported)
            val fs=b.doc.obj("functions")
            val visible=fs.ids().filter{
                val f=fs.obj(it)
                b.supported(f)&&f.optString("scope")!="preview"&&f.optString("visibility")!="internal"
            }
            fun examples(obj:JSONObject)=EngineRegistry.objects(obj.optJSONArray("previews")).filter{demo->
                demo.names("clips").any{b.doc.obj("modes").has(it)}
            }
            pages.forEachIndexed { i,p->
                if(p.names("modules").isEmpty())add(PlayTopic("page:$i",p.optString("name"),null,listOf(p),emptyList(),examples(p)))
            }
            for(k in b.localModules){
                val m=b.modules.obj(k)
                val children=pages.filter{k in it.names("modules")}
                val members=m.names("functions").filter{it in visible}.distinct()
                if(children.isNotEmpty()||members.isNotEmpty())add(PlayTopic("module:$k",m.optString("name",k),k,
                    children,members,(examples(m)+children.flatMap(::examples)).distinctBy{it.toString()}))
            }
            val assigned=b.modules.ids().flatMap{b.modules.obj(it).names("functions")}.toSet()
            val others=visible.filter{it !in assigned}
            if(others.isNotEmpty())add(PlayTopic("other","其他行为",null,emptyList(),others,emptyList()))
        }
    }
}
