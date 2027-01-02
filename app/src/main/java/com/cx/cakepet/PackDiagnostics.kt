package com.cx.cakepet

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.IdentityHashMap

/** Read-only authoring diagnostics. No runtime selection or package validity verdict. */
internal class PackDiagnostics(private val root: JSONObject, private val imageProblem: (String) -> String?) {
    data class Issue(val location: String, val message: String)
    class Report {
        val conditions=mutableListOf<Issue>()
        val actions=mutableListOf<Issue>()
        val other=mutableListOf<Issue>()
        val nodes=IdentityHashMap<JSONObject,List<Issue>>()
        val all: List<Issue> get() = conditions+actions+other
        fun at(node:JSONObject):List<Issue> = nodes[node].orEmpty()
    }
    private val images=mutableMapOf<String,String>()
    private val modes=mutableMapOf<String,List<Issue>>()
    private fun picture(res:String):String? = images.getOrPut(res) { imageProblem(res).orEmpty() }.takeIf { it.isNotEmpty() }
    fun mode(start:String):List<Issue> = modes.getOrPut(start) {
        val issues=mutableListOf<Issue>()
        val visited=mutableSetOf<String>()
        var current=start
        while(current.isNotBlank() && visited.add(current)) {
            val path="动画 · $current"
            val mode=root.optJSONObject("modes")?.optJSONObject(current)
            if(mode==null) { issues.add(Issue(path,"引用的动画不存在")); break }
            val frames=RigModes.frames(current,mode)
            if(frames==null || frames.length()==0) issues.add(Issue(path,"没有配置图片帧"))
            EngineRegistry.items(frames).forEachIndexed { i,raw ->
                val place="$path / 第 ${i+1} 帧"
                if(raw !is JSONObject) issues.add(Issue(place,"图片帧结构不受支持"))
                else {
                    val res=raw.optString("res")
                    if(res.isBlank()) issues.add(Issue(place,"未配置图片"))
                    else picture(res)?.let { issues.add(Issue(place,"$it：$res")) }
                    val delay=raw.opt("delay")
                    val ok=when(delay) {
                        is Number -> delay.toLong()>0
                        is JSONArray -> delay.length()==2 && delay.opt(0) is Number && delay.opt(1) is Number && delay.optLong(0)>0 && delay.optLong(1)>=delay.optLong(0)
                        else -> false
                    }
                    if(!ok) issues.add(Issue(place,"帧播放时长配置错误"))
                }
            }
            if(RolePackageContract.playbackMode(mode)=="infinite") break
            current=mode.optString("nextMode").takeUnless { it=="null" }.orEmpty()
        }
        issues.distinct()
    }
    private fun registry(scope:String, foodEffect:Boolean=false):EngineRegistry = EngineRegistry().apply {
        EngineRegistry.Catalog.eventDefinitions.values.filter { scope in it.scopes || (foodEffect && it.id == FoodLifecycle.EATEN) }.forEach { event(it.id) }
        EngineRegistry.Catalog.variableDefinitions.values.filter { scope in it.scopes }.forEach { variable(it.id) { null } }
        root.optJSONObject("variables")?.keys()?.forEach { userVariable("self.vars.$it",it) { null } }
        if(scope=="role") { bindFoodQuery { emptyList() }; bindRoleQuery { emptyList() } }
    }
    private fun missingVariables(raw:Any?):List<String> {
        val result=linkedSetOf<String>()
        fun visit(v:Any?,depth:Int) {
            if(depth>48) return
            when(v) {
                is JSONObject -> v.keys().forEach { visit(v.opt(it),depth+1) }
                is JSONArray -> EngineRegistry.items(v).forEach { visit(it,depth+1) }
                is String -> if(v.startsWith("[self.vars.") && v.endsWith("]")) {
                    val key=v.removePrefix("[self.vars.").removeSuffix("]").substringBefore('.')
                    if(root.optJSONObject("variables")?.has(key)!=true) result.add(key)
                }
            }
        }
        visit(raw,0); return result.toList()
    }
    fun function(fn:JSONObject, scope:String=fn.optString("scope","role")):Report {
        val report=Report()
        if(!FunctionSwitches.local(fn))return report
        val registries = mutableMapOf(scope to registry(scope))
        fun registryFor(domain: String) = registries.getOrPut(domain) { registry(domain, FoodLifecycle.isLifecycle(fn) && domain == "role") }
        val prefix=fn.optString("name").ifBlank { "当前功能" }
        fun expanded(node:JSONObject, domain:String=scope):JSONObject? = runCatching { CompoundConditions.expand(root,node,domain) }.getOrNull()
        fun outputs(node:JSONObject, domain:String=scope):Set<String> = expanded(node,domain)?.let(ConditionEvaluator::queryOutputs).orEmpty()
        fun condition(node:JSONObject, path:String, locals:Set<String>, depth:Int, domain:String=scope):List<Issue> {
            val out=mutableListOf<Issue>()
            if(depth>48) out.add(Issue(path,"条件层级过深"))
            else {
                val kind=listOf("all","any","not").firstOrNull { node.has(it) }
                if(kind!=null && node.length()==1) {
                    val available=locals.toMutableSet()
                    val children=if(kind=="not") listOf(node.opt("not")) else EngineRegistry.items(node.optJSONArray(kind))
                    if(kind!="not" && node.optJSONArray(kind)==null) out.add(Issue(path,"条件组合结构不受支持"))
                    children.forEachIndexed { i,raw ->
                        val childPath="$path / 条件 ${i+1}"
                        if(raw !is JSONObject) out.add(Issue(childPath,"条件结构不受支持"))
                        else {
                            out.addAll(condition(raw,childPath,available,depth+1,domain))
                            if(kind=="all") available.addAll(outputs(raw,domain))
                        }
                    }
                } else {
                    val value=runCatching { CompoundConditions.expand(root,node,domain) }
                    val missing=missingVariables(node)
                    missing.forEach { out.add(Issue(path,"引用的变量不存在：$it")) }
                    if(value.isFailure) out.add(Issue(path,value.exceptionOrNull()?.message ?: "复合条件引用异常"))
                    else if(missing.isEmpty() && !ConditionEvaluator.valid(value.getOrThrow(),registryFor(domain),locals))
                        out.add(Issue(path,"条件、参数或引用不受当前版本支持：${node.optString("event",node.keys().asSequence().firstOrNull().orEmpty())}"))
                }
            }
            report.nodes[node]=out.distinct()
            return report.at(node)
        }
        val top=fn.optJSONObject("conditions")
        if(top==null) report.conditions.add(Issue("$prefix / 条件","条件结构不受支持"))
        else report.conditions.addAll(condition(top,"$prefix / 条件",emptySet(),0))
        fun actions(array:JSONArray?, path:String, locals:Set<String>, depth:Int, domain:String=scope):List<Issue> {
            if(array==null) return listOf(Issue(path,"行为列表结构不受支持"))
            if(depth>48) return listOf(Issue(path,"行为组合层级过深"))
            val result=mutableListOf<Issue>()
            EngineRegistry.items(array).forEachIndexed { i,raw ->
                val place="$path / 行为 ${i+1}"
                if(raw !is JSONObject) { result.add(Issue(place,"行为结构不受支持")); return@forEachIndexed }
                val type=raw.optString("type")
                val actionScope=if (FoodLifecycle.isLifecycle(fn) && raw.optString("foodPhase") == FoodLifecycle.EATEN) "role" else domain
                val label=if(ActionTree.isGroup(raw)) ActionTree.label(type) else EngineRegistry.Catalog.actionDefinitions[type]?.name ?: type.ifBlank { "未知行为" }
                val at="$place · $label"
                val out=mutableListOf<Issue>()
                val guard=raw.optJSONObject("conditions")
                if(raw.has("conditions")) {
                    if(guard==null) out.add(Issue("$at / 执行条件","条件结构不受支持"))
                    else out.addAll(condition(guard,"$at / 执行条件",locals,0,actionScope))
                }
                val available=locals+guard?.let { outputs(it,actionScope) }.orEmpty()
                if(ActionTree.isGroup(raw)) out.addAll(actions(raw.optJSONArray("actions"),at,available,depth+1,actionScope))
                else {
                    val def=EngineRegistry.Catalog.actionDefinitions[type]
                    if(def==null || actionScope !in def.scopes) out.add(Issue(at,"当前版本或适用对象不支持此行为：$type"))
                    else {
                        def.parameters.filter { it.required && (!raw.has(it.id) || raw.isNull(it.id)) }.forEach {
                            out.add(Issue(at,"缺少参数："+EngineRegistry.Catalog.parameterLabel(it.id)))
                        }
                        if(type in setOf("variable.set","variable.clear")) {
                            val key=raw.optString("variable").removePrefix("self.vars.")
                            if(root.optJSONObject("variables")?.has(key)!=true) out.add(Issue(at,"引用的变量不存在：$key"))
                        }
                        raw.keys().asSequence().filter { it!="conditions" }.flatMap { missingVariables(raw.opt(it)).asSequence() }.distinct().forEach {
                            out.add(Issue(at,"引用的变量不存在：$it"))
                        }
                    }
                    if(type=="animation.set") {
                        val pool=raw.optJSONArray("modes")
                        if(pool!=null && pool.length()==0) out.add(Issue(at,"未选择动画"))
                        EngineRegistry.items(pool).forEach { candidate ->
                            if(candidate !is String || candidate.isBlank()) out.add(Issue(at,"动画引用格式错误"))
                            else mode(candidate).forEach { out.add(Issue("$at / ${it.location}",it.message)) }
                        }
                    }
                    if(type=="thinking.set" && raw.optString("policy","cycle")!="off") {
                        val pool=raw.opt("pool")
                        val ids=when(pool) {
                            is JSONObject -> pool.keys().asSequence().toList()
                            is JSONArray -> EngineRegistry.strings(pool)
                            else -> emptyList()
                        }
                        ids.filter { root.optJSONObject("thinkings")?.has(it)!=true }.forEach { out.add(Issue(at,"碎碎念文本不存在：$it")) }
                    }
                }
                report.nodes[raw]=out.distinct()
                result.addAll(report.at(raw))
            }
            return result
        }
        report.actions.addAll(actions(fn.optJSONArray("actions"),"$prefix / 行为",top?.let { outputs(it) }.orEmpty(),0))
        if(fn.has("continuation")) {
            val node=fn.optJSONObject("continuation")
            if(node==null) report.other.add(Issue("$prefix / 持续动画条件","条件结构不受支持"))
            else report.other.addAll(condition(node,"$prefix / 持续动画条件",emptySet(),0))
        }
        return report
    }
    fun functions():Map<String,List<Issue>> {
        val fs=root.optJSONObject("functions") ?: return emptyMap()
        return fs.keys().asSequence().associateWith { id ->
            fs.optJSONObject(id)?.let { function(it).all } ?: listOf(Issue("功能 · $id","功能结构不受支持"))
        }
    }
    fun rules():List<Issue> {
        val out=mutableListOf<Issue>()
        val rules=root.optJSONObject("rules")
        rules?.keys()?.forEach { id ->
            val r=rules.optJSONObject(id)
            val path="条件组合规则 · $id"
            if(r==null) out.add(Issue(path,"规则结构不受支持"))
            else {
                val refs=EngineRegistry.strings(r.optJSONArray("exclude"))+EngineRegistry.strings(r.optJSONArray("order"))+
                    EngineRegistry.objects(r.optJSONArray("selection")).flatMap { group -> EngineRegistry.items(group.optJSONArray("functions")).mapNotNull { if(it is JSONObject) it.optString("id") else it as? String } }
                refs.distinct().filter { root.optJSONObject("functions")?.has(it)!=true }.forEach { out.add(Issue(path,"引用的功能不存在：$it")) }
                val scope=r.optString("scope","role").ifBlank { "role" }
                val probe=JSONObject().put("name",path).put("scope",scope).put("actions",JSONArray())
                r.optJSONObject("conditions")?.let { probe.put("conditions",it) }
                out.addAll(function(probe,scope).conditions)
            }
        }
        return out
    }
    fun compounds():List<Issue> {
        val defs=root.optJSONObject(CompoundConditions.FIELD) ?: return emptyList()
        return defs.keys().asSequence().flatMap { id ->
            val scope=defs.optJSONObject(id)?.optString("scope","role") ?: "role"
            val probe=JSONObject().put("name","复合条件 · "+(defs.optJSONObject(id)?.optString("name",id) ?: id))
                .put("conditions",CompoundConditions.reference(id)).put("actions",JSONArray())
            function(probe,scope).conditions.asSequence()
        }.toList()
    }
    fun all():List<Issue> = (functions().values.flatten()+rules()+compounds()+
        root.optJSONObject("modes")?.keys()?.asSequence()?.flatMap { mode(it).asSequence() }.orEmpty().toList()).distinct()
    companion object {
        fun imageProblem(ctx:Context,base:String,source:RoleSource,res:String):String? {
            if(res.isBlank() || res.startsWith("/") || res.contains('\\') || res.split('/').any { it==".." }) return "图片路径异常"
            return runCatching {
                val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                if(source==RoleSource.ASSETS) ctx.assets.open("$base/$res").use { BitmapFactory.decodeStream(it,null,opts) }
                else {
                    val dir=File(ctx.filesDir,"roles/$base").canonicalFile
                    val file=File(dir,res).canonicalFile
                    if(!file.toPath().startsWith(dir.toPath()) || !file.isFile) return "图片文件缺失"
                    BitmapFactory.decodeFile(file.absolutePath,opts)
                }
                if(opts.outWidth<=0 || opts.outHeight<=0) "图片无法解码" else null
            }.getOrElse { "图片无法读取" }
        }
        fun forRole(ctx:Context,role:RoleDescriptor):List<Issue> = runCatching {
            val text=if(role.source==RoleSource.ASSETS) ctx.assets.open("${role.rootPath}/modes.jsonc").bufferedReader().use { it.readText() }
                else File(ctx.filesDir,"roles/${role.rootPath}/modes.jsonc").readText()
            val root=parseJsonc(text)
            val rig=RigPack(ctx,role.rootPath,role.source,root)
            val structural=RolePackageContract.validate(root).errors.map { Issue("素材包",it) }
            (structural+PackDiagnostics(root) { if (RigModes.token(it)) { if (rig.ready(it)) null else "骨骼模型或姿势无法读取" } else imageProblem(ctx,role.rootPath,role.source,it) }.all()).distinct()
        }.getOrElse { listOf(Issue("素材包","配置无法读取：${it.message}")) }
        fun badge(ctx:Context,issues:List<Issue>,title:String,edit:(()->Unit)?=null):TextView = TextView(ctx).apply {
            fun dp(v:Int)=(v*resources.displayMetrics.density+.5f).toInt()
            text="异常"; textSize=10f; includeFontPadding=false
            setTextColor(Color.WHITE)
            background=GradientDrawable().apply { setColor(0xffa45b00.toInt()); cornerRadius=dp(3).toFloat() }
            setPadding(dp(4),dp(3),dp(4),dp(3))
            contentDescription="$title：${issues.size} 项异常"
            setOnClickListener { (ctx as? Activity)?.let { show(it,title,issues,edit) } }
        }
        fun show(activity:Activity,title:String,issues:List<Issue>,edit:(()->Unit)?=null) {
            val builder=AlertDialog.Builder(activity).setTitle("异常详情 · $title")
                .setMessage(issues.distinct().joinToString("\n\n") { "${it.location}\n${it.message}" })
                .setNegativeButton("关闭",null)
            if(edit!=null) builder.setPositiveButton("查看配置") { _,_ -> edit() }
            builder.show()
        }
    }
}
