package com.cx.cakepet

import org.json.JSONObject
import kotlin.math.abs
import kotlin.random.Random

/** Per-role history, advanced only by actual ambient playback. */
internal class IdleRhythm(private val random:Random=Random.Default) {
    private enum class Phase { ENTRY, HOLD, ACCENT, REST, WAKE }
    private var phase=Phase.ENTRY
    private var lastAccent:String?=null
    private var quiet=0L
    private var pool=emptyList<String>()
    private var climbing=false
    fun reset(){ phase=Phase.ENTRY;quiet=0L;pool=emptyList();lastAccent=null }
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
        if(phase==Phase.REST){
            quiet=0
            valid("wakeModes").randomOrNull(random)?.let { return Pick(it).also { phase=Phase.WAKE } }
        }
        if(phase==Phase.HOLD){
            if(!edge&&!wall&&mood > -7&&quiet>=plan.optLong("restAfterMs",90000L).coerceIn(1000,3600000)){
                phase=Phase.REST
                val rest=valid("restModes").randomOrNull(random)
                return if(rest==null)Pick("趴着",duration()) else Pick(rest)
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
