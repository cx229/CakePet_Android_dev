package com.cx.cakepet

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedFunctionsTest {
    // Exercise the original Android 1.21 defaults and migration as installed.
    private fun pack()=java.util.zip.GZIPInputStream(File("src/main/assets/legacy-121.gz").inputStream()).bufferedReader().use{JSONObject(it.readText())}

    @Test fun platformBeforeEvaluation() {
        val doc=pack()
        val fs=doc.getJSONObject("functions")
        val original=doc.toString()
        val local=FunctionSwitches.runtime(doc).getJSONObject("functions")
        assertFalse(local.has("f_mouse_walk"))
        assertTrue(local.has("f_landscape_home"))
        assertTrue(local.has("f019"))
        assertEquals(original,doc.toString())
        val entry=fs.getJSONObject("f019")
        entry.put("platform","windows")
        assertFalse(FunctionSwitches.effective(doc,entry))
        entry.put("platform","all")
        assertTrue(FunctionSwitches.effective(doc,entry))
        assertFalse(fs.has("f_pat_simple"))
        assertFalse(doc.getJSONObject("rules").has("r_pat_choice"))
    }

    @Test fun patReactions() {
        val doc=pack()
        // This registry only binds the gesture under test. Do not register
        // unrelated physics, food or home screen events in a JVM unit test.
        doc.put("functions",JSONObject().put("f019",doc.getJSONObject("functions").getJSONObject("f019")))
        doc.remove("rules")
        val registry=EngineRegistry()
        registry.event("input.clicks")
        registry.action("timer.start"){ _,_ -> }
        registry.action("thinking.set"){ _,_ -> }
        var snapped=false
        for(key in listOf("self.dragging","self.throwing","self.flying"))registry.variable(key){false}
        registry.variable("self.snapped"){snapped}
        val modes=mutableListOf<String>()
        registry.action("animation.set"){ a,_ -> modes.add(a.getJSONArray("modes").getString(0)) }
        val engine=FunctionEngine(doc,registry)
        fun pat():List<String> {
            modes.clear()
            engine.dispatch("input.clicks",mapOf("count" to 2),"f019")
            return modes.toList()
        }
        assertEquals("摸摸头",pat().first())
        assertEquals("高兴",pat().first())
        assertEquals("宕机",pat().first())
        snapped=true
        assertEquals("摸头低落-探头",pat().first())
        doc.getJSONObject("functions").getJSONObject("f019").put("platform","windows")
        engine.reload(doc)
        assertTrue(pat().isEmpty())
    }

    @Test fun foodFeedback() {
        val doc=pack()
        val fs=doc.getJSONObject("functions")
        doc.put("functions",JSONObject().put("f021",fs.get("f021")).put("f023",fs.get("f023")))
        doc.remove("rules")
        val registry=EngineRegistry()
        for(event in listOf("food.lureLost","food.consumed"))registry.event(event)
        var edge=false
        for(key in listOf("self.dragging","self.throwing","self.flying"))registry.variable(key){false}
        registry.variable("self.snapped"){edge}
        val modes=mutableListOf<String>()
        registry.action("thinking.set"){_,_->}
        registry.action("animation.set"){act,_->modes.add(act.getJSONArray("modes").getString(0))}
        registry.appendAnimation={names,_,_->modes.add(names.first())}
        val engine=FunctionEngine(doc,registry)
        fun react(eat:Boolean=false):List<String>{
            modes.clear()
            if(eat)engine.dispatch("food.consumed",emptyMap(),"f023")
            else engine.dispatch("food.lureLost",emptyMap(),"f021")
            return modes.toList()
        }
        assertEquals(listOf("吸引落空","不满"),react())
        assertEquals(listOf("吸引落空","赌气"),react())
        assertEquals(listOf("投食","气消了"),react(true))
        edge=true
        assertEquals(listOf("吸引落空-探头"),react())
    }

    @Test fun restRotation() {
        val doc=pack()
        val mood=doc.getJSONObject("variables").getJSONObject("mood")
        val rhythm=IdleRhythm(kotlin.random.Random(2))
        fun pick()=rhythm.choose(listOf("静坐","趴着"),mood,0.0,false,doc.getJSONObject("modes")::has).mode
        val seen=mutableSetOf<String>()
        assertEquals("静坐",pick())
        repeat(2){
            rhythm.advance(71000)
            val first=pick()
            if(first=="打瞌睡"){
                assertEquals("趴着睡",pick());seen.add("趴着睡")
                assertEquals("醒来",pick())
            }else{assertEquals("睡觉",first);seen.add(first)}
            assertTrue(pick() in listOf("静坐","趴着"))
        }
        assertEquals(2,seen.size)
    }

    @Test fun dailyUpgrade() {
        val old=pack().apply {
            remove("dailyEdition")
            val f=getJSONObject("functions")
            val a=f.getJSONObject("f009").getJSONArray("actions")
            a.remove(1)
            val lost=f.getJSONObject("f021").getJSONArray("actions")
            repeat(3){ lost.remove(3) }
            getJSONObject("modes").remove("打瞌睡")
        }
        val stock=pack()
        old.getJSONObject("functions").getJSONObject("f009").put("name","自定义")
        assertTrue(PresetUpgrade.upgradeDaily(old,stock))
        val fs=old.getJSONObject("functions")
        assertEquals("自定义",fs.getJSONObject("f009").getString("name"))
        assertEquals(2,fs.getJSONObject("f009").getJSONArray("actions").length())
        assertTrue(old.getJSONObject("modes").has("打瞌睡"))
        for(id in listOf("f021"))
            assertEquals(id,stock.getJSONObject("functions").get(id).toString(),fs.get(id).toString())
        assertEquals(stock.getJSONObject("variables").toString(),old.getJSONObject("variables").toString())
        assertFalse(PresetUpgrade.upgradeDaily(old,stock))
    }
}
