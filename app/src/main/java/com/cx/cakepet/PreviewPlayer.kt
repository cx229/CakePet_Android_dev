package com.cx.cakepet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import android.os.SystemClock
import android.view.View
import android.graphics.drawable.Drawable
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 通用动态预览播放器：直接驱动 ImageModeManager 自带的“无重力静止池”状态机，
 * 完全复用正式配置——动作池（staticPool）、timeNext 的 min/max/prob、loop、
 * nextModeName 链式跳转、以及每一帧的图片顺序与时延，均由引擎按真实 dt 推进 nextFrame 决定。
 * 相当于预览里的宠物以“无重力”方式自治播放：静坐若干秒后按配置概率切入随机静止动作，
 * 摇头→炸毛、美白/趴一次性播完回池等切换顺序与正式一致。
 * 锚点（脚）固定：composePreviewBitmap 把所有帧统一画到预览框底部居中，动作切换不漂移。
 * 同样 resName 的帧只合成一次（composedCache）。
 * 首页与素材管理页共用同一实现（不再依赖 MainActivity 内部状态）。
 */
class PreviewPlayer internal constructor(
    private val session: PreviewSession,
    private val imageView: ImageView,
    density: Float
) {
    constructor(assets: ImageModeManager, imageView: ImageView, density: Float) :
        this(PreviewSession(assets, imageView.context.applicationContext), imageView, density)

    private val mgr = session.mgr
    private val boxPx = (64f * density).toInt().coerceAtLeast(1)
    // Same decoded frame + its declared anchor always produce the same preview.
    // Never key by resName alone: one resource may use different alignment/transform.
    private val composedCache = mutableMapOf<Triple<Bitmap, Pair<Int, Int>, Pair<Int, Int>>, Bitmap?>()
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var suspended = false
    private var previewScene: String
        get() = session.previewScene
        set(value) { session.previewScene = value }
    private var lastTick = 0L
    private val functionEngine get() = session.functionEngine
    private fun startConfigured(source: String): Boolean {
        val engine = functionEngine ?: return false
        stop()
        previewScene = source
        mgr.setActiveStateFunction(null)
        val before = mgr.configuredPlaybackSerial
        engine.dispatch("preview.started")
        if (before == mgr.configuredPlaybackSerial) {
            if (source == "summoned") showSummonedPlaceholder() else showBlank()
            return true
        }
        mgr.onConfiguredSelection = {
            val serial = mgr.configuredPlaybackSerial
            engine.dispatch("animation.selection")
            serial != mgr.configuredPlaybackSerial
        }
        imageView.contentDescription = "角色预览 · 动画"
        startTicks()
        return true
    }
    private companion object {
        val owners = WeakHashMap<ImageView, WeakReference<PreviewPlayer>>()
    }
    private val tickTask = Runnable { tick() }
    private val visibleRect = android.graphics.Rect()
    private val attachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = restart()
        override fun onViewDetachedFromWindow(v: View) = pause()
    }
    private fun startTicks() {
        owners[imageView]?.get()?.stop()
        owners[imageView] = WeakReference(this)
        running = true
        imageView.addOnAttachStateChangeListener(attachment)
        restart()
    }
    private fun pause() {
        handler.removeCallbacks(tickTask)
        mgr.cancelRendering()
        lastTick = 0L
    }
    internal fun suspendPlayback() {
        suspended = true
        pause()
    }
    internal fun resumePlayback() {
        if (!suspended) return
        suspended = false
        restart()
    }
    private fun restart() {
        pause()
        if (running && !suspended && imageView.isAttachedToWindow) handler.post(tickTask)
    }

    /** Each source is a normal Functions pool with full frame/chain playback. */
    fun start(source: String = PersonalizationPrefs.STATIC_POOL) {
        if (source == PersonalizationPrefs.BLANK) {
            showBlank()
            return
        }
        if (running && previewScene == source) return
        if (startConfigured(source)) return
        val path = PersonalizationPrefs.previewFunctionPath(source)
        val startMode = path?.let { mgr.modeOf(*it.toTypedArray()) }
        if (startMode == null) {
            showBlank()
            return
        }
        stop()
        previewScene = source
        mgr.cancelForced()
        mgr.useStaticPool = source == PersonalizationPrefs.STATIC_POOL
        mgr.setActiveStateFunction(path)
        mgr.setMode(startMode)
        imageView.contentDescription = "角色预览 · 动画"
        startTicks()
    }

    fun showBlank() {
        stop()
        mgr.setActiveStateFunction(null)
        mgr.cancelForced()
        imageView.setImageDrawable(null)
        imageView.contentDescription = "角色预览 · 空白"
    }

    /** Summoned cards use their own optional function pool, not a frozen placeholder.
     * Normal Mode frames, continuation links and pool reselection are unchanged.
     */
    fun startSummonedPreview() {
        if (running && previewScene == "summoned") return
        if (startConfigured("summoned")) return
        val path = MaterialFunctionSupport.SUMMONED
        val startMode = mgr.modeOf(*path.toTypedArray())
        if (startMode == null) {
            showSummonedPlaceholder()
            return
        }
        stop()
        previewScene = "summoned"
        mgr.cancelForced()
        mgr.useStaticPool = true
        mgr.setActiveStateFunction(path)
        mgr.setMode(startMode)
        imageView.contentDescription = "已召唤 · 展示动画"
        startTicks()
    }

    fun stop() {
        running = false
        previewScene = ""
        pause()
        imageView.removeOnAttachStateChangeListener(attachment)
        if (owners[imageView]?.get() === this) owners.remove(imageView)
    }

    /** Missing optional summoned preview: do not display a fake sprite. */
    fun showSummonedPlaceholder() {
        stop()
        mgr.setActiveStateFunction(null)
        previewScene = "placeholder"
        imageView.setImageDrawable(null)
        imageView.contentDescription = "已召唤 · 未配置展示动画"
    }

    /**
     * 触发“摸摸头”一次性动作（PAT_HEAD → SHAKE_HEAD → SIT_PUFFED → 回待机池），
     * 与悬浮宠物 playOnce(PAT_HEAD) 同源同链。playOnce 无 forcedSeq 守卫会覆盖重播；
     * 置 modeChangedFlag=true，现有 tick() 下一帧即接管渲染，pat_head-* 帧由 composedCache 复用。
     */
    fun triggerPat() {
        val engine = functionEngine
        if (engine != null) engine.dispatch("input.tap")
        else mgr.modeOf("pat_head", "pat_head")?.let { mgr.playOnce(it) }
        restart()
    }

    private fun tick() {
        if (!running || suspended || !imageView.isAttachedToWindow) return
        if (!imageView.isShown || imageView.windowVisibility != View.VISIBLE ||
            !imageView.getLocalVisibleRect(visibleRect)) {
            pause()
            handler.postDelayed(tickTask, 250L)
            return
        }
        val now = SystemClock.uptimeMillis()
        val dt = now - lastTick
        val initial = lastTick == 0L
        lastTick = now
        if (initial || mgr.nextFrame(dt).changed) renderCurrent()
        if (!mgr.fixedPreview()) handler.postDelayed(tickTask, mgr.previewWait())
    }

    private val sprite by lazy { PreviewSprite(boxPx) }
    private fun renderCurrent() {
        val anchor = mgr.currentAnchor()
        val size = mgr.currentBitmapSize()
        mgr.requestPreview { frame ->
            if (!running || frame == null || !imageView.isAttachedToWindow) return@requestPreview
            if (mgr.skeletal) {
                sprite.setFrame(frame, anchor, size)
                if (imageView.drawable !== sprite) imageView.setImageDrawable(sprite)
            } else {
                composedCache.getOrPut(Triple(frame, anchor, size)) {
                    composePreviewBitmap(frame, boxPx, anchor, size)
                }?.let { imageView.setImageBitmap(it) }
            }
        }
    }
}

// Draw the already cached pose directly into the preview, with the same
// logical canvas and foot anchor as the original PNG composition.
private class PreviewSprite(private val box: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()
    private var frame: Bitmap? = null
    fun setFrame(bitmap: Bitmap, anchor: Pair<Int, Int>, size: Pair<Int, Int>) {
        frame = bitmap
        val left = box / 2f - anchor.first * 1.4f
        val top = box - anchor.second * 1.4f
        dst.set(left, top, left + size.first * 1.4f, top + size.second * 1.4f)
        invalidateSelf()
    }
    override fun draw(canvas: Canvas) {
        val bitmap = frame ?: return
        val point = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width().toFloat()/box, bounds.height().toFloat()/box)
        canvas.clipRect(0, 0, box, box)
        canvas.drawBitmap(bitmap, null, dst, paint)
        canvas.restoreToCount(point)
    }
    override fun getIntrinsicWidth() = box
    override fun getIntrinsicHeight() = box
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
}

/**
 * Draw the *entire* already padded frame, rather than cropping its alpha bounds.
 * The actual frame anchor (not a per-frame silhouette center) stays at the fixed
 * preview position. Frame dx/dy are intentionally ignored: previews only change
 * the image, never the preview pet's physical position.
 */
private fun composePreviewBitmap(frame: Bitmap, boxPx: Int, anchor: Pair<Int, Int>,
                                 logicalSize: Pair<Int, Int>): Bitmap? {
    return try {
        // Anchors and preview geometry use the same pack-defined logical canvas.
        val scale = 1.4f
        val width = logicalSize.first * scale
        val height = logicalSize.second * scale
        val left = boxPx / 2f - anchor.first * scale
        val top = boxPx.toFloat() - anchor.second * scale
        val out = Bitmap.createBitmap(boxPx, boxPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(frame, null, RectF(left, top, left + width, top + height), paint)
        out
    } catch (_: Exception) { null }
}


// No views or Activity references. Compile each instance's state and event
// bindings off the UI thread, then transfer ownership to its player.
internal class PreviewSession(assets: ImageModeManager, context: android.content.Context) {
    val mgr = PetAnimationController(assets)
    var previewScene = ""
    val functionEngine: FunctionEngine? = mgr.functionConfig?.let { root ->
        val registry = EngineRegistry()
        registry.event("preview.started")
        registry.event("animation.selection")
        registry.event("input.tap")
        registry.variable("self.previewStyle") { previewScene }
        registry.variable("self.previewSource") { previewScene }
        registry.variable("self.previewPatEnabled") { PersonalizationPrefs.previewPat(context) }
        registry.isPresentationProtected = mgr::isPlayingForced
        registry.animationSerial = { mgr.configuredPlaybackSerial }
        registry.releaseAnimation = mgr::releaseConfiguredPresentation
        registry.bindAnimation { modes, interrupt, avoid -> mgr.playConfiguredMode(modes, interrupt, avoid) }
        FunctionEngine(root, registry, "preview")
    }
}
