package com.cx.cakepet

import androidx.core.widget.doAfterTextChanged
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONObject
import kotlin.math.roundToInt

internal class GameplayPanel(private val host:AppCompatActivity,private val role:String) {
    private val ui=StudioStyle(host)
    private fun native(c:PetConfigData)=JSONObject().apply {
        put("throwEnabled",c.throwEnabled);put("gravityEnabled",c.gravityEnabled);put("reboundEnabled",c.reboundEnabled)
        put("autoForage",c.autoForage);put("wallClimb",c.wallClimb);put("leapEnabled",c.leapEnabled)
        put("moveEnabled",c.moveEnabled);put("feedingEnabled",c.feedingEnabled);put("thinkingEnabled",c.thinkingEnabled)
        put("snapEnabled",c.snapEnabled);put("feedGrowEnabled",c.feedGrowEnabled);put("forageLeap",c.forageLeap)
        put("forageLeapProbability",c.forageLeapProbability.toDouble())
    }
    companion object {
        suspend fun activate(ctx:android.content.Context,role:String,b:Behavior130) {
            val s=b.settings
            PetConfig.forRole(ctx,role).update { c->
                c.copy(throwEnabled=s.optBoolean("throwEnabled",c.throwEnabled),
                    gravityEnabled=s.optBoolean("gravityEnabled",c.gravityEnabled),
                    reboundEnabled=s.optBoolean("reboundEnabled",c.reboundEnabled),
                    moveEnabled=s.optBoolean("moveEnabled",c.moveEnabled),
                    feedingEnabled=s.optBoolean("feedingEnabled",c.feedingEnabled),
                    feedGrowEnabled=s.optBoolean("feedGrowEnabled",c.feedGrowEnabled),
                    autoForage=s.optBoolean("autoForage",c.autoForage),
                    wallClimb=s.optBoolean("wallClimb",c.wallClimb),
                    leapEnabled=s.optBoolean("leapEnabled",c.leapEnabled),
                    forageLeap=s.optBoolean("forageLeap",c.forageLeap),
                    forageLeapProbability=s.optDouble("forageLeapProbability",c.forageLeapProbability.toDouble()).coerceIn(0.0,1.0).toFloat(),
                    thinkingEnabled=s.optBoolean("thinkingEnabled",c.thinkingEnabled),
                    snapEnabled=s.optBoolean("snapEnabled",c.snapEnabled))
            }
        }
    }
    fun open(){
        host.lifecycleScope.launch {
            val loaded=withContext(Dispatchers.IO){runCatching{Behavior130.load(host,role)}.getOrNull()}
            if(loaded==null || loaded.second.choices.isEmpty())
                Toast.makeText(host,"此素材包尚未创建玩法方案",Toast.LENGTH_SHORT).show()
            else show(loaded.first,loaded.second){}
        }
    }
    fun bind(button:TextView,settings:Boolean=false){
        host.lifecycleScope.launch {
            val result=withContext(Dispatchers.IO){runCatching{Behavior130.load(host,role)}.getOrNull()}
            if(result==null || result.second.choices.isEmpty()){button.visibility=View.GONE;return@launch}
            val (base,b)=result
            button.visibility=View.VISIBLE
            button.text="玩法方案  ·  "+b.profile.optString("name",b.id)+"   ›"
            button.setOnClickListener { show(base,b){ bind(button,settings) } }
            if(settings){
                val sections=mapOf("motion" to R.id.row_movement,"snap" to R.id.row_snap_mode,
                    "feed" to R.id.row_feeding_mode,"forage" to R.id.row_forage,
                    "random" to R.id.row_random_mode,"thinking" to R.id.row_thinking_mode)
                for((key,id) in sections){
                    val controls=b.localModules.filter{ key in b.modules.obj(it).names("sections") }
                    val hide=key in b.hidden || controls.isNotEmpty() && controls.none{it in b.active}
                    host.findViewById<View>(id)?.visibility=if(hide)View.GONE else View.VISIBLE
                }
            }
        }
    }
    private fun show(base:String,initial:Behavior130,refresh:()->Unit) {
        var b=initial
        var changed=false
        ui.sheet("玩法与互动"){ dialog,_,list->
            fun heading(s:String,note:String=""){
                list.addView(ui.label(s,15,true).apply{setPadding(0,ui.dp(16),0,ui.dp(5))})
                if(note.isNotBlank())list.addView(ui.label(note,12,false,ui.subtle))
            }
            fun redraw(){
                val current=b
                list.removeAllViews()
                ui.grid(list,b.choices.map { key->
                    ui.chip(b.profiles.obj(key).optString("name",key),key==b.id){
                        if(key!=b.id){
                            val snapshot=native(PetConfig.forRole(host,role).getBlocking())
                            val old=b.options.child("settings")
                            if(!changed || b.id==initial.id)for(k in snapshot.ids())old.put(k,snapshot.get(k))
                            b.state.put("selected",key)
                            b=Behavior130(b.doc,b.state);changed=true;redraw()
                        }
                    }
                },2)
                list.addView(ui.label(b.profile.optString("note"),13,false,ui.subtle))
                fun toggle(label:String,selected:Boolean,update:(Boolean)->Unit){
                    list.addView(CheckBox(host).apply {
                        text=label;isChecked=selected;minHeight=ui.dp(44)
                        setOnCheckedChangeListener{_,v->update(v)}
                    })
                }
                fun slider(name:String,min:Double,max:Double,start:Double,save:(Double)->Unit){
                    val label=ui.label(name)
                    list.addView(label)
                    val steps=when{ name=="同一落点上限"->9; max-min in 10.0..500.0->(max-min).roundToInt();else->100 }
                    fun display(n:Double){label.text=name+"   "+if(max<=1 && min>=0)"${(n*100).roundToInt()}%" else "%.2f".format(java.util.Locale.ROOT,n).trimEnd('0').trimEnd('.')}
                    display(start)
                    list.addView(SeekBar(host).apply {
                        contentDescription=name
                        this.max=steps
                        progress=if(max>min)((start-min)/(max-min)*steps).roundToInt().coerceIn(0,steps) else 0
                        setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                            override fun onStartTrackingTouch(v:SeekBar){}
                            override fun onStopTrackingTouch(v:SeekBar){}
                            override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){
                                if(user){val x=min+(max-min)*n/steps;display(x);save(x)}
                            }
                        })
                    },-1,ui.dp(42))
                }
                heading("功能模块")
                ui.grid(list,b.localModules.map { key->
                    ui.chip(b.modules.obj(key).optString("name",key),key in b.active){
                        b.options.child("modules").put(key,key !in b.active)
                        b=Behavior130(b.doc,b.state);redraw()
                    }
                },2)
                val examples=b.active.flatMap { EngineRegistry.objects(b.modules.obj(it).optJSONArray("previews")) }
                if(examples.isNotEmpty()){
                    heading("互动预览")
                    ui.grid(list,examples.map {example->
                        ui.chip("▷  "+example.optString("title","预览")){preview(base,b,example)}
                    },2)
                }
                for(page in EngineRegistry.objects(b.spec.optJSONArray("pages")).filter(b::visible)){
                    val keys=page.names("keys").filter { b.values.has(it) && it !in b.hidden }
                    if(keys.isEmpty())continue
                    heading(page.optString("name"),page.optString("note"))
                    for(k in keys){
                        val p=b.parameters.obj(k)
                        val name=p.optString("name",k)
                        val value=b.options.child("values")
                        when(p.optString("type")){
                            "boolean"->toggle(name,b.values.optBoolean(k)){value.put(k,it)}
                            "string"->{
                                val names=p.names("options")
                                list.addView(ui.label(name))
                                if(names.isNotEmpty())ui.grid(list,names.map { v->ui.chip(v,v==b.values.optString(k)){
                                    value.put(k,v);b=Behavior130(b.doc,b.state);redraw()
                                } },2)
                                else list.addView(EditText(host).apply { setText(b.values.optString(k))
                                    doAfterTextChanged { value.put(k,it.toString()) }
                                })
                            }
                            else->slider(name,p.optDouble("min",0.0),p.optDouble("max",1.0),b.values.optDouble(k)){value.put(k,it)}
                        }
                    }
                }
                if("meals" in b.active){
                    heading("飞跃策略","同一落点拥挤时，其他伙伴可以沿边走过去。")
                    val s=b.options.child("settings")
                    ui.grid(list,listOf("free" to "自由飞扑","smart" to "智能分流","avoid" to "主动避让","far" to "远距离优先").map{(k,n)->
                        ui.chip(n,b.settings.optString("forageStrategy","smart")==k){
                            s.put("forageStrategy",k);b=Behavior130(b.doc,b.state);redraw()
                        }
                    },2)
                    fun setting(k:String,n:String,lo:Double,hi:Double,default:Double)=slider(n,lo,hi,b.settings.optDouble(k,default)){s.put(k,it)}
                    setting("forageMinDistance","最短飞跃距离（身长）",0.0,8.0,1.0)
                    setting("forageLeapInterval","飞跃间隔（秒）",0.0,60.0,3.0)
                    setting("forageLandingRange","落点避让范围（身长）",.25,4.0,1.0)
                    setting("forageLandingLimit","同一落点上限",1.0,10.0,2.0)
                }
                list.addView(ui.chip("逐项管理功能"){
                    ui.sheet("本方案的功能"){_,_,box->
                        val fs=current.doc.obj("functions")
                        for(k in fs.ids().filter{current.available(it)&&current.supported(fs.obj(it))}){
                            box.addView(CheckBox(host).apply {
                                text=fs.obj(k).optString("name",k);isChecked=current.enabled(k)
                                setOnCheckedChangeListener{_,on->current.options.child("functions").put(k,on)}
                            })
                        }
                    }
                },-1,ui.dp(46))
                list.addView(ui.chip("恢复本方案预设"){
                    b.state.child("profiles").remove(b.id);changed=true;b=Behavior130(b.doc,b.state);redraw()
                },-1,ui.dp(46))
            }
            redraw()
            dialog.setOnDismissListener {
                host.lifecycleScope.launch{
                    if(changed)activate(host,role,b)
                    Behavior130.store(host,role,base,b.state)
                    refresh()
                }
            }
        }
    }
    private fun preview(base:String,b:Behavior130,example:JSONObject){
        val first=example.names("clips")
        val partner=example.optString("partner")
        val actors=if(partner.isBlank())listOf(first) else listOf(first,listOf(partner))
        ui.sheet(example.optString("title","互动预览")){ dialog,_,list->
            val stage=FrameLayout(host)
            list.addView(stage,-1,ui.dp(168))
            val images=actors.mapIndexed { index,_->
                ImageView(host).apply {
                    scaleType=ImageView.ScaleType.FIT_CENTER
                    if(index==1 && example.optString("travel")!="queue")scaleX=-1f
                    stage.addView(this,FrameLayout.LayoutParams(ui.dp(124),ui.dp(148),android.view.Gravity.CENTER))
                }
            }
            val job=host.lifecycleScope.launch {
                val pack=withContext(Dispatchers.IO){
                    val doc=RoleLook130.apply(JSONObject(b.doc.toString()),b.state.obj("look"))
                    RigPack(host.applicationContext,base,RoleStore.descriptorForInstance(host,role)?.source ?: RoleSource.FILES,
                        doc.put("decodeTarget",180))
                }
                val start=android.os.SystemClock.uptimeMillis()
                actors.forEachIndexed { index,clips->
                    launch {
                        val player=RigPack.nextId()
                        val frames=clips.flatMap { mode->
                            EngineRegistry.objects(RigModes.frames(mode,b.doc.obj("modes").obj(mode)))
                        }.filter{RigModes.token(it.optString("res"))}
                        if(frames.isEmpty()){
                            list.addView(ui.label("此动作没有可预览的骨骼帧"))
                            return@launch
                        }
                        val times=frames.map { (it.optJSONArray("delay")?.optLong(0,140L) ?: it.optLong("delay",140L)).coerceIn(20,60000) }
                        val total=times.sum()
                        while(isActive){
                            val now=android.os.SystemClock.uptimeMillis()
                            val elapsed=now-start
                            var age=elapsed%total
                            var i=0
                            while(i<times.lastIndex && age>=times[i])age-=times[i++]
                            val bitmap=withContext(Dispatchers.Default){
                                pack.render(frames[i].getString("res"),player,age,times[i],now=now)
                            }
                            images[index].setImageBitmap(bitmap)
                            if(actors.size>1){
                                val phase=(elapsed%3600)/3600f
                                val sign=if(index==0)-1 else 1
                                val x=when(example.optString("travel")){
                                    "meet"->sign*(.30f-.15f*minOf(phase*1.6f,1f))
                                    "queue"->sign*.16f+(phase-.5f)*.30f
                                    else->sign*.20f
                                }
                                images[index].translationX=stage.width*x
                            }
                            delay(66)
                        }
                    }
                }
            }
            dialog.setOnDismissListener { job.cancel() }
        }
    }
}
