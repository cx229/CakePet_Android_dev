package com.cx.cakepet

import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONObject

internal class GameplayPanel(private val host:AppCompatActivity,private val role:String) {
    private val ui=StudioStyle(host)
    fun snapshot(c:PetConfigData)=JSONObject().apply {
        put("throwEnabled",c.throwEnabled);put("gravityEnabled",c.gravityEnabled);put("reboundEnabled",c.reboundEnabled)
        put("autoForage",c.autoForage);put("wallClimb",c.wallClimb);put("leapEnabled",c.leapEnabled)
        put("moveEnabled",c.moveEnabled);put("feedingEnabled",c.feedingEnabled);put("thinkingEnabled",c.thinkingEnabled)
        put("snapEnabled",c.snapEnabled);put("feedGrowEnabled",c.feedGrowEnabled);put("forageLeap",c.forageLeap)
        put("forageLeapProbability",c.forageLeapProbability.toDouble())
    }
    companion object {
        suspend fun activate(ctx:android.content.Context,role:String,b:Behavior130) {
            val s=b.settings
            PetConfig.forRole(ctx,role).update { c->
                c.copy(throwEnabled=s.optBoolean("throwEnabled",c.throwEnabled),
                    gravityEnabled=s.optBoolean("gravityEnabled",c.gravityEnabled),
                    reboundEnabled=s.optBoolean("reboundEnabled",c.reboundEnabled),
                    moveEnabled=s.optBoolean("moveEnabled",c.moveEnabled),
                    feedingEnabled=s.optBoolean("feedingEnabled",c.feedingEnabled),
                    feedGrowEnabled=s.optBoolean("feedGrowEnabled",c.feedGrowEnabled),
                    autoForage=s.optBoolean("autoForage",c.autoForage),
                    wallClimb=s.optBoolean("wallClimb",c.wallClimb),
                    leapEnabled=s.optBoolean("leapEnabled",c.leapEnabled),
                    forageLeap=s.optBoolean("forageLeap",c.forageLeap),
                    forageLeapProbability=s.optDouble("forageLeapProbability",c.forageLeapProbability.toDouble()).coerceIn(0.0,1.0).toFloat(),
                    thinkingEnabled=s.optBoolean("thinkingEnabled",c.thinkingEnabled),
                    snapEnabled=s.optBoolean("snapEnabled",c.snapEnabled))
            }
        }
    }
    fun open(){
        host.startActivity(android.content.Intent(host,GameplayActivity::class.java).putExtra("role_id",role))
    }
    fun bind(button:TextView,settings:Boolean=false){
        host.lifecycleScope.launch {
            val result=withContext(Dispatchers.IO){runCatching{Behavior130.load(host,role)}.getOrNull()}
            if(result==null || result.second.choices.isEmpty()){button.visibility=View.GONE;return@launch}
            val b=result.second
            button.visibility=View.VISIBLE
            button.text=b.profile.optString("name",b.id)
            button.contentDescription="玩法与互动，当前"+button.text
            button.background=android.graphics.drawable.InsetDrawable(studioShape(ui.soft,ui.dp(16)),0,ui.dp(7),0,ui.dp(7))
            button.setOnClickListener { open() }
            if(settings){
                val sections=mapOf("motion" to R.id.row_movement,"snap" to R.id.row_snap_mode,
                    "feed" to R.id.row_feeding_mode,"forage" to R.id.row_forage,
                    "random" to R.id.row_random_mode,"thinking" to R.id.row_thinking_mode)
                for((key,id) in sections){
                    val controls=b.localModules.filter{ key in b.modules.obj(it).names("sections") }
                    val hide=key in b.hidden || controls.isNotEmpty() && controls.none{it in b.active}
                    host.findViewById<View>(id)?.visibility=if(hide)View.GONE else View.VISIBLE
                }
            }
        }
    }
}
