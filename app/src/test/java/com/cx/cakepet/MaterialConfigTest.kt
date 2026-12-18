package com.cx.cakepet

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

class MaterialConfigTest {
    private fun event(id: String) = JSONObject().put("event",id)
    private fun all(vararg nodes: JSONObject) = JSONObject().put("all",JSONArray(nodes.toList()))
    private fun rule(condition: JSONObject) = JSONObject().put("conditions",condition)
    private fun compare(key: String, value: Any) = JSONObject().put("compare",JSONArray().put("[$key]").put("==").put(value))

    @Test fun emptyCurrentPackNeverCreatesLegacyPaths() {
        val root=JSONObject().put("version","2.0")
        RolePackNormalizer.normalize(root)
        assertEquals(0,root.getJSONObject("functions").length())
        assertEquals(0,root.getJSONObject("rules").length())
        assertEquals(0,root.getJSONObject("variables").length())
    }

    @Test fun bundledPackRoundTripPreservesDefinitions() {
        val file=listOf(File("src/main/assets/白酥/modes.jsonc"),File("app/src/main/assets/白酥/modes.jsonc")).first { it.isFile }
        val root=JSONObject(file.readText())
        val before=JSONObject(root.toString())
        val after=JSONObject(CompactJsoncWriter.write(root))
        for(key in listOf("functions","rules","variables","modes","thinkings","functionGroups"))
            assertEquals(before.opt(key).toString(),after.opt(key).toString())
        val exported=JSONObject(CompactJsoncWriter.writeExport(root))
        for(key in listOf("functions","rules","variables"))
            assertEquals(before.opt(key).toString(),exported.opt(key).toString())
        val functions=root.getJSONObject("functions")
        functions.keys().forEach { id ->
            assertTrue(id,EngineRegistry.Catalog.inspectFunction(functions.getJSONObject(id),root.optJSONObject("variables")).isEmpty())
        }
    }

    @Test fun rulesInheritAndOverrideWithoutExecuting() {
        val a=event("input.doubleTap")
        val b=compare("self.snapped",false)
        val c=compare("self.visible",true)
        val parent=rule(all(a,b))
        val child=rule(all(a,b,c))
        assertTrue(RuleEngine.sceneMatches(parent.getJSONObject("conditions"),all(c,b,a)))
        assertFalse(RuleEngine.sceneMatches(child.getJSONObject("conditions"),all(a,b)))
        assertTrue(RuleEngine.sameScene(all(a,b),all(b,a)))
        assertEquals(listOf(child),RuleEngine.effective(listOf(parent,child)))
        assertEquals(listOf(parent),RuleEngine.effective(listOf(parent)))
    }

    @Test fun selectionGroupsAndDisabledFunctionsRemainIndependent() {
        val rule=rule(event("input.doubleTap")).put("exclude",JSONArray(listOf("E")))
            .put("selection",JSONArray().put(JSONObject().put("type","priority").put("functions",JSONArray(listOf("B","A"))))
                .put(JSONObject().put("type","random").put("functions",JSONArray(listOf("C","D")))))
        val result=RuleEngine.select(listOf("A","B","C","D","E","F"),listOf(rule),Random(1))
        assertTrue("B" in result); assertTrue("F" in result)
        assertFalse("A" in result); assertFalse("E" in result)
        assertEquals(1,result.count { it=="C" || it=="D" })
    }

    @Test fun runtimeVariablesAreIndependentAndNeverWrittenBack() {
        val root=JSONObject().put("variables",JSONObject().put("counter",JSONObject().put("name","计数").put("type","number").put("default",0)))
            .put("functions",JSONObject().put("set",JSONObject().put("conditions",event("input.doubleTap"))
                .put("actions",JSONArray().put(JSONObject().put("type","variable.set").put("variable","counter").put("value",7)))))
        val before=root.toString()
        fun instance(): Pair<FunctionEngine,EngineRegistry> {
            val registry=EngineRegistry(); registry.event("input.doubleTap")
            return FunctionEngine(root,registry) to registry
        }
        val (first,r1)=instance(); val (_,r2)=instance()
        first.dispatch("input.doubleTap")
        assertEquals(7,(r1.variables.getValue("self.vars.counter").read() as Number).toInt())
        assertEquals(0,(r2.variables.getValue("self.vars.counter").read() as Number).toInt())
        assertEquals(before,root.toString())
    }
    @Test fun sequentialActionsReadTheirOwnVariableWrites() {
        val root=JSONObject().put("variables",JSONObject().put("a",JSONObject().put("type","number").put("default",0))
            .put("b",JSONObject().put("type","number").put("default",0)))
            .put("functions",JSONObject().put("f",JSONObject().put("conditions",event("input.doubleTap"))
                .put("actions",JSONArray()
                    .put(JSONObject().put("type","variable.set").put("variable","a").put("value",9))
                    .put(JSONObject().put("type","variable.set").put("variable","b").put("value","[self.vars.a]")))))
        val registry=EngineRegistry(); registry.event("input.doubleTap")
        val engine=FunctionEngine(root,registry)
        engine.dispatch("input.doubleTap")
        assertEquals(9,(registry.variables.getValue("self.vars.b").read() as Number).toInt())
    }
}
