package com.cx.cakepet

import org.json.JSONObject
import kotlin.math.abs
import kotlin.random.Random

/** Per-role history, advanced only by actual ambient playback. */
internal class IdleRhythm(private val random:Random=Random.Default) {
    private enum class Phase { ENTRY, HOLD, ACCENT, SETTLE, REST, WAKE }
    private var phase=Phase.ENTRY
    private var lastAccent:String?=null
    private val visited=mutableSetOf<String>()
    private var pendingRest:String?=null
    private var lastRest:String?=null
    private var fullCycle=false
    private var quiet=0L
    private var pool=emptyList<String>()
    private var climbing=false
    fun reset(){ phase=Phase.ENTRY;pendingRest=null;fullCycle=false;quiet=0L;pool=emptyList();lastAccent=null }
    fun advance(ms:Long){ quiet=(quiet+ms).coerceAtMost(86400000L) }
    fun same(modes:List<String>,wall:Boolean)=pool==modes && climbing==wall

    data class Pick(val mode:String,val holdMs:Long=0)
    fun choose(modes:List<String>,definition:JSONObject,mood:Double,wall:Boolean,playable:(String)->Boolean):Pick {
        if(!same(modes,wall)) reset()
        pool=modes;climbing=wall
        val plan=definition.getJSONObject("idleRhythm")
        val edge="探头" in modes
        fun valid(key:String)=EngineRegistry.strings(plan.optJSONArray(key)).filter(playable)
        fun duration():Long {
            val range=plan.optJSONArray("steadyMs")
            val min=(range?.optLong(0,16000L)?:16000L).coerceIn(1000L,3600000L)
            val max=(range?.optLong(1,32000L)?:32000L).coerceIn(min,3600000L)
            return random.nextLong(min,max+1)
        }
        if(phase==Phase.SETTLE){
            val next=pendingRest
            pendingRest=null
            if(next!=null&&playable(next)){phase=Phase.REST;return Pick(next)}
            phase=Phase.HOLD
        }
        if(phase==Phase.REST){
            if(random.nextDouble()<plan.optDouble("againChance",0.0)){
                valid("restModes").filter{it!=lastRest}.randomOrNull(random)?.let {lastRest=it;return Pick(it)}
            }
            quiet=0
            if(!fullCycle)valid("wakeModes").randomOrNull(random)?.let { return Pick(it).also { phase=Phase.WAKE } }
        }
        if(phase==Phase.HOLD){
            if(!edge&&!wall&&mood > -7&&quiet>=plan.optLong("restAfterMs",90000L).coerceIn(1000,3600000)){
                if(random.nextDouble()>=plan.optDouble("sleepChance",1.0)){
                    quiet=0
                    return Pick("静坐".takeIf(playable) ?: modes.first(),duration())
                }
                phase=Phase.REST
                val rest=valid("restModes")
                fullCycle=false
                if(rest.isEmpty())return Pick("趴着",duration())
                if(plan.optJSONArray("completeRestModes")==null)return Pick(rest.random(random))
                val options=rest.filterNot { it in visited }.ifEmpty {
                    visited.clear()
                    rest.filterNot { it==lastRest }.ifEmpty { rest }
                }
                val sleep=options.random(random)
                visited.add(sleep);lastRest=sleep
                fullCycle=sleep in valid("completeRestModes")
                val intro=valid("settleModes").filterNot { it==lastAccent }
                if(fullCycle||intro.isEmpty())return Pick(sleep)
                phase=Phase.SETTLE;pendingRest=sleep
                return Pick(intro.random(random))
            }
            val p=plan.optDouble("accentChance",0.35).coerceIn(0.0,1.0)
            val chance=when { edge->0.18; abs(mood)>=3->minOf(1.0,p+0.20);else->p }
            if(random.nextDouble()<chance){
                val low=EngineRegistry.strings(plan.optJSONArray("lowMoodOnly"))
                val anchors=setOf("静坐","趴着","探头")
                var choices=modes.filter { it !in anchors && (mood<=-3 || it !in low) }
                if(!edge&&!wall){
                    val band=EngineRegistry.objects(definition.optJSONArray("idlePools")).firstOrNull {
                        mood in it.optDouble("from")..it.optDouble("to")
                    }
                    val themed=EngineRegistry.strings(band?.optJSONArray("modes")).filter { it !in anchors && playable(it) }
                    if(themed.isNotEmpty()&&random.nextDouble()<0.8)choices=themed
                }
                val quietModes=valid("quietModes")
                if(!edge&&!wall&&mood==0.0&&quietModes.isNotEmpty()&&random.nextDouble()<0.4)choices=quietModes
                val walks=valid("walkModes")
                if(!edge && mood>=0 && plan.has("walkChance")){
                    val prefer=random.nextDouble()<plan.optDouble("walkChance",.46)
                    choices=choices.filter{(it in walks)==prefer}.ifEmpty { choices }
                }
                choices.filter { it!=lastAccent }.randomOrNull(random)?.let {
                    phase=Phase.ACCENT;lastAccent=it
                    return Pick(it)
                }
            }
        }
        if(phase==Phase.HOLD)lastAccent=null
        val prone=!edge&&!wall&&phase!=Phase.ENTRY&&random.nextDouble()<(if(mood<=-3)0.65 else 0.32)
        phase=Phase.HOLD
        return Pick(when {edge->"探头";prone->"趴着";else->"静坐"},duration())
    }
}
