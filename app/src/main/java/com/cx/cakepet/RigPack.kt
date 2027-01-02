package com.cx.cakepet

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

internal object RigNative {
    init { System.loadLibrary("CakeRig") }
    external fun execute(request: ByteBuffer, result: ByteBuffer): Int
}

internal class RigPack(
    private val ctx: Context, private val base: String, private val source: RoleSource,
    private val root: JSONObject,
    private val files: Map<String,File> = emptyMap(),
    private val meal: MealLook? = null,
    private val previewModel: ((String) -> JSONObject?)? = null
) {
    companion object {
        // Simultaneous instances of the same material share read-only inputs
        // and cached frames, never a cursor, velocity or animation clock.
        private data class Source(val path: String, val type: RoleSource, val revision: Long)
        private val sessions by lazy { android.util.LruCache<Source, WeakReference<RigPack>>(12) }
        @Synchronized fun playback(ctx: Context, base: String, source: RoleSource, root: JSONObject,
                                   text: String, refresh: Boolean = false): RigPack {
            val key = Source(base, source, RolePackEditing.revision(base))
            if (!refresh) sessions.get(key)?.get()?.let { if (it.manifest == text) return it }
            return RigPack(ctx.applicationContext, base, source, root).also {
                it.manifest = text
                sessions.put(key, WeakReference(it))
            }
        }
        private val serial = AtomicLong()
        fun nextId() = serial.incrementAndGet()
        private fun buffer(n: Int) = ByteBuffer.allocateDirect(n).order(ByteOrder.LITTLE_ENDIAN)
        private val nested = ThreadLocal.withInitial { buffer(1024 * 1024) }
        private val scratch = ThreadLocal.withInitial { buffer(1024 * 1024) }
    }
    private val variants = android.util.LruCache<Pair<Long,String>,RigPack>(6)
    @Synchronized fun withMeal(look:MealLook):RigPack {
        val key=look.source.id to look.art
        variants.get(key)?.let { return it }
        // Reuse the model and mode JSON, copying just the palette delta.
        val snapshot=JSONObject()
        root.keys().forEach { snapshot.put(it,root.get(it)) }
        val form=JSONObject(root.optJSONObject("appearance")?.toString()?:"{}")
        snapshot.put("appearance",form.put("foodChoice",look.art))
        if(look.art.startsWith("custom-")) {
            val picture=FoodArt.image(look.source.root,look.art) ?: return this
            snapshot.put("foodImages",org.json.JSONArray().put(JSONObject(picture.toString()).put("res","__meal__.png")))
        }
        return RigPack(ctx.applicationContext,base,source,snapshot,files,look).also { variants.put(key,it) }
    }

    private var manifest: String? = null
    internal val id = if(previewModel==null) nextId() else -nextId()
    internal val renders = AtomicLong()
    private val profiles = ConcurrentHashMap<String, Int>()
    private val pictures = object : android.util.LruCache<String, Bitmap>(8 shl 20) {
        override fun sizeOf(key:String,value:Bitmap) = value.allocationByteCount
    }
    @Suppress("DEPRECATION")
    private val movies = android.util.LruCache<String, Movie>(4)
    private val side = root.optInt("decodeTarget", 256).coerceIn(128, 512)
    @Volatile private var opened = false

    private fun open(path: String): InputStream {
        require(path.isNotEmpty() && !path.startsWith('/') && !path.contains('\\') &&
            path.split('/').none { it == ".." || it == "." || it.isEmpty() })
        files[path]?.let { return it.inputStream() }
        if (source == RoleSource.ASSETS) return ctx.assets.open("$base/$path")
        val dir = File(ctx.filesDir, "roles/$base").canonicalFile
        val file = File(dir, path).canonicalFile
        require(file.toPath().startsWith(dir.toPath()) && file.isFile && file.length() <= 32L * 1024 * 1024)
        return file.inputStream()
    }

    @Synchronized private fun load(out: ByteBuffer, reload: Boolean = false): Boolean {
        // Diagnostics and preview preparation can request the same model at once.
        if (opened && !reload) return true
        val models = JSONObject()
        val modes = root.getJSONObject("modes")
        val paths = mutableSetOf<String>()
        modes.keys().forEach { name ->
            val m = modes.optJSONObject(name) ?: return@forEach
            paths.add(m.optString("rig"))
            m.optJSONArray("frames")?.let { frames ->
                for (i in 0 until frames.length()) paths.add(frames.optJSONObject(i)?.optString("res").orEmpty())
            }
        }
        paths.filter { it.endsWith(".cp3d.json", true) }.forEach { path ->
            runCatching { previewModel?.invoke(path) ?: open(path).bufferedReader().use { JSONObject(it.readText()) } }
                .onSuccess { models.put(path, it) }
                .onFailure { Log.w("CakeRig", "无法加载骨骼 $path", it) }
        }
        val bytes = JSONObject().put("appearance", root.optJSONObject("appearance") ?: JSONObject())
            .put("wardrobe", root.optJSONArray("wardrobe")).put("foodImages", root.optJSONArray("foodImages"))
            .put("modes", modes).put("rigs", models).toString().toByteArray()
        val input = buffer(12+bytes.size).putLong(id).putInt(0).put(bytes)
        opened = RigNative.execute(input, out) >= 0
        return opened
    }

    private fun call(input: ByteBuffer, out: ByteBuffer): Int {
        out.clear()
        if (!opened && !load(out)) return -3
        val n = RigNative.execute(input, out)
        return if (n == -1 && load(out, reload = true)) RigNative.execute(input, out) else n
    }

    private fun request(op: Int, name: String): ByteBuffer {
        val bytes = name.toByteArray()
        return buffer(16 + bytes.size + if (op == 1 || op == 7) 0 else if(op==2)56 else 48)
            .putLong(id).putInt(op).putInt(bytes.size).put(bytes)
    }

    fun ready(res: String): Boolean = profile(RigModes.name(res)) > 0
    fun profile(name: String): Int = profiles.getOrPut(name) {
        runCatching { call(request(7, name), scratch.get()!!).coerceAtLeast(0) }
            .onFailure { Log.e("CakeRig", "骨骼引擎不可用", it) }.getOrDefault(0)
    }

    // No player history, random timing or screen coordinates enter a cacheable sample.
    fun sample(key: RigFrames.Key, transform: (Bitmap, String) -> Bitmap): Bitmap? {
        RigFrames.get(key)?.let { return it }
        return runCatching {
            draw(key.mode, key.index, 0, key.age.toLong(), key.duration.toLong(), 0.0,
                1, -1f, 0, if (key.overlay) 6 else 5)?.let { transform(it, key.transform) }
        }.onFailure { Log.e("CakeRig", "预渲染失败 $key", it) }.getOrNull()?.also { RigFrames.put(key, it) }
    }

    fun render(res: String, player: Long = nextId(), age: Long = 0, delay: Long = 120,
               x: Double = 0.0, facing: Int = 1, flight: Float = -1f,
               now: Long = SystemClock.uptimeMillis(), overlay: Boolean = false, gazeX:Float=0f, gazeY:Float=0f): Bitmap? =
        runCatching { draw(RigModes.name(res), RigModes.index(res), player, age, delay, x,
            facing, flight, now, if (overlay) 3 else 2,gazeX=gazeX,gazeY=gazeY) }
            .onFailure { Log.e("CakeRig", "绘制失败 $res", it) }.getOrNull()

    fun inspect(res:String, points:MutableMap<Int,FloatArray>, player:Long=nextId(),
                age:Long=0, delay:Long=120, overlay:Boolean=false, still:Boolean=true):Bitmap? =
        draw(RigModes.name(res),RigModes.index(res),player,age,delay,0.0,1,-1f,
            SystemClock.uptimeMillis(),(if(overlay)9 else 8)+(if(still)2 else 0),points)

    private fun draw(name: String, frame: Int, player: Long, age: Long, delay: Long, x: Double,
                     facing: Int, flight: Float, now: Long, op: Int, points:MutableMap<Int,FloatArray>?=null,gazeX:Float=0f,gazeY:Float=0f): Bitmap? {
        renders.incrementAndGet()
        val input = request(op, name).putLong(player).putInt(frame).putInt(age.toInt())
            .putInt(delay.toInt()).putLong(now).putDouble(x).putInt(facing).putFloat(flight).putInt(side)
        if(op==2)input.putFloat(gazeX).putFloat(gazeY)
        val out = if (op == 4) nested.get()!! else scratch.get()!!
        val length = call(input, out)
        if (length <= 0) return null
        out.limit(length)
        return RigCanvas(side, out) { key, width, time, tint, edge, centered, canvas ->
            if (key.startsWith("#") && op != 4) {
                val child = draw(key.drop(1), time.toInt(), -player, 0, 120, 0.0, 1, -1f, now, 4)
                if (child != null) picture(canvas, child, width, true, null)
            } else if (!key.startsWith("#")) {
                runCatching { image(canvas, key, width, time, tint, edge, centered) }
                    .onFailure { Log.w("CakeRig", "挂件不可用 $key", it) }
            }
        }.render(points)
    }

    private fun picture(canvas: Canvas, bmp: Bitmap, width: Float, center: Boolean, paint: Paint?) {
        val h = width * bmp.height / bmp.width
        val left = if (center) -width/2 else 0f
        val top = if (center) -h/2 else 0f
        canvas.drawBitmap(bmp, null, RectF(left, top, left+width, top+h), paint)
    }

    @Suppress("DEPRECATION")
    @Synchronized private fun image(c: Canvas, key: String, width: Float, time: Long, tint: Int, edge: Int, center: Boolean) {
        if (key=="__meal__.png" && meal!=null) {
            val item=FoodArt.image(meal.source.root,meal.art) ?: return
            meal.source.image(c,item.getString("res"),width,time,tint,edge,center)
            return
        }
        val path = when {
            key.startsWith("@Wind.") -> "rig-effects/wind/${key.drop(6)}.png"
            key.startsWith("@Still.") -> "baishu-rig/外出/${key.drop(7)}.png"
            key == "@Food.Sesame" -> "baishu-rig/支鱼/芝麻酥.png"
            key == "@Food.Snow" -> "baishu-rig/支鱼/雪花酥.png"
            else -> null
        }
        if (path == null && key.endsWith(".gif", true)) {
            val movie = movies.get(key) ?: open(key).use { Movie.decodeStream(it) }?.also { movies.put(key, it) }
            if (movie != null) {
                movie.setTime((time % movie.duration().coerceAtLeast(1)).toInt())
                c.save()
                c.scale(width/movie.width(), width/movie.width())
                movie.draw(c, -movie.width()/2f, -movie.height()/2f)
                c.restore()
                return
            }
        }
        val bmp = pictures.get(key) ?: run {
            if (path != null) return@run ctx.assets.open(path).use { BitmapFactory.decodeStream(it) }
            // A photo used as an accessory can dwarf the pet's entire render target.
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(key).use { BitmapFactory.decodeStream(it,null,opts) }
            opts.inJustDecodeBounds=false
            opts.inSampleSize=1
            val limit=(side*2).coerceAtLeast(512)
            while (maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize > limit) opts.inSampleSize *= 2
            open(key).use { BitmapFactory.decodeStream(it,null,opts) }
        }?.also { pictures.put(key, it) } ?: return
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (tint != 0) {
            val matrix = ColorMatrix().array
            for (i in 0..2) {
                val shift = 16 - 8*i
                val base = (edge shr shift and 255).toFloat()
                matrix[6*i] = ((tint shr shift and 255) - base) / 255f
                matrix[5*i+4] = base
            }
            paint.colorFilter = ColorMatrixColorFilter(matrix)
        }
        picture(c, bmp, width, center, paint)
    }
}
