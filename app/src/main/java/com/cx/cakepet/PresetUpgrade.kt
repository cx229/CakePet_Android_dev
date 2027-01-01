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
    fun upgrade(ctx:Context,folder:File,doc:JSONObject):Boolean {
        val legacy=upgradeRig(ctx,folder,doc)
        if(doc.optInt("interactionEdition")>=2 || doc.optJSONObject("appearance")?.optString("model")!="baisu/2")return legacy
        val functions=doc.optJSONObject("functions") ?: return legacy
        if(!functions.has("f001") || !doc.optJSONObject("compoundConditions").let { it?.has("c_ready")==true })return legacy
        val stock=ctx.assets.open("baishu-rig/modes.jsonc").bufferedReader().use {parseJsonc(it.readText())}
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
        return true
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
        val stock=ctx.assets.open("baishu-rig/modes.jsonc").bufferedReader().use {parseJsonc(it.readText())}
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
        return true
    }
    internal fun match(doc:JSONObject,stock:JSONObject,previous:JSONObject,portrait:String):Boolean {
        val baseline=JSONObject(stock.toString())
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
