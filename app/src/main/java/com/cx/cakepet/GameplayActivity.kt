package com.cx.cakepet

import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONObject
import kotlin.math.roundToInt

class GameplayActivity:AppCompatActivity(){
    private val ui by lazy {StudioStyle(this)}
    private val role by lazy {intent.getStringExtra("role_id").orEmpty()}
    private lateinit var base:String
    private lateinit var b:Behavior130
    private lateinit var body:LinearLayout
    private lateinit var scroll:ScrollView
    private lateinit var action:TextView
    private lateinit var pack:RigPack
    private var page=""
    private var query=""
    private var returnY=0
    private var demo=0
    private var playing=true
    private var busy=false
    private var media:Job?=null
    private var refresh:Job?=null
    private val stills=mutableMapOf<String,Bitmap?>()
    private fun dp(n:Int)=ui.dp(n)
    private fun box(column:Boolean=true)=LinearLayout(this).apply{
        orientation=if(column)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        if(!column)gravity=Gravity.CENTER_VERTICAL
    }
    private fun label(value:String,size:Int=14,bold:Boolean=false,color:Int=ui.ink)=ui.label(value,size,bold,color).apply {
        gravity=Gravity.START or Gravity.CENTER_VERTICAL
        setSingleLine(false);maxLines=4
    }
    private fun weight()=LinearLayout.LayoutParams(0,-2,1f)
    private fun card(parent:LinearLayout=body,accent:Boolean=false):LinearLayout=box().apply{
        background=if(accent)ui.stage() else studioShape(ui.card,dp(18))
        setPadding(dp(14),dp(12),dp(14),dp(12))
        parent.addView(this,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
    }
    private fun View.tap(block:()->Unit){
        isFocusable=true;foreground=getDrawable(R.drawable.settings_row_ripple)
        setOnClickListener{if(!busy)block()}
    }
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        setContentView(R.layout.activity_gameplay)
        val inset=resources.getIdentifier("status_bar_height","dimen","android")
        findViewById<View>(R.id.status_bar_spacer).layoutParams.height=if(inset>0)resources.getDimensionPixelSize(inset) else dp(24)
        scroll=findViewById(R.id.game_scroll);body=findViewById(R.id.game_body);action=findViewById(R.id.game_action)
        findViewById<View>(R.id.iv_back).setOnClickListener{back()}
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){
            override fun handleOnBackPressed()=back()
        })
        page=state?.getString("page").orEmpty();query=state?.getString("query").orEmpty()
        demo=state?.getInt("demo")?:0;returnY=state?.getInt("indexY")?:0
        body.addView(ProgressBar(this),-1,dp(84))
        lifecycleScope.launch {
            val data=withContext(Dispatchers.IO){runCatching{
                val (base,plan)=requireNotNull(Behavior130.load(this@GameplayActivity,role))
                val source=RoleStore.descriptorForInstance(this@GameplayActivity,role)?.source ?: RoleSource.FILES
                val root=RoleLook130.apply(JSONObject(plan.doc.toString()),plan.state.obj("look"))
                Triple(base,plan,RigPack(applicationContext,base,source,root.put("decodeTarget",208)))
            }.getOrNull()}
            if(data==null || data.second.choices.isEmpty()){
                Toast.makeText(this@GameplayActivity,"此素材包没有可用的玩法",Toast.LENGTH_SHORT).show();finish();return@launch
            }
            base=data.first;b=data.second;pack=data.third
            draw(state?.getInt("scroll")?:0)
        }
    }
    override fun onSaveInstanceState(out:Bundle){
        super.onSaveInstanceState(out)
        out.putString("page",page);out.putString("query",query);out.putInt("demo",demo)
        out.putInt("scroll",scroll.scrollY);out.putInt("indexY",returnY)
    }
    private fun back(){
        if(busy)return
        if(page.isEmpty() || !::b.isInitialized)finish() else {page="";draw(returnY)}
    }
    private fun go(id:String){
        returnY=scroll.scrollY;page=id;demo=0;playing=true
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(body.windowToken,0)
        draw()
    }
    private fun draw(y:Int=0){
        media?.cancel()
        body.removeAllViews()
        val topic=PlayTopic.all(b).firstOrNull{it.id==page}
        findViewById<TextView>(R.id.tv_title).text=when(page){
            "profiles"->"切换玩法"
            else->topic?.title?:"玩法与互动"
        }
        action.visibility=View.GONE
        when{
            page=="profiles"->profiles()
            topic!=null->detail(topic)
            else->{page="";index()}
        }
        scroll.post{scroll.scrollTo(0,y)}
    }
    private fun persist(){
        b=Behavior130(b.doc,b.state)
        Behavior130.store(this,role,base,b.state,refresh=false)
        refresh?.cancel()
        refresh=lifecycleScope.launch {delay(220);applyLive()}
    }
    private fun applyLive(){
        refresh=null
        // Per-role behavior never invalidates an open shared appearance draft.
        PetService.instance?.refreshMaterialPack(base)
    }
    override fun onPause(){
        if(refresh!=null){refresh?.cancel();applyLive()}
        super.onPause()
    }
    private fun select(id:String,reset:Boolean=false){
        if(busy)return
        busy=true
        lifecycleScope.launch {
            try {
                val state=b.state.deep()
                if(reset)state.child("profiles").remove(id)
                else{
                    val config=withContext(Dispatchers.IO){PetConfig.forRole(applicationContext,role).getBlocking()}
                    val saved=state.child("profiles").child(b.id).child("settings")
                    val snapshot=GameplayPanel(this@GameplayActivity,role).snapshot(config)
                    for(k in snapshot.ids())saved.put(k,snapshot.get(k))
                }
                val next=Behavior130(b.doc,state.put("selected",id))
                GameplayPanel.activate(applicationContext,role,next)
                b=next;refresh?.cancel();refresh=null
                Behavior130.store(this@GameplayActivity,role,base,state,refresh=false)
                applyLive()
                page="";query="";draw()
            }finally{busy=false}
        }
    }
    private fun portrait(mode:String,parent:LinearLayout,size:Int):ImageView {
        val pic=ImageView(this).apply {scaleType=ImageView.ScaleType.FIT_CENTER}
        parent.addView(pic,LinearLayout.LayoutParams(dp(size),dp(size)).apply{marginEnd=dp(10)})
        pic.tag=mode
        return pic
    }
    private fun thumbnails(tiles:List<ImageView>){
        media?.cancel()
        media=lifecycleScope.launch {
            for(image in tiles){
                val mode=image.tag as String
                if(mode !in stills)stills[mode]=withContext(Dispatchers.Default){
                    val frames=RigModes.frames(mode,b.doc.obj("modes").obj(mode))
                    val key=frames?.optJSONObject(0)?.optString("res").orEmpty()
                    if(RigModes.token(key))pack.render(key,age=200,delay=700) else null
                }
                val picture=stills[mode]
                if(picture!=null)image.setImageBitmap(picture) else image.visibility=View.GONE
            }
        }
    }
    private fun cover(id:String)=when(id){
        "quiet"->"香箱睡";"classic"->"摸摸头";"party"->"高兴";"life"->"走路";else->"静坐"
    }
    private fun profileCard(id:String,picker:Boolean):ImageView{
        val p=b.profiles.obj(id)
        val active=id==b.id
        val tile=card(accent=active).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        val image=portrait(cover(id),tile,if(picker)62 else 76)
        val texts=box()
        if(!picker)texts.addView(label("当前玩法",12,true,ui.accent))
        texts.addView(label(p.optString("name",id),if(picker)16 else 19,true))
        texts.addView(label(p.optString("note"),12,false,ui.subtle).apply{setPadding(0,dp(4),0,0)})
        tile.addView(texts,weight())
        if(active&&picker)tile.addView(ui.label("✓",18,true,ui.accent),dp(32),dp(40))
        else tile.addView(ui.glyph("next"),dp(24),dp(36))
        tile.isSelected=active&&picker
        tile.tap {if(!picker)go("profiles") else if(active)back() else select(id)}
        return image
    }
    private fun profiles(){
        thumbnails(b.choices.map{profileCard(it,true)})
        body.addView(ui.chip("恢复「"+b.profile.optString("name",b.id)+"」预设"){
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("恢复当前方案？")
                .setMessage("此角色在当前方案下的调整会被清除，其他方案保持不变。")
                .setNegativeButton("取消",null).setPositiveButton("恢复"){_,_->select(b.id,true)}.show()
        },-1,dp(48))
    }
    private fun index(){
        action.visibility=View.VISIBLE;action.text="切换方案";action.tap{go("profiles")}
        val cover=profileCard(b.id,false)
        val topics=PlayTopic.all(b)
        val search=EditText(this).apply {
            hint="搜索玩法、动作或参数";textSize=14f;setSingleLine()
            setText(query);setSelection(query.length);setTextColor(ui.ink);setHintTextColor(ui.subtle)
            setPadding(dp(16),0,dp(12),0);background=studioShape(ui.card,dp(18))
        }
        body.addView(search,-1,dp(46))
        val list=box();body.addView(list)
        fun results(){
            list.removeAllViews()
            val shown=topics.filter{it.matches(b,query)}
            val images=mutableListOf(cover)
            for((name,items) in listOf("日常节奏" to shown.filter{it.id.startsWith("page:")},
                "互动玩法" to shown.filter{it.owner!=null},"更多" to shown.filter{it.id=="other"})){
                if(items.isEmpty())continue
                list.addView(label(name,14,true,ui.accent).apply{setPadding(dp(4),dp(12),0,dp(9))})
                val group=card(list).apply{setPadding(dp(10),dp(3),dp(10),dp(3))}
                for(t in items){
                    val row=box(false).apply{minimumHeight=dp(74);setPadding(0,dp(5),0,dp(5))}
                    val mode=t.demos.firstOrNull()?.names("clips")?.firstOrNull()
                    if(mode!=null)images.add(portrait(mode,row,56)) else row.addView(ui.glyph("adjust"),dp(56),dp(40))
                    val info=box()
                    info.addView(label(t.title,15,true))
                    val hint=t.note.ifEmpty{t.demos.joinToString(" · "){it.optString("title")}}.ifEmpty{"逐项设置角色行为"}
                    info.addView(label(hint,12,false,ui.subtle).apply{maxLines=2})
                    row.addView(info,weight())
                    if(t.owner!=null){
                        val on=t.owner in b.active
                        row.addView(ui.label(if(on)"已开启" else "未开启",11,true,if(on)getColor(R.color.cp_mint_ink) else ui.subtle).apply{
                            background=studioShape(if(on)getColor(R.color.cp_mint) else ui.quiet,dp(10))
                        },dp(52),dp(24))
                    }
                    row.addView(ui.glyph("next"),dp(24),dp(36))
                    row.tap{go(t.id)}
                    group.addView(row,-1,-2)
                }
            }
            if(shown.isEmpty())list.addView(ui.label("没有匹配的玩法",14,false,ui.subtle),-1,dp(90))
            thumbnails(images)
        }
        search.doAfterTextChanged{query=it.toString();results()}
        results()
    }
    private fun toggle(parent:LinearLayout,title:String,value:Boolean,save:(Boolean)->Unit){
        val row=box(false)
        row.addView(label(title,15,true),weight())
        val control=SwitchCompat(this).apply{
            isChecked=value;contentDescription=title
            setOnCheckedChangeListener{_,on->save(on)}
        }
        row.addView(control,-2,dp(48))
        row.tap{control.toggle()}
        parent.addView(row,-1,-2)
    }
    private fun slider(parent:LinearLayout,name:String,lo:Double,hi:Double,initial:Double,
                       note:String="",reset:(()->Unit)?=null,save:(Double)->Unit){
        if(!lo.isFinite()||!hi.isFinite()||lo>=hi)return
        val percent=hi<=1.0 && lo>=0
        val integral=lo%1==0.0 && hi%1==0.0 && !percent && hi-lo<=500 && initial%1==0.0 && name!="最短飞跃距离（身长）"
        val ticks=if(integral)(hi-lo).roundToInt().coerceAtLeast(1) else 100
        val row=box(false)
        val value=label("",15,true,ui.accent)
        fun display(x:Double){
            value.text=if(percent)"${(x*100).roundToInt()}%" else "%.2f".format(java.util.Locale.ROOT,x).trimEnd('0').trimEnd('.')
        }
        display(initial)
        row.addView(label(name,14,true),weight())
        row.addView(value)
        if(reset!=null)row.addView(ui.icon("undo","恢复"+name){reset();persist();draw(scroll.scrollY)},dp(40),dp(40))
        parent.addView(row,-1,dp(44))
        parent.addView(SeekBar(this).apply{
            contentDescription=name
            max=ticks
            progress=((initial-lo)/(hi-lo)*ticks).roundToInt().coerceIn(0,ticks)
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(v:SeekBar){}
                override fun onStopTrackingTouch(v:SeekBar){}
                override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){
                    if(!user)return
                    val x=lo+(hi-lo)*n/ticks
                    display(x);save(x);persist()
                }
            })
        },-1,dp(40))
        if(note.isNotBlank())parent.addView(label(note,12,false,ui.subtle).apply{setPadding(0,0,0,dp(8))})
    }
    private fun detail(t:PlayTopic){
        val on=t.owner==null || t.owner in b.active
        if(t.owner!=null){
            val switches=card().apply{setPadding(dp(14),dp(3),dp(14),dp(3))}
            toggle(switches,"在「"+b.profile.optString("name",b.id)+"」中启用",on){
                b.options.child("modules").put(t.owner,it);persist();draw()
            }
        }
        if(t.demos.isNotEmpty())showcase(t)
        if(!on){
            body.addView(label("已暂停这项玩法。重新开启后沿用原来的设置。",13,false,ui.subtle))
            return
        }
        for(p in t.pages){
            val keys=p.names("keys").filter{it in t.keys(b)}
            if(keys.isEmpty())continue
            val pane=card()
            if(t.title!=p.optString("name"))pane.addView(label(p.optString("name"),16,true))
            if(p.optString("note").isNotEmpty())pane.addView(label(p.optString("note"),13,false,ui.subtle))
            for(k in keys){
                val param=b.parameters.obj(k)
                val name=param.optString("name",k)
                val values=b.options.child("values")
                when(param.optString("type")){
                    "boolean"->toggle(pane,name,b.values.optBoolean(k)){values.put(k,it);persist()}
                    "string"->{
                        pane.addView(label(name,14,true))
                        val options=param.names("options")
                        if(options.isEmpty())pane.addView(EditText(this).apply{
                            setText(b.values.optString(k))
                            doAfterTextChanged{values.put(k,it.toString());persist()}
                        }) else ui.grid(pane,options.map{v->ui.chip(v,b.values.optString(k)==v){
                            values.put(k,v);persist();draw(scroll.scrollY)
                        }},2)
                    }
                    else->slider(pane,name,param.optDouble("min",0.0),param.optDouble("max",1.0),
                        b.values.optDouble(k),param.optString("note"),{values.remove(k)}){values.put(k,it)}
                }
            }
        }
        if(t.owner=="meals"){
            val pane=card()
            pane.addView(label("飞跃策略",16,true))
            val s=b.options.child("settings")
            val strategy=b.settings.optString("forageStrategy","smart")
            ui.grid(pane,listOf("free" to "自由飞扑","smart" to "智能分流","avoid" to "主动避让","far" to "远距离优先").map{(key,n)->
                ui.chip(n,strategy==key){s.put("forageStrategy",key);persist();draw(scroll.scrollY)}
            },2)
            fun setting(k:String,n:String,lo:Double,hi:Double,default:Double)=slider(pane,n,lo,hi,
                b.settings.optDouble(k,default),reset={s.remove(k)}){s.put(k,it)}
            if(strategy!="free"){
                setting("forageMinDistance","最短飞跃距离（身长）",0.0,8.0,1.0)
                setting("forageLeapInterval","飞跃间隔（秒）",0.0,60.0,3.0)
                setting("forageLandingRange","落点避让范围（身长）",.25,4.0,1.0)
                if(strategy!="avoid")setting("forageLandingLimit","同一落点上限",1.0,10.0,2.0)
            }
        }
        if(t.functions.isNotEmpty()){
            val pane=card()
            val items=box()
            val head=ui.chip("单项行为  ·  "+t.functions.size+"   ▾"){}
            if(t.id!="other"){
                items.visibility=View.GONE
                head.tap{
                    val open=items.visibility!=View.VISIBLE
                    items.visibility=if(open)View.VISIBLE else View.GONE
                    head.text="单项行为  ·  "+t.functions.size+if(open)"   ▴" else "   ▾"
                }
                pane.addView(head,-1,dp(44))
            }
            pane.addView(items)
            for(k in t.functions)toggle(items,b.doc.obj("functions").obj(k).optString("name",k),b.enabled(k)){
                b.options.child("functions").put(k,it);persist()
            }
        }
    }
    private fun showcase(t:PlayTopic){
        val pane=card(accent=true)
        val scene=FrameLayout(this)
        pane.addView(scene,-1,dp(if(resources.configuration.screenHeightDp<490)115 else 150))
        val panel=box(false)
        val tabs=box(false)
        val rail=HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=false;addView(tabs)}
        panel.addView(rail,weight());pane.addView(panel)
        val controls=FrameLayout(this)
        panel.addView(controls,dp(44),dp(44))
        fun play(index:Int){
            demo=index
            media?.cancel();scene.removeAllViews();tabs.removeAllViews()
            for((i,item) in t.demos.withIndex()){
                val tab=ui.chip(item.optString("title","演示"),i==index){play(i)}
                tabs.addView(tab,LinearLayout.LayoutParams(-2,dp(40)).apply{marginEnd=dp(5)})
                if(i==index)rail.post{rail.smoothScrollTo((tab.left+tab.width/2-rail.width/2).coerceAtLeast(0),0)}
            }
            val example=t.demos[index]
            val partner=example.optString("partner")
            val travel=example.optString("travel")
            val clips=example.names("clips")
            val actors=if(partner.isEmpty())listOf(clips) else listOf(clips,listOf(partner))
            val pictures=actors.mapIndexed{index,_->
                ImageView(this).apply{
                    scaleType=ImageView.ScaleType.FIT_CENTER
                    if(index==1 && travel!="queue")scaleX=-1f
                    scene.addView(this,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
                }
            }
            media=lifecycleScope.launch{
                coroutineScope{
                    val start=SystemClock.uptimeMillis()
                    actors.forEachIndexed{index,sequence->
                        launch actor@{
                            val frames=sequence.flatMap{mode->EngineRegistry.objects(RigModes.frames(mode,b.doc.obj("modes").obj(mode)))}
                                .filter{RigModes.token(it.optString("res"))}
                            if(frames.isEmpty()){
                                scene.addView(ui.label("当前素材没有可演示的骨骼帧"),-1,-1)
                                return@actor
                            }
                            val times=frames.map{(it.optJSONArray("delay")?.optLong(0,140)?:it.optLong("delay",140)).coerceIn(20,60000)}
                            val total=times.sum()
                            val player=RigPack.nextId()
                            var elapsed=0L
                            var then=start
                            while(isActive){
                                val now=SystemClock.uptimeMillis()
                                if(!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){then=now;delay(200);continue}
                                if(!playing && pictures[index].drawable!=null){then=now;delay(80);continue}
                                elapsed+=now-then;then=now
                                var age=elapsed%total
                                var i=0
                                while(i<times.lastIndex && age>=times[i])age-=times[i++]
                                val bitmap=withContext(Dispatchers.Default){
                                    pack.render(frames[i].getString("res"),player,age,times[i],now=start+elapsed)
                                }
                                val image=pictures[index]
                                image.setImageBitmap(bitmap)
                                val phase=(elapsed%3600)/3600f
                                val sign=if(index==0)-1 else 1
                                val x=when(travel){
                                    "meet"->sign*(.30f-.15f*minOf(phase*1.6f,1f))
                                    "queue"->sign*.16f+(phase-.5f)*.30f
                                    "walk"->(phase-.5f)*.46f
                                    else->if(actors.size>1)sign*.21f else 0f
                                }
                                image.translationX=scene.width*x
                                delay(66)
                            }
                        }
                    }
                }
            }
        }
        fun transport(){
            controls.removeAllViews()
            controls.addView(ui.icon(if(playing)"pause" else "play",if(playing)"暂停演示" else "播放演示"){
                playing=!playing;transport()
            },-1,-1)
        }
        transport();play(demo.coerceIn(t.demos.indices))
    }
}
