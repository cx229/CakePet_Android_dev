package com.cx.cakepet

import android.content.Context
import android.util.Log
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.os.Vibrator
import android.os.VibrationEffect
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round

/**
 * 宠物浮窗视图：绘制当前帧、处理触摸拖动、长按弹出菜单。
 * 对应 PC 端 FollowAndDragWidget（拖拽 + 触摸交互）。
 */
class PetView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    val physics = PetPhysics()
    private val imageManager = PetAnimationController(
        ImageModeManager(context, buildSpritePack(context, ConfigDefaults.DEFAULT_SPRITE_PACK))
    )
    internal val runtimeVariables = RuntimeVariableStore()
    private var configuredEngine: FunctionEngine? = null
    private var configuredInitialized = false
    private var configuredLureSnap: Boolean? = null
    private var configuredLureTarget: Any? = null
    internal var configuredForageTarget: Any? = null
        private set
    private data class FoodPosition(val x: Float, val y: Float)
    private val ignoredForageFoods = java.util.IdentityHashMap<Any, FoodPosition>()
    private val unreachableThresholds = linkedSetOf<Double>()
    private val reachedUnreachableThresholds = mutableSetOf<Double>()
    private var unreachablePosition: FoodPosition? = null
    private var unreachableSeconds = 0.0
    var foragePathSetting = "edge"
    var forageLeapEnabled = false
    var forageLeapProbability = 0.9f
    private var forageLeapApproved = false
    private var forageFlight = false
    private var forageFlightSpeed = 0f
    private var forageLandingWait = false
    private val deferredForageFoodReactions = mutableListOf<() -> Unit>()
    private var forageSweepStart: android.graphics.RectF? = null

    /** The engine owns the completion phase, not a mode name or an authored
     * condition. Target cleanup and physical-state release are distinct. */
    private data class EngineReaction(val keepTrackingPolicy: Boolean)
    private var engineReaction: EngineReaction? = null
    private var physicalTakeoverSerial = 0L
    internal fun hasEngineReaction() = engineReaction != null
    private fun finishEngineReaction() {
        if (engineReaction == null) return
        engineReaction = null
        physics.vx = 0f; physics.vy = 0f
    }
    private fun takeOverEngineReaction() {
        physicalTakeoverSerial++
        if (engineReaction != null) {
            finishEngineReaction()
            imageManager.interruptConfiguredPlayback()
        }
    }

    private fun trackingForage() = usesFunctionEngine && foragePathSetting == "track" &&
        automaticForageAllowed() && forageActive && !flying &&
        canTriggerInteraction() && configuredVisible && movementTarget == null

    internal fun isFoodRefreshSuppressed() = configuredEngine?.isRestricted("food.refreshSuppress") == true ||
        imageManager.functionConfig?.optJSONObject("_settings")?.optBoolean("autoFeed",true)==false
    private fun isAutoForageSuppressed() = configuredEngine?.isRestricted("food.forageSuppress") == true
    private var fullUntil=0L
    private var decideFoodAt=0L
    private var hungry=true
    private var lastHuntFlight=0L
    private var landingGoal:Pair<Float,Float>?=null
    private var nextCompany=0L
    private var nextResponse=0L
    private var travelDeadline=0L
    private var inviteAfter=0L
    private fun interest(key:String,fallback:Double)=imageManager.functionConfig?.optJSONObject("_params")?.optDouble(key,fallback) ?: fallback
    private fun autoInterest():Boolean {
        if(foodQueryObjects.isEmpty() || configuredForageTarget!=null || foodQueryObjects.any{it["held"]==true})return true
        val clock=SystemClock.elapsedRealtime()
        if(clock<fullUntil)return false
        if(clock>=decideFoodAt){
            decideFoodAt=clock+3500
            hungry=kotlin.random.Random.nextDouble()<interest("appetite",1.0)
        }
        return hungry
    }
    private fun automaticForageAllowed() = autoForage && autoInterest() && !isAutoForageSuppressed() && !useStaticPool && !physics.isSnapped
    private fun atForageGravityEdge(): Boolean = when(gravityDir) {
        1 -> physics.x <= physics.minX+4f
        2 -> physics.x >= physics.maxX-4f
        3 -> physics.y <= physics.minY+4f
        else -> physics.y >= physics.maxY-4f
    }
    internal fun captureForageFood(identity: Any): Map<String, Any?>? =
        foodQueryObjects.firstOrNull { it["object"] === identity }
    internal fun beginForageFrame() {
        forageSweepStart = if (forageFlight && flying) displayRect() else null
    }
    internal fun canConsumeForageFood(x: Float, y: Float): Boolean {
        if (hasEngineReaction() || !configuredVisible || !automaticForageAllowed() || configuredForageTarget == null ||
            (!canTriggerInteraction() && !(forageFlight && flying))) return false
        val end = displayRect()
        if (end.contains(x,y)) return true
        val start = forageSweepStart ?: return false
        if (!forageFlight || !flying) return false
        val sx = start.centerX(); val sy = start.centerY()
        val dx = end.centerX()-sx; val dy = end.centerY()-sy
        val halfW = maxOf(start.width(),end.width())/2f
        val halfH = maxOf(start.height(),end.height())/2f
        var lo = 0f; var hi = 1f
        fun intersectsAxis(origin:Float, delta:Float, min:Float, max:Float):Boolean {
            if (kotlin.math.abs(delta) < 0.0001f) return origin in min..max
            val a=(min-origin)/delta; val b=(max-origin)/delta
            lo=maxOf(lo,minOf(a,b)); hi=minOf(hi,maxOf(a,b))
            return lo<=hi
        }
        return intersectsAxis(sx,dx,x-halfW,x+halfW) && intersectsAxis(sy,dy,y-halfH,y+halfH)
    }
    internal fun deferForageFoodReaction(reaction: () -> Unit): Boolean {
        if (!forageFlight || !flying) return false
        deferredForageFoodReactions.add(reaction)
        return true
    }
    private fun finishForageFlight() {
        if (!forageFlight) return
        forageFlight = false
        forageFlightSpeed = 0f
        forageLandingWait = true
        clearConfiguredForage()
    }
    private fun deliverForageFoodReactions() {
        val pending = deferredForageFoodReactions.toList()
        deferredForageFoodReactions.clear()
        pending.forEach { it() }
    }
    private fun foodNearWall(food: Map<String,Any?>, side:Int):Boolean {
        val x=(food["x"] as Number).toFloat(); val y=(food["y"] as Number).toFloat()
        val w=(food["viewWidth"] as? Number)?.toFloat() ?: 0f
        val h=(food["viewHeight"] as? Number)?.toFloat() ?: 0f
        val gap=when(side) {
            1 -> x-w/2f-physics.snapMinX
            2 -> physics.snapMaxX-x-w/2f
            3 -> y-h/2f-physics.snapMinY
            else -> physics.snapMaxY-y-h/2f
        }
        return gap<=4f
    }
    private fun tryForageLeap(food:Map<String,Any?>):Boolean {
        if (foragePathSetting!="edge" || !forageLeapEnabled || !wallClimb ||
            !automaticForageAllowed() || !canTriggerInteraction() || forageMultiplier<=0f) return false
        val side=if(physics.isClimbing) physics.climbSide else landingWall()
        if(side<0 || foodNearWall(food,side)) return false
        val x=(food["x"] as Number).toFloat()
        val y=(food["y"] as Number).toFloat()
        if(displayRect().contains(x,y)) return false
        val plan=imageManager.functionConfig?.optJSONObject("_settings")
        val policy=plan?.optString("forageStrategy","free") ?: "free"
        val now=SystemClock.elapsedRealtime()
        if(plan!=null && policy!="free"){
            val unit=interactionRect().width().coerceAtLeast(1f)
            val distance=kotlin.math.hypot(x-physics.x,y-physics.y)
            if(distance < unit*plan.optDouble("forageMinDistance",1.0) ||
                now-lastHuntFlight<1000*plan.optDouble("forageLeapInterval",3.0))return false
            if(policy=="far" && foodRouteDistance(x,y)<3*unit)return false
            val nearby=roleQueryObjects.count { fact ->
                val v=fact["object"] as? PetView
                val goal=v?.landingGoal
                goal!=null && v.forageFlight && v.flying &&
                    kotlin.math.hypot(goal.first-x,goal.second-y)<=unit*plan.optDouble("forageLandingRange",1.0)
            }
            if(nearby>0 && (policy=="avoid" || nearby>=plan.optInt("forageLandingLimit",2) ||
                kotlin.random.Random.nextDouble()>.35)){
                forageLeapApproved=false
                return false
            }
        }
        startLeapFlight("", x to y, forForage = true)
        if(forageFlight && flying){landingGoal=x to y;lastHuntFlight=now}
        return forageFlight && flying
    }

    private fun foodPosition(food: Map<String, Any?>): FoodPosition = FoodPosition(
        ((food["anchorX"] ?: food["x"]) as Number).toFloat(),
        ((food["anchorY"] ?: food["y"]) as Number).toFloat())
    private fun sameFoodPosition(a: FoodPosition, b: FoodPosition): Boolean =
        kotlin.math.hypot(a.x-b.x, a.y-b.y) <= 3f
    private fun resetUnreachable() {
        unreachablePosition = null
        unreachableSeconds = 0.0
        reachedUnreachableThresholds.clear()
    }
    private fun forageCandidates(): List<Map<String, Any?>> =
        foodQueryObjects.filter { it["inActivityRange"] == true && !ignoredForageFoods.containsKey(it["object"]) }
    private fun abandonConfiguredForage() {
        val identity = configuredForageTarget ?: return
        foodQueryObjects.firstOrNull { it["object"] === identity }?.let {
            ignoredForageFoods[identity] = foodPosition(it)
        }
        clearConfiguredForage()
        configuredFoodAvailable = forageCandidates().isNotEmpty()
    }
    private fun updateUnreachable(dt: Float) {
        val identity = configuredForageTarget
        val target = foodQueryObjects.firstOrNull { it["object"] === identity }
        if (identity == null || target == null || target["held"] == true || !isForageNavigationDriving() ||
            forageRemainingDistance > 0.5f ||
            displayRect().contains((target["x"] as Number).toFloat(), (target["y"] as Number).toFloat())) {
            resetUnreachable()
            return
        }
        val position = foodPosition(target)
        if (unreachablePosition?.let { sameFoodPosition(it, position) } != true) {
            resetUnreachable()
            unreachablePosition = position
            return
        }
        // A reaction that does not abandon the target must not reset the
        // elapsed interval or repeat an already delivered threshold.
        unreachableSeconds += dt.coerceIn(0f, 0.25f).toDouble()
        if (imageManager.isPlayingForced()) return
        for (seconds in unreachableThresholds.sorted()) {
            if (unreachableSeconds >= seconds && reachedUnreachableThresholds.add(seconds)) {
                dispatchFunctionEvent("food.unreachable", mapOf("seconds" to seconds, "food" to target,
                    "food.name" to target["name"], "food.ownerName" to target["ownerName"])+FoodArt.facts(target))
                if (configuredForageTarget !== identity || imageManager.isPlayingForced()) break
            }
        }
    }
    internal fun clearConfiguredForage() {
        resetUnreachable()
        forageLeapApproved=false
        if (physics.inForageTracking) {
            physics.inForageTracking = false
            physics.vx=0f; physics.vy=0f
        }
        configuredForageTarget = null
        forageActive = false
        imageManager.forageActive = false
        imageManager.forageSelected = false
        forageChosenX = Float.NaN; forageChosenY = Float.NaN
    }
    /** One decision per role and food snapshot. Physics/target state does not
     * depend on whether a pack has an animation or is playing a reaction. */
    private fun updateDefaultFoodInteraction(atAnimationBoundary: Boolean = false) {
        val body=displayRect()
        val inside=foodQueryObjects.filter { it["held"]==true && it["inActivityRange"]==true &&
            body.contains((it["x"] as Number).toFloat(), (it["y"] as Number).toFloat()) }
        val entered=inside.filter { it["object"] !in heldFoodInside && !ignoredForageFoods.containsKey(it["object"]) }
        heldFoodInside.clear()
        inside.mapNotNullTo(heldFoodInside) { it["object"] }
        val activeEntry=entered.minByOrNull { (it["distance"] as? Number)?.toDouble() ?: Double.POSITIVE_INFINITY }
            ?.takeIf { automaticForageAllowed() && configuredVisible && movementTarget==null && canTriggerInteraction() }
        if (activeEntry != null) {
            vibrateOnce(15L, 64)
            takeOverEngineReaction()
            imageManager.interruptConfiguredPlayback()
            forageLandingWait=false
        }
        if (hasEngineReaction() || (forageFlight && flying)) return
        val available=configuredVisible && movementTarget==null && canTriggerInteraction()
        if(!available) {
            clearConfiguredForage()
            endFoodLure(false)
            return
        }
        val automatic=automaticForageAllowed()
        if(automatic) {
            endFoodLure(false)
            val candidates=forageCandidates()
            val previousTarget=configuredForageTarget
            if (activeEntry == null && previousTarget != null && candidates.none { it["object"] === previousTarget }) {
                clearConfiguredForage()
                dispatchFunctionEvent("food.lureLost")
                return
            }
            val boundary=atAnimationBoundary || imageManager.needsConfiguredSelection()
            if(boundary) forageLandingWait=false
            if(forageLandingWait) return
            val current=candidates.firstOrNull { it["object"]===configuredForageTarget }
            val manual=candidates.filter { it["held"]==true }.minByOrNull { (it["routeDistance"] as? Number)?.toDouble() ?: Double.POSITIVE_INFINITY }
            val target=activeEntry ?: (if (current?.get("held")==true) current else manual ?: current)
                ?: if (atAnimationBoundary || imageManager.needsConfiguredSelection()) {
                    candidates.minByOrNull { (it["routeDistance"] as? Number)?.toDouble() ?: Double.POSITIVE_INFINITY }
                } else null
            if(target==null) { clearConfiguredForage(); return }
            val started=configuredForageTarget!==target["object"] || !forageActive
            if(started || activeEntry != null) {
                resetUnreachable()
                forageLeapApproved = kotlin.random.Random.nextFloat() < forageLeapProbability
            }
            configuredForageTarget=target["object"]
            setForage(true,(target["x"] as Number).toFloat(),(target["y"] as Number).toFloat())
            imageManager.forageSelected=true
            if(started || activeEntry != null) {
                if(activeEntry == null && manual != null && target["held"]==true) imageManager.interruptConfiguredPlayback()
                dispatchFunctionEvent("food.forageStarted")
            }
            if (foragePathSetting == "track") {
                if (physics.isClimbing) restoreBaseGravity()
                physics.inForageTracking = true
            } else if (physics.inForageTracking) {
                physics.inForageTracking = false
                physics.vx=0f; physics.vy=0f
            }
            if (activeEntry == null && forageLeapApproved && tryForageLeap(target)) {
                forageLeapApproved=false
                dispatchFunctionEvent("state.scan")
            }
            if (activeEntry != null && imageManager.needsConfiguredSelection()) dispatchFunctionEvent("animation.selection")
            return
        }
        forageLandingWait=false
        clearConfiguredForage()
        val held=foodQueryObjects.filter { it["held"]==true }
        val previousTarget=configuredLureTarget
        if (previousTarget != null && held.none { it["object"] === previousTarget }) {
            configuredLureSnap?.let { finishFoodLure(it) }
            return
        }
        val target=held.minByOrNull { (it["distance"] as? Number)?.toDouble() ?: Double.POSITIVE_INFINITY }
        if(target==null) {
            configuredLureSnap?.let { finishFoodLure(it) }
            return
        }
        val started=configuredLureSnap==null || configuredLureSnap!=physics.isSnapped
        configuredLureTarget=target["object"]
        configuredLureSnap=physics.isSnapped
        faceFoodLure((target["relativeX"] as Number).toFloat(),(target["relativeY"] as Number).toFloat())
        if(started) dispatchFunctionEvent("food.lureStarted")
    }
    private var roleQueryObjects: List<Map<String, Any?>> = emptyList()
    internal var configuredRoleName = ""
    internal var configuredPackName = ""
    private data class ProximityRange(val unit: String, val distance: Double)
    private var proximityRanges = emptySet<ProximityRange>()
    private val proximityInside = mutableMapOf<Any, MutableSet<ProximityRange>>()
    private val previousRoleFacts = mutableMapOf<Any, Map<String,Any?>>()
    private var movementTarget: Any? = null
    private var movementPosition: Pair<Double,Double>? = null
    private var lastMovementTarget: Map<String,Any?>? = null
    private val positionIdentity=Any()
    private var movementSource = "role"
    private var movementAway = false
    private var movementDistance = 0.5
    private var movementSpeed = 1.0
    private var movementDistanceUnit = "rw"
    private var movementSpeedUnit = "rw/s"
    private var targetMovedThisTick = false
    private var directedLeapPoint: Pair<Float, Float>? = null

    internal fun roleObjectFacts(): Map<String, Any?> = mapOf(
        "object" to this, "source" to "role", "name" to configuredRoleName, "packName" to configuredPackName,
        "scale" to getScale(), "alpha" to (authoredConfig.alpha * 100f), "viewWidth" to getBaseBitmapSize().first,
        "viewHeight" to getBaseBitmapSize().second, "vx" to physics.vx, "vy" to physics.vy, "facing" to if (stateFlip) "left" else "right", "snapped" to physics.isSnapped,
        "dragging" to physics.isDragging, "throwing" to physics.isThrowing,
        "flying" to flying, "climbing" to physics.isClimbing)

    internal fun updateRoleQuery(objects: List<Map<String, Any?>>) { roleQueryObjects = objects }

    private fun configureProximity(authoredRoot: org.json.JSONObject) {
        val root=CompoundConditions.expandedRoot(FunctionSwitches.runtime(authoredRoot))
        val ranges = mutableSetOf<ProximityRange>()
        fun visit(value: Any?) {
            when (value) {
                is org.json.JSONObject -> {
                    value.optJSONObject("proximity")?.takeIf { it.optString("mode") != "inside" }?.let { p ->
                        p.optDouble("distance").takeIf { it.isFinite() && it >= 0.0 }?.let { ranges.add(ProximityRange(p.optString("unit","rw"),it)) }
                    }
                    if (value.optString("event") in setOf("role.nearEntered", "role.nearLeft")) ranges.add(ProximityRange("rw",1.0))
                    value.keys().forEach { visit(value.opt(it)) }
                }
                is org.json.JSONArray -> for (i in 0 until value.length()) visit(value.opt(i))
            }
        }
        visit(root.opt("functions")); visit(root.opt("rules"))
        proximityRanges = ranges
        proximityInside.values.forEach { it.retainAll(ranges) }
    }

    internal fun greetingEnabled()=configuredEngine?.canGreet()==true
    internal fun greetingReady()=configuredVisible && canTriggerInteraction() && !hasEngineReaction() &&
        !imageManager.isPlayingForced() && !forageActive && !isFoodLureAnimation()
    private fun partner(event:String,other:PetView,action:String="",position:String=""){
        val facts=roleQueryObjects.firstOrNull{it["object"]===other} ?: return
        val data=mutableMapOf<String,Any?>("role" to facts,"action" to action,"position" to position)
        facts.forEach { (k,v)->data["role.$k"]=v }
        dispatchFunctionEvent(event,data)
    }
    private fun joined(kind:String)=imageManager.functionConfig?.optJSONObject("functions")?.let { f ->
        f.keys().asSequence().any { val entry=f.optJSONObject(it)
            entry?.optString("invitation")==kind && entry.optBoolean("enabled",true) }
    }==true
    internal fun invite(now:Long){
        if(now<inviteAfter || now<nextCompany || roleQueryObjects.isEmpty())return
        inviteAfter=now+kotlin.random.Random.nextLong(6000,12000)
        if(!greetingReady() || movementTarget!=null || physics.isSnapped ||
            kotlin.random.Random.nextDouble()>=interest("company",0.0))return
        val walk=kotlin.random.Random.nextDouble()<interest("parade",.45)
        val kind=if(walk)"walk" else "meet"
        if(!joined(kind))return
        val others=roleQueryObjects.mapNotNull{ f->
            val v=f["object"] as? PetView ?: return@mapNotNull null
            val gap=(f["distance"] as? Number)?.toDouble() ?: return@mapNotNull null
            v.takeIf{now>=v.nextCompany && v.joined(kind) && v.greetingReady() && !v.physics.isSnapped &&
                v.movementTarget==null && f["inActivityRange"]==true &&
                gap<=minOf(interest("companyRange",3.0),v.interest("companyRange",3.0))}
        }.take(2)
        if(others.isEmpty())return
        val event=if(walk)"role.stroll" else "role.meet"
        fun PetView.rest(){nextCompany=now+(interest("companyRest",30.0)*1000).toLong()}
        rest();partner(event,others.first(),position="lead")
        var leader=this
        for(v in others){
            v.rest();v.partner(event,leader,position="join")
            if(walk)leader=v
        }
    }
    private fun notifyPartners(action:String){
        val now=SystemClock.elapsedRealtime()
        for(f in roleQueryObjects){
            val v=f["object"] as? PetView ?: continue
            if(now<v.nextResponse || !v.greetingReady() || v.movementTarget!=null)continue
            v.nextResponse=now+1300
            v.partner("role.observed",this,action)
        }
    }
    internal fun greet(other:PetView) {
        val facts=roleQueryObjects.firstOrNull { it["object"]===other } ?: return
        val data=mutableMapOf<String,Any?>("pairedGreeting" to true,"role" to facts,"range" to 1.0,"unit" to "rw")
        facts.forEach { (k,v)->data["role.$k"]=v }
        dispatchFunctionEvent("role.nearEntered",data)
    }
    internal fun dispatchRoleProximity() {
        if (!configuredVisible || !usesFunctionEngine) { proximityInside.clear(); previousRoleFacts.clear(); return }
        if (roleQueryObjects.isEmpty() && proximityInside.isEmpty() && previousRoleFacts.isEmpty()) return
        val live = roleQueryObjects.mapNotNull { it["object"] }.toSet()
        fun emit(other: Map<String,Any?>, range: ProximityRange, entering: Boolean) {
            val payload = mutableMapOf<String, Any?>("role" to other, "range" to range.distance, "unit" to range.unit)
            other.forEach { (k,v) -> payload["role.$k"] = v }
            dispatchFunctionEvent(if (entering) "role.nearEntered" else "role.nearLeft", payload)
        }
        for (identity in proximityInside.keys.filter { it !in live }) {
            val old = previousRoleFacts.remove(identity)
            val inside = proximityInside.remove(identity).orEmpty()
            if (old != null) inside.toList().forEach { emit(old,it,false) }
        }
        if (proximityRanges.isEmpty()) return
        for (other in roleQueryObjects.toList()) {
            val identity = other["object"] ?: continue
            previousRoleFacts[identity] = other
            val inside = proximityInside.getOrPut(identity) { mutableSetOf() }
            for (range in proximityRanges.toList()) {
                val distance = (other[if (range.unit == "px") "distancePx" else "distance"] as? Number)?.toDouble() ?: continue
                val wasInside = range in inside
                val hysteresis = if (range.unit == "px") 2.0 else 0.08
                val nowInside = distance <= range.distance + if (wasInside) hysteresis else 0.0
                if (wasInside == nowInside) continue
                if (nowInside) inside.add(range) else inside.remove(range)
                emit(other,range,nowInside)
            }
        }
    }

    private fun liveTarget(raw: Any?): Map<String, Any?>? {
        val obj = raw as? Map<*, *> ?: return null
        val identity = obj["object"] ?: return null
        val list = if (obj["source"] == "role") roleQueryObjects else foodQueryObjects
        return list.firstOrNull { it["object"] === identity }
    }

    private fun faceTarget(dx: Float, dy: Float) {
        val side = if (physics.isClimbing) physics.climbSide else gravityDir
        val forward = if (physics.isSnapped) {
            val angle = Math.toRadians(snapRotation.toDouble())
            kotlin.math.cos(angle).toFloat() to kotlin.math.sin(angle).toFloat()
        } else mapLocalToScreen(1f, 0f, side)
        val projection = dx * forward.first + dy * forward.second
        if (kotlin.math.abs(projection) < 1f) return
        val left = projection < 0f
        when { flying -> flipX = left; physics.isClimbing -> climbFlipX = left; physics.isSnapped -> snapFlipX = left; else -> flipX = left }
    }

    private fun startTargetMovement(raw: Any?, away: Boolean, distance: Double, speed: Double, distanceUnit:String="rw", speedUnit:String="rw/s") {
        val target = liveTarget(raw) ?: return
        if (!configuredVisible || !canTriggerInteraction() || physics.isSnapped || useStaticPool) return
        if (!distance.isFinite() || distance < 0 || !speed.isFinite() || speed <= 0) return
        val id = target["object"] ?: return
        val source = target["source"] as? String ?: "food"
        val boundedSpeed = speed.coerceAtMost(if(speedUnit=="px/s") 10000.0 else 10.0)
        if (movementTarget === id && movementAway == away && movementDistance == distance && movementSpeed == boundedSpeed &&
            movementDistanceUnit==distanceUnit && movementSpeedUnit==speedUnit) return
        clearConfiguredForage()
        if (configuredLureSnap != null) endFoodLure(false)
        takeOverEngineReaction()
        physics.vx = 0f; physics.vy = 0f
        movementPosition=null; lastMovementTarget=target
        movementTarget = id; movementSource = source; movementAway = away
        movementDistance = distance; movementSpeed = boundedSpeed
        movementDistanceUnit=distanceUnit; movementSpeedUnit=speedUnit
    }

    private fun stopTargetMovement() { travelDeadline=0; movementTarget = null; movementPosition=null; lastMovementTarget=null }
    private fun finishTargetMovement(reached:Boolean,target:Map<String,Any?>?) {
        val obj=target ?: lastMovementTarget
        stopTargetMovement()
        dispatchFunctionEvent(if(reached) "movement.targetReached" else "movement.targetLost",mapOf("target" to obj,"target.name" to obj?.get("name"),"target.packName" to obj?.get("packName"),"target.distance" to obj?.get("distance")))
    }
    private fun positionTarget(): Map<String,Any?>? {
        val (rx,ry)=movementPosition ?: return null
        val x=(physics.minX+(physics.maxX-physics.minX)*rx).toFloat()
        val y=(physics.minY+(physics.maxY-physics.minY)*ry).toFloat()
        val dx=x-physics.x; val dy=y-physics.y
        val distance=kotlin.math.hypot(dx.toDouble(),dy.toDouble())/referenceWidth()
        val (ax,ay)=getBaseAnchorScaled()
        return mapOf("object" to positionIdentity,"source" to "position","name" to "指定位置","x" to x,"y" to y,"relativeX" to dx,"relativeY" to dy,"distance" to distance,"gapWidths" to distance,"distancePx" to distance*referenceWidth(),"inActivityRange" to true)
    }
    private fun startPositionMovement(x:Double,y:Double,speed:Double,speedUnit:String="rw/s") {
        if(!configuredVisible || !canTriggerInteraction() || physics.isSnapped || useStaticPool || x !in 0.0..1.0 || y !in 0.0..1.0 || speed<=0 || !speed.isFinite()) return
        val boundedSpeed=speed.coerceAtMost(if(speedUnit=="px/s") 10000.0 else 10.0)
        if(movementSource=="position" && movementPosition==(x to y) && movementTarget===positionIdentity && movementSpeed==boundedSpeed && movementSpeedUnit==speedUnit) return
        takeOverEngineReaction()
        clearConfiguredForage(); if(configuredLureSnap!=null) endFoodLure(false)
        physics.vx=0f; physics.vy=0f
        movementPosition=x to y; movementTarget=positionIdentity; movementSource="position"; movementAway=false; movementDistance=0.025; movementSpeed=boundedSpeed; movementDistanceUnit="rw"; movementSpeedUnit=speedUnit
    }

    // Explicit target travel owns only bounded locomotion, not food consumption or animations.
    private fun updateTargetMovement(dt: Float) {
        targetMovedThisTick = false
        val identity = movementTarget ?: return
        if(travelDeadline>0 && SystemClock.elapsedRealtime()>=travelDeadline){finishTargetMovement(false,null);return}
        val target = if(movementSource=="position") positionTarget() else (if (movementSource == "role") roleQueryObjects else foodQueryObjects).firstOrNull { it["object"] === identity }
        if (target == null || !configuredVisible || !canTriggerInteraction() || physics.isSnapped || useStaticPool || target["inActivityRange"] != true) {
            finishTargetMovement(false,target); return
        }
        lastMovementTarget=target
        val dx = (target["relativeX"] as? Number)?.toFloat() ?: return
        val dy = (target["relativeY"] as? Number)?.toFloat() ?: return
        val distance = (target[if(movementDistanceUnit=="px") "distancePx" else "gapWidths"] as? Number)?.toDouble() ?: return
        val speedPx = if(movementSpeedUnit=="px/s") movementSpeed else referenceWidth()*movementSpeed
        if ((!movementAway && distance <= movementDistance) || (movementAway && distance >= movementDistance)) { finishTargetMovement(true,target); return }
        val side = if (physics.isClimbing) physics.climbSide else gravityDir
        val forward = mapLocalToScreen(1f, 0f, side)
        var projected = dx * forward.first + dy * forward.second
        if (physics.isClimbing && wallClimb) {
            val minX = physics.snapMinX; val maxX = physics.snapMaxX
            val minY = physics.snapMinY; val maxY = physics.snapMaxY
            val w = (maxX - minX).coerceAtLeast(1f); val h = (maxY - minY).coerceAtLeast(1f)
            val (ax, ay) = getBaseAnchorScaled()
            val coord = if (side == 1 || side == 2) physics.y else physics.x
            val from = perimeterArc(side, coord, minX, maxX, minY, maxY, w, h)
            val x = (target["x"] as? Number)?.toFloat() ?: return
            val y = (target["y"] as? Number)?.toFloat() ?: return
            val p = nearestPerimeterPoint(x, y, minX, maxX, minY, maxY)
            val to = perimeterArc(p.first, p.second, minX, maxX, minY, maxY, w, h)
            val perimeter = 2f * (w + h)
            val plus = ((to - from) % perimeter + perimeter) % perimeter
            if (movementAway && kotlin.math.abs(plus - (perimeter - plus)) <= (speedPx * dt).toFloat() * 2f) { finishTargetMovement(false,target); return }
            projected = if (plus <= perimeter - plus) plus else -(perimeter - plus)
        }
        if (kotlin.math.abs(projected) < 0.5f) {
            if (!movementAway) { finishTargetMovement(false,target); return }
            projected = if (stateFlip) -1f else 1f
        }
        val direction = if ((projected < 0f) xor movementAway) -1f else 1f
        val step = (speedPx * dt).toFloat()
        val remaining = (kotlin.math.abs(distance - movementDistance) * (if(movementDistanceUnit=="px") 1f else referenceWidth())).toFloat()
        val amount = minOf(step, remaining.coerceAtLeast(0.5f), if (movementAway) step else kotlin.math.abs(projected))
        val (mx,my) = mapLocalToScreen(amount * direction, 0f, side)
        if (physics.isClimbing) climbFlipX = direction < 0 else flipX = direction < 0
        val oldX = physics.x; val oldY = physics.y
        val nextX = oldX + mx; val nextY = oldY + my
        physics.x = nextX.coerceIn(physics.minX, physics.maxX)
        physics.y = nextY.coerceIn(physics.minY, physics.maxY)
        val hitX = nextX != physics.x; val hitY = nextY != physics.y
        if (physics.isClimbing && wallClimb && climbReachedEnd(side, hitX, hitY)) setClimb(nextWallDir(side, mx to my))
        else if (physics.x == oldX && physics.y == oldY) { finishTargetMovement(false,target); return }
        targetMovedThisTick = true
        onPositionChanged?.invoke(physics.x, physics.y)
    }

    private var foodQueryObjects: List<Map<String, Any?>> = emptyList()
    private val heldFoodInside = mutableSetOf<Any>()
    internal var configuredVisible = true
    internal var configuredFoodAvailable = false
    internal val usesFunctionEngine: Boolean get() = configuredEngine != null
    internal fun updateFoodQuery(objects: List<Map<String, Any?>>) {
        foodQueryObjects = objects
        val iterator = ignoredForageFoods.entries.iterator()
        while (iterator.hasNext()) {
            val ignored = iterator.next()
            val current = objects.firstOrNull { it["object"] === ignored.key }
            if (current == null || !sameFoodPosition(ignored.value, foodPosition(current))) iterator.remove()
        }
        configuredFoodAvailable = forageCandidates().isNotEmpty()
    }
    internal fun forgetFood(identity:Any) {
        foodQueryObjects=foodQueryObjects.filterNot { it["object"]===identity }
        ignoredForageFoods.remove(identity)
        heldFoodInside.remove(identity)
        configuredFoodAvailable=forageCandidates().isNotEmpty()
    }
    internal var configuredFaceFood: ((Float, Float) -> Unit)? = null
    internal var configuredGrowth: ((Float, Float) -> Unit)? = null
    internal var configuredSizeChange: ((String, Float) -> Unit)? = null
    internal var configuredScaleMax: (() -> Float)? = null
    internal fun dispatchFoodConsumed(x: Float, y: Float, growEnabled: Boolean, growFactor: Float, food: Any?, consume: (() -> Unit)?, applyLegacyGrowth: Boolean = true): Boolean {
        if (configuredEngine == null) return false
        val keepTrackingPolicy = physics.inForageTracking || trackingForage() || engineReaction?.keepTrackingPolicy == true
        if (hasEngineReaction()) takeOverEngineReaction()
        val beforePlayback = imageManager.configuredPlaybackSerial
        val beforeTakeover = physicalTakeoverSerial
        stopTargetMovement()
        pendingLeapMode = null
        val identity = (food as? Map<*, *>)?.get("object") ?: food
        val eaten = (foodQueryObjects.firstOrNull { it["object"] === identity }.orEmpty() + (food as? Map<*, *>).orEmpty())
        consume?.invoke()
        identity?.let(::forgetFood)
        endFoodLure(false)
        clearConfiguredForage()
        configuredFaceFood?.invoke(x, y)
        if (applyLegacyGrowth && growEnabled) configuredScaleMax?.invoke()?.let { configuredGrowth?.invoke(growFactor, it) }
        dispatchFunctionEvent("food.consumed", mapOf("food" to eaten.takeIf { it.isNotEmpty() }, "food.name" to eaten["name"], "food.ownerName" to eaten["ownerName"], "relativeX" to x, "relativeY" to y, "foodOwner.config.feedGrowEnabled" to growEnabled, "foodOwner.config.feedGrowFactor" to growFactor)+FoodArt.facts(eaten))
        // No effective reaction animation means no completion wait. A physical
        // action executed by that same event already owns the new state.
        if (imageManager.configuredPlaybackSerial != beforePlayback &&
            physicalTakeoverSerial == beforeTakeover && canTriggerInteraction() &&
            !imageManager.needsConfiguredSelection()) {
            engineReaction = EngineReaction(keepTrackingPolicy)
            physics.vx = 0f; physics.vy = 0f
            imageManager.observeConfiguredChainEnd(::finishEngineReaction)
        }
        return true
    }
    private val automation = RoleAutomation { event, payload -> dispatchFunctionEvent(event,payload) }
    internal fun updateAuthoredEnvironment(values: Map<String,Any?>) { automation.updateEnvironment(values) }
    internal var onAuthoredCommand: ((String) -> Unit)? = null
    private var appearedAt = SystemClock.elapsedRealtime()
    private var lastInteractionAt = appearedAt
    private var climbedPreviously = false
    private fun currentTargetObject(): Map<String,Any?>? = if(movementSource=="position") positionTarget() else movementTarget?.let { id -> (if (movementSource=="role") roleQueryObjects else foodQueryObjects).firstOrNull { it["object"] === id } }
    internal var authoredConfig = PetConfigData()
    internal var onAuthoredSetting: ((String,String,Any?,Set<String>) -> Unit)? = null
    private fun changeAuthoredSize(operation: String, action: org.json.JSONObject, context: FunctionContext) {
        val chain = (context.payload["_settingChain"] as? Set<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
        onAuthoredSetting?.invoke("scale",operation,context.value(action.opt("value")),chain)
    }
    internal fun dispatchFunctionEvent(event: String, payload: Map<String, Any?> = emptyMap()) {
        configuredEngine?.dispatch(event, payload)
        when(event){
            "food.consumed"->{
                fullUntil=SystemClock.elapsedRealtime()+(interest("satiety",0.0)*1000).toLong()
                notifyPartners(event)
            }
            "input.dragStart","physics.rollEntered","physics.leapLanded","physics.throwEnded","input.tap"->notifyPartners(event)
        }
    }

    internal fun executeTargetActions(event: String, payload: Map<String, Any?>, actions: org.json.JSONArray, sameMaterial: Boolean) {
        configuredEngine?.executeActions(event, payload, actions, sameMaterial)
    }

    private fun installFunctionEngine() {
        configuredInitialized = false
        ignoredForageFoods.clear(); resetUnreachable()
        configuredFoodAvailable = forageCandidates().isNotEmpty()
        automation.reset(); appearedAt=SystemClock.elapsedRealtime(); lastInteractionAt=appearedAt
        proximityRanges = emptySet(); proximityInside.clear(); previousRoleFacts.clear(); stopTargetMovement()
        configuredEngine = imageManager.functionConfig?.let { root ->
            configureProximity(root); configureGestures(root)
            val registry = EngineRegistry()
            registry.event("role.instanceCreated"); registry.event("config.changed")
            registry.event("input.clicks")
            registry.event("input.tap")
            registry.event("role.observed");registry.event("role.meet");registry.event("role.stroll")
            registry.event("input.holdReached")
            registry.event("input.holdReleased")
            registry.event("time.minute")
            registry.event("time.dateChanged")
            registry.event("timer.ended")
            registry.event("environment.appEntered")
            registry.event("environment.appLeft")
            registry.event("environment.appChanged")
            registry.event("environment.keyboardShown")
            registry.event("environment.keyboardHidden")
            registry.event("environment.orientationChanged")
            registry.event("environment.screenOn")
            registry.event("environment.screenOff")
            registry.event("environment.chargingStarted")
            registry.event("environment.chargingStopped")
            registry.event("environment.batteryChanged")
            registry.event("physics.edgeEntered"); registry.event("physics.edgeLeft")
            registry.event("physics.snapExited")
            registry.event("physics.climbStarted")
            registry.event("physics.climbEnded")
            registry.event("movement.targetReached")
            registry.event("movement.targetLost")
            automation.bind(registry)
            registry.variable("self.pressed") { pressing && !dragging }
            registry.variable("self.holdSeconds") { if (pressing && !dragging) (SystemClock.uptimeMillis()-pressStarted)/1000.0 else 0.0 }
            registry.variable("self.sinceInteraction") { (SystemClock.elapsedRealtime()-lastInteractionAt)/1000.0 }
            registry.variable("self.sinceAppeared") { (SystemClock.elapsedRealtime()-appearedAt)/1000.0 }
            registry.variable("self.x") { physics.x }
            registry.variable("self.y") { physics.y }
            registry.variable("self.xRatio") { ((physics.x-physics.minX)/(physics.maxX-physics.minX).coerceAtLeast(1f)).coerceIn(0f,1f) }
            registry.variable("self.yRatio") { ((physics.y-physics.minY)/(physics.maxY-physics.minY).coerceAtLeast(1f)).coerceIn(0f,1f) }
            registry.variable("self.facing") { if (stateFlip) "left" else "right" }
            registry.variable("self.snapSide") { if (physics.isSnapped) physics.snapSide else null }
            registry.variable("self.climbSide") { if (physics.isClimbing) physics.climbSide else null }
            registry.variable("self.gravitySide") { gravityDir }
            registry.variable("self.edgeLeftPx") { physics.x-physics.minX }
            registry.variable("self.edgeRightPx") { physics.maxX-physics.x }
            registry.variable("self.edgeTopPx") { physics.y-physics.minY }
            registry.variable("self.edgeBottomPx") { physics.maxY-physics.y }
            registry.variable("self.edgeLeft") { (physics.x-physics.minX)/referenceWidth() }
            registry.variable("self.edgeRight") { (physics.maxX-physics.x)/referenceWidth() }
            registry.variable("self.edgeTop") { (physics.y-physics.minY)/referenceWidth() }
            registry.variable("self.edgeBottom") { (physics.maxY-physics.y)/referenceWidth() }
            registry.variable("self.animation") { imageManager.getMode() }
            registry.variable("self.target") { currentTargetObject() }
            registry.variable("self.targetDistance") { currentTargetObject()?.get("distance") }
            registry.variable("self.roleCount") { roleQueryObjects.size }
            registry.variable("self.foodCount") { foodQueryObjects.size }
            registry.action("menu.open") { _,_ -> onAuthoredCommand?.invoke("menu.open") }
            registry.action("role.freeze") { _,_ -> onAuthoredCommand?.invoke("role.freeze") }
            registry.action("role.returnHome") { _,c -> if(c.event!="role.reset") onAuthoredCommand?.invoke("role.returnHome") }
            registry.action("food.create") { _,_ -> onAuthoredCommand?.invoke("food.create") }
            registry.action("movement.position") { a,c ->
                val x=c.number(a.opt("xRatio")) ?: return@action; val y=c.number(a.opt("yRatio")) ?: return@action
                startPositionMovement(x,y,c.number(a.opt("speed")) ?: 1.0,a.optString("speedUnit","rw/s"))
            }
            registry.action("movement.stop") { _,_ -> takeOverEngineReaction(); stopTargetMovement(); clearConfiguredForage(); if(canTriggerInteraction()) { physics.vx=0f; physics.vy=0f } }
            RoleSettingCapabilities.bindReads(registry) { authoredConfig }
            registry.action("config.set") { a,c ->
                val chain = (c.payload["_settingChain"] as? Set<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
                onAuthoredSetting?.invoke(a.optString("setting"), a.optString("operation","set"), c.value(a.opt("value")), chain)
            }
            registry.event("role.nearEntered"); registry.event("role.nearLeft")
            registry.bindRoleQuery { roleQueryObjects }
            registry.variable("self.name") { configuredRoleName }
            registry.variable("self.packName") { configuredPackName }
            registry.variable("self.targetMoving") { movementTarget != null }
            registry.action("facing.target") { a, c ->
                val t = liveTarget(c.value(a.opt("target"))) ?: return@action
                faceTarget((t["relativeX"] as Number).toFloat(), (t["relativeY"] as Number).toFloat())
            }
            registry.action("movement.approach") { a,c ->
                val limit=a.optLong("durationMs",0).coerceIn(0,60000)
                travelDeadline=if(limit>0)SystemClock.elapsedRealtime()+limit else 0
                startTargetMovement(c.value(a.opt("target")), false, c.number(a.opt("distance")) ?: 0.5, c.number(a.opt("speed")) ?: 1.0,a.optString("distanceUnit","rw"),a.optString("speedUnit","rw/s")) }
            registry.action("movement.retreat") { a,c -> startTargetMovement(c.value(a.opt("target")), true, c.number(a.opt("distance")) ?: 2.0, c.number(a.opt("speed")) ?: 1.0,a.optString("distanceUnit","rw"),a.optString("speedUnit","rw/s")) }
            registry.action("movement.targetStop") { _,_ -> stopTargetMovement() }
            registry.action("physics.leapTo") { a,c ->
                val t = liveTarget(c.value(a.opt("target"))) ?: return@action
                if (t["inActivityRange"] == true && canStartLeap()) {
                    stopTargetMovement()
                    startLeapFlight("", (t["x"] as Number).toFloat() to (t["y"] as Number).toFloat())
                }
            }
            registry.event("input.doubleTap")
            registry.event("menu.actionSelected")
            registry.event("input.dragStart")
            registry.action("physics.detach") { _, _ -> takeOverEngineReaction(); detachForDrag() }
            registry.action("physics.climbExit") { _, _ -> takeOverEngineReaction(); restoreBaseGravity() }
            registry.action("physics.leapStop") { _, _ -> stopLeapFlightToIdle() }
            registry.action("movement.forageStop") { _, _ -> clearConfiguredForage() }
            registry.action("movement.drag") { a, _ ->
                if (a.optBoolean("enabled")) {
                    if (!physics.isDragging) beginPhysicalDrag()
                } else physics.isDragging = false
            }
            registry.event("state.scan")
            registry.event("animation.selection")
            registry.event("physics.rollEntered")
            registry.event("role.initialized")
            registry.event("role.reset")
            registry.event("state.resume")
            registry.event("config.movementChanged")
            registry.event("food.consumed")
            registry.event(FoodLifecycle.EATEN)
            registry.action("food.consume") { a, c ->
                val target = c.value(a.opt("target"))
                val targetId = (target as? Map<*, *>)?.get("object") ?: target
                val foodId = (c.payload["food"] as? Map<*, *>)?.get("object") ?: c.payload["food"]
                if (targetId != null && targetId === foodId) {
                    (c.payload["consume"] as? Function0<*>)?.invoke()
                    endFoodLure(false)
                    clearConfiguredForage()
                    runtimeVariables.values.entries.forEach { entry ->
                        if ((entry.value as? RuntimeVariableStore.ObjectRef)?.identity === foodId) entry.setValue(null)
                    }
                }
            }
            registry.variable("self.scale") { getScale() }
            registry.variable("self.climbing") { physics.isClimbing }
            registry.variable("self.vy") { physics.vy }
            registry.variable("self.speed") { kotlin.math.hypot(physics.vx.toDouble(), physics.vy.toDouble()) }
            registry.action("size.subtract") { a, c -> changeAuthoredSize("subtract",a,c) }
            registry.action("size.set") { a, c -> changeAuthoredSize("set",a,c) }
            registry.action("size.reset") { a, c -> changeAuthoredSize("reset",a,c) }
            registry.action("facing.reverse") { _, _ ->
                when { flying -> flipX = !flipX; physics.isClimbing -> climbFlipX = !climbFlipX; physics.isSnapped -> snapFlipX = !snapFlipX; else -> flipX = !flipX }
            }
            registry.variable("self.bounds.scaleMax") { configuredScaleMax?.invoke() }
            registry.action("size.add") { a, c -> changeAuthoredSize("add",a,c) }
            registry.action("size.multiply") { a, c -> changeAuthoredSize("multiply",a,c) }
            registry.action("facing.set") { a, _ ->
                val left = when (a.optString("direction")) { "left" -> true; "right" -> false; else -> return@action }
                when { flying -> flipX = left; physics.isClimbing -> climbFlipX = left; physics.isSnapped -> snapFlipX = left; else -> flipX = left }
            }
            registry.event("food.lureLost")
            registry.event("food.forageRequested")
            registry.event("food.forageStarted")
            registry.event("food.unreachable")
            registry.action("food.forageAbandon") { _, c ->
                val eventFood = c.payload["food"] as? Map<*, *>
                if (c.event != "food.unreachable" || eventFood?.get("object") === configuredForageTarget)
                    abandonConfiguredForage()
            }
            registry.event("food.lureStarted")
            registry.event("physics.leapStarted")
            registry.variable("self.visible") { configuredVisible }
            registry.bindFoodQuery { foodQueryObjects }
            registry.action("food.lure.start") { a, c ->
                val raw = c.value(a.opt("target")) as? Map<*, *> ?: return@action
                val target = foodQueryObjects.firstOrNull { it["object"] === raw["object"] && it["held"]==true }
                if (target?.get("object") != null && canTriggerInteraction() && configuredVisible) {
                    val changed=configuredLureSnap==null || configuredLureSnap!=physics.isSnapped
                    stopTargetMovement()
                    clearConfiguredForage()
                    configuredLureTarget = target["object"]
                    configuredLureSnap = physics.isSnapped
                    imageManager.forageSelected = false
                    pendingLeapMode = null
                    val x = (target["relativeX"] as? Number)?.toFloat()
                    val y = (target["relativeY"] as? Number)?.toFloat()
                    if (x != null && y != null) faceFoodLure(x, y)
                    if(changed) dispatchFunctionEvent("food.lureStarted")
                }
            }
            registry.action("movement.forage") { a, c ->
                val raw = c.value(a.opt("target")) as? Map<*, *> ?: return@action
                val target = forageCandidates().firstOrNull { it["object"] === raw["object"] }
                val x = (target?.get("x") as? Number)?.toFloat()
                val y = (target?.get("y") as? Number)?.toFloat()
                if (x != null && y != null && target?.get("object") != null && target["source"] == "food" && canTriggerInteraction() && !physics.isSnapped && automaticForageAllowed()) {
                    takeOverEngineReaction()
                    val changed=configuredForageTarget!==target["object"] || !forageActive
                    if(changed) resetUnreachable()
                    stopTargetMovement()
                    endFoodLure(false)
                    configuredForageTarget = target["object"]
                    setForage(true,x,y)
                    imageManager.forageSelected = true
                    if(changed) dispatchFunctionEvent("food.forageStarted")
                }
            }
            registry.variable("self.relativeVx") { physics.vx.toDouble() / referenceWidth() }
            registry.variable("self.relativeVy") { physics.vy.toDouble() / referenceWidth() }
            registry.variable("self.viewHeight") { getBaseBitmapSize().second }
            registry.variable("self.idle") { canTriggerInteraction() && !physics.isSnapped && configuredLureSnap == null && !(forageActive && imageManager.forageSelected) }
            registry.variable("self.interactionReady") { canTriggerInteraction() }
            registry.variable("self.snapIdle") { canTriggerInteraction() && physics.isSnapped && configuredLureSnap == null }
            registry.variable("self.config.forageEnabled") { autoForage && !isAutoForageSuppressed() && !useStaticPool }
            registry.variable("self.foragePath") { foragePathSetting }
            registry.variable("self.vx") { physics.vx }
            registry.variable("self.viewWidth") { getBaseBitmapSize().first }
            registry.variable("self.foodLureActive") { configuredLureSnap != null }
            registry.variable("self.forageTravelActive") { forageActive && imageManager.forageSelected && !flying }
            registry.variable("self.forageAvailable") { configuredFoodAvailable }
            registry.action("physics.leap") { a, _ ->
                if(canStartLeap()) {
                    val target=a.optString("target")
                    if(target=="randomOtherWall") startLeapFlight("")
                    else mapOf("bottom" to 0,"left" to 1,"right" to 2,"top" to 3)[target]?.let { startLeapFlight("",requestedWall=it) }
                }
            }
            registry.action("food.lure.stop") { a, _ -> endFoodLure(a.optBoolean("resume", true)) }
            registry.action("facing.food") { a, c ->
                val x = c.number(a.opt("x"))?.toFloat()
                val y = c.number(a.opt("y"))?.toFloat()
                if (x != null && y != null) configuredFaceFood?.invoke(x, y)
            }
            registry.event("input.dragEnd")
            registry.event("physics.throwEnded")
            registry.event("physics.bounce")
            registry.event("physics.snapEntered")
            registry.event("physics.leapLanded")
            registry.variable("self.snapped") { physics.isSnapped }
            registry.variable("self.dragging") { physics.isDragging }
            registry.variable("self.throwing") { physics.isThrowing }
            registry.variable("self.flying") { flying }
            registry.isPresentationProtected = imageManager::isPlayingForced
            registry.isEngineReactionActive = ::hasEngineReaction
            registry.playIdle = { modes,definition,mood ->
                imageManager.playIdle(modes,definition,mood,physics.isClimbing)
            }
            registry.animationSerial = { imageManager.configuredPlaybackSerial }
            registry.releaseAnimation = imageManager::releaseConfiguredPresentation
            registry.releaseThinking = {
                onThinkingQueueReset?.invoke()
                val off=ThinkingConfig(policy="off")
                imageManager.setIndependentThinking(off)
                onThinkingModeEntered?.invoke(off,imageManager.currentThinkingConfig().second)
            }
            registry.action("animation.set") { a,c ->
                val meal=(c.payload["food"] as? Map<*,*>)?.get("_meal") as? MealLook
                if(c.event==FoodLifecycle.EATEN && meal!=null && imageManager.playingMeal(meal))
                    imageManager.appendConfiguredMode(EngineRegistry.animationModes(a,c),a.optBoolean("interrupt"),a.optBoolean("avoidCurrent"))
                else imageManager.playConfiguredMode(EngineRegistry.animationModes(a,c),a.optBoolean("interrupt"),a.optBoolean("avoidCurrent"),meal)
            }
            registry.appendAnimation = imageManager::appendConfiguredMode
            registry.appendThinking = { a -> onThinkingQueued?.invoke(PackThinking.config(a, "cycle")) }
            registry.action("thinking.set") { a, _ ->
                onThinkingQueueReset?.invoke()
                imageManager.setIndependentThinking(PackThinking.config(a, "cycle"))
                val (thinking, texts) = imageManager.currentThinkingConfig()
                onThinkingModeEntered?.invoke(thinking, texts)
            }
            // FunctionEngine owns the lifetime of these state restrictions.
            registry.action("food.forageSuppress") { _, _ -> }
            registry.action("food.refreshSuppress") { _, _ -> }
            registry.action("physics.attach") { a, c ->
                val requested = c.number(a.opt("side"))?.toInt() ?: return@action
                attachToEdge(requested)
            }
            registry.action("physics.throw") { a, c ->
                val vx = c.number(a.opt("vx"))
                val vy = c.number(a.opt("vy"))
                val coefficient = if(a.has("coefficient")) c.number(a.opt("coefficient")) else 1.0
                if (vx != null && vy != null && coefficient != null && physics.throwEnabled && !useStaticPool && !physics.isDragging && !physics.isSnapped && !flying) {
                    startPhysicalThrow(vx.toFloat(), vy.toFloat(), coefficient.toFloat())
                }
            }
            registry.action("physics.roll") { _, _ -> enterTiltRoll(force = true) }
            registry.action("animation.reselect") { _, c -> if(c.event!="animation.selection") {
                takeOverEngineReaction()
                dispatchFunctionEvent("animation.selection")
            } }
            registry.action("velocity.set") { a, c ->
                stopTargetMovement()
                val x = c.number(a.opt("x"))?.toFloat()?.takeIf { it.isFinite() } ?: return@action
                val y = c.number(a.opt("y"))?.toFloat()?.takeIf { it.isFinite() } ?: return@action
                takeOverEngineReaction()
                physics.vx = x; physics.vy = y
            }
            registry.action("physics.climb") { a, c ->
                c.number(a.opt("side"))?.toInt()?.takeIf { it in 0..3 }?.let {
                    takeOverEngineReaction()
                    setClimb(it)
                }
            }
            registry.action("facing.randomize") { _, _ ->
                val left = kotlin.random.Random.nextBoolean()
                when { flying -> flipX = left; physics.isClimbing -> climbFlipX = left; physics.isSnapped -> snapFlipX = left; else -> flipX = left }
            }
            registry.action("vibration.play") { a, c ->
                val duration = if (a.has("duration")) c.number(a.opt("duration")) ?: return@action else 30.0
                vibrateOnce(duration.toLong().coerceIn(1L, 1000L))
            }
            registry.action("vibration.bounce") { a, c ->
                c.number(a.opt("speed"))?.let { vibrateBounce(it.toFloat()) }
            }
            FunctionEngine(root, registry, variableStore = runtimeVariables)
        }
        imageManager.onConfiguredSelection = if (configuredEngine == null) null else ({
            val before = imageManager.configuredPlaybackSerial
            updateDefaultFoodInteraction(atAnimationBoundary = true)
            if (imageManager.configuredPlaybackSerial == before) {
                if (movementTarget == null && canStartLeap() && !(automaticForageAllowed() && configuredFoodAvailable) && kotlin.random.Random.nextFloat() < leapProbability) startLeapFlight("")
                else dispatchFunctionEvent("animation.selection")
            }
            imageManager.configuredPlaybackSerial != before
        })
        imageManager.onConfiguredLoopBoundary = if (configuredEngine == null) null else ({
            if ((configuredForageTarget == null || (foragePathSetting=="edge" && forageLeapEnabled && wallClimb)) &&
                automaticForageAllowed() && movementTarget == null && canTriggerInteraction() && configuredFoodAvailable) {
                val before = imageManager.configuredPlaybackSerial
                val previousTarget=configuredForageTarget
                updateDefaultFoodInteraction(atAnimationBoundary = true)
                if (configuredForageTarget != null && imageManager.configuredPlaybackSerial == before &&
                    (previousTarget==null || flying || imageManager.needsConfiguredSelection()))
                    dispatchFunctionEvent("animation.selection")
                imageManager.configuredPlaybackSerial != before
            } else false
        })
    }

    private var currentBitmap: Bitmap? = null
    // Snapshot frame-local source correction together with its bitmap and anchor.

    // ===== v1.01 契约：对外只暴露【功能寻址】，不暴露具体模式名，也不暴露内部 manager =====

    /** 按功能路径取该功能的模式名；素材包未提供该功能时返回 null（调用方应跳过，勿发空 setMode）。 */
    fun modeOf(vararg path: String): String? = imageManager.modeOf(*path)
    fun hasFunction(vararg path: String): Boolean = imageManager.leavesOf(*path).isNotEmpty()

    /** 当前帧锚点【快照】：在 syncCurrentBitmap() 中与 currentBitmap 同一次、同帧写入，
     *  是“显示位图”与“定位锚点”的唯一真相源。之后所有位置计算只读它，不再回头 currentAnchor() 实时读，
     *  杜绝“显示切到帧 N+1、位置还在用帧 N 锚点”的异步错位（动作与位置不适配）。 */
    private var currentFrameAnchor: Pair<Int, Int>? = null
    // 上次已发出位置的锚点值：仅当锚点真正变化时才重发浮窗位置（避免每帧无谓 updateViewLayout）。


    // 用于检测“帧锚点偏移/重力方向”是否变化以触发边界重算：吸附拉出后 SNAP_HEAD 旋转帧切到 SIT/ROLL 0°
    // 帧时 anchorOff 剧变，旧边界盒不再适用 → 触发 onBoundsMaybeDirty 重算并钳制，脚回到界内。



    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    // 触摸拖动状态
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var dragging = false
    private var movedDuringPress = false
    // 本次手势的 DOWN 是否命中（像素点）并被消费。透明起点（红框）时为 false，
    // 用于守卫 MOVE/UP：只有命中起点的手势才允许进入拖拽/提起，避免透明区误拖动导致位置跳变。
    private var hitDownConsumed = false
    // 长按手势状态：
    // - pressing：手指按下中（尚未判定为拖拽或长按）
    // - longPressTriggered：已达长按阈值且未明显移动 -> 候选打开菜单（已振动）
    // - longPressConsumed：本次按下已处理过长按（防重复）
    private var pressing = false
    private var longPressTriggered = false
    private var longPressConsumed = false
    private var pressStarted = 0L
    private var tapCount = 0
    private var maxTapCount = 2
    private val holdThresholds = linkedSetOf<Double>()
    private var longReleaseThreshold = 0.5
    private val watchedEdges=linkedSetOf<Triple<String,Double,String>>()
    private val edgeStates=mutableMapOf<Triple<String,Double,String>,Boolean>()
    private fun pollEdges() {
        if (watchedEdges.isEmpty()) return
        val distances=mapOf("left" to (physics.x-physics.minX),"right" to (physics.maxX-physics.x),"top" to (physics.y-physics.minY),"bottom" to (physics.maxY-physics.y))
        watchedEdges.toList().forEach { key ->
            val px=distances[key.first]?.toDouble() ?: return@forEach
            val distance=if(key.third=="px") px else px/referenceWidth()
            val now=distance<=key.second
            val before=edgeStates.put(key,now)
            if(before!=null && before!=now) dispatchFunctionEvent(if(now) "physics.edgeEntered" else "physics.edgeLeft",mapOf("edge" to key.first,"threshold" to key.second,"unit" to key.third))
        }
    }
    private val holdCallbacks = mutableListOf<Runnable>()
    private val finishTaps = Runnable { flushTaps() }
    private fun flushTaps() {
        removeCallbacks(finishTaps)
        val count=tapCount; tapCount=0
        if(count>0) dispatchFunctionEvent("input.clicks",mapOf("count" to count))
    }
    private fun clearHold() { holdCallbacks.forEach { removeCallbacks(it) }; holdCallbacks.clear() }
    private fun cancelTapSequence() { removeCallbacks(finishTaps); tapCount=0 }
    private fun beginAuthoredPress() {
        pressStarted=SystemClock.uptimeMillis(); lastInteractionAt=SystemClock.elapsedRealtime()
        removeCallbacks(finishTaps); clearHold()
        holdThresholds.forEach { seconds ->
            val task=Runnable {
                if(pressing && !dragging) { cancelTapSequence(); dispatchFunctionEvent("input.holdReached",mapOf("seconds" to seconds)) }
            }
            holdCallbacks.add(task); postDelayed(task,(seconds*1000).toLong())
        }
    }
    private fun endAuthoredPress(cancelled:Boolean) {
        clearHold()
        if(cancelled || dragging) { cancelTapSequence(); return }
        val seconds=(SystemClock.uptimeMillis()-pressStarted).coerceAtLeast(0)/1000.0
        if(seconds>=longReleaseThreshold || holdThresholds.any { seconds>=it }) {
            cancelTapSequence(); dispatchFunctionEvent("input.holdReleased",mapOf("seconds" to seconds))
        } else {
            if(tapCount==0)dispatchFunctionEvent("input.tap")
            tapCount++
            if(tapCount>=maxTapCount) flushTaps() else postDelayed(finishTaps,android.view.ViewConfiguration.getDoubleTapTimeout().toLong())
        }
    }
    private fun configureGestures(authoredRoot: org.json.JSONObject) {
        val root=CompoundConditions.expandedRoot(FunctionSwitches.runtime(authoredRoot))
        val taps=mutableSetOf<Int>(); holdThresholds.clear()
        unreachableThresholds.clear(); resetUnreachable()
        var releaseThreshold: Double? = null
        watchedEdges.clear()
        fun scan(value:Any?) {
            when(value) {
                is org.json.JSONObject -> {
                    if(value.optString("event")=="input.doubleTap") taps.add(2)
                    if(value.optString("event")=="food.unreachable") unreachableThresholds.add(3.0)
                    value.optJSONObject("signal")?.let { signal ->
                        val event=signal.optString("event")
                        if(event=="food.unreachable") {
                            val duration = EngineRegistry.objects(signal.optJSONArray("filters"))
                                .mapNotNull { it.optJSONArray("compare") }
                                .firstOrNull { it.optString(0)=="[event.seconds]" }?.optDouble(2) ?: 3.0
                            if(duration.isFinite() && duration in 0.1..3600.0) unreachableThresholds.add(duration)
                        }
                        if(event in setOf("physics.edgeEntered","physics.edgeLeft")) {
                            val filters=EngineRegistry.objects(signal.optJSONArray("filters")).mapNotNull { it.optJSONArray("compare") }
                            val edge=filters.firstOrNull { it.optString(0)=="[event.edge]" }?.optString(2)
                            val distance=filters.firstOrNull { it.optString(0)=="[event.threshold]" }?.optDouble(2)
                            if(edge!=null && edge in setOf("left","right","top","bottom") && distance!=null && distance.isFinite() && distance>=0) watchedEdges.add(Triple(edge,distance,signal.optString("unit","rw")))
                        }
                        EngineRegistry.objects(signal.optJSONArray("filters")).forEach { filter ->
                            val a=filter.optJSONArray("compare") ?: return@forEach
                            if(event=="input.clicks" && a.optString(0)=="[event.count]") a.optInt(2).takeIf { it in 1..99 }?.let(taps::add)
                            if(event=="input.holdReached" && a.optString(0)=="[event.seconds]") a.optDouble(2).takeIf { it.isFinite() && it in 0.1..60.0 }?.let(holdThresholds::add)
                            if(event=="input.holdReleased" && a.optString(0)=="[event.seconds]") a.optDouble(2).takeIf { it.isFinite() && it in 0.1..60.0 }?.let { releaseThreshold=minOf(releaseThreshold ?: it,it) }
                        }
                    }
                    value.keys().forEach { scan(value.opt(it)) }
                }
                is org.json.JSONArray -> for(i in 0 until value.length()) scan(value.opt(i))
            }
        }
        scan(root.opt("functions")); scan(root.opt("rules"))
        maxTapCount=taps.maxOrNull() ?: 1
        longReleaseThreshold=releaseThreshold ?: 0.5
        edgeStates.keys.retainAll(watchedEdges)
    }
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    // 反弹振动开关（由设置页控制）：开启后边界反弹触发轻微振动，强度随反弹速度变化。
    // 注：Android 标准 Vibrator 不支持方向性振动（硬件无多轴执行器），
    // 故“方位”无法影响实际振动方向，仅以振幅强度近似反弹力度。
    var bounceVibrateEnabled = false

    // 反弹振动最小速度阈值（px/s）：低于此值的贴边微抖不触发振动，避免“已停但持续振”
    private var bounceMinSpeed = 100f

    // 抓取偏移：按下时手指与宠物中心的差值，拖动时保持，避免跳动
    private var grabOffsetX = 0f
    private var grabOffsetY = 0f

    // 抛掷速度计算
    private var lastMoveX = 0f
    private var lastMoveY = 0f
    private var lastMoveTime = 0L

    // 回调
    var onLongPress: (() -> Unit)? = null
    var onDoubleTap: (() -> Unit)? = null
    internal var onThinkingQueued: ((ThinkingConfig) -> Unit)? = null
    internal var onThinkingQueueReset: (() -> Unit)? = null
    var onThinkingModeEntered: ((ThinkingConfig, Map<String, String>) -> Unit)? = null
    fun currentThinkingConfiguration(): Pair<ThinkingConfig, Map<String, String>> =
        imageManager.currentThinkingConfig()
    var onPositionChanged: ((x: Float, y: Float) -> Unit)? = null
    var onDragStateChanged: ((dragging: Boolean) -> Unit)? = null
    // 轻点/长按命中本宠物（非拖拽）回调：用于多宠物置顶，使被压住的宠物下次可被点中
    var onTap: (() -> Unit)? = null
    // 落地（抛掷/拖拽结束触底，进入 JUMP_DOWN 动画那一刻）
    var onLand: (() -> Unit)? = null
    // 拖拽拉出吸附态：残留朝向(rotation/flip/side)归零后通知外部重算活动范围，避免边界沿用吸附态包围盒
    var onSnapExit: (() -> Unit)? = null
    // 帧锚点偏移(anchorOff)或重力方向(gravityDir)变化且非拖拽/非吸附时通知外部重算并钳制边界：
    // 吸附拉出后帧从 SNAP_HEAD(旋转态,172)切到 SIT/ROLL(0°)导致 anchorOff 剧变，旧边界盒不再适用、
    // 脚会被夹到屏幕外；此回调按新帧重算边界并 clamp 窗口，使脚回到界内（拖拽中不触发，避免与抓取冲突）。
    var onBoundsMaybeDirty: (() -> Unit)? = null
    // 输入法（软键盘）显隐：回调当前键盘高度（已扣除导航栏），供外部抬高宠物地面避免遮挡
    var onImeInsetChanged: ((height: Int) -> Unit)? = null
    // 调试边框（两个独立开关）：显示边框=图片窗口黑线+脚锚点十字；控制边框=命中可视化（贴实际控制窗）
    var showImageBorder = false
    var showControlBorder = false
    /**
     * 宠物显示透明度（0..1，1=完全不透明）。
     * 透明度通过 render() 里位图绘制的 paint.alpha 折进（GPU 单次带 alpha 混合），
     * 窗口本身始终 alpha=1（不透明），避免对“每帧移动的显示窗”用 View.setAlpha 触发
     * 合成器每帧重建半透明离屏层导致拖拽卡顿。
     */
    var petAlpha = 1f
    var hitMode: Int = ConfigDefaults.HIT_BOUNDARY // 命中模式：像素/边界/核心(脚底盒)
    var ctrlBoxWidth: Float = ConfigDefaults.CTRL_BOX_WIDTH      // 核心命中区宽（128基数）
    var ctrlBoxHeight: Float = ConfigDefaults.CTRL_BOX_HEIGHT    // 核心命中区高（128基数）
    var ctrlBoxVOffset: Float = ConfigDefaults.CTRL_BOX_VOFFSET  // 核心命中区垂直偏移（128基数）

    // 行走朝向镜像（水平翻转）：朝右走时 true（对齐 PC transform_flag）。
    // 公开：供 PetService 在一次性位移模式（如扒鱼）读取当前面朝方向以设位移初速度。
    var flipX = false

    /**
     * 重力朝向（脚朝向）：0=下(默认) 1=左 2=右 3=上。
     * 非体感模式下由 PetService 根据四边重力开关计算并同步；体感模式保持为下(0)。
     * 渲染时按此朝向绕窗口中心旋转画布，使宠物“脚朝重力方向”站立（含 sit 等静态动作）。
     */
    var gravityDir = 0
        set(value) {
            field = value
            gravityRotation = when (value) {
                1 -> 90f    // 左：脚朝左（屏幕 -x）。Android rotate(90) 顺时针使原下方(+y)指向 -x
                2 -> 270f   // 右：脚朝右（+x）
                3 -> 180f   // 上：脚朝上（-y）
                else -> 0f  // 下：正常
            }
        }
    // 当前渲染旋转角（度，顺时针），由 gravityDir 推导。
    internal var gravityRotation = 0f

    // 吸附态专属旋转角（度，顺时针）：仅 SNAP_HEAD 变体叠加的“脚朝向贴附边”旋转，
    // 不修改全局 gravityDir/gravityRotation，退出吸附即归零，不影响其他状态方向。
    internal var snapRotation = 0f

    // 吸附态专属镜像（水平翻转）：吸附探头时左右/上下随机朝向（不修改全局 flipX）。
    // 仅吸附态渲染时应用，退出吸附即不生效，零状态残留、不污染 普通动画/静置等朝向逻辑。
    private var snapFlipX = false
    private var snapStateEntered = false
    private var staticStateEntered = false
    private val snapPoolPath = listOf("snap", "pool")
    private val rollPath = listOf("touch", "roll")
    private val leapPath = listOf("climb", "leap", "leap")
    private val foragePath = listOf("climb", "forage", "move")
    // Persistent function state, not the animation's Mode ID or its completion event.
    private var foodLurePath: List<String>? = null
    private val normalFoodLurePath = listOf("feed", "lure")
    private val snapFoodLurePath = listOf("snap", "feed", "lure")
    private fun foodLurePath(snapped: Boolean) = if (snapped) snapFoodLurePath else normalFoodLurePath
    // 攀爬态专属旋转角（度，顺时针）：脚朝所攀墙(climbSide)，仅攀爬态渲染时应用，
    // 不修改全局 gravityDir/gravityRotation，退出攀爬即归零，不影响其他状态方向。
    internal var climbRotation = 0f
    // 攀爬态专属镜像（水平翻转）：沿墙行走方向决定，不修改全局 flipX。
    private var climbFlipX = false
    // 本帧【帧驱动位移】（扒鱼等 dx/dy 模式）实际施加的屏幕位移。
    // 这类模式不写 vx/vy（恒为 0），攀岩触界上墙需以此作为“往哪推”的方向凭据。
    private var lastFrameMoveX = 0f
    private var lastFrameMoveY = 0f

    // 当前渲染/锚点/命中盒应使用的统一旋转角与镜像：攀爬态 > 吸附态 > 默认重力态。
    // 把三态选择收敛到一处，避免各处散落的 `if (isSnapped) snapX else gravityX` 漏改。
    private val stateRotation: Float
        get() = when {
            flying -> 0f   // 飞跃：绝对手机方向，永不旋转（脚永远朝底部，不随任何墙/重力朝向变）
            physics.isClimbing -> climbRotation
            physics.isSnapped -> snapRotation
            else -> gravityRotation
        }
    private val stateFlip: Boolean
        get() = when {
            flying -> flipX   // 飞跃镜像：起飞时按【绝对水平方向】设定（目标在右→镜像），不随重力翻转
            physics.isClimbing -> climbFlipX
            physics.isSnapped -> snapFlipX
            else -> flipX
        }

    /** Runtime movement direction; per-frame transformations are already baked into the bitmap. */
    private val renderFlipX: Boolean get() = stateFlip

    // 记录正在生效的拖动条件，避免每帧重新选择动作和重置动画帧。
    private var activeDragFunction: String? = null
    /** Engine-owned along-wall navigation direction, independent of animation identity. */
    private var navigationDirection = 1

    // 方向(0下/1左/2右/3上) -> 渲染旋转角（度，顺时针），与 gravityDir setter 映射一致。
    private fun dirToRotation(dir: Int): Float = when (dir) {
        1 -> 90f
        2 -> 270f
        3 -> 180f
        else -> 0f
    }

    /**
     * 把动画帧的【资源本地】位移 (lx, ly) 映射到屏幕位移 (sx, sy)。
     * 资源本身朝右为 +x（前进）、向下为 +y；重力朝向通过绕窗口中心旋转画布表达，
     * 故位移必须同步旋转，否则出现“图朝左走但位朝右”（顶部重力 rotate180）等错位。
     * 约定与 onDraw 的 canvas.rotate(gravityRotation) 完全一致（顺时针）：
     *   gravityDir=0(下,0°)   -> (lx, ly)
     *   gravityDir=1(左,90°)  -> (-ly, lx)   本地 +x(前进) 旋转后指向屏幕 -y（向上沿墙）
     *   gravityDir=2(右,270°) -> (ly, -lx)   本地 +x 旋转后指向屏幕 +y（向下沿墙）
     *   gravityDir=3(上,180°) -> (-lx, -ly)  本地 +x 旋转后指向屏幕 -x（向左）
     * 调用方负责把 flipX 镜像预算进 lx（镜像即 lx 取反），本函数只做旋转。
     */
    private fun mapLocalToScreen(lx: Float, ly: Float, dir: Int = gravityDir): Pair<Float, Float> {
        return when (dir) {
            1 -> -ly to lx
            2 -> ly to -lx
            3 -> -lx to -ly
            else -> lx to ly
        }
    }

    // 攀岩走壁：撞角时把“当前墙”旋转 90° 到「被撞那面相邻墙」，保持前进沿屏周长循环走。
    // 依据当前墙朝向与撞角前进向量 sv 决定转上哪面墙（朝哪边推就挂哪面墙）。
    private fun nextWallDir(cur: Int, sv: Pair<Float, Float>): Int {
        // 显式区分 >0 / <0 / ==0：旧实现只判 ">0"，分量为 0（如到点停车 lw=0）时会落入 else 选【错目标墙】。
        // 零值时没有任何凭据指向哪面墙，保持【当前墙】最稳妥（由下一帧真实速度继续决定）。
        fun signOf(v: Float): Int = if (v > 0f) 1 else if (v < 0f) -1 else 0
        return when (cur) {
            0, 3 -> when (signOf(sv.first)) {    // 地板/天花板：水平分量决定上左还是右
                1 -> 2
                -1 -> 1
                else -> cur
            }
            1, 2 -> when (signOf(sv.second)) {   // 左/右墙：竖直分量决定上地还是顶
                1 -> 0
                -1 -> 3
                else -> cur
            }
            else -> cur
        }
    }

    /**
     * 把「窗口内本地锚点偏移」(offX, offY) 按指定旋转角（度，顺时针）绕 (cx, cy) 旋转，
     * 得到旋转后真实屏幕偏移。与 onDraw 的 canvas.rotate(deg, cx, cy) 一致（先旋转后镜像）。
     * 不处理 flipX（调用方传入的 off 已含镜像）。默认 0° 时原样返回（避免无谓三角函数）。
     * 默认旋转中心为窗口中心 (w/2, h/2)；ROLL 传入锚点自身 (offX, offY) 作为中心，
     * 使球状对称的 roll 绕脚（锚点）旋转、浮窗不抖，同时锚点用真实值、与其他动作统一。
     */
    /**
     * 二分测试开关：定位「像素级命中失效」是位图问题还是外部链路消费了点击。
     *   - null  : 正常使用像素级判定（isHitOnPet 真实返回值）
     *   - true  : 强制整窗命中（等价于当前"矩形内都可点击"）
     *   - false : 强制整窗不命中（透明/非透明都应穿透，整窗不可拖）
     * 实测：
     *   - 恒 true 与恒 false 行为【不同】 -> isHitOnPet 确实是闸门，问题在其真实返回值（位图/矩阵）
     *   - 恒 false 仍可拖 -> 是外部链路（而非 isHitOnPet）消费了 DOWN，问题在 PetService/窗口层
     * 伴生对象：全局统一，PetService 内所有真实浮窗实例都会遵守。
     */
    companion object {
        @Volatile
        @JvmStatic
        var FORCE_HIT_TEST: Boolean? = null
    }

    /** 当前帧 bitmap（供触摸像素命中判定使用） */
    private fun getFrameBitmap(): Bitmap? = currentBitmap

    /** 绘制/命中共用的渲染状态：强制 onDraw 与 isHitOnPet 在同一帧使用完全相同的参数，
     *  杜绝两者因各自计算绘制矩形/旋转/镜像导致的坐标系错位（整窗误判命中的根因）。 */
    private data class RenderState(
        val bmp: Bitmap,
        val dw: Float, val dh: Float,
        val left: Float, val top: Float,
        val cx: Float, val cy: Float,
        val rotation: Float, val flip: Boolean,
        val scale: Float
    )

    /** 由 currentBitmap + scaleFactor + 当前吸附/朝向状态计算渲染参数。
     *  注意：非吸附态不使用 snapRotation，故这里不读取 snapRotation（旧 onDraw 非吸附态会
     *  顺手写 snapRotation=0f，属于副作用，已移除，避免与命中判定读到不同中间状态）。 */
    private fun computeRenderState(): RenderState? {
        val bmp = currentBitmap ?: return null
        val (w, h) = unrotatedImageSize()
        val (fw, fh) = getBaseBitmapSize()
        val dw = w.toFloat()
        val dh = h.toFloat()
        return RenderState(bmp, dw, dh, (fw - dw) / 2f, (fh - dh) / 2f,
            fw / 2f, fh / 2f, stateRotation, renderFlipX, dw / bmp.width.coerceAtLeast(1))
    }

    /**
     * 判断视图坐标 (vx, vy) 是否落在 pet 当前显示部分（非透明像素）。
     * 使用与 onDraw 完全相同的 RenderState（同一份尺寸/旋转/镜像/缩放参数）构建正向矩阵并求逆，
     * 保证命中坐标系与显示严格一致。透明区域返回 false → onTouchEvent 放行穿透。
     */
    /** 调试可视化：最近一次 DOWN 的命中判定结果（null=未点；true=命中非透明；false=透明穿透） */
    private var lastHitTest: Boolean? = null

    /** 调试可视化：PetView 实际收到的最近一次触摸 action（0=未收到, 0=DOWN,1=MOVE,2=UP） */
    private var lastAction: Int = -1

    // 供 PetStageView 调试层读取的只读通道（控制边框可视化用），不暴露写权限。
    val debugLastHitTest: Boolean? get() = lastHitTest
    val debugLastAction: Int get() = lastAction

    private fun isHitOnPet(vx: Float, vy: Float): Boolean {
        val rs = computeRenderState() ?: return false // 无图时不命中，整窗放行穿透
        val w = rs.bmp.width
        val h = rs.bmp.height
        // 正向矩阵（bitmap像素 -> View坐标）必须严格等于 onDraw 的变换链：
        //   canvas.rotate(R) → canvas.scale(-1,F) → drawBitmap(RectF = T∘S)
        // 即正向 M = R · F · T · S（R/F 绕中心，T=translate(left,top)，S=scale(s)）。
        // post* 为右乘（后调用先作用于点），故按"从右到左"顺序构造：
        //   postScale(s) → postTranslate(left,top) → postScale(-1,F) → postRotate(R)
        val m = Matrix()
        m.postScale(rs.dw / w, rs.dh / h)          // S
        m.postTranslate(rs.left, rs.top)          // T
        if (rs.flip) m.postScale(-1f, 1f, rs.cx, rs.cy)  // F（绕中心）
        if (rs.rotation != 0f) m.postRotate(rs.rotation, rs.cx, rs.cy) // R（绕中心）
        val inv = Matrix()
        if (!m.invert(inv)) return false
        // The input window may still have its previous layout during resize.
        // Map its actual local coordinates into the current logical sprite.
        val (frameW, frameH) = getBaseBitmapSize()
        val pts = floatArrayOf(
            if (width > 0) vx * frameW / width else vx,
            if (height > 0) vy * frameH / height else vy
        )
        inv.mapPoints(pts)
        val px = round(pts[0]).toInt()
        val py = round(pts[1]).toInt()
        if (px < 0 || py < 0 || px >= w || py >= h) {
            return false
        }
        val alpha = rs.bmp.getPixel(px, py).ushr(24)
        val hit = alpha != 0 // alpha != 0 即命中
        lastHitTest = hit
        return hit
    }

    private fun rotateOffsetWith(offX: Float, offY: Float, w: Int, h: Int, deg: Float,
                                 cx: Float = w / 2f, cy: Float = h / 2f): Pair<Float, Float> {
        if (deg == 0f) return offX to offY
        val rx = offX - cx
        val ry = offY - cy
        val rad = Math.toRadians(deg.toDouble())
        val cos = kotlin.math.cos(rad)
        val sin = kotlin.math.sin(rad)
        val nx = rx * cos - ry * sin
        val ny = rx * sin + ry * cos
        return (cx + nx.toFloat()) to (cy + ny.toFloat())
    }

    /**
     * 把「窗口内本地锚点偏移」(offX, offY) 按【重力朝向】绕窗口中心旋转（非吸附态用）。
     * 吸附态应使用 rotateOffsetWith(..., snapRotation)，与 onDraw 的 snapRotation 渲染一致。
     */
    private fun rotateOffset(offX: Float, offY: Float, w: Int, h: Int): Pair<Float, Float> {
        return rotateOffsetWith(offX, offY, w, h, gravityRotation)
    }

    private var scaleFactor = 1.0f
    // 边界计算用的固定基准：取首次初始化时的静止帧尺寸/锚点（与动画帧无关），
    // 保证边界不随 所有动作 每帧尺寸变化而抖动，位置不被反复 clamp。
    private var lastFrameW = 0
    private var lastFrameH = 0
    // 动画帧推进节流：让“位图切帧”与“物理位置刷新”解耦（对齐 error/show）。
    // 位置每帧高频更新，位图按固定间隔推进，避免每帧推进序列造成主线程过载。
    private var flightSampleMs = 0L
    private var needsVisibleFrame = false

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onLongPress(e: MotionEvent) {
            // 仅当按住期间未发生明显移动（不是拖拽）才视为“有效长按候选”。
            // 此时先振动一次提醒，并标记 longPressTriggered；
            // 真正打开菜单延后到 ACTION_UP，若用户中途移开则取消本次打开。
            if (longPressConsumed) return
            if (!dragging && pressing) {
                longPressTriggered = true
                longPressConsumed = true
                vibrateOnce()
            }
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            onDoubleTap?.invoke()
            return true
        }
    })

    /** 长按达到阈值时的一次性振动提示 */
    private fun vibrateOnce(durationMs: Long = 30L, amplitude: Int = VibrationEffect.DEFAULT_AMPLITUDE) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator?.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(durationMs)
        }
    }

    /**
     * 边界反弹振动：强度随反弹速度变化（速度越大，振幅越大、时长略增）。
     * Android 标准 Vibrator 不支持方向性振动，故方位不参与实际触感，仅以振幅近似力度。
     * 防护：低于最小速度阈值或距上次振动不足最小间隔时不触发，避免“已停但持续振”。
     */
    private fun vibrateBounce(speed: Float) {
        // 注：必须用 abs() 取速度绝对值！PetPhysics 传入的 speed 是该轴撞墙前的【带符号】速度：
        //  - 底/右反弹：vy>0 / vx>0（正方向撞墙）
        //  - 顶/左反弹：vy<0 / vx<0（负方向撞墙）
        // 旧代码用 coerceAtLeast(0f)，把左/顶的负速度直接夹成 0，结合 bounceMinSpeed 阈值
        // 导致“左/顶永远不振动”——这才是之前失效的真正根因（与速度大小无关，顶部重力 speed 同样很大）。
        // 修复后取绝对值，四方向速度均正确参与映射。
        val v = abs(speed)
        // 贴边微抖：速度过低不振动，否则静止贴边时每帧重力累积会反复触发“持续振”
        if (v < bounceMinSpeed) return
        // 振幅：10%（轻微）~ 60%（强烈）按速度线性映射（0 -> 10%, 5000 -> 60%）
        val ratio = (v / 5000f).coerceIn(0f, 1f)
        val amplitude = (0.1f + ratio * 0.5f) * 255f
        // 时长：15ms（轻）~ 45ms（重）
        val duration = (15 + ratio * 30).toLong()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val amp = amplitude.toInt().coerceIn(1, 255)
            vibrator?.vibrate(VibrationEffect.createOneShot(duration, amp))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(duration)
        }
    }

    init {
        installFunctionEngine()
        currentBitmap = imageManager.currentBitmap()
        val (fw, fh) = imageManager.currentBitmapSize()
        val (fax, fay) = imageManager.currentAnchor()
        currentFrameAnchor = fax to fay
        lastFrameW = fw
        lastFrameH = fh


        isClickable = true
        isFocusable = true
        // 输入法（软键盘）显隐监听：键盘弹出时把键盘高度回传给外部，用于抬高宠物地面。
        // 浮窗无输入焦点，view 级 ime inset 多数机型为 0，这里仅作为【补充来源】，
        // 主检测在 PetService 用全局 currentWindowMetrics 的 ime inset（跨机型可靠）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setOnApplyWindowInsetsListener { _, insets ->
                val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
                val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                onImeInsetChanged?.invoke(max(0, ime - nav))
                insets
            }
        }
        // 自动动作选择只提供机会：是否飞跃由引擎状态和概率决定。
        imageManager.onAutomaticModeChoice = if (usesFunctionEngine) null else ({ chooseAutomaticLeapMode() })
        // 抛掷结束（触底静止）→ 播放落地蹲下动画，再回常驻静坐（对齐 PC ThrowFallStandFollowMode）
        physics.onThrowEnd = { impactSide ->
            val side = impactSide ?: landingWall()
            imageManager.setActiveStateFunction(null)
            if (wallClimb && side in 0..3 && !useStaticPool) setClimb(side)
            dispatchFunctionEvent("physics.throwEnded", mapOf("landingSide" to side.takeIf { it >= 0 }))
            onLand?.invoke()
        }
        // 非反弹边停靠（非抛掷、非飞行）：落地即按 decideLanding 收口（攀岩/飞跃）。

        // 边界反弹振动：仅当开关开启时触发，振幅随反弹速度强度变化（方位不支持，仅强度近似）。
        physics.onBounce = { side, speed ->
            if (bounceVibrateEnabled) vibrateBounce(speed)
            dispatchFunctionEvent("physics.bounce", mapOf("side" to side, "speed" to speed))
        }
        // 体感翻滚：仅【进入】时切 ROLL（物理层已置 isThrowing 复用抛掷生命周期）。
        // 退出由物理落地自然触发 onThrowEnd(播放 JUMP_DOWN 再回常驻)，此处不处理，
        // 避免速度回落（如抛物线顶点）时半空硬切 SIT 的突兀感。
        physics.onTiltRoll = { r ->
            // PetPhysics has already entered isThrowing before notifying us.
            // Do not let the usual "already throwing" guard suppress the first Roll animation.
            if (r) enterTiltRoll(force = true)
        }
        // Initial facing is chosen on natural movement selection, not by Mode name.
        imageManager.onStandbyMotionChosen = {
            val faceLeft = kotlin.random.Random.nextBoolean()
            if (physics.isClimbing) climbFlipX = faceLeft else flipX = faceLeft
        }
    }

    fun setConfig(scale: Float, gravity: Float, rebound: Float,
                  gTop: Boolean, gBottom: Boolean, gLeft: Boolean, gRight: Boolean,
                  rTop: Boolean, rBottom: Boolean, rLeft: Boolean, rRight: Boolean,
                  gravityEnabled: Boolean = true, maxSpeed: Float = 2000f,
                  throwEnabled: Boolean = true, throwCoeff: Float = 1f) {
        physics.gravity = gravity
        physics.reboundRatio = rebound
        physics.gravityTop = gTop
        physics.gravityBottom = gBottom
        physics.gravityLeft = gLeft
        physics.gravityRight = gRight
        physics.reboundTop = rTop
        physics.reboundBottom = rBottom
        physics.reboundLeft = rLeft
        physics.reboundRight = rRight
        physics.gravityEnabled = gravityEnabled
        physics.maxSpeed = maxSpeed
        physics.throwEnabled = throwEnabled
        physics.throwCoeff = throwCoeff
    }

    /** Size changes preserve the world anchor, or the grabbed point during drag. */
    fun setPetScale(scale: Float): Boolean {
        if (!scale.isFinite() || scale <= 0f || scale == scaleFactor) return false
        val ratio = scale / scaleFactor
        if (dragging || physics.isDragging) {
            physics.x = lastMoveX + (physics.x - lastMoveX) * ratio
            physics.y = lastMoveY + (physics.y - lastMoveY) * ratio
        }
        scaleFactor = scale
        return true
    }

    fun finishScaleChange() {
        if (pressing && hitDownConsumed) {
            grabOffsetX = physics.x - lastMoveX
            grabOffsetY = physics.y - lastMoveY
        }
    }

    fun getScale(): Float = scaleFactor

    internal fun displayBufferSide(): Int = imageManager.displayCanvasSide.coerceIn(256, 2048)
    private fun geometryScale(): Float = scaleFactor
    internal fun referenceWidth(): Float = (imageManager.globalW * scaleFactor).coerceAtLeast(1f)

    /** 吸附态渲染旋转角（度），与 onDraw 中应用的 snapRotation 一致。 */
    fun getSnapRotation(): Float = snapRotation

    /** 吸附态渲染水平镜像，与 onDraw 中应用的 snapFlipX 一致。 */
    fun getSnapFlipX(): Boolean = snapFlipX

    /** 设置吸附态水平镜像（投食等一次性动作需按轨迹设定吸附态朝向）。 */
    fun setSnapFlipX(b: Boolean) { snapFlipX = b }

    /**
     * 由物理循环每帧调用（~16ms，ms 级）。
     * 职责严格分离：
     *  - 物理 step：重力/抛掷速度/拖拽 是唯一真实位移来源，连续改锚点坐标（physics.x/y）。
     *  - 动画 nextFrame：只管切图（所有动作 等帧切换），绝不控制位置。
     * 两者完全解耦（对齐 PC：img_move_by_offset 由物理速度驱动，set_image 仅算左上角）。
     */
    /**
     * 物理步进：重力/抛掷速度/拖拽 是唯一真实位移来源，连续改锚点坐标（physics.x/y）。
     * 由 frameRunnable 以【固定步长】调用（对齐 PC follow_update_interval=3ms），
     * 与屏幕刷新率解耦，保证位移平滑连续（不随显示帧率波动）。
     */
    private var suspendedReaction=false
    private fun unsupported():Boolean {
        val p=physics
        if(!canTriggerInteraction() || p.isSnapped || p.isClimbing || !p.gravityEnabled || useStaticPool)return false
        return when(p.primaryGravitySide()) {
            0 -> p.y<p.maxY-1f
            1 -> p.x>p.minX+1f
            2 -> p.x<p.maxX-1f
            3 -> p.y>p.minY+1f
            else -> false
        }
    }
    fun stepPhysics(fixedDt: Float) {
        if(!canTriggerInteraction() || physics.isSnapped)suspendedReaction=false
        if((hasEngineReaction() || imageManager.isPlayingForced()) && unsupported() && movementTarget==null) {
            suspendedReaction=true
            physics.vx=0f;physics.vy=0f
            return
        }
        if(suspendedReaction) {
            suspendedReaction=false
            if(!trackingForage() && !isFoodLureAnimation() && unsupported() && movementTarget==null) {
                enterTiltRoll(force=true)
                return
            }
        }
        // Gravity, boundary collisions and autonomous motion cannot replace
        // a completion phase. Explicit physical takeover releases it first.
        if (hasEngineReaction()) {
            physics.vx=0f; physics.vy=0f
            return
        }
        if (trackingForage()) {
            if (physics.isClimbing) restoreBaseGravity()
            physics.inForageTracking = true
            if (imageManager.isPlayingForced()) { physics.vx=0f; physics.vy=0f; return }
            val rect=displayRect()
            // Track the food with the visual body centre, not the contact anchor.
            val tx=(forageTargetX+physics.x-rect.centerX()).coerceIn(physics.minX,physics.maxX)
            val ty=(forageTargetY+physics.y-rect.centerY()).coerceIn(physics.minY,physics.maxY)
            val dx=tx-physics.x; val dy=ty-physics.y
            val distance=kotlin.math.hypot(dx,dy)
            val speed=referenceWidth()*2f*forageMultiplier.coerceAtLeast(0f)
            val step=if(distance>0.01f && !rect.contains(forageTargetX,forageTargetY)) minOf(distance,speed*fixedDt) else 0f
            if (step>0f) {
                val mx=dx/distance*step; val my=dy/distance*step
                physics.x+=mx; physics.y+=my
                physics.vx=mx/fixedDt; physics.vy=my/fixedDt
                if(kotlin.math.abs(mx)>0.001f) flipX=mx<0f
            } else { physics.vx=0f; physics.vy=0f }
            return
        }
        if(physics.inForageTracking) { physics.inForageTracking=false; physics.vx=0f; physics.vy=0f }
        if (flying) {
            if (leapTargetInited) {
                val speed=if(forageFlight) forageFlightSpeed else LEAP_FLY_SPEED
                val dx=leapDirX*speed*fixedDt
                val dy=leapDirY*speed*fixedDt
                val p=physics
                var t=1f
                if(dx>0f) t=minOf(t,(p.snapMaxX-p.x)/dx)
                if(dx<0f) t=minOf(t,(p.snapMinX-p.x)/dx)
                if(dy>0f) t=minOf(t,(p.snapMaxY-p.y)/dy)
                if(dy<0f) t=minOf(t,(p.snapMinY-p.y)/dy)
                t=t.coerceIn(0f,1f)
                p.x+=dx*t
                p.y+=dy*t
                p.vx=leapDirX*speed
                p.vy=leapDirY*speed
            }
            return
        }
        physics.catchHardImpactForClimb = wallClimb && !flying
        physics.step(fixedDt)
    }

    /**
     * 动画推进：只管切图（所有动作 等帧切换），绝不控制位置，使用真实经过时间保证时延精确。
     * 与物理步进完全解耦（对齐 PC：img_move_by_offset 由物理速度驱动，set_image 仅算左上角）。
     */
    /** Apply a frame's dx/dy exactly once; physics rebound belongs only to throws. */
    /** Navigation owns the route; each Mode still owns its own dx/dy frame impulses. */
    private fun isForageNavigationDriving(): Boolean =
        (physics.isClimbing || trackingForage() || (!wallClimb && usesFunctionEngine && atForageGravityEdge())) && forageActive && imageManager.forageSelected &&
            (usesFunctionEngine || imageManager.executingForage()) && !physics.isDragging && !physics.isThrowing &&
            !flying && !useStaticPool

    /** Perimeter routing preserves target choice and corner geometry, without injecting speed. */
    private var forageRemainingDistance = Float.POSITIVE_INFINITY
    internal fun foodRouteDistance(x: Float, y: Float): Float {
        if(foragePathSetting=="track") return kotlin.math.hypot(x-physics.x,y-physics.y)
        if(!wallClimb) return if(gravityDir==1 || gravityDir==2) kotlin.math.abs(y-physics.y) else kotlin.math.abs(x-physics.x)
        val minX = physics.snapMinX; val maxX = physics.snapMaxX
        val minY = physics.snapMinY; val maxY = physics.snapMaxY
        val w = (maxX - minX).coerceAtLeast(1f)
        val h = (maxY - minY).coerceAtLeast(1f)
        val perimeter = 2f * (w + h)
        val (ax, ay) = getBaseAnchorScaled()
        val side = if (physics.isClimbing) physics.climbSide else landingWall().coerceIn(0, 3)
        val coord = if (side == 1 || side == 2) physics.y else physics.x
        val from = perimeterArc(side, coord, minX, maxX, minY, maxY, w, h)
        val target = nearestPerimeterPoint(x, y, minX, maxX, minY, maxY)
        val to = perimeterArc(target.first, target.second, minX, maxX, minY, maxY, w, h)
        val plus = ((to - from) % perimeter + perimeter) % perimeter
        return kotlin.math.min(plus, perimeter - plus)
    }
    private fun updateForageNavigation() {
        forageRemainingDistance = Float.POSITIVE_INFINITY
        if (!isForageNavigationDriving() || (!usesFunctionEngine && forageCandX.isEmpty())) return
        if(trackingForage()) {
            val rect=displayRect()
            val tx=(forageTargetX+physics.x-rect.centerX()).coerceIn(physics.minX,physics.maxX)
            val ty=(forageTargetY+physics.y-rect.centerY()).coerceIn(physics.minY,physics.maxY)
            forageRemainingDistance=kotlin.math.hypot(tx-physics.x,ty-physics.y)
            return
        }
        if(!wallClimb && usesFunctionEngine) {
            val side=gravityDir
            val rect=displayRect()
            val target=if(side==1 || side==2)
                (forageTargetY+physics.y-rect.centerY()).coerceIn(physics.minY,physics.maxY)-physics.y
            else (forageTargetX+physics.x-rect.centerX()).coerceIn(physics.minX,physics.maxX)-physics.x
            val (fx,fy)=mapLocalToScreen(1f,0f,side)
            val projection=target*(if(side==1 || side==2) fy else fx)
            navigationDirection=if(projection<0f) -1 else 1
            flipX=navigationDirection<0
            forageRemainingDistance=kotlin.math.abs(target)
            return
        }
                val minX = physics.snapMinX; val maxX = physics.snapMaxX
                val minY = physics.snapMinY; val maxY = physics.snapMaxY
                // 真实锚点：脚在窗口内的像素偏移，必须是【真实值】。
                // 上墙时它本就会变化，这代表宠物【真实换位】到新墙；
                // 而 DT+DR 恒 = PERIM（闭合周长），故 min(DT,DR) 天然把它算进去并重算方向，无需人为抹平。
                val (ax, ay) = getBaseAnchorScaled()
                val fMinX = minX; val fMaxX = maxX
                val fMinY = minY; val fMaxY = maxY
                val W = (maxX - minX).coerceAtLeast(1f)
                val H = (maxY - minY).coerceAtLeast(1f)
                val PERIM = 2f * (W + H)
                val (winW, winH) = getBaseBitmapSize()
                val s = physics.climbSide
                // 脚在内壁上的坐标（左/右墙用 y+ay，上/下墙用 x+ax），基准为静态活动矩形
                val pcCoord = if (s == 1 || s == 2) physics.y else physics.x
                val pcArc = perimeterArc(s, pcCoord, fMinX, fMaxX, fMinY, fMaxY, W, H)
                // ===== 选目标：与“转方向”同帧、同度量 =====
                // 度量不再是直线距离，而是【沿墙真实要走的最短弧长】：
                // 把「食物投到内壁的最近点(树底)」与「宠物脚」都换算成周长弧长，dist = min(plus, PERIM-plus)。
                // 换当前目标须有【绝对增益】forageGain（= 1×(显示层宽+高)），克服墙角锚点抖动导致的反复横跳；
                // 当前目标失效（被移除/移出活动范围 → 候选里找不到）则不要求增益，直接重选最近的。
                var bestX = if (usesFunctionEngine) forageTargetX else forageCandX[0]; var bestY = if (usesFunctionEngine) forageTargetY else forageCandY[0]
                var bestDist = Float.MAX_VALUE
                for (i in if (usesFunctionEngine) IntRange.EMPTY else forageCandX.indices) {
                    val tX = forageCandX[i]; val tY = forageCandY[i]
                    val np = nearestPerimeterPoint(tX, tY, fMinX, fMaxX, fMinY, fMaxY)
                    val fa = perimeterArc(np.first, np.second, fMinX, fMaxX, fMinY, fMaxY, W, H)
                    val plus = ((fa - pcArc) % PERIM + PERIM) % PERIM
                    val d = kotlin.math.min(plus, PERIM - plus)
                    // 严格小于：并列时取先出现的那条（稳定，不引入阈值）
                    if (d < bestDist) { bestDist = d; bestX = tX; bestY = tY }
                }
                val chosenX = bestX
                val chosenY = bestY
                forageChosenX = chosenX
                forageChosenY = chosenY
                // 选中目标：树底(食物在内壁的最近点)所在墙与坐标、两侧剩余弧长
                val (footSide, footCoord) = nearestPerimeterPoint(chosenX, chosenY, fMinX, fMaxX, fMinY, fMaxY)
                val footArc = perimeterArc(footSide, footCoord, fMinX, fMaxX, fMinY, fMaxY, W, H)
                val plusArc = ((footArc - pcArc) % PERIM + PERIM) % PERIM   // +弧长方向到树底的剩余弧长
                val remainPlus = plusArc
                val remainMinus = PERIM - plusArc
                // 直接用【剩余距离】决定方向：沿统 Bxy 切割出的两边中更短的一侧走，不做任何滞回/惩罚。
                // dir=+1 ≡ +弧长(顺时针)，故 remainPlus 对应 dir=+1、remainMinus 对应 dir=-1。
                // 严格比较：两侧相等(正对面点)时保持当前朝向——仅为"没有理由就不改变现状"，不含任何阈值。
                val dir = when {
                    remainPlus < remainMinus -> 1
                    remainMinus < remainPlus -> -1
                    else -> navigationDirection
                }
                navigationDirection = dir   // 回写：下一帧滞回的「当前方向」须为真实行进方向，否则 cur 停留在 旧方向值致死区失效
                // 到树底停车：仅当树底就在当前墙(footSide==s)时减速；树底在异墙/拐角时不钳，继续走到拐角由 setClimb 换面逼近。
                // 停车点抬到「离树底 margin」而非 0：因为吃判定是食物中心进入宠物显示矩形(约 remain≈half 处触发)，
                // 能吃的鱼早被吃、不受影响；吃不到的「树鱼」停在 margin 处原地踏步，消除 remain→0 的亚像素来回抖。
                // margin = min(3, half-1)：既保留 ~3px 余量，又恒 < half(宠物半尺寸)，保证能吃的鱼仍能到达吃判定点。
                // eff = max(0, remain-margin)：剩不到 margin 时夹 0，绝不反向倒退。
                if (footSide == s) {
                    val half = if (s == 1 || s == 2) winW / 2f else winH / 2f   // 宠物在自由轴上的半尺寸
                    val margin = kotlin.math.min(3f, half - 1f)
                    val remain = kotlin.math.abs(footCoord - pcCoord)
                    val eff = kotlin.math.max(0f, remain - margin)              // 有效每帧位移(px)，已夹非负
                    forageRemainingDistance = eff
                }
        climbFlipX = navigationDirection < 0
    }

    private fun applyFrameMotion() {
        val (dx, dy) = imageManager.consumeFrameDisplacement() ?: return
        if (dx == 0 && dy == 0) return
        if (suspendedReaction || physics.isDragging || physics.isThrowing || physics.isSnapped || useStaticPool || movementTarget != null || targetMovedThisTick || trackingForage() || engineReaction?.keepTrackingPolicy == true || (forageFlight && flying)) return
        val navigating = isForageNavigationDriving() && !imageManager.isPlayingForced()
        val side = if (physics.isClimbing) physics.climbSide else gravityDir
        val multiplier = if (navigating) forageMultiplier.coerceAtLeast(0f) else 1f
        val forward = dx.toFloat() * multiplier
        val localDx = if (navigating) {
            val signed = forward * navigationDirection
            if (forward > 0f) kotlin.math.min(forward, forageRemainingDistance) * navigationDirection
            else signed
        } else forward * (if (stateFlip) -1 else 1)
        val localDy = dy.toFloat() * multiplier
        val (mx, my) = mapLocalToScreen(localDx, localDy, side)
        // Negative local dy leaves the support surface; gravity resumes naturally.
        if (physics.isClimbing && localDy < 0f) restoreBaseGravity()
        val oldX = physics.x
        val oldY = physics.y
        val nextX = oldX + mx
        val nextY = oldY + my
        val hitX = (mx < 0f && nextX < physics.minX) || (mx > 0f && nextX > physics.maxX)
        val hitY = (my < 0f && nextY < physics.minY) || (my > 0f && nextY > physics.maxY)
        physics.x = nextX.coerceIn(physics.minX, physics.maxX)
        physics.y = nextY.coerceIn(physics.minY, physics.maxY)
        lastFrameMoveX = physics.x - oldX
        lastFrameMoveY = physics.y - oldY
        if (hitX || hitY) {
            if (wallClimb && !flying && physics.isClimbing &&
                climbReachedEnd(physics.climbSide, hitX, hitY)) {
                setClimb(nextWallDir(side, mx to my))
            } else if (!wallClimb && !flying) {
                // All frame-driven movements obey the same mirror-on-edge rule.
                if (physics.isClimbing) climbFlipX = !climbFlipX
                else flipX = !flipX
            }
        }
        onPositionChanged?.invoke(physics.x, physics.y)
    }

    // Only a pending touch event; consumed after PetService refreshes forage
    // candidates and updateAnimByState refreshes engine-owned function routing.
    private var forageLurePending = false

    internal fun tracksFood(identity:Any):Boolean =
        configuredForageTarget===identity || configuredLureTarget===identity

    fun requestForageLure() {
        forageLurePending = true
    }

    fun tick(dt: Float) {
        imageManager.inSnapped = physics.isSnapped
        if (!isAutoForageSuppressed() && wallClimb && foragePathSetting=="edge" && (usesFunctionEngine || imageManager.executingForage()) && imageManager.forageSelected && forageActive && !physics.isClimbing &&
            !physics.isDragging && !physics.isThrowing && !flying) {
            // Reattach only after genuine physical contact, not when merely near a wall
            // (a small outward dy must be allowed to separate from the surface).
            val wall = landingWall(0f)
            if (wall >= 0) setClimb(wall)
        }
        if (usesFunctionEngine) { automation.poll(); if(configuredVisible) pollEdges() else edgeStates.clear() }
        // Flight is physics state; Mode duration, frames and nextMode remain independent.
        imageManager.isFlying = flying
        if (usesFunctionEngine && !configuredInitialized) {
            configuredInitialized = true
            dispatchFunctionEvent("role.initialized")
            if (imageManager.needsConfiguredSelection()) dispatchFunctionEvent("animation.selection")
        }
        updateAnimByState()
        if (usesFunctionEngine) {
            updateDefaultFoodInteraction()
            updateForageNavigation()
            updateUnreachable(dt)
        }
        dispatchFunctionEvent("state.scan")
        // Treat the previous animation chain as finished and ask the existing
        // function chooser again. Physical states retain their own priority.
        if (forageLurePending) {
            forageLurePending = false
            if (usesFunctionEngine) {
                if (configuredVisible && canTriggerInteraction() &&
                    foodQueryObjects.any { it["held"]==true && !ignoredForageFoods.containsKey(it["object"]) }) {
                    // A real manual lure may interrupt an existing completion.
                    takeOverEngineReaction()
                    dispatchFunctionEvent("food.forageRequested")
                }
            } else if (canTriggerInteraction() && !physics.isSnapped) imageManager.tryRestartForageFromNormalChoice()
        }
        updateForageNavigation()
        updateTargetMovement(dt)
        // Publish a changed frame immediately; only the target window geometry may change.
        val modeChanged = imageManager.didModeChange()
        // A 16 ms service tick rarely divides a key exactly. Advance with the
        // actual elapsed time and let the clip decide when its pixels change.
        val dtMs = round(dt * 1000f).toLong().coerceAtLeast(1L)
        // 模式切换的当帧：强制立即推一帧，让 提起/滚动 首帧即时显示，不被节流延迟。
        if (modeChanged) {
            val (thinking, texts) = imageManager.currentThinkingConfig()
            onThinkingModeEntered?.invoke(thinking, texts)
            flightSampleMs = 0L
            syncCurrentBitmap()
            applyFrameMotion()
        } else {
            val changed = imageManager.nextFrame(dtMs).changed
            val inFlight = imageManager.skeletal && flying && leapTargetInited
            flightSampleMs = if (inFlight) flightSampleMs + dtMs else 0L
            if (changed || flightSampleMs >= 33L || (needsVisibleFrame && configuredVisible)) {
                flightSampleMs = 0L
                syncCurrentBitmap()
            }
            if (changed || imageManager.hasPendingMotion()) {
                // 帧偏移位移（对齐 PC anchor_pos += offset）：扒鱼这类一次性位移模式
                // 每帧切换时把当前帧的 dx/dy 累加到物理坐标，实现单循环帧驱动位移。
                // 镜像支持：图片资源朝右，flipX=true 时显示朝左，位移方向也需反向
                // （dir = if (flipX) -1 else 1），使"朝左扒却向右移"的错位消失、与镜像显示一致。
                // 撞墙：累加后夹到物理边界（撞墙即停，不穿透、不反弹，对齐 PC adjust_offset_screen）。
                applyFrameMotion()
            }
        }
        // All movement comes from the current frame or normal physics; forage
        // supplies route direction and bounds only, never a background speed.
        if (imageManager.curDx() != 0 || imageManager.curDy() != 0) {
            // The frame has already moved through applyFrameMotion. Keep gravity intact.
            onPositionChanged?.invoke(physics.x, physics.y)
        } else {
            // 非行走模式：若宠物不在拖拽/抛掷（这些有独立的横向速度语义），
            // 主动清零遗留的 vx/vy，避免从移动类动画切走到其他模式后还在横移/竖移。
            // （帧切换和一次性动画不能代替物理速度收口，
            //  在 tick 每帧兜底处理最稳妥；拖拽/抛掷态不受影响。）
            // 攀岩态速度必须由动作独占：即使体感重力下（tiltGravity 通常豁免清零），
            // 攀岩也强制清零遗留速度，杜绝残余重力速度沿墙永续漂移。
            //
            // 【空中保留重力轴速度】重力作用轴且未贴该方向边（真"空中"）时，不清该轴速度，
            // 让物理 step 的 vy/vx += gravity*interval 自由累加 → 自由落体/抛物线。
            // 旧实现无差别清零 vy → 空中每帧 vy 被清，重力等于被掐断，宠物慢悠悠飘下（SIT_CLAM/LIFT_UP/JUMP_DOWN 等都中招）。
            if (!physics.isDragging && !physics.isThrowing && (!physics.tiltGravity || physics.isClimbing) && !flying) {
                if (physics.isClimbing) {
                    // 攀爬态【不走空中豁免】：step 在 isClimbing 时本就跳过重力，不存在真自由落体需要保留速度；
                    // 且此处是插曲(forced，如摸头/投食)期间唯一的清零点（isClimbing 分支的锁轴被 !isPlayingForced 跳过），
                    // 若沿用空中豁免，"走"留下的沿墙残余速度会让宠物在整个插曲里持续漂移
                    // ——表现为"自动模式下摸头/投食莫名位移，且仅在非重力边可见"。
                    physics.vx = 0f
                    physics.vy = 0f
                } else {
                    val gY = physics.gravityBottom || physics.gravityTop
                    val gX = physics.gravityLeft || physics.gravityRight
                    // 该重力轴方向上"未贴边"才算空中（与 step 的静止短路判定阈值一致 0.5f）
                    val yInAir = (physics.gravityBottom && physics.y < physics.maxY - 0.5f) ||
                                 (physics.gravityTop && physics.y > physics.minY + 0.5f)
                    val xInAir = (physics.gravityRight && physics.x < physics.maxX - 0.5f) ||
                                 (physics.gravityLeft && physics.x > physics.minX + 0.5f)
                    physics.vx = if (gX && xInAir) physics.vx else 0f
                    physics.vy = if (gY && yInAir) physics.vy else 0f
                }
            }
        }
        // ===== 攀岩走壁：触界上相邻墙（独立于上面的位移分支，后在于全部速度处理） =====
        // 放在 if/else 链【之外】且【之后】：绝不短路任何分支（尤其关键的“攀岩态速度清零”），
        // 否则插曲(forced)期间残余沿墙速度无人清理 → 宠物整个插曲都在滑翔（历史回归）。
        // 覆盖攀岩态【任何会位移的动作】：走/蠕动/未来动作均可，方向取【真实速度 physics.vx/vy】
        // 而非 forageMultiplier*navigationDirection（后者对非走动作毫无意义、会选错墙）。
        // 注：扒鱼(PULL_FISH)为纯帧 dx/dy 驱动、此刻 vx/vy 恒为 0，故不在此覆盖范围内。
        if (physics.isClimbing && wallClimb && !physics.isDragging && !physics.isThrowing && !flying) {
            val cvx = physics.vx
            val cvy = physics.vy
            // 方向凭据：优先【真实速度】（覆盖走/蠕动等速度驱动模式）；
            // 速度为 0 时回落【本帧实际位移】（覆盖扒鱼等 dx/dy 帧驱动模式，其 vx/vy 恒为 0）。
            val (sx, sy) = if (cvx != 0f || cvy != 0f) cvx to cvy else lastFrameMoveX to lastFrameMoveY
            if (sx != 0f || sy != 0f) {
                val bx = (physics.x <= physics.minX + 0.5f && sx < 0f)
                    || (physics.x >= physics.maxX - 0.5f && sx > 0f)
                val by = (physics.y <= physics.minY + 0.5f && sy < 0f)
                    || (physics.y >= physics.maxY - 0.5f && sy > 0f)
                // 【只按前进轴判定】：此处用【真实速度】判定，而攀岩态贴墙时接触轴恒在边界，
                // 双轴 || 会因接触轴一丝残留速度而在墙段中部误换墙（换到没到达的墙 → clamp 瞬移）。
                if (climbReachedEnd(physics.climbSide, bx, by))
                    setClimb(nextWallDir(physics.climbSide, sx to sy))
            }
        }
        lastFrameMoveX = 0f
        lastFrameMoveY = 0f
        // 只消费由引擎在自然换动作时授权的飞跃请求。
        // 不能用当前 Mode 是否映射到 jump_up 反推飞跃行为。
        val requestedLeapMode = pendingLeapMode
        pendingLeapMode = null
        if (requestedLeapMode != null && canStartLeap()) {
            startLeapFlight(requestedLeapMode)
        }
        if (flying) {
            if (!leapTargetInited) {
                    leapFreeX = physics.snapMinX + kotlin.random.Random.nextFloat() * (physics.snapMaxX - physics.snapMinX)
                    leapFreeY = physics.snapMinY + kotlin.random.Random.nextFloat() * (physics.snapMaxY - physics.snapMinY)
                    directedLeapPoint?.let { (x,y) ->
                        leapFreeX = x.coerceIn(physics.snapMinX, physics.snapMaxX)
                        leapFreeY = y.coerceIn(physics.snapMinY, physics.snapMaxY)
                    }
                    if (forageFlight) {
                        // Use the ray through the target only if it reaches a different
                        // usable wall. Otherwise keep the existing directed safe landing.
                        directedLeapPoint?.let { (x,y) ->
                            val rect=displayRect()
                            val dx=x-rect.centerX(); val dy=y-rect.centerY()
                            val p=physics
                            val hits=mutableListOf<Triple<Int,Float,Float>>()
                            fun hit(side:Int,t:Float,free:Float,min:Float,max:Float) {
                                if(side !in leapLaunchWalls && t.isFinite() && t>0.001f && free in min..max)
                                    hits.add(Triple(side,t,free))
                            }
                            if(dx < -0.001f) { val t=(p.snapMinX-p.x)/dx; hit(1,t,p.y+dy*t,p.snapMinY,p.snapMaxY) }
                            if(dx > 0.001f) { val t=(p.snapMaxX-p.x)/dx; hit(2,t,p.y+dy*t,p.snapMinY,p.snapMaxY) }
                            if(dy < -0.001f) { val t=(p.snapMinY-p.y)/dy; hit(3,t,p.x+dx*t,p.snapMinX,p.snapMaxX) }
                            if(dy > 0.001f) { val t=(p.snapMaxY-p.y)/dy; hit(0,t,p.x+dx*t,p.snapMinX,p.snapMaxX) }
                            hits.minByOrNull { it.second }?.let { (side,_,free) ->
                                leapTargetWall=side
                                if(side==1 || side==2) leapFreeY=free else leapFreeX=free
                            }
                        }
                    }
                    if (forageFlight) {
                        val p=physics
                        fun distanceToWall(side:Int)=when(side) {
                            1 -> p.x-p.snapMinX; 2 -> p.snapMaxX-p.x
                            3 -> p.y-p.snapMinY; else -> p.snapMaxY-p.y
                        }
                        if(distanceToWall(leapTargetWall)<1f) {
                            val next=(0..3).filter { it !in leapLaunchWalls && distanceToWall(it)>=1f }
                                .maxByOrNull { distanceToWall(it) }
                            if(next!=null) leapTargetWall=next
                        }
                    }
                    val (tx0, ty0) = leapTargetPos(leapTargetWall)
                    leapTargetX = tx0; leapTargetY = ty0
                    // 只算一次固定方向（指向目标墙边界上的落点），飞行中恒定，不再每帧重算 → 杜绝过冲折返。
                    val ddx = tx0 - physics.x
                    val ddy = ty0 - physics.y
                    val dlen = kotlin.math.hypot(ddx, ddy).coerceAtLeast(1e-3f)
                    leapDirX = ddx / dlen
                    leapDirY = ddy / dlen
                    // Frame source transformations are handled before runtime facing.
                    // Keep the established leap movement direction unchanged.
                    flipX = tx0 < physics.x
                    leapTargetInited = true
            }
            if (leapTargetInited) {
                // 恒定方向位移（速度方向只初始化一次，不随当前位置重算），朝目标方向飞。
                val flySpeed=if(forageFlight) forageFlightSpeed else LEAP_FLY_SPEED
                physics.vx = leapDirX * flySpeed
                physics.vy = leapDirY * flySpeed
                // 落地判定：必须“换墙命中”——不可命中起跳墙（否则起飞瞬间贴着起跳墙即时被判落地→秒落地）。
                // 收集当前所有贴边墙（角落会同时贴两面），优先选目标墙，否则选第一个非起跳墙；
                // 若只触起跳墙（起飞瞬间/仍贴着起跳墙滑行）则不算落地，继续飞。
                val touched = mutableListOf<Int>()
                if (physics.x <= physics.snapMinX + 0.5f) touched.add(1)   // 左墙
                if (physics.x >= physics.snapMaxX - 0.5f) touched.add(2)   // 右墙
                if (physics.y <= physics.snapMinY + 0.5f) touched.add(3)   // 天花板
                if (physics.y >= physics.snapMaxY - 0.5f) touched.add(0)   // 地板
                val hitWall =
                    if (touched.contains(leapTargetWall)) leapTargetWall
                    else touched.firstOrNull { it !in leapLaunchWalls }
                if (hitWall != null) {
                    flying = false
                    physics.inLeapFlight = false
                    physics.suppressBounce = false
                    physics.vx = 0f; physics.vy = 0f
                    // 落地进入攀爬态（专用状态位，脚朝落地墙）：仅置状态，不碰全局重力。
                    setClimb(hitWall, preserveAnchor = true)
                    // 飞行态标记即刻清除，保证下方捞动作能正常按概率跳起/回待机池。
                    imageManager.isFlying = false
                    // Landing immediately interrupts even a long, finite, or infinite
                    // flight animation chain. The independent landing Mode starts now,
                    // after the physical state has already attached to the hit wall.
                    imageManager.setActiveStateFunction(null)
                    finishForageFlight()
                    dispatchFunctionEvent("physics.leapLanded")
                    deliverForageFoodReactions()
                }
            }
            onPositionChanged?.invoke(physics.x, physics.y)
        }
    }

    /** Snapshot the current frame and its geometry before publishing it. */
    private var gazeX=0f
    private var gazeY=0f
    private var gazeTime=0L
    private fun foodGaze(){
        if(!forageActive && gazeX==0f && gazeY==0f)return
        var x=0f
        var y=0f
        if(forageActive && imageManager.skeletal){
            val box=displayRect()
            val dx=forageTargetX-box.centerX()
            val dy=forageTargetY-box.centerY()
            val scale=maxOf(1f,kotlin.math.hypot(dx,dy),maxOf(box.width(),box.height())*.85f)
            val angle=Math.toRadians(stateRotation.toDouble())
            val c=kotlin.math.cos(angle).toFloat()
            val s=kotlin.math.sin(angle).toFloat()
            x=(dx*c+dy*s)*(if(stateFlip)-16f else 16f)/scale
            y=(dy*c-dx*s)*13f/scale
        }
        val now=android.os.SystemClock.uptimeMillis()
        val blend=1f-kotlin.math.exp(-(now-gazeTime).coerceIn(1,120)/105f)
        gazeTime=now
        gazeX+=(x-gazeX)*blend
        gazeY+=(y-gazeY)*blend
        if(!forageActive && kotlin.math.abs(gazeX)+kotlin.math.abs(gazeY)<.25f){gazeX=0f;gazeY=0f}
    }
    private fun syncCurrentBitmap(notifyPosition: Boolean = true) {
        val oldSize = getBaseBitmapSize()
        val oldAnchor = getBaseAnchorScaled()
        val (fw, fh) = imageManager.currentBitmapSize()
        needsVisibleFrame = !configuredVisible && imageManager.skeletal
        if (needsVisibleFrame) {
            imageManager.cancelRendering()
        } else {
            foodGaze()
            imageManager.requestBitmap(physics.x.toDouble(), if (stateFlip) -1 else 1,
                if (flying && leapTargetInited) kotlin.math.hypot(leapTargetX - physics.x, leapTargetY - physics.y) /
                    kotlin.math.hypot(physics.vx, physics.vy).coerceAtLeast(1f) else -1f,gazeX,gazeY) { currentBitmap = it }
        }
        lastFrameW = fw
        lastFrameH = fh
        currentFrameAnchor = imageManager.currentAnchor()
        if (notifyPosition && (oldSize != getBaseBitmapSize() || oldAnchor != getBaseAnchorScaled())) {
            onBoundsMaybeDirty?.invoke()
        }
    }

    /**
     * 运行时切换资源包（调试页“使用新资源”开关触发）。
     * 重建 ImageModeManager 内部状态并复位到静坐，再重读基准帧尺寸、同步当前帧。
     */
    fun applySpritePack(pack: SpritePack, refresh: Boolean = false) {
        if (imageManager.samePack(pack)) {
            if (!refresh) return
            imageManager.setPack(pack, true)
            val root = imageManager.functionConfig
            val engine = configuredEngine
            if (root != null && engine != null) {
                engine.reload(root)
                configureProximity(root); configureGestures(root)
                dispatchFunctionEvent("state.scan")
                if (imageManager.needsConfiguredSelection()) dispatchFunctionEvent("animation.selection")
                val (thinking, texts) = imageManager.currentThinkingConfig()
                onThinkingModeEntered?.invoke(thinking, texts)


                syncCurrentBitmap()
                return
            }
        }
        pendingLeapMode = null
        endFoodLure(resume = false)
        // A different material pack owns a different variable namespace.
        if (!imageManager.samePack(pack) || imageManager.functionConfig == null) {
            runtimeVariables.values.clear()
            runtimeVariables.types.clear()
            runtimeVariables.queries.clear()
        }
        imageManager.setPack(pack)
        installFunctionEngine()
        configuredInitialized = usesFunctionEngine
        dispatchFunctionEvent("role.initialized")
        if (usesFunctionEngine && imageManager.needsConfiguredSelection()) dispatchFunctionEvent("animation.selection")
        val (thinking, texts) = imageManager.currentThinkingConfig()
        onThinkingModeEntered?.invoke(thinking, texts)



        syncCurrentBitmap()
    }

    /**
     * 由“拖拽/抛掷状态”驱动动画（对齐 PC 状态机）：
     * - 拖拽中：提（LIFT_UP）
     * - 抛掷进行中：翻滚（ROLL），恒定保持，不按速度切（避免抛物线顶点误判）
     * - 其他：常驻静坐（由 forced 一次性动画或 SIT_CLAM）
     */
    private fun updateAnimByState() {
        val snapped = physics.isSnapped
        if (usesFunctionEngine) {
            val entering = snapped && !snapStateEntered
            val leaving = !snapped && snapStateEntered
            val changed = staticStateEntered != useStaticPool
            staticStateEntered = useStaticPool
            snapStateEntered = snapped
            if (configuredLureSnap != null && (configuredLureSnap != snapped || !canTriggerInteraction())) endFoodLure(false)
            if (useStaticPool && !snapped) gravityDir = 0
            if (snapped) snapRotation = dirToRotation(physics.snapSide)
            if (physics.isClimbing) {
                climbRotation = dirToRotation(physics.climbSide)
                if (!isForageNavigationDriving()) when (physics.climbSide) {
                    0, 3 -> physics.vx = 0f
                    else -> physics.vy = 0f
                }
            }
            if (physics.isClimbing != climbedPreviously) {
                climbedPreviously = physics.isClimbing
                dispatchFunctionEvent(if (climbedPreviously) "physics.climbStarted" else "physics.climbEnded")
            }
            if (entering) dispatchFunctionEvent("physics.snapEntered")
            else if (leaving) { dispatchFunctionEvent("physics.snapExited"); dispatchFunctionEvent("state.resume") }
            else if (changed) dispatchFunctionEvent("config.movementChanged")
            return
        }
    }

    /**
     * View 尺寸（统一画布基准，恒定）。
     * 所有帧在 ImageModeManager 加载时已被居中 padding 到统一画布 (globalW×globalH)，
     * 因此此处窗口尺寸 = 统一画布 × scale，恒定不变 → 切模式不 resize、不卡顿；
     * 居中偏移 (w-dw)/2 恒为 0，锚点经 pad 补偿后跨模式连续 → 不错位。
     * 边界 clamp 用 getBaseBitmapSize（同基准）保持一致。
     */
    fun getBitmapSize(): Pair<Int, Int> = getBaseBitmapSize()

    private fun unrotatedImageSize(): Pair<Int, Int> =
        (lastFrameW.coerceAtLeast(1) * scaleFactor).let { kotlin.math.round(it).toInt().coerceAtLeast(1) } to
        (lastFrameH.coerceAtLeast(1) * scaleFactor).let { kotlin.math.round(it).toInt().coerceAtLeast(1) }

    fun getBaseBitmapSize(): Pair<Int, Int> {
        val (w, h) = unrotatedImageSize()
        val (hw, hh) = getRotatedHalfExtents(w, h, stateRotation)
        return kotlin.math.round(hw * 2).toInt().coerceAtLeast(1) to
            kotlin.math.round(hh * 2).toInt().coerceAtLeast(1)
    }

    fun getRotatedHalfExtents(w: Int, h: Int, rotDeg: Float): Pair<Float, Float> {
        val rad = Math.toRadians(rotDeg.toDouble())
        val c = abs(kotlin.math.cos(rad).toFloat())
        val s = abs(kotlin.math.sin(rad).toFloat())
        return (w * c + h * s) / 2f to (w * s + h * c) / 2f
    }

    fun getAnchorRaw(): Pair<Float, Float> {
        val (ax, ay) = currentFrameAnchor ?: imageManager.currentAnchor()
        val (w, h) = unrotatedImageSize()
        val x = ax * w.toFloat() / lastFrameW.coerceAtLeast(1)
        val y = ay * h.toFloat() / lastFrameH.coerceAtLeast(1)
        return (if (renderFlipX) w - x else x) to y
    }

    fun getAnchorScaled(): Pair<Float, Float> = getBaseAnchorScaled()

    fun getBaseAnchorScaled(): Pair<Float, Float> {
        val (w, h) = unrotatedImageSize()
        val (fw, fh) = getBaseBitmapSize()
        val (x, y) = getAnchorRaw()
        return rotateOffsetWith(x + (fw - w) / 2f, y + (fh - h) / 2f, fw, fh, stateRotation)
    }

    internal fun displayRect(): android.graphics.RectF {
        val (w, h) = getBaseBitmapSize()
        val (ax, ay) = getBaseAnchorScaled()
        val x = physics.x - ax
        val y = physics.y - ay
        return android.graphics.RectF(x, y, x + w, y + h)
    }

    /** Stable body reference for role-distance queries, independent of current artwork. */
    internal fun interactionRect(): android.graphics.RectF {
        val side = referenceWidth()
        val rad = Math.toRadians(stateRotation.toDouble())
        val cx = physics.x + (kotlin.math.sin(rad) * side / 2f).toFloat()
        val cy = physics.y - (kotlin.math.cos(rad) * side / 2f).toFloat()
        return android.graphics.RectF(cx - side/2, cy - side/2, cx + side/2, cy + side/2)
    }

    /**
     * 定格快照：把【当前帧】离屏渲染成静态位图（含重力朝向旋转/镜像/缩放/透明度，
     * 与 PetDisplayView.onDraw 一致的 render 一次性烤入），并记录其窗口放置帧的位置/尺寸。
     * 供长按菜单“定格-咔嚓”使用：记录的是长按时宠物的显示信息（位置/动作/帧），而非再次选择。
     */
    data class FreezeSnapshot(
        val bmp: android.graphics.Bitmap,
        val left: Int,   // 窗口放置帧左上角 x（= physics.x，窗口左上角真值）
        val top: Int,    // 窗口放置帧左上角 y（= physics.y，窗口左上角真值）
        val w: Int,      // 窗口逻辑宽
        val h: Int,      // 窗口逻辑高
        val time: Long   // 定格时刻的系统时间（毫秒），供定格长按菜单显示
    )

    fun captureFreeze(): FreezeSnapshot? {
        val (iw, ih) = getBaseBitmapSize()
        if (iw <= 0 || ih <= 0) return null
        val bmp = android.graphics.Bitmap.createBitmap(iw, ih, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        // 定格是纯展示图层：临时关闭调试显示边框，避免黑线+锚点十字被烤进快照位图
        // （旋转/镜像/缩放/【当前透明度 petAlpha】仍由 render 烤入，与活体一致；
        //  透明度一并被记录，符合“定格=记录定格时刻显示状态”的定义）；
        // 控制边框在 PetStageView 另画，不会进位图。
        val prevBorder = showImageBorder
        showImageBorder = false
        render(c)
        showImageBorder = prevBorder
        // 计算实际绘制像素的最小包围矩形：render 已把旋转/镜像/缩放/透明度一并折进 bmp，
        // 故扫描 bmp 的不透明像素即可得到“定格内容”的真实 AABB（已含旋转/镜像结果）。
        // 据此裁剪掉透明边距并重新定位【窗口左上角】，让定格浮窗紧贴内容、不夹带多余透明区域。
        val bounds = ModeImageProcessing.alphaBounds(bmp)
        val cropBmp: android.graphics.Bitmap
        val offX: Int
        val offY: Int
        if (bounds != null) {
            val cw = bounds.width()
            val ch = bounds.height()
            val out = android.graphics.Bitmap.createBitmap(cw, ch, android.graphics.Bitmap.Config.ARGB_8888)
            val srcRect = android.graphics.Rect(bounds.left, bounds.top, bounds.left + cw, bounds.top + ch)
            android.graphics.Canvas(out).drawBitmap(
                bmp, srcRect,
                android.graphics.RectF(0f, 0f, cw.toFloat(), ch.toFloat()), null
            )
            bmp.recycle()
            cropBmp = out
            offX = bounds.left
            offY = bounds.top
        } else {
            cropBmp = bmp
            offX = 0
            offY = 0
        }
        return FreezeSnapshot(
            cropBmp,
            displayRect().left.toInt() + offX,
            displayRect().top.toInt() + offY,
            cropBmp.width,
            cropBmp.height,
            System.currentTimeMillis()
        )
    }

    /**
     * 控制窗矩形（屏幕绝对坐标）：控制层几何，独立于显示层（全屏画布只显示、不接触摸）。
     * - 像素/边界：整只宠物显示矩形（覆盖全宠以便整窗命中）。
     * - 核心：脚底盒（ctrlBox，屏幕单位，不乘图片 scale），随脚方向旋转；
     *   控制窗缩到该盒的轴对齐包围盒(AABB)，盒外区域由 isCoreHit 的 OBB 判定放穿。
     */
    fun controlWindowRect(): android.graphics.RectF {
        // physics.x/y 已是窗口左上角（屏幕坐标），直接使用，无需再做锚点减法。
        val display = displayRect()
        val dispX = display.left
        val dispY = display.top
        return when (hitMode) {
            ConfigDefaults.HIT_CORE -> {
                val (bcx, bcy) = coreBoxCenterDisplayLocal()
                val rot = stateRotation
                // ROLL 碰撞须随脚方向旋转：球在侧/顶重力时接触边不在窗口底部，命中盒应随之转动（窗口仍轴对齐不跳变）
                val effRot = rot
                val rad = Math.toRadians(effRot.toDouble())
                val c = Math.abs(Math.cos(rad)).toFloat()
                val s = Math.abs(Math.sin(rad)).toFloat()
                // ctrlBox 为 128 逻辑基数，× scaleFactor（宠物大小）转屏幕像素。
                val hw = ctrlBoxWidth * geometryScale()
                val hh = ctrlBoxHeight * geometryScale()
                val ahw = (hw / 2f) * c + (hh / 2f) * s
                val ahh = (hw / 2f) * s + (hh / 2f) * c
                val left = dispX + bcx - ahw
                val top = dispY + bcy - ahh
                android.graphics.RectF(left, top, left + 2 * ahw, top + 2 * ahh)
            }
            else -> {
                // 像素/边界：控制窗 = 整只宠物显示矩形。尺寸必须用 getBaseBitmapSize()
                // （render/PetStageView 实际绘制窗口），不可用 getBitmapSize()（全局最大帧），
                // 否则控制窗尺寸与显示矩形不符、触摸坐标映射错位。
                val (w, h) = getBaseBitmapSize()
                android.graphics.RectF(dispX, dispY, dispX + w, dispY + h)
            }
        }
    }

    /**
     * 控制窗调试轮廓（屏幕绝对坐标）：供 PetStageView 调试层绘制控制边框。
     * 几何与控制层严格同源：CORE 保留旋转 OBB（中心/半宽半高/旋转角，与 isCoreHit 一致），
     * 其余返回整帧 AABB。绝对坐标 = 显示窗左上(dispX,dispY) + 本地中心，独立于显示窗绘制。
     */
    data class ControlWindowOBB(val cx: Float, val cy: Float, val hw: Float, val hh: Float, val rot: Float)

    fun getControlWindowOBB(): ControlWindowOBB? {
        val display = displayRect()
        val dispX = display.left
        val dispY = display.top
        return when (hitMode) {
            ConfigDefaults.HIT_CORE -> {
                // coreBoxCenterDisplayLocal 返回显示窗本地坐标，转绝对需 + dispX/dispY。
                // ctrlBoxWidth/Height 为全宽/全高（128 基数 × scaleFactor = 屏幕像素），
                // OBB 的 hw/hh 取半宽/半高，这样矩形中心在脚上方 (hh/2+vo)、底贴脚、整体在脚以上。
                val (bcx, bcy) = coreBoxCenterDisplayLocal()
                val hw = ctrlBoxWidth * geometryScale() / 2f
                val hh = ctrlBoxHeight * geometryScale() / 2f
                val rot = stateRotation
                val effRot = rot
                ControlWindowOBB(dispX + bcx, dispY + bcy, hw, hh, effRot)
            }
            else -> {
                val (w, h) = getBaseBitmapSize()
                ControlWindowOBB(dispX + w / 2f, dispY + h / 2f, w / 2f, h / 2f, 0f)
            }
        }
    }

    /** 核心脚底盒中心（显示窗口本地坐标）：本地系内脚锚点正上方 (hh/2+vo)、身体中轴居中，经 effRot 旋转。
     *  镜像：与 render 的 canvas.scale(-1,1,center) 同源——脚锚点 X 对称翻转，
     *  脚底盒以“可见脚 X”为身体中轴居中，故盒子中心 X 必须随 flip 取镜像值（snapFlipX/flipX）。
     *  注意：定位仍用非镜像 getBaseAnchorScaled（与全屏画布窗口同源），仅此处盒子中心 X 镜像感知。 */
    private fun coreBoxCenterDisplayLocal(): Pair<Float, Float> {
        val (ax, ay) = getBaseAnchorScaled()
        if (physics.isSnapped) return ax to ay
        val offset = (ctrlBoxHeight / 2f + ctrlBoxVOffset) * geometryScale()
        val rad = Math.toRadians(stateRotation.toDouble())
        return (ax + kotlin.math.sin(rad).toFloat() * offset) to
            (ay - kotlin.math.cos(rad).toFloat() * offset)
    }

    /** 核心模式命中判定：view 本地坐标 (vx,vy) 是否在脚底盒 OBB 内（与控制窗/可视化严格同源）。 */
    private fun isCoreHit(vx: Float, vy: Float): Boolean {
        // ctrlBox 为 128 逻辑基数，× scaleFactor（宠物大小）转屏幕像素，与可视化/控制窗 AABB 同源。
        val hw = ctrlBoxWidth * geometryScale()
        val hh = ctrlBoxHeight * geometryScale()
        val rot = stateRotation
        val effRot = rot
        val rad = Math.toRadians(effRot.toDouble())
        val c = Math.abs(Math.cos(rad))
        val s = Math.abs(Math.sin(rad))
        val ahw = (hw / 2f) * c + (hh / 2f) * s
        val ahh = (hw / 2f) * s + (hh / 2f) * c
        val boxW = (2 * ahw).toInt().coerceAtLeast(1)
        val boxH = (2 * ahh).toInt().coerceAtLeast(1)
        val dx = (if (width > 0) vx * boxW / width else vx) - ahw
        val dy = (if (height > 0) vy * boxH / height else vy) - ahh
        val cos = Math.cos(rad).toFloat()
        val sin = Math.sin(rad).toFloat()
        // 逆变换 R(-θ)（与 render 的 canvas.rotate(θ) 一致），半长判定。
        val lx = dx * cos + dy * sin
        val ly = -dx * sin + dy * cos
        return Math.abs(lx) <= hw / 2f && Math.abs(ly) <= hh / 2f
    }

    /** 当前动画模式名（供调试显示） */
    fun currentModeName(): String = imageManager.getMode()
    internal fun debugAnimationSnapshot() = imageManager.debugSnapshot()
    internal fun debugVariableSnapshot(includeSystem: Boolean = true): List<PetDebugVariable>? = configuredEngine?.debugVariables(includeSystem)
    internal fun debugRenderRotation() = stateRotation
    internal fun debugRenderMirror() = stateFlip

    /** 当前模式是否处于待机动作清单（供投喂判断是否切"坐姿投食"）。 */
    fun isStandbyMode(): Boolean = imageManager.isStandbyMode()
    fun isFoodLureAnimation(): Boolean = if (usesFunctionEngine) configuredLureSnap != null && !imageManager.isPlayingForced() else imageManager.executingFoodLure()
    fun hasFoodLure(snapped: Boolean): Boolean = usesFunctionEngine || hasFunction(*foodLurePath(snapped).toTypedArray())
    fun hasActiveFoodLure(snapped: Boolean): Boolean = if (usesFunctionEngine) configuredLureSnap == snapped else foodLurePath == foodLurePath(snapped)
    /** Physical gates are shared by all ordinary/attached interactions. */
    fun canTriggerInteraction(): Boolean =
        !physics.isDragging && !physics.isThrowing && !flying

    fun triggerPatHead() {
        dispatchFunctionEvent("input.doubleTap")
    }

    fun triggerMenuMode(name: String, functionId: String? = null) {
        val root = imageManager.functionConfig
        if (root != null) {
            val selected = FunctionAvailability.menuActions(root).firstOrNull {
                it.second == name && (functionId == null || it.first == functionId)
            } ?: return
            configuredEngine?.dispatch("menu.actionSelected", mapOf("mode" to name), onlyFunction = selected.first)
            return
        }
        if (!canTriggerInteraction() || name !in imageManager.leavesOf("menu", "pool")) return
        playOnce(name, listOf("menu", "pool"))
    }

    fun startFoodLure(snapped: Boolean): Boolean {
        if (usesFunctionEngine) return configuredLureSnap == snapped
        val path = foodLurePath(snapped)
        if (foodLurePath == path) return true
        // Let genuine snap entry finish before selecting the persistent pool.
        if (snapped && !snapStateEntered) return false
        if (!canTriggerInteraction() || !imageManager.startFoodLure(path)) return false
        foodLurePath = path
        pendingLeapMode = null
        return true
    }

    fun endFoodLure(resume: Boolean = true) {
        if (usesFunctionEngine) {
            val active = configuredLureSnap != null
            configuredLureSnap = null
            configuredLureTarget = null
            if (active && resume) dispatchFunctionEvent("state.resume")
            return
        }
        if (foodLurePath == null) return
        foodLurePath = null
        // Never select a snap pool after physical snap has ended.
        val resumePath = if (physics.isSnapped) listOf("snap", "pool") else null
        imageManager.endFoodLure(resumePath, resume)
    }

    fun finishFoodLure(snapped: Boolean) {
        if (usesFunctionEngine) {
            if (configuredLureSnap != snapped) return
            val before = imageManager.configuredPlaybackSerial
            // Losing the held target completes this lure session, regardless of
            // which animation was visible. Clear it before dispatching the reaction.
            endFoodLure(resume = false)
            dispatchFunctionEvent("food.lureLost")
            if (imageManager.configuredPlaybackSerial == before && !imageManager.isPlayingForced()) {
                dispatchFunctionEvent("state.scan")
            }
            return
        }
        if (!hasActiveFoodLure(snapped)) return
        val path = if (snapped) listOf("snap", "feed", "lure_fail") else listOf("feed", "lure_fail")
        val mode = if (canTriggerInteraction() && imageManager.executingFoodLure())
            modeOf(*path.toTypedArray()) else null
        endFoodLure(resume = mode == null)
        if (mode != null) playOnce(mode, path)
    }

    /** Lure facing is state-local. The resources face right before runtime mirroring. */
    fun faceFoodLure(relX: Float, relY: Float) {
        if (usesFunctionEngine) {
            if (configuredLureSnap == null) return
        } else if (foodLurePath == null || !imageManager.executingFoodLure()) return
        val rotation = when {
            physics.isSnapped -> dirToRotation(physics.snapSide)
            physics.isClimbing -> dirToRotation(physics.climbSide)
            useStaticPool -> 0f
            else -> gravityRotation
        }
        val radians = Math.toRadians(rotation.toDouble())
        val projection = relX * Math.cos(radians).toFloat() + relY * Math.sin(radians).toFloat()
        if (kotlin.math.abs(projection) < 12f) return
        val mirror = projection < 0f
        when {
            physics.isSnapped -> snapFlipX = mirror
            physics.isClimbing -> climbFlipX = mirror
            else -> flipX = mirror
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val (w, h) = getBitmapSize()
        setMeasuredDimension(
            resolveSize(w.coerceAtLeast(1), widthMeasureSpec),
            resolveSize(h.coerceAtLeast(1), heightMeasureSpec)
        )
    }

    fun playOnce(name: String, functionPath: List<String>? = null) {
        pendingLeapMode = null
        imageManager.playOnce(name, functionPath = functionPath)
    }

    fun setMode(name: String) {
        imageManager.setMode(name)
    }

    /** 移动总开关关闭时使用静止池（去除带位移的普通动画），由 PetService 据 moveEnabled 同步 */
    var useStaticPool: Boolean
        get() = imageManager.useStaticPool
        set(v) { imageManager.useStaticPool = v }

    /** 攀岩走壁开关：开启后走/蠕动撞墙不调头，转而踏上相邻墙沿屏幕四边周长循环走 */
    var wallClimb = false
    // 自动觅食：由 PetService 每帧写入。forageActive=true 时本帧应沿墙走向 (forageTargetX/Y)；
    // 优先级高于飞跃（见 decideLanding / ImageModeManager.pickStandbyMode）。
    var forageActive = false
    var forageTargetX = 0f
    var forageTargetY = 0f
    // 自动觅食总开关：由 PetService 每帧写入（与 forageMultiplier 同款），供落地决策判定是否插队进入攀岩态。
    var autoForage = false
    // 主重力边落地后的【待决】收口边（0底/1左/2右/3顶），-1=无。
    // 主重力边不硬停 ROLL（保留原落地手感），故决策推迟到 JUMP_DOWN 播完、即将回待机动画 的那一刻执行。

    // 自动觅食候选：由 PetService 每帧写入（已过滤为「本宠物活动范围内」，跨角色、含拖动中鱼）。
    // 真正的「选谁」不再在 Service 侧做，交给 tick 与「转方向」同帧、同度量（沿墙最短弧长）完成。
    private var forageCandX = FloatArray(0)
    private var forageCandY = FloatArray(0)
    /** tick 本帧选中的目标坐标（按 Dmin=min(DT,DR) 最短者），供 PetService 回读做吃到判定；NaN=无目标 */
    var forageChosenX = Float.NaN
    var forageChosenY = Float.NaN
    var forageMultiplier = ConfigDefaults.FORAGE_MULTIPLIER // 觅食时放大当前 Mode 的逐帧 dx/dy
    /**
     * 当前所攀的墙（-1=未攀；0=地 1=左墙 2=右墙 3=顶），持久状态。
     * 攀爬态是【独立于重力系统】的专用状态位：进入仅置 physics.isClimbing/climbSide 与渲染旋转，
     * 绝不修改全局重力（gravityDir / 四边重力标志 / gravityEnabled），因此攀岩与体感/四边重力
     * 互不干扰；拖拽松手退出时也只是清状态位，无“还原到陈旧重力值”的残留错误。
     */
    var climbWall = -1

    // 落地时根据物理位置判定所贴的墙（0底/1左/2右/3顶）；未贴墙返回 -1。
    private fun landingWall(tol: Float = 4f): Int {
        val p = physics
        return when {
            p.y >= p.maxY - tol -> 0
            p.x <= p.minX + tol -> 1
            p.x >= p.maxX - tol -> 2
            p.y <= p.minY + tol -> 3
            else -> -1
        }
    }

    /** 进入/保持/退出攀爬态：仅维护专用状态位，绝不碰全局重力。
     *  side<0 表示退出；否则置攀爬墙并向物理层/渲染层同步（脚朝该墙的旋转 + 默认不镜像）。 */
    /** Remap the attached wall when the whole canvas follows the device rotation. */
    fun remapClimbWallForRotation(side: Int) {
        if (physics.isClimbing) setClimb(side)
    }

    private fun setClimb(side: Int, preserveAnchor: Boolean = false) {
        val changed = climbWall != side || physics.isClimbing != (side >= 0)
        // World position is the contact anchor; recompute bounds only when the wall changes.
        climbWall = side
        physics.isClimbing = side >= 0
        physics.climbSide = side.coerceIn(0, 3)
        if (side >= 0) {
            climbRotation = dirToRotation(side)
            climbFlipX = false
        }
        if (changed) {
            onBoundsMaybeDirty?.invoke()
            if (side >= 0 && !preserveAnchor) when (side) {
                0 -> physics.y = physics.maxY
                1 -> physics.x = physics.minX
                2 -> physics.x = physics.maxX
                3 -> physics.y = physics.minY
            }
        }
    }

    /**
     * 攀岩态“是否真正走到本面墙的尽头”：**仅按前进轴判定**。
     *
     * 依据：宠物贴在某面墙上时【接触轴】恒处于边界极值——贴右墙则 physics.x 恒 = maxX，
     * 贴下墙则 physics.y 恒 = maxY。若沿用 `bx || by` 双轴判定，接触轴上只要出现一丝
     * 残留速度，条件立即恒真 ⇒ 在【墙段中部】就误触发换墙（故“未靠近墙角也会瞬移”）；
     * 又因 nextWallDir 按残留速度的符号选墙，会把宠物换到它【根本没到达】的那面墙，
     * 新墙边界与当前位置严重不匹配 ⇒ clampToBounds 双轴硬夹到新范围极值 ⇒
     * 瞬移到另一个边缘墙并落在墙角。偶发性来自残留速度何时出现（清零逻辑多数时候挡住）。
     * 这是“自动觅食中无征兆瞬移”的真正根因，与锚点剧变无关（正常角落换墙经定量
     * 验证两轴均不越界，无需补偿）。
     *
     * 只认前进轴：下(0)/上(3)墙沿 X 水平走 → 看 bx；左(1)/右(2)墙沿 Y 竖直走 → 看 by。
     */
    private fun climbReachedEnd(side: Int, bx: Boolean, by: Boolean): Boolean =
        when (side) {
            0, 3 -> bx   // 下 / 上：水平走
            else -> by   // 左(1) / 右(2)：竖直走
        }

    // 有效主重力边：重力总开关开启且四边重力中恰有一边开启时，该方向即“主重力边”
    // （主重力边保留原生滚动落地流程，不在非反弹边处理里攀岩/换动作）。
    // 重力关（gravityEnabled=false）或四边重力全关 → 返回 -1（无主重力边，所有边都按非主重力边处理）。
    // 注意：不能用 gravityDir——飞跃中会临时置 0 致其失真；以物理层四个重力开关 + 总开关为准。
    private fun effectiveMainGravityDir(): Int {
        if (!physics.gravityEnabled) return -1
        return when {
            physics.gravityBottom -> 0
            physics.gravityLeft -> 1
            physics.gravityRight -> 2
            physics.gravityTop -> 3
            else -> -1
        }
    }

    /** 进入/保持在某墙（对外接口，内部仅置状态位，不碰重力）。 */
    fun applyClimbGravity() {
        if (climbWall < 0) return
        setClimb(climbWall)
    }

    /** 退出攀爬（拖出/关开关/关重力时调用）：仅清状态位，全局重力自始至终未被攀岩改动，无需还原。 */
    fun restoreBaseGravity() {
        setClimb(-1)
        climbRotation = 0f
        climbFlipX = false
    }

    /**
     * 与「攀岩走壁」开关同步攀爬态：
     * - 开启：若当前未攀爬/未吸附/未拖拽且有重力，则直接进攀爬态（贴当前所靠墙，floor 即 side 0，
     *   符合"即使平地也是爬墙"——静止即攀岩，好动飞跃方能按概率触发跳起）。
     * - 关闭：若处于攀爬态则退出。
     * 绝不碰全局重力，仅维护专用状态位。
     */
    fun syncClimbState(wallClimb: Boolean) {
        // Permission to climb is not permission to steal a physical landing.
        if (!wallClimb && climbWall >= 0) restoreBaseGravity()
    }

    /** 飞跃飞行态：true 时朝 leapTarget 位移，到位后落地该墙并切下一动作 */
    var flying = false

    // 飞跃开关、概率和触发状态都属于 Engine；动画控制器只接收最终选中的 Mode。
    private var leapEnabled = false
    private var leapProbability = 0f
    private var pendingLeapMode: String? = null

    fun setLeapParams(enabled: Boolean, probability: Float) {
        leapEnabled = enabled
        leapProbability = probability.coerceIn(0f, 1f)
        if (!enabled) pendingLeapMode = null
    }

    private fun canStartLeap(): Boolean =
        leapEnabled && wallClimb && !flying &&
            !physics.isDragging && !physics.isThrowing && !physics.isSnapped &&
            !useStaticPool && !forageActive && foodLurePath == null && configuredLureSnap == null

    /** 仅在正常动作自然结束时掷骰；动作名称/其他功能映射不会触发飞跃。 */
    private fun chooseAutomaticLeapMode(): String? {
        if (!canStartLeap() || kotlin.random.Random.nextFloat() >= leapProbability) return null
        val chosen = modeOf("climb", "leap", "leap") ?: return null
        pendingLeapMode = chosen
        return chosen
    }

    /**
     * 自动觅食每帧同步：active=已锁定有效食物且攀岩非吸附；tx/ty=食物中心屏幕坐标。
     * PetService 负责选食物/吃食物，这里只接收目标让 tick 沿墙走向它（不在此判断食物逻辑）。
     */
    fun setForage(active: Boolean, tx: Float, ty: Float) {
        forageActive = active
        forageTargetX = tx
        forageTargetY = ty
        imageManager.forageActive = active
        if (!active) {
            imageManager.forageSelected = false
        }
        if (!active) { forageChosenX = Float.NaN; forageChosenY = Float.NaN }
    }

    /**
     * 自动觅食候选同步：PetService 只负责「过滤本宠物活动范围」并把候选坐标交进来；
     * 「选谁」「往哪走」均由 tick 以【沿墙剩余弧长的两段】直接比较完成，无任何阈值（见 tick）。
     */
    fun setForageCandidates(active: Boolean, xs: FloatArray, ys: FloatArray) {
        forageActive = active
        imageManager.forageActive = active
        if (!active) {
            imageManager.forageSelected = false
        }
        forageCandX = xs
        forageCandY = ys
        if (!active) { forageChosenX = Float.NaN; forageChosenY = Float.NaN }
    }

    /** Food proximity may initiate eating only after the normal action chooser selected forage. */
    fun isForageTravelActive(): Boolean = forageActive && imageManager.forageSelected &&
        (usesFunctionEngine || imageManager.executingForage()) && canTriggerInteraction() && !physics.isSnapped

    /** 是否正在播放强制一次性动作（投食/摸头等插曲）。供 PetService 在自动觅食会话期间判定，桥接 private imageManager。 */
    fun isPlayingForced(): Boolean = imageManager.isPlayingForced()

    /** 求 (fx,fy) 在矩形 [minX,maxX]x[minY,maxY] 周长上的最近点：返回 (side, coord)。
     *  coord 已 coerceIn 到对应墙段（食物在合围区外也能得到合法墙段坐标/拐角），避免宠物走到屏幕外。
     *  距离取绝对值：食物在范围【单边外】时只有一侧为负，minOf 稳定取它（正确）；
     *  但在【对角外】（如左上外）时 dLeft 与 dTop 同为负，旧实现比"谁更负"与"最近墙"无关，
     *  且 fMinX/fMinY 随 ax/ay 每帧微变会让大小关系翻 → footSide 在两面墙间反复跳变 →
     *  footCoord/footArc 跳 → dir 翻脸。取绝对值后对角外也能稳定选"真正垂距最小的墙"。 */
    private fun nearestPerimeterPoint(fx: Float, fy: Float, minX: Float, maxX: Float, minY: Float, maxY: Float): Pair<Int, Float> {
        val dLeft = kotlin.math.abs(fx - minX)      // 贴左墙，coord=fy
        val dRight = kotlin.math.abs(maxX - fx)     // 贴右墙，coord=fy
        val dTop = kotlin.math.abs(fy - minY)       // 贴上墙，coord=fx
        val dBot = kotlin.math.abs(maxY - fy)        // 贴下墙，coord=fx
        val m = minOf(dLeft, dRight, dTop, dBot)
        return when (m) {
            dLeft -> 1 to fy.coerceIn(minY, maxY)
            dRight -> 2 to fy.coerceIn(minY, maxY)
            dTop -> 3 to fx.coerceIn(minX, maxX)
            else -> 0 to fx.coerceIn(minX, maxX)
        }
    }

    /** 周长弧长：以左下角为 0，顺时针（下→右→上→左）累计。side/coord 与 nearestPerimeterPoint 一致。
     *  dir=+1 ≡ +弧长(顺时针)，四墙统一，与 mapLocalToScreen(lw,0,climbSide) 的方向映射一致。 */
    private fun perimeterArc(side: Int, coord: Float, minX: Float, maxX: Float, minY: Float, maxY: Float, W: Float, H: Float): Float {
        return when (side) {
            0 -> coord - minX                    // 下墙：左→右 0..W
            2 -> W + (maxY - coord)              // 右墙：下→上 W..W+H
            3 -> W + H + (maxX - coord)          // 上墙：右→左 W+H..2W+H
            1 -> 2f * W + H + (coord - minY)     // 左墙：上→下 2W+H..2W+2H
            else -> 0f
        }
    }
    private var leapTargetX = 0f
    private var leapTargetY = 0f
    private var leapTargetWall = 0
    // 起飞瞬间所有紧贴墙的集合：既不可作目标墙、也不可作命中墙（排除整组起跳墙）。
    // 角落同时贴两面时全部排除，避免一起飞就判相邻墙→秒落→低概率/100% 反复卡死。
    private var leapLaunchWalls: Set<Int> = emptySet()
    // 落点自由轴随机值（仅起飞后按【起跳墙】边界生成一次，避免每帧重随机导致抖动）
    private var leapFreeX = 0f
    private var leapFreeY = 0f
    // 飞跃固定方向（初始化只算一次，飞行中不再每帧重新瞄准目标点，避免过冲折返抖动）
    private var leapDirX = 0f
    private var leapDirY = 0f
    // 落点/镜像延迟初始化：重力方向(gravityDir=起跳墙)切换后边界需等下一帧重算，
    // 故先倒计时，待边界刷新后再定落点与镜像，避免用旧朝向越界值。
    private var leapTargetInited = false
    /** 飞跃飞行速度(px/s) */
    private val LEAP_FLY_SPEED = 840f

    // 引擎批准飞跃后，从 Functions 获得 Mode 并启动物理飞行。
    // 飞行全程：脚朝向【永远朝手机底部】(gravityDir=0)，不随起跳墙/目标墙变；
    // 镜像只看目标相对原位置的水平方向（目标在右→镜像、在左→不镜像）。落地后进入攀爬态（setClimb）脚朝目标墙。
    private fun startLeapFlight(jumpUp: String, target: Pair<Float, Float>? = null, requestedWall:Int?=null, forForage:Boolean=false) {
  
        val launchTouched = mutableSetOf<Int>().apply {
            if (physics.x <= physics.snapMinX + 0.5f) add(1)   // 左墙
            if (physics.x >= physics.snapMaxX - 0.5f) add(2)   // 右墙
            if (physics.y <= physics.snapMinY + 0.5f) add(3)   // 天花板
            if (physics.y >= physics.snapMaxY - 0.5f) add(0)   // 地板
        }
        val choices = listOf(0, 1, 2, 3) - launchTouched
        if(choices.isEmpty() || (requestedWall!=null && requestedWall !in choices)) return
        takeOverEngineReaction()
        forageFlight=forForage
        forageFlightSpeed=if(forForage) LEAP_FLY_SPEED*forageMultiplier else 0f
        directedLeapPoint = target
        if (!usesFunctionEngine) imageManager.setActiveStateFunction(leapPath)
        imageManager.isFlying = true
        leapLaunchWalls = launchTouched
        leapTargetWall = requestedWall ?: if (target == null) choices.random() else choices.minByOrNull { wall ->
            when (wall) { 1 -> kotlin.math.abs(target.first - physics.snapMinX); 2 -> kotlin.math.abs(target.first - physics.snapMaxX); 3 -> kotlin.math.abs(target.second - physics.snapMinY); else -> kotlin.math.abs(target.second - physics.snapMaxY) }
        } ?: choices.random()
  
        gravityDir = 0
  
  
        physics.isClimbing = false
        climbWall = -1
        climbRotation = 0f
        climbFlipX = false
        flying = true
        physics.inLeapFlight = true   // 物理层跳过重力，替代旧版“四边重力全关”（不再篡改重力开关状态）
        physics.vx = 0f; physics.vy = 0f
        leapTargetInited = false
        onBoundsMaybeDirty?.invoke()   // 立即触发边界重算（重力方向已变）
        physics.suppressBounce = true
        dispatchFunctionEvent("physics.leapStarted")
    }

    // Flight destinations use the world anchor boundary, independent of artwork.
    private fun leapTargetPos(wall: Int): Pair<Float, Float> {
        return when (wall) {
            1 -> physics.snapMinX to leapFreeY
            2 -> physics.snapMaxX to leapFreeY
            3 -> leapFreeX to physics.snapMinY
            else -> leapFreeX to physics.snapMaxY   // 地板：y=maxY（钳到底缘），x 随机
        }
    }

    /** 强制复位（召回）：清除所有动画并切回静坐 sit_clam */
    fun forceReset() {
        takeOverEngineReaction()
        stopTargetMovement(); proximityInside.clear(); previousRoleFacts.clear(); directedLeapPoint = null
        pendingLeapMode = null
        endFoodLure(resume = false)
        clearConfiguredForage()
        forageLurePending=false
        imageManager.forceReset()
        flying = false
        imageManager.isFlying = false
        snapStateEntered = false
        physics.clearSnap()   // 召回同时退出吸附态
        physics.snapSide = 0
        physics.isClimbing = false   // 召回同时退出攀爬态
        physics.climbSide = 0
        // 必须同步 View 层 climbWall：否则出现“climbWall>=0（View 以为在攀岩）而
        // physics.isClimbing=false（物理不锁轴）”的失同步——decideLanding 因 climbWall>=0
        // 永久早退无法纠正，而 导航处理分支在 gravityEnabled=true 下仍运行且 climbSide 陈旧，
        // 垂直轴不被锁、被重力接管，宠物斜着飞出边界。
        climbWall = -1
        physics.inLeapFlight = false
        // 朝向复位：snap/climb 旋转只在各自态每帧刷新，退出后不再更新，必须显式归零，
        // 否则边界重算以残留旋转算包围盒导致地面/贴边判断错误。
        snapRotation = 0f
        snapFlipX = false
        climbRotation = 0f
        climbFlipX = false
        // Refresh the bitmap and anchor as one snapshot *before* Return Home
        // computes physics bounds. Otherwise a fresh summon can still use the
        // previous mode's anchor until its first animation tick, unlike Return Home.
        // This reset is immediately followed by recalcBounds and resetTo by the
        // service; do not emit a transient position from the old bounds here.
        finishForageFlight()
        deliverForageFoodReactions()
        forageLandingWait=false
        dispatchFunctionEvent("role.reset")
        syncCurrentBitmap(notifyPosition = false)
    }

    /** 仅切回静坐 sit_clam（清除一次性动画，但保留吸附态/物理位置），用于移动总开关关闭时进入静坐。 */
    fun enterIdle() {
        if (usesFunctionEngine) dispatchFunctionEvent("state.resume") else imageManager.forceReset()
    }

    /** 飞行中强制停下并切回静坐（用于关闭移动总开关时中断飞跃）：
     *  与正常落地(setClimb)不同——不进攀爬态，直接退出飞行态、清零物理速度、切 sit_clam，
     *  使“关移动=立刻静止”与滚动态关闭移动的表现一致（而非继续飞到目的地才落地）。 */
    fun stopLeapFlightToIdle() {
        pendingLeapMode = null
        if (!flying) return
        flying = false
        physics.inLeapFlight = false   // 恢复重力（不依赖“四边重力全关”残留）
        physics.suppressBounce = false
        physics.vx = 0f; physics.vy = 0f
        leapTargetInited = false
        imageManager.isFlying = false
        finishForageFlight()
        deliverForageFoodReactions()
        if (usesFunctionEngine) dispatchFunctionEvent("state.resume") else imageManager.forceReset()
        onBoundsMaybeDirty?.invoke()   // 重力方向/旋转已复位，触发边界重算
    }

    // 渲染输出（共享画布专用）：由 PetStageView 在同一 onDraw 内统一调用，
    // 使“位图 + 位置”在同一次提交中完成，消除浮窗几何(WMS) 与 View 绘制(RenderThread) 的 vsync 竞态。
    // 调用方负责 canvas.translate 到本宠物窗口左上角；本方法在本地 (0,0)-(width,height) 空间内绘制。
    // Window position is handled by WindowManager. Only changes inside the
    // display buffer need a new draw, even if physics moves the window.
    internal data class DisplayStamp(val bitmap: Bitmap?, val rotation: Float, val flip: Boolean,
                                     val alpha: Float, val scale: Float, val border: Boolean,
                                     val anchor: Pair<Int, Int>?, val w: Int, val h: Int)
    internal fun displayStamp() = DisplayStamp(currentBitmap, stateRotation, renderFlipX, petAlpha,
        scaleFactor, showImageBorder, if (showImageBorder) currentFrameAnchor else null, lastFrameW, lastFrameH)

    fun render(canvas: Canvas) {
        val (fw, fh) = getBaseBitmapSize()
        val rs = computeRenderState() ?: return
        val dw = rs.dw
        val dh = rs.dh
        val left = rs.left
        val top = rs.top
        canvas.save()
        // 重力朝向：绕窗口中心旋转画布，使宠物“脚朝重力方向”（含 sit 等静态动作）。
        // 旋转在当前帧中心进行，浮窗位置由 physics 决定、图仅绕自身中心转，姿态正确且不重排。
        // 吸附态以 snapSide 为唯一方向来源（snapRotation 已在 updateAnimByState 的 isSnapped
        // 分支按贴附边赋值），【不叠加】拖动期可能被体感污染的 gravityRotation，避免吸附后方向异常。
        // 注意：非吸附态使用 gravityRotation，不再读取/写入 snapRotation（旧实现会顺手 snapRotation=0f，
        // 属于 onDraw 副作用，已移除，避免与命中判定在同一帧读到不同中间状态）。
        if (rs.rotation != 0f) {
            // 所有动作（含 ROLL）统一绕【窗口/矩形框中心】旋转，与 rotateOffsetWith 默认一致。
            // ROLL 为球状对称图，居中填充使图中心=窗口中心，绕窗口中心旋转即图绕自身中心自转，
            // 视觉静止、浮窗不抖；锚点(脚)用真实值随旋转角在定位中同步更新（rotateOffsetWith 已含）。
            canvas.rotate(rs.rotation, rs.cx, rs.cy)
        }
        // 镜像：吸附态用专属 snapFlipX（反向随机、隔离全局 flipX）；非吸附态用全局 flipX。
        // 两者互斥（吸附态不读 flipX），退出吸附后 snapFlipX 不再应用，零状态残留。
        if (rs.flip) {
            // 水平镜像：以中心为轴翻转画布（对齐 PC transform_flag 左右随机朝向），叠加在重力旋转之上
            canvas.scale(-1f, 1f, rs.cx, rs.cy)
        }
        // 透明度折进位图绘制（窗口本身 alpha=1 不透明），避免对每帧移动的显示窗用 View.setAlpha
        // 触发合成器每帧重建半透明离屏层导致拖拽卡顿。
        paint.alpha = (petAlpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawBitmap(rs.bmp, null,
            android.graphics.RectF(left, top, left + dw, top + dh), paint)
        paint.alpha = 255
        canvas.restore()
        // ===== 显示边框：图片窗口黑细线描边 + 脚锚点十字（横线同宽、纵线同高，锚点处交叉）=====
        if (showImageBorder) {
            val bp = android.graphics.Paint().apply {
                color = 0xFF000000.toInt()
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 1.5f
            }
            // 图片窗口矩形（固定整帧，用于判断图片显示位置是否准确）
            canvas.drawRect(1.5f, 1.5f, fw - 1.5f, fh - 1.5f, bp)
            // 脚锚点（图片窗口内坐标）：横线同宽、纵线同高，交叉于锚点。
            // 用红白黑白红交替细线（由外到内 5 层叠绘）突出十字，便于在任意底色上辨识锚点。
            val (ax, ay) = getBaseAnchorScaled()
            val anchorPaints = listOf(
                0xFFFF0000.toInt() to 5f,   // 红(外)
                0xFFFFFFFF.toInt() to 4f,   // 白
                0xFF000000.toInt() to 3f,   // 黑
                0xFFFFFFFF.toInt() to 2f,   // 白
                0xFFFF0000.toInt() to 1f    // 红(内)
            ).map { (c, w) ->
                android.graphics.Paint().apply {
                    color = c
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = w
                    isAntiAlias = true
                }
            }
            for (p in anchorPaints) {
                canvas.drawLine(1.5f, ay, fw - 1.5f, ay, p)   // 横线贯穿整框宽
                canvas.drawLine(ax, 1.5f, ax, fh - 1.5f, p)   // 纵线贯穿整框高
            }
        }
        // ===== 控制边框已迁移到 PetStageView.onDraw（绝对坐标、按需绘制，独立于显示窗）=====
        // 此处不再绘制控制边框，避免借显示窗局部坐标导致 CORE 脚盒与显示窗错位。
    }

    // 控制窗本身默认不自绘（透明触摸目标）；仅调试开启控制边框时画红框，几何与控制窗严格同源：
    // 画布 (0,0) 即控制窗左上，故 drawRect(0,0,width,height) 正好框住命中区（CORE=脚盒 / 其余=整帧）。
    // 这样不依赖显示窗，CORE 脚盒也不会与整帧位图错位，且 hideStage 时仍可见。
    override fun onDraw(canvas: Canvas) {
        if (!showControlBorder) return
        val paint = Paint().apply {
            color = 0xFFFF0000.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 4f
            isAntiAlias = true
        }
        val w = width.toFloat()
        val h = height.toFloat()
        // 缩进半笔宽，避免描边被窗口边缘裁掉
        canvas.drawRect(2f, 2f, (w - 2f).coerceAtLeast(2f), (h - 2f).coerceAtLeast(2f), paint)
    }

    /** Explicit attachment uses the current activity bounds, not the drag-release distance. */
    private fun attachToEdge(requested: Int) {
        val x = physics.x
        val y = physics.y
        val side = if (requested == -1) physics.nearestEnabledSnapSide(x,y) else requested
        if (side !in 0..3) return
        takeOverEngineReaction()
        stopTargetMovement()
        endFoodLure(false)
        if (flying) stopLeapFlightToIdle()
        clearConfiguredForage()
        forageLandingWait = false
        forageLurePending = false
        restoreBaseGravity()
        imageManager.interruptConfiguredPlayback()
        physics.isDragging = false
        physics.snapTo(side)
        snapRotation = dirToRotation(side)
        snapFlipX = false
        onBoundsMaybeDirty?.invoke()
        // Keep the previous tangential coordinate, clamped using the new
        // attached orientation rather than the previous frame's dimensions.
        if (side == 0 || side == 3) {
            physics.x = x.coerceIn(physics.minX, physics.maxX)
            physics.y = if (side == 0) physics.maxY else physics.minY
        } else {
            physics.y = y.coerceIn(physics.minY, physics.maxY)
            physics.x = if (side == 1) physics.minX else physics.maxX
        }
        onPositionChanged?.invoke(physics.x, physics.y)
    }

    private fun detachForDrag() {
        val wasSnapped = physics.isSnapped
        physics.clearSnap()
        if (wasSnapped) {
            physics.snapSide = 0; snapRotation = 0f; snapFlipX = false
            onSnapExit?.invoke()
        }
    }

    /** Physical input is complete even when the pack contains no input functions. */
    private fun beginPhysicalDrag() {
        takeOverEngineReaction()
        imageManager.interruptConfiguredPlayback()
        detachForDrag()
        snapStateEntered = false
        restoreBaseGravity()
        flying = false
        pendingLeapMode = null
        physics.inLeapFlight = false
        physics.suppressBounce = false
        imageManager.isFlying = false
        finishForageFlight()
        deliverForageFoodReactions()
        forageLandingWait=false
        clearConfiguredForage()
        endFoodLure(false)
        physics.isThrowing = false
        physics.vx = 0f
        physics.vy = 0f
        physics.isDragging = true
        if (!usesFunctionEngine) imageManager.resumeState(null)
    }

    private fun startPhysicalThrow(vx: Float, vy: Float, coefficient: Float) {
        physics.throwWith(vx * coefficient, vy * coefficient)
        enterTiltRoll(force = true)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 像素级命中：透明区域恒定不可点击，直接放行穿透（return false 且不进入任何消费逻辑）。
        // 必须放在最前，避免 gestureDetector 或其它分支对透明区 DOWN 也产生消费。
        lastAction = when (event.action) {
            MotionEvent.ACTION_DOWN -> 0
            MotionEvent.ACTION_MOVE -> 1
            MotionEvent.ACTION_UP -> 2
            else -> -1
        }
        // 命中模式：像素(全框+alpha) / 边界(整窗) / 核心(脚底盒 OBB)。
        // 像素/边界窗口为整帧（全屏画布显示），核心窗口缩到脚盒（控制层几何，见 controlWindowRect）。
        when (hitMode) {
            ConfigDefaults.HIT_PIXEL -> {
                if (event.action == MotionEvent.ACTION_DOWN && !isHitOnPet(event.x, event.y)) {
                    hitDownConsumed = false // 透明起点：本次手势不消费，后续 MOVE/UP 忽略
                    invalidate() // 刷新绿/红边框显示
                    return false
                }
            }
            ConfigDefaults.HIT_CORE -> {
                if (event.action == MotionEvent.ACTION_DOWN) {
                    if (!isCoreHit(event.x, event.y)) {
                        hitDownConsumed = false // 脚盒外：穿透
                        invalidate()
                        return false
                    }
                    hitDownConsumed = true
                }
            }
            else -> { // HIT_BOUNDARY：整窗命中
                if (event.action == MotionEvent.ACTION_DOWN) hitDownConsumed = true
            }
        }
        if (!usesFunctionEngine) gestureDetector.onTouchEvent(event)
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                hitDownConsumed = true // 命中起点：允许后续拖拽/提起
                dragging = false
                // 注意：此处【不】退出飞跃/攀岩态。旧逻辑在 DOWN 就清 climbing/flying，
                // 导致攀岩态下用户仅“按下准备双击”就先被清掉攀爬态→恢复重力→宠物掉下来（单击也掉）。
                // 爬岩/飞跃态的退出应只在真正拖拽(ACTION_MOVE 超过阈值)时发生，见 MOVE 分支。
                movedDuringPress = false
                pressing = true
                longPressTriggered = false
                longPressConsumed = false
                if (usesFunctionEngine) beginAuthoredPress()
                lastTouchX = event.rawX
                lastTouchY = event.rawY
                lastMoveX = event.rawX
                lastMoveY = event.rawY
                lastMoveTime = SystemClock.uptimeMillis()
                // 注意：此处【不】立即设 physics.isDragging=true。
                // 旧逻辑在 DOWN 就设 isDragging，导致长按期间被 updateAnimByState 切到 LIFT_UP（提起）
                // 而松手若未移动则既不抛掷也不恢复，使 LIFT_UP 永久滞留（提起卡死）。
                // 改为仅在 MOVE 超过阈值（真正拖拽）时才设 isDragging，长按期间宠物保持当前动作。
                // 抓取偏移：按下时窗口左上角 - 手指位置（保持抓取点相对图片不变，拖拽不跳）
                grabOffsetX = physics.x - event.rawX
                grabOffsetY = physics.y - event.rawY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                // 守卫：透明起点（未命中）的手势，即使系统仍派发 MOVE 也不消费、不改位置
                if (!hitDownConsumed) return true
                val dx = event.rawX - lastTouchX
                val dy = event.rawY - lastTouchY
                if (abs(dx) > 2 || abs(dy) > 2) movedDuringPress = true
                // 明显移动 -> 视为拖拽而非长按：取消本次长按打开（需求：长按后移开则不打开菜单）
                if (abs(dx) > 8 || abs(dy) > 8) {
                    if (!dragging) {
                        onDragStateChanged?.invoke(true)  // 提起开始
                        // 真正进入拖拽：退出飞跃/攀岩态（仅清状态位，全局重力自始未被攀岩改动）。
                        // 仅在此时退出，避免“按下准备双击/单击”就误清攀爬态导致掉墙。
                        beginPhysicalDrag()
                        if (usesFunctionEngine) { clearHold(); cancelTapSequence() }
                        dispatchFunctionEvent("input.dragStart")
                    }
                    dragging = true
                    if (!usesFunctionEngine) imageManager.forageSelected = false
                    longPressTriggered = false
                }
                // 速度采样（用于抛掷初速）。静止模式(移动关闭)时拖动即静止，不采样/不赋予抛掷速度。
                val now = SystemClock.uptimeMillis()
                val dt = (now - lastMoveTime) / 1000f
                if (!useStaticPool) {
                    // 仅真实拖拽(dragging)时采样，避免长按微抖污染；
                    // dt 用 max(...,1ms) 防止相邻事件间隔 <1ms 导致 dt≈0 跳过采样，
                    // 否则快速甩动时若某次 dt 恰好为 0，vx/vy 会沿用陈旧值甚至保持 0。
                    if (dragging && movedDuringPress && dt > 0f) {
                        physics.vx = (event.rawX - lastMoveX) / dt
                        physics.vy = (event.rawY - lastMoveY) / dt
                    }
                } else {
                    // 静止模式(移动关闭)：拖动期间速度恒为 0，松手即静止
                    physics.vx = 0f
                    physics.vy = 0f
                }
                lastMoveX = event.rawX
                lastMoveY = event.rawY
                lastMoveTime = now
                if (dragging) {
                    // 锚点跟随手指（保持抓取点相对图片不变）：锚点 = 手指 + 抓取偏移
                    val ax = event.rawX + grabOffsetX
                    val ay = event.rawY + grabOffsetY
                    onPositionChanged?.invoke(ax, ay)
                }
                lastTouchX = event.rawX
                lastTouchY = event.rawY
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // 守卫：透明起点（未命中）的手势，UP/CANCEL 不执行任何拖拽结束逻辑
                if (!hitDownConsumed) return true
                pressing = false
                if (usesFunctionEngine) endAuthoredPress(event.action == MotionEvent.ACTION_CANCEL)
                physics.isDragging = false
                if (dragging) {
                    onDragStateChanged?.invoke(false)
                    // 松手手指坐标：用窗口自身 LayoutParams + 本地事件，落回【窗口放置帧】，
                    // 与 recalcBoundsFor/getScreenBounds 算出的 snapMinY… 同源（FLAG_LAYOUT_NO_LIMITS 下
                    // 窗口放置帧原点=物理顶(0,0)，而触摸事件帧原点在状态栏之下，两帧 Y 差一个状态栏高度）。
                    // 若用 event.rawX/rawY（触摸帧）会与边界偏移线坐标系不一致，表现为顶部吸附带偏小、
                    // 底部偏大（下为正偏移）。X 也一并统一，消除左右隐患。
                    val lp = layoutParams as android.view.WindowManager.LayoutParams
                    val fx = lp.x + event.x
                    val fy = lp.y + event.y
                    val releasedVx = physics.vx
                    val releasedVy = physics.vy
                    val cancelled = event.action == MotionEvent.ACTION_CANCEL
                    val snapSide = physics.nearestSnapSide(fx, fy)
                    val canSnap = !cancelled && physics.shouldSnap(fx, fy)
                    dragging = false
                    activeDragFunction = null
                    // Settings and physics own the normal release. Events describe its
                    // result; the payload retains the measured release velocity.
                    when {
                        canSnap && snapSide in 0..3 -> physics.snapTo(snapSide)
                        !cancelled && !useStaticPool && physics.throwEnabled ->
                            startPhysicalThrow(releasedVx, releasedVy, physics.throwCoeff)
                        else -> {
                            physics.vx = 0f
                            physics.vy = 0f
                            physics.isThrowing = false
                        }
                    }
                    val before = imageManager.configuredPlaybackSerial
                    dispatchFunctionEvent("input.dragEnd", mapOf(
                        "canSnap" to canSnap,
                        "snapSide" to snapSide,
                        "vx" to releasedVx, "vy" to releasedVy
                    ))
                    if (!physics.isSnapped && !physics.isThrowing && !physics.isDragging &&
                        !flying && imageManager.configuredPlaybackSerial == before) {
                        if (usesFunctionEngine) {
                            imageManager.setActiveStateFunction(null)
                            dispatchFunctionEvent("state.resume")
                        } else imageManager.resumeState(null)
                    }
                } else if (longPressTriggered) {
                    // 有效长按且松手时未明显移动 -> 打开菜单（需求：振动后若未取消则打开）
                    longPressTriggered = false
                    onTap?.invoke()        // 先置顶本宠，使其在被压住时也能稳定交互
                    onLongPress?.invoke()
                } else {
                    // 纯点击/短按（非拖拽、非长按）：若因历史原因停在 LIFT_UP，复位避免卡死
                    if (!usesFunctionEngine && imageManager.executingDragFunction() && !physics.isDragging) {
                        imageManager.resumeState(if (physics.isSnapped) snapPoolPath else null)
                    }
                    onTap?.invoke()        // 轻点置顶本宠，多宠物时让被压住的宠物下次可被点中
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        clearHold(); cancelTapSequence(); pressing=false
        imageManager.cancelRendering()
        imageManager.clearCache()
    }

    // 主动进入翻滚：置物理抛掷态（复用抛掷生命周期，落地后由 onThrowEnd 播 JUMP_DOWN 收尾），
    // 并切到 ROLL 动画。
    // 两个触发来源：
    //  1) 体感下“脚朝向突变”掩盖姿态硬切（dir 传入）：仅在非拖拽且当前未处于抛掷/翻滚时生效。
    //  2) 拖拽松手抛投（force=true）：用户期望“松手即 ROLL，与速度无关”，故即使 isThrowing
    //     已被 throwWith 置位也强制进入，不受速度阈值/冷却限制。
    // dir：可选的目标脚朝向。传入时在【切好 ROLL 之后】再设置，避免先改 gravityRotation 导致
    // 旧模式（非对称）帧被新旋转角硬转一帧“闪一下”，再才切到居中对称的 ROLL 帧。
    internal fun enterTiltRoll(dir: Int? = null, force: Boolean = false) {
        // 吸附态/攀岩态：只允许“用户手动拉出/召回/拖拽”退出，任何重力/方向/体感变化触发的翻滚都忽略，
        // 否则体感重力改变脚朝向会误触发 ROLL 把贴墙宠物扯下墙。
        if (physics.isSnapped || physics.isClimbing) return
        if (physics.isDragging || (physics.isThrowing && !force)) return
        if (hasEngineReaction() && !force) return
        if (force) takeOverEngineReaction()
        if (usesFunctionEngine) imageManager.interruptConfiguredPlayback()
        physics.beginTiltRoll()
        endFoodLure(resume = false)
        clearConfiguredForage()
        // 每一次真正进入翻滚，都从功能池选取并重新开始一次播放。
        // 即使此前其他功能正好播放了同一个 Mode，也不能沿用其旧帧或动作链。
        // 进入之后由 Controller 在链自然结束时继续从 touch/roll 选择，不逐帧重置。
        imageManager.setActiveStateFunction(null)
        dispatchFunctionEvent("physics.rollEntered")
        // 先切 ROLL（居中对称，旋转外观不变），再改方向：下一帧 onDraw 直接看到 ROLL+新朝向，
        // 不会让旧模式帧先被新旋转角硬转一帧。
        if (dir != null) gravityDir = dir
    }
}
