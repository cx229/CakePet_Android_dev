package com.cx.cakepet

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Behavior130Test {
    private fun stock()=JSONObject(File("src/main/assets/baishu-rig/modes.jsonc").readText())
    private fun old()=JSONObject(File("src/main/assets/legacy-121.jsonc").readText())
    @Test fun catalog(){
        val doc=stock()
        assertEquals(70,doc.obj("modes").length())
        assertEquals(22,JSONObject(File("src/main/assets/CatTemplates.json").readText()).length())
        assertEquals(23,doc.obj("modes").ids().count{doc.obj("modes").obj(it).has("comic")})
        assertEquals(42,doc.obj("functions").length())
        assertEquals(16,doc.obj("behavior").obj("parameters").length())
        assertTrue(RolePackageContract.validate(doc).ok)
        assertEquals(emptyList<String>(),RolePackageContract.verifyAssets(File("src/main/assets/baishu-rig"),doc))
    }
    @Test fun switchProfiles(){
        val doc=stock()
        val orig=doc.toString()
        val s=JSONObject()
        val normal=Behavior130(doc,s)
        assertEquals("life",normal.id)
        assertTrue(normal.project().obj("functions").has("meetFriends"))
        assertFalse(normal.project().obj("functions").has("party_visit"))
        normal.options.child("values").put("pats",100)
        val quiet=Behavior130(doc,s.put("selected","quiet"))
        assertFalse(quiet.project().obj("functions").has("f023"))
        val party=Behavior130(doc,s.put("selected","party"))
        assertTrue(party.project().obj("functions").has("party_visit"))
        assertFalse(party.project().obj("functions").has("f_mouse_walk"))
        assertTrue(party.project().obj("functions").has("f_landscape_home"))
        assertEquals(24,Behavior130(doc,s.put("selected","life")).values.getInt("pats"))
        assertEquals(orig,doc.toString())
    }
    @Test fun migration(){
        val doc=old().put("id","custom_example")
        doc.obj("functions").obj("f009").put("name","用户改过的落地")
        doc.obj("modes").remove("高兴")
        assertTrue(PresetUpgrade.migrate130(doc,old(),stock()))
        assertEquals("用户改过的落地",doc.obj("functions").obj("f009").getString("name"))
        assertFalse(doc.obj("modes").has("高兴"))
        assertTrue(doc.obj("modes").has("纸箱睡"))
        assertFalse(PresetUpgrade.migrate130(doc,old(),stock()))
    }
    @Test fun independentAppearance(){
        val base=stock()
        val changed=stock()
        changed.obj("appearance").put("furColor","FEFEFE")
        changed.obj("modes").obj("静坐").getJSONArray("keyframes").getJSONObject(0).put("eyes",JSONObject().put("left","smile"))
        val delta=RoleLook130.delta(base,changed)
        val newer=stock()
        newer.obj("appearance").put("pawColor","444444")
        val look=RoleLook130.apply(newer,delta)
        assertEquals("444444",look.obj("appearance").getString("pawColor"))
        assertEquals("FEFEFE",look.obj("appearance").getString("furColor"))
        assertNotEquals(look.obj("appearance").optString("furColor"),base.obj("appearance").optString("furColor"))
        assertEquals(changed.obj("modes").obj("静坐").toString(),look.obj("modes").obj("静坐").toString())
    }
    @Test fun touchAndObservation(){
        val b=Behavior130(stock(),JSONObject())
        b.options.child("values").put("attention",1)
        val doc=Behavior130(b.doc,b.state).project()
        val fs=doc.obj("functions")
        doc.put("functions",JSONObject().put("f019",fs.get("f019")).put("watch_lift",fs.get("watch_lift")))
        doc.remove("rules")
        val registry=EngineRegistry()
        for(e in listOf("input.clicks","input.tap","role.observed"))registry.event(e)
        for(k in listOf("self.dragging","self.throwing","self.flying","self.snapped"))registry.variable(k){false}
        registry.variable("self.idle"){true}
        for(a in listOf("timer.start","thinking.set","facing.target"))registry.action(a){_,_->}
        val modes=mutableListOf<String>()
        registry.action("animation.set"){a,_->modes.add(a.getJSONArray("modes").getString(0))}
        val engine=FunctionEngine(doc,registry)
        engine.dispatch("input.tap",emptyMap(),"f019")
        assertTrue(modes.isEmpty())
        engine.dispatch("input.clicks",mapOf("count" to 2),"f019")
        assertEquals("摸摸头",modes.first())
        modes.clear()
        engine.dispatch("role.observed",mapOf("action" to "input.dragStart","role.distance" to 2.0),"watch_lift")
        assertEquals("抬头回应",modes.first())
    }
    @Test fun normalizedExistingRole(){
        val doc=old().put("id","custom_123").put("name","保留名称")
        RolePackNormalizer.normalize(doc)
        normalizeThinkingPack(doc)
        cleanPackReferences(doc)
        assertTrue(PresetUpgrade.migrate130(doc,old(),stock()))
        assertEquals("保留名称",doc.getString("name"))
        assertEquals(70,doc.obj("modes").length())
        assertTrue(doc.obj("functions").has("party_visit"))
        assertTrue(doc.obj("functions").getJSONObject("f019").toString().contains("self.platform"))
        assertTrue(RolePackageContract.validate(doc).ok)
    }
    @Test fun windowsRoundTrip(){
        val state=JSONObject().put("look",JSONObject().put("local",true))
        val data=JSONObject().put("life",JSONObject().put("param.pats",7))
            .put("party",JSONObject().put("function.party_visit",false).put("module.company",false))
        val rec=JSONObject().put("ProfileId","life").put("ProfileData",data.toString()).put("Move",false)
            .put("ForageLeapProbability",.6).put("MouseFollow",true)
        PortableRole.merge(state,rec,"life")
        val b=Behavior130(stock(),state)
        assertEquals(7,b.values.getInt("pats"))
        assertTrue(state.obj("look").getBoolean("local"))
        assertFalse(b.settings.getBoolean("moveEnabled"))
        val out=PortableRole.write(b,PetConfigData(moveEnabled=false,forageLeapProbability=.6f))
        assertFalse(out.has("MouseFollow"))
        val read=PortableRole.read(out)
        val party=Behavior130(stock(),read.put("selected","party"))
        assertFalse(party.enabled("party_visit"))
        assertFalse("company" in party.active)
        assertEquals(.6,out.optDouble("ForageLeapProbability"),.001)
    }
    @Test fun exportAndReadAll(){
        val doc=stock()
        RolePackNormalizer.normalize(doc)
        normalizeThinkingPack(doc)
        cleanPackReferences(doc)
        val written=CompactJsoncWriter.writeExport(doc)
        val back=parseJsonc(written)
        assertTrue(RolePackageContract.validate(back).ok)
        assertEquals(stock().obj("functions").ids().toSet(),back.obj("functions").ids().toSet())
        for(key in listOf("life","classic","quiet","party")){
            val b=Behavior130(back,JSONObject().put("selected",key))
            assertEquals(key,b.id)
            val fs=b.project().obj("functions")
            assertTrue(fs.has("f019"))
            assertTrue(fs.has("f_size_reset_four"))
            assertFalse(fs.has("f_mouse_walk"))
        }
    }
    @Test fun clicks(){
        val doc=Behavior130(stock(),JSONObject()).project()
        val fs=doc.obj("functions")
        doc.put("functions",JSONObject().put("f_size_reset_four",fs.get("f_size_reset_four"))
            .put("f_food_create_three",fs.get("f_food_create_three")))
        doc.remove("rules")
        val registry=EngineRegistry()
        val commands=mutableListOf<String>()
        registry.event("input.clicks")
        for(a in listOf("vibration.play","size.reset","food.create"))registry.action(a){_,_->commands.add(a)}
        val engine=FunctionEngine(doc,registry)
        for(n in 1..4)engine.dispatch("input.clicks",mapOf("count" to n))
        assertEquals(listOf("vibration.play","food.create","vibration.play","size.reset"),commands)
    }
    @Test fun topicNavigationAndSearch(){
        val plan=Behavior130(stock(),JSONObject())
        val topics=PlayTopic.all(plan)
        assertEquals(2,topics.count{it.id.startsWith("page:")})
        assertEquals(7,topics.count{it.owner!=null})
        assertFalse(topics.any{it.owner=="mouse"})
        assertEquals("pat",topics.single{it.matches(plan,"连续摸头次数")}.owner)
        assertTrue(topics.first{it.title=="睡眠与休息"}.matches(plan,"伸懒腰"))
        assertEquals(plan.values.ids().toSet(),topics.flatMap{it.keys(plan)}.toSet())
        assertTrue(topics.filter{it.id!="other"}.all{it.demos.isNotEmpty()})
        assertFalse(topics.flatMap{it.functions}.any{plan.doc.obj("functions").obj(it).optString("scope")=="preview"})
    }
    @Test fun inactiveTopicsRetainValues(){
        val b=Behavior130(stock(),JSONObject().put("selected","quiet"))
        b.options.child("values").put("playRange",4)
        val t=PlayTopic.all(b).single{it.owner=="playTogether"}
        assertFalse(t.owner in b.active)
        assertTrue("playRange" in t.keys(b))
        assertFalse(PlayTopic.all(b).flatMap{it.keys(b)}.contains("again"))
        b.options.child("modules").put("playTogether",true)
        val updated=Behavior130(b.doc,b.state)
        assertEquals(4,updated.values.getInt("playRange"))
        assertTrue(t.owner in updated.active)
    }
    @Test fun independentTailAndEarSelectors(){
        val look=JSONObject().put("faceStyle","nuomi").put("stars",true).put("wrapTail",true)
        assertEquals("lightEars",LookParts.value(look,"earTipChoice"))
        LookParts.apply(look,"earTipChoice","darkEars")
        assertFalse(look.getBoolean("lightEars"))
        assertTrue(look.getBoolean("darkEars"))
        for(k in LookParts.tails){
            LookParts.apply(look,"tailPatternChoice",k)
            assertEquals(k,LookParts.value(look,"tailPatternChoice"))
            assertEquals(1,LookParts.tails.count{look.getBoolean(it)})
        }
        LookParts.apply(look,"tailPatternChoice","none")
        assertEquals("none",LookParts.value(look,"tailPatternChoice"))
        assertTrue(look.getBoolean("stars") && look.getBoolean("wrapTail"))
        assertFalse(look.has("tailPatternChoice"))
    }
    @Test fun editorReflectsInheritedTraits(){
        val form=JSONObject().put("faceStyle","wolf")
        assertEquals("oval",LookParts.value(form,"chinStyle"))
        assertEquals("triangle",LookParts.value(form,"outingMouth"))
        assertEquals("wolf",LookParts.value(form,"innerEar"))
        assertEquals(1,form.length())
        LookParts.apply(form,"brushTail","true")
        assertEquals(true,form.get("brushTail"))
        form.put("faceStyle","yuan")
        assertTrue(LookParts.checked(form,"mole"))
        assertFalse(LookParts.checked(form.put("mole",false),"mole"))
    }
}
