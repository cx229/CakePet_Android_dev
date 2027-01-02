package com.cx.cakepet

import android.graphics.Bitmap

/** 宠物专用的状态选择及动作生命周期，通用 ImageModeManager 不参与任何角色业务判断。 */
class PetAnimationController(private val assets: ImageModeManager) {
    private var currentFunctionPath: List<String> =
        if (assets.currentPack.functionConfig != null) emptyList() else if (assets.leavesOf("standby", "pool").isNotEmpty()) listOf("standby", "pool")
        else listOf("standby", "static_pool")
    private var currentName = assets.leavesOf(*currentFunctionPath.toTypedArray()).randomOrNull() ?: ""
    private var normalFunctionPath = currentFunctionPath
    private var clip: ImageModeManager.ModeClip? = assets.createClip(currentName)
    private val rhythm=IdleRhythm()
    private var idleClip:ImageModeManager.ModeClip?=null
    private var boundary=false
    internal fun playIdle(options:List<String>,definition:org.json.JSONObject,mood:Double,wall:Boolean):Boolean {
        val modes=options.filter(assets::isPlayableMode)
        if("探头" !in modes && ("静坐" !in modes || "趴着" !in modes))return false
        val active=idleClip!=null && idleClip===clip && !frozenDisplay
        if(!active)rhythm.reset()
        if(active && !boundary && rhythm.same(modes,wall))return true
        val pick=rhythm.choose(modes,definition,mood,wall,assets::supplementalIdle)
        if(!playConfiguredMode(listOf(pick.mode),false))return false
        idleClip=clip
        clip?.setIdleTarget(pick.holdMs)
        return true
    }
    private var forced = false
    private var forcedReturn: String? = null
    private var forcedStart: String? = null
    // Publish the initial function even if its first animation never ends.
    private var modeChanged = true
    private val pendingFunctionForMode = mutableMapOf<String, List<String>>()
    private var frameMotionPending = true
    private var frozenDisplay = false
    private var fallbackLoaded = false
    private var fallbackFrame: Pair<Bitmap, Pair<Int, Int>>? = null
    private fun displayFallback(): Pair<Bitmap, Pair<Int, Int>>? {
        if (!fallbackLoaded) { fallbackLoaded = true; fallbackFrame = assets.staticDisplayFrame() }
        return fallbackFrame
    }
    /** Active state-owned Functions path. A finished action chain resumes from this pool. */
    private var activeStateFunction: List<String>? = null
    /** Engine may choose an automatic function at a natural action boundary. */
    var onAutomaticModeChoice: (() -> String?)? = null
    internal var onConfiguredSelection: (() -> Boolean)? = null
    internal var onConfiguredLoopBoundary: (() -> Boolean)? = null

    // A single playback task includes its nextMode transitions and all queued
    // animation actions. Its owner never needs to inspect animation names.
    private var observedChainEnd: (() -> Unit)? = null
    internal fun observeConfiguredChainEnd(end: () -> Unit) {
        observedChainEnd = end
    }
    private fun closeObservedChain() {
        val end = observedChainEnd
        observedChainEnd = null
        end?.invoke()
    }

    fun setActiveStateFunction(path: List<String>?) {
        activeStateFunction = path
    }

    private fun activeStateMode(): String? =
        activeStateFunction?.let { path -> modeOf(*path.toTypedArray()) }

    var useStaticPool = false
    var forageActive = false
    /** Set only when the normal action chooser starts the forage behavior. */
    var forageSelected = false
    var inSnapped = false
    var isFlying = false

    /** Engine may choose an initial facing when the normal pool selects a moving clip. */
    var onStandbyMotionChosen: (() -> Unit)? = null

    val globalW: Int get() = assets.globalW
    val globalH: Int get() = assets.globalH
    fun globalMaxSize(): Pair<Int, Int> = assets.globalMaxSize()
    internal val displayCanvasSide: Int get() = assets.displayCanvasSide
    fun currentBitmapSize(): Pair<Int, Int> = clip?.currentBitmapSize()
        ?: displayFallback()?.first?.let(assets::bitmapLogicalSize) ?: assets.globalMaxSize()
    private val player by lazy(LazyThreadSafetyMode.NONE) { RigPack.nextId() }
    private var renderQueue: RigPlayback? = null
    internal fun cancelRendering() { renderQueue?.cancel() }
    internal fun fixedPreview(): Boolean = !forced && configuredQueue.isEmpty() &&
        observedChainEnd == null && clip?.fixedPreview() == true
    internal fun previewWait(): Long = if (frozenDisplay) 500L else clip?.previewWait() ?: 100L
    internal fun requestPreview(show: (Bitmap?) -> Unit) {
        val cursor = clip
        if (cursor == null || cursor.skeletal) {
            requestBitmap(show = show)
            return
        }
        val queue = renderQueue ?: RigPlayback().also { renderQueue = it }
        cursor.requestPicture(queue) { if (clip === cursor) show(it) }
    }
    internal fun requestBitmap(x: Double = 0.0, facing: Int = 1, flight: Float = -1f,gazeX:Float=0f,gazeY:Float=0f,show: (Bitmap?) -> Unit) {
        val cursor = clip
        if (cursor == null || !cursor.skeletal) {
            cancelRendering()
            show(currentBitmap())
            return
        }
        val queue = renderQueue ?: RigPlayback().also { renderQueue = it }
        cursor.requestBitmap(queue, player, x, facing, flight,gazeX=if(mealContext==null)gazeX else 0f,gazeY=if(mealContext==null)gazeY else 0f) { if (clip === cursor) show(it) }
    }
    val skeletal get() = clip?.skeletal == true
    fun currentBitmap(x: Double = 0.0, facing: Int = 1, flight: Float = -1f): Bitmap? =
        clip?.currentBitmap(if (skeletal) player else 0L, x, facing, flight) ?: displayFallback()?.first
    fun currentAnchor(): Pair<Int, Int> = clip?.currentAnchor() ?: displayFallback()?.second ?: (80 to 160)
    fun previewFrame(res: String): Bitmap? = assets.previewFrame(res)
    fun currentResName(): String? = clip?.currentResName
    fun curDx(): Int = if (frozenDisplay) 0 else clip?.currentDx ?: 0
    fun curDy(): Int = if (frozenDisplay) 0 else clip?.currentDy ?: 0
    fun getMode(): String = clip?.currentModeId ?: ""
    internal fun needsConfiguredSelection(): Boolean = clip == null || frozenDisplay
    fun isPlayingForced(): Boolean = forced
    fun executingSnapFunction(): Boolean = currentFunctionPath.firstOrNull() == "snap"
    fun executingFunction(path: List<String>): Boolean = currentFunctionPath == path
    fun executingDragFunction(): Boolean = currentFunctionPath.take(2) == listOf("touch", "lift_up")
    fun executingStandbyFunction(): Boolean = currentFunctionPath.firstOrNull() == "standby"
    fun executingForage(): Boolean = currentFunctionPath == listOf("climb", "forage", "move")

    /** A validated state entry is an unconditional takeover, even during an event. */
    fun enterStateFunction(path: List<String>): Boolean {
        val next = modeOf(*path.toTypedArray()) ?: return false
        forced = false
        forcedReturn = null
        forcedStart = null
        activeStateFunction = path
        setMode(next)
        return true
    }

    /** State exit is not an event. Select from the current environment, not the old clip. */
    fun resumeState(path: List<String>?) {
        activeStateFunction = path
        forced = false
        forcedReturn = null
        forcedStart = null
        val next = activeStateMode() ?: selectInitialStandby()
        next?.let { setMode(it) }
    }
    fun executingFoodLure(): Boolean = currentFunctionPath == listOf("feed", "lure") ||
        currentFunctionPath == listOf("snap", "feed", "lure")
    fun executingFoodLureFailure(): Boolean = currentFunctionPath == listOf("feed", "lure_fail") ||
        currentFunctionPath == listOf("snap", "feed", "lure_fail")
    fun startFoodLure(path: List<String>): Boolean {
        if (!enterStateFunction(path)) return false
        forageSelected = false
        return true
    }

    fun endFoodLure(resumePath: List<String>?, resume: Boolean) {
        // Clear the old state before choosing anything, otherwise an infinite lure can
        // restart itself or a completed eat can fall back into the old lure pool.
        activeStateFunction = resumePath
        if (!resume || !executingFoodLure()) return
        forced = false
        forcedReturn = null
        forcedStart = null
        val next = activeStateMode() ?: selectInitialStandby()
        next?.let { setMode(it) }
    }
    /** Frame impulse is consumed once for initial frame, every advance and loop wrap. */
    fun hasPendingMotion()=clip?.pendingMotion==true
    fun consumeFrameDisplacement(): Pair<Int, Int>? {
        val c=clip ?: return null
        if(frozenDisplay || (!frameMotionPending && !c.pendingMotion))return null
        val impulse=frameMotionPending && !c.smooth
        frameMotionPending=false
        val (dx,dy)=c.takeMotion()
        return if(impulse)(curDx()+dx) to (curDy()+dy) else dx to dy
    }
    fun leavesOf(vararg path: String): List<String> = assets.leavesOf(*path)
    fun modeOf(vararg path: String): String? = assets.modeOf(*path)?.also {
        pendingFunctionForMode[it] = path.toList()
    }
    internal fun debugSnapshot(): AnimationDebugSnapshot {
        val catalog = assets.currentPack.thinking
        val mode = catalog.modes[getMode()]
        val source = when {
            mode != null && mode.policy != "inherit" -> "动画覆盖"
            currentFunctionPath in catalog.functions -> "继承功能"
            else -> "默认（空池）"
        }
        return AnimationDebugSnapshot(clip?.debugSnapshot(), currentFunctionPath,
            activeStateFunction, standbyPath(), forced, forcedReturn, source,
            assets.currentPack.version, assets.currentPack.id, assets.globalW, assets.globalH)
    }

    internal val functionConfig get() = assets.currentPack.functionConfig
    private var independentThinking: ThinkingConfig? = null
    internal fun setIndependentThinking(config: ThinkingConfig) { independentThinking = config }
    internal var configuredPlaybackSerial = 0L
        private set
    private var mealContext:MealLook?=null
    internal fun playingMeal(meal:MealLook)=mealContext===meal && clip!=null
    private data class QueuedAnimation(val modes: List<String>, val forced: Boolean, val avoid: Boolean,val meal:MealLook?)
    private val configuredQueue = java.util.ArrayDeque<QueuedAnimation>()
    internal fun appendConfiguredMode(modes: List<String>, forced: Boolean, avoid: Boolean) {
        if (modes.any { assets.isPlayableMode(it) }) configuredQueue.addLast(QueuedAnimation(modes.toList(), forced, avoid,mealContext))
    }
    internal fun playConfiguredMode(modes: List<String>, forcedPlayback: Boolean, avoidCurrent: Boolean = false,meal:MealLook?=null): Boolean {
        if (modes.none { assets.isPlayableMode(it) }) return false
        closeObservedChain()
        configuredQueue.clear()
        return startConfiguredMode(modes, forcedPlayback, avoidCurrent,meal)
    }
    private fun startConfiguredMode(modes: List<String>, forcedPlayback: Boolean, avoidCurrent: Boolean = false,meal:MealLook?=null): Boolean {
        val candidates = modes.filter { assets.isPlayableMode(it) }
        val selected = (if (avoidCurrent) candidates.filter { it != getMode() }.ifEmpty { candidates } else candidates).randomOrNull() ?: return false
        idleClip=null
        configuredPlaybackSerial++
        if (forcedPlayback) playOnce(selected) else {
            forced = false
            forcedReturn = null
            forcedStart = null
            setMode(selected)
        }
        mealContext=meal
        clip?.useMeal(meal)
        return true
    }

    fun currentThinkingConfig(): Pair<ThinkingConfig, Map<String, String>> {
        val catalog = assets.currentPack.thinking
        val override = catalog.modes[getMode()]?.takeIf { it.policy != "inherit" }
        val base = if (functionConfig != null) independentThinking ?: ThinkingConfig(policy = "off") else catalog.resolve(getMode(), currentFunctionPath)
        return (override ?: base) to catalog.texts
    }
    fun isFunctionMode(name: String, vararg path: String): Boolean = assets.isFunctionMode(name, *path)
    fun isDragMode(name: String = getMode()): Boolean =
        listOf("slow", "left_medium", "left_fast", "right_medium", "right_fast")
            .any { isFunctionMode(name, "touch", "lift_up", it) }

    private fun standbyPath(): List<String> =
        if (useStaticPool) listOf("standby", "static_pool") else listOf("standby", "pool")
    private fun currentPool(): List<String> = leavesOf(*standbyPath().toTypedArray())
    /** Reset/initialization selects a standby candidate, never a hard-coded default animation. */
    private fun selectInitialStandby(): String? {
        val primary = currentPool()
        val available = if (primary.isNotEmpty()) primary else
            leavesOf("standby", if (useStaticPool) "pool" else "static_pool")
        val selected = available.randomOrNull() ?: return null
        pendingFunctionForMode[selected] = if (primary.isNotEmpty()) standbyPath() else
            listOf("standby", if (useStaticPool) "pool" else "static_pool")
        return selected
    }
    fun isStandbyMode(name: String = getMode()): Boolean = currentPool().any { assets.isContinuationOf(name, it) }
    fun pickStandbyMode(exclude: String): String {
        // Only this natural completion boundary may initiate automatic behaviors.
        forageSelected = false
        if (forageActive && !useStaticPool && !inSnapped && !isFlying) modeOf("climb", "forage", "move")?.let {
            forageSelected = true
            return it
        }
        // Behavior decisions (e.g. whether to leap) belong to PetView, not Modes.
        onAutomaticModeChoice?.invoke()?.let { return it }
        val all = currentPool()
        val pool = all.filter { it != exclude }
        val selected = pool.randomOrNull() ?: all.randomOrNull()
            ?: selectInitialStandby() ?: getMode()
        // A single-candidate pool must not accidentally replay the previous event.
        if (all.isNotEmpty()) pendingFunctionForMode[selected] = standbyPath()
        if (assets.createClip(selected)?.hasFrameMotion == true) onStandbyMotionChosen?.invoke()
        return selected
    }

    /** A lure is a fresh normal function choice, not a forced-mode override.
     * Ignore current Mode, nextMode and forcedReturn: the whole old chain is
     * considered finished. State-owned functions still take priority.
     */
    fun tryRestartForageFromNormalChoice(): Boolean {
        val path = listOf("climb", "forage", "move")
        if (!forageActive || useStaticPool || inSnapped || isFlying) return false
        if (activeStateFunction != null && activeStateFunction != path) return false
        // Repeated contact with another food is not a new state entry.
        if (forageSelected && executingForage()) return false
        if (!enterStateFunction(path)) return false
        forageSelected = true
        return true
    }

    // Only a new function selection changes the context. A clip's nextMode
    // is part of the same execution, irrespective of other function bindings.
    private fun consumeFunction(id: String, explicitPath: List<String>? = null): List<String> {
        val selected = explicitPath ?: pendingFunctionForMode[id]
        pendingFunctionForMode.clear()
        return selected ?: emptyList()
    }

    fun setMode(id: String) {
        if (forced) return
        val next = assets.createClip(id) ?: return
        mealContext=null
        idleClip=null
        clip = next
        frozenDisplay = false
        currentFunctionPath = consumeFunction(id)
        if (currentFunctionPath.isNotEmpty()) independentThinking = null
        normalFunctionPath = currentFunctionPath
        currentName = id
        modeChanged = true
        frameMotionPending = true
    }

    fun playOnce(id: String, endMode: String? = null, functionPath: List<String>? = null) {
        val next = assets.createClip(id) ?: return
        mealContext=null
        clip = next
        frozenDisplay = false
        currentFunctionPath = consumeFunction(id, functionPath)
        if (currentFunctionPath.isNotEmpty()) independentThinking = null
        forced = true
        forcedReturn = endMode
        forcedStart = id
        modeChanged = true
        frameMotionPending = true
    }

    /** A real physical takeover cancels the reaction and any queued presentation. */
    /** Stop a state-owned loop without inventing a fallback animation. */
    internal fun releaseConfiguredPresentation() {
        closeObservedChain()
        configuredQueue.clear()
        forced=false; forcedReturn=null; forcedStart=null
        frozenDisplay=true
        frameMotionPending=false
    }

    internal fun interruptConfiguredPlayback() {
        closeObservedChain()
        configuredQueue.clear()
        cancelForced()
    }

    fun cancelForced() {
        if (!forced) return
        forced = false
        forcedReturn = null
        forcedStart = null
        clip = assets.createClip(currentName)
        frozenDisplay = false
        currentFunctionPath = normalFunctionPath
        pendingFunctionForMode.clear()
        modeChanged = true
        frameMotionPending = true
    }

    fun forceReset() {
        closeObservedChain()
        configuredQueue.clear()
        activeStateFunction = null
        forageSelected = false
        forced = false
        forcedReturn = null
        forcedStart = null
        if (functionConfig == null) selectInitialStandby()?.let { setMode(it) }
    }

    fun samePack(pack: SpritePack): Boolean = assets.currentPack.id == pack.id && assets.currentPack.base == pack.base

    fun setPack(pack: SpritePack, refresh: Boolean = false) {
        closeObservedChain()
        configuredQueue.clear()
        val previousMode = getMode()
        assets.setPack(pack, refresh)
        fallbackLoaded = false; fallbackFrame = null
        if (refresh && functionConfig != null) {
            clip = assets.createClip(previousMode)
            modeChanged = true
            frameMotionPending = true
            if (clip != null) return
        }
        independentThinking = null
        forced = false
        forcedReturn = null
        forcedStart = null
        currentName = ""
        activeStateFunction = null
        pendingFunctionForMode.clear()
        currentFunctionPath = if (functionConfig != null) emptyList() else standbyPath()
        normalFunctionPath = currentFunctionPath
        clip = null
        frozenDisplay = false
        if (functionConfig == null) selectInitialStandby()?.let { setMode(it) }
    }

    /** Physical landing wins over every unfinished flight animation or nextMode chain.
     * The landing function is an independent one-shot; its own Mode chain then plays
     * normally. Missing optional mappings fall back to ordinary automatic selection.
     */
    fun onLeapLanded() {
        val landing = modeOf("climb", "leap", "landing")
        activeStateFunction = null
        if (landing != null) {
            playOnce(landing, functionPath = listOf("climb", "leap", "landing"))
        } else {
            resumeState(null)
        }
    }

    fun didModeChange(): Boolean = modeChanged.also { modeChanged = false }

    /** 每帧只调用通用动画游标，待机池、飞跃等行为仍由宠物控制器决定。 */
    fun nextFrame(dtMs: Long): ImageModeManager.FrameStep {
        if (frozenDisplay) return ImageModeManager.FrameStep(false)
        val current = clip ?: return ImageModeManager.FrameStep(false)
        // Physical flight never pauses a Mode's own frame timer or nextMode chain.
        if(current===idleClip)rhythm.advance(dtMs.coerceAtLeast(0))
        val previousCycle = current.debugCycleCount
        val step = current.advance(dtMs)
        val loopBoundary = current.isInfiniteLoop && current.debugCycleCount != previousCycle
        val queuedLoopBoundary = configuredQueue.isNotEmpty() && loopBoundary
        if (step.modeChanged) {
            // A Mode transition is internal to the same function, even when the
            // destination is also mapped by another function or loops forever.
            if (!forced) {
                currentName = current.currentModeId
                normalFunctionPath = currentFunctionPath
            }
            modeChanged = true
            frameMotionPending = true
        }
        if (step.changed) {
            frameMotionPending = true
        }
        // An unbounded tail still has a natural cycle boundary. An engine
        // reaction must be able to finish there even when no nextMode exists.
        val observedLoopBoundary = observedChainEnd != null && loopBoundary && !step.modeChanged
        if (step.ended || step.timerRequested || queuedLoopBoundary || observedLoopBoundary) {
            val endMode = if (forced) forcedReturn else null
            forced = false
            forcedReturn = null
            forcedStart = null
            // A caller-specified return is a resume of the previous normal
            // execution, not an arbitrary reverse lookup of the returned Mode.
            if (endMode != null) pendingFunctionForMode[endMode] = normalFunctionPath
            if (endMode == null) {
                while (configuredQueue.isNotEmpty()) {
                    val queued = configuredQueue.removeFirst()
                    if (startConfiguredMode(queued.modes, queued.forced, queued.avoid,queued.meal)) return ImageModeManager.FrameStep(true)
                }
            }
            closeObservedChain()
            if (endMode == null && onConfiguredSelection != null) {
                boundary=true
                val selected=try { onConfiguredSelection?.invoke()==true } finally { boundary=false }
                if (!selected) { frozenDisplay = true; frameMotionPending = false }
                return ImageModeManager.FrameStep(selected || step.visualChanged || step.changed)
            }
            val desired = endMode ?: activeStateMode() ?: pickStandbyMode(getMode())
            if (desired == current.currentModeId) {
                // Re-enter the same mode without replacing the cursor or resetting heading.
                current.restart()
                currentFunctionPath = consumeFunction(desired)
                normalFunctionPath = currentFunctionPath
                currentName = desired
                modeChanged = true
                frameMotionPending = true
            } else {
                setMode(desired)
            }
            return ImageModeManager.FrameStep(true)
        }
        if (loopBoundary && !queuedLoopBoundary && onConfiguredLoopBoundary?.invoke() == true)
            return ImageModeManager.FrameStep(true)
        return ImageModeManager.FrameStep(step.visualChanged || (step.changed && current.hasFrameMotion))
    }

    fun clearCache() = assets.clearCache()
}
