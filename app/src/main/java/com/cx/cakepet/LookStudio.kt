package com.cx.cakepet

import android.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/** Sparse patches belong to a mode or a frame occurrence. Shared poses are never rewritten. */
internal class LookSelection {
    var mode = "静坐"
    var index = 0
    var scope = 0
    var cue = 0
    val extra=linkedSetOf<Int>()
    val selected = linkedSetOf<String>()
    var left = true
    var right = true

    fun owners(doc: JSONObject): List<JSONObject> {
        val modes = doc.getJSONObject("modes")
        val action = modes.optJSONObject(mode)
        return when (scope) {
            0 -> listOf(doc.child("appearance"))
            1 -> listOfNotNull(action)
            2 -> selected.mapNotNull { modes.optJSONObject(it) }
            else -> (setOf(index)+extra).mapNotNull {action?.optJSONArray("keyframes")?.optJSONObject(it)}
        }
    }
    fun patches(doc: JSONObject) = owners(doc).map { if (scope == 0) it else it.child("look") }
    fun eyeOwner(owner: JSONObject): JSONObject {
        if (scope != 3 || cue == 0) return owner
        val points = owner.list("eyeCues")
        for (i in 0 until points.length()) {
            val point = points.optJSONObject(i) ?: continue
            if (point.optInt("at") == cue) return point
        }
        return JSONObject().put("at",cue).also { points.put(it) }
    }
    fun setEye(doc: JSONObject, key: String, value: Any) {
        owners(doc).forEach { owner ->
            val eyes = eyeOwner(owner).child("eyes")
            if (!eyes.has("independent") && !eyes.has("right") && eyes.has("left")) eyes.put("right",eyes.get("left"))
            eyes.put("independent",true)
            if (key == "transition") eyes.put(key,value)
            else for (side in listOfNotNull("left".takeIf { left }, "right".takeIf { right })) {
                if (key == "type") eyes.put(side,value) else eyes.child(side+"Values").put(key,value)
            }
        }
    }
    /** Split a shared legacy value before clearing one side. A cue is independent of its parent. */
    fun clearEye(doc:JSONObject, key:String) {
        owners(doc).forEach { base->
            val owner=if(scope==3&&cue>0)base.optJSONArray("eyeCues")?.objects()
                ?.firstOrNull { it.optInt("at")==cue }?:return@forEach else base
            val data=owner.optJSONObject("eyes")?:return@forEach
            val defaults=owner.optJSONObject("defaultEyes")
            fun type(values:JSONObject?,side:String):Any? =
                values?.opt(side) ?: if(side=="right"&&values?.optBoolean("independent")!=true)values?.opt("left") else null
            if(key=="transition")data.put(key,defaults?.opt(key))
            else {
                if(key=="type"&&!data.has("right"))data.put("right",type(data,"right"))
                for(side in listOf("left","right")) {
                    val selected=if(side=="left")left else right
                    if(key=="type") {
                        if(selected)data.put(side,type(defaults,side))
                    } else {
                        val source=if(selected)defaults else data
                        val value=source?.optJSONObject(side+"Values")?.opt(key)?:source?.opt(key)
                        val fields=data.child(side+"Values")
                        fields.put(key,value)
                        if(fields.length()==0)data.remove(side+"Values")
                    }
                }
                if(key=="type")data.put("independent",true) else data.remove(key)
            }
            if(data.keys().asSequence().none { it!="independent" })owner.remove("eyes")
        }
    }
}

private fun JSONObject.list(key:String) = optJSONArray(key) ?: JSONArray().also { put(key,it) }
private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONObject.cloneJson() = JSONObject(toString())

internal class LookStudio(
    private val host: RolePackEditorActivity,
    private val packId: String,
    private val dir: File,
    private val pictures:MutableMap<String,File>,
    private val read: () -> JSONObject,
    private val update: (JSONObject) -> Unit,
    private val references:(String)->List<String>,
    private val importPicture: () -> Unit
) : DefaultLifecycleObserver {
    private val selection = LookSelection()
    private var tab = 5
    private var category = 0
    private var frameTime = 0L
    private var overlay = false
    private var mirror = false
    private var baseOnly = false
    private var playing = false
    private var started = false
    private var player = RigPack.nextId()
    private var pack: RigPack? = null
    private val renderer = RigPlayback()
    private val undo = java.util.ArrayDeque<JSONObject>()
    private val redo = java.util.ArrayDeque<JSONObject>()
    private val palettes = RigPresets.palettes(host)
    private val doc get() = read()
    private val form get() = doc.optJSONObject("appearance") ?: JSONObject()
    private val modes get() = doc.getJSONObject("modes")
    private val enabled get() = form.optBoolean("skeletonEnabled",true)
    private val choices get() = modes.keys().asSequence().filter {
        modes.optJSONObject(it)?.has("keyframes") == true
    }.toList()
    private val keys get() = modes.optJSONObject(selection.mode)?.optJSONArray("keyframes") ?: JSONArray()
    private lateinit var preview: StudioViewport
    private lateinit var tools: LinearLayout
    private val sections = box(true).apply { setPadding(px(2),px(2),px(2),px(18)) }
    private var group: LinearLayout? = null
    private val details get() = group ?: sections
    private val expansion = mutableMapOf<Pair<Int,String>,Boolean>()
    private val tabScroll = mutableMapOf<Int,Int>()
    private val previewPanel = box(true)
    private val handle = FrameLayout(host)
    private val workspace = box(true)
    private var wide = false
    private lateinit var timeline: SeekBar
    private lateinit var label: TextView
    private var last = 0L
    private var copied: JSONObject? = null
    private var customFood = false
    private var editingProp = ""
    private var staged = false
    private fun px(n:Int) = (n * host.resources.displayMetrics.density).roundToInt()
    private fun note(s:String) = Toast.makeText(host,s,Toast.LENGTH_SHORT).show()
    private fun box(vertical:Boolean=false) = LinearLayout(host).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun text(s:String) = TextView(host).apply {
        text = s
        textSize = 13f
        setTextColor(host.getColor(R.color.cp_text))
        setPadding(px(6),px(5),px(6),px(5))
    }
    private fun button(s:String, active:Boolean=false, click:()->Unit) = ui.chip(s,active,click).apply {
        minHeight=px(40)
        isSingleLine=false
        maxLines=2
        setPadding(px(8),px(3),px(8),px(3))
    }
    private fun row(parent:LinearLayout, vararg views:View) {
        val line=box()
        views.forEach { line.addView(it,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=px(2) }) }
        parent.addView(line,-1,-2)
    }
    private fun strip(parent:LinearLayout, views:List<View>) {
        val line=box()
        views.forEach { line.addView(it,LinearLayout.LayoutParams(-2,-2).apply { marginEnd=px(4) }) }
        parent.addView(HorizontalScrollView(host).apply { isHorizontalScrollBarEnabled=false; addView(line) },-1,-2)
    }
    private fun pick(title:String, names:List<String>, result:(Int)->Unit) {
        if(names.isEmpty()) { note("暂无可选内容"); return }
        AlertDialog.Builder(host).setTitle(title).setItems(names.toTypedArray()) { _,i -> result(i) }
            .setNegativeButton("取消",null).show()
    }
    private fun changed(reset:Boolean=true) {
        historyButtons()
        if(keys.length()>0)selection.index=selection.index.coerceIn(0,keys.length()-1)
        renderer.cancel()
        pack=null
        player=RigPack.nextId()
        if(reset) rebuild() else render()
    }
    private fun edit(reset:Boolean=true, action:(JSONObject)->Unit) {
        if(staged) return
        if(selection.scope==3 && (playing||playIndex!=selection.index||selection.cue>0)){
            playing=false;playIndex=selection.index
            frameTime=(duration(keys.getJSONObject(playIndex))*selection.cue+99)/100
            renderer.cancel();transport()
        }
        if(sampling) {
            val draft=draft()
            action(draft)
            trial=draft
            pack=null
            render()
            return
        }
        stopTrial()
        val original=doc
        val next=draft()
        action(next)
        val different=listOf("appearance","wardrobe","foodImages").any { k->
            original.opt(k)!==next.opt(k) && original.opt(k).toString()!=next.opt(k).toString()
        } || changedModes().any { k-> modes.opt(k).toString()!=next.getJSONObject("modes").opt(k).toString() }
        if(!different){changed(reset);return}
        revision++
        undo.addLast(original)
        while(undo.size>16) undo.removeFirst()
        redo.clear()
        update(next)
        changed(reset)
    }
    private fun history(back:Boolean) {
        if(staged)return
        val from=if(back) undo else redo
        if(from.isEmpty()) { note(if(back)"已经是最初状态" else "没有可重做的修改");return }
        (if(back) redo else undo).addLast(doc)
        stopTrial();revision++;update(from.removeLast())
        changed()
    }
    fun publishing(value:Boolean) { staged=value;historyButtons() }
    private val ui=StudioStyle(host)
    private val art=StudioArt(host,packId,dir,pictures)
    private var revision=0L
    private val stage=FrameLayout(host)
    private val topBar=box()
    private val tabs=box()
    private val range=box()
    private val body=ScrollView(host)
    private val sheet=box(true)
    private var plain=false
    private var rate=1f
    private var looping=true
    private var expressionScope=1
    private var otherScope=0
    private var priorMode="静坐"
    private var fine=false
    private var split=false
    private var customPosition=false
    private var geometry=emptyMap<Int,FloatArray>()
    private val recent=linkedSetOf<String>()
    private var film:HorizontalScrollView?=null
    private val bar get()=host.findViewById<LinearLayout>(R.id.title_bar)
    private lateinit var page:LinearLayout
    private lateinit var outer:ScrollView
    private val preferences=host.getSharedPreferences("studio-layout",0)
    private var fraction=preferences.getFloat("height",.29f).coerceIn(.22f,.58f)
    private var playIndex=0
    private var frameMark:TextView?=null
    private var priorFrame=0
    private var priorPlay=0
    private var priorCue=0
    private var priorTime=0L
    private fun historyButtons(){
        for(i in 0..1)topBar.getChildAt(i)?.apply{
            isEnabled=!staged && (if(i==0)undo else redo).isNotEmpty()
            alpha=if(isEnabled)1f else .32f
        }
    }
    private fun rememberHeight(){preferences.edit().putFloat("height",fraction).apply()}
    // Defer the resize until the scroll container has finished laying out its children.
    private val fitWorkspace=Runnable {
        val wasWide=wide
        measureStage()
        if (wasWide!=wide) transport()
    }
    private val resize=View.OnLayoutChangeListener { v,l,t,r,b,ol,ot,or,ob ->
        if (r-l!=or-ol || b-t!=ob-ot) {
            v.removeCallbacks(fitWorkspace)
            v.post(fitWorkspace)
        }
    }
    private fun measureStage(){
        val h=outer.height-outer.paddingBottom-outer.paddingTop
        if(h<=0)return
        val twoColumns=outer.width>=px(600) && outer.width>h
        if (wide!=twoColumns) {
            wide=twoColumns
            workspace.orientation=if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            handle.visibility=if(wide) View.GONE else View.VISIBLE
            previewPanel.layoutParams=if(wide) LinearLayout.LayoutParams(0,-1,.46f).apply {marginEnd=px(8)}
                else LinearLayout.LayoutParams(-1,-2)
            sheet.layoutParams=if(wide) LinearLayout.LayoutParams(0,-1,.54f) else LinearLayout.LayoutParams(-1,-2)
        }
        val baseHeight=(h-px(3)).coerceAtLeast(1)
        val controls=if(enabled && keys.length()>0)px(44) else 0
        val available=baseHeight-controls
        val canvas=when {
            wide -> available.coerceAtLeast(1)
            controls==0 -> (h*.48f).toInt()
            else -> (h*fraction).toInt().coerceIn(minOf(px(116),h/3),maxOf(px(116),available-px(230)))
        }
        val editorHeight=if(wide) -1 else (available-canvas-px(20)).coerceAtLeast(px(175))
        if(workspace.layoutParams.height!=(if(wide)baseHeight else -2))
            workspace.layoutParams=workspace.layoutParams.apply {height=if(wide)baseHeight else -2}
        if(sheet.layoutParams.height!=editorHeight)sheet.layoutParams=sheet.layoutParams.apply {height=editorHeight}
        if(stage.layoutParams.height!=canvas)stage.layoutParams=stage.layoutParams.apply {height=canvas}
    }
    fun attach(parent:LinearLayout,publish:View,menu:View) {
        page=parent
        outer=host.findViewById(R.id.editor_scroll)
        parent.setPadding(px(9),px(3),px(9),0)
        preview=StudioViewport(host).apply {contentDescription="形象预览"}
        stage.clipToOutline=true
        parent.addView(workspace,-1,-2)
        workspace.addView(previewPanel,-1,-2)
        previewPanel.addView(stage,-1,px(180))
        tools=box(true)
        previewPanel.addView(tools,-1,-2)
        handle.addView(View(host).apply {background=studioShape(ui.subtle,px(3));alpha=.42f},
            FrameLayout.LayoutParams(px(38),px(4),Gravity.CENTER))
        var y=0f
        var start=0f
        handle.contentDescription="上下拖动调整预览大小"
        handle.setOnClickListener {fraction=if(fraction>.35f).29f else .45f;rememberHeight();measureStage()}
        handle.setOnTouchListener { v,e->
            when(e.actionMasked) {
                0->{y=e.rawY;start=fraction;v.parent.requestDisallowInterceptTouchEvent(true)}
                2->{fraction=(start+(e.rawY-y)/outer.height.coerceAtLeast(1)).coerceIn(.22f,.58f);measureStage()}
                1->{if(kotlin.math.abs(e.rawY-y)<px(3))v.performClick()else rememberHeight();v.parent.requestDisallowInterceptTouchEvent(false)}
                3->{fraction=start;measureStage()}
            }; true
        }
        previewPanel.addView(handle,-1,px(20))
        sheet.background=studioShape(ui.card,px(21))
        sheet.setPadding(px(6),px(6),px(6),0)
        sheet.addView(tabs,-1,px(46))
        sheet.addView(range,-1,-2)
        body.addView(sections,-1,-2)
        body.isVerticalScrollBarEnabled=true
        sheet.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        workspace.addView(sheet,-1,px(280))
        outer.addOnLayoutChangeListener(resize)
        measureStage()
        bar.addView(topBar)
        topBar.addView(ui.icon("undo","撤销"){history(true)},px(35),px(40))
        topBar.addView(ui.icon("redo","重做"){history(false)},px(35),px(40))
        topBar.addView(publish,-2,px(38))
        topBar.addView(menu,px(39),px(40))
        historyButtons()
        selection.mode=choices.firstOrNull {it=="静坐"}?:choices.firstOrNull().orEmpty()
        playing=true
        host.lifecycle.addObserver(this)
        rebuild()
    }
    override fun onStart(owner:LifecycleOwner) { started=true;render() }
    override fun onStop(owner:LifecycleOwner) { started=false;stopLoop() }
    private fun stopLoop(){preview.removeCallbacks(tick);renderer.cancel();last=0}
    fun close() {
        host.lifecycle.removeObserver(this)
        started=false
        stopTrial()
        stopLoop()
        outer.removeOnLayoutChangeListener(resize)
        outer.removeCallbacks(fitWorkspace)
        bar.removeView(topBar)
        page.setPadding(px(16),px(16),px(16),px(16))
        page.layoutParams=page.layoutParams.apply{height=-2}
        art.clear()
    }
    // Only completed, settled pictures may be reused. Model edits and live timelines
    // always render, even when the editor still points at the same occurrence.
    private var lastEngine:RigPack?=null
    private var settledFrame=-1
    private var settledBones=false
    private val tick=Runnable {render()}
    private fun duration(frame:JSONObject):Long {
        val pair=frame.optJSONArray("delay")
        return (if(pair==null)frame.optLong("delay",120) else
            (pair.optLong(0)+pair.optLong(1))/2).coerceIn(1L,3600000L)
    }
    private fun render(){
        if(!started||!::label.isInitialized)return
        preview.removeCallbacks(tick)
        val frames=keys
        if(!enabled||frames.length()==0) {
            preview.setImageDrawable(null)
            return
        }
        val now=SystemClock.uptimeMillis()
        playIndex=playIndex.coerceIn(0,frames.length()-1)
        if(playing&&last>0) {
            frameTime+=((now-last).coerceIn(0,250)*rate).toLong()
            while(frameTime>=duration(frames.getJSONObject(playIndex))){
                if(!looping && playIndex==frames.length()-1){
                    playing=false;frameTime=duration(frames.getJSONObject(playIndex))-1
                    transport();break
                }
                frameTime-=duration(frames.getJSONObject(playIndex))
                playIndex=(playIndex+1)%frames.length()
            }
        }
        last=now
        if(selection.scope!=3 && tab!=4)selection.index=playIndex
        val index=playIndex
        val delay=duration(frames.getJSONObject(index))
        frameTime=frameTime.coerceIn(0,delay-1)
        val pos=(frameTime*100/delay).toInt()
        val count=(index+1).toString()+"/"+frames.length()
        if(label.text.toString()!=count){
            label.text=count
            frameMark?.let{mark->
                mark.visibility=if(index==selection.index)View.GONE else View.VISIBLE
                mark.text="选第 "+(index+1)+" 帧"
            }
        }
        timeline.progress=index*100+pos
        preview.mirrored=mirror
        val engine=pack ?: run {
            var snapshot=trial?:doc
            if(baseOnly) {
                val action=snapshot.getJSONObject("modes").getJSONObject(selection.mode).deep()
                (listOf(action)+action.getJSONArray("keyframes").objects()).forEach {
                    it.remove("look");it.remove("eyes");it.remove("eyeCues")
                }
                snapshot=snapshot.shallow().put("modes",modes.shallow().put(selection.mode,action))
            }
            if(tab==4 && previewFood!=null)snapshot=snapshot.shallow().put("appearance",
                snapshot.getJSONObject("appearance").shallow().put("foodChoice",previewFood))
            art.engine(snapshot,selection.mode,if(preview.zoom>1.4f)512 else 352).also {pack=it}
        }
        val cursor=player
        val age=frameTime
        val bones=overlay
        val still=!playing
        val wait=((delay-age)/rate).toLong().coerceAtLeast(12)
        if(playing && engine===lastEngine && index==settledFrame && overlay==settledBones && age>=220){
            preview.postDelayed(tick,minOf(wait,150L))
            return
        }
        val points=mutableMapOf<Int,FloatArray>()
        val mode=selection.mode
        val res="@cakepet-rig/$index/"+mode
        var kind=0
        renderer.request(null,{
            val bitmap=engine.inspect(res,points,cursor,age,delay,bones,still)
            if(!still)kind=engine.profile(mode)
            bitmap
        }) { bitmap->
            if(pack===engine && started) {
                geometry=points
                lastEngine=engine
                settledFrame=if(!still && age>=220 && (kind==RigTimeline.KEY||kind==RigTimeline.TWEEN))index else -1
                settledBones=bones
                preview.centerIdle=selection.mode=="静坐"
                preview.setImageBitmap(bitmap)
                preview.sync()
            }
        }
        if(playing)preview.postDelayed(tick,minOf(62L,wait))
    }
    private fun seek(progress:Int,choose:Boolean=false){
        if(keys.length()==0)return
        playing=false
        settledFrame=-1
        val tickValue=progress.coerceIn(0,keys.length()*100-1)
        playIndex=tickValue/100
        if(choose||selection.scope!=3){
            selection.index=playIndex
            selection.cue=0
            if(choose)selection.extra.clear()
        }
        frameTime=(duration(keys.getJSONObject(playIndex))*(tickValue%100)+99)/100
        player=RigPack.nextId()
        renderer.cancel()
        render()
    }
    private fun jump(name:String) {
        if(name!=selection.mode){
            selection.mode=name;selection.index=0;selection.cue=0;selection.extra.clear()
            split=false;selection.left=true;selection.right=true;fine=false
        }
        playIndex=selection.index
        frameTime=0
        recent.remove(name);recent.add(name)
        playing=tab!=1&&selection.scope!=3&&name!="食物"
        changed()
    }
    private fun transport(){
        tools.removeAllViews()
        label=ui.label("",11,true,ui.subtle)
        if(!enabled||keys.length()==0)return
        timeline=SeekBar(host).apply {
            max=keys.length()*100-1
            contentDescription="预览进度"
            progressTintList=ColorStateList.valueOf(ui.accent)
            thumbTintList=progressTintList
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){if(user)seek(n)}
                override fun onStartTrackingTouch(v:SeekBar) {}
                override fun onStopTrackingTouch(v:SeekBar){rebuild()}
            })
        }
        val line=box()
        val compact=wide || host.resources.configuration.screenWidthDp<380 || host.resources.configuration.screenHeightDp<460
        val sz=if(compact)32 else 37
        val mode=ui.chip(selection.mode+" ▾",true){motions(false)}.apply {
            contentDescription="选择动作";setPadding(px(4),0,px(4),0)
        }
        line.addView(mode,LinearLayout.LayoutParams(0,px(38),if(compact)1.15f else 1f))
        fun step(sign:Int) {
            val i=(playIndex+sign+keys.length())%keys.length()
            seek(i*100);rebuild()
        }
        line.addView(ui.icon("back","上一帧"){step(-1)},px(sz),px(38))
        line.addView(ui.icon(if(playing)"pause" else "play",if(playing)"暂停" else "播放",true){
            if(!playing && !looping && playIndex==keys.length()-1)seek(0)
            playing=!playing
            last=0;renderer.cancel();transport();render()
        },px(sz),px(38))
        line.addView(ui.icon("next","下一帧"){step(1)},px(sz),px(38))
        timeline.setPadding(px(9),0,px(9),0)
        line.addView(timeline,LinearLayout.LayoutParams(0,px(40),1.65f))
        val status=box(true)
        status.addView(label,-1,px(18))
        status.addView(ui.label(if(rate==1f)"1×" else rate.toString().removeSuffix(".0")+"×",12,true,ui.accent).apply {
            contentDescription="播放速度与循环"
            setOnClickListener {
                val rates=listOf(.25f,.5f,1f,1.5f,2f)
                pick("预览速度",rates.map {it.toString().removeSuffix(".0")+"×"}+if(looping)"关闭循环" else "开启循环"){
                    if(it<rates.size)rate=rates[it] else looping=!looping
                    transport();render()
                }
            }
        },-1,px(20))
        status.setOnClickListener{status.getChildAt(1).performClick()}
        line.addView(status,px(45),px(42))
        tools.addView(line,-1,px(44))
    }
    private fun corners(){
        stage.removeAllViews()
        stage.background=ui.stage(plain)
        stage.addView(preview,-1,-1)
        fun put(v:View,place:Int,w:Int=-2){
            stage.addView(v,FrameLayout.LayoutParams(if(w<0)w else px(w),px(36),place).apply{setMargins(px(5),px(5),px(5),px(5))})
        }
        val name=form.optString("skinName").ifBlank {CatProfiles.display(host,form.optString("preset","白酥"))}
        put(ui.chip(name+"  ▾"){looks()}.apply{
            contentDescription="更换形象";maxWidth=px(116)
        },Gravity.TOP or Gravity.START)
        val refs=if(selection.scope==2)selection.selected.flatMap(references).distinct() else references(selection.mode)
        val subject=if(selection.scope==2)"所选动作" else selection.mode
        val links=box().apply{
            background=studioShape(ui.card,px(16),ui.edge,px(1))
            contentDescription="关联功能 "+refs.size
            addView(ui.glyph("link"),px(30),px(32))
            addView(ui.label(refs.size.toString(),13,true).apply{setPadding(0,0,px(10),0)},-2,px(32))
            setOnClickListener{
                if(refs.isEmpty())note("没有关联功能") else AlertDialog.Builder(host).setTitle(subject+" · 关联功能")
                    .setItems(refs.toTypedArray(),null).setPositiveButton("关闭",null).show()
            }
        }
        put(links,Gravity.TOP or Gravity.END)
        if(!enabled||keys.length()==0){
            val info=ui.chip(if(!enabled)"启用骨骼动画" else "当前模型没有关键帧"){if(!enabled)edit {it.child("appearance").put("skeletonEnabled",true)}}
            put(info,Gravity.CENTER);return
        }
        preview.onZoom=null
        if(!baseOnly){
            val focus=ui.icon("focus","面部特写"){
            if(preview.zoom>1.05f)preview.fit() else {
                val center=geometry[5]
                preview.zoom=2.15f
                val side=preview.drawable?.intrinsicWidth?.toFloat()?:352f
                preview.shiftX=(.5f-(center?.get(4)?:side/2)/side)*preview.side*preview.zoom
                preview.shiftY=(.5f-(center?.get(5)?:side/2)/side)*preview.side*preview.zoom
                preview.sync()
            }
            changed(false)
            }
            fun focusState(zoomed:Boolean){
                focus.isSelected=zoomed
                focus.contentDescription=if(zoomed)"还原预览" else "面部特写"
                focus.background=studioShape(if(zoomed)ui.soft else ui.card,px(14),ui.accent,if(zoomed)px(1) else 0)
            }
            focusState(preview.zoom>1.05f)
            preview.onZoom=::focusState
            put(focus,Gravity.BOTTOM or Gravity.START,36)
        }
        val right=box().apply {background=studioShape(androidx.core.graphics.ColorUtils.setAlphaComponent(ui.card,206),px(18))}
        fun tool(key:String,name:String,on:Boolean,click:()->Unit){
            right.addView(ui.icon(key,name,on){click();corners();render()}.apply{if(!on)background=null},LinearLayout.LayoutParams(px(36),px(36)))
        }
        tool("paper","素色背景",plain){plain=!plain}
        tool("mirror","镜像",mirror){mirror=!mirror;preview.mirrored=mirror;preview.sync()}
        tool("bones","显示骨架",overlay){overlay=!overlay;renderer.cancel()}
        put(right,Gravity.BOTTOM or Gravity.END)
        if(baseOnly)put(ui.chip("退出对照",true){baseOnly=false;changed()},Gravity.START or Gravity.BOTTOM,84)
    }
    private fun motions(multi:Boolean,asClip:((String)->Unit)?=null){
        val selected=LinkedHashSet(selection.selected)
        val source=doc
        val all=choices.filter {asClip==null||it!=selection.mode}
        val groups=all.associateWith { id->EngineRegistry.strings(modes.getJSONObject(id).optJSONArray("groups")).toList() }
        val marks=all.associateWith { id->
            val m=modes.getJSONObject(id)
            val owners=listOf(m)+m.getJSONArray("keyframes").objects()
            (if(owners.any {it.has("eyes")||it.has("eyeCues")})"表情" else "")+
                (if(owners.any {it.has("look")})"形象" else "")
        }
        var category="全部"
        ui.sheet(if(multi)"选择要修改的动作" else "选择动作"){d,header,list->
            val search=EditText(host).apply {hint="搜索动作";setSingleLine();textSize=14f}
            header.addView(search,-1,px(44))
            val filters=box(true)
            header.addView(filters)
            val apply=ui.chip("应用到所选动作",true) {
                if(selected.isEmpty()){note("请至少选择一个动作");return@chip}
                selection.selected.clear();selection.selected.addAll(selected)
                selection.scope=2;selection.cue=0
                d.dismiss()
                jump(if(selection.mode in selected)selection.mode else selected.first())
            }
            if(multi)header.addView(apply,-1,-2)
            fun show(){
                list.removeAllViews()
                val visible=(if(category=="最近")recent.reversed() else all).filter { id->
                    id in all && id.contains(search.text.toString().trim(),true) && when(category){
                        "全部","最近"->true
                        "已设表情"->marks[id].orEmpty().contains("表情")
                        "已改形象"->marks[id].orEmpty().contains("形象")
                        else->category in groups[id].orEmpty()
                    }
                }
                if(multi){
                    apply.text="应用到 "+selected.size+" 个动作"
                    row(list,ui.chip("全选筛选结果"){selected.addAll(visible);show()},ui.chip("清空"){selected.clear();show()})
                }
                if(visible.isEmpty())list.addView(text("这里还没有动作"))
                val rev=revision
                ui.grid(list,visible.map { id->
                    val i=source.frames(id).length()/2
                    ui.tile(id,art.image("$rev/$id/$i"){art.picture(source,id,i)},
                        if(multi)id in selected else id==selection.mode,54,marks[id].orEmpty()){
                        if(multi){if(!selected.add(id))selected.remove(id);show()}
                        else {d.dismiss();if(asClip!=null)asClip(id) else {if(selection.scope==2 && id !in selection.selected)selection.scope=1;jump(id)}}
                    }
                },3)
            }
            val cats=listOf("全部","最近","已设表情","已改形象")+groups.values.flatten().distinct()
            val buttons=mutableListOf<TextView>()
            for(name in cats)buttons.add(ui.chip(name,name==category){
                category=name
                buttons.forEach {it.setTextColor(if(it.text.toString()==category)ui.accent else ui.ink)
                    it.background=studioShape(if(it.text.toString()==category)ui.soft else ui.card,px(12))}
                show()
            })
            strip(filters,buttons)
            search.doAfterTextChanged {show()}
            show()
        }
    }
    private val library by lazy { host.getSharedPreferences("studio-"+packId,0) }
    private fun borrow(kind:String="all"){
        if(staged || sampling){note("请先结束试穿");return}
        host.lifecycleScope.launch {
            val sources=withContext(Dispatchers.IO){RoleStore.getUserRoles(host).filter{it.id!=packId}}
            val names=palettes.ids()
            ui.sheet("从素材包借用"){dialog,_,list->
                val search=EditText(host).apply{hint="搜索素材包或预装形象";setSingleLine()}
                list.addView(search)
                val result=box(true)
                list.addView(result)
                fun show(query:String){
                    result.removeAllViews()
                    val tiles=mutableListOf<View>()
                    val original=doc
                    val idle=if("静坐" in choices)"静坐" else selection.mode
                    fun choice(name:String,dir:File?,load:()->JSONObject){
                        if(!name.contains(query,true))return
                        val image=art.image("borrow/$kind/$name/$dir/$revision"){
                            val appearance=load().getJSONObject("appearance").deep()
                            appearance.remove("attachments")
                            if(kind=="eyes")appearance.put("visor",false).put("shades",false).put("starPatch",false)
                            art.picture(original.shallow().put("appearance",appearance),idle,eyes=kind=="eyes")
                        }
                        tiles.add(ui.tile(name.removePrefix("预装 · "),image,h=if(kind=="eyes")38 else 60,
                            badge=if(dir==null)"预装" else ""){
                            dialog.dismiss()
                            host.lifecycleScope.launch {
                                val source=withContext(Dispatchers.IO){runCatching(load).getOrNull()}
                                if(source?.optJSONObject("appearance")==null){note("此素材包没有可借用的骨骼形象");return@launch}
                                borrowPart(name,dir,source,kind)
                            }
                        })
                    }
                    for(s in sources){
                        val directory=RolePackEditing.dir(host,s.rootPath)
                        choice(s.displayName,directory){parseJsonc(File(directory,"modes.jsonc").readText())}
                    }
                    for(n in names)choice("预装 · "+n,null){JSONObject().also{RigPresets.apply(host,it,n)}}
                    ui.grid(result,tiles,3)
                    if(tiles.isEmpty())result.addView(ui.label("没有匹配的形象"),-1,px(56))
                }
                search.doAfterTextChanged{show(it.toString().trim())}
                show("")
            }
        }
    }
    private fun borrowPart(name:String,directory:File?,source:JSONObject,kind:String){
        val other=source.obj("appearance")
        val eyeKeys=listOf("eyes","irisColor","pupilColor","gradientEyes","irisTop","eyeStyle","eyeFill","eyeRimColor","eyeLineColor","eyeAccentColor","highlightColor")
        val wearKeys="bow earTag visor shades scarf bell stars dragonHorns crownHorns cloudEarring tasselCollar goldGuard fireflyClip goldRibbon nightFlower moonHook petalCollar iceFlower starPatch rubyDrop starCollar brassRing songHalo featherWings starCape rangerHat crescentCollar jadeBeads windCharm knotCharm silkHat trailScarf wrapPaw wrapTail wrapColor".split(" ")
        val custom=EngineRegistry.objects(other.optJSONArray("attachments"))+EngineRegistry.objects(source.optJSONArray("wardrobe"))
        val foods=FoodArt.selected(source).ifEmpty { listOf(FoodArt.defaultArt(source)) }.filter{it in FoodArt.stock || FoodArt.image(source,it)!=null}
        val choices=mutableListOf<Pair<String,()->Unit>>()
        fun borrowFields(title:String,keys:List<String>){
            if(keys.none(other::has))return
            choices.add(title to {
                edit { root->selection.patches(root).forEach{patch->
                    val copy=other.deep()
                    for(k in keys)if(copy.has(k))patch.put(k,copy.get(k)) else if(keys===eyeKeys)patch.remove(k)
                    patch.child("borrowedFrom").put(title,name)
                }}
            })
        }
        if(kind=="eyes"||kind=="all")borrowFields("眼睛与配色",eyeKeys)
        if(kind=="wear"||kind=="all")borrowFields("预装装扮",wearKeys)
        fun copyFile(path:String,done:(String)->Unit){
            if(directory==null||path.isBlank()){note("没有找到图片");return}
            host.lifecycleScope.launch{
                val temp=withContext(Dispatchers.IO){runCatching{
                    val file=File(directory,path).canonicalFile
                    require(file.toPath().startsWith(directory.canonicalFile.toPath()) && file.isFile &&
                        file.extension.equals("png",true) && file.length() in 1L..16777216L)
                    File.createTempFile("look-",".png",host.cacheDir).also{file.copyTo(it,true)}
                }.getOrNull()}
                if(temp==null){note("图片不可用");return@launch}
                val key="look-"+UUID.randomUUID()+".png"
                pictures[key]=temp
                done(key)
            }
        }
        if(kind=="wear"||kind=="all")for((i,prop) in custom.withIndex())choices.add("挂件 · "+prop.optString("mount","装饰")+" "+(i+1) to {
            fun install(path:String?){
                if((form.optJSONArray("attachments")?.length() ?: 0)>=24){note("最多 24 个挂件");return}
                val item=prop.deep().put("uid",UUID.randomUUID().toString()).put("borrowedFrom",name)
                if(path!=null)item.put("res",path)
                edit {it.child("appearance").list("attachments").put(item)}
            }
            if(prop.has("res"))copyFile(prop.optString("res"),::install) else install(null)
        })
        if(kind=="food"||kind=="all")for(id in foods)choices.add("食物 · "+FoodArt.label(host,source,id) to {
            if(id in FoodArt.stock)edit {root->
                val data=root.child("appearance")
                val all=(FoodArt.selected(root).ifEmpty{listOf(FoodArt.defaultArt(root))}+id).distinct()
                data.put("foodChoices",JSONArray(all)).put("foodChoice",id)
            } else copyFile(FoodArt.image(source,id)?.optString("res").orEmpty(),::addFood)
        })
        if(choices.isEmpty())note("没有可借用的部件")
        else if(kind=="eyes" && choices.size==1)choices.first().second()
        else pick(if(kind=="eyes")name else name+" · 挂件与食物用于整个形象",choices.map{it.first}){choices[it].second()}
    }
    private fun lookMenu(){
        pick("形象选项",listOf("保存为新形象",if(baseOnly)"退出基础对照" else "查看基础形象",if(enabled)"停用骨骼动画" else "启用骨骼动画","从素材包借用")){i->
            when(i) {
                0->{
                    val input=EditText(host).apply{hint="形象名称";setSingleLine()}
                    AlertDialog.Builder(host).setTitle("保存为新形象").setView(input)
                        .setPositiveButton("保存"){_,_->
                            val name=input.text.toString().trim().take(32)
                            if(name.isBlank()||library.contains(name)||palettes.has(name)){note("请填写未使用的形象名称");return@setPositiveButton}
                            if(pictures.keys.any {it in form.toString()}){note("请先保存新导入的图片");return@setPositiveButton}
                            library.edit().putString(name,editableForm().put("skinName",name).toString()).apply()
                            note("已保存到我的形象")
                        }.setNegativeButton("取消",null).show()
                }
                1->{baseOnly=!baseOnly;changed()}
                3->borrow()
                else->{
                    if(enabled && rawImages().isEmpty()){note("请先添加图片动画作为备用");return@pick}
                    edit {it.child("appearance").put("skeletonEnabled",!enabled)}
                }
            }
        }
    }
    private fun rawImages()=modes.keys().asSequence().filter { name->
        modes.optJSONObject(name)?.optJSONArray("frames")?.objects()?.any {it.optString("res").isNotBlank()&&!it.optString("res").endsWith(".cp3d.json",true)}==true
    }.toList()
    private fun looks(){
        val base=doc
        val idle=if("静坐" in choices)"静坐" else selection.mode
        ui.sheet("更换形象"){d,header,list->
            header.addView(ui.chip("形象选项  ···"){d.dismiss();lookMenu()},-1,-2)
            fun cards(names:List<String>,saved:Boolean) {
                if(names.isEmpty())return
                list.addView(text(if(saved)"我的形象" else "预装形象"))
                ui.grid(list,names.map { key->
                    val label=if(saved)key else CatProfiles.display(host,key)
                    val trial=base.shallow().put("appearance",form.deep())
                    if(saved)trial.put("appearance",JSONObject(library.getString(key,"{}")!!))
                    else RigPresets.apply(host,trial.put("modes",JSONObject()),key)
                    trial.put("modes",modes)
                    val picture=art.image("skin/"+revision+"/"+key) {art.picture(trial,idle)}
                    ui.tile(label,picture,form.optString("skinName").ifBlank {form.optString("preset","白酥")}==key,60) {
                        d.dismiss()
                        edit { next->next.put("appearance",trial.getJSONObject("appearance").deep().put("skeletonEnabled",enabled)) }
                    }.apply {
                        if(saved)setOnLongClickListener {
                            AlertDialog.Builder(host).setTitle("删除「"+key+"」？").setMessage("已使用的形象不会改变。")
                                .setPositiveButton("删除"){_,_->library.edit().remove(key).apply();d.dismiss();looks()}
                                .setNegativeButton("取消",null).show();true
                        }
                    }
                },3)
            }
            cards(library.all.keys.sorted(),true)
            cards(palettes.keys().asSequence().toList(),false)
        }
    }
    private val categories=listOf("外观","五官","表情","装扮","道具","比例")
    private val indices=listOf(5,0,1,2,4,3)
    private fun switchTab(next:Int){
        if(tab==next){body.smoothScrollTo(0,0);return}
        tabScroll[tab]=body.scrollY
        if(tab==1)expressionScope=selection.scope else if(tab!=4)otherScope=selection.scope
        if(tab==4){selection.mode=priorMode;selection.index=priorFrame;playIndex=priorPlay;selection.cue=priorCue;frameTime=priorTime}
        tab=next
        if(tab==4){
            priorMode=selection.mode;priorFrame=selection.index;priorPlay=playIndex;priorCue=selection.cue;priorTime=frameTime;playIndex=0
            if("食物" in choices)selection.mode="食物"
            selection.index=0;frameTime=0
        }
        selection.scope=when(tab){1->expressionScope;4->0;else->otherScope}
        if(selection.scope==2&&selection.mode !in selection.selected)selection.scope=1
        customPosition=false
        if(tab in listOf(1,4)||selection.scope==3)playing=false
        body.scrollTo(0,0)
        changed()
        val position=tabScroll[next]?:0
        body.post { if(tab==next)body.scrollTo(0,position) }
    }
    private fun drawTabs(){
        tabs.removeAllViews()
        for((n,name) in categories.withIndex()){
            val active=tab==indices[n]
            val item=box(true).apply {
                gravity=Gravity.CENTER;contentDescription=name;isSelected=active
                if(active)background=studioShape(ui.soft,px(14))
                setOnClickListener{switchTab(indices[n])}
            }
            item.addView(ui.glyph(name,active),px(32),px(24))
            item.addView(ui.label(name,11,active,if(active)ui.accent else ui.subtle).apply {
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },-1,px(19))
            tabs.addView(item,LinearLayout.LayoutParams(0,-1,1f))
        }
    }
    private fun drawRange(){
        range.removeAllViews();frameMark=null
        range.visibility=if(tab==4||!enabled||keys.length()==0) View.GONE else View.VISIBLE
        if(range.visibility==View.GONE)return
        range.background=studioShape(ui.quiet,px(10))
        val names=listOf("全部动作","当前动作","多选动作","指定帧")
        val i=selection.scope
        val label=when(i){0->"全部动作";1->"仅"+selection.mode;2->"已选 "+selection.selected.size+" 个动作";else->"第 "+(selection.index+1)+" 帧"+if(selection.extra.isNotEmpty())" 等 "+(1+selection.extra.size)+" 帧" else ""}
        val picker=ui.label("应用到  "+label+"  ▾",12,true,ui.accent).apply{
            gravity=Gravity.START or Gravity.CENTER_VERTICAL;setPadding(px(9),0,0,0)
            contentDescription="编辑范围，$label"
            androidx.core.view.ViewCompat.setStateDescription(this,label)
            setOnClickListener {pick("这次修改应用到哪里？",names){n->
                fun use(){
                    selection.scope=n;selection.index=playIndex;selection.cue=0;selection.extra.clear()
                    if(n==3)playing=false
                    body.scrollTo(0,0);rebuild()
                }
                if(n==2)motions(true)
                else if(n==0&&tab==1)AlertDialog.Builder(host).setTitle("修改全部动作的表情？")
                    .setMessage("投食、高兴、低落等动作都会受影响。单独设置的动作和帧会保留。")
                    .setPositiveButton("继续"){_,_->use()}.setNegativeButton("取消",null).show()
                else use()
            }}
        }
        range.addView(picker,LinearLayout.LayoutParams(0,px(39),1f))
        if(i==3){
            frameMark=ui.label("",12,true,ui.accent).apply{
                visibility=View.GONE
                setOnClickListener{seek(playIndex*100,true);rebuild()}
            }
            range.addView(frameMark,px(72),px(38))
        }
        if(i==3)range.addView(ui.label("多选帧",12,true,ui.accent).apply{
            setOnClickListener{selectFrames()}
        },px(58),px(38))
        range.addView(ui.icon("more","恢复默认与范围说明"){resets()},px(40),px(38))
    }
    private fun selectFrames(){
        val source=doc
        val key=selection.mode
        val ids=linkedSetOf(selection.index).apply {addAll(selection.extra)}
        val rev=revision
        ui.sheet("选择关键帧"){dialog,header,list->
            fun draw(){
                list.removeAllViews()
                ui.grid(list,keys.objects().mapIndexed { i,_->
                    ui.tile("第 "+(i+1)+" 帧",art.image("$rev/$key/$i"){art.picture(source,key,i)},i in ids){
                        if(!ids.add(i))ids.remove(i);draw()
                    }
                },4)
            }
            row(header,ui.chip("连选首尾之间"){if(ids.isNotEmpty())ids.addAll(ids.min()..ids.max());draw()},
                ui.chip("应用",true){
                    if(ids.isEmpty()){note("请至少选择一帧");return@chip}
                    dialog.dismiss();seek(ids.first()*100,true)
                    selection.extra.addAll(ids.drop(1));rebuild()
                })
            draw()
        }
    }
    private fun drawFrames(){
        if(selection.scope!=3)return
        val key=selection.mode;val source=doc;val rev=revision
        val line=box()
        keys.objects().forEachIndexed { i,f->
            val badge=if(f.has("eyes")||f.has("look")||f.has("eyeCues"))"已改" else ""
            line.addView(ui.tile("第 "+(i+1)+" 帧",art.image("$rev/$key/$i"){art.picture(source,key,i)},
                i==selection.index||i in selection.extra,32,badge){seek(i*100,true);rebuild()},
                LinearLayout.LayoutParams(px(64),-2).apply{marginEnd=px(5)})
        }
        val initial=selection.index
        film=HorizontalScrollView(host).apply{addView(line);isHorizontalScrollBarEnabled=false
            post{scrollTo((px(69)*initial-width/2+px(32)).coerceAtLeast(0),0)}}
        details.addView(film,-1,-2)
    }
    private fun rebuild(){
        stopLoop()
        preview.moveWear=null
        group=null
        sections.removeAllViews()
        defaults.clear()
        corners();transport();drawTabs();drawRange()
        measureStage()
        sheet.visibility=if(enabled && keys.length()>0) View.VISIBLE else View.GONE
        if(!enabled||keys.length()==0){render();return}
        drawFrames()
        if(selection.scope==0 && tab!=4) {
            val key=if(tab==1)"eyes" else "look"
            if(keys.optJSONObject(selection.index)?.has(key)==true||modes.optJSONObject(selection.mode)?.has(key)==true)
                details.addView(ui.chip(if(baseOnly)"返回实际效果" else "查看基础形象"){baseOnly=!baseOnly;changed()})
        }
        when(tab) {0->face();1->eyes();2->outfits();3->proportions();4->foods();5->coat()}
        render()
    }
    private fun effective():JSONObject {
        val result=editableForm()
        val m=modes.optJSONObject(selection.mode)
        val f=keys.optJSONObject(selection.index)
        val layers=listOfNotNull(m.takeIf { selection.scope!=0 },f.takeIf { selection.scope==3 })
        for(layer in layers)layer.optJSONObject("look")?.let { patch->
            patch.keys().forEach { k->result.put(k,patch.get(k)) }
        }
        return result
    }
    private fun field(key:String,value:Any,reset:Boolean=true) {
        edit(reset) { root->selection.patches(root).forEach { it.put(key,value) } }
    }
    private var trial:JSONObject?=null
    private var sampling=false
    private var pendingSample:(()->Unit)?=null
    private val pump=Runnable{val work=pendingSample;pendingSample=null;work?.invoke()}
    private fun sample(action:()->Unit) {
        if(pendingSample==null)preview.postDelayed(pump,65)
        pendingSample={sampling=true;try{action()}finally{sampling=false}}
    }
    private fun stopTrial(){
        preview.removeCallbacks(pump);pendingSample=null;trial=null
    }
    private fun changedModes():Set<String> = when(selection.scope){
        0->emptySet()
        2->selection.selected
        else->setOf(selection.mode)
    }
    // Keep old revisions immutable. Only the selected branches may change in an edit.
    // Keep old stock black eyes editable. Never rewrite the user's pack just by opening it.
    private fun editableForm():JSONObject {
        val result=form.deep()
        if(result.optString("preset")=="黑酥" && !result.has("eyeLineColor") &&
            result.optString("furColor")=="000000" && result.optString("irisColor")=="FFFFFF" &&
            result.optString("pupilColor")=="050506"){
            val black=palettes.getJSONObject("黑酥")
            result.put("irisColor",black.getString("irisColor"))
            result.put("eyeLineColor",black.getString("eyeLineColor"))
        }
        return result
    }
    private fun draft():JSONObject {
        val next=doc.shallow().put("appearance",editableForm())
        val copy=modes.shallow()
        for(name in changedModes())copy.put(name,modes.getJSONObject(name).deep())
        if(tab==2)doc.optJSONArray("wardrobe")?.let {next.put("wardrobe",JSONArray(it.toString()))}
        doc.optJSONArray("foodImages")?.let {next.put("foodImages",JSONArray(it.toString()))}
        return next.put("modes",copy)
    }
    private val defaults=linkedMapOf<String,()->Unit>()
    private fun resets(){
        val options=defaults.keys.toList()
        pick("编辑范围",options+"范围说明"){ i->
            if(i==options.size)AlertDialog.Builder(host).setTitle("修改会影响哪里？")
                .setMessage("全部动作设置基础形象。单独设置的动作会优先显示，指定帧又优先于动作。恢复某项后，会沿用上一层的设置。")
                .setPositiveButton("知道了",null).show()
            else defaults[options[i]]?.invoke()
        }
    }
    private fun slider(name:String,value:Int,min:Int,max:Int,reset:(()->Unit)?=null,save:(Int)->Unit){
        val line=box()
        val n=value.coerceIn(min,max)
        val caption=name.removeSuffix(" %").removeSuffix(" ms")
        fun formatted(i:Int)=when{
            name=="时长 ms" && i==0->"持续显示"
            name.endsWith(" %")->"$i%"
            name.endsWith(" ms")->"$i ms"
            else->i.toString()
        }
        line.addView(ui.label(caption,12,true).apply {gravity=Gravity.START or Gravity.CENTER_VERTICAL;setPadding(px(8),0,0,0)},px(82),-2)
        val number=ui.label(formatted(n),12,true,ui.accent)
        var current=n
        number.contentDescription="输入"+caption
        number.setOnClickListener{
            val input=EditText(host).apply {
                inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
                setText(current.toString());selectAll()
            }
            val dialog=AlertDialog.Builder(host).setTitle(caption+"  "+min+"～"+max).setView(input)
                .setNegativeButton("取消",null).setPositiveButton("确定",null).show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                val result=input.text.toString().toIntOrNull()
                if(result==null||result !in min..max)input.error="请输入 "+min+"～"+max
                else {dialog.dismiss();save(result);rebuild()}
            }
        }
        line.addView(SeekBar(host).apply{
            this.max=max-min;progress=n-min;contentDescription=name
            if(reset!=null){
                val detector=android.view.GestureDetector(host,object:android.view.GestureDetector.SimpleOnGestureListener(){
                    override fun onDown(e:android.view.MotionEvent)=true
                    override fun onDoubleTap(e:android.view.MotionEvent):Boolean{
                        stopTrial();reset();return true
                    }
                })
                setOnTouchListener{_,e->detector.onTouchEvent(e);false}
            }
            progressTintList=ColorStateList.valueOf(ui.accent);thumbTintList=progressTintList
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                var dragging=false
                var committed=n
                override fun onStartTrackingTouch(v:SeekBar){dragging=true}
                override fun onProgressChanged(v:SeekBar,p:Int,user:Boolean){
                    current=p+min;number.text=formatted(current)
                    if(user){if(dragging)sample{save(p+min)}else {committed=p+min;save(committed)}}
                }
                override fun onStopTrackingTouch(v:SeekBar){
                    dragging=false;stopTrial()
                    if(v.progress+min!=committed){committed=v.progress+min;save(committed)}else changed(false)
                }
            })
        },LinearLayout.LayoutParams(0,px(39),1f))
        number.background=studioShape(ui.soft,px(9))
        line.addView(number,px(if(name.endsWith(" ms"))70 else 52),px(34))
        if(reset!=null)defaults["恢复"+name]=reset
        details.addView(line)
    }
    /** A heading owns its controls. Folding never changes a setting or rebuilds the stage. */
    private fun heading(name:String,summary:String="",open:Boolean=true) {
        val key=tab to name
        val head=box().apply {
            minimumHeight=px(40)
            setPadding(px(7),0,px(7),0)
            foreground=host.getDrawable(R.drawable.settings_row_ripple)
            isFocusable=true
            isAccessibilityHeading=true
        }
        val arrow=ui.label("",14,true,ui.accent)
        head.addView(arrow,px(19),px(36))
        head.addView(ui.label(name,13,true).apply {gravity=Gravity.START or Gravity.CENTER_VERTICAL},
            LinearLayout.LayoutParams(0,-2,1f))
        if(summary.isNotBlank())head.addView(ui.label(summary,11,false,ui.subtle).apply {maxWidth=px(128)})
        val content=box(true).apply {
            setBackgroundResource(R.drawable.cp_rail)
            setPadding(px(19),0,px(3),px(6))
        }
        fun sync(expanded:Boolean) {
            arrow.text=if(expanded)"▾" else "▸"
            content.visibility=if(expanded) View.VISIBLE else View.GONE
            head.contentDescription=name+"，"+summary+if(expanded)"，点击收起" else "，点击展开"
        }
        sync(expansion[key]?:open)
        head.setOnClickListener {
            val next=content.visibility!=View.VISIBLE
            expansion[key]=next
            sync(next)
        }
        sections.addView(head,-1,-2)
        sections.addView(content,-1,-2)
        group=content
    }
    private fun restore(title:String,fields:Collection<String>) {
        fun clear(keys:Collection<String>){
            edit { root->selection.patches(root).forEach { target->
                val original=palettes.optJSONObject(form.optString("preset","白酥"))
                keys.forEach { key->
                    if(selection.scope==0 && original?.has(key)==true)target.put(key,original.get(key)) else target.remove(key)
                }
            }}
        }
        val first=defaults.toMap();defaults.clear()
        defaults["恢复"+title]={clear(fields)}
        defaults.putAll(first)
    }
    private fun sampleTile(name:String,key:String,active:Boolean,close:Boolean=false,food:String?=null,part:String?=null,
                           trialChange:(JSONObject)->Unit,choose:()->Unit):View {
        val original=doc
        val tail=part in listOf("brushTail","tipStyle","stripeStyle","tailPatternChoice","stars")
        val idle=when{
            food!=null && "食物" in choices->"食物"
            part=="outingMouth" && "外出" in choices->"外出"
            tail && "走路" in choices->"走路"
            "静坐" in choices->"静坐"
            else->selection.mode
        }
        val current=effective()
        current.remove("attachments")
        current.remove("eyes")
        if(food!=null){current.remove("foodChoices");current.remove("foodChoice")}
        val artKey="card/"+idle+"/"+key+"/"+current.toString()+"/"+if(food?.startsWith("custom-")==true)revision else 0
        val image=art.image(artKey){
            val data=original.shallow().put("appearance",current)
            trialChange(current)
            if(part!=null){
                current.put("visor",false).put("shades",false).put("starPatch",false)
                if(tail)current.put("wrapTail",false)
            }
            val action=original.getJSONObject("modes").getJSONObject(idle).deep()
            (listOf(action)+action.getJSONArray("keyframes").objects()).forEach {
                it.remove("look");it.remove("eyes");it.remove("eyeCues")
            }
            data.put("modes",JSONObject().put(idle,action))
            if(part==null)art.picture(data,idle,0,close) else art.partPicture(data,idle,part)
        }
        if(food!=null)image.setPadding(px(3),px(12),px(10),px(1))
        return ui.tile(name,image,active,if(close)34 else if(part!=null)62 else 49,click=choose)
    }
    private fun swatches(colors:Map<String,String>){
        val current=effective()
        ui.grid(details,colors.map { (key,name)->
            val eye=current.optString("eyeStyle",current.optString("faceStyle"))
            val fallback=when(key){
                "eyeLineColor"->current.optString("outlineColor","040507")
                "eyeAccentColor"->current.optString("markColor","C6CCD6")
                "eyeRimColor"->"8F80A3"
                "highlightColor"->when(eye){"wolf"->"72C7E1";"crimson"->"FFF2E6";else->"FFFFFF"}
                "stripeTipColor"->"F2EAF9"
                else->palettes.getJSONObject("白酥").optString(key,"FFFFFF")
            }
            val hex=current.optString(key,fallback).removePrefix("#")
            val rgb=runCatching {Color.parseColor("#"+hex)}.getOrDefault(Color.WHITE)
            ui.chip(name){colorPicker(name,key,rgb)}.apply{
                val swatch=GradientDrawable().apply {
                    shape=GradientDrawable.OVAL;setSize(px(24),px(24));setStroke(px(1),ui.edge);setColor(rgb)
                }
                setCompoundDrawablesWithIntrinsicBounds(swatch,null,null,null);compoundDrawablePadding=px(4)
                setPadding(px(5),0,px(5),0)
            }.also {defaults["恢复"+name+"颜色"]={edit {root->selection.patches(root).forEach {target->
                val stock=palettes.optJSONObject(form.optString("preset","白酥"))
                target.put(key,if(selection.scope==0)stock?.opt(key) else null)
            }}}}
        },3)
    }
    private val partSelection=mutableMapOf<String,String>()
    private fun partTabs(groupId:String,names:List<String>):String {
        val name=partSelection[groupId]?.takeIf{it in names}?:names.first()
        val rail=HorizontalScrollView(host).apply{isHorizontalScrollBarEnabled=false}
        val row=box()
        val top=groupId=="外观"||groupId=="五官"||groupId=="比例"
        if(top)row.background=studioShape(ui.quiet,px(12))
        rail.isFillViewport=true
        rail.addView(row,-2,-2)
        for(n in names){
            val on=n==name
            val item=ui.label(n,if(top)13 else 12,on,if(on)ui.accent else ui.subtle).apply{
                isSelected=on
                setPadding(px(if(top)11 else 9),0,px(if(top)11 else 9),0)
                if(on)background=studioShape(if(top)ui.card else ui.soft,px(11))
                foreground=host.getDrawable(R.drawable.settings_row_ripple)
                setOnClickListener{
                    if(!on){partSelection[groupId]=n;body.scrollTo(0,0);rebuild()}
                }
            }
            row.addView(item,LinearLayout.LayoutParams(-2,px(40),1f).apply{setMargins(px(2),px(2),px(2),px(2))})
            if(on)rail.post{rail.scrollTo(item.left-rail.width/2+item.width/2,0)}
        }
        details.addView(rail,-1,-2)
        return name
    }
    private fun coat(){
        val current=effective()
        val base=current.optString("faceStyle")
        fun read(key:String)=LookParts.value(current,key)
        fun choose(key:String,title:String,codes:String,names:String){
            val options=codes.split(" ")
            val labels=names.split(" ")
            val active=read(key)
            ui.grid(details,options.mapIndexed{i,code->
                sampleTile(labels[i],"part/$key/$code",active==code,part=key,
                    trialChange={LookParts.apply(it,key,code)}){
                    edit{root->selection.patches(root).forEach{LookParts.apply(it,key,code)}}
                }
            },if(options.size<=2)2 else if(options.size==4)4 else 3)
            restore(title,LookParts.fields(key))
        }
        fun flags(vararg items:Pair<String,String>){
            ui.grid(details,items.map{(key,title)->
                val on=LookParts.checked(current,key)
                sampleTile(title,"part/$key/on",on,part=key,trialChange={it.put(key,true)}){field(key,!on)}
            },3)
            restore("点缀",items.map{it.first})
        }
        when(partTabs("外观",listOf("毛色与花纹","脸型与细节","耳朵","尾巴","胸前与四肢"))){
            "毛色与花纹"->{
                val pattern=read("pattern")
                val colors=linkedMapOf("furColor" to "毛色","outlineColor" to "描边")
                if(pattern!="plain" || base.isNotBlank())colors["markColor"]="花纹"
                if((pattern=="tabby"&&read("stripeStyle")=="fine")||current.optBoolean("indigoTail"))colors["stripeTipColor"]="尾尖色"
                swatches(colors)
                when(partTabs("毛色",listOfNotNull("花纹",if(pattern=="tabby")"条纹类型" else null,"细节线条","龙鳞"))){
                    "花纹"->choose("pattern","花纹","plain tabby spots mask","纯色 条纹 斑点 面罩")
                    "条纹类型"->choose("stripeStyle","条纹类型","wide fine","宽条纹 细条纹")
                    "细节线条"->choose("detailStyle","细节线条","auto gray","自动 浅灰")
                    else->flags("jadeScales" to "龙鳞")
                }
                restore("毛色与花纹",colors.keys+listOf("pattern","stripeStyle","detailStyle","jadeScales"))
            }
            "脸型与细节"->when(partTabs("脸部",listOf("脸型","脸颊毛","胡须","下巴","额纹","点缀","基础皮套"))){
                "脸型"->choose("faceContour","脸型","normal round","标准 圆脸")
                "脸颊毛"->choose("cheekFur","脸颊毛","smooth wolf trailblazer robin ranger mint","平滑 银狼 开拓者 谐乐小喵 不死喵 薄荷猫")
                "胡须"->choose("whiskers","胡须","none wolf coffee caramel xiao wanderer","无 外弯 上挑 短须 双线 三线")
                "下巴"->{
                    choose("chinStyle","下巴花纹","none oval arc wide point wave","无 椭圆 圆弧 宽弧 尖角 波浪")
                    if(read("chinStyle")!="none")swatches(mapOf("chinColor" to "下巴"))
                }
                "额纹"->choose("forehead","额纹","none gem zigzag brows","无 菱形 折线 双眉斑")
                "点缀"->flags("cheekGems" to "颊侧宝石","noseLines" to "鼻梁短纹","jadeCurl" to "额前翘毛","blush" to "腮红","mole" to "眼下痣")
                else->{
                    val skins=listOf("","yuan","nuomi","snow","wolf","coffee","firefly","yue","teng","mint","robin","ranger","caramel","march","xiao","wanderer","klein","trailblazer")
                    val titles=listOf("基础","元咪","糯米团","雪花酥","游戏糕手","墨镜猫咪","萤绒绒","饮月咪","腾荒咪","薄荷猫","谐乐小喵","不死喵","焦糖糕","冰糕","魈","流浪者","克猫猫","星与穹")
                    ui.grid(details,skins.mapIndexed{i,skin->
                        sampleTile(titles[i],"skin/$skin",skin==base,part="faceContour",trialChange={it.put("faceStyle",skin)}){
                            edit {root->selection.patches(root).forEach{p->
                                if(!current.has("eyeStyle"))p.put("eyeStyle",base)
                                p.put("faceStyle",skin)
                            }}
                        }
                    },3)
                    restore("基础皮套",listOf("faceStyle"))
                }
            }
            "耳朵"->when(partTabs("耳部",listOf("耳型","内耳","耳尖"))){
                "耳型"->choose("earShape","耳型","cat wolf","猫耳 狼耳")
                "耳尖"->choose("earTipChoice","耳尖","none "+LookParts.ears.joinToString(" "),"无 浅蓝 深色 青色")
                else->{
                    val style=read("innerEar")
                    val pair=style=="wolf"||style=="ranger"
                    val grad=style in listOf("coffee","firefly","mint","robin")
                    val colors=linkedMapOf("innerEarColor" to if(pair)"左耳" else if(grad)"上部" else "内耳")
                    if(style !in listOf("plain","xiao"))colors["innerEarAccentColor"]=if(pair)"右耳" else if(grad)"下部" else "线条"
                    swatches(colors)
                    choose("innerEar","内耳","plain wolf coffee firefly mint robin ranger pink xiao wanderer trailblazer",
                        "基础 蓝紫双色 深色渐变 青绿渐变 薄荷渐变 粉白渐变 灰红双色 粉色双线 尖角 尖角折线 描边")
                }
            }
            "尾巴"->when(partTabs("尾部",listOfNotNull("尾型","尾纹",if(read("tailPatternChoice")=="whiteTip")"尾尖" else null,"星座"))){
                "尾型"->choose("brushTail","尾型","false true","猫尾 蓬松狼尾")
                "尾纹"->choose("tailPatternChoice","尾纹","none "+LookParts.tails.joinToString(" "),"无 云纹 青尾 萤光 浅色尾尖 淡紫 薄荷 青玉 靛紫")
                "尾尖"->choose("tipStyle","尾尖","pale angular short","浅色斜纹 花纹色斜纹 短尾尖")
                else->flags("stars" to "尾巴星座")
            }
            else->when(partTabs("四肢",listOf("胸前","爪部","肉垫"))){
                "胸前"->{
                    choose("chestStyle","胸前花纹","none oval","无 椭圆")
                    if(read("chestStyle")=="oval")swatches(mapOf("chestColor" to "胸前"))
                }
                "爪部"->{
                    choose("pawStyle","爪部花纹","none tint sock striped","无 爪尖 短袜 条纹短袜")
                    if(read("pawStyle")!="none")swatches(mapOf("pawColor" to "爪部"))
                }
                else->{
                    flags("pads" to "露出肉垫")
                    if(current.optBoolean("pads"))swatches(mapOf("padColor" to "肉垫"))
                }
            }
        }
    }
    private fun face(){
        val current=effective()
        val style=current.optString("eyeStyle",current.optString("faceStyle"))
        val keys=listOf("","yuan","nuomi","yue","snow","wolf","coffee","firefly","bicolor","song","ranger","crimson","marchStar","amber","indigo","storybook","ring","stelle","caelus")
        val names=listOf("圆眼","弯弯眼","红边眼","双红边眼","水光眼","平顶眼","椭圆眼","萤光眼","双色半睁眼","歌羽眼","暮红眼","绯夜眼","冰晶星瞳","琥珀眼","靛紫斜眼","童话圆眼","圆环眼","星·翘睫眼","穹·斜圆眼")
        when(partTabs("五官",listOf("基础眼型","眼睛配色","大小与间距","嘴巴"))){
            "嘴巴"->{
                val normal=partTabs("嘴巴",listOf("日常嘴型","外出嘴型"))=="日常嘴型"
                val key=if(normal)"mouthStyle" else "outingMouth"
                val options=if(normal)listOf("auto" to "随动作","hidden" to "隐藏","smile" to "微笑")
                    else listOf("auto" to "随动作","smile" to "微笑","angle" to "折线","triangle" to "三角")
                ui.grid(details,options.map{(k,title)->
                    sampleTile(title,"mouth/$key/$k",LookParts.value(current,key)==k,part=key,trialChange={it.put(key,k)}){field(key,k)}
                },options.size)
                swatches(mapOf("mouthColor" to "嘴内"))
                restore("嘴巴",listOf(key,"mouthColor"));return
            }
            "基础眼型"->{
                details.addView(ui.chip("从素材包借用眼睛"){borrow("eyes")},-1,px(40))
                ui.grid(details,names.mapIndexed {i,name->
                    sampleTile(name,"eye"+i,keys[i]==style,true,trialChange={it.put("eyeStyle",keys[i]).put("visor",false).put("shades",false).put("starPatch",false)}){field("eyeStyle",keys[i])}
                },4)
                restore("眼型",listOf("eyeStyle"));return
            }
            "大小与间距"->{
                sizes(mapOf("eyeSize" to "眼睛大小","eyeSpacing" to "眼距"))
                restore("大小与间距",listOf("eyeSize","eyeSpacing"));return
            }
        }
        val colors=linkedMapOf("eyeLineColor" to "眼线")
        if(style=="ring")colors["irisColor"]="眼底"
        else if(style=="wolf"){
            colors["eyeRimColor"]="眼框"
            colors["pupilColor"]="主体"
            colors["irisColor"]="下部"
        }else if(style!="yuan"){
            val split=style in listOf("","snow","nuomi","yue")
            val opts=if(split)listOf("solid","gradient","split") else listOf("solid","gradient")
            val fill=current.optString("eyeFill",if(current.optBoolean("gradientEyes")){
                if(current.optString("still")=="芝麻酥")"split" else "gradient"
            }else "solid").takeIf {it in opts} ?: "solid"

            ui.grid(details,listOf("纯色","渐变","下部分色").take(opts.size).mapIndexed {n,label->
                ui.chip(label,fill==opts[n]){edit {r->selection.patches(r).forEach {it.put("gradientEyes",n!=0).put("eyeFill",opts[n])}}}
            },3)
            colors["irisColor"]=if(fill=="solid")"虹膜" else "下部"
            if(fill!="solid")colors["irisTop"]="上部"
            colors["pupilColor"]=if(style=="bicolor")"上眼睑" else "瞳孔"
            if(style=="nuomi"||style=="yue")colors["eyeAccentColor"]="眼下缘"
        }
        if(style !in listOf("","yuan","ring","indigo","storybook"))colors["highlightColor"]="高光"

        swatches(colors)
        restore("眼睛配色",colors.keys+listOf("eyeFill","gradientEyes"))
    }
    private fun colorPicker(name:String,key:String,color:Int) {
        val pane=box(true)
        val sample=text("")
        val input=EditText(host).apply { hint="六位色值"; setSingleLine() }
        pane.setPadding(px(18),0,px(18),0)
        val palette=box()
        val colors=effective().let { f-> f.keys().asSequence().map{f.optString(it)}.filter{it.matches(Regex("[0-9a-fA-F]{6}"))}.toList() }
        pane.addView(HorizontalScrollView(host).apply{addView(palette)},-1,px(50))
        pane.addView(sample,-1,px(40))
        pane.addView(input)
        val channels=listOf(Color.red(color),Color.green(color),Color.blue(color)).map { n->
            SeekBar(host).apply { max=255;progress=n;pane.addView(this,-1,px(44)) }
        }
        fun show(){
            val rgb=Color.rgb(channels[0].progress,channels[1].progress,channels[2].progress)
            sample.setBackgroundColor(rgb)
            input.setText("%06X".format(rgb and 0xffffff))
        }
        (colors+listOf("FFFFFF","272330","FB937D","FFB6CC","FBC86D","58BFA4","76BCF8","9974DD")).distinct().forEach { hex->
            val c=Color.parseColor("#"+hex)
            palette.addView(View(host).apply {
                contentDescription="#"+hex
                background=studioShape(c,px(18),ui.edge,px(1))
                setOnClickListener {
                    channels[0].progress=Color.red(c);channels[1].progress=Color.green(c);channels[2].progress=Color.blue(c)
                    show()
                }
            },LinearLayout.LayoutParams(px(36),px(36)).apply{marginEnd=px(6)})
        }
        channels.forEach { it.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onStartTrackingTouch(v:SeekBar){}
            override fun onStopTrackingTouch(v:SeekBar){}
            override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){if(user)show()}
        }) }
        show()
        AlertDialog.Builder(host).setTitle(name).setView(pane).setNegativeButton("取消",null)
            .setPositiveButton("应用") { _,_->
                val hex=input.text.toString().trim().removePrefix("#")
                if(hex.matches(Regex("[0-9a-fA-F]{6}")))field(key,hex.uppercase()) else note("请输入六位色值")
            }.show()
    }
    private fun sizes(map:Map<String,String>) {
        val current=effective()
        map.forEach { (k,v)->
            slider("$v %",(current.optDouble(k,1.0)*100).roundToInt(),if(k=="lineWidth")60 else 65,
                if(k=="lineWidth")160 else 135,
                {edit { root->selection.patches(root).forEach {it.remove(k)} }}) { field(k,it/100.0,false) }
        }
    }
    private fun proportions(){
        val props=mapOf("headSize" to "头部大小","headWidth" to "头宽","bodyWidth" to "身体宽度",
            "earSize" to "耳朵","pawSize" to "爪子","tailLength" to "尾长","lineWidth" to "线宽")
        val groups=mapOf("头部" to listOf("headSize","headWidth","earSize"),
            "身体与四肢" to listOf("bodyWidth","pawSize","lineWidth"),"尾巴" to listOf("tailLength"))
        val active=partTabs("比例",groups.keys.toList())
        val fields=groups.getValue(active)
        sizes(props.filterKeys{it in fields})
        restore(active,if(active=="尾巴")fields+"tailWidths" else fields)
        if(active!="尾巴")return
        heading("尾巴粗细","分 7 节调整",open=false)
        val widths=effective().optJSONArray("tailWidths")
        for(i in 0..6) slider("第 ${i+1} 节 %",((widths?.optDouble(i,1.0)?:1.0)*100).roundToInt(),65,135,{
            edit {r->selection.patches(r).forEach{target->
                val inherited=if(selection.scope==0)1.0 else form.optJSONArray("tailWidths")?.optDouble(i,1.0)?:1.0
                target.optJSONArray("tailWidths")?.put(i,inherited)
            }}
        }) { v->
            edit(false) { root->selection.patches(root).forEach { target->
                val values=target.optJSONArray("tailWidths") ?: JSONArray().apply {
                    for(j in 0..6) put(widths?.optDouble(j,1.0)?:1.0)
                }
                target.put("tailWidths",values.put(i,v/100.0))
            }}
        }
    }
    private fun eyes() {
        val sel=selection
        val frame=keys.optJSONObject(sel.index)
        if(sel.scope==3 && frame!=null) {
            val points=frame.optJSONArray("eyeCues")?.objects().orEmpty()
            strip(details,listOf(button("整帧",sel.cue==0){sel.cue=0;rebuild()})+
                points.sortedBy { it.optInt("at") }.map { point->
                    val t=point.optInt("at")
                    button("$t%",sel.cue==t){seek(sel.index*100+t.coerceIn(1,99));sel.cue=t;rebuild()}
                }+button("＋ 当前位置") {
                    if(playIndex!=sel.index)seek(sel.index*100)
                    sel.cue=(frameTime*100/duration(frame)).toInt().coerceIn(1,99)
                    rebuild()
                })
            if(sel.cue>0)details.addView(text("第 ${sel.index+1} 帧 · ${sel.cue}% 表情点"))
        }
        // Re-entering an existing asymmetrical expression must not overwrite the opposite eye.
        val authored=listOfNotNull(form.optJSONObject("eyes"),
            modes.optJSONObject(sel.mode)?.optJSONObject("eyes").takeIf{sel.scope!=0},
            frame?.optJSONObject("eyes").takeIf{sel.scope==3},
            frame?.optJSONArray("eyeCues")?.objects()?.find{it.optInt("at")==sel.cue}
                ?.optJSONObject("eyes").takeIf{sel.scope==3&&sel.cue>0})
        var leftType="auto";var rightType="auto"
        val leftValues=JSONObject();val rightValues=JSONObject()
        for(layer in authored){
            leftType=layer.optString("left",leftType)
            rightType=layer.optString("right",if(!layer.optBoolean("independent")&&layer.has("left"))leftType else rightType)
            for((side,values) in listOf("left" to leftValues,"right" to rightValues)){
                layer.optJSONObject(side+"Values")?.let {patch->patch.keys().forEach{values.put(it,patch.get(it))}}
            }
        }
        if(!split && (leftType!=rightType || leftValues.toString()!=rightValues.toString())){
            split=true;sel.left=true;sel.right=false
        }
        fun pair(independent:Boolean) {
            if(independent) {split=true;sel.left=true;sel.right=false;rebuild();return}
            fun join(side:String) {
                split=false;sel.left=true;sel.right=true
                edit {r->sel.owners(r).forEach {owner->
                    val o=sel.eyeOwner(owner)
                    val e=o.child("eyes")
                    val type=e.optString(side,if(side=="left")leftType else rightType)
                    val values=e.optJSONObject(side+"Values")?:if(side=="left")leftValues else rightValues
                    e.put("left",type).put("right",type).put("independent",true)
                    for(name in listOf("leftValues","rightValues"))e.put(name,values.deep())
                }}
            }
            pick("以哪一侧为准？",listOf("左眼","右眼")){join(if(it==0)"left" else "right")}
        }
        val bar=box()
        val pairBox=box().apply{background=studioShape(ui.quiet,px(13));setPadding(px(3),px(3),px(3),px(3))}
        for((i,title) in listOf("双眼同步","左右不同").withIndex()){
            val active=(i==1)==split
            pairBox.addView(ui.label(title,12,active,if(active)ui.accent else ui.subtle).apply{
                if(active)background=studioShape(ui.soft,px(11))
                isSelected=active;contentDescription=title
                setOnClickListener{if(!active)pair(i==1)}
            },LinearLayout.LayoutParams(0,px(34),1f))
        }
        bar.addView(pairBox,LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(ui.label("过渡 ▾",12,false,ui.subtle).apply{setOnClickListener{
            pick("表情过渡",listOf("自动","瞬间","平滑")){n->
                edit {sel.setEye(it,"transition",listOf("auto","cut","smooth")[n])}
            }
        }},px(59),px(41))
        bar.addView(ui.chip(if(fine)"预设" else "微调",fine){
            fine=!fine;body.scrollTo(0,0);rebuild()
        }.apply {setPadding(0,0,0,0)},px(48),px(38))
        details.addView(bar,-1,-2)
        val eye=JSONObject()
        val side=if(sel.left)"left" else "right"
        fun inherit(data:JSONObject?) {
            if(data==null)return
            data.keys().forEach { k->eye.put(k,data.get(k)) }
            if(side=="right"&&!data.has("right")&&!data.optBoolean("independent")&&data.has("left"))
                eye.put("right",data.get("left"))
            data.optJSONObject(side+"Values")?.let { part->part.keys().forEach { eye.put(it,part.get(it)) } }
        }
        authored.forEach {inherit(it)}
        eye.put("left",leftType).put("right",rightType)
        defaults["恢复所选眼型"]={edit{sel.clearEye(it,"type")}}
        defaults["恢复过渡"]={edit{sel.clearEye(it,"transition")}}
        val labels="自动 睁眼 半眯 闭眼 微笑 低落 用力 眩晕 生气 疑惑 叉眼 装傻 含泪 豆豆眼 眨眼 爱心 星星 向上 向下 向左 向右".split(" ")
        val ids="auto normal half closed smile sad squeeze spiral angry round cross goofy tears dot wink heart star up down left right".split(" ")
        val page=if(!fine)partTabs("表情",listOf("常用","情绪","特殊","视线")) else ""
        val visible=when(page){
            "常用"->listOf(0,1,2,3,4,5,6,14)
            "情绪"->listOf(7,8,9,11,12,15)
            "特殊"->listOf(10,13,16)
            else->listOf(17,18,19,20)
        }
        fun cards(sideId:String):List<View> = visible.map { i->
            val spec=eye.deep()
            if(!split)spec.put("left",ids[i]).put("right",ids[i])
            else spec.put(sideId,ids[i]).put("independent",true)
            sampleTile(labels[i],"expression/"+spec,eye.optString(sideId,"auto")==ids[i],true,
                trialChange={it.put("eyes",spec)}){
                sel.left=!split||sideId=="left";sel.right=!split||sideId=="right"
                edit { sel.setEye(it,"type",ids[i]) }
            }
        }
        if(split){
            row(details,ui.chip("左眼",sel.left){sel.left=true;sel.right=false;rebuild()},
                ui.chip("右眼",sel.right){sel.right=true;sel.left=false;rebuild()})
        }
        // Both the thumbnails and the fine controls target the selected side.
        // Keeping one grid also avoids building duplicate previews in split mode.
        if(!fine)ui.grid(details,cards(side),4)
        else heading("眼睛形态",if(!split)"双眼" else if(sel.left)"左眼" else "右眼")
        fun adjust(k:String,name:String,lo:Int,hi:Int,default:Int=100) {
            defaults["恢复"+name]={edit {sel.clearEye(it,k)}}
            if(fine)slider(name,eye.optInt(k,default),lo,hi,{edit{sel.clearEye(it,k)}}) { n->edit(false){sel.setEye(it,k,n)} }
        }
        adjust("width","眼宽",60,125);adjust("height","眼高",60,125);adjust("open","开合",0,100)
        adjust("curve","闭眼弧度",-6,6,0);adjust("tilt","倾角",-24,24,0);adjust("pupil","瞳孔",20,140)
        if(fine)heading("位置与光泽",open=false)
        adjust("x","水平位置",-32,32,0);adjust("y","垂直位置",-36,36,0)
        adjust("tears","泪光",0,100);adjust("shine","高光",0,150)
        group=null
        if(split)details.addView(button("交换左右眼"){
            edit {root->sel.owners(root).forEach {owner->
                val data=sel.eyeOwner(owner).child("eyes")
                val l=data.optString("left",leftType)
                val r=data.optString("right",if(data.optBoolean("independent"))rightType else l)
                val lv=data.optJSONObject("leftValues") ?: leftValues
                val rv=data.optJSONObject("rightValues") ?: rightValues
                data.put("independent",true).put("left",r).put("right",l)
                    .put("leftValues",rv.cloneJson()).put("rightValues",lv.cloneJson())
            }}
        },-1,px(42))
        row(details,button(if(split)"复制双眼" else "复制表情"){copied=eye.cloneJson();note("已复制表情")},button(if(split)"粘贴双眼" else "粘贴表情"){
            val data=copied ?: return@button note("请先复制表情")
            edit { root->sel.owners(root).forEach { owner->sel.eyeOwner(owner).put("eyes",data.cloneJson()) } }
        })
        defaults[if(sel.cue==0)"恢复表情" else "删除表情点"]={
            edit { root->sel.owners(root).forEach { owner->
                if(sel.cue==0)owner.put("eyes",owner.optJSONObject("defaultEyes")?.cloneJson()) else {
                    val list=owner.optJSONArray("eyeCues")
                    if(list!=null)for(i in list.length()-1 downTo 0)
                        if(list.optJSONObject(i)?.optInt("at")==sel.cue)list.remove(i)
                }
            };sel.cue=0 }
        }
    }
    private val mounts=listOf("头顶","头","左耳","右耳","嘴巴","脖子","左前爪","右前爪","尾尖","重心","背部","场景")
    private fun choosePicture(done:(String)->Unit) {
        val pending=pictures.keys.toList()
        host.lifecycleScope.launch {
            val files=withContext(Dispatchers.IO){
                val extensions=setOf("png","jpg","jpeg","webp","gif")
                (pending+dir.walkTopDown().maxDepth(12).filter { it.isFile && it.extension.lowercase() in extensions }
                    .map { it.relativeTo(dir).invariantSeparatorsPath }.toList()).distinct()
            }
            if(!started || !page.isAttachedToWindow)return@launch
            if(files.isEmpty()){note("素材包里还没有图片，可以从手机导入");return@launch}
            ui.sheet("选择素材包图片"){dialog,header,list->
                val query=EditText(host).apply {hint="搜索图片或文件夹";setSingleLine();textSize=14f}
                header.addView(query,-1,px(44))
                var limit=36
                fun show(){
                    list.removeAllViews()
                    val matches=files.filter { it.contains(query.text.toString().trim(),true) }
                    ui.grid(list,matches.take(limit).map {path->
                        val file=pictures[path]?:File(dir,path)
                        val image=art.image("file/"+path){art.readThumbnail(file)}
                        ui.tile(path.substringAfterLast('/').substringBeforeLast('.'),image,h=72){
                            dialog.dismiss();done(path)
                        }.apply {contentDescription=path;tooltipText=path}
                    },3)
                    if(matches.isEmpty())list.addView(text("没有找到图片"))
                    if(matches.size>limit)list.addView(ui.chip("显示更多图片"){limit+=36;show()},-1,-2)
                }
                query.doAfterTextChanged {limit=36;show()};show()
            }
        }
    }
    fun pictureAdded(path:String) {
        if(customFood)addFood(path) else addWear("res",path)
    }
    private fun addWear(key:String,item:String) {
        val id=UUID.randomUUID().toString()
        if((form.optJSONArray("attachments")?.length()?:0) >= 24) {note("最多 24 个挂件");return}
        editingProp=id
        partSelection["挂件"]="挂点与图层"
        edit { root->
            val local=selection.scope!=0
            val entry=JSONObject().put("uid",id).put(key,item).put("width",160)
                .put("mount",listOf("头顶","左耳","脖子","嘴巴","左前爪","重心","背部","尾尖","场景")[category])
            if(local) {
                root.list("wardrobe").put(entry)
                selection.patches(root).forEach { it.child("wear").child(id).put("hidden",false) }
            } else root.child("appearance").list("attachments").put(entry)
        }
    }
    private fun outfits() {
        val slots=listOf("头部","耳部","颈部","嘴部","前爪","身体","背部","尾巴","特效")
        val parts=box()
        val scroller=HorizontalScrollView(host).apply{isHorizontalScrollBarEnabled=false;addView(parts)}
        slots.forEachIndexed{ i,name->
            val on=i==category
            val item=ui.label(name,12,on,if(on)ui.accent else ui.subtle).apply{
                if(on)background=studioShape(ui.soft,px(10))
                isSelected=on
                setOnClickListener{category=i;customPosition=false;editingProp="";rebuild()}
            }
            parts.addView(item,px(46),px(38))
            if(on)scroller.post{scroller.scrollTo(item.left-scroller.width/2+item.width/2,0)}
        }
        details.addView(scroller,-1,-2)
        val switches=listOf(
            mapOf("dragonHorns" to "小龙角","crownHorns" to "金色龙角","visor" to "护目镜","shades" to "墨镜","nightFlower" to "夜花","starPatch" to "星形眼罩","songHalo" to "光环","rangerHat" to "牛仔帽","silkHat" to "黑色礼帽"),
            mapOf("wolfLock" to "蓝色耳饰","earTag" to "耳饰","fireflyClip" to "耳结","cloudEarring" to "云纹耳饰","moonHook" to "弯月耳坠","rubyDrop" to "红宝石耳坠","iceFlower" to "冰花耳饰"),
            mapOf("bell" to "红绳铃铛","bow" to "蝴蝶结","goldRibbon" to "金色领结","tasselCollar" to "流苏项圈","scarf" to "围巾","petalCollar" to "红花翻领","starCollar" to "星形项圈","starCape" to "星形披肩","crescentCollar" to "红月领饰",
                "jadeBeads" to "降魔珠链","windCharm" to "青绿项圈","knotCharm" to "红绳金羽","trailScarf" to "开拓者围巾"),
            emptyMap(),mapOf("goldGuard" to "护手","wrapPaw" to "绷带"),
            emptyMap(),mapOf("featherWings" to "羽翼"),mapOf("brassRing" to "黄铜尾环","wrapTail" to "绷带"),emptyMap()
        )[category]
        val custom=customOutfit||switches.isEmpty()
        val sources=box()
        fun sourceTab(label:String,on:Boolean,click:()->Unit){
            sources.addView(ui.label(label,12,on,if(on)ui.accent else ui.subtle).apply{
                if(on)background=studioShape(ui.soft,px(10))
                setOnClickListener{click()};isSelected=on
            },px(68),px(32))
        }
        if(switches.isNotEmpty())sourceTab("预装",!custom){customOutfit=false;customPosition=false;rebuild()}
        sourceTab("自定义",custom){customOutfit=true;rebuild()}
        sources.addView(View(host),LinearLayout.LayoutParams(0,1,1f))
        sources.addView(ui.chip("借用"){borrow("wear")},px(64),px(36))
        details.addView(sources,-1,px(38))
        if(!custom){
            val current=effective()
            ui.grid(details,switches.entries.map { (k,v)->
                val active=LookParts.checked(current,k)
                fun wear(p:JSONObject,on:Boolean){
                    val variants=when(k){
                        "visor","shades","starPatch"->listOf("visor","shades","starPatch")
                        "silkHat","rangerHat"->listOf("silkHat","rangerHat")
                        "jadeBeads","windCharm","knotCharm","trailScarf"->listOf("jadeBeads","windCharm","knotCharm","trailScarf")
                        "dragonHorns","crownHorns"->listOf("dragonHorns","crownHorns")
                        else->emptyList()
                    }
                    if(on)variants.forEach {p.put(it,false)}
                    p.put(k,on)
                }
                sampleTile(v,"outfit/"+k,active,trialChange={wear(it,true)}){
                    edit {root->selection.patches(root).forEach {wear(it,!active)}}
                }
            },3)
            if(switches.keys.any{it in listOf("wrapPaw","wrapTail")&&current.optBoolean(it)})swatches(mapOf("wrapColor" to "绷带"))
            restore("本部位",switches.keys)
            return
        }
        fun add(){
            pick("添加装扮",listOf("从手机导入","素材包图片","动画","铃铛")){source->
                when(source){
                    0->{customFood=false;importPicture()}
                    1->choosePicture{addWear("res",it)}
                    2->motions(false){addWear("clip",it)}
                    3->addWear("kind","bell")
                }
            }
        }
        val items=form.optJSONArray("attachments")?.objects().orEmpty()
        val extra=doc.optJSONArray("wardrobe")?.objects().orEmpty().filter { e->items.none {it.optString("uid")==e.optString("uid")} }
        val all=items+if(selection.scope==0)emptyList() else extra
        fun idOf(i:Int)=all[i].optString("uid","legacy-$i")
        val mountsHere=listOf(setOf("头顶","头"),setOf("左耳","右耳"),setOf("脖子"),setOf("嘴巴"),
            setOf("左前爪","右前爪"),setOf("重心"),setOf("背部"),setOf("尾尖"),setOf("场景"))
        val filtered=all.indices.filter {n->
            val mount=effective().optJSONObject("wear")?.optJSONObject(idOf(n))?.optString("mount").orEmpty()
                .ifEmpty{all[n].optString("mount","头顶")}
            (mountsHere.indexOfFirst{mount in it}.takeIf{it>=0}?:0)==category
        }
        val i=filtered.firstOrNull{idOf(it)==editingProp}?:-1
        val sourceDoc=doc
        val cards=filtered.map {n->
            val item=all[n]
            val path=item.optString("res")
            val clip=item.optString("clip")
            val title=path.substringAfterLast('/').substringBeforeLast('.').ifEmpty{clip.ifEmpty{"铃铛"}}
            val file=pictures[path]?:File(dir,path)
            val image=art.image("wear/"+revision+"/"+idOf(n)){
                when{
                    path.isNotBlank()->art.readThumbnail(file)
                    clip.isNotBlank()->art.picture(sourceDoc,clip)
                    else->art.picture(sourceDoc,"静坐")
                }
            }
            ui.tile(title,image,n==i,44){editingProp=if(n==i)"" else idOf(n);customPosition=false;rebuild()}
        }
        ui.grid(details,cards+addTile("添加装扮",44){add()},3)
        if(i<0)return
        val uid=idOf(i)
        val source=all[i]
        val current=source.cloneJson()
        val m=modes.optJSONObject(selection.mode)
        for(o in listOfNotNull(m.takeIf {selection.scope!=0},keys.optJSONObject(selection.index).takeIf {selection.scope==3})) {
            o.optJSONObject("look")?.optJSONObject("wear")?.optJSONObject(uid)?.let { delta->
                delta.keys().forEach { current.put(it,delta.get(it)) }
            }
        }
        fun set(k:String,v:Any,reset:Boolean=true) {
            edit(reset) { root->
                val base=root.child("appearance").optJSONArray("attachments")?.optJSONObject(i)
                if(base!=null&&!base.has("uid"))base.put("uid",uid)
                if(selection.scope==0)base?.put(k,v)
                else selection.patches(root).forEach { it.child("wear").child(uid).put(k,v) }
            }
        }
        val hidden=current.optBoolean("hidden",i>=items.size)
        val tool=partTabs("挂件",listOf("挂点与图层","摆放位置","播放时间","管理"))
        if(tool=="挂点与图层"){
            row(details,button(current.optString("mount","头顶")+" ▾"){
                pick("挂点",mounts){v->
                    category=mountsHere.indexOfFirst{mounts[v] in it}.coerceAtLeast(0);editingProp=uid
                    set("mount",mounts[v])
                }
            },button("图层 ▾"){
                pick("图层",listOf("身体后","头部后","最前方")){set("z",it-1)}
            },button(if(hidden)"显示" else "隐藏"){set("hidden",!hidden)})
            row(details,button("跟随旋转",current.optBoolean("follow",true)){set("follow",!current.optBoolean("follow",true))},
                button("镜像",current.optBoolean("mirror")){set("mirror",!current.optBoolean("mirror"))},
                button("循环",current.optBoolean("loop",true)){set("loop",!current.optBoolean("loop",true))})
            return
        }
        if(tool=="摆放位置"){
            if(!hidden) {
                details.addView(ui.chip(if(customPosition)"完成摆放" else "在角色身上调整位置",customPosition){
                    customPosition=!customPosition;playing=false;rebuild()
                },-1,-2)
                if(customPosition){

                    var x=current.optDouble("x",0.0).toFloat()
                    var y=current.optDouble("y",0.0).toFloat()
                    var w=current.optDouble("width",120.0).toFloat()
                    var angle=current.optDouble("angle",0.0).toFloat()
                    preview.moveWear={dx,dy,scale,rotation,end->
                        val side=preview.drawable?.intrinsicWidth?.toFloat()?:352f
                        val anchor=geometry[100+i]
                        val delta=if(anchor!=null)StudioArt.local(anchor,dx*side,dy*side) else dx*1000 to dy*1000
                        x=(x+delta.first).coerceIn(-600f,600f);y=(y+delta.second).coerceIn(-600f,600f)
                        w=(w*scale).coerceIn(5f,1000f);angle=(angle+rotation+540f)%360f-180f
                        fun applyDrag(){edit(end){root->
                            val base=root.child("appearance").optJSONArray("attachments")?.optJSONObject(i)
                            if(base!=null&&!base.has("uid"))base.put("uid",uid)
                            val targets=if(selection.scope==0)listOfNotNull(base) else selection.patches(root).map{it.child("wear").child(uid)}
                            targets.forEach{it.put("x",x.roundToInt()).put("y",y.roundToInt()).put("width",w.roundToInt()).put("angle",angle.roundToInt())}
                        }}
                        if(end){stopTrial();applyDrag()}else sample{applyDrag()}
                    }
                }
            }
            slider("水平",current.optInt("x"),-600,600){set("x",it,false)}
            slider("垂直",current.optInt("y"),-600,600){set("y",it,false)}
            slider("旋转",current.optInt("angle"),-180,180){set("angle",it,false)}
            slider("宽度",current.optInt("width",120),5,1000){set("width",it,false)}
            return
        }
        if(tool=="播放时间"){
            if(current.has("clip"))slider("速度 %",current.optInt("speed",100),10,300){set("speed",it,false)}
            slider("开始 ms",current.optInt("start"),0,10000){set("start",it,false)}
            slider("时长 ms",current.optInt("duration"),0,10000){set("duration",it,false)}

            return
        }
        details.addView(button(if(selection.scope==0)"移除挂件" else "恢复挂件设置"){
            edit { root->
                if(selection.scope==0)root.child("appearance").optJSONArray("attachments")?.remove(i)
                else selection.patches(root).forEach { it.optJSONObject("wear")?.remove(uid) }
                editingProp=""
            }
        })
    }
    private var customOutfit=false
    private var previewFood:String?=null
    private fun addFood(path:String) {
        val id="custom-"+UUID.randomUUID()
        partSelection["食物"]="自定义"
        previewFood=id
        edit { root->
            root.list("foodImages").put(JSONObject().put("id",id).put("res",path)
                .put("name",path.substringAfterLast('/').substringBeforeLast('.')))
            val data=root.child("appearance")
            if(!data.has("foodChoices"))data.list("foodChoices").put(FoodArt.defaultArt(root))
            data.list("foodChoices").put(id)
            data.put("foodChoice",id)
        }
    }
    private fun addTile(title:String,h:Int,click:()->Unit)=box(true).apply{
        background=studioShape(ui.quiet,px(15),ui.edge,px(1));gravity=Gravity.CENTER
        contentDescription=title;setPadding(0,px(5),0,px(6))
        addView(ui.label("＋",28,false,ui.accent),-1,px(h))
        addView(ui.label(title,12,true,ui.accent),-1,px(21))
        setOnClickListener{click()}
    }
    private fun foods(){
        val stock=FoodArt.stock
        val custom=doc.optJSONArray("foodImages")?.objects().orEmpty()
        val names=stock+custom.map {it.optString("id")}
        val active=FoodArt.selected(doc).ifEmpty { listOf(FoodArt.defaultArt(doc)) }

        strip(details,listOf("食物","投食","投食-探头").filter {it in choices}.map { name->
            button(if(name=="食物")"道具展示" else name,selection.mode==name){
                selection.mode=name;playIndex=0;selection.index=0;frameTime=0;playing=name!="食物";changed()
            }
        })
        val filter=partTabs("食物",listOf("已启用","预装","自定义"))
        if(filter=="自定义")details.addView(ui.chip("从素材包借用食物"){borrow("food")},-1,px(42))
        details.addView(ui.label("点击图片预览，勾选后用于投食",12,false,ui.subtle),-1,px(32))
        if(previewFood?.let{it !in names}==true)previewFood=null
        val focus=previewFood?.takeIf{it in names}?:FoodArt.defaultArt(doc).takeIf{it in names}?:active.first()
        val cards=names.filter{when(filter){"已启用"->it in active;"预装"->it in stock;else->it !in stock}}.map { key->
            val name=FoodArt.label(host,doc,key)
            val frame=FrameLayout(host)
            val tile=sampleTile(name,"food/"+key,false,food=key,trialChange={it.put("foodChoice",key)}){
                previewFood=key;frameTime=0;playIndex=0;playing=selection.mode!="食物";changed()
            }
            tile.contentDescription="预览"+name
            if(key==focus){
                tile.background=studioShape(ui.soft,px(15),ui.accent,px(2))
                tile.isSelected=true
            }
            frame.addView(tile,-1,-2)
            val mark=CheckBox(host).apply{
                isChecked=key in active
                contentDescription="启用"+name
                buttonTintList=ColorStateList.valueOf(if(isChecked)ui.accent else ui.subtle)
                setOnClickListener{
                    val next=active.toMutableList()
                    if(isChecked)next.add(key)else next.remove(key)
                    if(next.isEmpty()){isChecked=true;note("至少保留一种食物");return@setOnClickListener}
                    val main=FoodArt.defaultArt(doc).takeIf{it in next}?:next.first()
                    edit {root->root.child("appearance").put("foodChoices",JSONArray(next)).put("foodChoice",main)}
                }
            }
            frame.addView(mark,FrameLayout.LayoutParams(px(36),px(38),Gravity.TOP or Gravity.END))
            frame
        }
        ui.grid(details,cards+addTile("添加食物",49){
            pick("添加食物",listOf("从手机导入","素材包图片")){
                if(it==0){customFood=true;importPicture()}else choosePicture(::addFood)
            }
        },3)
        if(filter=="预装")return
        val entry=custom.firstOrNull {it.optString("id")==focus}?:return
        heading("自定义食物",FoodArt.label(host,doc,focus))
        fun updateItem(k:String,v:Any) {
            edit(false) { root->root.list("foodImages").objects().first {it.optString("id")==focus}.put(k,v) }
        }
        slider("大小 %",(entry.optDouble("scale",1.0)*100).toInt(),40,150){updateItem("scale",it/100.0)}
        slider("角度",entry.optInt("angle"),-180,180){updateItem("angle",it)}
        details.addView(button("修改名称"){
            val input=EditText(host).apply {setText(entry.optString("name"));setSingleLine()}
            AlertDialog.Builder(host).setTitle("食物名称").setView(input).setPositiveButton("确定"){_,_->
                val value=input.text.toString().trim().take(50)
                if(value.isNotEmpty()){updateItem("name",value);rebuild()}
            }.setNegativeButton("取消",null).show()
        })
    }
}
