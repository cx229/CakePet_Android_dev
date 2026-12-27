package com.cx.cakepet

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

internal class RoleAutomation(private val emit: (String, Map<String,Any?>) -> Unit) {
    companion object {
        val parameterizedEvents = setOf("config.changed","input.clicks","input.holdReached","input.holdReleased","food.unreachable","time.minute","timer.ended","environment.appEntered","environment.appLeft","physics.edgeEntered","physics.edgeLeft")
        fun compare(key: String, op: String, value: Any) = JSONObject().put("compare",JSONArray().put("[$key]").put(op).put(value))
        fun validTimerName(name: String) = name.isNotBlank() && name.length <= 80 && name.none { it in ".[]" }
        fun expand(node: JSONObject): JSONObject? {
            node.optJSONObject("timeRange")?.let {
                val a=it.optInt("start",-1); val b=it.optInt("end",-1)
                if(a !in 0..1439 || b !in 0..1439) return null
                return JSONObject().put(if(a<=b) "all" else "any",JSONArray()
                    .put(compare("self.timeMinute",">=",a)).put(compare("self.timeMinute","<=",b)))
            }
            node.optJSONObject("timerState")?.let {
                val name=it.optString("name"); val field=it.optString("field")
                val value=it.opt("value") ?: return null
                if(!validTimerName(name) || field !in setOf("state","remaining")) return null
                return compare("self.timers.$name.$field",it.optString("op","=="),value)
            }
            return null
        }
    }
    private data class Timer(var deadline: Long, var remainingMs: Long, var state: String)
    private val timers = linkedMapOf<String,Timer>()
    private var lastMinute: String? = null
    private var lastDate: String? = null
    private val emittedMinutes=linkedSetOf<String>()
    private var lastPoll = 0L
    private var environment: Map<String,Any?>? = null
    private var appSince = SystemClock.elapsedRealtime()
    private var lastConfirmedApp: String? = null
    private var appSuspendedAt: Long? = null
    var minute = 0; private set
    var weekday = 1; private set
    var date = ""; private set
    fun reset() { timers.clear(); lastMinute=null; lastDate=null; emittedMinutes.clear(); lastPoll=0; appSince=SystemClock.elapsedRealtime(); appSuspendedAt=null; lastConfirmedApp=environment?.get("appPackage") as? String }
    fun bind(registry: EngineRegistry) {
        registry.variable("self.timeMinute") { minute }
        registry.variable("self.weekday") { weekday }
        registry.variable("self.date") { date }
        registry.variable("self.timers") { timers.mapValues { (_,t) -> mapOf("state" to t.state,"remaining" to remaining(t)/1000.0) } }
        listOf("appPackage","appName","keyboard","orientation","screenOn","battery","charging","darkMode").forEach { key ->
            registry.variable("self.$key") { environment?.get(key) }
        }
        registry.variable("self.appSeconds") { if (environment?.get("appPackage") == null) null else (SystemClock.elapsedRealtime()-appSince)/1000.0 }
        listOf("start","stop","pause","resume").forEach { op ->
            registry.action("timer.$op") { a,c ->
                val name=(c.value(a.opt("timer")) as? String)?.trim() ?: return@action
                if(!validTimerName(name)) return@action
                val now=SystemClock.elapsedRealtime()
                when(op) {
                    "start" -> {
                        val sec=c.number(a.opt("seconds"))?.takeIf { it in 0.1..31536000.0 } ?: return@action
                        if(name !in timers && timers.size>=128) return@action
                        val ms=(sec*1000).toLong()
                        timers[name]=Timer(now+ms,ms,"running")
                    }
                    "stop" -> timers[name]?.apply { state="stopped"; remainingMs=0 }
                    "pause" -> timers[name]?.takeIf { it.state=="running" }?.apply { remainingMs=remaining(this); state="paused" }
                    "resume" -> timers[name]?.takeIf { it.state=="paused" }?.apply { deadline=now+remainingMs; state="running" }
                }
                c.updateValue("self.timers",timers.mapValues { (_,t) -> mapOf("state" to t.state,"remaining" to remaining(t)/1000.0) })
            }
        }
    }
    private fun remaining(t: Timer): Long = if(t.state=="running") (t.deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0) else t.remainingMs
    fun poll() {
        val now=SystemClock.elapsedRealtime()
        if(now-lastPoll>=250) {
            lastPoll=now
            val c=Calendar.getInstance()
            minute=c.get(Calendar.HOUR_OF_DAY)*60+c.get(Calendar.MINUTE)
            weekday=(c.get(Calendar.DAY_OF_WEEK)+5)%7+1
            date="%04d-%02d-%02d".format(java.util.Locale.ROOT,c.get(Calendar.YEAR),c.get(Calendar.MONTH)+1,c.get(Calendar.DAY_OF_MONTH))
            val key="$date/$minute"
            val oldDate=lastDate; val oldMinute=lastMinute
            lastDate=date; lastMinute=key
            if(oldDate!=null && oldDate!=date) emit("time.dateChanged",emptyMap())
            if(oldMinute!=null && oldMinute!=key && emittedMinutes.add(key)) emit("time.minute",mapOf("minute" to minute,"weekday" to weekday))
            if(emittedMinutes.size>3000) emittedMinutes.remove(emittedMinutes.first())
        }
        val expired=timers.filterValues { it.state=="running" && it.deadline<=now }.keys.toList()
        expired.forEach { name ->
            val t=timers[name] ?: return@forEach
            if(t.state!="running" || t.deadline>now) return@forEach
            t.state="ended"; t.remainingMs=0
            emit("timer.ended",mapOf("timer" to name))
        }
    }
    fun updateEnvironment(next: Map<String,Any?>) {
        val old=environment
        if(old==next) return
        environment=next
        val a=lastConfirmedApp
        val b=next["appPackage"] as? String
        val now=SystemClock.elapsedRealtime()
        if(next["appTracking"]==false) {
            lastConfirmedApp=null; appSuspendedAt=null; appSince=now
        } else if(b==null) {
            if(appSuspendedAt==null) appSuspendedAt=now
        } else {
            if(a!=b) appSince=now
            else appSuspendedAt?.let { appSince+=now-it }
            appSuspendedAt=null
            lastConfirmedApp=b
        }
        if(old==null) return
        if(a!=null && b!=null && a!=b && next["appTracking"]!=false) {
            emit("environment.appLeft",mapOf("package" to a))
            emit("environment.appEntered",mapOf("package" to b))
            emit("environment.appChanged",mapOf("oldPackage" to a,"package" to b))
        }
        fun transition(key:String,on:String,off:String) {
            val before=old[key] as? Boolean; val after=next[key] as? Boolean
            if(before!=null && after!=null && before!=after) emit(if(after) on else off,emptyMap())
        }
        transition("keyboard","environment.keyboardShown","environment.keyboardHidden")
        transition("charging","environment.chargingStarted","environment.chargingStopped")
        transition("screenOn","environment.screenOn","environment.screenOff")
        if(old["orientation"]!=next["orientation"] && old["orientation"]!=null) emit("environment.orientationChanged",mapOf("orientation" to next["orientation"]))
        if(old["battery"]!=next["battery"] && old["battery"]!=null && next["battery"]!=null) emit("environment.batteryChanged",mapOf("battery" to next["battery"]))
    }
}
