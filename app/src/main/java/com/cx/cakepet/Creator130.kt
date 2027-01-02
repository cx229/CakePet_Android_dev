package com.cx.cakepet

import android.widget.*
import android.view.View
import org.json.JSONArray
import org.json.JSONObject

/** Edit a detached draft, check links and publish atomically with the rest of the material. */
internal class Creator130(
    private val ui:StudioStyle, private val root:JSONObject, private val save:(JSONObject)->Unit
){
    private val draft=JSONObject(root.obj("behavior").toString())
    private val ctx=ui.ctx
    private val sections=linkedMapOf("profiles" to "玩法方案","modules" to "功能模块","parameters" to "公开参数","pages" to "设置页面")
    private fun text(parent:LinearLayout,label:String,value:String):EditText{
        parent.addView(ui.label(label,13,true))
        return EditText(ctx).apply{setText(value);textSize=14f;parent.addView(this,-1,-2)}
    }
    private fun check(parent:LinearLayout,label:String,on:Boolean)=CheckBox(ctx).apply{
        text=label;isChecked=on;parent.addView(this,-1,-2)
    }
    private fun pageList()=draft.optJSONArray("pages") ?: JSONArray().also{draft.put("pages",it)}
    private fun record(type:String,key:String):JSONObject =
        if(type=="pages")pageList().optJSONObject(key.toIntOrNull() ?: -1) ?: JSONObject() else draft.obj(type).obj(key)
    private fun edit(type:String,key:String,refresh:()->Unit){
        val page=type=="pages"
        val c=JSONObject(record(type,key).toString())
        ui.sheet((if(key=="")"新建" else "编辑")+sections[type]){dialog,_,body->
            val id=if(page)null else text(body,"标识符",key).apply{isEnabled=key.isEmpty()}
            val name=text(body,"名称",c.optString("name"))
            val note=text(body,"说明",c.optString("note"))
            val changes=mutableListOf<()->Unit>()
            fun group(title:String,field:String,items:JSONObject,all:Boolean=false){
                body.addView(ui.label(title,15,true))
                val checks=items.ids().associateWith {k->check(body,items.obj(k).optString("name",k),k in c.names(field)||all&&!c.has(field))}
                changes.add {c.put(field,JSONArray(checks.filterValues{it.isChecked}.keys.toList()))}
            }
            when(type){
                "modules"->group("包含的功能","functions",root.obj("functions"))
                "profiles"->{
                    group("启用模块","modules",draft.obj("modules"),true)
                    val defaults=check(body,"作为默认方案",draft.optString("default")==key)
                    val params=draft.obj("parameters")
                    val values=params.ids().associateWith {k->text(body,params.obj(k).optString("name",k),c.obj("values").optString(k,""))}
                    changes.add {
                        for((k,field) in values){
                            val value=field.text.toString().trim()
                            val p=params.obj(k)
                            if(value.isEmpty())c.obj("values").remove(k)
                            else c.child("values").put(k,parse(p.optString("type"),value))
                        }
                        if(defaults.isChecked)draft.put("default",id?.text.toString().trim())
                    }
                }
                "pages"->{
                    group("页面参数","keys",draft.obj("parameters"))
                    group("关联模块（不选则始终可见）","modules",draft.obj("modules"))
                    changes.add { if(c.names("modules").isEmpty())c.remove("modules") }
                }
                else->{
                    val kinds=listOf("number","boolean","string")
                    val spinner=Spinner(ctx).apply{
                        adapter=ArrayAdapter(ctx,android.R.layout.simple_spinner_dropdown_item,listOf("数字","开关","文本"))
                        setSelection(kinds.indexOf(c.optString("type")).coerceAtLeast(0));body.addView(this,-1,ui.dp(46))
                    }
                    val default=text(body,"默认值（开关填 true 或 false）",c.optString("default","0"))
                    val lo=text(body,"最小值",c.optString("min","0"))
                    val hi=text(body,"最大值",c.optString("max","1"))
                    val options=text(body,"文本选项（用逗号隔开）",c.names("options").joinToString(","))
                    group("用作以下功能的触发概率","links",root.obj("functions"))
                    changes.add {
                        val kind=kinds[spinner.selectedItemPosition]
                        c.put("type",kind).put("default",parse(kind,default.text.toString()))
                        if(kind=="number"){
                            c.put("min",lo.text.toString().toDouble()).put("max",hi.text.toString().toDouble())
                            require(c.getDouble("default") in c.getDouble("min")..c.getDouble("max")){"默认值需在范围内"}
                        }else {c.remove("min");c.remove("max")}
                        if(kind=="string")c.put("options",JSONArray(options.text.toString().split(',', '，').map{it.trim()}.filter{it.isNotEmpty()}))
                        else c.remove("options")
                        require(c.names("links").isEmpty() || kind=="number"&&c.getDouble("min")>=0&&c.getDouble("max")<=1){"概率需要 0 到 1 的数字"}
                    }
                }
            }
            val advanced=text(body,"附加字段（JSON，可选）",JSONObject(c.toString()).apply{
                for(k in listOf("name","note")+when(type){
                    "pages"->listOf("keys","modules")
                    "modules"->listOf("functions")
                    "profiles"->listOf("modules","values")
                    else->listOf("min","max","default","type","options","links")
                })remove(k)
            }.toString(2))
            body.addView(ui.chip("更新草稿",true){
                runCatching{
                    val uid=id?.text?.toString()?.trim() ?: key
                    require(page || uid.matches(Regex("[a-zA-Z0-9_-]{1,64}"))){"标识符使用字母、数字、下划线或短横线"}
                    require(page||key.isNotEmpty()||!draft.obj(type).has(uid)){"标识符已存在"}
                    require(name.text.isNotBlank()){"请输入名称"}
                    val extra=JSONObject(advanced.text.toString().ifBlank{"{}"})
                    changes.forEach{it()}
                    c.put("name",name.text.toString()).put("note",note.text.toString())
                    for(k in extra.ids())c.put(k,extra.opt(k))
                    if(page)pageList().put(key.toIntOrNull()?:pageList().length(),c) else draft.child(type).put(uid,c)
                    dialog.dismiss();refresh()
                }.onFailure{toast(it.message)}
            },-1,ui.dp(48))
            if(key.isNotBlank())body.addView(ui.chip("从草稿移除"){
                if(page)pageList().remove(key.toInt()) else draft.obj(type).remove(key)
                dialog.dismiss();refresh()
            },-1,ui.dp(44))
        }
    }
    private fun parse(kind:String,s:String):Any=when(kind){
        "number"->s.toDouble()
        "boolean"->s.toBooleanStrict()
        else->s
    }
    private fun toast(s:String?)=Toast.makeText(ctx,s?:"请检查输入",Toast.LENGTH_SHORT).show()
    fun open(){
        ui.sheet("玩法方案与设置页"){dialog,area,body->
            fun render(){
                body.removeAllViews()
                for((type,title) in sections){
                    body.addView(ui.label(title,16,true),-1,ui.dp(44))
                    val keys=if(type=="pages")(0 until pageList().length()).map{it.toString()} else draft.obj(type).ids()
                    ui.grid(body,keys.map { k->
                        val def=record(type,k)
                        ui.chip(def.optString("name",k),type=="profiles"&&k==draft.optString("default")){edit(type,k,::render)}
                    }+ui.chip("＋ 新建"){edit(type,"",::render)},2)
                }
            }
            render()
            area.addView(ui.chip("检查并保存玩法",true){
                runCatching {
                    val profiles=draft.obj("profiles")
                    val modules=draft.obj("modules")
                    val params=draft.obj("parameters")
                    require(profiles.length()>0){"请至少创建一个玩法方案"}
                    if(!profiles.has(draft.optString("default")))draft.put("default",profiles.ids().first())
                    fun verify(obj:JSONObject,k:String,src:JSONObject){
                        val bad=obj.names(k).filterNot(src::has)
                        require(bad.isEmpty()){obj.optString("name")+" 缺少 "+bad.joinToString()}
                    }
                    for(k in profiles.ids())verify(profiles.obj(k),"modules",modules)
                    for(k in modules.ids())verify(modules.obj(k),"functions",root.obj("functions"))
                    for(p in EngineRegistry.objects(pageList())){verify(p,"keys",params);verify(p,"modules",modules)}
                    val data=JSONObject().put("behavior",draft)
                    val fn=JSONObject(root.obj("functions").toString())
                    for(k in params.ids()){
                        val p=params.obj(k)
                        for(f in p.names("links"))fn.obj(f).put("probability","[self.params.$k]")
                        p.remove("links")
                    }
                    save(data.put("functions",fn));dialog.dismiss()
                }.onFailure{toast(it.message)}
            },-1,ui.dp(46))
        }
    }
}
