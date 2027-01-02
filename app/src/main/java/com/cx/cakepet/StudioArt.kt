package com.cx.cakepet

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

internal fun JSONObject.shallow()=JSONObject().also { copy -> keys().forEach {copy.put(it,get(it))} }
internal fun JSONObject.deep()=JSONObject(toString())
internal fun JSONObject.frames(name:String)=getJSONObject("modes").getJSONObject(name).getJSONArray("keyframes")
internal fun studioShape(color:Int, radius:Int, edge:Int=0, stroke:Int=0)=GradientDrawable().apply {
    cornerRadius=radius.toFloat()
    setColor(color)
    if(stroke>0)setStroke(stroke,edge)
}

/** Read immutable model files once per editor, then send only poses used by this preview.
 * No editing gesture modifies an installed JSON file or a live player's session. */
internal class StudioArt(val host:ComponentActivity,val id:String,private val dir:File,
                         private val files:Map<String,File> = emptyMap()) {
    private val app=host.applicationContext
    private val models=LruCache<String,JSONObject>(3)
    private val cache=object:LruCache<String,Bitmap>(4 shl 20) {
        override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount
    }
    @Synchronized fun model(path:String):JSONObject {
        models.get(path)?.let {return it}
        val f=File(dir,path).canonicalFile
        require(f.toPath().startsWith(dir.canonicalFile.toPath())&&f.isFile&&f.length()<=8L*1024*1024)
        return JSONObject(f.readText()).also {models.put(path,it)}
    }
    fun engine(root:JSONObject,mode:String,size:Int=320,override:JSONObject?=null):RigPack {
        val all=root.getJSONObject("modes")
        val modes=JSONObject()
        fun include(name:String) {all.optJSONObject(name)?.let { modes.put(name,it) }}
        include(mode)
        if(mode=="扒鱼"){include("趴着");include("快速向左提起")}
        for(items in listOf(root.optJSONObject("appearance")?.optJSONArray("attachments"),root.optJSONArray("wardrobe"))) {
            if(items!=null)for(i in 0 until items.length())include(items.optJSONObject(i)?.optString("clip").orEmpty())
        }
        val sample=JSONObject().put("appearance",root.optJSONObject("appearance"))
            .put("wardrobe",root.optJSONArray("wardrobe")).put("foodImages",root.optJSONArray("foodImages"))
            .put("modes",modes).put("decodeTarget",size)
        return RigPack(app,id,RoleSource.FILES,sample,files.toMap(),previewModel={path->
            val rig=override?.takeIf {all.optJSONObject(mode)?.optString("rig")==path}?:model(path)
            val allPoses=rig.getJSONObject("poses")
            val poses=JSONObject()
            modes.keys().forEach { key->
                val m=modes.getJSONObject(key)
                if(m.optString("rig")==path) {
                    val frames=m.optJSONArray("keyframes")
                    if(frames!=null)for(i in 0 until frames.length()){
                        val name=frames.optJSONObject(i)?.optString("pose","idle")?:"idle"
                        poses.put(name,allPoses.opt(name))
                    }
                }
            }
            if(poses.length()==0)rig else rig.shallow().put("poses",poses)
        })
    }

    // Same reference canvas as the desktop part picker. Preserve full framing for custom models.
    fun partPicture(root:JSONObject,mode:String,key:String):Bitmap? {
        val image=engine(root,mode,240).inspect("@cakepet-rig/0/$mode",mutableMapOf())?:return null
        if(!root.obj("appearance").optString("model").startsWith("baisu/"))return trim(image)
        val crop=when(key){
            "earShape","earTipChoice","innerEar"->intArrayOf(54,48,156,94)
            "forehead","jadeCurl"->intArrayOf(82,69,99,76)
            "chinStyle","whiskers","mouthStyle"->intArrayOf(54,129,156,75)
            "noseLines","mole","blush","cheekGems"->intArrayOf(73,115,117,75)
            "chestStyle","pawStyle","pads"->intArrayOf(62,152,134,88)
            "faceContour","cheekFur"->intArrayOf(45,55,172,156)
            else->if(mode=="走路")intArrayOf(0,88,130,130) else return trim(image)
        }
        val x=crop[0]*image.width/240
        val y=crop[1]*image.height/240
        return Bitmap.createBitmap(image,x,y,(crop[2]*image.width/240).coerceIn(1,image.width-x),
            (crop[3]*image.height/240).coerceIn(1,image.height-y))
    }

    fun picture(root:JSONObject,mode:String,frame:Int=0,eyes:Boolean=false,model:JSONObject?=null):Bitmap? {
        val points=mutableMapOf<Int,FloatArray>()
        val image=engine(root,mode,if(eyes)256 else 144,model)
            .inspect("@cakepet-rig/$frame/$mode",points)?:return null
        if(!eyes)return trim(image)
        val l=points[-2]?:return image
        val r=points[-1]?:return image
        val w=(abs(l[4]-r[4])+42).roundToInt().coerceIn(76,image.width)
        val h=(w*.54f).roundToInt().coerceIn(43,image.height)
        return Bitmap.createBitmap(image,((l[4]+r[4]-w)/2).toInt().coerceIn(0,image.width-w),
            ((l[5]+r[5]-h)/2).toInt().coerceIn(0,image.height-h),w,h)
    }
    // Card framing only. The live stage retains a stable camera between frames.
    private fun trim(image:Bitmap):Bitmap {
        val w=image.width
        val h=image.height
        val row=IntArray(w)
        var l=w;var r=-1;var t=h;var b=-1
        for(y in 0 until h){
            image.getPixels(row,0,w,0,y,w,1)
            for(x in row.indices)if((row[x] ushr 24)>32){
                l=min(l,x);r=max(r,x);t=min(t,y);b=y
            }
        }
        if(r<l)return image
        l=max(0,l-3);t=max(0,t-3)
        return Bitmap.createBitmap(image,l,t,min(w,r+4)-l,min(h,b+4)-t)
    }
    fun readThumbnail(file:File):Bitmap? {
        if(file !in files.values && !file.canonicalFile.toPath().startsWith(dir.canonicalFile.toPath()))return null
        val opt=BitmapFactory.Options().apply {inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.path,opt)
        if(opt.outWidth<=0||opt.outHeight<=0)return null
        opt.inJustDecodeBounds=false
        while(max(opt.outWidth,opt.outHeight)/opt.inSampleSize.coerceAtLeast(1)>320)
            opt.inSampleSize=2*opt.inSampleSize.coerceAtLeast(1)
        return BitmapFactory.decodeFile(file.path,opt)
    }
    fun image(key:String,read:()->Bitmap?):ImageView=Thumbnail(host,key,cache,read)
    fun clear(){cache.evictAll();models.evictAll()}

    // Use a single queue and cancel cards that leave the window. Hidden panels cost no draws.
    private class Thumbnail(val host:ComponentActivity,val key:String,val cache:LruCache<String,Bitmap>,
                            read:()->Bitmap?):ImageView(host),ViewTreeObserver.OnPreDrawListener {
        private var loader:(()->Bitmap?)?=read
        private val rect=Rect()
        private var job:Job?=null
        private var completed=false
        init { scaleType=ScaleType.FIT_CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onAttachedToWindow(){
            super.onAttachedToWindow()
            if(!completed) {
                val cached=cache.get(key)
                if(cached!=null){setImageBitmap(cached);completed=true;loader=null}
                else viewTreeObserver.addOnPreDrawListener(this)
            }
        }
        override fun onPreDraw():Boolean {
            if(!isShown||!isAttachedToWindow||!getLocalVisibleRect(rect))return true
            viewTreeObserver.removeOnPreDrawListener(this)
            val read=loader?:return true
            job=host.lifecycleScope.launch {
                val result=withContext(worker) {
                    cache.get(key)?:runCatching(read).getOrNull()?.also { cache.put(key,it) }
                }
                if(isAttachedToWindow) {
                    completed=true
                    loader=null
                    if(result!=null)setImageBitmap(result) else setImageResource(android.R.drawable.ic_menu_gallery)
                }
            }
            return true
        }
        override fun onDetachedFromWindow(){
            if(viewTreeObserver.isAlive)viewTreeObserver.removeOnPreDrawListener(this)
            job?.cancel()
            super.onDetachedFromWindow()
        }
    }
    companion object {
        val worker=Dispatchers.IO.limitedParallelism(1)
        val joints="重心 骨盆 脊柱 胸口 颈部 头 左耳 右耳 左眼 右眼 下颌 左肩 左肘 左前爪 右肩 右肘 右前爪 左髋 左膝 左后爪 右髋 右膝 右后爪 尾根 尾一 尾二 尾三 尾四 尾五 尾尖".split(" ")
        val parents=intArrayOf(-1,0,1,2,3,4,5,5,5,5,5,3,11,12,3,14,15,1,17,18,1,20,21,1,23,24,25,26,27,28)
        fun local(m:FloatArray?,dx:Float,dy:Float):Pair<Float,Float>{
            if(m==null)return dx to dy
            val det=m[0]*m[3]-m[1]*m[2]
            if(abs(det)<.00001f)return 0f to 0f
            return (m[3]*dx-m[2]*dy)/det to (m[0]*dy-m[1]*dx)/det
        }
    }
}
