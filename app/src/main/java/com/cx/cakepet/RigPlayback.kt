package com.cx.cakepet

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

/** Shared by playback cursors. Never recycle a bitmap still on a view or render thread. */
internal object RigFrames {
    data class Key(val pack: Long, val mode: String, val index: Int, val age: Int,
                   val duration: Int, val overlay: Boolean, val transform: String)
    private val limit = (Runtime.getRuntime().maxMemory() / 10).coerceIn(2L shl 20, 16L shl 20).toInt()
    private val frames = object : LruCache<Key, Bitmap>(limit) {
        override fun sizeOf(key: Key, value: Bitmap) = value.allocationByteCount
    }
    fun get(key: Key) = frames.get(key)
    fun put(key: Key, image: Bitmap) { frames.put(key, image) }
    fun clear() = frames.evictAll()
    internal fun bytes() = frames.size()
}

/** One active render plus the newest pending request per cursor. JNI is serialized
 * by the native engine already. Never queue an unbounded backlog on a slow device. */
internal class RigPlayback {
    private companion object {
        val main = Handler(Looper.getMainLooper())
        val worker = Executors.newSingleThreadExecutor { work ->
            Thread(work, "CakePet-Rig").apply { isDaemon = true }
        }
    }
    private class Work(val key: RigFrames.Key?, val draw: () -> Bitmap?, var show: (Bitmap) -> Unit) { @Volatile var cancelled = false }
    private var running: Work? = null
    private var pending: Work? = null
    private var wanted: Work? = null

    fun cancel() { running?.cancelled = true; pending = null; wanted = null }

    fun request(key: RigFrames.Key?, draw: () -> Bitmap?, show: (Bitmap) -> Unit) {
        if (key != null) {
            RigFrames.get(key)?.let {
                cancel()
                show(it)
                return
            }
            if (running?.key == key && running?.cancelled == false) {
                // A restart can reuse an in-flight frame with a new cursor callback.
                running?.show = show
                wanted = running
                pending = null
                return
            }
        }
        val work = Work(key, draw, show)
        wanted = work
        if (running == null) start(work) else pending = work
    }

    private fun start(work: Work) {
        running = work
        worker.execute {
            val bitmap = try { if (work.cancelled) null else work.draw() } catch (e: Exception) {
                android.util.Log.w("CakeRig", "动画采样失败", e)
                null
            }
            main.post {
                running = null
                // Live physics can outpace the renderer. Show the last complete
                // result while the latest one is being prepared, unless cancelled.
                val present = wanted === work || (pending != null && wanted === pending)
                val next = pending
                pending = null
                if (next != null) start(next) else wanted = null
                if (!work.cancelled && present && bitmap != null) work.show(bitmap)
            }
        }
    }
}
