package com.cx.cakepet

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlin.math.roundToInt
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 图片资源包：抽象“不同套美术资源”的加载策略。
 * - [resolve]：帧图片相对路径（如 "安静/sit_clam-1.png"）解析为本素材包中的实际路径；
 *   所有帧图片在素材包导入校验时必须齐全，播放不使用替代图片。
 * - [decodeTarget]：物理解码画布边长；0 = 原图解码，统一物理画布取素材帧的最大原图边长。
 * - [anchorRes]：独立的逻辑画布边长，决定锚点、位移及显示尺寸。
 *   解码分辨率只影响物理位图的清晰度，不参与逻辑坐标系。
 * - 锚点完全由逐帧 anchorX/anchorY 决定（JSON 未给 anchorY 时回退贴底 0），不假设“图底中心”。
 */
data class SpritePack(
    val id: String,
    val base: String = "",                           // 资源根目录（assets/<base> 或 filesDir/roles/<base>）
    val source: RoleSource = RoleSource.ASSETS,      // 存储类型（预装=ASSETS / 用户上传=FILES）
    val resolve: (String) -> String?,
    val configPath: String? = null,   // 本包 modes.jsonc 路径（assets 或私有角色包目录）
    val decodeTarget: Int = 0,         // 物理超采样解码边长（0=原生）；新包 256（由 modes.jsonc 覆盖）
    val anchorRes: Int = 128,          // 逻辑画布边长（由 modes.jsonc 覆盖）
    val name: String = "",             // 资源包中文名（modes.jsonc 指定，v1.0 必填），仅展示用
    val shortName: String = "",         // 资源包默认简称（modes.jsonc 指定，v1.0 必填）：每个角色各自定义，不全局写死
    // v1.02：所有功能路径均映射到通用 Mode ID；Mode 可用于角色、食物及其他动画。
    // 键为【功能路径】（如 [climb, move]、[snap, pat_head, pat_head]），层数不限；
    // 值为候选列表（当前多为单元素，为将来"同一功能多个动作"预留）。
    val functions: Map<List<String>, List<String>> = emptyMap(),
    val thinking: PackThinking = PackThinking(),
    val version: String = "",
    val functionConfig: JSONObject? = null,
    val sourceRes: Int = 1000,
    val runtimeManifest: JSONObject? = null
)


/**
 * 动画模式管理：每帧时延严格对齐 PC（image_modes.py）。
 * - 每个模式有帧序列 + 与帧一一对应的时延列表（可为固定值或随机区间）。
 * - 帧序列按 loopMode 播放；动画结束后由 nextMode 或调用方决定后续。
 * - timeNext 到期且未指定 nextMode 时，只向调用方报告事件，不自行选择其他动作。
 */
class ImageModeManager(
    private val ctx: android.content.Context,
    initialPack: SpritePack,
    preparedRoot: JSONObject? = null,
    preparedText: String? = null
) {

    /**
     * 每个素材包实例持有自己的随机源，不依赖外部对象类型。
     */
    private val rng = Random(initialPack.id.hashCode())

    /** 单帧定义：资源名、下一帧索引（null=序列结束）、时延(ms)、锚点(图片像素坐标，对齐 PC image_meta) */
    private data class Frame(
        val resName: String,
        val delay: () -> Long,          // 该帧停留时长(ms)
        val anchorX: Int = -1,          // 图片像素锚点 X（<0 表示用图宽/2 居中）
        // 图片像素锚点 Y（距【底】边，左下角原点，Y 向上）。
        // 合法范围 [-128, 128]：0=贴底，128=贴顶，负数=脚在图底下方（图外，如 不同姿态动画 的脚实际在地面以下）。
        // null 表示未设置：回退贴底 0（脚贴地）。锚点完全由逐帧 anchorX/anchorY 决定，不假设“图底中心”。
        val anchorY: Int? = null,
        // 帧位移偏移(px)，对齐 PC 的 QPoint(x,0) offset：每帧把该偏移累加到锚点坐标，
        // 实现“拉鱼/扒鱼”这类【帧驱动】位移（区别于引擎主动导航或抛掷的连续速度）。
        // 单循环：一次性动画播完即停，不反弹（对齐 PC PullFishMode 第6~9帧的 offset）。
        val dx: Int = 0,
        val dy: Int = 0,
        val verticalAlign: String = "bottom",
        val transform: String = "none",
        val sampleDuration: Int = 120
    )

    /** 帧推进结果：changed=是否换帧。动画只管切图，绝不控制位置（位移由物理循环负责）。 */
    data class FrameStep(val changed: Boolean)
    data class ClipStep(val changed: Boolean, val ended: Boolean = false,
                        val timerRequested: Boolean = false, val modeChanged: Boolean = false,
                        val visualChanged: Boolean = changed)

    /** 一个动画模式 */
    private data class ImageModeDef(
        val name: String,
        val frames: List<Frame>,
        val loopMode: String = "off",    // off / timed / infinite: independent of stored duration
        val durationMin: Long? = null,
        val durationMax: Long? = null,
        val finishCycle: Boolean = true,
        val nextModeName: String? = null,
        val smooth:Boolean,
        val sampleEvery: Int = 1
    ) {
        val loop: Boolean get() = loopMode != "off"
        val hasMotion = frames.any { it.dx != 0 || it.dy != 0 }
    }

    private fun rnd(min: Long, max: Long): () -> Long = { Random.nextLong(min, max + 1) }
    private fun fixed(v: Long): () -> Long = { v }

    private val modes = mutableMapOf<String, ImageModeDef>()
    /** 资源文件的垂直填充方式，取自其所属 Mode，而非文件命名。 */
    /** 素材包元数据，无对象行为状态。 */
    var currentPack: SpritePack = initialPack

    /**
     * 按【功能路径】取该功能的候选叶子（v1.01 契约）。
     * 返回空表表示素材包未提供该功能——调用方应据此【跳过】，不要发空 setMode。
     */
    // Only static standby is package-wide mandatory. Check its candidates lazily
    // and cache image-bound results so one broken alternative cannot be selected.
    private val playableModeCache = mutableMapOf<String, Boolean>()
    private var rigPack: RigPack? = null
    internal fun meal(art:String) = rigPack?.takeIf { art.isNotEmpty() }?.let { MealLook(art,it) }
    internal val rigRenderCount: Long get() = rigPack?.renders?.get() ?: 0L
    private val imageReadyCache = mutableMapOf<String, Boolean>()
    @Synchronized private fun isPlayableCandidate(start: String): Boolean {
        return playableModeCache.getOrPut(start) {
            val visited = mutableSetOf<String>()
            var next: String? = start
            while (!next.isNullOrBlank()) {
                if (!visited.add(next)) return@getOrPut true
                val mode = modes[next] ?: return@getOrPut false
                if (mode.frames.isEmpty()) return@getOrPut false
                for (frame in mode.frames) {
                    if (frame.resName.isBlank()) return@getOrPut false
                    val valid = imageReadyCache.getOrPut(frame.resName) checkImage@{
                        if (RigModes.token(frame.resName)) return@checkImage rigPack?.ready(frame.resName) == true
                        val (width, height) = sourceBitmapSize(frame.resName)
                        width > 0 && height > 0
                    }
                    if (!valid) return@getOrPut false
                }
                if (mode.loopMode == "infinite") return@getOrPut true
                next = mode.nextModeName
            }
            true
        }
    }
    internal fun isPlayableMode(name: String): Boolean = isPlayableCandidate(name)
    internal fun supplementalIdle(name:String):Boolean = isPlayableMode(name) &&
        modes[name]?.let { it.loopMode!="infinite" && it.nextModeName==null }==true
    fun leavesOf(vararg path: String): List<String> =
        currentPack.functions[path.toList()].orEmpty().filter { name ->
            modes[name]?.frames?.isNotEmpty() == true &&
                isPlayableCandidate(name)
        }

    /**
     * 按功能路径取【模式名】（从候选里挑一个）。
     * 候选当前多为单元素（行为不变）；将来同一功能有多个动作时，由本角色的独立随机源挑选，
     * 各角色序列互不干扰。素材包未提供该功能时返回 null。
     */
    fun modeOf(vararg path: String): String? = leavesOf(*path).let { if (it.isEmpty()) null else it.random(rng) }

    /**
     * A one-shot entrance may lead into a looping visual action.
     * The continuation is shared across functional scenes (including menu and snap),
     * and its identity must not depend on the list of Functions referencing it.
     */
    fun isContinuationOf(name: String, start: String): Boolean {
        if (name == start) return true
        val visited = mutableSetOf<String>()
        var current = start
        while (visited.add(current)) {
            val def = modes[current] ?: return false
            // In an infinite loop the saved nextMode is intentionally inactive.
            if (def.loopMode == "infinite") return false
            val next = def.nextModeName ?: return false
            if (next == name) return true
            current = next
        }
        return false
    }

    /** Consider an internal continuation part of the same user-facing function. */
    fun isFunctionMode(name: String, vararg path: String): Boolean =
        leavesOf(*path).any { isContinuationOf(name, it) }

    init {
        currentPack.configPath?.let { path ->
            try { loadModesFromJson(path, parsed = preparedRoot, raw = preparedText) }
            catch (e: Exception) { Log.e("ImageModeManager", "无效素材包: $path", e) }
        }
    }

    /**
     * 从 assets 下的 JSON 配置加载动画模式（帧序列/延迟/锚点/待机池等）。
     * 解析失败由调用方捕获并回退到内建模式，本函数不抛未处理异常。
     */
    private fun loadModesFromJson(path: String, refresh: Boolean = false, parsed: JSONObject? = null,
                                  raw: String? = null) {
        val text = raw ?: currentPack.runtimeManifest?.toString() ?: openPackStream(path)?.bufferedReader()?.use { it.readText() } ?: return
        val root = parsed ?: currentPack.runtimeManifest ?: parseJsonc(text).also(PackSpace::normalize)
        // 包级元数据：全部来自 modes.jsonc 根节点（覆盖 currentPack/Skeleton 默认值，实现资产与程序解耦）。
        val decodeTarget = if (root.has("decodeTarget")) root.optInt("decodeTarget", currentPack.decodeTarget) else currentPack.decodeTarget
        val anchorRes = if (root.has("anchorRes")) root.optInt("anchorRes", currentPack.anchorRes) else currentPack.anchorRes
        val id = if (root.has("id")) root.optString("id", currentPack.id) else currentPack.id
        val name = if (root.has("name")) root.optString("name", currentPack.name) else currentPack.name
        currentPack = currentPack.copy(
            id = id, decodeTarget = decodeTarget.coerceAtLeast(0), anchorRes = anchorRes.coerceAtLeast(1), name = name,
            version = root.optString("version", currentPack.version),
            sourceRes = root.optInt("sourceRes", 1000).coerceAtLeast(1)
        )
        // 清空旧模式，按 JSON 重建
        modes.clear()
        playableModeCache.clear()
        imageReadyCache.clear()
        rigPack = null
        val modesObj = root.getJSONObject("modes")
        val disabled = if (root.optJSONObject("appearance")?.optBoolean("skeletonEnabled", true) == false)
            modesObj.keys().asSequence().filter { modesObj.optJSONObject(it)?.let(RigModes::skeletal) == true }.toSet()
        else emptySet()
        val kit = modesObj.keys()
        while (kit.hasNext()) {
            val name = kit.next()
            if (name in disabled) continue
            // A damaged optional animation must not prevent other functions
            // (especially the standby pool) from being loaded.
            try {
                val m = modesObj.getJSONObject(name)
                val duration = m.optJSONObject("duration")
                val loopMode = RolePackageContract.playbackMode(m)
                // Inactive settings remain on disk and must not control runtime playback.
                val durationMin = if (loopMode == "timed") duration?.optLong("min") else null
                val durationMax = if (loopMode == "timed") duration?.optLong("max") else null
                val finishCycle = m.optBoolean("finishCycle", true)
                val nextModeName = if (m.has("nextMode") && !m.isNull("nextMode")) m.getString("nextMode").takeUnless { it in disabled } else null
                val framesArr = RigModes.frames(name, m) ?: continue
                val frames = mutableListOf<Frame>()
                for (i in 0 until framesArr.length()) {
                    val f = framesArr.getJSONObject(i)
                    val res = f.getString("res")
                    val rawDelay = f.get("delay")
                    val delay = parseDelay(rawDelay)
                    if (RigModes.token(res) && rigPack == null)
                        rigPack = RigPack.playback(ctx, currentPack.base, currentPack.source, root, text, refresh)
                    val duration = if (rawDelay is JSONArray)
                        (rawDelay.getDouble(0) + rawDelay.getDouble(1)) / 2 else (rawDelay as Number).toDouble()
                    val anchorX = f.optInt("anchorX", -1)
                    val anchorY = if (f.has("anchorY") && !f.isNull("anchorY")) f.getInt("anchorY") else null
                    val dx = if (f.has("dx")) f.getInt("dx") else 0
                    val dy = if (f.has("dy")) f.getInt("dy") else 0
                    val align = f.optString("verticalAlign", "bottom")
                    frames.add(Frame(res, delay, anchorX, anchorY, dx, dy, align,
                        f.optString("transform", "none"), duration.toInt().coerceIn(1, 400)))
                }
                if (frames.isNotEmpty()) registerMode(ImageModeDef(name, frames, loopMode, durationMin,
                    durationMax, finishCycle, nextModeName, m.optString("movement")=="smooth", when (m.optString("motion")) {
                        "idle", "sit", "sleep" -> 4
                        "roll", "run", "" -> 1
                        else -> 2
                    }))
            } catch (e: Exception) {
                Log.w("ImageModeManager", "跳过不可播放的可选动作: $name", e)
            }
        }
    }

    /** delay 字段：[min,max]=随机区间；数字=固定值(ms)。 */
    private fun parseDelay(d: Any?): () -> Long = when (d) {
        is JSONArray -> {
            require(d.length() == 2 && d.opt(0) is Number && d.opt(1) is Number)
            val min = d.getLong(0)
            val max = d.getLong(1)
            require(min > 0 && max >= min)
            rnd(min, max)
        }
        is Number -> {
            require(d.toLong() > 0)
            fixed(d.toLong())
        }
        else -> error("帧缺少有效 delay")
    }

    private fun registerMode(mode: ImageModeDef) {
        modes[mode.name] = mode
    }

    /**
     * 创建完整 Mode 的独立播放游标，供非角色对象复用已解析的动画定义与位图缓存。
     * 与角色共享 Mode 解析/图片加载，但绝不调用角色的物理回调或待机池。
     * 每个显示实例创建自己的游标；其帧序、延时与 nextMode 都来自素材包。
     */
    fun createClip(modeId: String): ModeClip? =
        if (modes.containsKey(modeId)) ModeClip(modeId) else null

    fun modeFrameBitmaps(modeId: String): Map<String, Bitmap> {
        val frames = linkedMapOf<String, Bitmap>()
        val visited = mutableSetOf<String>()
        var next: String? = modeId
        while (next != null && visited.add(next)) {
            val def = modes[next] ?: break
            for (frame in def.frames) {
                if (RigModes.token(frame.resName) && frames.isNotEmpty()) continue
                val visualKey = frame.resName + "|" + frame.verticalAlign + "|" + frame.transform
                if (visualKey !in frames) {
                    loadBitmap(frame.resName, frame.verticalAlign, frame.transform)?.let {
                        frames[visualKey] = it
                    }
                }
            }
            next = def.nextModeName
        }
        return frames
    }

    /** 模式图像显示结果。透明边缘裁剪属于可选的渲染变换，与角色/道具类型无关。 */
    data class ModeVisual(
        val frames: Map<String, Bitmap>,
        val first: Bitmap,
        val logicalWidth: Float,
        val logicalHeight: Float
    )

    // 同一个素材包实例共享解码位图、各类渲染变换和透明边界；缓存键不含具体对象类型。
    private val modeVisualCache = mutableMapOf<Pair<String, Int?>, ModeVisual>()
    fun modeVisual(modeId: String, alphaTrimThreshold: Int? = null): ModeVisual? {
        val key = modeId to alphaTrimThreshold
        modeVisualCache[key]?.let { return it }
        val source = modeFrameBitmaps(modeId)
        if (source.isEmpty()) return null
        val first = source.values.first()
        val (w, h) = bitmapLogicalSize(first)
        return ModeVisual(source, first, w.toFloat(), h.toFloat()).also { modeVisualCache[key] = it }
    }

    inner class ModeClip internal constructor(startMode: String) {
        private var def = requireNotNull(modes[startMode]) { "Undefined Mode: $startMode" }
        private var debugChainStart = startMode
        private var debugChainCache: DebugChain? = null

        private fun debugChain(): DebugChain {
            debugChainCache?.let { return it }
            val ids = mutableListOf<String>()
            var next: String? = debugChainStart
            var terminal = ""
            while (next != null) {
                val id = next
                if (id in ids) { terminal = "↻ " + id; break }
                ids.add(id)
                val node = modes[id]
                if (node == null) { terminal = "缺失"; break }
                if (node.loopMode == "infinite") { terminal = "◎"; break }
                next = node.nextModeName
            }
            return DebugChain(ids.toList(), terminal).also { debugChainCache = it }
        }

        internal fun debugSnapshot(): ClipDebugSnapshot = ClipDebugSnapshot(
            chain = debugChain(), mode = currentModeId, frame = frameIndex + 1,
            frames = def.frames.size, frameElapsed = elapsed, frameDuration = frameDelay,
            loop = def.loopMode, durationMin = def.durationMin, durationMax = def.durationMax,
            elapsed = timeElapsed, target = debugTargetMs, cycles = completedCycles,
            finishCycle = def.finishCycle, waiting = pendingFinish, next = def.nextModeName,
            ended = isEnded, resource = currentResName, x = currentAnchorX, y = currentAnchorY,
            dx = currentDx, dy = currentDy, align = currentVerticalAlign, transform = currentTransform,
            accumulatedX = previewMotionX, accumulatedY = previewMotionY
        )
        private var frameIndex = 0
        private var elapsed = 0L
        private var frameDelay = def.frames[0].delay().coerceAtLeast(1L)
        private var timeElapsed = 0L
        private var timeTarget = sampleTimeTarget()
        // Retiming is local to one stock idle selection, never the editor, menu or a custom chain.
        internal fun setIdleTarget(holdMs:Long) {
            if(def.loopMode!="timed" || def.nextModeName!=null)return
            when (def.name) {
                "静坐","探头"->if(holdMs>0 && def.durationMin==3000L && def.durationMax==25000L)timeTarget=holdMs
                "趴着"->if(holdMs>0 && def.durationMin==1000L && def.durationMax==4000L)timeTarget=holdMs
                "走路"->if(def.durationMin==1000L && def.durationMax==10000L)timeTarget=minOf(timeTarget,4000L)
            }
        }
        private var pendingFinish = false
        private var completedCycles = 0
        /** Read-only preview motion; each entered frame contributes once, as in PetView. */
        private var previewMotionX = def.frames[0].dx
        private var previewMotionY = def.frames[0].dy
        var isEnded: Boolean = false
            private set

        /** Used only by the editor's private cursor. No events or chained modes run while seeking. */
        internal fun seekPreview(index:Int) {
            frameIndex=index.coerceIn(0,def.frames.lastIndex)
            frameDelay=def.frames[frameIndex].delay().coerceAtLeast(1L)
            elapsed=0L
            completedCycles=0
            pendingFinish=false
            timeElapsed=0L
            previewMotionX=0
            previewMotionY=0
            for(i in 0..frameIndex) {
                previewMotionX+=def.frames[i].dx
                previewMotionY+=def.frames[i].dy
            }
            isEnded=false
        }

        val currentResName: String get() = def.frames[frameIndex].resName
        val currentModeId: String get() = def.name
        val currentFrameIndex: Int get() = frameIndex
        val debugFrameCount: Int get() = def.frames.size
        val debugFrameElapsedMs: Long get() = elapsed
        val debugFrameDurationMs: Long get() = frameDelay
        val debugLoopKind: String get() = def.loopMode
        val debugDurationMinMs: Long? get() = def.durationMin
        val debugDurationMaxMs: Long? get() = def.durationMax
        val debugWaitingForCycle: Boolean get() = pendingFinish
        val debugCycleCount: Int get() = completedCycles
        val debugElapsedMs: Long get() = timeElapsed
        val debugTargetMs: Long? get() =
            if (def.loopMode == "timed" && timeTarget != Long.MAX_VALUE) timeTarget else null
        val debugMotionX: Int get() = previewMotionX
        val debugMotionY: Int get() = previewMotionY
        private fun countEnteredFrame() {
            previewMotionX += def.frames[frameIndex].dx
            previewMotionY += def.frames[frameIndex].dy
        }
        val isInfiniteLoop: Boolean get() = def.loopMode == "infinite"
        internal val smooth get()=def.smooth
        private var smoothX=0
        private var smoothY=0
        internal val pendingMotion get()=smoothX!=0 || smoothY!=0
        internal fun takeMotion():Pair<Int,Int>{
            val v=smoothX to smoothY
            smoothX=0;smoothY=0
            return v
        }
        val currentDx: Int get() = def.frames[frameIndex].dx
        val currentDy: Int get() = def.frames[frameIndex].dy
        // Movement capability must not depend on the animation's loop policy.
        val hasFrameMotion: Boolean get() = def.hasMotion
        val currentVerticalAlign: String get() = def.frames[frameIndex].verticalAlign
        val currentTransform: String get() = def.frames[frameIndex].transform
        /** Unique visual reference: one PNG may be used with multiple frame transformations. */
        val currentVisualKey: String get() =
            currentResName + "|" + currentVerticalAlign + "|" + currentTransform
        val currentAnchorX: Int get() = def.frames[frameIndex].anchorX
        val currentAnchorY: Int? get() = def.frames[frameIndex].anchorY
        private var selectedMeal:MealLook?=null
        internal fun useMeal(look:MealLook?) { selectedMeal=look }
        private fun drawingPack():RigPack? {
            val base=rigPack?:return null
            val look=selectedMeal?:return base
            return base.withMeal(look)
        }
        private val rigPlayer by lazy(LazyThreadSafetyMode.NONE) { RigPack.nextId() }
        private var lastDef: ImageModeDef? = null
        private var lastProfile = 0
        val skeletal: Boolean get() = RigModes.token(currentResName)
        private fun profile(): Int {
            if (!skeletal) return 0
            if (lastDef !== def) {
                lastProfile = rigPack?.profile(def.name) ?: 0
                lastDef = def
            }
            return lastProfile
        }
        internal fun fixedPreview() = def.frames.size == 1 && !def.hasMotion &&
            def.loopMode == "infinite" && (!skeletal || profile() == RigTimeline.KEY)

        private fun visualSlot(): Int = RigTimeline.slot(profile(), frameIndex, elapsed, frameDelay,
            def.frames[frameIndex].sampleDuration)

        // Long holds do not need a 30 Hz preview timer. Still stop at a key or
        // timed-loop boundary, and leave the service's physics clock alone.
        internal fun previewWait(): Long {
            val profile = profile()
            if (profile == RigTimeline.LIVE || profile == RigTimeline.STRIDE ||
                profile == RigTimeline.PROCEDURAL ||
                (profile == RigTimeline.TWEEN && frameIndex != 0 && elapsed < 160)) return 33L
            val untilTimer = if (def.durationMin != null && !pendingFinish) timeTarget - timeElapsed else Long.MAX_VALUE
            return minOf(frameDelay - elapsed, untilTimer).coerceIn(16L, 1000L)
        }
        private fun key(pack: RigPack, flight: Float, overlay: Boolean): RigFrames.Key? {
            val kind = profile()
            if (kind == 0 || kind == RigTimeline.LIVE || flight >= 0f) return null
            val index = frameIndex - frameIndex % def.sampleEvery
            val duration = def.frames[index].sampleDuration
            val age = RigTimeline.sampleAge(kind, index, visualSlot(), duration)
            return RigFrames.Key(pack.id, def.name, index, age, duration, overlay, currentTransform)
        }

        // Capture values on the UI thread. A worker must never read a moving cursor.
        private fun renderer(pack: RigPack, key: RigFrames.Key?, player: Long, x: Double, facing: Int,
                             flight: Float, overlay: Boolean,gazeX:Float=0f,gazeY:Float=0f): () -> Bitmap? {
            if (key != null) return { pack.sample(key, ::transformBitmap) }
            val res = currentResName
            val transform = currentTransform
            val age = elapsed
            val duration = frameDelay
            val now = android.os.SystemClock.uptimeMillis()
            return { pack.render(res, player, age, duration, x, facing, flight, now, overlay,gazeX,gazeY)
                ?.let { transformBitmap(it, transform) } }
        }

        /** Preview packs never switch under a cursor. Decode a missing PNG on
         * the worker and publish cache entries only from the main thread. */
        internal fun requestPicture(queue: RigPlayback, show: (Bitmap) -> Unit) {
            val res = currentResName
            val transform = currentTransform
            val key = Triple(res, currentVerticalAlign, transform)
            bitmapCache[key]?.let {
                queue.cancel()
                show(it)
                return
            }
            val source = currentPack
            val mode = def
            queue.request(null, { decodePicture(res, transform) }) { image ->
                if (currentPack === source) {
                    val cached = bitmapCache[key] ?: image.also {
                        bitmapCache[key] = it
                        bitmapSizes[it] = rawBitmapSize(res, transform)
                    }
                    if (def === mode && !skeletal) show(cached)
                }
            }
        }

        internal fun requestBitmap(queue: RigPlayback, player: Long = rigPlayer, x: Double = 0.0,
                                   facing: Int = 1, flight: Float = -1f, overlay: Boolean = false,
                                   gazeX:Float=0f,gazeY:Float=0f,show: (Bitmap) -> Unit) {
            if (!skeletal) {
                queue.cancel()
                currentBitmap()?.let(show)
                return
            }
            val pack = drawingPack() ?: return
            val key = if(gazeX==0f && gazeY==0f)key(pack, flight, overlay) else null
            val mode = def
            queue.request(key, renderer(pack, key, player, x, facing, flight, overlay,gazeX,gazeY)) { bitmap ->
                if (def === mode && drawingPack() === pack && skeletal) show(bitmap)
            }
        }

        fun currentBitmap(player: Long = 0L, x: Double = 0.0, facing: Int = 1, flight: Float = -1f,
                          overlay: Boolean = false): Bitmap? {
            if (!skeletal) return loadBitmap(currentResName, currentVerticalAlign, currentTransform)
            val pack = drawingPack() ?: return null
            return renderer(pack, key(pack, flight, overlay), if (player == 0L) rigPlayer else player, x, facing, flight, overlay)()
        }
        fun currentBitmapSize(): Pair<Int, Int> = rawBitmapSize(currentResName, currentTransform)
        fun currentAnchor(): Pair<Int, Int> = frameAnchor(currentResName,
            currentAnchorX, currentAnchorY, currentVerticalAlign, currentTransform)

        private fun sampleTimeTarget(): Long {
            val min = def.durationMin ?: return Long.MAX_VALUE
            val max = (def.durationMax ?: min).coerceAtLeast(min)
            return if (max == Long.MAX_VALUE) max else Random.nextLong(min.coerceAtLeast(1), max + 1)
        }

        private fun resetPlayback(restartTimer: Boolean) {
            frameIndex = 0
            elapsed = 0L
            frameDelay = def.frames[0].delay().coerceAtLeast(1L)
            if (restartTimer) {
                completedCycles = 0
                timeElapsed = 0L
                timeTarget = sampleTimeTarget()
                pendingFinish = false
            }
            isEnded = false
        }

        /** Reuse the cursor when a function pool selects its current mode again. */
        fun restart() {
            debugChainStart = def.name
            debugChainCache = null
            previewMotionX = def.frames[0].dx
            previewMotionY = def.frames[0].dy
            resetPlayback(restartTimer = true)
        }

        private fun switchTo(id: String): Boolean {
            if (id == def.name) {
                // A self nextMode is a new cycle, not a real mode transition.
                resetPlayback(restartTimer = true)
                countEnteredFrame()
                return true
            }
            val next = modes[id] ?: return false
            def = next
            resetPlayback(restartTimer = true)
            countEnteredFrame()
            return true
        }

        /** Frames always play sequentially; only the Mode controls looping and transitions. */
        fun advance(dtMs: Long, allowModeSwitch: Boolean = true): ClipStep {
            if (isEnded || dtMs <= 0L) return ClipStep(false, isEnded)
            val previousDef = def
            val previousIndex = frameIndex
            val previousSlot = if (skeletal) visualSlot() else -1
            var remaining = dtMs
            var changed = false
            var modeChanged = false
            var timerRequested = false
            var guard = 0
            while (remaining > 0 && !isEnded && guard++ < 256) {
                val span = minOf(remaining, (frameDelay - elapsed).coerceAtLeast(1L))
                remaining -= span
                if(def.smooth && def.hasMotion){
                    // Difference of cumulative displacement preserves the final pixel at any frame rate.
                    fun part(delta:Int,t:Long)=(delta*t.toDouble()/frameDelay).toInt()
                    smoothX+=part(currentDx,elapsed+span)-part(currentDx,elapsed)
                    smoothY+=part(currentDy,elapsed+span)-part(currentDy,elapsed)
                }
                elapsed += span
                timeElapsed += span
                if (def.loop && def.durationMin != null && allowModeSwitch &&
                    timeElapsed >= timeTarget) {
                    if (def.finishCycle) pendingFinish = true
                    else {
                        val next = def.nextModeName
                        val sameMode = next == def.name
                        if (next != null && switchTo(next)) {
                            changed = true
                            modeChanged = true
                        } else {
                            timeTarget = Long.MAX_VALUE
                            timerRequested = true
                        }
                        break
                    }
                }
                if (elapsed >= frameDelay) {
                    if (frameIndex < def.frames.lastIndex) {
                        frameIndex++
                        countEnteredFrame()
                        elapsed = 0L
                        frameDelay = def.frames[frameIndex].delay().coerceAtLeast(1L)
                        changed = true
                    } else if (def.loop && !pendingFinish) {
                        // Looping frames retain their sampled timer; no mode switch.
                        completedCycles++
                        resetPlayback(restartTimer = false)
                        countEnteredFrame()
                        changed = true
                    } else {
                        val next = def.nextModeName
                        val sameMode = next == def.name
                        if (next != null && allowModeSwitch && switchTo(next)) {
                            changed = true
                            modeChanged = !sameMode
                        } else if (def.loop && def.durationMin != null && allowModeSwitch) {
                            timeTarget = Long.MAX_VALUE
                            timerRequested = true
                        } else isEnded = true
                        break
                    }
                }
            }
            val visual = when {
                !skeletal || previousDef !== def -> changed
                profile() == RigTimeline.LIVE -> changed || previousSlot != visualSlot()
                else -> previousIndex / def.sampleEvery != frameIndex / def.sampleEvery ||
                    previousSlot != visualSlot()
            }
            return ClipStep(changed, isEnded, timerRequested, modeChanged, visual)
        }
    }

    /** 素材切换只更新定义和图片缓存，不决定对象播放什么动画。 */
    fun setPack(pack: SpritePack, refresh: Boolean = false) {
        if (!refresh && currentPack.id == pack.id && currentPack.base == pack.base) return
        currentPack = pack
        bitmapCache.clear()
        bitmapSizes.clear()
        rawSizeCache.clear()
        modeVisualCache.clear()
        modes.clear()
        playableModeCache.clear()
        imageReadyCache.clear()
        rigPack = null
        pack.configPath?.let { loadModesFromJson(it, refresh) }
        val (w, h) = globalMaxSize()
        globalW = w
        globalH = h
        physicalCanvasSide = resolvePhysicalCanvasSide()
    }

    internal fun staticDisplayFrame(): Pair<Bitmap, Pair<Int, Int>>? {
        val root = currentPack.functionConfig ?: return null
        for (frame in FunctionAvailability.displayFrames(root)) {
            val res = frame.optString("res")
            val align = frame.optString("verticalAlign", "bottom")
            val transform = frame.optString("transform", "none")
            val result = runCatching {
                val bitmap = loadBitmap(res, align, transform) ?: return@runCatching null
                bitmap to frameAnchor(res, frame.optInt("anchorX", -1),
                    if (frame.has("anchorY") && !frame.isNull("anchorY")) frame.optInt("anchorY") else null, align, transform)
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    fun frameBitmap(resName: String): Bitmap? = loadBitmap(resName)

    /**
     * 预览用：返回某帧经本包“复杂变换”后的位图——即 [loadBitmap] 产物：
     * 按包 decodeTarget 物理超采样 + 统一画布 padding（roll 居中、其余顶部对齐底部补透明）。
     * 首页预览借此让不同资源图（1000px 高清 / 128px 原生）在预览框内尺寸一致、锚点正确。
     */
    fun previewFrame(resName: String): Bitmap? = loadBitmap(resName)

    /** 逻辑画布独立于位图解码分辨率。 */
    fun currentBitmapSize(): Pair<Int, Int> = globalMaxSize()

    // 只缓存原始图片头尺寸；逻辑尺寸始终由 anchorRes 换算。
    private val rawSizeCache = mutableMapOf<String, Pair<Int, Int>>()

    private fun rawBitmapSize(resName: String, transform: String = "none"): Pair<Int, Int> {
        val (w, h) = sourceBitmapSize(resName)
        val size = scaledContentSize(w, h, currentPack.anchorRes.coerceAtLeast(1))
        return if (transform == "rotate90" || transform == "rotate270") size.second to size.first else size
    }

    @Synchronized private fun sourceBitmapSize(resName: String): Pair<Int, Int> =
        rawSizeCache.getOrPut(resName) {
            if (RigModes.token(resName)) return@getOrPut currentPack.sourceRes to currentPack.sourceRes
            val path = currentPack.resolve(resName) ?: return@getOrPut (0 to 0)
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                openPackStream(path)?.use { BitmapFactory.decodeStream(it, null, opts) }
                opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
            } catch (_: Exception) {
                0 to 0
            }
        }

    /** 所有模式使用同一逻辑方形画布，与物理画布保持相同的纵横比。 */
    fun globalMaxSize(): Pair<Int, Int> =
        currentPack.anchorRes.coerceAtLeast(1).let { it to it }

    private fun resolvePhysicalCanvasSide(): Int = (if (currentPack.decodeTarget > 0)
        currentPack.decodeTarget else 512).coerceIn(256, 2048)

    /**
     * 当前帧锚点（【转换器】内部使用，对外输入见各 frame.anchorX/Y 注释）。
     *
     * 对外输入约定（方便美术/新增动作直接按图确认地面点）：
     *   - anchorX：距图片【左】边的像素（<0 表示水平居中 = 图宽/2）
     *   - anchorY：距图片【底】边的像素（左下角原点，Y 向上）。null = 未设置（贴底 = 0）；
     *     可为负值（脚在图底下方，如 不同姿态动画），转换器照常计算 rawH - anchorY，不截断。
     * 背景：原 PC 锚点是“距顶 + 贴底 padding 偏移”的复合值，难直观。现改为按 PNG 左下角
     * 直接填地面点，转换器在内部还原为旧版等价坐标，保证渲染/边界效果【与改动前完全一致】。
     *
     * 还原推导（padY 由 fillOffset 给出：非 roll = 0 顶部填充、roll = (globalH-H_orig)/2 居中）：
     *   新版输出 = (anchorX距左 + padX) , (anchorY距顶 + padY)
     *   新版输入 = 距底 = H_orig - 距顶  ⇒  距顶 = H_orig - anchorY
     *   ⇒ 新版输出 = (anchorX + padX) , ((H_orig - anchorY) + padY)
     *             = (anchorX + padX) , (anchorY + (H_orig + padY - anchorY))  // 与旧距顶版等价
     *   即：ay = (H_orig - anchorY) + padY，X 不变（距左语义一致）；
     *   非 roll 时 padY=0 ⇒ ay = H_orig - anchorY（脚距画布顶 = 图内脚距顶），画布底到脚为透明。
     *   ROLL 不再特判，使用与所有动作相同的真实 anchorY；其旋转一致性由 PetView 在
     *   rotateOffsetWith / onDraw 中对 ROLL 改绕锚点自身旋转来保证（球状对称，外观不变）。
     */
    /** 根据当前帧的图片和声明锚点计算画布锚点，不涉及任何对象物理状态。 */

    /** Unpadded picture rectangle in the same logical canvas coordinates as frameAnchor(). */
    fun previewContentBounds(resName: String, alignment: String = "bottom",
                             transform: String = "none"): android.graphics.RectF {
        val (w, h) = rawBitmapSize(resName, transform)
        return android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat())
    }

    /** Source-pixel anchors: X from left, Y from bottom, after frame transform. */
    fun frameAnchor(resName: String, anchorX: Int, anchorY: Int?,
                    alignment: String = "bottom", transform: String = "none"): Pair<Int, Int> {
        val (w, h) = rawBitmapSize(resName, transform)
        val ratio = currentPack.anchorRes.toFloat() / currentPack.sourceRes.coerceAtLeast(1)
        val ax = if (anchorX >= 0) (anchorX * ratio).roundToInt() else w / 2
        val ay = h - ((anchorY ?: 0) * ratio).roundToInt()
        return ax to ay
    }

    private val bitmapSizes = mutableMapOf<Bitmap, Pair<Int, Int>>()
    internal fun bitmapLogicalSize(bitmap: Bitmap): Pair<Int, Int> = bitmapSizes[bitmap] ?: globalMaxSize()

    private val bitmapCache = mutableMapOf<Triple<String, String, String>, Bitmap?>()

    // Logical reference units for scale and movement; not the current image dimensions.
    var globalW: Int = 0
    var globalH: Int = 0
    private var physicalCanvasSide: Int = 1
    internal val displayCanvasSide: Int get() = physicalCanvasSide
    init {
        val (w, h) = globalMaxSize()
        globalW = w
        globalH = h
        physicalCanvasSide = resolvePhysicalCanvasSide()
    }

    // No transparent padding: alignment is expressed by the frame anchor.
    private fun transformBitmap(bitmap: Bitmap, transform: String): Bitmap {
        if (transform == "none") return bitmap
        val matrix = android.graphics.Matrix()
        when (transform) {
            "flipX" -> matrix.setScale(-1f, 1f)
            "flipY" -> matrix.setScale(1f, -1f)
            "rotate90" -> matrix.setRotate(90f)
            "rotate180" -> matrix.setRotate(180f)
            "rotate270" -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** 按当前资源包打开任意资源流；ASSETS 走 assets.open，FILES 走 filesDir/roles/<base>/...。 */
    private fun openPackStream(resolvedPath: String): java.io.InputStream? = try {
        when (currentPack.source) {
            RoleSource.ASSETS -> ctx.assets.open(resolvedPath)
            RoleSource.FILES -> File(ctx.filesDir, "roles/$resolvedPath").inputStream()
        }
    } catch (_: Exception) { null }

    /** Decode source PNG, transform it, then align inside a transparent canvas. */
    private fun loadBitmap(resName: String, alignment: String = "bottom",
                           transform: String = "none"): Bitmap? {
        if (RigModes.token(resName)) {
            val pack = rigPack ?: return null
            val name = RigModes.name(resName)
            val index = RigModes.index(resName)
            val duration = modes[name]?.frames?.getOrNull(index)?.sampleDuration ?: return null
            if (pack.profile(name) == RigTimeline.LIVE)
                return pack.render(resName)?.let { transformBitmap(it, transform) }
            return pack.sample(RigFrames.Key(pack.id, name, index, duration, duration, false, transform), ::transformBitmap)
        }
        val key = Triple(resName, alignment, transform)
        bitmapCache[key]?.let { return it }
        val transformed = decodePicture(resName, transform) ?: return null
        bitmapCache[key] = transformed
        bitmapSizes[transformed] = rawBitmapSize(resName, transform)
        return transformed
    }

    private fun decodePicture(resName: String, transform: String): Bitmap? {
        val path = currentPack.resolve(resName) ?: return null
        val decoded = try {
            if (currentPack.decodeTarget > 0) decodeAssetScaled(path, currentPack.decodeTarget)
            else openPackStream(path)?.use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) { null } ?: return null
        val transformed = transformBitmap(decoded, transform)
        if (transformed !== decoded) decoded.recycle()
        return transformed
    }

    /**
     * 下采样解码（仅新包 decodeTarget>0 用）：先以 inJustDecodeBounds 取原始尺寸算 inSampleSize
     * （按最长边向上取整到目标尺寸，避免欠采样发虚），粗降后【保比例】精确缩放，使最长边 = target，
     * 而非压成 target×target 方块（否则非正方形图会被拉伸变形）。
     * 真实内容尺寸由 scaledContentSize 计算，与 rawBitmapSize 共用，保证锚点/画布一致。
     */
    private fun decodeAssetScaled(path: String, target: Int): Bitmap? {
        val istr1 = try { openPackStream(path) } catch (_: Exception) { return null }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(istr1, null, bounds)
        istr1?.close()
        val realW = bounds.outWidth.takeIf { it > 0 } ?: return null
        val realH = bounds.outHeight.takeIf { it > 0 } ?: return null
        val (outW, outH) = scaledContentSize(realW, realH, target)
        val longSide = maxOf(realW, realH)
        val inSample = (longSide / maxOf(outW, outH)).coerceAtLeast(1)
        val istr2 = try { openPackStream(path) } catch (_: Exception) { return null }
        val opts = BitmapFactory.Options().apply { inSampleSize = inSample }
        val base = BitmapFactory.decodeStream(istr2, null, opts) ?: return null
        return if (base.width == outW && base.height == outH) base
        else Bitmap.createScaledBitmap(base, outW, outH, true).also { if (it != base) base.recycle() }
    }

    /** Uniform pack-wide source-to-target ratio; actual image dimensions remain independent. */
    private fun scaledContentSize(realW: Int, realH: Int, target: Int): Pair<Int, Int> {
        if (realW <= 0 || realH <= 0) return 0 to 0
        val scale = target.toFloat() / currentPack.sourceRes.coerceAtLeast(1)
        val outW = (realW * scale).roundToInt().coerceAtLeast(1)
        val outH = (realH * scale).roundToInt().coerceAtLeast(1)
        return outW to outH
    }

    /** 释放位图缓存（View 销毁时调用） */
    fun clearCache() {
        modeVisualCache.clear()
        bitmapCache.clear()
        bitmapSizes.clear()
        rawSizeCache.clear()
    }
}

