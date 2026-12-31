package com.cx.cakepet

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Editor-side compatibility catalog, deliberately separate from runtime readiness.
 * Empty pools are editable placeholders, NOT compulsory functions or playable modes.
 */
internal object RolePackNormalizer {
    const val REPORT_FILE = ".cakepet-import-report.json"
    const val ORIGINAL_FILE = "modes.original.jsonc"
    const val PRE_120_FILE = "modes.pre-1.20.jsonc"

    // Runtime contract and optional paths represented by the shipped v1.12 template.
    val supportedPaths: List<List<String>> = (
        // climb/move and climb/jump_up are legacy contract aliases, not active engine paths.
        RolePackageContract.REQUIRED_FUNCTION_PATHS.filterNot {
            it == listOf("climb", "move") || it == listOf("climb", "jump_up")
        } + listOf(
            listOf("climb", "leap", "leap"),
            listOf("climb", "leap", "landing"),
            listOf("climb", "forage", "move"),
            listOf("feed", "lure"),
            listOf("feed", "lure_fail"),
            listOf("snap", "feed", "lure"),
            listOf("snap", "feed", "lure_fail"),
            MaterialFunctionSupport.SUMMONED,
            MaterialFunctionSupport.PREVIEW
        )
    ).distinct()

    private val knownNodes: Set<List<String>> = buildSet {
        supportedPaths.forEach { path ->
            (1..path.size).forEach { add(path.take(it)) }
        }
    }
    private val leaves = supportedPaths.toSet()

    data class Issue(val type: String, val path: String, val detail: String, val raw: String? = null) {
        fun toJson(): JSONObject = JSONObject().put("type", type).put("path", path)
            .put("detail", detail).apply { if (raw != null) put("raw", raw) }
    }

    /** Structure-only upgrade, also used when loading an already-installed old pack. */
    fun completeLegacySnapPool(root: JSONObject): Boolean {
        val version = root.optString("version")
        val parts = version.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size != 2 || parts[0] != 1 || parts[1] >= 11) return false
        val snap = root.optJSONObject("functions")?.optJSONObject("snap") ?: return false
        if (snap.has("pool")) return false
        val original = snap.opt("snap_head")
        val copy = when (original) {
            is JSONArray -> JSONArray(original.toString())
            is JSONObject -> if (original.optJSONArray("modes") != null) JSONObject(original.toString()) else return false
            else -> return false
        }
        snap.put("pool", copy)
        return true
    }

    /** Preserve the effective playback policy and non-null inactive settings.
     * Legacy loop and explicit nulls are not part of newly saved v1.12 manifests.
     */
    fun normalizePlaybackFields(root: JSONObject) {
        val modes = root.optJSONObject("modes") ?: return
        for (id in modes.keys().asSequence().toList()) {
            val mode = modes.optJSONObject(id) ?: continue
            if (mode.has("loop")) {
                mode.put("loopMode", RolePackageContract.playbackMode(mode))
                mode.remove("loop")
            }
            for (key in listOf("duration", "nextMode")) {
                if (mode.has(key) && mode.isNull(key)) mode.remove(key)
            }
        }
    }

    private fun kind(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> "Object"
        is JSONArray -> "Array"
        is String -> "String"
        is Number -> "Number"
        is Boolean -> "Boolean"
        else -> value.javaClass.simpleName
    }

    /**
     * Repair known structural types, but keep unknown keys untouched.
     * A backup is required whenever an incoming value has to be replaced.
     */
    fun migrateGestureFunctions(root:JSONObject):Boolean {
        if(!FunctionAvailability.isConfigured(root) || root.optInt("gestureSchema")>=1) return false
        val functions=root.optJSONObject("functions") ?: return false
        if(functions.keys().asSequence().none { id -> ActionTree.leaves(functions.optJSONObject(id)?.optJSONArray("actions")).any { it.optString("type")=="menu.open" } }) {
            fun add(base:String,name:String,event:String,op:String,action:JSONObject) {
                var id=base; var n=1; while(functions.has(id)) { id=base+"_"+n; n++ }
                val condition=JSONObject().put("signal",JSONObject().put("event",event).put("filters",JSONArray().put(RoleAutomation.compare("event.seconds",op,0.5))))
                functions.put(id,JSONObject().put("name",name).put("scope","role").put("groups",JSONArray().put("其他")).put("conditions",condition).put("actions",JSONArray().put(action)))
            }
            add("f_menu_open","打开菜单","input.holdReleased",">=",JSONObject().put("type","menu.open"))
            add("f_menu_vibrate","长按振动","input.holdReached","==",JSONObject().put("type","vibration.play").put("duration",30))
        }
        root.put("gestureSchema",1)
        return true
    }
    fun normalize(root: JSONObject): List<Issue> {
        PackSpace.normalize(root)
        val issues = mutableListOf<Issue>()
        for ((field, default) in listOf(
            "functions" to { JSONObject() },
            "modes" to { JSONObject() }
        )) {
            val original = root.opt(field)
            if (original !is JSONObject) {
                if (root.has(field)) issues += Issue("格式不支持", field,
                    "预期 Object，实际 ${kind(original)}；已创建可编辑结构，原值保存在原始配置中",
                    original?.toString())
                else issues += Issue("已补全", field, "缺少顶层对象，已创建空结构")
                root.put(field, default())
            }
        }
        val modes = root.getJSONObject("modes")
        if (root.opt("modeGroups") !is JSONArray) {
            // Keep declared empty groups; referenced names are appended by syncOrders().
            val names = linkedSetOf<String>()
            modes.keys().forEach { key ->
                val groups = modes.optJSONObject(key)?.optJSONArray("groups")
                if (groups != null) for (i in 0 until groups.length()) {
                    val name = groups.optString(i)
                    if (name.isNotBlank() && name != "全部" && name != "未分组") names.add(name)
                }
            }
            if (root.has("modeGroups")) issues += Issue("格式不支持", "modeGroups",
                "预期 Array，已重新建立列表", root.opt("modeGroups")?.toString())
            else issues += Issue("已补全", "modeGroups", "已建立动画组列表")
            root.put("modeGroups", JSONArray().apply { names.forEach { put(it) } })
        }
        for (id in modes.keys().asSequence().toList()) {
            val raw = modes.opt(id)
            if (raw !is JSONObject) {
                issues += Issue("格式不支持", "modes/$id",
                    "预期 Object，实际 ${kind(raw)}；已用空动作占位，原值保存在原始配置中",
                    raw?.toString())
                modes.put(id, JSONObject().put("frames", JSONArray()))
            } else if (!RigModes.skeletal(raw) && raw.optJSONArray("frames") == null) {
                val previous = raw.opt("frames")
                issues += Issue(if (raw.has("frames")) "格式不支持" else "已补全",
                    "modes/$id/frames",
                    if (raw.has("frames")) "预期 Array，实际 ${kind(previous)}；已替换为空帧列表"
                    else "已补全空帧列表（不会生成图片）", previous?.toString())
                raw.put("frames", JSONArray())
            }
        }
        normalizePlaybackFields(root)
        if (FunctionAvailability.isConfigured(root)) {
            // 1.20 menu gestures are authored. Do not recreate deleted functions.
            // A migrated pack can be exported and imported without its local report.
            // Retain diagnostic visibility for legacy values carried in the manifest.
            root.optJSONObject(RolePackMigration.UNMAPPED)?.let { legacy ->
                legacy.keys().forEach { path ->
                    if(path.substringAfterLast('/') !in setOf("note","usage"))
                        issues += Issue("格式不支持","functions/$path","旧版未转换的配置已保留",legacy.opt(path)?.toString())
                }
            }
            for (field in listOf("variables", "rules", CompoundConditions.FIELD)) {
                val old = root.opt(field)
                if (old !is JSONObject) {
                    issues += Issue(if (root.has(field)) "格式不支持" else "已补全", field,
                        "已创建空配置对象", old?.toString())
                    root.put(field, JSONObject())
                }
            }
            if (root.optJSONArray("functionGroups") == null) {
                val groups = linkedSetOf<String>()
                val fs = root.getJSONObject("functions")
                fs.keys().forEach { id ->
                    EngineRegistry.strings(fs.optJSONObject(id)?.optJSONArray("groups")).forEach { groups.add(it) }
                }
                issues += Issue(if (root.has("functionGroups")) "格式不支持" else "已补全",
                    "functionGroups", "已建立功能分组列表", root.opt("functionGroups")?.toString())
                root.put("functionGroups", JSONArray().apply { groups.forEach { put(it) } })
            }
            return issues
        }
        if (completeLegacySnapPool(root)) issues += Issue("已补全", "functions/snap/pool", "沿用原探头功能映射及碎碎念，未修改动画")
        val functions = root.getJSONObject("functions")
        // Normalize every declared function path, including ones missing from incoming JSON.
        for (path in supportedPaths) {
            var node = functions
            for (i in 0 until path.lastIndex) {
                val key = path[i]
                val prefix = path.take(i + 1).joinToString("/")
                val current = node.opt(key)
                if (current !is JSONObject || current.has("modes")) {
                    if (node.has(key)) issues += Issue("格式不支持",
                        "functions/$prefix",
                        "预期文件夹 Object，实际 ${kind(current)}；原值已备份",
                        current?.toString())
                    node.put(key, JSONObject())
                }
                node = node.getJSONObject(key)
            }
            val key = path.last()
            val value = node.opt(key)
            val valid = value is JSONArray || (value is JSONObject && value.optJSONArray("modes") != null)
            if (!valid) {
                val missing = !node.has(key)
                // An absent mapping is equivalent to an explicit empty list.
                if (!missing) issues += Issue("格式不支持",
                    "functions/${path.joinToString("/")}",
                    "预期 Array 或带 modes 数组的 Object，实际 ${kind(value)}；已创建空池，原值已备份",
                    value?.toString())
                node.put(key, JSONArray())
            }
        }
        fun scan(node: JSONObject, path: List<String>) {
            for (key in node.keys().asSequence().toList()) {
                if (key in setOf("note", "usage", "thinking", "modes")) continue
                val next = path + key
                val value = node.opt(key)
                if (next !in knownNodes) {
                    issues += Issue("未定义", "functions/${next.joinToString("/")}",
                        "当前软件没有对应的内置功能路径；已保留原值，是否执行取决于调用方",
                        value?.toString())
                }
                if (value is JSONObject && value.optJSONArray("modes") == null) scan(value, next)
            }
        }
        scan(functions, emptyList())
        return issues
    }

    /** Preserve declared empty groups, append undeclared memberships, and reconcile
     * the image directory order against the actual disk tree. Only directory names
     * are sorted; image files and frame references are never moved or rewritten.
     */
    fun syncOrders(root: JSONObject, directory: File, scanResources: Boolean = true) {
        fun names(array: JSONArray?): List<String> =
            if (array == null) emptyList() else (0 until array.length())
                .map { array.optString(it) }.filter { it.isNotBlank() }.distinct()
        fun groupOrder(field: String, catalog: JSONObject?) {
            val ordered = LinkedHashSet(names(root.optJSONArray(field)).filter {
                it != "全部" && it != "未分组"
            })
            catalog?.keys()?.asSequence()?.toList()?.sorted()?.forEach { id ->
                val refs = catalog?.optJSONObject(id)?.optJSONArray("groups")
                names(refs).filter { it != "全部" && it != "未分组" }
                    .forEach { ordered.add(it) }
            }
            root.put(field, JSONArray().apply { ordered.forEach { put(it) } })
        }
        if (FunctionAvailability.isConfigured(root)) groupOrder("functionGroups", root.optJSONObject("functions"))
        groupOrder("modeGroups", root.optJSONObject("modes"))
        groupOrder("thinkingGroups", root.optJSONObject("thinkings"))

        // v1.10: nested folder objects; preserve source-text key order.
        if (scanResources || root.optJSONObject("resourceOrder") == null) ResourceFolderOrder.sync(root, directory)
        else ResourceFolderOrder.preserve(root, directory)
    }

    fun writeReport(directory: File, sourceVersion: String?, issues: List<Issue>, parseError: String? = null) {
        val report = JSONObject()
            .put("sourceVersion", sourceVersion ?: "未知")
            .put("targetVersion", RolePackageContract.VERSION)
            .put("issues", JSONArray().apply { issues.forEach { put(it.toJson()) } })
        if (parseError != null) report.put("parseError", parseError)
        File(directory, REPORT_FILE).writeText(report.toString(2))
    }

    fun report(directory: File): JSONObject? =
        runCatching { JSONObject(File(directory, REPORT_FILE).readText()) }.getOrNull()

    fun original(directory: File): File = File(directory, ORIGINAL_FILE)
}
