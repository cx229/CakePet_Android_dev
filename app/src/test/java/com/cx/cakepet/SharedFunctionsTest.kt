package com.cx.cakepet

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedFunctionsTest {
    private fun pack()=JSONObject(File("src/main/assets/baishu-rig/modes.jsonc").readText())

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
}
