package com.cx.cakepet

import android.content.Context
import android.graphics.*
import android.net.Uri
import org.json.*
import java.io.*
import java.util.UUID
import java.util.zip.*

/** File-only functions for the v1.02 material editor. */
object RolePackEditing {
    // In-process revision: only material commits invalidate cached preview engines.
    // No material-package format changes or repeated JSON reads while a preview plays.
    private val materialRevisions = mutableMapOf<String, Long>()
    @Synchronized fun revision(id: String): Long = materialRevisions[id] ?: 0L
    @Synchronized private fun markChanged(id: String) {
        materialRevisions[id] = (materialRevisions[id] ?: 0L) + 1L
    }

    /** Signal restored on-disk material to all preview caches on the next resume. */
    fun invalidateImported(ids: Collection<String>) {
        ids.forEach { markChanged(it) }
    }
    /**
     * The same transparent host, dialog shell, cards and Mode links as the
     * existing "编辑功能/动画" entry. Only its leaf filter differs: no folders.
     */
    fun showMissingFunctions(activity: android.app.Activity, instanceId: String,
                             paths: List<List<String>>) {
        val descriptor = RoleStore.descriptorForInstance(activity, instanceId)
        if (descriptor == null) {
            android.app.AlertDialog.Builder(activity)
                .setTitle("无法读取素材包")
                .setMessage("角色实例已保留，请恢复对应素材包后再尝试修复。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        activity.startActivity(android.content.Intent(activity, RolePackLinkedActivity::class.java).apply {
            putExtra("source_instance_id", instanceId)
            putExtra("linked_title", "缺失的功能动画")
            putExtra("missing_only", true)
            putStringArrayListExtra("linked_paths",
                ArrayList(paths.distinct().map { it.joinToString("/") }))
        })
    }

    fun showMissingDisplay(activity: android.app.Activity, instanceId: String) {
        val descriptor = RoleStore.descriptorForInstance(activity, instanceId)
        val dialog = android.app.AlertDialog.Builder(activity)
            .setTitle("角色暂无可显示图片")
            .setMessage("当前没有可显示的图片帧，无法显示桌面角色。可以继续编辑素材包。")
            .setNegativeButton("关闭", null)
        if (descriptor?.source == RoleSource.FILES) dialog.setPositiveButton("检查动画") { _, _ ->
            activity.startActivity(android.content.Intent(activity, RolePackEditorActivity::class.java).apply {
                putExtra("role_id", descriptor.id)
                putExtra("initial_modes_page", true)
            })
        }
        dialog.show()
    }

    fun newId() = "custom_" + UUID.randomUUID().toString().replace("-", "").take(16)
    private fun writeManifest(file:File,root:JSONObject,source:String) {
        val contents=CompactJsoncWriter.write(root,source).toByteArray(Charsets.UTF_8)
        val atomic=android.util.AtomicFile(file)
        val stream=atomic.startWrite()
        try { stream.write(contents); atomic.finishWrite(stream) }
        catch(e:Exception) { atomic.failWrite(stream); throw e }
    }
    private fun backupMigration(directory:File,source:String) {
        val original=RolePackNormalizer.original(directory)
        val target=if(original.exists() && original.readText()!=source)
            File(directory,RolePackNormalizer.PRE_120_FILE) else original
        if(!target.exists()) target.writeText(source)
    }
    internal fun migrateManifest(directory:File, ctx:Context? = null):Boolean {
        val file=File(directory,"modes.jsonc")
        if(!file.isFile) return false
        val old=file.readText()
        val root=parseJsonc(old)
        val issues=RolePackMigration.migrate(root)
        val stock = ctx != null && issues==null && PresetUpgrade.upgrade(ctx,directory,root)
        val updated = (ctx != null && CatProfiles.upgradeStock(ctx, root)) || stock
        if (issues == null && !updated) return false
        if (issues != null) {
            backupMigration(directory,old)
            RolePackNormalizer.writeReport(directory,RolePackMigration.SOURCE_VERSION,issues)
        }
        writeManifest(file,root,old)
        return true
    }
    fun migrateInstalledManifest(ctx:Context,role:RoleDescriptor) {
        if(role.source!=RoleSource.FILES) return
        runCatching {
            val folder = dir(ctx, role.rootPath)
            if (migrateManifest(folder, ctx)) {
                markChanged(role.id)
                val authors = parseAuthors(parseJsonc(File(folder, "modes.jsonc").readText()))
                if (authors != role.authors)
                    RoleStore.updateUserRole(ctx, role.id, role.displayName, role.shortName, authors)
            }
        }.onFailure { android.util.Log.w("RolePackEditing","Unable to migrate pack "+role.id,it) }
    }
    fun dir(ctx: Context, id: String): File {
        val live = File(ctx.filesDir, "roles/$id")
        val backup = File(live.parentFile, "$id.bak")
        if (!live.exists() && backup.exists()) backup.renameTo(live)
        return live
    }
    fun duplicate(ctx: Context, source: RoleDescriptor, displayName: String): String =
        duplicate(ctx, source, displayName, newId())

    fun createRig(ctx: Context, display: String, name: String): String {
        val folder = "baishu-rig"
        return duplicate(ctx, RoleDescriptor(folder, name, folder, -1), display, newId(), name)
    }

    internal fun duplicate(ctx: Context, source: RoleDescriptor, displayName: String, id: String,
                           preset: String? = null, edited: JSONObject? = null, pictures:Map<String,File> = emptyMap(),
                           sharedPreset: Boolean = false): String {
        require(displayName.isNotBlank() && displayName.length <= 60) { "请填写有效的素材包名称" }
        val target = dir(ctx, id)
        try {
            if (source.source == RoleSource.ASSETS && source.rootPath == "baishu-rig" && preset != null)
                PresetAssets.create(ctx, target, preset)
            else if (source.source == RoleSource.ASSETS) copyAssets(ctx, source.rootPath, target)
            else check(dir(ctx, source.rootPath).copyRecursively(target))
            val json = prepareEditable(target, id, displayName.trim())
            if (preset != null) {
                RigPresets.apply(ctx, json, preset)
                CatProfiles.apply(ctx, json, preset)
                json.put("shortName", CatProfiles.shortName(ctx, preset))
            }
            if (edited != null) {
                for (field in listOf("appearance", "modes", "wardrobe", "foodImages"))
                    json.put(field, edited.opt(field))
                pictures.forEach { (path,file)->
                    require(path.matches(Regex("look-[a-f0-9-]+[.]png")))
                    file.copyTo(File(target,path))
                }
                PresetAssets.ensurePortrait(ctx, target, json)
                RolePackNormalizer.syncOrders(json, target)
            }
            // A copied template already has a name: the dialog input must win.
            json.put("name", displayName.trim())
            File(target, "modes.jsonc").let { manifest ->
                manifest.writeText(CompactJsoncWriter.write(json, manifest.readText()))
            }
            RoleStore.addUserRole(ctx, UserRoleTemplate(id, json.getString("name"), id, -1,
                json.optString("shortName"), "FILES", parseAuthors(json), if (sharedPreset) preset.orEmpty() else ""))
            return id
        } catch (e: Exception) { target.deleteRecursively(); throw e }
    }
    private fun copyAssets(ctx: Context, path: String, out: File) {
        val children = ctx.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            out.parentFile?.mkdirs()
            ctx.assets.open(path).use { input -> out.outputStream().use { input.copyTo(it) } }
        } else {
            out.mkdirs()
            children.forEach { copyAssets(ctx, "$path/$it", File(out, it)) }
        }
    }
    /**
     * Import is deliberately permissive: normalize structural paths for editing,
     * retain unknown JSON members, and back up unsupported source values.
     * Runtime readiness is checked separately when adding a role to home.
     */
    fun prepareEditable(directory: File, id: String, suggestedName: String, persist: Boolean = true,
                        manifestText: String? = null): JSONObject {
        directory.mkdirs()
        val file = File(directory, "modes.jsonc")
        val source = manifestText ?: if (file.isFile) file.readText() else ""
        val result = runCatching { parseJsonc(source) }
        val parsed = result.getOrNull()
        val parseError = if (source.isNotBlank() && parsed == null)
            result.exceptionOrNull()?.message ?: "无法解析 JSONC" else null
        val json = parsed ?: JSONObject()
        val originVersion = parsed?.optString("version")?.takeIf { it.isNotBlank() }
        val migration=RolePackMigration.migrate(json)
        if(originVersion==null) json.put("version",RolePackageContract.VERSION)
        val issues=migration.orEmpty().toMutableList()
        RolePackNormalizer.normalize(json).forEach { issue ->
            if(issues.none { it.path==issue.path && it.type==issue.type }) issues.add(issue)
        }
        fun replaceWrong(field: String, expected: String, replacement: Any) {
            val old = json.opt(field)
            issues += RolePackNormalizer.Issue(
                if (json.has(field)) "格式不支持" else "已补全", field,
                if (json.has(field)) "预期 $expected，实际 ${old?.javaClass?.simpleName ?: "null"}；已填入默认值"
                else "缺失，已填入默认值", old?.toString())
            json.put(field, replacement)
        }
        json.put("id", id)
        if (json.optString("name").isBlank()) replaceWrong("name", "非空 String", suggestedName.ifBlank { id })
        if (json.optString("shortName").isBlank()) replaceWrong("shortName", "非空 String", json.optString("name"))
        if (json.optJSONArray("authors") == null) replaceWrong("authors", "Array", JSONArray().put("未知"))
        if (json.opt("decodeTarget") !is Number) replaceWrong("decodeTarget", "Number", 256)
        if (json.opt("anchorRes") !is Number) replaceWrong("anchorRes", "Number", 128)
        // Never discard malformed source, even if a best-effort editor object is possible.
        if (source.isNotBlank() && (parseError != null || originVersion != RolePackageContract.VERSION ||
                issues.any { it.type == "格式不支持" || it.type == "未定义" })) {
            val original = RolePackNormalizer.original(directory)
            if(persist && migration!=null) backupMigration(directory,source)
            else if(persist && !original.exists()) original.writeText(source)
        }
        normalizeThinkingPack(json)
        RolePackNormalizer.syncOrders(json,directory,scanResources=migration==null)
        if(migration==null) cleanPackReferences(json)
        if (persist && (parseError != null || issues.isNotEmpty() ||
            !File(directory, RolePackNormalizer.REPORT_FILE).exists())) {
            // Keep the first import report while ordinary saves/reopens change the repaired structure.
            val existing = File(directory, RolePackNormalizer.REPORT_FILE)
            if(migration!=null || !existing.exists()) RolePackNormalizer.writeReport(directory,originVersion,issues,parseError)
        }
        if(persist) writeManifest(file,json,if(parsed==null) "" else source)
        return json
    }

    fun validationErrorsForRole(ctx: Context, role: RoleDescriptor): List<String> {
        if (role.source == RoleSource.FILES) return validationErrors(dir(ctx, role.rootPath))
        val temp = File(ctx.cacheDir, "validate_${System.nanoTime()}")
        return try {
            copyAssets(ctx, role.rootPath, temp)
            validationErrors(temp)
        } finally { temp.deleteRecursively() }
    }

    fun validationErrors(directory: File): List<String> {
        val file = File(directory, "modes.jsonc")
        val json = try { parseJsonc(file.readText()).also { RolePackMigration.migrate(it) } }
        catch (e: Exception) { return listOf("modes.jsonc 解析失败：${e.message}") }
        return RolePackageContract.validate(json).errors + RolePackageContract.verifyAssets(directory, json)
    }

    fun verify(directory: File, json: JSONObject) {
        val errors = RolePackageContract.validate(json).errors + RolePackageContract.verifyAssets(directory, json)
        require(errors.isEmpty()) { errors.take(12).joinToString("\n") }
    }
    /** The editor works against the actual pack directory; it never clones its images. */
    fun draft(ctx: Context, id: String): File = dir(ctx, id)

    /** Only the JSONC manifest is saved. AtomicFile retains the old manifest on failure. */
    fun commit(ctx: Context, id: String, directory: File, json: JSONObject, resourcesChanged: Boolean = false) {
        require(json.optString("id") == id) { "角色 ID 不可变更" }
        RolePackNormalizer.normalizePlaybackFields(json)
        if (json.optJSONObject("appearance")?.optString("model")?.startsWith("baisu/") == true)
            PresetAssets.ensurePortrait(ctx, directory, json)
        RolePackNormalizer.syncOrders(json, directory, scanResources = resourcesChanged)
        cleanPackReferences(json)
        val configFile = File(directory, "modes.jsonc")
        val original = if (configFile.isFile) configFile.readText() else ""
        if(runCatching { parseJsonc(original).optString("version")==RolePackMigration.SOURCE_VERSION }.getOrDefault(false) &&
            json.optString("version") in setOf(RolePackMigration.TARGET_VERSION, RolePackageContract.VERSION)) {
            backupMigration(directory,original)
            val migrationIssues=RolePackMigration.migrate(parseJsonc(original)).orEmpty()
            RolePackNormalizer.writeReport(directory,RolePackMigration.SOURCE_VERSION,migrationIssues)
        }
        val contents = CompactJsoncWriter.write(json, original).toByteArray(Charsets.UTF_8)
        val atomic = android.util.AtomicFile(configFile)
        val stream = atomic.startWrite()
        try {
            stream.write(contents)
            atomic.finishWrite(stream)
        } catch (failure: Exception) {
            atomic.failWrite(stream)
            throw failure
        }
        RoleStore.updateUserRole(ctx, id, json.optString("name"), json.optString("shortName"), parseAuthors(json))
        markChanged(id)
        // An editable manifest is committed even when authored presentation is missing.
        // Refresh the running instance independently of animation availability.
        PetService.instance?.refreshMaterialPack(id)
    }
    fun export(ctx: Context, role: RoleDescriptor, uri: Uri,instance:String?=null,personal:Boolean=false,recommend:Boolean=false) {
        ctx.contentResolver.openOutputStream(uri)?.use { stream ->
            ZipOutputStream(stream).use { zip ->
                if (role.source == RoleSource.ASSETS) zipAssets(ctx, role.rootPath, "", zip)
                else {
                    val root = dir(ctx, role.rootPath)
                    val config = File(root, "modes.jsonc")
                    val original = config.takeIf { it.isFile }?.readText().orEmpty()
                    val normalized = parseJsonc(original)
                    val migration=RolePackMigration.migrate(normalized)
                    if(normalized.optString("version").isBlank()) normalized.put("version",RolePackageContract.VERSION)
                    RolePackNormalizer.normalize(normalized)
                    normalized.put("id", if(instance==null)role.id else newId())
                    if(instance!=null){
                        val state=Behavior130.read(ctx,instance,role.rootPath)
                        if(personal)RoleLook130.apply(normalized,state.obj("look"))
                        normalized.put("name",RoleStore.resolveDisplayName(ctx,instance))
                        normalized.put("shortName",RoleStore.resolveShortName(ctx,instance))
                        normalized.remove("recommendedSettings")
                        if(recommend)normalized.put("recommendedSettings",PortableRole.write(Behavior130(normalized,state),PetConfig.forRole(ctx,instance).getBlocking()))
                    }
                    if (normalized.optString("name").isBlank()) normalized.put("name", role.displayName)
                    if (normalized.optString("shortName").isBlank()) normalized.put("shortName", role.shortName.ifBlank { role.displayName })
                    if (normalized.optJSONArray("authors") == null) normalized.put("authors", JSONArray().put("未知"))
                    if (normalized.opt("decodeTarget") !is Number) normalized.put("decodeTarget", 256)
                    if (normalized.opt("anchorRes") !is Number) normalized.put("anchorRes", 128)
                    normalizeThinkingPack(normalized)
                    RolePackNormalizer.syncOrders(normalized,root,scanResources=migration==null)
                    if(migration==null) cleanPackReferences(normalized)
                    zip.putNextEntry(ZipEntry("modes.jsonc"))
                    zip.write(CompactJsoncWriter.writeExport(normalized, original).toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    // Keep empty image folders when exporting; the directory tree
                    // remains authoritative for resourceOrder on the next import.
                    if (root.isDirectory) root.walkTopDown().filter {
                        it.isDirectory && it != root
                    }.forEach { folder ->
                        zip.putNextEntry(ZipEntry(folder.relativeTo(root).invariantSeparatorsPath + "/"))
                        zip.closeEntry()
                    }
                    val referenced=normalized.toString()
                    if (root.isDirectory) root.walkTopDown().filter {
                        it.isFile && it != config && (!it.name.startsWith("look-") || it.name in referenced) &&
                        it.name != RolePackNormalizer.ORIGINAL_FILE &&
                        it.name != RolePackNormalizer.REPORT_FILE && it.name != RolePackNormalizer.PRE_120_FILE
                    }.forEach { file ->
                        zip.putNextEntry(ZipEntry(file.relativeTo(root).invariantSeparatorsPath))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        } ?: error("无法写入 ZIP")
    }
    private fun zipAssets(ctx: Context, path: String, relative: String, zip: ZipOutputStream) {
        val children = ctx.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            zip.putNextEntry(ZipEntry(relative))
            if (relative == "modes.jsonc") {
                val source = ctx.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
                zip.write(CompactJsoncWriter.writeExport(parseJsonc(source), source).toByteArray(Charsets.UTF_8))
            } else ctx.assets.open(path).use { it.copyTo(zip) }
            zip.closeEntry()
        } else children.forEach { zipAssets(ctx, "$path/$it",
            if (relative.isEmpty()) it else "$relative/$it", zip) }
    }
    /** Movie composites GIF frames; graphic control blocks provide frame delays. */
    /** Uniquely named folder / file, safe for imports from arbitrary filenames. */
    fun uniqueName(parent: File, proposed: String, suffix: String = ""): String {
        val base = proposed.trim().take(80).map { c ->
            if (c == '/' || c == '\\' || c.code < 32 || c == ':') '_' else c
        }.joinToString("").trim('.', ' ').ifBlank { "素材" }
        var name = base + suffix
        var number = 2
        while (File(parent, name).exists()) name = "${base}_${number++}$suffix"
        return name
    }

    /** Import GIF into its own named folder; retain original delays for later insertion. */
    fun gif(ctx: Context, uri: Uri, draft: File, parentPath: String,
            gifName: String, onWatermarkRemoved: (ImportWatermark.Corner) -> Unit = {}): JSONArray {
        val data = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取 GIF")
        require(data.size >= 13 && String(data, 0, 3, Charsets.US_ASCII) == "GIF")
        val movie = Movie.decodeByteArray(data, 0, data.size) ?: error("GIF 解码失败")
        require(movie.width() > 0 && movie.height() > 0 && movie.width().toLong() * movie.height() <= 8_000_000)
        val delays = delays(data)
        require(delays.isNotEmpty() && delays.size <= 300)
        val root = draft.canonicalFile
        val parent = File(root, parentPath).canonicalFile
        require(parent.toPath().startsWith(root.toPath())) { "无效目录" }
        parent.mkdirs()
        val folder = File(parent, uniqueName(parent, gifName.replace(Regex("(?i)\\.gif$"), "")))
        check(folder.mkdirs()) { "无法创建 GIF 文件夹" }
        val frames = JSONArray()
        val manifest = JSONArray()
        var time = 0
        val duration = movie.duration().coerceAtLeast(delays.sum())
        delays.forEachIndexed { i, delay ->
            val bmp = Bitmap.createBitmap(movie.width(), movie.height(), Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bmp)
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                movie.setTime(time.coerceAtMost((duration - 1).coerceAtLeast(0)))
                movie.draw(canvas, 0f, 0f)
                val file = File(folder, "${(i + 1).toString().padStart(4, '0')}.png")
                FileOutputStream(file).use { output ->
                    check(bmp.compress(Bitmap.CompressFormat.PNG, 100, output)) { "GIF 帧 PNG 编码失败" }
                }
                check(file.isFile && file.length() > 0L) { "GIF 帧写入失败：${file.name}" }
                // Calculate paths against the same canonical root used to create the files.
                // On Android /data/user/0 and /data/data can resolve to one directory;
                // mixing canonical children with a noncanonical base creates bad res paths.
                val relative = file.canonicalFile.relativeTo(root).invariantSeparatorsPath
                frames.put(JSONObject().put("res", relative).put("delay", delay))
                manifest.put(JSONObject().put("file", file.name).put("delay", delay))
            } finally { bmp.recycle() }
            time += delay
        }
        if (ImportWatermark.enabled(ctx)) {
            val outputFiles = (1..frames.length()).map { frame ->
                File(folder, "${frame.toString().padStart(4, '0')}.png")
            }
            ImportWatermark.cleanGif(outputFiles, ImportWatermark.level(ctx))?.let(onWatermarkRemoved)
        }
        // Keep the on-disk folder, manifest, and Mode frame references in lockstep.
        // A missing frame is an import failure, never a silently accepted resource.
        val manifestFile = File(folder, "frames.json")
        manifestFile.writeText(JSONObject().put("frames", manifest).toString(2))
        val savedManifest = JSONObject(manifestFile.readText()).getJSONArray("frames")
        check(savedManifest.length() == frames.length() && frames.length() == delays.size) {
            "GIF 帧索引数量与实际帧数量不一致"
        }
        for (index in 0 until frames.length()) {
            val frameName = savedManifest.getJSONObject(index).getString("file")
            val image = File(folder, frameName)
            val relative = frames.getJSONObject(index).getString("res")
            check(image.isFile && image.length() > 0 && image.canonicalFile ==
                File(root, relative).canonicalFile) {
                "GIF 文件夹中的帧未正确关联：$relative"
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(image.absolutePath, bounds)
            check(bounds.outWidth > 0 && bounds.outHeight > 0) {
                "GIF 已生成帧无法重新识别：$relative"
            }
        }
        return frames
    }
    private fun delays(b: ByteArray): List<Int> {
        fun u(i: Int) = b[i].toInt() and 255
        fun skip(start: Int): Int {
            var i = start
            while (i < b.size) {
                val n = u(i++)
                if (n == 0) return i
                i += n
                require(i <= b.size)
            }
            error("GIF 不完整")
        }
        var i = 13
        if ((u(10) and 128) != 0) i += 3 * (1 shl ((u(10) and 7) + 1))
        val times = mutableListOf<Int>()
        var delay = 100
        while (i < b.size) {
            when (u(i++)) {
                0x3b -> break
                0x21 -> {
                    val label = u(i++)
                    if (label == 0xf9) {
                        require(u(i) == 4)
                        delay = ((u(i+2) or (u(i+3) shl 8)) * 10).coerceAtLeast(20)
                        i += 6
                    } else i = skip(i)
                }
                0x2c -> {
                    val local = u(i+8)
                    i += 9
                    if ((local and 128) != 0) i += 3 * (1 shl ((local and 7) + 1))
                    i++
                    i = skip(i)
                    times.add(delay)
                    delay = 100
                    require(times.size <= 300)
                }
                else -> error("GIF 数据无效")
            }
        }
        return times
    }
}
