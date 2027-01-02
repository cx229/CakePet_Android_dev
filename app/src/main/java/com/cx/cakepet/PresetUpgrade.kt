package com.cx.cakepet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Upgrade only the exact shipped 1.21 animation set. Matching file names alone are insufficient. */
internal object PresetUpgrade {
    private const val MODEL="skeletal/baisu.cp3d.json"
    private const val OLD="a3c71e850278990adb19683af6db826b506b974911c4832250ca00ce42f9bc60"
    private fun same(a:Any?,b:Any?):Boolean = when {
        a is JSONObject && b is JSONObject -> a.length()==b.length() && a.keys().asSequence().all {
            b.has(it) && same(a.opt(it),b.opt(it))
        }
        a is JSONArray && b is JSONArray -> a.length()==b.length() && (0 until a.length()).all {same(a.opt(it),b.opt(it))}
        a is Number && b is Number -> a.toDouble()==b.toDouble()
        else -> a==b
    }
    // Only retire unedited Android trial defaults. Never strip custom or imported Windows bindings.
    private fun retireTrialDefaults(doc:JSONObject, functions:JSONObject) {
        val order=doc.optJSONArray("functionOrder")
        for((event,label,mode) in listOf(
            Triple("leftDown","左键摸头","摸摸头"),Triple("rightDown","右键摇头","摇头"),
            Triple("wheelUp","滚轮上滑","高兴"),Triple("wheelDown","滚轮下滑","摸头低落")
        )) {
            val id="f_mouse_$event"
            val entry=functions.optJSONObject(id) ?: continue
            val original=JSONObject("""{"name":"$label","groups":["玩家交互"],
                "conditions":{"all":[{"event":"mouse.$event"},{"compound":"c_ready"}]},
                "actions":[{"type":"animation.set","modes":["$mode"],"interrupt":true}]}""")
            if(!same(entry,original))continue
            functions.remove(id)
            if(order!=null)for(i in order.length()-1 downTo 0)if(order.optString(i)==id)order.remove(i)
        }
    }
    private val dailyClips=listOf("打瞌睡","点头惊醒","趴着睡","睡觉","醒来","不满","赌气","气消了")
    private val dailyBindings=listOf("f009","f017","f021","f023","f024","f040","f_role_encounter","f_food_unreachable")

    // Rebuild only the changed portions of the shipped preset for exact comparisons.
    private fun priorDailyBindings(stock:JSONObject):JSONObject {
        val old=JSONObject(stock.getJSONObject("functions").toString())
        if(stock.optInt("dailyEdition")!=1)return old
        fun actions(id:String)=old.getJSONObject(id).getJSONArray("actions")
        fun trim(id:String,index:Int,count:Int) {
            val names=actions(id).getJSONObject(index).getJSONArray("modes")
            while(names.length()>count)names.remove(names.length()-1)
        }
        actions("f009").remove(1)
        trim("f017",0,1)
        repeat(3){ actions("f021").remove(3) }
        actions("f023").apply {
            remove(2)
            getJSONObject(2).put("conditions",getJSONObject(1).get("conditions"))
        }
        trim("f024",0,5);trim("f024",1,7);trim("f040",0,9)
        trim("f_role_encounter",0,1)
        actions("f_food_unreachable").apply {
            remove(2)
            getJSONObject(1).put("modes",JSONArray().put("宕机")).remove("conditions")
        }
        return old
    }
    private fun priorDailyMood(stock:JSONObject):JSONObject {
        val mood=JSONObject(stock.getJSONObject("variables").getJSONObject("mood").toString())
        if(stock.optInt("dailyEdition")!=1)return mood
        mood.getJSONObject("idleRhythm").apply {
            for(k in listOf("settleModes","completeRestModes","quietModes"))remove(k)
            put("restModes",JSONArray().put("香箱睡").put("趴着睡").put("盘成一团"))
            put("wakeModes",JSONArray().put("醒来").put("伸懒腰"))
        }
        val bands=mood.getJSONArray("idlePools")
        bands.getJSONObject(2).put("from",-3).put("modes",JSONArray().put("摸头低落").put("趴着"))
        bands.getJSONObject(3).put("to",-4).put("modes",JSONArray(listOf("生气","生气","摸头低落","摸头低落","趴着","宕机","炸毛")))
        return mood
    }
    internal fun upgradeDaily(doc:JSONObject,stock:JSONObject):Boolean {
        if(doc.has("dailyEdition")||stock.optInt("dailyEdition")!=1||doc.optString("id")!="baisu-rig"||
           doc.optJSONObject("appearance")?.optString("model")!="baisu/2")return false
        val modes=doc.optJSONObject("modes")?:return false
        val functions=doc.optJSONObject("functions")?:return false
        val groups=doc.optJSONArray("modeGroups")?:return false
        val presets=stock.getJSONObject("modes")
        for(name in dailyClips)if(!modes.has(name)) {
            val mode=presets.getJSONObject(name)
            modes.put(name,mode)
            val group=mode.getJSONArray("groups").getString(0)
            if((0 until groups.length()).none { groups.optString(it)==group })groups.put(group)
        }
        val before=priorDailyBindings(stock)
        val defaults=stock.getJSONObject("functions")
        for(id in dailyBindings)if(same(functions.opt(id),before.opt(id))) {
            val entry=defaults.getJSONObject(id)
            val refs=ActionTree.leaves(entry.optJSONArray("actions")).flatMap { EngineRegistry.strings(it.optJSONArray("modes")) }
            if(refs.all(modes::has))functions.put(id,entry)
        }
        val oldMood=priorDailyMood(stock)
        doc.optJSONObject("variables")?.optJSONObject("mood")?.let { mood ->
            for(key in listOf("idleRhythm","idlePools"))if(same(mood.opt(key),oldMood.opt(key)))
                mood.put(key,stock.getJSONObject("variables").getJSONObject("mood").get(key))
        }
        doc.put("dailyEdition",1)
        return true
    }

    // Compare against the previous shipped values, never just names or IDs.
    private fun previousBindings(stock:JSONObject):JSONObject {
        val old=priorDailyBindings(stock)
        if(!stock.has("feedbackEdition"))return old
        listOf("f_landscape_home","f_landscape_quiet").forEach { old.optJSONObject(it)?.remove("platform") }
        old.keys().asSequence().filter { it.startsWith("f_mouse_") }.toList().forEach { old.remove(it) }
        old.getJSONObject("f028").getJSONArray("actions").getJSONObject(0).apply {
            remove("avoidCurrent");put("modes",JSONArray().put("摸摸头"))
        }
        val pat=old.getJSONObject("f019").put("name","摸摸头－复杂")
        val actions=pat.getJSONArray("actions")
        val choice=actions.getJSONObject(1)
        actions.put(1,actions.get(2)).put(2,choice)
        val branches=choice.getJSONArray("actions")
        branches.getJSONObject(0).getJSONObject("conditions").getJSONArray("compare").put(2,4)
        branches.getJSONObject(1).put("conditions",JSONObject().put("compare",JSONArray().put("[self.vars.mood]").put(">=").put(5)))
        branches.getJSONObject(2).getJSONObject("conditions").getJSONArray("compare").put(2,-3)
        val normal=branches.getJSONObject(3).getJSONArray("actions")
        while(normal.length()>3)normal.remove(3)
        old.put("f_pat_simple",JSONObject().put("name","摸摸头－简单").put("enabled",false)
            .put("groups",pat.get("groups")).put("conditions",pat.get("conditions")).put("actions",normal))
        return old
    }
    private fun previousMood(stock:JSONObject):JSONObject {
        val mood=priorDailyMood(stock)
        if(!stock.has("feedbackEdition"))return mood
        mood.getJSONObject("idleRhythm").put("steadyMs",JSONArray().put(16000).put(32000))
            .put("restAfterMs",90000).put("accentChance",.35)
        val pools=mood.getJSONArray("idlePools")
        listOf(7 to 10,3 to 6,-6 to -3,-10 to -7).forEachIndexed { i,(lo,hi) ->
            pools.getJSONObject(i).put("from",lo).put("to",hi)
        }
        return mood
    }
    private fun previousRule(old:JSONObject)=JSONObject().put("conditions",old.getJSONObject("f019").get("conditions"))
        .put("selection",JSONArray().put(JSONObject().put("type","priority")
            .put("functions",JSONArray().put("f_pat_simple").put("f019"))))

    internal fun upgradeFeedback(doc:JSONObject,stock:JSONObject):Boolean {
        if(doc.has("feedbackEdition")||stock.optInt("feedbackEdition")!=1||doc.optString("id")!="baisu-rig"||
            doc.optJSONObject("appearance")?.optString("model")!="baisu/2")return false
        val functions=doc.optJSONObject("functions")?:return false
        val rules=doc.optJSONObject("rules")?:return false
        val prior=previousBindings(stock)
        val source=stock.getJSONObject("functions")
        fun untouched(id:String)=same(functions.opt(id),prior.opt(id))
        if(untouched("f019")&&untouched("f_pat_window")&&untouched("f_pat_simple")&&
            same(rules.opt("r_pat_choice"),previousRule(prior))&&
            rules.keys().asSequence().none { it!="r_pat_choice"&&rules.opt(it).toString().contains("f_pat_simple") }) {
            functions.put("f019",source.getJSONObject("f019"))
            functions.remove("f_pat_simple");rules.remove("r_pat_choice")
            doc.optJSONArray("functionOrder")?.let { order ->
                for(i in order.length()-1 downTo 0)if(order.optString(i)=="f_pat_simple")order.remove(i)
            }
        }
        for(id in listOf("f028","f_landscape_home","f_landscape_quiet"))
            if(untouched(id))functions.put(id,source.get(id))
        val oldMood=previousMood(stock)
        doc.optJSONObject("variables")?.optJSONObject("mood")?.let { mood ->
            for(k in listOf("idlePools","idleRhythm"))if(same(mood.opt(k),oldMood.opt(k)))
                mood.put(k,stock.getJSONObject("variables").getJSONObject("mood").get(k))
        }
        doc.put("feedbackEdition",1)
        return true
    }

    private fun priorPat(source:JSONObject):JSONObject {
        val old=JSONObject(source.getJSONObject("f019").toString())
        old.remove("keepCurrentReaction")
        val actions=old.getJSONArray("actions")
        actions.remove(3)
        actions.getJSONObject(1).remove("conditions")
        val branches=actions.getJSONObject(2).getJSONArray("actions")
        val overload=branches.getJSONObject(0).getJSONArray("actions")
        overload.remove(overload.length()-1)
        for((index,op) in listOf(1 to "subtract",2 to "add"))
            branches.getJSONObject(index).getJSONArray("actions").put(JSONObject()
                .put("type","variable.set").put("variable","mood").put("operation",op).put("value",3))
        return old
    }
    private fun priorMode(name:String,fresh:JSONObject):JSONObject {
        val prior=JSONObject(fresh.toString())
        if(name!="摇头")prior.put("duration",JSONObject().put("min",if(name=="摸摸头")2000 else 3000).put("max",4000))
        if(name!="摸摸头-探头")prior.put("nextMode",if(name=="摸摸头")"摇头" else "生气")
        return prior
    }
    internal fun upgradeIdle(doc:JSONObject,stock:JSONObject):Boolean {
        if(doc.has("idleEdition")||stock.optInt("idleEdition")!=1||doc.optString("id")!="baisu-rig"||
            doc.optJSONObject("appearance")?.optString("model")!="baisu/2")return false
        val functions=doc.optJSONObject("functions")?:return false
        val modes=doc.optJSONObject("modes")?:return false
        val source=stock.getJSONObject("functions")
        val prior=previousBindings(stock)
        val defaults=stock.getJSONObject("variables").getJSONObject("mood")
        doc.optJSONObject("variables")?.optJSONObject("mood")?.let { mood->
            if(!mood.has("idleRhythm")&&same(functions.opt("f001"),source.opt("f001"))&&
                same(mood.opt("idlePools"),previousMood(stock).opt("idlePools")))
                mood.put("idleRhythm",defaults.getJSONObject("idleRhythm"))
        }
        val old=priorPat(prior)
        if(!functions.has("f_pat_window")&&same(functions.opt("f019"),old)){
            functions.put("f019",(if(functions.has("f_pat_simple")) prior else source).getJSONObject("f019"))
            functions.put("f_pat_window",source.getJSONObject("f_pat_window"))
            doc.optJSONArray("functionOrder")?.let { order->
                if((0 until order.length()).none { order.optString(it)=="f_pat_window" })order.put("f_pat_window")
            }
        }
        for(name in listOf("摸摸头","摸摸头-探头","摇头")){
            val fresh=stock.getJSONObject("modes").getJSONObject(name)
            val prior=priorMode(name,fresh)
            if(same(prior,modes.opt(name)))modes.put(name,fresh)
        }
        doc.put("idleEdition",1)
        return true
    }
    fun upgrade(ctx:Context,folder:File,doc:JSONObject):Boolean {
        if(doc.optString("version")!="1.21" || doc.has("behavior"))return false
        val changed=upgradeLegacy(ctx,folder,doc)
        if(doc.optJSONObject("appearance")?.optString("model")!="baisu/2")return changed
        if(!File(folder,MODEL).isFile)return changed
        val old=java.util.zip.GZIPInputStream(ctx.assets.open("legacy-121.gz")).bufferedReader().use {parseJsonc(it.readText())}
        val next=ctx.assets.open("baishu-rig/modes.jsonc").bufferedReader().use {parseJsonc(it.readText())}
        return migrate130(doc,old,next) || changed
    }
    internal fun migrate130(doc:JSONObject,old:JSONObject,next:JSONObject):Boolean {
        val modes=doc.obj("modes")
        val fns=doc.obj("functions")
        if(doc.has("behavior") || doc.optString("version")!="1.21" ||
            old.obj("modes").ids().count{same(modes.opt(it),old.obj("modes").opt(it))}<old.obj("modes").length()/2 ||
            !listOf("f001","f019","f023").any{same(fns.opt(it),old.obj("functions").opt(it))})return false
        for(field in listOf("modes","functions","variables","rules")){
            val target=doc.child(field)
            val before=old.obj(field)
            val fresh=next.obj(field)
            for(k in fresh.ids()){
                if((!target.has(k)&&!before.has(k)) || same(target.opt(k),before.opt(k)))target.put(k,fresh.get(k))
            }
        }
        for(field in listOf("modeGroups","functionGroups","functionOrder")){
            val list=doc.optJSONArray(field) ?: JSONArray().also { doc.put(field,it) }
            val existing=doc.names(field)
            next.names(field).filter{it !in existing && it !in old.names(field)}.forEach{list.put(it)}
        }
        for(field in listOf("version","behavior","gestures","hiddenModes","contentVersion","comicEdition","tailAnchorEdition","boxNapEdition","restEdition"))
            if(!doc.has(field)||same(doc.opt(field),old.opt(field)))doc.put(field,next.opt(field))
        return true
    }
    private fun upgradeLegacy(ctx:Context,folder:File,doc:JSONObject):Boolean {
        val legacy=upgradeRig(ctx,folder,doc)
        fun finish(changed:Boolean):Boolean {
            if((doc.has("idleEdition") && doc.has("feedbackEdition") && doc.has("dailyEdition")) || doc.optString("id")!="baisu-rig")return changed
            val fresh=java.util.zip.GZIPInputStream(ctx.assets.open("legacy-121.gz")).bufferedReader().use { parseJsonc(it.readText()) }
            val idle=upgradeIdle(doc,fresh)
            val feedback=upgradeFeedback(doc,fresh)
            return upgradeDaily(doc,fresh) || feedback || idle || changed
        }
        if(doc.optInt("interactionEdition")>=2 || doc.optJSONObject("appearance")?.optString("model")!="baisu/2")return finish(legacy)
        val functions=doc.optJSONObject("functions") ?: return finish(legacy)
        if(!functions.has("f001") || !doc.optJSONObject("compoundConditions").let { it?.has("c_ready")==true })return finish(legacy)
        val stock=java.util.zip.GZIPInputStream(ctx.assets.open("legacy-121.gz")).bufferedReader().use {parseJsonc(it.readText())}
        val source=stock.getJSONObject("functions")
        if(doc.optInt("interactionEdition")==1)retireTrialDefaults(doc,functions)
        functions.optJSONObject("f_role_encounter")?.let { greeting ->
            if(!greeting.has("pairGreeting") && same(greeting.opt("conditions"),source.getJSONObject("f_role_encounter").opt("conditions")))
                greeting.put("pairGreeting",true)
        }
        doc.optJSONObject("variables")?.optJSONObject("mood")?.let { mood ->
            val defaults=stock.getJSONObject("variables").getJSONObject("mood")
            for(k in listOf("min","max","idlePools"))if(!mood.has(k))mood.put(k,defaults.get(k))
        }
        doc.put("interactionEdition",2)
        return finish(true)
    }
    private fun upgradeRig(ctx:Context,folder:File,doc:JSONObject):Boolean {
        val modes=doc.optJSONObject("modes")?:return false
        if(!modes.has("炸毛-立毛")||modes.has("生气")||doc.optString("version")!="1.21")return false
        val portrait=modes.optJSONObject("外出")?.optJSONArray("frames")?.optJSONObject(0)?.optString("res")?:return false
        val look=doc.optJSONObject("appearance")?:return false
        if(look.optString("model")!="baisu/2"||look.has("attachments")||doc.has("wardrobe"))return false
        if(!RigPresets.palettes(ctx).keys().asSequence().any { portrait=="外出/$it.png" })return false
        val png=File(folder,portrait)
        if(!png.isFile||png.length()>1024*1024||!ctx.assets.open("baishu-rig/$portrait").use {it.readBytes()}.contentEquals(png.readBytes()))return false
        val model=File(folder,MODEL)
        if(!model.isFile||model.length()>1024*1024)return false
        val old=model.readBytes()
        val fresh=ctx.assets.open("baishu-rig/$MODEL").use {it.readBytes()}
        val digest=MessageDigest.getInstance("SHA-256").digest(old).joinToString(""){"%02x".format(it)}
        if(digest!=OLD&&!old.contentEquals(fresh))return false
        val stock=java.util.zip.GZIPInputStream(ctx.assets.open("legacy-121.gz")).bufferedReader().use {parseJsonc(it.readText())}
        val previous=ctx.assets.open("PreviousRig.json").bufferedReader().use {JSONObject(it.readText())}
        if(!match(doc,stock,previous,portrait))return false
        // A cache hard link may be shared by other roles. Replace just this directory entry.
        // The new rig still contains every old pose, so retry is safe after process death.
        if(!old.contentEquals(fresh)) {
            val temp=File.createTempFile("model-", ".tmp",model.parentFile)
            try {temp.writeBytes(fresh); check(temp.renameTo(model))} finally {temp.delete()}
        }
        doc.put("modes",stock.getJSONObject("modes"))
        doc.put("functions",stock.getJSONObject("functions"))
        if(stock.has("feedbackEdition")) {
            for(k in listOf("rules","functionOrder","functionGroups","modeGroups","mousePresetVersion"))
                doc.put(k,stock.opt(k))
        }
        return true
    }
    internal fun match(doc:JSONObject,stock:JSONObject,previous:JSONObject,portrait:String):Boolean {
        val baseline=JSONObject(stock.toString())
        if(stock.has("feedbackEdition")) {
            val old=previousBindings(stock)
            baseline.put("functions",old)
            baseline.getJSONObject("rules").put("r_pat_choice",previousRule(old))
                .getJSONObject("r004").getJSONArray("selection").getJSONObject(0)
                .put("functions",JSONArray().put("f020").put("f018").put("f016").put("f001"))
            val modes=baseline.getJSONObject("modes")
            if(stock.has("dailyEdition")) dailyClips.forEach { modes.remove(it) }
            listOf("轻轻低头","轻轻摇头","抬头回应","短暂趴下").forEach { modes.remove(it) }
        }
        // PreviousRig contains only deltas from the original preset. Restore
        // that reference before comparing an actual pre-rhythm installation.
        if(!doc.has("idleEdition") && stock.optInt("idleEdition")==1) {
            val functions=baseline.getJSONObject("functions")
            functions.remove("f_pat_window")
            functions.put("f019",priorPat(functions))
            val modes=baseline.getJSONObject("modes")
            for(name in listOf("摸摸头","摸摸头-探头","摇头"))
                modes.put(name,priorMode(name,modes.getJSONObject(name)))
        }
        baseline.getJSONObject("modes").remove("生气")
        baseline.getJSONObject("functions").optJSONObject("f_role_encounter")?.remove("pairGreeting")
        for(key in listOf("modes","functions")) {
            val diff=previous.getJSONObject(key)
            diff.keys().forEach { baseline.getJSONObject(key).put(it,JSONObject(diff.getJSONObject(it).toString())) }
        }
        baseline.getJSONObject("modes").getJSONObject("外出").getJSONArray("frames").getJSONObject(0).put("res",portrait)
        RolePackNormalizer.normalizePlaybackFields(baseline)
        normalizeThinkingPack(baseline)
        return listOf("modes","functions","rules","compoundConditions").all { same(baseline.opt(it),doc.opt(it)) }
    }
}
