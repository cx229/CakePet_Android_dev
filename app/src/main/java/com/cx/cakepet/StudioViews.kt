package com.cx.cakepet

import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.*
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.PathParser
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import kotlin.math.*

internal class StudioStyle(val ctx:Context) {
    fun dp(n:Int)=(ctx.resources.displayMetrics.density*n).roundToInt()
    val dark=Color.luminance(ctx.getColor(R.color.cp_bg))<.42f
    val ink=ctx.getColor(R.color.cp_title)
    val subtle=ctx.getColor(R.color.cp_sub)
    val card=ctx.getColor(R.color.cp_card_bg)
    val accent=ctx.getColor(R.color.cp_accent)
    val fill=ctx.getColor(R.color.cp_btn_primary_bg)
    val onFill=ctx.getColor(R.color.cp_btn_primary_text)
    val soft=ctx.getColor(R.color.cp_soft)
    val edge=ctx.getColor(R.color.cp_subtle)
    val quiet=ctx.getColor(R.color.cp_input)
    fun stage(plain:Boolean=false):GradientDrawable {
        val colors=if(plain)intArrayOf(card,card) else intArrayOf(
            ctx.getColor(R.color.cp_stage_start),ctx.getColor(R.color.cp_stage_end),ctx.getColor(R.color.cp_studio_end))
        return GradientDrawable(GradientDrawable.Orientation.TL_BR,colors).apply {
            cornerRadius=ctx.resources.getDimension(R.dimen.cp_radius_card)
        }
    }
    fun label(s:String,sp:Int=13,bold:Boolean=false,color:Int=ink)=TextView(ctx).apply {
        text=s;textSize=sp.toFloat();setTextColor(color);gravity=Gravity.CENTER
        if(bold)setTypeface(typeface,Typeface.BOLD)
        isSingleLine=true;setHorizontallyScrolling(false);ellipsize=android.text.TextUtils.TruncateAt.END
        includeFontPadding=false
    }
    fun chip(s:String,on:Boolean=false,click:()->Unit)=label(s,12,on,if(on)accent else ink).apply {
        setPadding(dp(8),dp(3),dp(8),dp(3));minHeight=dp(36)
        background=studioShape(if(on)soft else quiet,dp(11))
        foreground=ctx.getDrawable(R.drawable.settings_row_ripple)
        setOnClickListener{click()};isSelected=on
    }
    private val pathData=mapOf(
            "adjust" to "M3 6 H8 M13 6 H21 M3 12 H14 M19 12 H21 M3 18 H6 M11 18 H21 M8 4 V8 H12 V4 Z M14 10 V14 H18 V10 Z M6 16 V20 H10 V16 Z",
            "link" to "M9 15 L15 9 M10 7 L13 4 Q17 0 21 4 Q24 8 20 12 L17 15 M14 17 L11 20 Q7 24 3 20 Q0 16 4 12 L7 9",
            "filter" to "M3 5 H21 L14 13 V19 L10 21 V13 Z",
            "back" to "M14 6 L8 12 L14 18","next" to "M10 6 L16 12 L10 18",
            "play" to "M8 5 L19 12 L8 19 Z","pause" to "M8 6 V18 M16 6 V18",
            "loop" to "M3 12 V10 Q3 6 7 6 H20 L17 3 M21 12 V14 Q21 18 17 18 H4 L7 21",
            "undo" to "M8 5 L3 10 L8 15 M4 10 H14 Q20 10 20 16 V18",
            "redo" to "M16 5 L21 10 L16 15 M20 10 H10 Q4 10 4 16 V18",
            "mirror" to "M12 3 V21 M8 7 L2 17 H8 Z M16 7 L22 17 H16 Z",
            "bones" to "M9 5 A3 3 0 1 1 15 5 A3 3 0 1 1 9 5 M12 9 V15 M5 10 L12 12 L19 10 M6 21 L12 15 L18 21",
            "paper" to "M12 3 A9 9 0 1 0 12 21 A9 9 0 1 0 12 3 M12 4 V20 M16 7 V17",
            "focus" to "M4 9 V5 H9 M15 5 H20 V9 M4 15 V19 H9 M15 19 H20 V15 M9 12 A3 3 0 1 1 15 12 A3 3 0 1 1 9 12",
            "more" to "M5 12 H5.4 M12 12 H12.4 M19 12 H19.4",
            "外观" to "M12 3 C1 3 -1 18 9 20 C17 23 10 14 17 14 C25 15 22 3 12 3 M6 12 H7 M9 8 H10 M14 7 H15",
            "五官" to "M2 12 Q12 -3 22 12 Q12 27 2 12 M9 12 A3 3 0 1 0 15 12 A3 3 0 1 0 9 12",
            "表情" to "M3 12 A9 9 0 1 0 21 12 A9 9 0 1 0 3 12 M8 10 H9 M15 10 H16 M8 14 Q12 19 16 14",
            "装扮" to "M10 10 L4 5 Q1 12 4 19 L10 14 H14 L20 19 Q23 12 20 5 L14 10 Z M10 10 V14 M14 10 V14",
            "比例" to "M4 10 V4 H10 M14 20 H20 V14 M4 14 V20 H10 M14 4 H20 V10 M5 19 L19 5",
            "道具" to "M4 8 H20 V20 H4 Z M3 12 H21 M12 8 V20 M12 8 C2 8 7 -3 12 8 C17 -3 22 8 12 8"
        )
    // A tooltip alone can consume touches even if isClickable is false. Compound
    // controls keep their one touch target and accessibility label on the parent.
    fun glyph(name:String,active:Boolean=false):View=object:View(ctx){
        val glyph=PathParser.createPathFromPathData(pathData.getValue(name))!!
        val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style=if(name=="play")Paint.Style.FILL else Paint.Style.STROKE
            strokeWidth=if(name=="more")3.4f else 1.85f;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
            color=if(active&&name.length==2)accent else if(active) onFill else ink
        }
        init {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        override fun onDraw(c:Canvas) {
            val scale=min(min(width,height)*.63f,dp(23).toFloat())/24f
            c.save();c.translate(width/2f-12*scale,height/2f-12*scale);c.scale(scale,scale)
            c.drawPath(glyph,pen);c.restore()
        }
    }
    fun icon(name:String,desc:String,active:Boolean=false,action:()->Unit)=glyph(name,active).apply {
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        contentDescription=desc;isSelected=active
        background=studioShape(if(active)fill else card,dp(13))
        setOnClickListener {action()};tooltipText=desc
    }
    fun tile(name:String,pic:ImageView,on:Boolean=false,h:Int=60,badge:String="",click:()->Unit):LinearLayout {
        val item=LinearLayout(ctx).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(3),dp(3),dp(3),dp(3))
            background=studioShape(if(on)soft else quiet,dp(12),accent,if(on)dp(1) else 0)
            gravity=Gravity.CENTER;contentDescription=name;isSelected=on
            setOnClickListener { click() }
        }
        val frame=FrameLayout(ctx)
        frame.addView(pic,-1,-1)
        if(badge.isNotEmpty())frame.addView(label(badge,10,true,accent).apply {
            background=studioShape(soft,dp(6));setPadding(dp(4),0,dp(4),0)
        },FrameLayout.LayoutParams(-2,dp(17),Gravity.TOP or Gravity.START))
        if(on && h>40)frame.addView(label("✓",11,true,onFill).apply {background=studioShape(fill,dp(10))},
            FrameLayout.LayoutParams(dp(18),dp(18),Gravity.TOP or Gravity.END))
        item.addView(frame,-1,dp(h))
        item.addView(label(name,11,on,if(on)accent else ink).apply {
            minHeight=dp(20)
            setSingleLine(false)
            maxLines=2
            ellipsize=android.text.TextUtils.TruncateAt.END
        },-1,-2)
        return item
    }
    fun grid(parent:LinearLayout,views:List<View>,cols:Int) {
        val columns=if(ctx.resources.configuration.fontScale>1.24f && cols>=3) cols-1 else cols
        views.chunked(columns).forEach { group->
            val row=LinearLayout(ctx)
            repeat(columns) { i->row.addView(group.getOrNull(i)?:View(ctx),LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))}) }
            parent.addView(row,-1,-2)
        }
    }
    fun sheet(title:String,body:(BottomSheetDialog,LinearLayout,LinearLayout)->Unit) {
        val d=BottomSheetDialog(ctx)
        val area=LinearLayout(ctx).apply {orientation=LinearLayout.VERTICAL;setBackgroundResource(R.drawable.menu_bg);setPadding(dp(12),dp(8),dp(12),dp(14))}
        area.addView(View(ctx).apply {background=studioShape(edge,dp(2))},LinearLayout.LayoutParams(dp(40),dp(4)).apply {gravity=Gravity.CENTER_HORIZONTAL})
        val bar=LinearLayout(ctx).apply {gravity=Gravity.CENTER_VERTICAL}
        bar.addView(label(title,16,true).apply {gravity=Gravity.START or Gravity.CENTER_VERTICAL},LinearLayout.LayoutParams(0,dp(46),1f))
        bar.addView(chip("完成"){d.dismiss()})
        area.addView(bar)
        val list=LinearLayout(ctx).apply {orientation=LinearLayout.VERTICAL}
        body(d,area,list)
        area.addView(androidx.core.widget.NestedScrollView(ctx).apply {addView(list)},LinearLayout.LayoutParams(-1,0,1f))
        d.setContentView(area)
        val compact=ctx.resources.configuration.screenHeightDp < 480
        area.layoutParams=area.layoutParams.apply {
            height=(ctx.resources.displayMetrics.heightPixels * if(compact) .94f else .78f).toInt()
        }
        d.behavior.state=BottomSheetBehavior.STATE_EXPANDED
        d.show()
    }
}

/** A gesture owns either the camera or the selected accessory until all fingers lift. */
internal class StudioViewport(context:Context):ImageView(context) {
    var onZoom:((Boolean)->Unit)?=null
    private var enlarged=false
    var centerIdle=false
    var zoom=1f
    var shiftX=0f
    var shiftY=0f
    var mirrored=false
    var moveWear:((Float,Float,Float,Float,Boolean)->Unit)?=null
    private var lastX=0f
    private var lastY=0f
    private var span=0f
    private var angle=0f
    private var count=0
    private var wore=false
    val side get()=min(width,height).coerceAtLeast(1).toFloat()*(if(centerIdle)1f else .92f)
    init {scaleType=ScaleType.MATRIX}
    private val gestures=GestureDetector(context,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onDoubleTap(e:MotionEvent):Boolean {fit();return true}
    })
    fun fit(){zoom=1f;shiftX=0f;shiftY=0f;sync()}
    fun sync(){
        if(enlarged!=(zoom>1.05f)){
            enlarged=zoom>1.05f
            onZoom?.invoke(enlarged)
        }
        val bmp=drawable?:return
        val size=side*zoom
        val maxX=max(0f,(size-width)/2)
        val maxY=max(0f,(size-height)/2)
        shiftX=shiftX.coerceIn(-maxX,maxX);shiftY=shiftY.coerceIn(-maxY,maxY)
        imageMatrix=Matrix().apply {
            setScale((if(mirrored)-size else size)/bmp.intrinsicWidth,size/bmp.intrinsicHeight)
            postTranslate((width+(if(mirrored)size else -size))/2+shiftX,(height-size)/2+shiftY-if(centerIdle)side*.145f*(2f-zoom).coerceIn(0f,1f) else 0f)
        }
    }
    override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){super.onSizeChanged(w,h,ow,oh);sync()}
    override fun performClick():Boolean {super.performClick();return true}
    override fun onTouchEvent(e:MotionEvent):Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        gestures.onTouchEvent(e)
        val two=e.pointerCount>=2
        val x=if(two)(e.x+e.getX(1))/2 else e.x
        val y=if(two)(e.y+e.getY(1))/2 else e.y
        val a=if(two)atan2(e.getY(1)-e.y,e.getX(1)-e.x)*180f/PI.toFloat() else 0f
        val r=if(two)hypot(e.getX(1)-e.x,e.getY(1)-e.y).coerceAtLeast(1f) else 1f
        if(e.actionMasked==MotionEvent.ACTION_DOWN)wore=false
        if(e.actionMasked==MotionEvent.ACTION_MOVE&&count==e.pointerCount) {
            val ratio=r/span.coerceAtLeast(1f)
            val dx=x-lastX;val dy=y-lastY
            val adjust=moveWear
            if(adjust!=null){
                wore=true
                adjust(dx*(if(mirrored)-1f else 1f)/side/zoom,dy/side/zoom,ratio,((a-angle+540f)%360f-180f)*(if(mirrored)-1 else 1),false)
            } else {
                val prev=zoom;zoom=(zoom*ratio).coerceIn(1f,6f)
                shiftX+=(x-width/2f-shiftX)*(1-zoom/prev)+dx
                shiftY+=(y-height/2f-shiftY)*(1-zoom/prev)+dy
                sync()
            }
        }
        if(e.actionMasked==MotionEvent.ACTION_UP||e.actionMasked==MotionEvent.ACTION_CANCEL){
            if(wore)moveWear?.invoke(0f,0f,1f,0f,true)
            if(e.actionMasked==MotionEvent.ACTION_UP)performClick()
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        count=e.pointerCount;lastX=x;lastY=y;span=r;angle=a
        return true
    }
}
