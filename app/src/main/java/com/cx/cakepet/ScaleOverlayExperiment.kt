package com.cx.cakepet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.SurfaceControl
import android.view.SurfaceControlViewHost
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import kotlin.math.roundToInt

/** Debug-only singleton. Owns real system overlays independently of Activity lifetime. */
internal object ScaleOverlayExperiment {
    enum class Mode { A, B, C }
    private const val TAG = "CakePetScaleTest"
    private const val BASE = 256
    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var owner: CakePetAccessibilityService? = null
    private var backend: Backend? = null
    var mode = Mode.A
        private set
    var accessibility = false
        private set
    var scale = 1f
        private set
    var anchorX = 0.5f
        private set
    var anchorY = 0.38f
        private set
    var cycling = false
        private set
    var error: String? = null
        private set
    val shown: Boolean get() = backend != null
    private var requested = RectF()
    private var frame: Bitmap? = null
    private var sequence = 0L

    private interface Backend {
        val view: ProbeView
        fun submit(rect: RectF)
        fun close()
    }

    private val repeat = object : Runnable {
        override fun run() {
            if (!cycling || !shown) return
            setScale(if (scale > 1f) 0.5f else 2f)
            if (cycling && shown) handler.postDelayed(this, 1000L)
        }
    }

    /** Same immutable real pet bitmap for all modes; no animation or physics. */
    private fun image(context: Context): Bitmap {
        frame?.let { return it }
        val manager = ImageModeManager(context,
            buildSpritePack(context, ConfigDefaults.DEFAULT_SPRITE_PACK))
        val bitmap = manager.staticDisplayFrame()?.first ?: manager.currentBitmap()
        requireNotNull(bitmap) { "内置素材包没有可显示的图片" }
        // Own a separate bitmap; never mutate/recycle material manager resources.
        val copy = requireNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false))
        frame = copy
        return copy
    }

    fun show(context: Context, selected: Mode, useAccessibility: Boolean): Boolean {
        close()
        app = context.applicationContext
        mode = selected
        accessibility = useAccessibility || selected == Mode.C
        error = null
        return try {
            val ctx = requireNotNull(app)
            if (selected == Mode.C) check(Build.VERSION.SDK_INT >= 34) { "C 需要 Android 14 或以上" }
            owner = if (accessibility) {
                checkNotNull(CakePetAccessibilityService.active) { "请先开启 CakePet 无障碍服务" }
            } else {
                check(Settings.canDrawOverlays(ctx)) { "请先开启悬浮窗权限" }
                null
            }
            val image = image(ctx)
            val rect = targetRect()
            backend = if (selected == Mode.C && Build.VERSION.SDK_INT >= 34) {
                SurfaceBackend(requireNotNull(owner), image)
            } else {
                WindowBackend(ctx, owner, image, selected == Mode.B, rect)
            }
            submit()
            shown
        } catch (e: Exception) {
            fail(e)
            false
        }
    }

    fun setScale(value: Float) {
        scale = value.coerceIn(0.5f, 2f)
        if (shown) submit()
    }

    fun setAnchor(x: Float, y: Float) {
        anchorX = x.coerceIn(0.15f, 0.85f)
        anchorY = y.coerceIn(0.18f, 0.85f)
        if (shown) submit()
    }

    fun setCycling(enabled: Boolean) {
        handler.removeCallbacks(repeat)
        cycling = enabled && shown
        if (cycling) handler.post(repeat)
    }

    private fun targetRect(): RectF {
        val ctx = requireNotNull(app)
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds
        else android.graphics.Rect(0, 0, ctx.resources.displayMetrics.widthPixels, ctx.resources.displayMetrics.heightPixels)
        val side = (BASE * scale).roundToInt().coerceAtLeast(1)
        val x = bounds.left + bounds.width() * anchorX
        val y = bounds.top + bounds.height() * anchorY
        val left = (x - side / 2f).roundToInt()
        val top = (y - side).roundToInt()
        return RectF(left.toFloat(), top.toFloat(), (left + side).toFloat(), (top + side).toFloat())
    }

    private fun submit() {
        val active = backend ?: return
        try {
            requested = targetRect()
            sequence++
            active.submit(requested)
            Log.i(TAG, "mode=$mode #$sequence requested=$requested measured=${active.view.measuredWidth}x${active.view.measuredHeight}")
        } catch (e: Exception) { fail(e) }
    }

    private fun fail(e: Exception) {
        close()
        error = e.message ?: e.javaClass.simpleName
        Log.w(TAG, "Scale test failed", e)
    }

    fun status(): String {
        error?.let { return "测试失败：$it" }
        val view = backend?.view ?: return "测试窗口未显示"
        val expected = if (mode == Mode.A) requested.width().roundToInt() else BASE
        val layout = "${view.width}×${view.height}"
        val measurement = "${view.measuredWidth}×${view.measuredHeight}"
        val detail = if (mode == Mode.B && view.width > 0 &&
            (view.width != BASE || view.height != BASE || view.measuredWidth != BASE || view.measuredHeight != BASE))
            "\nB：固定布局尺寸未保持，本次不能作为固定缓冲区方案的有效对照。"
        else if (mode == Mode.B) "\nB：固定 View 尺寸检查（不等同于实际 Surface 缓冲区验证）。" else ""
        return "$mode · ${if (accessibility) "无障碍显示层" else "普通悬浮窗"} · #$sequence\n" +
            "目标：(${requested.left.toInt()}, ${requested.top.toInt()})  ${requested.width().toInt()}×${requested.height().toInt()}\n" +
            "View：$layout / 测量：$measurement / 预期：${expected}×$expected" + detail
    }

    fun close() {
        setCycling(false)
        val old = backend
        backend = null
        runCatching { old?.close() }
        owner = null
        frame = null
        error = null
    }

    fun onAccessibilityDestroyed(service: CakePetAccessibilityService) {
        if (owner === service) close()
    }

    /** B forces the root's requested buffer geometry to stay fixed.
     * FLAG_SCALED asks WMS to map that geometry to the desired screen rectangle.
     * A uses the same image/draw path, but follows the actual window size.
     */
    private class ProbeView(context: Context, private val bitmap: Bitmap, private val fixed: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.CYAN
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.RED
            strokeWidth = 3f
        }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (fixed) setMeasuredDimension(BASE, BASE)
            else super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val fit = minOf(w / bitmap.width, h / bitmap.height)
            val bw = bitmap.width * fit
            val bh = bitmap.height * fit
            canvas.drawBitmap(bitmap, null, RectF((w - bw) / 2f, h - bh, (w + bw) / 2f, h), paint)
            canvas.drawRect(1f, 1f, w - 1f, h - 1f, border)
            // Identical bottom-center reference in every backend.
            canvas.drawLine(w / 2f - 8f, h - 2f, w / 2f + 8f, h - 2f, marker)
            canvas.drawLine(w / 2f, h - 12f, w / 2f, h, marker)
        }
    }

    private class WindowBackend(context: Context, access: CakePetAccessibilityService?, bitmap: Bitmap,
                                scaled: Boolean, initial: RectF) : Backend {
        private val wm = (access ?: context).getSystemService(Context.WINDOW_SERVICE) as WindowManager
        override val view = ProbeView(access ?: context, bitmap, scaled)
        private val lp = WindowManager.LayoutParams(
            initial.width().toInt(), initial.height().toInt(),
            if (access != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                (if (scaled) WindowManager.LayoutParams.FLAG_SCALED else 0),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = initial.left.toInt()
            y = initial.top.toInt()
            // Match the touch-through limit on ordinary untrusted overlays.
            alpha = if (access == null) 0.8f else 1f
            setTitle(if (scaled) "CakePet Scale Test B" else "CakePet Scale Test A")
        }

        init { wm.addView(view, lp) }

        override fun submit(rect: RectF) {
            lp.x = rect.left.toInt()
            lp.y = rect.top.toInt()
            lp.width = rect.width().toInt()
            lp.height = rect.height().toInt()
            wm.updateViewLayout(view, lp)
            // No change to logical drawing scale. B does not request a new
            // bitmap or manually apply an additional Canvas scaling transform.
            view.invalidate()
        }
        override fun close() { wm.removeViewImmediate(view) }
    }

    @RequiresApi(34)
    private class SurfaceBackend(service: CakePetAccessibilityService, bitmap: Bitmap) : Backend {
        private val display = requireNotNull(service.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY))
        override val view = ProbeView(service, bitmap, true)
        private val host = SurfaceControlViewHost(service, display, null as android.os.IBinder?)
        private val pkg: SurfaceControlViewHost.SurfacePackage
        private val surface: SurfaceControl

        init {
            var pending: SurfaceControlViewHost.SurfacePackage? = null
            try {
                host.setView(view, BASE, BASE)
                val p = requireNotNull(host.surfacePackage)
                pending = p
                val sc = p.surfaceControl
                service.attachAccessibilityOverlayToDisplay(display.displayId, sc)
                pkg = p
                surface = sc
            } catch (e: Exception) {
                pending?.release()
                host.release()
                throw e
            }
        }

        override fun submit(rect: RectF) {
            val t = SurfaceControl.Transaction()
            try {
                t.setPosition(surface, rect.left, rect.top)
                    .setScale(surface, rect.width() / BASE, rect.height() / BASE)
                    .setVisibility(surface, true)
                    .apply()
            } finally { t.close() }
        }

        override fun close() {
            try {
                val t = SurfaceControl.Transaction()
                try { t.reparent(surface, null).apply() } finally { t.close() }
            } finally {
                try { pkg.release() } finally { host.release() }
            }
        }
    }
}
