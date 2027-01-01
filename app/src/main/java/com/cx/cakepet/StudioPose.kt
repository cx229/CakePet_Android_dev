package com.cx.cakepet

import android.graphics.*
import android.view.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/** A drag cannot move an action between guards or between lifecycle stages. */
internal object StudioOrder {
    private class Move(val owner:JSONArray,val index:Int)
    fun move(items:JSONArray,from:Int,to:Int){
        require(from in 0 until items.length() && to in 0 until items.length())
        val source=items.get(from)
        if(from<to)for(i in from until to)items.put(i,items.get(i+1))
        else for(i in from downTo to+1)items.put(i,items.get(i-1))
        items.put(to,source)
    }
    fun bind(view:View,items:JSONArray,index:Int,onDrop:(Int,Int)->Unit) {
        if(items.length()<2)return
        view.setOnLongClickListener {
            it.startDragAndDrop(null,View.DragShadowBuilder(it),Move(items,index),0)
        }
        view.setOnDragListener { v,e->
            val drag=e.localState as? Move
            if(drag==null||drag.owner!==items)return@setOnDragListener false
            when(e.action){
                DragEvent.ACTION_DRAG_ENTERED->v.alpha=.52f
                DragEvent.ACTION_DRAG_EXITED,DragEvent.ACTION_DRAG_ENDED->v.alpha=1f
                DragEvent.ACTION_DROP->{
                    v.alpha=1f
                    if(drag.index!=index)v.post{onDrop(drag.index,index)}
                }
            }
            true
        }
    }
}

/** The bitmap and hit points come from one native draw. Coordinates are converted
 * back through the joint's parent, including flipped, bent and rotated poses. */
internal class StudioPose(val art:StudioArt,val root:JSONObject,val mode:String,val index:Int,
                          val original:JSONObject,val pose:String):View(art.host){
    private val ui=StudioStyle(context)
    private val playback=RigPlayback()
    private var points=emptyMap<Int,FloatArray>()
    private var bitmap:Bitmap?=null
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val source=original.getJSONObject("poses").getJSONObject(pose)
    val values=source.optJSONObject("joints")?.deep()?:JSONObject()
    private var selected=-1
    private var downX=0f
    private var downY=0f
    private var startX=0.0
    private var startY=0.0
    private var matrix:FloatArray?=null
    var onSelection:(String,Float)->Unit={_,_->}
    private val side get()=min(width,height).coerceAtLeast(1).toFloat()
    private val scale get()=side/384f
    init {
        background=ui.stage()
        contentDescription="拖动圆点修改姿势"
    }
    private val refresh=Runnable{drawTrial()}
    private fun drawTrial(){
        if(!isAttachedToWindow)return
        val changed=source.shallow().put("joints",values.deep())
        val model=original.shallow().put("poses",original.getJSONObject("poses").shallow().put(pose,changed))
        val dots=mutableMapOf<Int,FloatArray>()
        val renderer=art.engine(root,mode,384,model)
        playback.request(null,{renderer.inspect("@cakepet-rig/"+index+"/"+mode,dots,overlay=true)}) {
            if(isAttachedToWindow){bitmap=it;points=dots;invalidate()}
        }
    }
    override fun onAttachedToWindow(){super.onAttachedToWindow();drawTrial()}
    override fun onDetachedFromWindow(){removeCallbacks(refresh);playback.cancel();super.onDetachedFromWindow()}
    override fun onDraw(c:Canvas){
        val image=bitmap?:return
        c.save()
        c.translate((width-side)/2,(height-side)/2)
        c.drawBitmap(image,null,RectF(0f,0f,side,side),pen)
        for((id,m) in points){
            if(id !in StudioArt.joints.indices)continue
            val r=ui.dp(if(id==selected)7 else 4).toFloat()
            pen.color=Color.WHITE;c.drawCircle(m[4]*scale,m[5]*scale,r+ui.dp(1),pen)
            pen.color=if(id==selected)0xfff97046.toInt() else ui.fill
            c.drawCircle(m[4]*scale,m[5]*scale,r,pen)
        }
        c.restore()
    }
    private fun coords(i:Int):JSONArray {
        val key=StudioArt.joints[i]
        return values.optJSONArray(key)?:JSONArray(original.getJSONObject("joints").getJSONArray(key).toString()).also {values.put(key,it)}
    }
    fun select(i:Int){
        if(i !in StudioArt.joints.indices || !original.getJSONObject("joints").has(StudioArt.joints[i]))return
        selected=i
        onSelection(StudioArt.joints[i],coords(i).optDouble(2,0.0).toFloat())
        invalidate()
    }
    fun turn(angle:Int){
        if(selected<0)return
        coords(selected).put(2,angle)
        removeCallbacks(refresh);postDelayed(refresh,45)
    }
    fun reset(){
        if(selected<0)return
        val key=StudioArt.joints[selected]
        values.put(key,source.optJSONObject("joints")?.optJSONArray(key)?.let {JSONArray(it.toString())})
        select(selected)
        drawTrial()
    }
    override fun performClick():Boolean {super.performClick();return true}
    override fun onTouchEvent(e:MotionEvent):Boolean{
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                val px=e.x-(width-side)/2
                val py=e.y-(height-side)/2
                val nearest=points.keys.filter{it in StudioArt.joints.indices}.minByOrNull{
                    val m=points.getValue(it);hypot(px-m[4]*scale,py-m[5]*scale)
                }?:return false
                val m=points.getValue(nearest)
                if(hypot(px-m[4]*scale,py-m[5]*scale)<=ui.dp(24))select(nearest)
                if(selected<0)return false
                parent.requestDisallowInterceptTouchEvent(true)
                downX=e.x;downY=e.y
                val xy=coords(selected)
                startX=xy.getDouble(0);startY=xy.getDouble(1)
                matrix=points[StudioArt.parents[selected]]?.takeIf{StudioArt.parents[selected]>=0}
            }
            MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP->{
                if(selected<0)return false
                val local=if(matrix==null)(e.x-downX)*1000/side to (e.y-downY)*1000/side
                    else StudioArt.local(matrix,(e.x-downX)/scale,(e.y-downY)/scale)
                coords(selected).put(0,(startX+local.first).coerceIn(-9999.0,9999.0))
                    .put(1,(startY+local.second).coerceIn(-9999.0,9999.0))
                if(e.actionMasked==MotionEvent.ACTION_UP){
                    removeCallbacks(refresh);drawTrial();performClick()
                    parent.requestDisallowInterceptTouchEvent(false)
                }else if(handler?.hasCallbacks(refresh)!=true)postDelayed(refresh,50)
            }
            MotionEvent.ACTION_CANCEL->parent.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}

/** dx/dy are logical canvas units. The anchor is in original pixels, Y measured from bottom. */
internal class StudioPosition(private val art:StudioArt,private val root:JSONObject,private val mode:String,
                             private val index:Int,private val fields:Map<String,EditText>):View(art.host) {
    private val ui=StudioStyle(context)
    private val source=root.optInt("sourceRes",1000).coerceAtLeast(1)
    private val logical=root.optInt("anchorRes",128).coerceAtLeast(1)
    private val playback=RigPlayback()
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var bitmap:Bitmap?=null
    private val side get()=min(width,height)*.8f
    private fun value(k:String,default:Int=0)=fields.getValue(k).text.toString().toIntOrNull()?:default
    private val x0 get()=(width-side)/2+side*value("dx")/logical
    private val y0 get()=(height-side)/2+side*value("dy")/logical
    var anchor=false
        set(v){field=v;contentDescription=if(v)"拖动定位点" else "拖动角色";invalidate()}
    private var startX=0f
    private var startY=0f
    init {background=ui.stage();anchor=false}
    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        val pack=art.engine(root,mode,320)
        playback.request(null,{pack.inspect("@cakepet-rig/"+index+"/"+mode,mutableMapOf())}){
            if(isAttachedToWindow){bitmap=it;invalidate()}
        }
    }
    override fun onDetachedFromWindow(){playback.cancel();super.onDetachedFromWindow()}
    override fun onDraw(c:Canvas){
        val ox=x0;val oy=y0
        val ax=value("anchorX",-1).takeIf{it>=0}?:source/2
        val x=ox+side*ax/source
        val y=oy+side-side*value("anchorY")/source
        pen.style=Paint.Style.STROKE;pen.color=ui.fill;pen.strokeWidth=ui.dp(1).toFloat()
        pen.alpha=95
        c.drawRect(ox,oy,ox+side,oy+side,pen)
        pen.alpha=255;pen.style=Paint.Style.FILL
        bitmap?.let{c.drawBitmap(it,null,RectF(ox,oy,ox+side,oy+side),pen)}
        pen.color=Color.WHITE;c.drawCircle(x,y,ui.dp(8).toFloat(),pen)
        pen.color=if(anchor)0xffec692c.toInt() else ui.fill
        c.drawCircle(x,y,ui.dp(6).toFloat(),pen)
    }
    override fun performClick():Boolean {super.performClick();return true}
    override fun onTouchEvent(e:MotionEvent):Boolean{
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                parent.requestDisallowInterceptTouchEvent(true)
                startX=e.x-side*value("dx")/logical
                startY=e.y-side*value("dy")/logical
            }
            MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP->{
                if(anchor){
                    fields.getValue("anchorX").setText(((e.x-x0)/side*source).roundToInt().coerceAtLeast(0).toString())
                    fields.getValue("anchorY").setText(((y0+side-e.y)/side*source).roundToInt().toString())
                }else{
                    fields.getValue("dx").setText(((e.x-startX)/side*logical).roundToInt().toString())
                    fields.getValue("dy").setText(((e.y-startY)/side*logical).roundToInt().toString())
                }
                if(e.actionMasked==MotionEvent.ACTION_UP){
                    parent.requestDisallowInterceptTouchEvent(false);performClick()
                }
            }
            MotionEvent.ACTION_CANCEL->parent.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
