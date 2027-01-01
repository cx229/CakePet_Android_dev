package com.cx.cakepet

import android.app.AlertDialog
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
import com.google.android.material.button.MaterialButton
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
            else -> listOfNotNull(action?.optJSONArray("keyframes")?.optJSONObject(index))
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
private fun JSONObject.child(key:String) = optJSONObject(key) ?: JSONObject().also { put(key,it) }
private fun JSONObject.list(key:String) = optJSONArray(key) ?: JSONArray().also { put(key,it) }
private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONObject.cloneJson() = JSONObject(toString())

internal class LookStudio(
    private val host: RolePackEditorActivity,
    private val packId: String,
    private val dir: File,
    private val pictures:Map<String,File>,
    private val read: () -> JSONObject,
    private val update: (JSONObject) -> Unit,
    private val advanced: () -> Unit,
    private val importPicture: () -> Unit
) : DefaultLifecycleObserver {
    private val selection = LookSelection()
    private var tab = 0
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
    private lateinit var preview: ImageView
    private lateinit var tools: LinearLayout
    private lateinit var details: LinearLayout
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
    private fun button(s:String, active:Boolean=false, click:()->Unit) = MaterialButton(host).apply {
        text = s
        isAllCaps = false
        textSize = 13f
        minWidth = 0
        minimumWidth = 0
        minHeight = px(42)
        insetTop = px(2)
        insetBottom = px(2)
        cornerRadius = px(12)
        setPadding(px(10),0,px(10),0)
        backgroundTintList = ColorStateList.valueOf(if(active) Color.rgb(108,75,182) else host.getColor(R.color.cp_card_bg))
        setTextColor(if(active) Color.WHITE else host.getColor(R.color.cp_text))
        setOnClickListener { click() }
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
        if(keys.length()>0)selection.index=selection.index.coerceIn(0,keys.length()-1)
        renderer.cancel()
        pack=null
        player=RigPack.nextId()
        if(reset) rebuild() else render()
    }
    private fun edit(reset:Boolean=true, action:(JSONObject)->Unit) {
        if(staged) return
        val original=doc
        val next=original.cloneJson()
        action(next)
        if(next.toString()==original.toString())return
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
        update(from.removeLast())
        changed()
    }
    fun publishing(value:Boolean) { staged=value }
    fun attach(image: ImageView, parent:LinearLayout) {
        preview=image
        tools=box(true)
        details=box(true)
        parent.addView(tools,-1,-2)
        parent.addView(details,-1,-2)
        selection.mode=choices.firstOrNull { it=="静坐" } ?: choices.firstOrNull().orEmpty()
        host.lifecycle.addObserver(this)
        rebuild()
    }
    override fun onStart(owner:LifecycleOwner) { started=true;render() }
    override fun onStop(owner:LifecycleOwner) { started=false; stopLoop() }
    private fun stopLoop() {
        preview.removeCallbacks(tick)
        renderer.cancel()
        last=0
    }
    fun close() { host.lifecycle.removeObserver(this);started=false;stopLoop() }
    private val tick=Runnable { render() }
    private fun duration(frame:JSONObject):Long {
        val pair=frame.optJSONArray("delay")
        return (if(pair==null)frame.optLong("delay",120) else
            (pair.optLong(0)+pair.optLong(1))/2).coerceIn(1L,3600000L)
    }
    private fun render() {
        if(!started || !::label.isInitialized)return
        preview.removeCallbacks(tick)
        val frames=keys
        if(!enabled || frames.length()==0) {
            preview.setImageDrawable(null)
            label.text=if(enabled)"当前模型没有关键帧" else "骨骼已禁用，使用图片动画"
            return
        }
        val now=SystemClock.uptimeMillis()
        selection.index=selection.index.coerceIn(0,frames.length()-1)
        if(playing && last>0L) {
            frameTime+=(now-last).coerceIn(0L,250L)
            while(frameTime>=duration(frames.getJSONObject(selection.index))) {
                frameTime-=duration(frames.getJSONObject(selection.index))
                selection.index=(selection.index+1)%frames.length()
            }
        }
        last=now
        val index=selection.index
        val frame=frames.getJSONObject(index)
        val delay=duration(frame)
        frameTime=frameTime.coerceIn(0,delay-1)
        val position=(frameTime*100/delay).toInt()
        label.text="${selection.mode}   ${index+1}/${frames.length()} 帧   $position%"
        timeline.progress=index*100+position
        preview.scaleX=if(mirror)-1f else 1f
        val engine=pack ?: run {
            val snapshot=if(!baseOnly)doc else doc.cloneJson().apply {
                val mode=getJSONObject("modes").getJSONObject(selection.mode)
                (listOf(mode)+mode.getJSONArray("keyframes").objects()).forEach {
                    it.remove("look");it.remove("eyes");it.remove("eyeCues")
                }
            }
            RigPack(host.applicationContext,packId,RoleSource.FILES,if(tab==4&&previewFood!=null)snapshot.cloneJson().apply { child("appearance").put("foodChoice",previewFood) } else snapshot,pictures.toMap()).also { pack=it }
        }
        val res="@cakepet-rig/$index/${selection.mode}"
        val age=frameTime
        val bones=overlay
        val cursor=player
        renderer.request(null,{engine.render(res,cursor,age,delay,now=now,overlay=bones)}) { bitmap ->
            if(pack===engine && started) preview.setImageBitmap(bitmap)
        }
        if(playing)preview.postDelayed(tick,55)
    }
    private fun seek(progress:Int) {
        playing=false
        selection.index=progress/100
        selection.cue=0
        frameTime=duration(keys.getJSONObject(selection.index))*(progress%100)/100
        player=RigPack.nextId()
        renderer.cancel()
        render()
    }
    private fun rebuild() {
        stopLoop()
        tools.removeAllViews()
        details.removeAllViews()
        label=text("")
        timeline=SeekBar(host).apply {
            max=(keys.length()*100-1).coerceAtLeast(0)
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean) { if(user&&keys.length()>0)seek(n) }
                override fun onStartTrackingTouch(v:SeekBar) {}
                override fun onStopTrackingTouch(v:SeekBar) { rebuild() }
            })
        }
        val preset=form.optString("preset","白酥")
        strip(tools,listOf(button(CatProfiles.display(host,preset)+" ▾") {
            val names=palettes.keys().asSequence().toList()
            pick("更换形象",names.map { CatProfiles.display(host,it) }) { i-> edit { RigPresets.apply(host,it,names[i]) } }
        },button(if(enabled)"骨骼已启用" else "启用骨骼",enabled) {
            if(enabled && modes.keys().asSequence().none { name->modes.optJSONObject(name)?.optJSONArray("frames")?.objects()?.any { it.optString("res").isNotBlank() && !it.optString("res").endsWith(".cp3d.json",true) }==true }) {
                note("请先添加图片动画作为备用");return@button
            }
            edit { it.child("appearance").put("skeletonEnabled",!enabled) }
        },button("撤销"){ history(true) },button("重做"){ history(false) },button("高级"){advanced()}))
        tools.addView(label)
        if(!enabled||keys.length()==0){ render();return }
        tools.addView(timeline,-1,px(30))
        strip(tools,listOf(button(selection.mode+" ▾",true) {
            val names=choices
            pick("预览动作",names) { i ->
                selection.mode=names[i];selection.index=0;selection.cue=0;frameTime=0;changed()
            }
        },button(if(playing)"暂停" else "播放") {
            playing=!playing
            if(playing&&selection.scope==3)selection.scope=1
            selection.cue=0
            rebuild()
        },button("镜像",mirror){mirror=!mirror;rebuild()},button("骨骼",overlay){overlay=!overlay;rebuild()},
            button("基础形象",baseOnly){baseOnly=!baseOnly;changed()}))
        row(tools,*listOf("五官","表情","装扮","比例","道具").mapIndexed { i,s ->
            button(s,i==tab) {tab=i;changed()}
        }.toTypedArray())
        if(tab!=4) strip(tools, listOf("全部动作","当前动作","多个动作","指定帧").mapIndexed { i,s ->
            button(if(i==2&&selection.selected.isNotEmpty())"多选 ${selection.selected.size}" else s,i==selection.scope) {
                if(i==2) {
                    val names=choices
                    val checked=BooleanArray(names.size){names[it] in selection.selected}
                    AlertDialog.Builder(host).setTitle("选择要修改的动作")
                        .setMultiChoiceItems(names.toTypedArray(),checked) { _,n,on->checked[n]=on }
                        .setPositiveButton("确定"){_,_->
                            if(checked.any { it }) {
                                selection.selected.clear()
                                names.filterIndexed { n,_->checked[n] }.forEach { selection.selected.add(it) }
                                selection.scope=2;selection.cue=0;rebuild()
                            } else note("请至少选择一个动作")
                        }.setNegativeButton("取消",null).show()
                } else {
                    selection.scope=i;selection.cue=0
                    if(i==3)playing=false
                    rebuild()
                }
            }
        })
        if(baseOnly)details.addView(text("正在对照基础形象，关闭对照后可查看局部修改。"))
        when(tab) {0->face();1->eyes();2->outfits();3->proportions();4->foods()}
        render()
    }
    private fun slider(name:String,value:Int,min:Int,max:Int,reset:(()->Unit)?=null,save:(Int)->Unit) {
        val line=box()
        val title=text("$name  $value")
        line.addView(title,px(124),-2)
        line.addView(SeekBar(host).apply {
            this.max=max-min
            progress=value.coerceIn(min,max)-min
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(v:SeekBar) {}
                override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean) { title.text="$name  ${n+min}" }
                override fun onStopTrackingTouch(v:SeekBar) { save(v.progress+min) }
            })
        },LinearLayout.LayoutParams(0,px(42),1f))
        if(reset!=null)line.addView(button("↺"){reset()}.apply {contentDescription="恢复$name"},px(42),px(42))
        details.addView(line)
    }
    private fun effective():JSONObject {
        val result=form.cloneJson()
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
    private fun restore(title:String,fields:Collection<String>) {
        details.addView(button("恢复$title") {
            edit { root->
                selection.patches(root).forEach { target->
                    val defaults=palettes.optJSONObject(form.optString("preset","白酥"))
                    fields.forEach { key->
                        if(selection.scope==0 && defaults?.has(key)==true)target.put(key,defaults.get(key))
                        else target.remove(key)
                    }
                }
            }
        })
    }
    private fun colorPicker(name:String,key:String,color:Int) {
        val pane=box(true)
        val sample=text("")
        val input=EditText(host).apply { hint="六位色值"; setSingleLine() }
        pane.setPadding(px(18),0,px(18),0)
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
    private fun face() {
        val current=effective()
        val fields=mapOf("eyeSize" to "眼睛大小","eyeSpacing" to "眼距")
        sizes(fields)
        val styles=listOf("","yuan","nuomi","yue","snow","wolf","coffee","firefly")
        val patterns=listOf("plain","tabby","tabby","spots","mask")
        row(details,button("眼型 ▾") {
            pick("眼型",listOf("基础","常眯眼","单侧眼线","双侧眼线","高光","椭圆","墨镜猫咪","渐彩")){field("eyeStyle",styles[it])}
        },button("花纹 ▾"){
            pick("花纹",listOf("无","宽条纹","细条纹","斑点","面罩")){ n->
                edit { root->selection.patches(root).forEach { patch->
                    patch.put("pattern",patterns[n])
                    if(n==1||n==2)patch.put("stripeStyle",if(n==2)"fine" else "wide")
                }}
            }
        },button("虹膜填充 ▾") {
            pick("虹膜填充",listOf("纯色","渐变","上下分色")){n->
                edit { root->selection.patches(root).forEach { patch->
                    patch.put("gradientEyes",n!=0).put("eyeFill",listOf("solid","gradient","split")[n])
                }}
            }
        })
        val colors=mapOf("furColor" to "毛色","outlineColor" to "描边","markColor" to "花纹",
            "irisColor" to "虹膜","irisTop" to "虹膜上沿","pupilColor" to "瞳孔","mouthColor" to "嘴巴",
            "padColor" to "肉垫","wrapColor" to "绷带","highlightColor" to "高光","stripeTipColor" to "尾尖","eyeRimColor" to "眼缘")
        colors.entries.chunked(3).forEach { entries->
            row(details,*entries.map { (key,name)->
                val hex=current.optString(key,palettes.getJSONObject("白酥").optString(key,"FFFFFF"))
                val rgb=runCatching {Color.parseColor("#$hex")}.getOrDefault(Color.WHITE)
                button(name){colorPicker(name,key,rgb)}.apply {
                    val swatch=GradientDrawable().apply {
                        shape=GradientDrawable.OVAL
                        setSize(px(18),px(18));setStroke(px(1),Color.GRAY);setColor(rgb)
                    }
                    setCompoundDrawablesWithIntrinsicBounds(swatch,null,null,null)
                }
            }.toTypedArray())
        }
        restore("五官与配色",colors.keys+fields.keys+listOf("eyeStyle","pattern","gradientEyes","eyeFill","stripeStyle"))
    }
    private fun proportions(){
        val props=mapOf("headSize" to "头部大小","headWidth" to "头宽","bodyWidth" to "身体宽度",
            "earSize" to "耳朵","pawSize" to "爪子","tailLength" to "尾长","lineWidth" to "线宽")
        sizes(props)
        restore("比例",props.keys+"tailWidths")
        details.addView(text("尾巴粗细 · 根部到尾尖"))
        val widths=effective().optJSONArray("tailWidths")
        for(i in 0..6) slider("第 ${i+1} 节 %",((widths?.optDouble(i,1.0)?:1.0)*100).roundToInt(),65,135) { v->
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
                    sel.cue=(frameTime*100/duration(frame)).toInt().coerceIn(1,99)
                    rebuild()
                })
            if(sel.cue>0)details.addView(text("第 ${sel.index+1} 帧 · ${sel.cue}% 表情点"))
        }
        row(details,button("左眼",sel.left){sel.left=!sel.left||!sel.right;rebuild()},
            button("右眼",sel.right){sel.right=!sel.right||!sel.left;rebuild()},
            button("过渡 ▾"){pick("表情过渡",listOf("自动","瞬间","平滑")){n->
                edit { sel.setEye(it,"transition",listOf("auto","cut","smooth")[n]) }
            }})
        val eye=JSONObject()
        val side=if(sel.left)"left" else "right"
        fun inherit(data:JSONObject?) {
            if(data==null)return
            data.keys().forEach { k->eye.put(k,data.get(k)) }
            if(side=="right"&&!data.has("right")&&!data.optBoolean("independent")&&data.has("left"))
                eye.put("right",data.get("left"))
            data.optJSONObject(side+"Values")?.let { part->part.keys().forEach { eye.put(it,part.get(it)) } }
        }
        inherit(form.optJSONObject("eyes"))
        if(sel.scope!=0)inherit(modes.optJSONObject(sel.mode)?.optJSONObject("eyes"))
        if(sel.scope==3) {
            inherit(frame?.optJSONObject("eyes"))
            inherit(frame?.optJSONArray("eyeCues")?.objects()?.find { it.optInt("at")==sel.cue }?.optJSONObject("eyes"))
        }
        row(details,button("恢复所选眼型"){ edit { sel.clearEye(it,"type") } },
            button("恢复过渡"){ edit { sel.clearEye(it,"transition") } })
        val labels="自动 睁眼 半眯 闭眼 微笑 低落 用力 眩晕 生气 疑惑 叉眼 装傻 含泪 豆豆眼 眨眼 爱心 星星 向上 向下 向左 向右".split(" ")
        val ids="auto normal half closed smile sad squeeze spiral angry round cross goofy tears dot wink heart star up down left right".split(" ")
        labels.indices.chunked(4).forEach { group->
            row(details,*group.map { i->button(labels[i],eye.optString(side,"auto")==ids[i]){
                edit { sel.setEye(it,"type",ids[i]) }
            }}.toTypedArray())
        }
        fun adjust(k:String,name:String,lo:Int,hi:Int,default:Int=100) {
            slider(name,eye.optInt(k,default),lo,hi,{edit {sel.clearEye(it,k)}}) { n->edit(false){sel.setEye(it,k,n)} }
        }
        adjust("width","眼宽",60,125);adjust("height","眼高",60,125);adjust("open","开合",0,100)
        adjust("curve","闭眼弧度",-6,6,0);adjust("tilt","倾角",-24,24,0);adjust("pupil","瞳孔",20,140)
        adjust("x","水平位置",-32,32,0);adjust("y","垂直位置",-36,36,0)
        adjust("tears","泪光",0,100);adjust("shine","高光",0,150)
        row(details,button("复制"){copied=eye.cloneJson();note("已复制表情")},button("粘贴"){
            val data=copied ?: return@button note("请先复制表情")
            edit { root->sel.owners(root).forEach { owner->sel.eyeOwner(owner).put("eyes",data.cloneJson()) } }
        },button(if(sel.cue==0)"恢复表情" else "删除表情点"){
            edit { root->sel.owners(root).forEach { owner->
                if(sel.cue==0)owner.put("eyes",owner.optJSONObject("defaultEyes")?.cloneJson()) else {
                    val list=owner.optJSONArray("eyeCues")
                    if(list!=null)for(i in list.length()-1 downTo 0)
                        if(list.optJSONObject(i)?.optInt("at")==sel.cue)list.remove(i)
                }
            };sel.cue=0 }
        })
    }
    private val mounts=listOf("头顶","头","左耳","右耳","嘴巴","脖子","左前爪","右前爪","尾尖","重心","场景")
    private fun choosePicture(done:(String)->Unit) {
        val files=dir.walkTopDown().maxDepth(12).filter { it.isFile && it.extension.lowercase() in
            setOf("png","jpg","jpeg","webp","gif") }.map { it.relativeTo(dir).invariantSeparatorsPath }.toList()
        pick("选择素材包图片",files) { done(files[it]) }
    }
    fun pictureAdded(path:String) {
        if(customFood)addFood(path) else addWear("res",path)
    }
    private fun addWear(key:String,item:String) {
        val id=UUID.randomUUID().toString()
        if((form.optJSONArray("attachments")?.length()?:0) >= 24) {note("最多 24 个挂件");return}
        editingProp=id
        edit { root->
            val local=selection.scope!=0
            val entry=JSONObject().put("uid",id).put(key,item).put("width",160)
                .put("mount",listOf("头顶","左耳","脖子","嘴巴","左前爪","重心","尾尖","场景")[category])
            if(local) {
                root.list("wardrobe").put(entry)
                selection.patches(root).forEach { it.child("wear").child(id).put("hidden",false) }
            } else root.child("appearance").list("attachments").put(entry)
        }
    }
    private fun outfits() {
        val slots=listOf("头部","耳部","颈部","嘴部","前爪","身躯","尾部","特效")
        strip(details,slots.mapIndexed { i,name->button(name,i==category){category=i;rebuild()} })
        val switches=listOf(
            mapOf("dragonHorns" to "小龙角","crownHorns" to "金色龙角","visor" to "护目镜","shades" to "墨镜"),
            mapOf("earTag" to "耳饰","jadeEars" to "青耳","darkEars" to "深色耳尖","fireflyClip" to "耳结","cloudEarring" to "云纹耳饰"),
            mapOf("bell" to "红绳铃铛","bow" to "蝴蝶结","goldRibbon" to "金色领结","tasselCollar" to "流苏项圈","scarf" to "围巾"),
            emptyMap(),mapOf("pads" to "肉垫","goldGuard" to "护手","wrapPaw" to "绷带"),
            mapOf("jadeScales" to "龙鳞"),mapOf("cloudTail" to "云纹","jadeTail" to "青尾","wrapTail" to "绷带","stars" to "星星"),emptyMap()
        )[category]
        strip(details,listOf(button("预装",!customOutfit){customOutfit=false;rebuild()},
            button("自定义",customOutfit){customOutfit=true;rebuild()}))
        if(!customOutfit) {
            val current=effective()
            if(switches.isEmpty())details.addView(text("此部位暂无预装装扮，可添加自定义图片或动画。"))
            switches.entries.chunked(3).forEach { group->
                row(details,*group.map { (k,v)->
                    val active=current.optBoolean(k, k=="bell"&&current.optString("faceStyle")=="yuan" ||
                        k=="stars"&&current.optString("faceStyle")=="nuomi")
                    button(v,active){field(k,!active)}
                }.toTypedArray())
            }
            if(switches.isNotEmpty())restore("本部位",switches.keys)
            return
        }
        strip(details,listOf(button("＋ 图片"){choosePicture{addWear("res",it)}},
            button("从手机导入"){customFood=false;importPicture()},
            button("＋ 动画"){
                val names=modes.keys().asSequence().filter { it!=selection.mode }.toList()
                pick("选择动画",names){addWear("clip",names[it])}
            },button("＋ 铃铛"){addWear("kind","bell")}))
        val items=form.optJSONArray("attachments")?.objects().orEmpty()
        val extra=doc.optJSONArray("wardrobe")?.objects().orEmpty().filter { e->items.none {it.optString("uid")==e.optString("uid")} }
        val all=items+if(selection.scope==0)emptyList() else extra
        if(all.isEmpty())return
        fun idOf(i:Int)=all[i].optString("uid","legacy-$i")
        val i=all.indices.firstOrNull {idOf(it)==editingProp}?:0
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
        strip(details,all.mapIndexed { n,e->
            val title=e.optString("res",e.optString("clip",e.optString("kind","挂件"))).substringAfterLast('/')
            button("${n+1} $title",n==i){editingProp=idOf(n);rebuild()}
        })
        val hidden=current.optBoolean("hidden",i>=items.size)
        row(details,button(current.optString("mount","头顶")+" ▾"){
            pick("挂点",mounts){set("mount",mounts[it])}
        },button("图层 ▾"){
            pick("图层",listOf("身体后","头部后","最前方")){set("z",it-1)}
        },button(if(hidden)"显示" else "隐藏"){set("hidden",!hidden)})
        row(details,button("跟随旋转",current.optBoolean("follow",true)){set("follow",!current.optBoolean("follow",true))},
            button("镜像",current.optBoolean("mirror")){set("mirror",!current.optBoolean("mirror"))},
            button("循环",current.optBoolean("loop",true)){set("loop",!current.optBoolean("loop",true))})
        slider("水平",current.optInt("x"),-600,600){set("x",it,false)}
        slider("垂直",current.optInt("y"),-600,600){set("y",it,false)}
        slider("旋转",current.optInt("angle"),-180,180){set("angle",it,false)}
        slider("宽度",current.optInt("width",120),5,1000){set("width",it,false)}
        if(current.has("clip"))slider("速度 %",current.optInt("speed",100),10,300){set("speed",it,false)}
        slider("开始 ms",current.optInt("start"),0,10000){set("start",it,false)}
        slider("时长 ms",current.optInt("duration"),0,10000){set("duration",it,false)}
        details.addView(text("时长为 0 时持续显示。"))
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
    private fun foods(){
        val stock=FoodArt.stock
        val custom=doc.optJSONArray("foodImages")?.objects().orEmpty()
        val names=stock+custom.map {it.optString("id")}
        val active=FoodArt.selected(doc).ifEmpty { listOf(FoodArt.defaultArt(doc)) }
        details.addView(text("可多选。素材包共享食物列表，各角色在投食设置中单独调整权重。"))
        strip(details,listOf("食物","投食","投食-探头").filter {it in choices}.map { name->
            button(if(name=="食物")"道具展示" else name,selection.mode==name){
                selection.mode=name;selection.index=0;frameTime=0;playing=name!="食物";changed()
            }
        })
        names.chunked(2).forEach { group->
            row(details,*group.map { art->
                button(FoodArt.label(host,doc,art),art in active) {
                    val next=active.toMutableList()
                    if(art in active) {
                        if(next.size==1)return@button note("至少保留一种食物")
                        next.remove(art)
                    } else next.add(art)
                    previewFood=if(art in next)art else next.first()
                    edit { root->root.child("appearance").put("foodChoices",JSONArray(next)).put("foodChoice",previewFood) }
                }
            }.toTypedArray())
        }
        row(details,button("从手机添加"){customFood=true;importPicture()},
            button("从素材包添加"){choosePicture(::addFood)})
        val focus=previewFood?:active.first()
        details.addView(button("预览 · "+FoodArt.label(host,doc,focus)+" ▾") {
            pick("预览食物",active.map {FoodArt.label(host,doc,it)}){previewFood=active[it];changed()}
        })
        val entry=custom.firstOrNull {it.optString("id")==focus}?:return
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
