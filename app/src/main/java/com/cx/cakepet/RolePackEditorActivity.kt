package com.cx.cakepet

import android.app.AlertDialog
import android.graphics.BitmapFactory
import android.content.Intent
import com.google.android.material.snackbar.Snackbar
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ClickableSpan
import android.text.method.LinkMovementMethod
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.text.TextUtils
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Edit incomplete packs incrementally; validate strictly only when adding a home role. */
open class RolePackEditorActivity : AppCompatActivity() {
    private val linkedMode: Boolean get() = intent.hasExtra("linked_title")
    private val directFood: Boolean get() = linkedMode && intent.getBooleanExtra("linked_food", false) && intent.hasExtra("linked_food_command")
    private val directFoodSubtitle: String? get() = if (directFood) "素材包：$linkedPackName · 修改对使用此素材包的角色生效" else null
    private var linkedReadOnly = false
    private var linkedApproved = false
    private var linkedTitle = ""
    private var linkedPaths = emptySet<String>()
    private var linkedPackName = ""
    private var linkedTreeContainer: LinearLayout? = null
    private var linkedOverviewRefresher: (() -> Unit)? = null
    private var linkedEditorOpen = false
    private var linkedReturnRevision = 0L
    private var linkedHiddenDialogs: List<android.app.Dialog> = emptyList()

    /** Keep the transparent dialog host alive while a real editor Activity is on top. */
    private fun launchLinkedEditor(target: Intent) {
        if (linkedEditorOpen) return
        linkedReturnRevision = RolePackEditing.revision(id)
        linkedHiddenDialogs = navigationDialogs.filter { it.isShowing }
        linkedHiddenDialogs.asReversed().forEach { it.hide() }
        linkedEditorOpen = true
        startActivity(target)
    }

    /** Only reload material data after an edit; never recreate the original dialogs. */
    private fun resumeLinkedEditor() {
        if (!linkedEditorOpen) return
        linkedEditorOpen = false
        if (!linkedReadOnly && RolePackEditing.revision(id) != linkedReturnRevision) {
            runCatching {
                draft = RolePackEditing.draft(this, id)
                root = RolePackEditing.prepareEditable(draft, id, linkedPackName, persist = false)
                diagnosticImages.clear()
                modeAvailability.clear()
                invalidateChainThumbs()
                linkedTreeContainer?.let { tree ->
                    tree.removeAllViews()
                    renderV2LinkedCards(tree)
                }
                linkedOverviewRefresher?.invoke()
                modeDetailRefreshers.values.toList().forEach { it() }
                modeChainPickerRefreshers.values.toList().forEach { it() }
            }.onFailure { error ->
                android.util.Log.e("RolePackEditor", "Unable to refresh linked dialogs", error)
            }
        }
        val toRestore = linkedHiddenDialogs
        linkedHiddenDialogs = emptyList()
        toRestore.forEach { if (!isFinishing && !isDestroyed) it.show() }
    }
    private lateinit var linkedPack: RoleDescriptor

    /** Reuses the existing editor's actual recursive folder tree and Function dialogs. */
    private fun setupLinkedOverlay() {
        // Global settings has no owning role. Keep selection within the existing
        // material editor dialog style instead of opening an Android AlertDialog.
        if (intent.getBooleanExtra("linked_global_preview", false) &&
            intent.getStringExtra("source_instance_id") == null) {
            setContentView(FrameLayout(this).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            })
            showLinkedPackChooser()
            return
        }
        val instance = intent.getStringExtra("source_instance_id") ?: run { finish(); return }
        val pack = RoleStore.descriptorForInstance(this, instance) ?: run { finish(); return }
        linkedPack = pack
        id = pack.id
        linkedReadOnly = pack.source == RoleSource.ASSETS
        linkedPackName = pack.displayName
        linkedTitle = intent.getStringExtra("linked_title").orEmpty()
        linkedPaths = intent.getStringArrayListExtra("linked_paths").orEmpty().toSet()
        try {
            root = if (linkedReadOnly) assets.open("${pack.rootPath}/modes.jsonc")
                .bufferedReader().use { parseJsonc(it.readText()) }
            else {
                draft = RolePackEditing.draft(this, id)
                RolePackEditing.prepareEditable(draft, id, pack.displayName, persist = false)
            }
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "读取素材包失败", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        setContentView(FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.TRANSPARENT) })
        if (directFood) showDirectFood()
        else if (intent.getBooleanExtra("linked_thinking", false)) showLinkedThinking()
        else showLinkedFunctions()
    }

    /** Choose a material only where unavoidable: the app-wide setting has no role ID.
     * Reuse the normal editor dialog shell and selection row styling.
     */
    private fun showLinkedPackChooser() {
        val packs = RoleStore.orderedCatalog(this)
        if (packs.size == 1) {
            intent.putExtra("source_instance_id", packs.first().id)
            setupLinkedOverlay()
            return
        }
        val dialog = editor("选择素材包", compact = true, readOnly = true,
            subtitle = "${intent.getStringExtra("linked_title").orEmpty()} · 功能/动画") { form ->
            if (packs.isEmpty()) {
                form.addView(text("暂无素材包", 13f))
            } else packs.forEach { pack ->
                val row = detailListRow()
                row.addView(text(pack.displayName, 14f),
                    LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(text("›", 18f))
                selectionSurface(row)
                row.setOnClickListener {
                    intent.putExtra("source_instance_id", pack.id)
                    // Do not keep the selector behind the function editor.
                    navigationDialogs.toList().forEach { it.dismiss() }
                    setupLinkedOverlay()
                }
                form.addView(row, selectionRowParams())
            }
            ({ })
        }
        dialog.setOnDismissListener {
            navigationDialogs.remove(dialog)
            detailDialogs.remove(dialog)
            if (intent.getStringExtra("source_instance_id") == null &&
                !isFinishing && !isDestroyed) finish()
        }
    }

    private fun linkedConsent(action: () -> Unit) {
        if (!linkedMode || linkedApproved) { action(); return }
        showConfirmDialog(
            title = "确认编辑共享素材",
            bodyHtml = "正在编辑素材包「${linkedPackName}」，修改将影响使用此素材包的全部角色。",
            subText = "不会修改角色各自的开关、概率等独立设置。",
            positiveText = "继续编辑"
        ) {
            linkedApproved = true
            action()
        }
    }

    /** Flat material text overview, with both existing edit entry points. */
    private fun showLinkedThinking() {
        val count = RoleStore.getHomeRoles(this).count { it.templateId == id }
        val dialog = editor("碎碎念文本 · 素材包", compact = true, readOnly = true,
            subtitle = "素材包：$linkedPackName",
            readOnlyActionLabel = "编辑碎碎念 ›",
            extraAction = if (linkedReadOnly) null else ({ openLinkedThinkingEditor() })) { form ->
            addDetailSection(form, sharedNotice(
                if (linkedReadOnly) "预装素材包 · 只读" else "共享素材配置",
                count,
                if (linkedReadOnly) "预装素材包不能直接修改，请在素材包管理中复制后编辑。"
                else "修改碎碎念文本会影响使用此素材包的所有角色。",
                linkedReadOnly
            ))
            val listCard = dialogSection()
            fun redrawList() {
                listCard.removeAllViews()
                val textIds = allThinkingIds()
                listCard.addView(detailSectionHeader("碎碎念文本", "${textIds.size} 条",
                    if (linkedReadOnly) null else ({ openLinkedThinkingEditor() })))
                if (textIds.isEmpty()) {
                    listCard.addView(text("暂无碎碎念文本", 12f).apply {
                        setTextColor(getColor(R.color.cp_note))
                    })
                }
                textIds.forEachIndexed { index, textId ->
                    val row = detailListRow()
                    row.addView(detailNumber(index))
                    val body = thinkingBody(textId)
                    row.addView(text(body.ifBlank { "无效碎碎念 · 文本为空" }, 12f).apply {
                        if (body.isBlank()) setTextColor(getColor(R.color.cp_danger))
                        setPadding(0, px(3), 0, px(3))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    val uses = thinkingUses(textId).size
                    row.addView(text(if (uses == 0) "未被引用" else "${uses}次引用", 10f).apply {
                        setTextColor(getColor(R.color.cp_note))
                        setPadding(px(5), px(3), 0, px(3))
                    })
                    row.addView(text("›", 17f).apply {
                        setTextColor(getColor(R.color.cp_note))
                        setPadding(px(4), 0, 0, 0)
                    })
                    rippleCard(row)
                    rippleClick(row) {
                        if (linkedReadOnly) thinkingDetails(textId, readOnly = true)
                        else linkedConsent { thinkingDetails(textId, onSaved = { redrawList() }) }
                    }
                    listCard.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                        leftMargin = px(8)
                        topMargin = px(4)
                    })
                }
            }
            redrawList()
            linkedOverviewRefresher = { redrawList() }
            addDetailSection(form, listCard)
            ({ })
        }
        dialog.setOnDismissListener {
            navigationDialogs.remove(dialog)
            detailDialogs.remove(dialog)
            if (!isFinishing && !isDestroyed) finish()
        }
    }

    private fun showLinkedFunctions() {
        val missingOnly = intent.getBooleanExtra("missing_only", false)
        val count = RoleStore.getHomeRoles(this).count { it.templateId == id }
        val dialog = editor("${linkedTitle} · 功能/动画", compact = true,
            readOnly = true, subtitle = "素材包：${linkedPackName}",
            readOnlyActionLabel = "编辑全部功能 ›",
            extraAction = if (linkedReadOnly) null else ({ openLinkedFunctionsEditor() })) { form ->
            addDetailSection(form, sharedNotice(
                if (linkedReadOnly) "预装素材包 · 只读" else "共享素材配置",
                count,
                if (linkedReadOnly) "可查看功能、动画与碎碎念，复制素材包后可编辑。"
                else "修改后将影响使用此素材包的所有角色。",
                linkedReadOnly
            ))
            val tree = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            form.addView(tree)
            linkedTreeContainer = tree
            renderV2LinkedCards(tree)
            ({ })
        }
        dialog.setOnDismissListener {
            navigationDialogs.remove(dialog)
            detailDialogs.remove(dialog)
            if (!isFinishing && !isDestroyed) finish()
        }
    }

    /** Settings already displays the food list. Open only the requested operation. */
    private fun showDirectFood() {
        val command = intent.getStringExtra("linked_food_command")
        val key = intent.getStringExtra("linked_food_id")
        val fn = key?.let { root.optJSONObject("functions")?.optJSONObject(it) }?.takeIf { it.optString("scope") == "food" }
        linkedApproved = !linkedReadOnly
        if (command == "new" && !linkedReadOnly) { v2FunctionEditor(null,"食物"); return }
        if (key == null || fn == null) { finish(); return }
        if (command == "edit") {
            if (linkedReadOnly) v2ReadonlyFunction(key) else v2FunctionEditor(key)
            return
        }
        if (linkedReadOnly) { finish(); return }
        when (command) {
            "copy" -> {
                change { j -> j.getJSONObject("functions").put(v2Id("f"), JSONObject(fn.toString()).put("name",fn.optString("name")+" 副本")) }
                finish()
            }
            "delete" -> editor("删除食物",compact=true,confirmLabel="删除",subtitle=directFoodSubtitle) { form ->
                form.addView(v2Note("删除「"+fn.optString("name")+"」及其规则引用？"))
                ({ deleteFunction(key) })
            }
            "toggle" -> {
                val enable = !FunctionSwitches.ownEnabled(fn)
                val verb = if (enable) "启用" else "禁用"
                editor(verb+"食物",compact=true,confirmLabel=verb,subtitle=directFoodSubtitle) { form ->
                    form.addView(v2Note("确认"+verb+"「"+fn.optString("name")+"」？"))
                    ({ change { j -> j.getJSONObject("functions").getJSONObject(key).put("enabled",enable) } })
                }
            }
            else -> finish()
        }
    }

    /** Enter the complete Function mapping page from either settings-linked dialog. */
    private fun openLinkedFunctionsEditor() {
        if (linkedReadOnly) return
        linkedConsent {
            launchLinkedEditor(Intent(this, RolePackEditorActivity::class.java).apply {
                putExtra("role_id", id)
                putExtra("initial_functions_page", true)
                putExtra("return_to_linked_settings", true)
            })
        }
    }

    private fun linkedReadonlyMode(key: String) {
        val mode = root.optJSONObject("modes")?.optJSONObject(key) ?: return
        editor(key, compact = true, readOnly = true) { form ->
            val frames = RigModes.frames(key, mode)
            addDialogPreview(form, key)
            val playback = dialogSection()
            playback.addView(detailSectionHeader("播放循环", when (playbackKind(mode)) {
                "timed" -> "定时循环"
                "infinite" -> "无限循环"
                else -> "播放一次"
            }))
            val next = mode.optString("nextMode").takeUnless { it == "null" }.orEmpty()
            playback.addView(detailSectionHeader("后续动画", next.ifBlank { "无" }))
            addDetailSection(form, playback)
            val thinking = dialogSection()
            thinking.addView(detailSectionHeader("碎碎念配置", modeThinkingSummary(mode)))
            addDetailSection(form, thinking)
            val frameCard = dialogSection()
            frameCard.addView(detailSectionHeader("动画帧", "${frames?.length() ?: 0} 帧"))
            addDetailSection(form, frameCard)
            ({ })
        }
    }

    private lateinit var id: String
    private lateinit var draft: File
    private lateinit var root: JSONObject
    private lateinit var panel: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var titleText: TextView
    private lateinit var subtitleText: TextView
    private var homePreview: PagePreview? = null
    private var homeScan: kotlinx.coroutines.Job? = null
    private var pageManifest: PageManifest? = null
    private var importReport: JSONObject? = null

    private fun stopHome() {
        studio?.close()
        studio=null
        if(::scroll.isInitialized)scroll.setOnScrollChangeListener(null as View.OnScrollChangeListener?)
        homeScan?.cancel()
        homeScan = null
        homePreview?.clear()
        homePreview = null
    }
    private val expandedResourceFolders = mutableSetOf<String>()
    private var screen = "home"
    private data class EditorPage(val name: String, val mode: String, val scrollY: Int)
    private val pageHistory = java.util.ArrayDeque<EditorPage>()
    private var restoringPage = false
    private val detailDialogs = mutableListOf<android.app.Dialog>()
    // Includes editable and selection dialogs below a Mode detail.
    private val navigationDialogs = mutableListOf<android.app.Dialog>()
    private val modeDetailRefreshers = mutableMapOf<android.app.Dialog, () -> Unit>()
    // Picker rows must update their linked animation-chain text after nested edits.
    // Their checkbox state, expanded folders and ScrollView are never recreated.
    private val modeChainPickerRefreshers = mutableMapOf<android.app.Dialog, () -> Unit>()
    private data class SuspendedDetailStack(
        val originScreen: String,
        val originMode: String,
        val editorMode: String,
        val dialogs: List<android.app.Dialog>,
        val materialRevision: Long
    )
    private val suspendedDetailStacks = java.util.ArrayDeque<SuspendedDetailStack>()
    private fun openModeFromDetail(key: String) = modeDetails(key)

    /** Preserve the exact dialog instances and their input/scroll state while visiting a page.
     * A stack is necessary when a Mode editor opens another Mode editor.
     */
    private fun openModeEditorFromDetail(key: String) {
        if (linkedMode) {
            linkedConsent {
                launchLinkedEditor(Intent(this, RolePackEditorActivity::class.java)
                    .putExtra("role_id", id)
                    .putExtra("initial_mode_id", key)
                    .putExtra("return_to_linked_settings", true))
            }
            return
        }
        val alreadyHidden = suspendedDetailStacks.flatMap { it.dialogs }.toSet()
        val visible = navigationDialogs.filter { it.isShowing && it !in alreadyHidden }
        if (visible.isNotEmpty()) {
            suspendedDetailStacks.addLast(SuspendedDetailStack(
                screen, modeId, key, visible.toList(), RolePackEditing.revision(id)))
            visible.asReversed().forEach { it.hide() }
        }
        // section() records changes of page type, but not Mode -> another Mode.
        if (screen == "mode") pageHistory.addLast(EditorPage(screen, modeId, currentPageScrollY()))
        showMode(key)
    }

    private fun restoreDetailsAfterBack(leavingScreen: String, leavingMode: String) {
        val pending = suspendedDetailStacks.peekLast() ?: return
        if (leavingScreen != "mode" || leavingMode != pending.editorMode ||
            screen != pending.originScreen ||
            (screen == "mode" && modeId != pending.originMode)) return
        suspendedDetailStacks.removeLast()
        scroll.post {
            if (isFinishing || isDestroyed) return@post
            // Refresh changed content in the existing windows before making them visible.
            if (RolePackEditing.revision(id) != pending.materialRevision) {
                pending.dialogs.forEach { dialog ->
                    modeDetailRefreshers[dialog]?.invoke()
                    modeChainPickerRefreshers[dialog]?.invoke()
                }
            }
            pending.dialogs.forEach { dialog ->
                if (dialog in navigationDialogs) dialog.show()
            }
        }
    }
    // 缓存当前页的小尺寸静态预览，素材修改后失效。
    private val templateExamples = mutableMapOf<String, android.graphics.Bitmap?>()
    private val roleExamples = mutableMapOf<String, android.graphics.Bitmap?>()
    private val templateJson: JSONObject? by lazy {
        runCatching {
            assets.open("${RoleRegistry.DEFAULT.rootPath}/modes.jsonc")
                .bufferedReader().use { parseJsonc(it.readText()) }
        }.getOrNull()
    }

    /**
     * 按运行时语义展开 nextMode：无限循环是 →∞，nextMode 回到已访问动作是 →◎。
     * timed 的后续仍然可达；infinite 的 nextMode 属于未启用属性，不追踪。
     * 无缓存，以免重命名、循环选项及后继关系修改后展示旧内容。
     */
    private fun modeChain(start: String, modes: JSONObject): List<String> {
        val route = mutableListOf<String>()
        val visited = mutableSetOf<String>()
        var current = start
        while (current.isNotBlank()) {
            if (!visited.add(current)) {
                route.add(current)
                route.add("◎")
                break
            }
            route.add(current)
            val mode = modes.optJSONObject(current) ?: break
            val kind = RolePackageContract.playbackMode(mode)
            if (kind == "infinite") {
                route.add("∞")
                break
            }
            val next = mode.optString("nextMode").takeUnless { it == "null" }.orEmpty()
            if (next.isEmpty()) break
            current = next
        }
        return route
    }

    private fun modeChainText(start: String, modes: JSONObject): String =
        "[" + modeChain(start, modes).joinToString(" > ") + "]"

    /** Single title for a picker option: the complete chain, with no subtitle. */
    private fun pickerChain(start: String): TextView {
        val modes = root.getJSONObject("modes")
        val rich = SpannableStringBuilder("[")
        modeChain(start, modes).forEachIndexed { index, id ->
            if (index > 0) rich.append(" > ")
            val begin = rich.length
            val marker = id == "◎" || id == "∞"
            rich.append(id)
            val valid = marker || playableMode(id)
            if (!valid) rich.append("（异常）")
            if (!valid) rich.setSpan(
                android.text.style.ForegroundColorSpan(getColor(R.color.cp_danger)),
                begin, rich.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        rich.append("]")
        return text("", 12f).apply {
            setText(rich, TextView.BufferType.SPANNABLE)
            setPadding(0, 0, 0, 0)
        }
    }

    /**
     * Keep the existing chain syntax, and make each actual Mode name a link.
     * The infinity/loop symbols, arrows, brackets and labels remain plain text.
     * Span callbacks navigate using real Mode keys, not displayed text.
     */
    private fun linkedModeChains(
        starts: List<String>, modes: JSONObject, label: String, size: Float,
        onModeClick: (String) -> Unit
    ): TextView {
        val richText = SpannableStringBuilder(label)
        starts.forEachIndexed { chainIndex, first ->
            if (chainIndex > 0) richText.append("，")
            richText.append("[")
            modeChain(first, modes).forEachIndexed segmentLoop@{ index, segment ->
                if (index > 0) richText.append(" > ")
                // Structural terminators represent looping, not actual Mode IDs.
                if (segment == "∞" || segment == "◎") {
                    richText.append(segment)
                    return@segmentLoop
                }
                val begin = richText.length
                val exists = modes.optJSONObject(segment) != null
                val valid = exists && playableMode(segment)
                richText.append(segment)
                if (!valid) richText.append("（异常）")
                if (exists) {
                    richText.setSpan(object : ClickableSpan() {
                        override fun onClick(widget: View) { onModeClick(segment) }
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = getColor(if (valid) R.color.cp_sub else R.color.cp_danger)
                            ds.isUnderlineText = true
                        }
                    }, begin, richText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else {
                    richText.setSpan(android.text.style.ForegroundColorSpan(getColor(R.color.cp_danger)),
                        begin, richText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            richText.append("]")
        }
        return text("", size).apply {
            setText(richText, TextView.BufferType.SPANNABLE)
            movementMethod = LinkMovementMethod.getInstance()
            highlightColor = android.graphics.Color.TRANSPARENT
        }
    }

    /** 从候选动画链随机选帧，只解码卡片所需的缩略图。 */
    private fun randomFunctionFrame(candidates: List<String>, modes: JSONObject,
                                    assetRoot: String?, sampleSize: Int = 112,
                                     fileRoot: File? = null, localRig:RigPack?=null): android.graphics.Bitmap? {
        for (candidate in candidates.shuffled()) {
            val chain = modeChain(candidate, modes).distinct().filter { modes.optJSONObject(it) != null }
            for (mode in chain.shuffled()) {
                val frames = modes.optJSONObject(mode)?.let { RigModes.frames(mode, it) } ?: continue
                for (index in (0 until frames.length()).shuffled()) {
                    val frame = frames.optJSONObject(index) ?: continue
                    val res = frame.optString("res")
                    if (res.isBlank() || res.startsWith("/") || res.contains('\\') ||
                        res.split('/').any { it == ".." }) continue
                    val bitmap = runCatching {
                        if (RigModes.token(res)) {
                            val rig = localRig ?: if (modes === root.optJSONObject("modes")) editorRig() else {
                                val manifest = if (assetRoot != null) assets.open("$assetRoot/modes.jsonc").bufferedReader().use { it.readText() }
                                    else File(fileRoot ?: draft, "modes.jsonc").readText()
                                RigPack(this, assetRoot ?: (fileRoot ?: draft).name,
                                    if (assetRoot == null) RoleSource.FILES else RoleSource.ASSETS, parseJsonc(manifest))
                            }
                            return@runCatching rig.render(res)
                        }
                        if (assetRoot != null) {
                            val path = "$assetRoot/$res"
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
                            var sample = 1
                            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > sampleSize * 2) sample *= 2
                            assets.open(path).use {
                                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                                    inSampleSize = sample
                                    inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                                })
                            }
                        } else {
                            val base = (fileRoot ?: draft).canonicalFile
                            val file = File(base, res).canonicalFile
                            if (!file.toPath().startsWith(base.toPath())) null else thumb(file, sampleSize)
                        }
                    }.getOrNull() ?: continue
                    val transformed = transformedThumb(bitmap, frame.optString("transform", "none"))
                    if (transformed !== bitmap) bitmap.recycle()
                    return transformed
                }
            }
        }
        return null
    }

    // Small static previews share the chain sampler, not the surrounding card layout.
    private val chainThumbs = object : android.util.LruCache<String, android.graphics.Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount
    }
    private val missingChainThumbs = mutableSetOf<String>()

    private var thumbnailRevision=0L
    private val thumbnailWorker=Dispatchers.IO.limitedParallelism(1)
    private fun invalidateChainThumbs() {
        thumbnailRevision++
        chainThumbs.evictAll()
        missingChainThumbs.clear()
    }

    private suspend fun chainThumbnailBitmap(start: String, modes: JSONObject,
                                     pack: RoleDescriptor? = null, sampleSize: Int = px(36)): android.graphics.Bitmap? {
        val assetRoot = when {
            pack != null -> if (pack.source == RoleSource.ASSETS) pack.rootPath else null
            linkedReadOnly -> linkedPack.rootPath
            else -> null
        }
        val fileRoot = if (pack != null && pack.source == RoleSource.FILES)
            RolePackEditing.dir(this, pack.rootPath) else null
        val key = "${pack?.id ?: id}:${assetRoot ?: fileRoot?.absolutePath.orEmpty()}:$start:$sampleSize"
        chainThumbs.get(key)?.let { return it }
        if (key in missingChainThumbs) return null
        val revision=thumbnailRevision
        val local=if(modes===root.optJSONObject("modes"))editorRig() else null
        val sourceRoot=fileRoot?:if(::draft.isInitialized)draft else null
        val bitmap=withContext(thumbnailWorker) {
            chainThumbs.get(key) ?: randomFunctionFrame(listOf(start),modes,assetRoot,sampleSize,sourceRoot,local)
        }
        if(revision!=thumbnailRevision)return null
        if (bitmap == null) missingChainThumbs.add(key) else chainThumbs.put(key, bitmap)
        return bitmap
    }

    private fun bindChainThumbnail(view: ImageView, start: String, modes: JSONObject,
                                   pack: RoleDescriptor? = null) {
        // Cards in collapsed groups and beyond the viewport should not request poses.
        view.imageTintList = null
        view.setImageDrawable(object : android.graphics.drawable.Drawable() {
            private var requested = false
            override fun draw(canvas: android.graphics.Canvas) {
                if (requested || !view.isAttachedToWindow) return
                requested = true
                view.post {
                    if (view.drawable !== this || isDestroyed) return@post
                    if (!view.isAttachedToWindow) { requested = false; return@post }
                    val placeholder=view.drawable
                    lifecycleScope.launch {
                        showChainThumbnail(view,start,modes,pack,placeholder)
                    }
                }
            }
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
        })
    }

    private suspend fun showChainThumbnail(view: ImageView, start: String, modes: JSONObject,
                                   pack: RoleDescriptor?,placeholder:android.graphics.drawable.Drawable?) {
        val target = view.layoutParams?.width?.takeIf { it > 0 } ?: px(36)
        val bitmap = chainThumbnailBitmap(start, modes, pack, target)
        if(view.drawable!==placeholder||isDestroyed)return
        view.imageTintList = null
        if (bitmap != null) {
            view.setPadding(0, 0, 0, 0)
            view.setImageBitmap(bitmap)
        } else {
            view.setPadding(px(4), px(4), px(4), px(4))
            view.setImageResource(android.R.drawable.ic_menu_gallery)
            view.imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.cp_note))
        }
    }

    private fun addChainThumbnail(row: LinearLayout, start: String, modes: JSONObject,
                                  sizeDp: Int, pack: RoleDescriptor? = null): ImageView {
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(image, LinearLayout.LayoutParams(px(sizeDp), px(sizeDp)).apply {
            rightMargin = px(if (sizeDp <= 24) 4 else 6)
        })
        bindChainThumbnail(image, start, modes, pack)
        return image
    }

    private fun templateRandomFrame(path: List<String>): android.graphics.Bitmap? {
        val key = path.joinToString("/")
        if (templateExamples.containsKey(key)) return templateExamples[key]
        var cursor = templateJson?.optJSONObject("functions")
        for (segment in path.dropLast(1)) cursor = cursor?.optJSONObject(segment)
        val candidates = cursor?.optJSONArray(path.last()) ?: cursor?.optJSONObject(path.last())?.optJSONArray("modes")
        val modes = templateJson?.optJSONObject("modes")
        val bitmap = if (modes == null) null else
            randomFunctionFrame(jsonStrings(candidates), modes, RoleRegistry.DEFAULT.rootPath)
        templateExamples[key] = bitmap
        return bitmap
    }

    private fun roleRandomFrame(path: List<String>, valid: List<String>): android.graphics.Bitmap? {
        val key = path.joinToString("/")
        if (roleExamples.containsKey(key)) return roleExamples[key]
        val bitmap = randomFunctionFrame(valid, root.getJSONObject("modes"),
            if (linkedReadOnly) linkedPack.rootPath else null)
        roleExamples[key] = bitmap
        return bitmap
    }
    private var modeId = ""
    private data class ImagePickRequest(val mode: String, val action: String,
                                        val index: Int = -1, val batch: List<Int> = emptyList())
    private var pendingPick: ImagePickRequest? = null
    private var uploadedSelection = mutableListOf<String>()
    private var uploadFolder = "images"
    private var uploadAction = "library"
    private var uploadMode = ""
    private val bulkSelected = mutableSetOf<Int>()
    private var bulkBar: View? = null
    private var bulkCountView: TextView? = null
    private var activeFrameRecycler: RecyclerView? = null
    /** A frame edit changes data, not the enclosing Mode page or its scroll position. */
    private data class FrameMutation(
        val changed: List<Int> = emptyList(),
        val deleted: List<Int> = emptyList(),
        val insertedAt: Int = -1,
        val insertedCount: Int = 0,
        val replaceAll: Boolean = false
    )
    private var activeFrameUpdater: ((FrameMutation) -> Unit)? = null
    private fun refreshFrames(key: String, mutation: FrameMutation) {
        if (screen == "mode" && modeId == key && activeFrameUpdater != null) {
            activeFrameUpdater?.invoke(mutation)
        } else {
            showMode(key)
        }
    }
    private var modePageRecycler: RecyclerView? = null
    /** Guard programmatic checkbox updates from re-entering selection callbacks. */
    private var syncingBulkSelection = false
    private var resourceReplacePath: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var animation: Runnable? = null
    private var pausePreview: (() -> Unit)?=null
    private var refreshOverlay:(()->Unit)?=null
    private var seekPreview: ((Int) -> Unit)?=null
    private var playbackButton: TextView?=null
    private var frameSlider: SeekBar?=null
    private var pausedAt:Int?=null
    private fun markPausedFrame(){
        val list=activeFrameRecycler?:return
        for(i in 0 until list.childCount){
            val row=list.getChildAt(i)
            val index=list.getChildAdapterPosition(row)-1
            if(index<0)continue
            val picture=((row as? LinearLayout)?.getChildAt(1) as? LinearLayout)?.getChildAt(0)?:continue
            if(picture.isSelected!=(pausedAt==index))picture.isSelected=pausedAt==index
        }
    }
    private fun inspectFrame(index:Int){
        pausedAt=index
        val list=activeFrameRecycler?:return
        val header=list.findViewHolderForAdapterPosition(0)?.itemView
        if(header==null || header.top < -px(12)){
            (list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0,0)
        }
        seekPreview?.invoke(index)
    }

    private fun showWatermarkNotice(corner: ImportWatermark.Corner?) {
        if (corner == null || isFinishing) return
        Snackbar.make(findViewById(android.R.id.content),
            "检测到${corner.label}疑似水印并已去除", Snackbar.LENGTH_LONG)
            .setAction("设置") {
                startActivity(Intent(this, GlobalSettingsActivity::class.java))
            }
            .setActionTextColor(getColor(android.R.color.holo_blue_light))
            .show()
    }

    private fun pickedFileName(uri: Uri): String {
        val cursor = contentResolver.query(uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        return cursor?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "素材"
    }

    /** Reveal imported resources even when their parent folders were previously collapsed. */
    private fun expandResourceParents(relative: String) {
        var parent = File(relative).parent?.replace('\\', '/')
        while (!parent.isNullOrEmpty()) {
            expandedResourceFolders.add(parent)
            parent = File(parent).parent?.replace('\\', '/')
        }
    }

    private data class StagedImage(val name: String, val file: File,
                                   val watermark: ImportWatermark.Corner?)

    /** Decode one source at a time, before touching the live pack. */
    private fun stageImage(uri: Uri, name: String, output: File): StagedImage {
        require(contentResolver.getType(uri) != "image/gif" &&
            !name.endsWith(".gif", ignoreCase = true)) { "GIF 请使用导入 GIF" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法解码图片" }
        require(bounds.outWidth.toLong() * bounds.outHeight <= 8_000_000) { "图片尺寸过大" }
        val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            ?: error("无法解码图片")
        var cleaned = bitmap
        var removed: ImportWatermark.Corner? = null
        try {
            require(bitmap.width > 0 && bitmap.height > 0 &&
                bitmap.width.toLong() * bitmap.height <= 8_000_000) { "图片尺寸过大" }
            if (ImportWatermark.enabled(this)) {
                val result = ImportWatermark.clean(bitmap, ImportWatermark.level(this))
                cleaned = result.first
                removed = result.second
            }
            output.outputStream().use {
                check(cleaned.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) { "图片写入失败" }
            }
            check(output.length() > 0L) { "图片写入失败" }
            return StagedImage(name, output, removed)
        } finally {
            if (cleaned !== bitmap) cleaned.recycle()
            bitmap.recycle()
        }
    }

    /** A batch either commits all selected images together or leaves the pack unchanged.
     * Bitmap processing runs off the UI thread; the existing file transaction owns the
     * final moves, manifest save and rollback on the main thread.
     */
    private fun handleImageImport(uris: List<Uri>) {
        val request = pendingPick
        val previous = uploadedSelection.toList()
        val action = uploadAction
        val mode = uploadMode
        val folder = uploadFolder
        fun restoreChooser() {
            if (action == "chooser" && request != null) showImageChooser(request, previous)
        }
        if (uris.isEmpty()) { restoreChooser(); return }
        val revision = RolePackEditing.revision(id)
        val stage = File(cacheDir, "cakepet-image-import-${UUID.randomUUID()}")
        val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
        val (frame, body) = pickerShell(dialog, "导入图片")
        frame.findViewById<View>(R.id.btn_close_x).visibility = View.GONE
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = uris.size
        }
        val status = text("正在读取图片 · 0/${uris.size}", 13f)
        body.addView(status)
        body.addView(progress, LinearLayout.LayoutParams(-1, px(20)))
        dialog.setContentView(frame)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
        navigationDialogs.add(dialog)
        dialog.setOnDismissListener { navigationDialogs.remove(dialog) }
        Thread {
            val result = runCatching {
                check(stage.mkdirs()) { "无法创建导入临时目录" }
                val sources = uris.distinct().map { uri -> uri to pickedFileName(uri) }
                    .sortedWith(compareBy<Pair<Uri, String>> { naturalOrder(it.second) }.thenBy { it.second })
                sources.mapIndexed { index, (uri, name) ->
                    runOnUiThread {
                        if (dialog.isShowing) {
                            status.text = "正在导入 ${index + 1}/${sources.size} · $name"
                            progress.progress = index
                        }
                    }
                    try { stageImage(uri, name, File(stage, "$index.png")) }
                    catch (failure: Exception) {
                        throw IllegalStateException("导入「$name」失败：${failure.message ?: "无法读取图片"}", failure)
                    }
                }
            }
            runOnUiThread {
                try {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    dialog.dismiss()
                    val staged = result.getOrThrow()
                    require(RolePackEditing.revision(id) == revision) { "素材包已变化，请重新导入" }
                    val paths = mutableListOf<String>()
                    var insertion = -1
                    resourceChange { work, json, tx ->
                        val base = work.canonicalFile
                        val parent = File(base, folder).canonicalFile
                        require(parent.toPath().startsWith(base.toPath())) { "非法文件夹" }
                        tx.mkdir(parent)
                        staged.forEach { image ->
                            val target = File(parent, RolePackEditing.uniqueName(parent,
                                image.name.substringBeforeLast('.'), ".png"))
                            tx.created(target)
                            if (!image.file.renameTo(target)) {
                                image.file.inputStream().use { input ->
                                    target.outputStream().use { output -> input.copyTo(output) }
                                }
                            }
                            check(target.isFile && target.length() > 0L) { "图片写入失败：${image.name}" }
                            paths.add(target.canonicalFile.relativeTo(base).invariantSeparatorsPath)
                        }
                        if (action == "append") {
                            val frames = json.getJSONObject("modes").getJSONObject(mode).getJSONArray("frames")
                            insertion = frames.length()
                            paths.forEach { frames.put(JSONObject().put("res", it).put("delay", 120)) }
                        }
                    }
                    when (action) {
                        "chooser" -> if (request != null) {
                            showImageChooser(request, if (request.action == "batch") paths.take(1)
                                else (previous + paths).distinct())
                        }
                        "append" -> {
                            bulkSelected.clear()
                            refreshLivePreviews()
                            refreshFrames(mode, FrameMutation(insertedAt = insertion, insertedCount = paths.size))
                        }
                        else -> {
                            paths.forEach(::expandResourceParents)
                            if (folder.isBlank()) expandedResourceFolders.add("__root_ungrouped__")
                            images()
                        }
                    }
                    Toast.makeText(this, "已导入 ${paths.size} 张图片", Toast.LENGTH_SHORT).show()
                    showWatermarkNotice(staged.firstNotNullOfOrNull { it.watermark })
                } catch (failure: Throwable) {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, failure.message ?: "导入图片失败", Toast.LENGTH_LONG).show()
                        restoreChooser()
                    }
                } finally {
                    stage.deleteRecursively()
                    if (dialog.isShowing) dialog.dismiss()
                }
            }
        }.start()
    }

    // A batch-replace action still needs exactly one source image for all selected frames.
    private val pngPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        handleImageImport(listOfNotNull(uri))
    }
    private val resourcePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val replacing = resourceReplacePath
        resourceReplacePath = null
        if (uri != null) attempt {
            val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: error("无法解码图片")
            val (cleaned, removed) = if (ImportWatermark.enabled(this)) ImportWatermark.clean(bitmap, ImportWatermark.level(this))
                else bitmap to null
            try {
                require(bitmap.width > 0 && bitmap.height > 0 &&
                    bitmap.width.toLong() * bitmap.height <= 8_000_000) { "图片尺寸过大" }
                resourceChange { work, _, tx ->
                    val dest = if (replacing == null) {
                        val parent = File(work, "images").also { tx.mkdir(it) }
                        File(parent, RolePackEditing.uniqueName(parent,
                            pickedFileName(uri).substringBeforeLast('.'), ".png"))
                    } else File(work, replacing)
                    if (replacing != null) require(isImage(dest)) { "原图片不存在" }
                    dest.parentFile?.let(tx::mkdir)
                    val format = when (dest.extension.lowercase()) {
                        "jpg", "jpeg" -> android.graphics.Bitmap.CompressFormat.JPEG
                        "webp" -> android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS
                        else -> android.graphics.Bitmap.CompressFormat.PNG
                    }
                    tx.replace(dest) { output ->
                        output.outputStream().use {
                            check(cleaned.compress(format, 100, it)) { "图片写入失败" }
                        }
                    }
                }
            } finally {
                if (cleaned !== bitmap) cleaned.recycle()
                bitmap.recycle()
            }
            replacing?.let { resourceImageRevisions[it] = (resourceImageRevisions[it] ?: 0) + 1 }
            images()
            showWatermarkNotice(removed)
        }
    }
    private val gifPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attempt {
            val mode = uploadMode
            var paths = emptyList<String>()
            var removed: ImportWatermark.Corner? = null
            resourceChange { work, json, tx ->
                val folder = File(work, uploadFolder).canonicalFile
                require(folder.toPath().startsWith(work.canonicalFile.toPath())) { "非法文件夹" }
                tx.mkdir(folder)
                lateinit var imported: JSONArray
                tx.recordNewChildren(folder) {
                    imported = RolePackEditing.gif(this, uri, work, uploadFolder, pickedFileName(uri)) { corner ->
                        removed = corner
                    }
                }
                require(imported.length() > 0) { "GIF 没有可用帧" }
                paths = (0 until imported.length()).map { imported.getJSONObject(it).getString("res") }
                // Diagnose missing images before updating any Mode references or committing the pack.
                paths.forEach { relative ->
                    val file = File(work, relative).canonicalFile
                    require(file.toPath().startsWith(work.canonicalFile.toPath()) &&
                        file.isFile && file.length() > 0L) { "GIF 帧输出缺失：$relative" }
                }
                if (uploadAction == "overwrite" || uploadAction == "append") {
                    val current = json.getJSONObject("modes").getJSONObject(mode).getJSONArray("frames")
                    val updated = JSONArray()
                    if (uploadAction == "append")
                        for (i in 0 until current.length()) updated.put(current.getJSONObject(i))
                    for (i in 0 until imported.length()) updated.put(imported.getJSONObject(i))
                    json.getJSONObject("modes").getJSONObject(mode).put("frames", updated)
                }
            }
            when (uploadAction) {
                "append", "overwrite" -> refreshFrames(mode, FrameMutation(replaceAll = true))
                else -> {
                    paths.forEach(::expandResourceParents)
                    images()
                }
            }
            showWatermarkNotice(removed)
        }
    }

    private val multipleImagePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        handleImageImport(uris)
    }

    private fun startUpload(gif: Boolean, folder: String = "", action: String = "library",
                            mode: String = "", request: ImagePickRequest? = null,
                            previous: List<String> = emptyList()) {
        uploadFolder = folder
        uploadAction = action
        uploadMode = mode
        pendingPick = request
        uploadedSelection = previous.toMutableList()
        if (gif) gifPicker.launch(arrayOf("image/gif"))
        else if (request?.action == "batch") pngPicker.launch(arrayOf("image/*"))
        else multipleImagePicker.launch(arrayOf("image/*"))
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (linkedMode) { setupLinkedOverlay(); return }
        id = intent.getStringExtra("role_id") ?: run { finish(); return }
        setContentView(R.layout.activity_role_pack_editor)
        findViewById<View>(R.id.status_bar_spacer).apply {
            layoutParams.height = getStatusBarHeight()
            requestLayout()
        }
        findViewById<ImageView>(R.id.iv_back).setOnClickListener { navigateBack() }
        titleText = findViewById(R.id.tv_title)
        subtitleText = findViewById(R.id.tv_title_sub)
        findViewById<TextView>(R.id.tv_mode_more).setOnClickListener { anchor ->
            if (screen == "functions") { v2PageMenu(anchor); return@setOnClickListener }
            if (screen in setOf("modes", "thinkings", "images")) {
                val page = screen
                UnifiedOptionMenu.show(anchor, listOf("清理资源"), setOf("清理资源")) {
                    attempt { confirmResourceCleanup(page) }
                }
                return@setOnClickListener
            }
            if (screen != "mode") return@setOnClickListener
            val current = modeId
            UnifiedOptionMenu.show(anchor, listOf("重命名", "动画组"), emptySet()) { choice ->
                when (choice) {
                    "重命名" -> renameMode(current) { renamed -> showMode(renamed) }
                    "动画组" -> editModeGroups(current) { /* Stay on current editor. */ }
                }
            }
        }
        scroll = findViewById(R.id.editor_scroll)
        panel = findViewById(R.id.editor_content)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = navigateBack()
        })
        titleText.text = "素材包编辑"
        val name = RoleRegistry.byId(id)?.displayName ?: id
        subtitleText.text = name
        panel.addView(ProgressBar(this), LinearLayout.LayoutParams(px(32), px(32)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        val app = applicationContext
        lifecycleScope.launch {
            val loaded = try {
                withContext(Dispatchers.IO) {
                    val directory = RolePackEditing.draft(app, id)
                    val file = File(directory, "modes.jsonc")
                    val raw = if (file.isFile) file.readText() else ""
                    val editable = RolePackEditing.prepareEditable(directory, id, name,
                        persist = false, manifestText = raw)
                    Triple(directory, PageManifest(editable, raw), RolePackNormalizer.report(directory))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@RolePackEditorActivity, e.message ?: "打开失败", Toast.LENGTH_LONG).show()
                finish()
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            draft = loaded.first
            pageManifest = loaded.second
            root = loaded.second.root
            importReport = loaded.third
            if(intent.getBooleanExtra("initial_appearance",false))intent.getStringExtra("source_instance_id")?.let { role ->
                RoleLook130.apply(root,Behavior130.read(applicationContext,role,id).obj("look"))
                pageManifest=PageManifest(root)
            }
            openInitialPage()
        }
    }

    private fun openInitialPage() {
        if (intent.getBooleanExtra("initial_appearance", false)) {
            appearancePage()
            pageHistory.clear()
            return
        }
        val initialMode = intent.getStringExtra("initial_mode_id")
        val initialFunction = intent.getStringExtra("initial_function_path")
        var direct = false
        if (intent.getBooleanExtra("initial_thinking_resources", false)) { thinkingResources(); direct = true }
        if (intent.getBooleanExtra("initial_functions_page", false)) { functions(); direct = true }
        if (intent.getBooleanExtra("initial_modes_page", false)) { modes(); direct = true }
        if (!initialFunction.isNullOrBlank()) {
            val path = initialFunction.split("/")
            if (screen != "functions") functions()
            functionDetails(path, functionAnimationsAt(path))
            direct = true
        }
        if (initialMode != null && root.optJSONObject("modes")?.has(initialMode) == true) {
            showMode(initialMode)
            direct = true
        }
        if (!direct) home()
    }
    override fun onResume() {
        super.onResume()
        if (linkedMode) resumeLinkedEditor()
    }

    override fun onDestroy() {
        discardPictures()
        // Hidden Dialog windows must not outlive the Activity that owns them.
        linkedHiddenDialogs = emptyList()
        suspendedDetailStacks.clear()
        navigationDialogs.toList().asReversed().forEach { it.dismiss() }
        navigationDialogs.clear()
        detailDialogs.clear()
        modeDetailRefreshers.clear()
        modeChainPickerRefreshers.clear()
        removeBulkBar()
        removeThinkingBulkBar()
        thinkingSelectionRefreshers.clear()
        stopAnimation()
        detailPreviewTasks.values.toList().forEach { handler.removeCallbacks(it) }
        detailPreviewTasks.clear()
        previewRefreshers.clear()
        stopHome()
        invalidateChainThumbs()
        rigCache = null
        rigRoot = null
        templateExamples.clear()
        diagnosticImages.clear()
        roleExamples.clear()
        resourceCachedViews.clear()
        super.onDestroy()
    }
    private fun currentPageScrollY(): Int = modePageRecycler?.scrollY ?: scroll.scrollY

    private fun navigateBack() {
        if (savingLook) return
        if (screen == "appearance" && pendingLook) {
            showConfirmDialog(title = "形象尚未保存", bodyHtml = "放弃本次修改并返回？", positiveText = "放弃修改") {
                pendingLook = false
                discardPictures()
                root = RolePackEditing.prepareEditable(draft, id, root.optString("name"), persist = false)
                navigateBack()
            }
            return
        }
        val leavingScreen = screen
        val leavingMode = modeId
        val previous = pageHistory.pollLast() ?: run { finish(); return }
        // A page launched from the settings-linked dialog uses the internal home
        // only as a startup stepping stone. Returning to it should reveal the
        // original Settings activity, not the unrelated material-pack home.
        if (intent.getBooleanExtra("return_to_linked_settings", false) &&
            previous.name == "home") {
            finish()
            return
        }
        restoringPage = true
        try {
            modeId = previous.mode
            when (previous.name) {
                "appearance" -> appearancePage()
                "mode" -> showMode(previous.mode)
                "modes" -> modes()
                "functions" -> functions()
                "images" -> images()
                "thinkings" -> thinkingResources()
                else -> home()
            }
        } finally {
            restoringPage = false
        }
        if (previous.name == "mode") {
            modePageRecycler?.post {
                (modePageRecycler?.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(0, -previous.scrollY)
            }
        } else scroll.post { scroll.scrollTo(0, previous.scrollY) }
        restoreDetailsAfterBack(leavingScreen, leavingMode)
    }
    private fun getStatusBarHeight(): Int {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId)
        else (resources.displayMetrics.density * 24f).toInt()
    }
    private fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()
    /** Keep the editor card surface while matching the native ripple color used on home cards. */
    private fun rippleCard(view: View) {
        val mask = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = px(12).toFloat()
            setColor(android.graphics.Color.WHITE)
        }
        view.foreground = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(getColor(R.color.cp_ripple_on_light)),
            null, mask)
        view.isClickable = true
        view.isFocusable = true
    }

    /**
     * Cards which navigate or redraw immediately otherwise disappear before a short tap ripple
     * becomes visible. Delay only their click action; Android still owns press, release and
     * long-press feedback, without extra touch listeners or interfering with frame drag.
     */
    private fun rippleClick(view: View, action: () -> Unit) {
        view.setOnClickListener {
            view.postDelayed({
                if (!isFinishing && !isDestroyed) action()
            }, 110L)
        }
    }
    private fun button(label: String, click: () -> Unit) =
        com.google.android.material.button.MaterialButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            minHeight = px(42)
            minimumHeight = 0
            insetTop = 0
            insetBottom = 0
            cornerRadius = px(14)
            strokeWidth = 0
            strokeColor = android.content.res.ColorStateList.valueOf(
                getColor(R.color.cp_btn_outline_stroke))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                getColor(R.color.cp_btn_dark_bg))
            setTextColor(getColor(R.color.cp_btn_outline_text))
            setOnClickListener { click() }
        }


    /** Reuse the actual Material button inflated from the rename XML. */
    private fun dialogButton(label: String, primary: Boolean, click: () -> Unit):
        com.google.android.material.button.MaterialButton {
        val source = layoutInflater.inflate(R.layout.dialog_rename_role, null)
        val id = if (primary) R.id.btn_positive else R.id.btn_negative
        val control = source.findViewById<com.google.android.material.button.MaterialButton>(id)
        (control.parent as android.view.ViewGroup).removeView(control)
        control.text = label
        control.setOnClickListener { click() }
        return control
    }

    private fun actionPair(first: String, firstClick: () -> Unit,
                           second: String, secondClick: () -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button(first, firstClick),
            LinearLayout.LayoutParams(0, px(44), 1f).apply { rightMargin = px(5) })
        row.addView(button(second, secondClick),
            LinearLayout.LayoutParams(0, px(44), 1f).apply { leftMargin = px(5) })
        panel.addView(row, LinearLayout.LayoutParams(-1, px(44)).apply {
            topMargin = px(4)
        })
    }

    private fun menuCard(title: String, note: String, iconRes: Int, danger: Boolean = false, index: Int = -1, click: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.card_bg)
            rippleCard(this)
            setPadding(px(16), px(10), px(12), px(10))
            isClickable = true
            isFocusable = true
            rippleClick(this) { click() }
        }
        card.addView(ImageView(this).apply {
            setImageResource(iconRes)
            setBackgroundResource(if (danger) R.drawable.cp_warning else R.drawable.cp_soft)
            setPadding(px(7), px(7), px(7), px(7))
            imageTintList = android.content.res.ColorStateList.valueOf(getColor(if (danger) R.color.cp_danger else R.color.cp_accent))
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = null
        }, LinearLayout.LayoutParams(px(34), px(34)).apply { rightMargin = px(12) })
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heading.addView(text(title, 15f).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 0)
            if (danger) setTextColor(getColor(R.color.cp_danger))
        })
        labels.addView(heading)
        labels.addView(text(note, 12f).apply {
            setPadding(0, px(4), 0, 0)
            setTextColor(getColor(R.color.cp_note))
        })
        card.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(text("›", 24f))
        panel.addView(card, index, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = px(8)
        })
    }
    private fun text(value: String, size: Float = 14f): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(getColor(R.color.cp_title))
        setPadding(px(4), px(8), px(4), px(8))
    }
    private fun section(title: String, dest: String) {
        // Resource edits refresh the existing list adapter. A same-page refresh
        // must not destroy its RecyclerView, scroll anchor, drag helper or header.
        if (screen == dest && dest in setOf("modes", "images", "thinkings") &&
            modePageRecycler != null && resourcePageUpdater != null) {
            panel.removeAllViews() // temporary new header; existing header stays mounted
            return
        }
        if (screen != dest) {
            thinkingBulkSelected.clear()
            thinkingSelectionRefreshers.clear()
            removeThinkingBulkBar()
        }
        resourcePageUpdater = null
        resourceCachedPage = null
        resourceCachedViews.clear()
        resourceCachedSignatures.clear()
        removeBulkBar()
        // Only the active page owns a vertical scroller. Restore normal page
        // ScrollView before creating ordinary editor pages.
        modePageRecycler?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            modePageRecycler = null
        }
        activeFrameRecycler = null
        activeFrameUpdater = null
        frameArt=null
        scroll.visibility = View.VISIBLE
        scroll.setPadding(scroll.paddingLeft, scroll.paddingTop, scroll.paddingRight, 0)
        stopAnimation()
        stopHome()
        val pageChanged = screen != dest
        if (!restoringPage && pageChanged)
            pageHistory.addLast(EditorPage(screen, modeId, currentPageScrollY()))
        screen = dest
        panel.removeAllViews()
        titleText.text = title
        findViewById<TextView>(R.id.tv_mode_more).apply {
            visibility = if (dest in setOf("mode", "functions", "modes", "thinkings", "images")) View.VISIBLE else View.GONE
            text = if (dest in setOf("mode", "functions")) "⋯" else "⋮"
            contentDescription = when (dest) {
                "mode" -> "更多动画设置"
                "functions" -> "更多功能设置"
                else -> "更多资源操作"
            }
        }
        subtitleText.visibility=View.VISIBLE
        subtitleText.text = root.optString("name")
        if (pageChanged && !restoringPage) {
            scroll.clearFocus()
            panel.requestFocus()
            scroll.scrollTo(0, 0)
            scroll.post { if (screen == dest) scroll.scrollTo(0, 0) }
        }
    }
    private fun action(title: String, click: () -> Unit) {
        panel.addView(button(title, click), LinearLayout.LayoutParams(-1, px(46)).apply { topMargin = px(6) })
    }
    private fun attempt(block: () -> Unit) {
        runCatching(block).onFailure {
            Toast.makeText(this, it.message ?: "操作失败", Toast.LENGTH_LONG).show()
        }
    }
    private fun change(silent: Boolean = false, edit: (JSONObject) -> Unit) {
        require(!linkedMode || !linkedReadOnly && linkedApproved) { "请先确认共享素材修改" }
        val candidate = JSONObject(root.toString())
        edit(candidate)
        val visualsChanged = root.optJSONObject("appearance")?.toString() != candidate.optJSONObject("appearance")?.toString() ||
            root.optJSONObject("modes")?.toString() != candidate.optJSONObject("modes")?.toString() ||
            root.opt("anchorRes") != candidate.opt("anchorRes") || root.opt("sourceRes") != candidate.opt("sourceRes") || root.opt("decodeTarget") != candidate.opt("decodeTarget")
        val functionsChanged = root.optJSONObject("functions")?.toString() != candidate.optJSONObject("functions")?.toString() ||
            root.optJSONObject(CompoundConditions.FIELD)?.toString()!=candidate.optJSONObject(CompoundConditions.FIELD)?.toString()
        if (screen == "appearance") {
            if (savingLook) return
            root = candidate
            pendingLook = true
            appearancePage()
            return
        }
        RolePackEditing.commit(this, id, draft, candidate)
        root = candidate
        if (visualsChanged) {
            modeAvailability.clear()
            invalidateChainThumbs()
            refreshLivePreviews()
        }
        if (visualsChanged || functionsChanged) roleExamples.clear()
        // JSON has changed, but existing View text and lists are not live bindings.
        // Refresh underlying cards without navigating or collapsing folders, then
        // refresh any visible read-only function details from the current root.
        if (!linkedMode && screen == "functions") {
            val previousScroll = scroll.scrollY
            functions()
            scroll.post { if (screen == "functions") scroll.scrollTo(0, previousScroll) }
        }
        if (!linkedMode && screen == "modes") modes()
        // A picker can be temporarily hidden while its linked Mode is edited.
        // Update its existing text spans even while hidden, before it is shown again.
        modeChainPickerRefreshers.toMap().forEach { (dialog, refresh) ->
            if (dialog in navigationDialogs) refresh()
            else modeChainPickerRefreshers.remove(dialog)
        }
        if (!linkedMode && screen == "home") home()
        if (linkedMode) linkedTreeContainer?.let { tree ->
            tree.removeAllViews()
            renderV2LinkedCards(tree)
        }
        if (!silent) Toast.makeText(this,
            if (linkedMode) "素材包已保存，关联角色将使用最新配置" else "已保存",
            Toast.LENGTH_SHORT).show()
    }
    /** Common content shell; inner widgets retain their existing layout and save semantics. */
    private fun editor(title: String, compact: Boolean = false, readOnly: Boolean = false,
                       extraAction: (() -> Unit)? = null, confirmLabel: String = "保存",
                       readOnlyActionLabel: String = "重命名", subtitle: String? = null,
                       renameLayout: Boolean = false, headingAccessory: View? = null, footerAccessory: View? = null,
                       create: (LinearLayout) -> (() -> Unit)): android.app.Dialog {
        val frame = layoutInflater.inflate(R.layout.dialog_content_shell, null)
        if (renameLayout) {
            // Only the four compact rename dialogs use the home-role margins.
            val shell = frame as FrameLayout
            shell.setPadding(px(20), 0, px(20), 0)
            val card = shell.getChildAt(0) as android.view.ViewGroup
            card.layoutParams = (card.layoutParams as FrameLayout.LayoutParams).apply {
                width = minOf(px(420), resources.displayMetrics.widthPixels - px(40))
                gravity = Gravity.CENTER_HORIZONTAL
            }
            (card.getChildAt(0) as LinearLayout).setPadding(px(20), px(20), px(20), px(20))
            frame.findViewById<LinearLayout>(R.id.dialog_actions).gravity = Gravity.CENTER
            // A single-field rename has no outlined module; match the field label instead.
            frame.findViewById<LinearLayout>(R.id.dialog_heading).setPadding(0, 0, 0, 0)
        }
        frame.findViewById<TextView>(R.id.tv_title).text = title
        headingAccessory?.let { accessory ->
            val heading = frame.findViewById<LinearLayout>(R.id.dialog_heading)
            val row = heading.parent as LinearLayout
            row.addView(accessory, row.indexOfChild(heading) + 1, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(8) })
            frame.findViewById<TextView>(R.id.tv_title).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        }
        frame.findViewById<TextView>(R.id.tv_subtitle).apply {
            if (subtitle.isNullOrBlank()) visibility = View.GONE
            else { visibility = View.VISIBLE; text = subtitle }
        }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val save = create(form)
        footerAccessory?.let { accessory ->
            frame.findViewById<LinearLayout>(R.id.dialog_actions).addView(accessory, 0, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val viewport = ScrollView(this).apply {
            isFillViewport = false
            addView(form)
        }
        frame.findViewById<FrameLayout>(R.id.dialog_body_slot).addView(
            viewport, FrameLayout.LayoutParams(-1, -2))
        val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
        frame.findViewById<View>(R.id.btn_close_x).setOnClickListener { dialog.dismiss() }
        val colors=StudioStyle(this)
        for((id,main) in listOf(R.id.btn_negative to false,R.id.btn_positive to true)){
            frame.findViewById<com.google.android.material.button.MaterialButton>(id).apply{
                cornerRadius=px(15)
                elevation=0f
                strokeWidth=0
                backgroundTintList=android.content.res.ColorStateList.valueOf(if(!main)colors.soft
                    else if(confirmLabel=="删除")getColor(R.color.cp_danger) else colors.fill)
                setTextColor(if(main) colors.onFill else colors.accent)
            }
        }
        frame.findViewById<TextView>(R.id.btn_negative).apply {
            text = if (readOnly) "关闭" else "取消"
            setOnClickListener { dialog.dismiss() }
        }
        frame.findViewById<TextView>(R.id.btn_positive).apply {
            if (readOnly && extraAction == null) visibility = View.GONE
            text = if (readOnly) readOnlyActionLabel else confirmLabel
            setOnClickListener {
                if (readOnly) {
                    extraAction?.invoke()
                    return@setOnClickListener
                }
                runCatching(save).onSuccess { dialog.dismiss() }
                    .onFailure { Toast.makeText(this@RolePackEditorActivity,
                        it.message ?: "输入错误", Toast.LENGTH_LONG).show() }
            }
        }
        dialog.setContentView(frame)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setCanceledOnTouchOutside(readOnly)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
        navigationDialogs.add(dialog)
        if (readOnly) detailDialogs.add(dialog)
        dialog.setOnDismissListener {
            navigationDialogs.remove(dialog)
            detailDialogs.remove(dialog)
            modeChainPickerRefreshers.remove(dialog)
            if (directFood && navigationDialogs.isEmpty() && !linkedEditorOpen && !isFinishing && !isDestroyed) finish()
        }
        // Keep title and footer anchored, with only the content scrolling.
        fun resizeForm() {
            if (!dialog.isShowing || viewport.width <= 0) return
            val maxHeight = (resources.displayMetrics.heightPixels * 0.72f).toInt()
            val contentWidth = viewport.width.coerceAtLeast(1)
            form.measure(
                View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val desired = minOf(form.measuredHeight, maxHeight)
            if (viewport.layoutParams.height != desired) {
                viewport.layoutParams = viewport.layoutParams.apply { height = desired }
                dialog.window?.setLayout(-1, -2)
            }
        }
        form.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            viewport.post { resizeForm() }
        }
        viewport.post { resizeForm() }
        return dialog
    }

    /** Same title / X / outer spacing for pickers; picker logic owns its own footer. */
    private fun pickerShell(dialog: android.app.Dialog, title: String,
                            subtitle: String? = null, dismissOnOutside: Boolean = false): Pair<View, LinearLayout> {
        val frame = layoutInflater.inflate(R.layout.dialog_content_shell, null)
        frame.findViewById<TextView>(R.id.tv_title).text = title
        frame.findViewById<TextView>(R.id.tv_subtitle).apply {
            if (subtitle.isNullOrBlank()) visibility = View.GONE
            else { text = subtitle; visibility = View.VISIBLE }
        }
        frame.findViewById<View>(R.id.btn_close_x).setOnClickListener { dialog.dismiss() }
        dialog.setCanceledOnTouchOutside(dismissOnOutside)
        frame.findViewById<View>(R.id.dialog_actions).visibility = View.GONE
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        frame.findViewById<FrameLayout>(R.id.dialog_body_slot)
            .addView(body, FrameLayout.LayoutParams(-1, -2))
        return frame to body
    }

    /** Shared visual surface for hierarchical resource/selection rows.
     *  Only styling is shared; each picker keeps its own selection behavior.
     */
    private fun selectionSurface(view: View, isFolder: Boolean = false) {
        view.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = px(9).toFloat()
            setColor(getColor(if (isFolder) R.color.cp_card_bg else R.color.cp_bg))
            setStroke(px(1).coerceAtLeast(1), getColor(R.color.cp_divider))
        }
        rippleCard(view)
    }

    private fun selectionRowParams(depth: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = px((depth * 12).coerceAtMost(48))
            topMargin = px(4)
            bottomMargin = px(2)
        }

    private data class PickerGroupHeader(val card: LinearLayout, val glyph: TextView, val counter: TextView)

    /** Group header shared by animation and thinking pickers; checkbox belongs to its card. */
    private fun pickerGroupHeader(title: String, open: Boolean, selected: Int, total: Int,
                                  toggle: () -> Unit): PickerGroupHeader {
        val glyph = text(if (open) "▾ 📂" else "▸ 📁", folderHeadingSp)
        val counter = text("$selected/$total", folderSubtitleSp).apply {
            setTextColor(getColor(R.color.cp_note))
            setPadding(px(6), 0, 0, 0)
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            selectionSurface(this, isFolder = true)
            setPadding(px(12), px(6), px(8), px(6))
            minimumHeight = px(folderMinHeightDp)
            addView(glyph, LinearLayout.LayoutParams(px(folderGlyphWidthDp), -2))
            addView(text(title, folderHeadingSp), LinearLayout.LayoutParams(0, -2, 1f))
            addView(counter)
            // Folder expansion is immediate; keep the ripple without delaying redraw.
            setOnClickListener { toggle() }
        }
        return PickerGroupHeader(card, glyph, counter)
    }

    private fun insertPickerFolderCheckbox(card: LinearLayout, check: CheckBox, leftPaddingDp: Int) {
        card.setPadding(px(leftPaddingDp), card.paddingTop, card.paddingRight, card.paddingBottom)
        card.addView(check, 0, LinearLayout.LayoutParams(px(42), px(48)))
    }

    /** Unified folder selection: unchecked / partially checked / fully checked.
     *  Call refresh after any leaf change; checked states never rebuild the picker.
     *  Multiple appearances of a resource are keyed by its stable ID.
     */
    private fun pickerFolderCheckbox(
        label: String,
        descendants: List<String>,
        contains: (String) -> Boolean,
        setAll: (Boolean) -> Unit
    ): Pair<CheckBox, () -> Unit> {
        val check = CheckBox(this)
        val normal = check.buttonDrawable
        val partial = object : android.graphics.drawable.Drawable() {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = getColor(R.color.cp_title)
                strokeWidth = px(2).toFloat()
                strokeCap = android.graphics.Paint.Cap.ROUND
            }
            override fun draw(canvas: android.graphics.Canvas) {
                val b = bounds
                val inset = px(2).toFloat()
                paint.style = android.graphics.Paint.Style.STROKE
                canvas.drawRoundRect(android.graphics.RectF(b.left + inset, b.top + inset,
                    b.right - inset, b.bottom - inset), px(3).toFloat(), px(3).toFloat(), paint)
                paint.style = android.graphics.Paint.Style.FILL
                canvas.drawLine(b.left + px(6).toFloat(), b.exactCenterY(),
                    b.right - px(6).toFloat(), b.exactCenterY(), paint)
            }
            override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
            override fun setColorFilter(filter: android.graphics.ColorFilter?) {
                paint.colorFilter = filter
                invalidateSelf()
            }
            @Suppress("DEPRECATION")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
            override fun getIntrinsicWidth(): Int = px(22)
            override fun getIntrinsicHeight(): Int = px(22)
        }
        var syncing = false
        val refresh: () -> Unit = {
            syncing = true
            try {
                val count = descendants.count(contains)
                val mixed = count > 0 && count < descendants.size
                check.buttonDrawable = if (mixed) partial else normal
                check.isChecked = descendants.isNotEmpty() && count == descendants.size
                check.contentDescription = "$label，" + when {
                    count == 0 -> "未选"
                    count == descendants.size -> "全选"
                    else -> "半选"
                } + "，$count/${descendants.size}"
            } finally {
                syncing = false
            }
        }
        check.setOnCheckedChangeListener { _, checked ->
            if (!syncing) setAll(checked)
        }
        refresh()
        return check to refresh
    }

    /** Existing editor-page card styling. Do not change when adjusting dialogs. */
    private fun detailSection(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = px(12).toFloat()
            setColor(getColor(R.color.cp_card_bg))
            setStroke(px(1), getColor(R.color.cp_divider))
        }
        setPadding(px(10), px(9), px(10), px(9))
    }
    /** Dialog-only module: an outlined surface, with gray independent list rows. */
    private fun dialogSection(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = px(12).toFloat()
            setColor(getColor(R.color.cp_card_bg))
            setStroke(px(1), getColor(R.color.cp_divider))
        }
        setPadding(px(11), px(9), px(11), px(9))
    }
    private fun sharedNotice(title: String, instanceCount: Int,
                             message: String, locked: Boolean): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = px(12).toFloat()
                setColor(getColor(R.color.cp_bg))
            }
            setPadding(px(11), px(11), px(11), px(10))
            val headline = LinearLayout(this@RolePackEditorActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            headline.addView(ImageView(this@RolePackEditorActivity).apply {
                setImageResource(if (locked) R.drawable.ic_dialog_lock else R.drawable.ic_dialog_info)
                imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.cp_sub))
            }, LinearLayout.LayoutParams(px(18), px(18)).apply { rightMargin = px(7) })
            headline.addView(text(title, 13f).apply {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            headline.addView(text(instanceCount.toString() + " 个角色实例", 11f).apply {
                setTextColor(getColor(R.color.cp_sub))
            })
            addView(headline)
            addView(text(message, 12f).apply {
                setTextColor(getColor(R.color.cp_sub))
                setPadding(0, px(5), 0, 0)
            })
        }
    private fun detailListRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = px(8).toFloat()
            setColor(getColor(R.color.cp_bg))
        }
        setPadding(px(8), px(2), px(8), px(2))
    }
    private fun detailSectionHeader(title: String, info: String, click: (() -> Unit)? = null): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(2), 0, px(2))
            addView(text(title, 15f).apply { setPadding(px(2), px(4), px(2), px(4)) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(text(if (click != null) "$info  ›" else info, 12f).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setTextColor(getColor(R.color.cp_note))
                setPadding(px(3), px(4), px(2), px(4))
            })
            if (click != null) rippleClick(this) { click() }
        }
    private fun detailNumber(index: Int): TextView = text("${index + 1}.", 12f).apply {
        setTextColor(getColor(R.color.cp_note))
        setPadding(0, px(3), px(4), px(3))
    }
    private fun addDetailSection(form: LinearLayout, section: LinearLayout) {
        form.addView(section, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(9) })
    }

    private fun optionsDialog(title: String, items: List<String>, choose: (Int) -> Unit) {
        val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
        val (frame, body) = pickerShell(dialog, title, dismissOnOutside = true)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { index, option ->
            list.addView(text(option, 15f).apply {
                selectionSurface(this)
                setPadding(px(14), px(12), px(14), px(12))
                isClickable = true
                setOnClickListener { dialog.dismiss(); choose(index) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(5) })
        }
        body.addView(ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(-1,
                minOf(px(56 * items.size + 10), resources.displayMetrics.heightPixels / 2)))
        body.addView(dialogButton("关闭", primary = false) { dialog.dismiss() },
            LinearLayout.LayoutParams(-1, px(42)).apply { topMargin = px(10) })
        dialog.setContentView(frame)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
    }

    private fun entry(box: LinearLayout, title: String, initial: String,
                      compact: Boolean = false, placeholder: String = "请输入$title",
                      helper: String? = null, multiline: Boolean = false): EditText {
        // Use the same permanently notched label in full and compact form dialogs.
        val item = FormInputField(this)
        val field = item.configure(title, initial, placeholder, helper, multiline)
        box.addView(item, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = px(if (compact) 8 else 12)
        })
        return field
    }
    /** TextInputLayout internally wraps EditText in a FrameLayout. The actual
     * horizontally weighted layout child is the outer FormInputField. */
    private fun formFieldOf(input: EditText): FormInputField {
        var node: android.view.ViewParent? = input.parent
        while (node != null && node !is FormInputField) node = node.parent
        return node as? FormInputField ?: error("Input has no form field container")
    }

    private val modeAvailability = mutableMapOf<String, Boolean>()
    private fun rawIds() = root.getJSONObject("modes").keys().asSequence()
    private fun ids(): List<String> = rawIds().toList()
        .sortedWith(compareBy<String> { !playableMode(it) }.thenBy { it })

    private fun playableMode(modeId: String): Boolean = modeAvailability.getOrPut(modeId) {
        val probe = JSONObject().put("modes", root.optJSONObject("modes"))
            .put("functions", JSONObject().put("probe", JSONArray().put(modeId)))
        MaterialFunctionSupport.available(probe, listOf("probe")) { relative ->
            if (RigModes.token(relative)) return@available editorRig().ready(relative)
            runCatching {
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (linkedReadOnly) {
                    assets.open("${linkedPack.rootPath}/$relative").use {
                        android.graphics.BitmapFactory.decodeStream(it, null, options)
                    }
                } else {
                    val base = draft.canonicalFile
                    val image = File(base, relative).canonicalFile
                    if (!image.toPath().startsWith(base.toPath()) || !image.isFile) return@runCatching false
                    android.graphics.BitmapFactory.decodeFile(image.absolutePath, options)
                }
                options.outWidth > 0 && options.outHeight > 0
            }.getOrDefault(false)
        }
    }
    private var rigRoot: JSONObject? = null
    private var rigCache: RigPack? = null
    private var rigOverlay = false
    private fun editorRig(): RigPack {
        if (rigRoot !== root || rigCache == null) {
            val snapshot = JSONObject(root.toString())
            rigCache = if (linkedReadOnly) RigPack(this, linkedPack.rootPath, RoleSource.ASSETS, snapshot)
                else RigPack(this, id, RoleSource.FILES, snapshot)
            rigRoot = root
        }
        return requireNotNull(rigCache)
    }
    private fun rigFrames(name: String): JSONArray =
        RigModes.frames(name, root.getJSONObject("modes").getJSONObject(name)) ?: JSONArray()

    private var studio:LookStudio?=null
    private val lookPictures=mutableMapOf<String,File>()
    private fun discardPictures() {
        lookPictures.values.forEach { it.delete() }
        lookPictures.clear()
    }
    private val lookPicker=registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri->
        val editor=studio
        if(uri!=null && editor!=null) lifecycleScope.launch {
            val tmp=File.createTempFile("look-",".png",cacheDir)
            try {
                val name=pickedFileName(uri)
                withContext(Dispatchers.IO) { stageImage(uri,name,tmp) }
                if(studio===editor && !savingLook) {
                    val path="look-"+UUID.randomUUID().toString()+".png"
                    lookPictures[path]=tmp
                    editor.pictureAdded(path)
                }
            } catch(e:Exception) {
                if(e is CancellationException)throw e
                Toast.makeText(this@RolePackEditorActivity,e.message,Toast.LENGTH_LONG).show()
            } finally { if(tmp !in lookPictures.values)tmp.delete() }
        }
    }

    private var pendingLook = false
    private var savingLook = false
    private var lookRevision = 0L

    private fun appearancePage() {
        if (screen != "appearance") lookRevision = RolePackEditing.revision(id)
        section("形象", "appearance")
        val role=intent.getStringExtra("source_instance_id")
        val cat=(root.optJSONObject("appearance")?.optString("model")?.startsWith("baisu/")==true ||
            rawIds().any {root.getJSONObject("modes").optJSONObject(it)?.optString("rig")?.endsWith("baisu.cp3d.json")==true}) &&
            rawIds().any {root.getJSONObject("modes").optJSONObject(it)?.has("keyframes")==true}
        val ui=StudioStyle(this)
        subtitleText.visibility=View.GONE
        var usage="正在读取素材包用量"
        lifecycleScope.launch {
            val count=withContext(Dispatchers.IO){RoleStore.getHomeRoles(applicationContext).count{it.templateId==id}}
            usage="当前有 "+count+" 个角色使用此素材包"

        }
        fun saveOptions(){
            if(savingLook)return
            val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(px(18),px(8),px(18),px(16))}
            val dialog=com.google.android.material.bottomsheet.BottomSheetDialog(this)
            body.addView(ui.label("保存形象",18,true),-1,px(48))
            if(role!=null)body.addView(ui.chip("仅保存到当前角色",true){dialog.dismiss();publishLook(null,true)},-1,px(47))
            body.addView(ui.chip("覆盖当前素材包",true){dialog.dismiss();publishLook(null)},-1,px(47))
            body.addView(ui.label(usage,12,false,ui.subtle),-1,px(36))
            body.addView(ui.chip("另存为新素材包"){
                dialog.dismiss()
                editor("另存为新素材包",compact=true){box->
                    val name=entry(box,"素材包名称",root.optString("name")+" 副本")

                    val save:()->Unit={
                        val value=name.text.toString().trim()
                        require(value.length in 1..60){"请填写有效的素材包名称"}
                        publishLook(value)
                    }
                    save
                }
            },-1,px(47))
            dialog.setContentView(body);dialog.show()
        }
        val destinations=linkedMapOf<String,()->Unit>("功能" to {functions()},"动画" to {modes()},
            "图片" to {images()},"碎碎念" to {thinkingResources()},"基本信息" to {info()})
        if(role!=null)destinations["玩法与互动"]={
            GameplayPanel(this,role).open()
        }
        if(role!=null)destinations["角色设置"]={startActivity(Intent(this,SettingsActivity::class.java).putExtra("role_id",role))}
        val menu=ui.icon("more","功能、动画与角色设置"){
            optionsDialog("角色与素材包",destinations.keys.toList()){index->
                val name=destinations.keys.elementAt(index)
                if(savingLook)return@optionsDialog
                val open=destinations.getValue(name)
                if(pendingLook){saveOptions();return@optionsDialog}
                if(name=="角色设置"||name=="玩法与互动"||role==null)open() else
                    showConfirmDialog(title="编辑共享素材",bodyHtml="修改会应用到使用此素材包的角色。",positiveText="继续"){
                        root=RolePackEditing.prepareEditable(draft,id,root.optString("name"),persist=false)
                        pageManifest=null
                        open()
                    }
            }
        }
        if(!cat){
            val preview=ImageView(this).apply {contentDescription="形象预览"}
            panel.addView(preview,-1,px(230))
            homePreview=PagePreview(this,preview,allowPat=false,showLook=true).also{
                it.bind(RoleRegistry.byId(id),id,manifest=PageManifest(root,draft=pendingLook))
            }
            action("编辑动画"){modes()}
            action("图片与素材"){images()}
            return
        }
        val publish=ui.chip("保存 ▾",true){saveOptions()}.apply {
            background=studioShape(ui.fill,px(12));setTextColor(ui.onFill)
            contentDescription="保存形象"
        }
        val links=mutableMapOf<String,MutableSet<String>>()
        if(FunctionAvailability.isConfigured(root)){
            val modes=root.getJSONObject("modes")
            v2Entries().forEach { (id,fn)->
                v2Actions(fn).filter {it.optString("type")=="animation.set"}.forEach { action->
                    jsonStrings(action.optJSONArray("modes")).forEach {start->
                        modeChain(start,modes).filter{modes.has(it)}.forEach {name->
                            links.getOrPut(name){linkedSetOf()}.add(fn.optString("name",id))
                        }
                    }
                }
            }
        }
        studio=LookStudio(this,id,draft,lookPictures,{root},{candidate->
            root=candidate;pendingLook=true;pageManifest=null
        },{name->links[name]?.toList().orEmpty()},{lookPicker.launch(arrayOf("image/*"))})
            .also { it.attach(panel,publish,menu) }
    }

    private fun publishLook(name: String?,personal:Boolean=false) {
        if (savingLook) return
        val source = RoleRegistry.byId(id) ?: return
        val instance = intent.getStringExtra("source_instance_id")
        val snapshot = root
        val content=snapshot.toString()
        val files=lookPictures.filterKeys { it in content }
        studio?.publishing(true)
        savingLook = true
        lifecycleScope.launch {
            try {
                check(lookRevision == RolePackEditing.revision(id)) { "素材包已更新，请重新打开形象" }
                if(personal && instance!=null){
                    val state=Behavior130.read(applicationContext,instance,id)
                    val changes=withContext(Dispatchers.IO){
                        val original=parseJsonc(File(draft,"modes.jsonc").readText())
                        files.forEach { (path,file)->
                            require(path.matches(Regex("look-[a-f0-9-]+[.]png")))
                            val target=File(draft,path)
                            if(!target.exists())file.copyTo(target)
                        }
                        RoleLook130.delta(original,snapshot)
                    }
                    Behavior130.store(applicationContext,instance,id,state.put("look",changes))
                } else if (name == null) {
                    val tx=ResourceEdits(draft)
                    try {
                        files.forEach { (path,file) ->
                            val target=File(draft,path)
                            check(!target.exists())
                            tx.replace(target) { file.copyTo(it) }
                        }
                        RolePackEditing.commit(this@RolePackEditorActivity, id, draft, snapshot, resourcesChanged = true)
                        tx.finish()
                        if(instance!=null){
                            val state=Behavior130.read(applicationContext,instance,id)
                            if(state.remove("look")!=null)Behavior130.store(applicationContext,instance,id,state)
                        }
                    } catch (e:Exception) { tx.rollback();throw e }
                } else {
                    val app = applicationContext
                    val next = withContext(Dispatchers.IO) {
                        val created = RolePackEditing.duplicate(app, source, name, RolePackEditing.newId(), edited = snapshot, pictures = files)
                        if (instance != null) {
                            try { RoleStore.rebindPack(app, instance, source.id, created) }
                            catch (e: Exception) {
                                RoleStore.removeUserRole(app, created)
                                RolePackEditing.dir(app, created).deleteRecursively()
                                throw e
                            }
                        }
                        created
                    }
                    if (instance == null) {
                        pendingLook = false
                        Toast.makeText(this@RolePackEditorActivity, "已另存为新素材包", Toast.LENGTH_SHORT).show()
                        finish()
                        return@launch
                    }
                    val retained=Behavior130.read(app,instance,id)
                    retained.remove("look")
                    Behavior130.store(app,instance,next,retained,refresh=false)
                    id = next
                    intent.putExtra("role_id", next)
                    draft = RolePackEditing.dir(app, next)
                    root = RolePackEditing.prepareEditable(draft, next, name, persist = false)
                    PetService.instance?.refreshMaterialPack(next)
                }
                pendingLook = false
                discardPictures()
                invalidateChainThumbs()
                modeAvailability.clear()
                roleExamples.clear()
                pageManifest = null
                lookRevision = RolePackEditing.revision(id)
                appearancePage()
                Toast.makeText(this@RolePackEditorActivity, "已保存", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@RolePackEditorActivity, e.message ?: "保存失败", Toast.LENGTH_LONG).show()
            } finally { savingLook = false;studio?.publishing(false) }
        }
    }

    private var modelTarget:String?=null
    private var modelGroup:String?=null
    private var modelRevision=0L
    private val modelPicker=registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri->
        if(uri!=null) {
            val target=modelTarget
            val group=modelGroup
            val expected=modelRevision
            lifecycleScope.launch {
                try {
                    val model=withContext(Dispatchers.IO) {
                        val bytes=contentResolver.openInputStream(uri)?.use { input->
                            val out=java.io.ByteArrayOutputStream()
                            val buf=ByteArray(16384)
                            while(true) {
                                val n=input.read(buf)
                                if(n<0)break
                                require(out.size()+n<=8*1024*1024){"模型不能超过 8 MB"}
                                out.write(buf,0,n)
                            }
                            out.toByteArray()
                        }?:error("无法读取模型")
                        JSONObject(bytes.toString(Charsets.UTF_8)).also {
                            require(it.optString("format")=="cakepet.skeletal/1" &&
                                it.getJSONObject("poses").length()>0){"请选择有效的 .cp3d.json 模型"}
                        }
                    }
                    val poses=model.getJSONObject("poses")
                    val names=poses.keys().asSequence().toList()
                    val missing=target?.let { key->
                        EngineRegistry.objects(root.getJSONObject("modes").getJSONObject(key).getJSONArray("keyframes"))
                            .count { !poses.has(it.optString("pose")) }
                    }?:0
                    val caption=if(target==null)"初始姿势" else "未匹配的 $missing 帧将使用所选姿势"
                    optionsDialog(caption,names) { pos->
                        editor(if(target==null)"导入骨骼动画" else "更换骨骼模型") { box->
                            val input=if(target==null)entry(box,"动画名称","") else null
                            box.addView(text("共 ${names.size} 个姿势。已匹配的关键帧保留原姿势，其他动作继续使用原模型。"))
                            val save:()->Unit={
                                check(modelRevision==expected&&RolePackEditing.revision(id)==expected){"素材包已更新，请重新导入"}
                                val name=target?:input!!.text.toString().trim()
                                validId(name)
                                if(target==null)require(!root.getJSONObject("modes").has(name)){"动画名称已存在"}
                                val path="skeletal/${UUID.randomUUID()}.cp3d.json"
                                resourceChange { dir,json,tx->
                                    tx.mkdir(File(dir,"skeletal"))
                                    tx.replace(File(dir,path)){it.writeText(model.toString())}
                                    val catalog=json.getJSONObject("modes")
                                    val mode=if(target!=null)catalog.getJSONObject(target) else
                                        JSONObject().put("type","skeletal").put("loopMode","off")
                                            .put("groups",JSONArray().apply {if(group!=null)put(group)})
                                            .put("keyframes",JSONArray().put(JSONObject().put("delay",120)))
                                    mode.put("rig",path)
                                    EngineRegistry.objects(mode.getJSONArray("keyframes")).forEach {
                                        if(!poses.has(it.optString("pose")))it.put("pose",names[pos])
                                    }
                                    catalog.put(name,mode)
                                    val form=json.optJSONObject("appearance")?:JSONObject().also {json.put("appearance",it)}
                                    if(model.optString("renderer")=="baisu/2")form.put("model","baisu/2")
                                    validateRig(json,name)
                                }
                                showMode(name)
                            }
                            save
                        }
                    }
                } catch(e:CancellationException){throw e}
                catch(e:Exception){Toast.makeText(this@RolePackEditorActivity,e.message?:"模型导入失败",Toast.LENGTH_LONG).show()}
            }
        }
    }
    private fun pickModel(target:String?=null,group:String?=null) {
        modelRevision=RolePackEditing.revision(id)
        modelTarget=target
        modelGroup=group
        modelPicker.launch(arrayOf("*/*"))
    }
    private fun validateRig(json:JSONObject,name:String) {
        val validation=JSONObject(json.toString())
        validation.optJSONObject("appearance")?.remove("skeletonEnabled")
        require(RigPack(this,id,RoleSource.FILES,validation).ready("@cakepet-rig/0/$name")){"模型格式、关节或姿势数据无效"}
    }

    private fun jointEditor(key:String,model:JSONObject,pose:String,index:Int) {
        val data=model.getJSONObject("poses").getJSONObject(pose)
        val base=model.getJSONObject("joints")
        val offsets=data.optJSONObject("joints")
        val flat=model.optString("skeleton")=="cat/1"
        val joints=base.keys().asSequence().toList()
        if(data.optBoolean("scene")||joints.isEmpty()) {
            Toast.makeText(this,"独立特效没有可调整的角色关节",Toast.LENGTH_SHORT).show()
            return
        }
        optionsDialog("选择关节 · 第 ${index+1} 帧",joints){ n->
            val joint=joints[n]
            val coords=offsets?.optJSONArray(joint)?:base.getJSONArray(joint)
            val revision=RolePackEditing.revision(id)
            editor("$pose · $joint"){box->
                box.addView(text(if(flat)"相对父关节的位置，旋转角度以度为单位。" else "设置关节三维坐标。"))
                val values=listOf("横向 X","纵向 Y",if(flat)"旋转角度 °" else "深度 Z").mapIndexed { i,label->
                    entry(box,label,coords.get(i).toString()).apply {
                        inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    }
                }
                val shared=CheckBox(this).apply {text="同时修改使用该姿势的其他帧"}
                box.addView(shared)
                val save:()->Unit={
                    check(revision==RolePackEditing.revision(id)){"素材包已变化，请重新进入"}
                    val xyz=JSONArray()
                    values.forEach { field->
                        val num=field.text.toString().toDoubleOrNull()
                        require(num!=null && num.isFinite() && kotlin.math.abs(num)<=10000){"请输入有效的关节坐标"}
                        xyz.put(num)
                    }
                    val next=JSONObject(model.toString())
                    val poses=next.getJSONObject("poses")
                    val changed=JSONObject(data.toString())
                    val jointsData=changed.optJSONObject("joints")?:JSONObject().also {changed.put("joints",it)}
                    jointsData.put(joint,xyz)
                    var name=pose
                    if(!shared.isChecked) {
                        var seq=poses.length()+1
                        do {name=pose.take(42)+"-"+seq++}while(poses.has(name))
                    }
                    poses.put(name,changed)
                    resourceChange { _,json,tx->
                        val m=json.getJSONObject("modes").getJSONObject(key)
                        tx.replace(rigFile(m.getString("rig"))){it.writeText(next.toString())}
                        m.getJSONArray("keyframes").getJSONObject(index).put("pose",name)
                        validateRig(json,key)
                    }
                    refreshFrames(key,FrameMutation(replaceAll=true))
                }
                save
            }
        }
    }

    private fun rigFile(relative: String): File {
        val file = File(draft, relative).canonicalFile
        require(file.toPath().startsWith(draft.canonicalFile.toPath()) &&
            relative.endsWith(".cp3d.json", true) && file.isFile) { "骨骼文件不存在" }
        return file
    }
    private fun touchPose(key:String,model:JSONObject,pose:String,index:Int,art:StudioArt){
        val current=model.getJSONObject("poses").getJSONObject(pose)
        if(current.optBoolean("scene")){Toast.makeText(this,"独立特效没有身体关节",Toast.LENGTH_SHORT).show();return}
        if(model.optString("skeleton")!="cat/1"){jointEditor(key,model,pose,index);return}
        val version=RolePackEditing.revision(id)
        val style=StudioStyle(this)
        editor("调整姿势 · 第 "+(index+1)+" 帧"){box->
            val board=StudioPose(art,root,key,index,model,pose)
            box.addView(board,-1,px(278))
            val selected=style.chip("选择部位 ▾",true){
                optionsDialog("选择部位",StudioArt.joints){board.select(it)}
            }
            val line=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
            line.addView(selected,LinearLayout.LayoutParams(0,px(42),1f))
            line.addView(style.chip("恢复部位"){board.reset()})
            box.addView(line)
            val tilt=SeekBar(this).apply {
                max=720;progress=360;isEnabled=false;contentDescription="旋转部位"
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){if(user)board.turn(n-360)}
                    override fun onStartTrackingTouch(v:SeekBar){}
                    override fun onStopTrackingTouch(v:SeekBar){}
                })
            }
            board.onSelection={name,angle->selected.text=name+"  ▾";tilt.isEnabled=true;tilt.progress=360+angle.toInt()}
            box.addView(style.label("旋转",12,true,style.subtle))
            box.addView(tilt,-1,px(42))
            val shared=CheckBox(this).apply {text="同时修改复用此姿势的其他帧"}
            box.addView(shared)
            val save:()->Unit={
                check(version==RolePackEditing.revision(id)){"素材包已更新，请重新打开"}
                val next=model.deep()
                val poses=next.getJSONObject("poses")
                var name=pose
                if(!shared.isChecked){
                    var seq=poses.length()+1
                    do{name=pose.take(42)+"-"+seq++}while(poses.has(name))
                }
                poses.put(name,current.deep().put("joints",board.values.deep()))
                resourceChange { _,json,tx->
                    val m=json.getJSONObject("modes").getJSONObject(key)
                    tx.replace(rigFile(m.getString("rig"))){it.writeText(next.toString())}
                    m.getJSONArray("keyframes").getJSONObject(index).put("pose",name)
                    validateRig(json,key)
                }
                refreshFrames(key,FrameMutation(replaceAll=true))
            }
            save
        }
    }

    private fun poseGallery(key:String,model:JSONObject,art:StudioArt,done:(String)->Unit){
        val ui=StudioStyle(this)
        val source=root
        val names=model.getJSONObject("poses").keys().asSequence().toList()
        ui.sheet("选择姿势"){dialog,header,list->
            val input=EditText(this).apply {hint="搜索姿势";setSingleLine();textSize=14f}
            header.addView(input,-1,px(44))
            fun draw(){
                list.removeAllViews()
                val cards=names.filter {it.contains(input.text.toString(),true)}.map { name->
                    val picture=art.image("pose/"+name){
                        val frame=JSONObject().put("pose",name).put("delay",200)
                        val m=source.getJSONObject("modes").getJSONObject(key).shallow().put("keyframes",JSONArray().put(frame))
                        art.picture(source.shallow().put("modes",JSONObject().put(key,m)),key,model=model)
                    }
                    ui.tile(if(name=="idle")"静坐" else name,picture,h=78){dialog.dismiss();done(name)}
                }
                ui.grid(list,cards,3)
                if(cards.isEmpty())list.addView(text("没有找到姿势"))
            }
            input.doAfterTextChanged {draw()};draw()
        }
    }
    private fun frameTiming(art:StudioArt,key:String,index:Int,frame:JSONObject,apply:(Any,Map<String,EditText>)->Unit){
        editor("第 "+(index+1)+" 帧 · 时间与位置"){box->
            val delay=frame.optJSONArray("delay")
            val a=entry(box,"停留时间（毫秒）",delay?.optString(0)?:frame.optString("delay","120"))
            val b=entry(box,"最长停留（毫秒，可选）",delay?.optString(1).orEmpty())
            a.inputType=InputType.TYPE_CLASS_NUMBER;b.inputType=InputType.TYPE_CLASS_NUMBER
            val labels=mapOf("dx" to "左右移动","dy" to "上下移动","anchorX" to "水平锚点","anchorY" to "垂直锚点")
            val ui=StudioStyle(this)
            val precise=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;visibility=View.GONE}
            val fields=labels.mapValues { (name,label)->entry(precise,label,frame.optString(name)).apply {
                inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            }}
            val board=StudioPosition(art,root,key,index,fields)
            fields.values.forEach {it.doAfterTextChanged{board.invalidate()}}
            box.addView(board,0,LinearLayout.LayoutParams(-1,px(206)))
            val controls=LinearLayout(this)
            fun tools(){
                controls.removeAllViews()
                fun option(title:String,on:Boolean,click:()->Unit){
                    controls.addView(ui.chip(title,on,click),LinearLayout.LayoutParams(0,px(42),1f))
                }
                option("拖动角色",!board.anchor){board.anchor=false;tools()}
                option("定位点",board.anchor){board.anchor=true;tools()}
                option("还原",false){fields.forEach{(k,v)->v.setText(frame.optString(k))}}
            }
            tools();box.addView(controls,1)
            box.addView(ui.chip("精确调整位置  ▾"){
                precise.visibility=if(precise.visibility==View.VISIBLE)View.GONE else View.VISIBLE
            },-1,-2)
            box.addView(precise)
            val save:()->Unit={
                val min=a.text.toString().trim().toIntOrNull()?:error("请填写停留时间")
                val max=b.text.toString().trim().takeIf{it.isNotEmpty()}?.toInt()?:min
                require(min>0 && max>=min){"停留时间必须大于零，最长时间不能更短"}
                apply(if(max==min)min else JSONArray().put(min).put(max),fields)
            }
            save
        }
    }

    private fun editProgramMode(key: String, m: JSONObject, preview: RoleAnimationPreview) {
        preview.post { if (animation==null && preview.isAttachedToWindow && screen == "mode" && modeId == key) animate(preview, key) }
        if (m.has("motion")) {
            action("程序动作 · ${m.optString("motion")}") {
                val names = RigModes.durations.keys.toList()
                optionsDialog("程序动作", names) { i ->
                    change { it.getJSONObject("modes").getJSONObject(key).put("motion", names[i]) }
                    showMode(key)
                }
            }
            action("逐帧位移") {
                editor("逐帧位移") { box ->
                    val x = entry(box,"横向",m.optInt("dx").toString())
                    val y = entry(box,"纵向",m.optInt("dy").toString())
                    val save: () -> Unit = {
                        change { it.getJSONObject("modes").getJSONObject(key)
                            .put("dx", x.text.toString().toInt()).put("dy", y.text.toString().toInt()) }
                        showMode(key)
                    }
                    save
                }
            }
            return
        }
    }

    private var frameArt:StudioArt?=null
    private fun frameField(mode:JSONObject)=if(mode.has("keyframes"))"keyframes" else "frames"
    private fun frameField(key:String)=frameField(root.getJSONObject("modes").getJSONObject(key))
    private fun editableFrames(key:String)=root.getJSONObject("modes").getJSONObject(key).getJSONArray(frameField(key))

    private fun withFrameModel(key:String,block:(JSONObject,StudioArt)->Unit){
        val art=frameArt?:return
        val snapshot=root
        val path=snapshot.getJSONObject("modes").getJSONObject(key).optString("rig")
        lifecycleScope.launch {
            val model=withContext(StudioArt.worker){runCatching {art.model(path)}.getOrNull()}
            if(frameArt!==art || root!==snapshot || screen!="mode" || modeId!=key)return@launch
            if(model?.optJSONObject("poses")==null){
                Toast.makeText(this@RolePackEditorActivity,"无法读取姿势，请更换骨骼模型",Toast.LENGTH_SHORT).show()
            } else block(model,art)
        }
    }

    private fun chooseFramePose(key:String,indices:List<Int>,at:Int=-1){
        withFrameModel(key){model,art->
            poseGallery(key,model,art){name->
                if(at>=0)insertRigFrame(key,at,JSONObject().put("pose",name).put("delay",120))
                else {
                    change { doc->indices.forEach {doc.frames(key).getJSONObject(it).put("pose",name)} }
                    bulkSelected.clear()
                    refreshFrames(key,FrameMutation(changed=indices))
                }
            }
        }
    }

    private fun insertRigFrame(key:String,at:Int,frame:JSONObject){
        change { doc->
            val list=doc.frames(key)
            for(i in list.length() downTo at+1)list.put(i,list.get(i-1))
            list.put(at,frame)
        }
        refreshFrames(key,FrameMutation(insertedAt=at,insertedCount=1))
        activeFrameRecycler?.smoothScrollToPosition(at+1)
    }

    private fun rigFrameOptions(anchor:View,key:String,index:Int){
        val frame=editableFrames(key).getJSONObject(index)
        val choices=listOf("调整姿势","时间与位置","更换姿势","复制这一帧","在上方插入","在下方插入","删除")
        UnifiedOptionMenu.show(anchor,choices,setOf("删除")){choice->
            when(choice){
                "调整姿势"->withFrameModel(key){model,art->touchPose(key,model,frame.optString("pose","idle"),index,art)}
                "时间与位置"->frameTiming(requireNotNull(frameArt),key,index,frame){time,fields->
                    change {doc->
                        val target=doc.frames(key).getJSONObject(index).put("delay",time)
                        fields.forEach{(name,input)->putOptionalInt(target,name,input)}
                    }
                    refreshFrames(key,FrameMutation(changed=listOf(index)))
                }
                "更换姿势"->chooseFramePose(key,listOf(index))
                "复制这一帧"->insertRigFrame(key,index+1,frame.deep())
                "在上方插入","在下方插入"->chooseFramePose(key,emptyList(),index+if(choice=="在下方插入")1 else 0)
                "删除"->showConfirmDialog(title="删除第 "+(index+1)+" 帧？",bodyHtml="",positiveText="删除"){
                    attempt {
                        change{doc->val list=doc.frames(key);require(list.length()>1){"至少保留一帧"};list.remove(index)}
                        refreshFrames(key,FrameMutation(deleted=listOf(index)))
                    }
                }
            }
        }
    }

    private fun frameDuration(value:Any?):String {
        val first=(value as? JSONArray)?.optLong(0) ?: (value as? Number)?.toLong() ?: return value.toString()
        val end=(value as? JSONArray)?.optLong(1,first)?:first
        val seconds=first>=1000
        fun format(ms:Long)=if(seconds)java.math.BigDecimal.valueOf(ms,3).stripTrailingZeros().toPlainString() else ms.toString()
        return format(first)+(if(first==end)"" else "–"+format(end))+(if(seconds)" 秒" else " ms")
    }

    private fun home() {
        section("素材包编辑", "home")
        val roleName = root.optString("name").ifBlank { "角色" }
        // Same 64dp bordered preview and player as the material catalog card.
        val previewColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundResource(R.drawable.bg_thumb_border)
            clipToOutline = true
            setPadding(px(4), px(4), px(4), px(4))
        }
        previewColumn.addView(preview, LinearLayout.LayoutParams(px(64), px(64)))
        previewColumn.addView(text(roleName, 14f).apply {
            gravity = Gravity.CENTER
        })
        panel.addView(previewColumn, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = px(10)
        })
        val snapshot = pageManifest?.takeIf { it.root === root }
            ?: PageManifest(root).also { pageManifest = it }
        val role = RoleRegistry.byId(id)
        homePreview = PagePreview(this, preview).also { it.bind(role, id, manifest = snapshot) }
        val version = PageVersion(id, id, RoleSource.FILES)
        val app = applicationContext
        homeScan = lifecycleScope.launch {
            val issues = try {
                PageMaterials.issues(app, version, snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                listOf(PackDiagnostics.Issue("素材包", e.message ?: "无法完成检查"))
            }
            if (screen != "home" || snapshot.root !== root || !version.current() || isFinishing) return@launch
            if (issues.isNotEmpty()) {
                menuCard("素材包异常", "共 ${issues.size} 项，点击查看具体问题",
                    android.R.drawable.ic_dialog_alert, index = 1) {
                    PackDiagnostics.show(this@RolePackEditorActivity, roleName, issues)
                }
            }
        }
        val report = importReport
        if (report != null) {
            val issues = report.optJSONArray("issues")
            val repaired = (0 until (issues?.length() ?: 0)).count {
                issues?.optJSONObject(it)?.optString("type") == "已补全"
            }
            val unsupported = (0 until (issues?.length() ?: 0)).count {
                issues?.optJSONObject(it)?.optString("type") == "格式不支持"
            }
            val invalid = report.has("parseError")
            if (unsupported > 0 || invalid) {
                menuCard("素材包兼容检查 · ${if (invalid) "原配置需要修复" else "$unsupported 项需检查"}",
                    "已补齐 $repaired 项缺失结构；点击查看提示并在对应编辑页修复",
                    android.R.drawable.ic_dialog_alert) { showPackRepairReport() }
            }
        }
        if (rawIds().any { RigModes.skeletal(root.getJSONObject("modes").getJSONObject(it)) }) {
            menuCard("骨骼形象", "切换模板、食物，编辑形象参数与挂件", android.R.drawable.ic_menu_edit) { appearancePage() }
        }
        menuCard("基本信息", "定义了「$roleName」的身份与信息", android.R.drawable.ic_menu_info_details) { info() }
        menuCard("功能", "编辑「$roleName」的条件、行为与执行规则", android.R.drawable.ic_menu_manage) { functions() }
        menuCard("动作动画", "制定了「$roleName」有什么动作动画", android.R.drawable.ic_media_play) { modes() }
        menuCard("图片资源", "列举了「$roleName」所用的图片", android.R.drawable.ic_menu_gallery) { images() }
        menuCard("碎碎念文本", "影响了「$roleName」的思考内容", android.R.drawable.ic_dialog_email) { thinkingResources() }
    }
    /** Report is an import snapshot, not a runtime validity verdict. */
    private fun showPackRepairReport() {
        val report = RolePackNormalizer.report(draft)
        val origin = RolePackNormalizer.original(draft)
        editor("素材包兼容检查", compact = true, readOnly = true,
            subtitle = "原始版本 · ${report?.optString("sourceVersion", "未知") ?: "未知"}",
            readOnlyActionLabel = "查看功能映射",
            extraAction = {
                detailDialogs.lastOrNull { it.isShowing }?.dismiss()
                functions()
            }) { form ->
            val error = report?.optString("parseError")?.takeIf { it.isNotBlank() }
            if (error != null) form.addView(text("JSONC 解析失败：$error", 13f).apply {
                setTextColor(getColor(R.color.cp_danger))
            })
            val issues = report?.optJSONArray("issues")
            if (issues == null || issues.length() == 0) {
                form.addView(text("没有保存的导入修复记录。", 13f))
            } else for (i in 0 until issues.length()) {
                val entry = issues.optJSONObject(i) ?: continue
                val type = entry.optString("type")
                val path = entry.optString("path")
                val description = entry.optString("detail")
                val card = dialogSection()
                card.addView(text("$type · $path", 13f))
                card.addView(text(description, 11f).apply {
                    setTextColor(getColor(R.color.cp_note))
                })
                addDetailSection(form, card)
            }
            form.addView(text(
                if (origin.exists()) "原始配置已备份。请在功能、动画、碎碎念等页面修复；未支持内容仍会保留。"
                else "请在功能、动画、碎碎念等页面修复。", 11f
            ).apply { setTextColor(getColor(R.color.cp_note)) })
            ({ })
        }
    }

    private fun info() {
        editor("基本信息", compact = true) { box ->
            val name = entry(box, "名称", root.optString("name"), compact = true)
            val short = entry(box, "简称", root.optString("shortName"), compact = true)
            val decode = entry(box, "图片解码尺寸 decodeTarget", root.optInt("decodeTarget").toString(), compact = true)
            val source = entry(box, "原图基准尺寸", root.optInt("sourceRes", 1000).toString(), compact = true)
            val anchor = entry(box, "逻辑基准尺寸", root.optInt("anchorRes", 128).toString(), compact = true)
            val list = root.getJSONArray("authors")
            val author = entry(box, "作者（用逗号分隔）",
                (0 until list.length()).joinToString(",") { list.getString(it) }, compact = true)
            val note = entry(box, "备注", root.optString("note"), compact = true, multiline = true)
            val usage = entry(box, "使用说明", root.optString("usage"), compact = true, multiline = true)
            val save: () -> Unit = {
                change { json ->
                    if (note.text.toString() != json.optString("note")) json.put("note", note.text.toString())
                    if (usage.text.toString() != json.optString("usage")) json.put("usage", usage.text.toString())
                    json.put("name", name.text.toString().trim())
                    json.put("shortName", short.text.toString().trim())
                    json.put("decodeTarget", decode.text.toString().toInt())
                    json.put("sourceRes", source.text.toString().toInt().coerceAtLeast(1))
                    json.put("anchorRes", anchor.text.toString().toInt().coerceAtLeast(1))
                    json.put("authors", JSONArray().also { arr ->
                        author.text.toString().split(",", "，").map { it.trim() }
                            .filter { it.isNotEmpty() }.forEach { arr.put(it) }
                    })
                }
            }
            save
        }
    }
    /** Sampled thumbnails keep the action list small even for high-resolution artwork. */
    private fun thumb(file: File, size: Int = 112): android.graphics.Bitmap? {
        if (!file.isFile) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / sample > size * 2) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        })
    }

    private val expandedModeGroups = mutableSetOf<String>()
    private fun knownGroups(): List<String> {
        val order = root.optJSONArray("modeGroups") ?: return emptyList()
        return (0 until order.length()).map { order.optString(it) }
            .filter { it.isNotBlank() && it != "全部" && it != "未分组" }.distinct()
    }
    private fun modeGroups(key: String): List<String> {
        val valid = knownGroups().toSet()
        val groups = root.getJSONObject("modes").getJSONObject(key).optJSONArray("groups") ?: return emptyList()
        return (0 until groups.length()).map { groups.optString(it) }.filter { it in valid }.distinct()
    }
    private fun validModeGroupName(name: String): Boolean =
        name.isNotBlank() && name.length <= 40 && name != "全部" && name != "未分组" &&
            name.none { it == '/' || it.code == 92 || it.code == 10 || it.code == 13 }
    private fun newModeGroup() {
        editor("新建动画组", compact = true) { box ->
            val field = entry(box, "动画组名称", "", compact = true)
            val save: () -> Unit = {
                val name = field.text.toString().trim()
                require(validModeGroupName(name)) { "动画组名称不合法" }
                require(name !in knownGroups()) { "动画组已存在" }
                change { json ->
                    val groups = json.optJSONArray("modeGroups") ?: JSONArray()
                    groups.put(name)
                    json.put("modeGroups", groups)
                }
                modes()
            }
            save
        }
    }

    /** Reuse the same RecyclerView + ItemTouchHelper drag lifecycle as home,
     * catalog and frame lists. One expanded folder (including its children) is
     * a single movable item; fixed groups never enter the drag targets.
     */
    private var resourcePageUpdater: ((List<Pair<String, LinearLayout>>) -> Unit)? = null
    private var resourceCachedPage: String? = null
    private val resourceCachedViews = mutableMapOf<String, LinearLayout>()
    private val resourceCachedSignatures = mutableMapOf<String, String>()
    private val resourceImageRevisions = mutableMapOf<String, Int>()
    private var rootImageListRevision = 0L

    /** Reuse unchanged folder trees without even recreating thumbnails or children. */
    private fun cachedResourceGroup(page: String, key: String): LinearLayout? {
        if (resourceCachedPage != page || resourcePageUpdater == null) return null
        val saved = resourceCachedSignatures[key] ?: return null
        return resourceCachedViews[key]?.takeIf { saved == resourceGroupSignature(page, key) }
    }

    /** Stable group fingerprints let edits update only changed group cards. */
    private fun resourceGroupSignature(page: String, key: String): String {
        when (page) {
            "modes" -> {
                val members = if (key == "全部") ids()
                    else if (key == "未分组") ids().filter { modeGroups(it).isEmpty() }
                    else ids().filter { key in modeGroups(it) }
                val modes = root.getJSONObject("modes")
                return buildString {
                    append(key in expandedModeGroups)
                    members.forEach { id ->
                        append('|').append(id).append(':').append(modes.optJSONObject(id))
                        modeChain(id, modes).forEach { segment ->
                            append(':').append(segment)
                            if (segment != "∞" && segment != "◎") append(':').append(playableMode(segment))
                        }
                    }
                }
            }
            "thinkings" -> {
                val members = if (key == "全部") allThinkingIds()
                    else if (key == "未分组") allThinkingIds().filter { thinkingGroups(it).isEmpty() }
                    else allThinkingIds().filter { key in thinkingGroups(it) }
                return buildString {
                    append(key in expandedThinkingGroups)
                    members.forEach { id ->
                        append('|').append(id).append(':').append(thinkingObject().opt(id))
                        append(':').append(thinkingUses(id).joinToString { it.label(::functionPathName) })
                    }
                }
            }
            "images" -> {
                val dir = if (key.startsWith("d:")) File(draft, key.removePrefix("d:")) else draft
                val candidates = if (key.startsWith("u:")) {
                    draft.listFiles().orEmpty().filter(::isImage).asSequence()
                } else if (key.startsWith("f:")) {
                    sequenceOf(File(draft, key.removePrefix("f:")))
                } else dir.walkTopDown().filter { it.isFile }.asSequence()
                val uses = imageUses()
                return buildString {
                    append(expandedResourceFolders.contains(
                        if (key.startsWith("u:")) "__root_ungrouped__" else key.removePrefix("d:")))
                    if (key.startsWith("u:")) append(':').append(rootImageListRevision)
                    if (key.startsWith("d:")) dir.walkTopDown().filter { it.isDirectory }
                        .sortedBy { it.path }.forEach { append('|').append(it.relativeTo(draft).invariantSeparatorsPath) }
                    candidates.filter { it.isFile }.sortedBy { it.path }.forEach { file ->
                        val path = file.relativeTo(draft).invariantSeparatorsPath
                        append('|').append(path).append(':').append(file.length())
                        append(':').append(uses[path].orEmpty())
                        append(':').append(resourceImageRevisions[path] ?: 0)
                    }
                    if (key.startsWith("d:")) {
                        expandedResourceFolders.filter { it == key.removePrefix("d:") ||
                            it.startsWith(key.removePrefix("d:") + "/") }
                            .sorted().forEach { append(':').append(it) }
                    }
                }
            }
        }
        return key
    }

    private fun sortableFolderRecycler(
        rows: List<Pair<String, LinearLayout>>,
        canMove: (String) -> Boolean,
        persist: (List<String>) -> Unit,
        header: LinearLayout? = null,
        incrementalPage: String? = null
    ): RecyclerView {
        val items = rows.toMutableList()
        var signatures = if (incrementalPage != null)
            items.associate { it.first to resourceGroupSignature(incrementalPage, it.first) }
        else emptyMap()
        val recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@RolePackEditorActivity)
            isNestedScrollingEnabled = false
            clipToPadding = false
        }
        val offset = if (header != null) 1 else 0
        lateinit var touch: ItemTouchHelper
        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = items.size + offset
            override fun onCreateViewHolder(parent: android.view.ViewGroup, type: Int): RecyclerView.ViewHolder {
                val slot = FrameLayout(this@RolePackEditorActivity).apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2)
                }
                return object : RecyclerView.ViewHolder(slot) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val slot = holder.itemView as FrameLayout
                slot.removeAllViews()
                val view = if (position == 0 && header != null) header else items[position - offset].second
                (view.parent as? android.view.ViewGroup)?.removeView(view)
                slot.addView(view, FrameLayout.LayoutParams(-1, -2))
                // Drag starts only from the folder card, never from expanded
                // animation/text/image cards or nested folders.
                val index = position - offset
                if (index in items.indices && canMove(items[index].first)) {
                    (view.getChildAt(0) as? View)?.setOnLongClickListener {
                        if (incrementalPage == "thinkings" && thinkingBulkSelected.isNotEmpty()) {
                            false
                        } else {
                            touch.startDrag(holder)
                            true
                        }
                    }
                }
            }
        }
        recycler.adapter = adapter
        if (incrementalPage != null) {
            resourceCachedPage = incrementalPage
            resourceCachedViews.clear()
            resourceCachedViews.putAll(items.toMap())
            resourceCachedSignatures.clear()
            resourceCachedSignatures.putAll(signatures)
            recycler.itemAnimator = null
            resourcePageUpdater = { fresh ->
                val old = items.toList()
                val oldSignatures = signatures
                val nextSignatures = fresh.associate {
                    it.first to resourceGroupSignature(incrementalPage, it.first)
                }
                val diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(
                    object : androidx.recyclerview.widget.DiffUtil.Callback() {
                        override fun getOldListSize() = old.size
                        override fun getNewListSize() = fresh.size
                        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                            old[oldItemPosition].first == fresh[newItemPosition].first
                        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                            val key = old[oldItemPosition].first
                            return oldSignatures[key] == nextSignatures[key]
                        }
                    }, true)
                val previousViews = old.toMap()
                items.clear()
                fresh.forEach { (key, view) ->
                    val reused = if (oldSignatures[key] == nextSignatures[key])
                        previousViews[key] else null
                    items.add(key to (reused ?: view))
                }
                signatures = nextSignatures
                resourceCachedViews.clear()
                resourceCachedViews.putAll(items.toMap())
                resourceCachedSignatures.clear()
                resourceCachedSignatures.putAll(nextSignatures)
                // The first adapter row is the fixed page header, excluded from DiffUtil.
                // Shift all diff positions or notifications would accidentally target the header.
                diff.dispatchUpdatesTo(object : androidx.recyclerview.widget.ListUpdateCallback {
                    override fun onInserted(position: Int, count: Int) {
                        adapter.notifyItemRangeInserted(position + offset, count)
                    }
                    override fun onRemoved(position: Int, count: Int) {
                        adapter.notifyItemRangeRemoved(position + offset, count)
                    }
                    override fun onMoved(fromPosition: Int, toPosition: Int) {
                        adapter.notifyItemMoved(fromPosition + offset, toPosition + offset)
                    }
                    override fun onChanged(position: Int, count: Int, payload: Any?) {
                        adapter.notifyItemRangeChanged(position + offset, count, payload)
                    }
                })
            }
        }
        var dirty = false
        touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun isLongPressDragEnabled(): Boolean = false
            override fun getMovementFlags(rv: RecyclerView, holder: RecyclerView.ViewHolder): Int {
                val index = holder.bindingAdapterPosition - offset
                return if (index in items.indices && canMove(items[index].first) &&
                    !(incrementalPage == "thinkings" && thinkingBulkSelected.isNotEmpty()))
                    makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) else 0
            }
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder,
                                target: RecyclerView.ViewHolder): Boolean {
                val a = from.bindingAdapterPosition - offset
                val b = target.bindingAdapterPosition - offset
                if (a !in items.indices || b !in items.indices ||
                    !canMove(items[a].first) || !canMove(items[b].first)) return false
                items.add(b, items.removeAt(a))
                adapter.notifyItemMoved(a + offset, b + offset)
                dirty = true
                return true
            }
            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {}
            override fun clearView(rv: RecyclerView, holder: RecyclerView.ViewHolder) {
                super.clearView(rv, holder)
                if (dirty) {
                    dirty = false
                    attempt { persist(items.map { it.first }.filter(canMove)) }
                }
            }
        })
        touch.attachToRecyclerView(recycler)
        return recycler
    }

    private fun installSortableFolderPage(rows: List<Pair<String, LinearLayout>>,
                                          canMove: (String) -> Boolean,
                                          persist: (List<String>) -> Unit) {
        // On edits, preserve the existing recycler + its pinned toolbar and scroll.
        // Only changed group views are replaced using DiffUtil.
        if (modePageRecycler != null && resourcePageUpdater != null) {
            resourcePageUpdater?.invoke(rows)
            panel.removeAllViews()
            return
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        while (panel.childCount > 0) {
            val child = panel.getChildAt(0)
            panel.removeViewAt(0)
            heading.addView(child)
        }
        val recycler = sortableFolderRecycler(rows, canMove, persist, heading,
            incrementalPage = screen.takeIf { it in setOf("modes", "images", "thinkings") })
        // The regular editor_content has 16dp padding. These three pages
        // replace its ScrollView with a RecyclerView, so restore that same
        // horizontal/bottom inset only on the outer page list (not nested folders).
        recycler.setPadding(px(16), 0, px(16), px(16))
        recycler.clipToPadding = false
        recycler.isNestedScrollingEnabled = true
        val parent = scroll.parent as android.view.ViewGroup
        parent.addView(recycler, parent.indexOfChild(scroll) + 1,
            LinearLayout.LayoutParams(-1, 0, 1f))
        scroll.visibility = View.GONE
        modePageRecycler = recycler
        if (screen == "images") installResourceDrag(recycler)
    }

    /** Match the existing image-page two-button toolbar without new UI components. */
    private fun twoActions(first: String, firstClick: () -> Unit,
                           second: String, secondClick: () -> Unit) {
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolbar.addView(button(first, firstClick),
            LinearLayout.LayoutParams(0, px(44), 1f).apply { rightMargin = px(5) })
        toolbar.addView(button(second, secondClick),
            LinearLayout.LayoutParams(0, px(44), 1f).apply { leftMargin = px(5) })
        panel.addView(toolbar, LinearLayout.LayoutParams(-1, px(44)).apply {
            topMargin = px(8)
            bottomMargin = px(8)
        })
    }

    private fun modes() {
        section("动作动画", "modes")
        panel.addView(text("管理角色的动作动画与播放规则。\n点击“+”创建动画，点击卡片编辑。", 12f).apply {
            setPadding(px(4), 0, px(4), px(4))
            setTextColor(getColor(R.color.cp_note))
        })
        twoActions("＋ 新建动画", { newMode() }, "＋ 新建动画组", { newModeGroup() })
        val grouped = linkedMapOf<String, MutableList<String>>()
        grouped["全部"] = ids().toMutableList()
        knownGroups().forEach { grouped[it] = mutableListOf() }
        val ungrouped = mutableListOf<String>()
        ids().forEach { key ->
            val groups = modeGroups(key)
            if (groups.isEmpty()) ungrouped.add(key)
            else groups.forEach { grouped.getValue(it).add(key) }
        }
        grouped["未分组"] = ungrouped
        val thumbnails = mutableMapOf<String, android.graphics.Bitmap?>()
        val folderRows = mutableListOf<Pair<String, LinearLayout>>()
        for ((group, names) in grouped) {
            val reused = cachedResourceGroup("modes", group)
            if (reused != null) {
                folderRows.add(group to reused)
                continue
            }
            val children = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.card_bg)
                rippleCard(this)
                setPadding(px(12), px(6), px(12), px(6))
                minimumHeight = px(folderMinHeightDp)
            }
            val folderGlyph = text("", folderHeadingSp)
            header.addView(folderGlyph, LinearLayout.LayoutParams(px(folderGlyphWidthDp), -2))
            val heading = text(group, folderHeadingSp)
            val folderLabels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val groupTitle=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
            groupTitle.addView(heading)
            issueBadge(groupTitle,group,names.flatMap { diagnostics().mode(it) }.distinct())
            folderLabels.addView(groupTitle)
            folderLabels.addView(text("${names.size}个动画", folderSubtitleSp).apply {
                setTextColor(getColor(R.color.cp_note))
                setPadding(0, px(2), 0, 0)
            })
            header.addView(folderLabels, LinearLayout.LayoutParams(0, -2, 1f))
            if (group != "全部") header.addView(text("+", 23f).apply {
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { newMode(group.takeUnless { it == "未分组" }) }
            }, LinearLayout.LayoutParams(px(38), px(44)))
            if (group != "未分组" && group != "全部") header.addView(text("⋮", 23f).apply {
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { anchor -> showModeGroupOptions(anchor, group) }
            }, LinearLayout.LayoutParams(px(38), px(44)))
            fun fillChildren() {
            for (key in names) {
                val mode = root.getJSONObject("modes").getJSONObject(key)
                val frames = rigFrames(key)
                val source = frames.optJSONObject(0)?.optString("res").orEmpty()
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.card_bg)
                    rippleCard(this)
                    setPadding(px(8), px(5), px(4), px(5))
                }
                val content = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = false
                }
                content.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundResource(R.drawable.bg_thumb_border)
                    val transform = frames.optJSONObject(0)?.optString("transform", "none") ?: "none"
                    bindThumbnail(this, source, transform, thumbnails)
                }, LinearLayout.LayoutParams(px(54), px(54)))
                val label = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(px(8), 0, 0, 0)
                }
                val heading = SpannableStringBuilder(key)
                val frameStart = heading.length
                heading.append("·${frames.length()}帧")
                heading.setSpan(android.text.style.AbsoluteSizeSpan(10, true),
                    frameStart, heading.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                heading.setSpan(android.text.style.ForegroundColorSpan(getColor(R.color.cp_note)),
                    frameStart, heading.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val titleRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
                titleRow.addView(text("", 13f).apply {
                    setText(heading, TextView.BufferType.SPANNABLE)
                    setPadding(0, 0, 0, 0)
                    maxLines=1; ellipsize=TextUtils.TruncateAt.END
                },LinearLayout.LayoutParams(-2,-2,1f))
                issueBadge(titleRow,key,diagnostics().mode(key))
                label.addView(titleRow)
                val kind = playbackKind(mode)
                val duration = mode.optJSONObject("duration")
                val playback = when (kind) {
                    "off" -> "播放一次"
                    "infinite" -> "无限循环"
                    else -> {
                        val min = duration?.optLong("min", 3000) ?: 3000
                        val max = duration?.optLong("max", 4000) ?: 4000
                        if (min == max) "定时循环（${min}ms）" else "定时循环（${min}–${max}ms）"
                    }
                }
                label.addView(text(playback, 10f).apply {
                    setPadding(0, px(3), 0, 0)
                    setTextColor(getColor(R.color.cp_sub))
                })
                val next = mode.optString("nextMode").takeUnless { it == "null" }.orEmpty()
                if (kind != "infinite" && next.isNotBlank()) {
                    label.addView(linkedModeChains(listOf(key), root.getJSONObject("modes"),
                        "", 10f) { target -> openModeFromDetail(target) }.apply {
                        setPadding(0, px(3), 0, 0)
                    })
                }
                content.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(content, LinearLayout.LayoutParams(0, -2, 1f))
                rippleClick(card) { modeDetails(key) }
                card.addView(text("⋮", 24f).apply {
                    gravity = Gravity.CENTER
                    isClickable = true
                    setOnClickListener { anchor -> showModeOptions(anchor, key) }
                }, LinearLayout.LayoutParams(px(42), px(54)))
                children.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = px(14)
                    topMargin = px(4)
                })
            }
            }
            fun refreshHeader() {
                val opened = group in expandedModeGroups
                folderGlyph.text = if (opened) "▾ 📂" else "▸ 📁"
                if (opened && children.childCount == 0) fillChildren()
                children.visibility = if (opened) View.VISIBLE else View.GONE
            }
            header.setOnClickListener {
                if (!expandedModeGroups.add(group)) expandedModeGroups.remove(group)
                refreshHeader()
            }
            val groupRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            groupRow.addView(header, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = px(6)
            })
            groupRow.addView(children, LinearLayout.LayoutParams(-1, -2))
            folderRows.add(group to groupRow)
            refreshHeader()
        }
        installSortableFolderPage(folderRows, { it != "全部" && it != "未分组" }) { order ->
            change { json ->
                json.put("modeGroups", JSONArray().apply { order.forEach { put(it) } })
            }
        }
    }

    private fun showModeOptions(anchor: View, key: String) {
        UnifiedOptionMenu.show(anchor, listOf("详情 / 编辑", "复制动画", "动画组", "删除动画"),
            setOf("删除动画")) { choice ->
            when (choice) {
                "详情 / 编辑" -> modeDetails(key)
                "复制动画" -> copyMode(key)
                "动画组" -> editModeGroups(key)
                "删除动画" -> deleteMode(key)
            }
        }
    }

    /** New membership groups remain drafts until the picker is confirmed. */
    private fun addMembershipGroupCreator(box: LinearLayout, groups: MutableList<String>,
                                          selected: MutableSet<String>, label: String,
                                          redraw: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val nameField = entry(row, "新建${label}组", "", compact = true)
        // The input and its add-to-list checkmark belong to one row.
        formFieldOf(nameField).layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
            rightMargin = px(8)
        }
        val confirmNewGroup = text("√", 23f).apply {
            gravity = Gravity.CENTER
            contentDescription = "确认新建${label}组"
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.card_bg)
            rippleCard(this)
            setOnClickListener {
                val name = nameField.text.toString().trim()
                when {
                    !validModeGroupName(name) ->
                        Toast.makeText(this@RolePackEditorActivity,
                            "${label}组名称不合法", Toast.LENGTH_SHORT).show()
                    name in groups ->
                        Toast.makeText(this@RolePackEditorActivity,
                            "${label}组已存在", Toast.LENGTH_SHORT).show()
                    else -> {
                        groups.add(name)
                        selected.add(name)
                        nameField.text.clear()
                        redraw()
                    }
                }
            }
        }
        row.addView(confirmNewGroup, LinearLayout.LayoutParams(px(44), px(44)))
        box.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun editModeGroups(key: String, onSaved: () -> Unit = { modes() }) {
        editor("${key} · 动画组", compact = true, confirmLabel = "确认") { box ->
            val groups = knownGroups().toMutableList()
            val selected = modeGroups(key).toMutableSet()
            val choices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            fun redraw() {
                choices.removeAllViews()
                groups.forEach { group ->
                    choices.addView(CheckBox(this).apply {
                        text = group
                        isChecked = group in selected
                        setOnCheckedChangeListener { _, value ->
                            if (value) selected.add(group) else selected.remove(group)
                        }
                    })
                }
            }
            box.addView(choices)
            addMembershipGroupCreator(box, groups, selected, "动画", ::redraw)
            redraw()
            val save: () -> Unit = {
                change { json ->
                    val catalog = json.optJSONArray("modeGroups") ?: JSONArray().also {
                        json.put("modeGroups", it)
                    }
                    val known = jsonStrings(catalog).toMutableSet()
                    groups.filter { it !in known }.forEach { group ->
                        catalog.put(group)
                        known.add(group)
                    }
                    json.getJSONObject("modes").getJSONObject(key).put("groups", JSONArray().apply {
                        groups.filter { it in selected }.forEach { put(it) }
                    })
                }
                onSaved()
            }
            save
        }
    }

    private fun showModeGroupOptions(anchor: View, group: String) {
        UnifiedOptionMenu.show(anchor, listOf("重命名", "解散"), setOf("解散")) { choice ->
            when (choice) {
                "重命名" -> editor("重命名动画组", compact = true,
                    subtitle = "当前分组 · $group", renameLayout = true) { box ->
                    val name = entry(box, "动画组名称", group, compact = true)
                    val save: () -> Unit = {
                        val target = name.text.toString().trim()
                        require(target.isNotEmpty() && target.length <= 40 && target != "未分组" &&
                            target.none { ch -> ch == '/' || ch == '\\' || ch == '\n' || ch == '\r' }) {
                            "动画组名称不合法"
                        }
                        require(target == group || target !in knownGroups()) { "动画组已存在" }
                        require(validModeGroupName(target)) { "动画组名称不合法" }
                        if (target != group) {
                            change { json ->
                                val order = json.getJSONArray("modeGroups")
                                for (i in 0 until order.length()) {
                                    if (order.optString(i) == group) order.put(i, target)
                                }
                                val all = json.getJSONObject("modes")
                                all.keys().forEach { id ->
                                    val mode = all.getJSONObject(id)
                                    val groups = mode.optJSONArray("groups") ?: return@forEach
                                    for (i in 0 until groups.length()) {
                                        if (groups.optString(i) == group) groups.put(i, target)
                                    }
                                }
                            }
                            if (expandedModeGroups.remove(group)) expandedModeGroups.add(target)
                        }
                        modes()
                    }
                    save
                }
                "解散" -> showConfirmDialog(
                    title = "解散动画组",
                    bodyHtml = "确认解散「$group」？组内动画不会删除，仍属于其他组的动画保持不变。",
                    positiveText = "解散"
                ) {
                    attempt {
                        change { json ->
                            val order = json.getJSONArray("modeGroups")
                            json.put("modeGroups", JSONArray().apply {
                                for (i in 0 until order.length()) {
                                    val name = order.optString(i)
                                    if (name != group) put(name)
                                }
                            })
                            val all = json.getJSONObject("modes")
                            all.keys().forEach { id ->
                                val mode = all.getJSONObject(id)
                                val old = mode.optJSONArray("groups") ?: return@forEach
                                val kept = JSONArray()
                                for (i in 0 until old.length()) {
                                    if (old.optString(i) != group) kept.put(old.optString(i))
                                }
                                mode.put("groups", kept)
                            }
                        }
                        expandedModeGroups.remove(group)
                        modes()
                    }
                }
            }
        }
    }

    private fun newMode(group: String? = null) {
        val catalog = root.getJSONObject("modes")
        val rigs = ids().mapNotNull { catalog.getJSONObject(it).optString("rig").takeIf(String::isNotBlank) }.distinct()
        val procedural = ids().any { catalog.getJSONObject(it).has("motion") }
        val choices = listOf("图片帧") + rigs + (if (procedural) listOf("程序动作") else emptyList()) + "导入骨骼模型 (.cp3d.json)"
        optionsDialog("动画类型", choices) { i ->
            if (i == 0) return@optionsDialog newImageMode(group)
            if (i == choices.lastIndex) return@optionsDialog pickModel(group=group)
            val rig = rigs.getOrNull(i-1)
            val poses = if (rig == null) RigModes.durations.keys.toList() else
                JSONObject(rigFile(rig).readText()).getJSONObject("poses").keys().asSequence().toList()
            optionsDialog("选择初始姿势", poses) { j ->
                editor("新建骨骼动画") { box ->
                    val field = entry(box, "动画名称", "")
                    val save: () -> Unit = {
                        val name = field.text.toString().trim()
                        validId(name)
                        require(!catalog.has(name)) { "动画名称已存在" }
                        val mode = JSONObject().put("type","skeletal").put("loopMode","off")
                            .put("groups",JSONArray().apply { if (group != null) put(group) })
                        if (rig == null) mode.put("motion",poses[j])
                        else mode.put("rig",rig).put("keyframes",JSONArray().put(
                            JSONObject().put("pose",poses[j]).put("delay",120)))
                        change { it.getJSONObject("modes").put(name, mode) }
                        showMode(name)
                    }
                    save
                }
            }
        }
    }

    private fun newImageMode(group: String?) {
        editor("新建动画") { box ->
            val key = entry(box, "动画名称", "")
            val save: () -> Unit = {
                val name = key.text.toString().trim()
                validId(name)
                require(!root.getJSONObject("modes").has(name)) { "动画名称已存在" }
                val source = ids().firstNotNullOfOrNull { mode ->
                    root.getJSONObject("modes").optJSONObject(mode)
                        ?.optJSONArray("frames")?.optJSONObject(0)?.optString("res")
                        ?.takeIf { it.isNotBlank() }
                }.orEmpty()
                change { json ->
                    json.getJSONObject("modes").put(name, JSONObject()
                        .put("loopMode", "off")
                        .put("groups", JSONArray().apply { if (group != null) put(group) })
                        .put("frames", JSONArray().put(JSONObject().put("res", source).put("delay", 120))))
                }
                showMode(name)
            }
            save
        }
    }

    /** Count Functions leaves containing the animation, reading the canonical map. */
    private fun modeBindingCount(modeKey: String): Int =
        if (FunctionAvailability.isConfigured(root)) v2Entries().count { (_,fn) -> v2Actions(fn).any { it.optString("type") == "animation.set" && modeKey in jsonStrings(it.optJSONArray("modes")) } } else RolePackNormalizer.supportedPaths.count { modeKey in functionAnimationsAt(it) }

    private fun modeBindingSummary(modeKey: String): String {
        if(!FunctionAvailability.isConfigured(root)) return "${modeBindingCount(modeKey)} 个功能"
        val uses=v2Entries().mapNotNull { (id,fn) ->
            val count=v2Actions(fn).count { it.optString("type")=="animation.set" && modeKey in jsonStrings(it.optJSONArray("modes")) }
            if(count==0) null else id to count
        }
        val count=uses.sumOf { it.second }
        return when(uses.size) {
            0 -> "未绑定"
            1 -> v2Name(uses.first().first) + if(count>1) " · $count 处引用" else ""
            else -> "${uses.size} 个功能 · $count 处引用"
        }
    }

    private fun modeThinkingSummary(mode: JSONObject): String {
        val thinking = mode.optJSONObject("thinking")
        return when (thinking?.optString("policy", "inherit") ?: "inherit") {
            "off" -> "不播放"
            "hold" -> "持续 · ${thinkingPoolJson(thinking).size} 条"
            "cycle" -> "轮播 · ${thinkingPoolJson(thinking).size} 条"
            else -> "跟随功能"
        }
    }

    /** Lightweight overview; child editors commit independently. */
    private fun modeDetails(initialKey: String) {
        if (linkedMode && linkedReadOnly) { linkedReadonlyMode(initialKey); return }
        if (root.optJSONObject("modes")?.has(initialKey) != true) return
        var currentKey = initialKey
        lateinit var redraw: () -> Unit
        lateinit var dialogPreview: RoleAnimationPreview
        val dialog = editor(initialKey, compact = true, readOnly = true,
            readOnlyActionLabel = "编辑动画 · ${rigFrames(initialKey).length()}帧",
            extraAction = { openModeEditorFromDetail(currentKey) }) { form ->
            // Preview is a stable child; only the property cards are redrawn.
            dialogPreview = addDialogPreview(form, currentKey) { currentKey }
            val properties = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            form.addView(properties, LinearLayout.LayoutParams(-1, -2))
            redraw = {
                properties.removeAllViews()
                val mode = root.optJSONObject("modes")?.optJSONObject(currentKey)
                if (mode != null) {
                    val loop = playbackKind(mode)
                    val duration = mode.optJSONObject("duration")
                    val summary = when (loop) {
                        "timed" -> "定时循环 · "+frameDuration(JSONArray().put(duration?.optLong("min",3000)?:3000).put(duration?.optLong("max",4000)?:4000))
                        "infinite" -> "无限循环"
                        else -> "播放一次"
                    }
                    val playbackCard = dialogSection()
                    playbackCard.addView(detailSectionHeader("播放循环", summary) {
                        linkedConsent { playbackSettings(currentKey) { redraw() } }
                    }.apply {
                        setPadding(0, px(8), 0, px(8))
                    })
                    if (loop != "infinite") {
                        playbackCard.addView(View(this).apply {
                            setBackgroundColor(getColor(R.color.cp_divider))
                        }, LinearLayout.LayoutParams(-1, px(1)).apply {
                            leftMargin = px(4)
                            rightMargin = px(4)
                        })
                        val next = mode.optString("nextMode").takeUnless { it == "null" }.orEmpty()
                        playbackCard.addView(detailSectionHeader("后续动画",
                            successorSummary(mode)) {
                            linkedConsent { chooseModes(single = true,
                                initial = listOfNotNull(next.takeIf { it.isNotEmpty() }),
                                headerDescription = "当前动画 · $currentKey") { selected ->
                                val nextId = selected.firstOrNull().orEmpty()
                                change { json ->
                                    json.getJSONObject("modes").getJSONObject(currentKey).put("nextMode",
                                        if (nextId.isEmpty()) JSONObject.NULL else nextId)
                                }
                                redraw()
                            } }
                        }.apply {
                            setPadding(0, px(8), 0, px(8))
                        })
                    }
                    addDetailSection(properties, playbackCard)
                    val functionCard = dialogSection()
                    functionCard.addView(detailSectionHeader("绑定功能", modeBindingSummary(currentKey)) {
                        linkedConsent { bindModeToFunctions(currentKey) { redraw() } }
                    })
                    addDetailSection(properties, functionCard)
                    val thinkingCard = dialogSection()
                    thinkingCard.addView(detailSectionHeader("碎碎念配置", modeThinkingSummary(mode)) {
                        linkedConsent { thinkingConfigDialog(modeId = currentKey) { redraw() } }
                    })
                    addDetailSection(properties, thinkingCard)
                }
            }
            redraw()
            ({ })
        }
        val heading = dialog.findViewById<TextView>(R.id.tv_title)
        fun refreshHeading() {
            val label = android.text.SpannableString("$currentKey  ✎")
            label.setSpan(android.text.style.UnderlineSpan(), 0, currentKey.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            heading.text = label
            heading.setOnClickListener {
                linkedConsent { renameMode(currentKey) { renamed ->
                    currentKey = renamed
                    refreshHeading()
                    redraw()
                    // A renamed Mode needs a new playback clip using its new key.
                    previewRefreshers[dialogPreview]?.invoke()
                    dialog.findViewById<TextView>(R.id.btn_positive).text =
                        "编辑动画 · ${rigFrames(renamed).length()}帧"
                    if (screen == "modes") modes()
                } }
            }
        }
        refreshHeading()
        modeDetailRefreshers[dialog] = redraw
        dialog.setOnDismissListener {
            navigationDialogs.remove(dialog)
            detailDialogs.remove(dialog)
            modeDetailRefreshers.remove(dialog)
        }
    }

    private fun renameMode(key: String, onRenamed: (String) -> Unit) {
        editor("重命名动画", compact = true, subtitle = "当前动画 · $key",
            renameLayout = true) { form ->
            val name = entry(form, "动画名称", key, compact = true)
            ({
                val renamed = name.text.toString().trim()
                validId(renamed)
                require(renamed == key || !root.getJSONObject("modes").has(renamed)) { "动画名称已存在" }
                if (renamed != key) change { json ->
                    val modes = json.getJSONObject("modes")
                    val item = modes.getJSONObject(key)
                    modes.remove(key)
                    modes.put(renamed, item)
                    modes.keys().forEach { other ->
                        if (modes.getJSONObject(other).optString("nextMode") == key)
                            modes.getJSONObject(other).put("nextMode", renamed)
                    }
                    if (FunctionAvailability.isConfigured(json)) v2Entries(json).forEach { (_,fn) -> v2Actions(fn).filter { it.optString("type")=="animation.set" }.forEach { a -> a.put("modes",v2Array(jsonStrings(a.optJSONArray("modes")).map { if(it==key) renamed else it })) } } else substitute(json.getJSONObject("functions"), key, renamed)
                }
                onRenamed(renamed)
            })
        }
    }

    /** Playback-only entry, retaining the former attributes() loop semantics. */
    private fun playbackSettings(key: String, onSaved: () -> Unit) {
        val current = root.getJSONObject("modes").getJSONObject(key)
        editor("播放循环", compact = true, subtitle = "动画 · $key") { form ->
            val settingsCard = dialogSection()
            val options = listOf("播放一次", "定时循环", "无限循环")
            val spinner = Spinner(this)
            SettingsSpinnerBinder.bind(spinner, options,
                when (playbackKind(current)) { "timed" -> 1; "infinite" -> 2; else -> 0 }) { }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(text("播放循环", 14f), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(spinner, LinearLayout.LayoutParams(0, px(48), 1f))
            settingsCard.addView(row)
            val timedFields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val timerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val previous = current.optJSONObject("duration")
            val min = entry(timerRow, "最短时长（ms）",
                (previous?.optLong("min", 3000) ?: 3000).toString(), compact = true)
            val max = entry(timerRow, "最长时长（ms）",
                (previous?.optLong("max", 4000) ?: 4000).toString(), compact = true)
            formFieldOf(min).layoutParams =
                LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = px(5) }
            formFieldOf(max).layoutParams =
                LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = px(5) }
            timedFields.addView(timerRow)
            val finish = Switch(this).apply {
                text = "结束前播完当前一轮"
                isChecked = current.optBoolean("finishCycle", true)
            }
            timedFields.addView(finish)
            // Keep the expanded timed-loop controls visually grouped with their dropdown.
            timedFields.setPadding(px(8), px(10), px(8), px(12))
            settingsCard.addView(timedFields)

            // Keep nextMode and loop settings in a single playback dialog.
            // Infinite looping hides this field but must not erase its stored value.
            var nextModeId = current.optString("nextMode").takeUnless { it == "null" }.orEmpty()
            lateinit var nextInfo: TextView
            val nextRow = detailSectionHeader("后续动画",
                if (nextModeId.isEmpty()) "自动（由系统决定）"
                else modeChainText(nextModeId, root.getJSONObject("modes"))) {
                chooseModes(single = true,
                    initial = listOfNotNull(nextModeId.takeIf { it.isNotEmpty() }),
                    headerDescription = "当前动画 · $key") { selected ->
                    nextModeId = selected.firstOrNull().orEmpty()
                    nextInfo.text = (if (nextModeId.isEmpty()) "自动（由系统决定）"
                        else modeChainText(nextModeId, root.getJSONObject("modes"))) + "  ›"
                }
            }
            nextInfo = nextRow.getChildAt(1) as TextView
            val nextDivider = View(this).apply {
                setBackgroundColor(getColor(R.color.cp_divider))
            }
            settingsCard.addView(nextDivider, LinearLayout.LayoutParams(-1, px(1)).apply {
                topMargin = px(9)
                bottomMargin = px(7)
            })
            settingsCard.addView(nextRow)
            addDetailSection(form, settingsCard)
            fun refreshFields() {
                timedFields.visibility = if (spinner.selectedItemPosition == 1) View.VISIBLE else View.GONE
                nextRow.visibility = if (spinner.selectedItemPosition == 2) View.GONE else View.VISIBLE
                nextDivider.visibility = nextRow.visibility
            }
            spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?,
                    position: Int, id: Long) { refreshFields() }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
            refreshFields()
            ({
                val kind = when (spinner.selectedItemPosition) {
                    1 -> "timed"
                    2 -> "infinite"
                    else -> "off"
                }
                val newDuration = if (kind == "timed") {
                    val lo = min.text.toString().toLong()
                    val hi = max.text.toString().toLong()
                    require(lo > 0 && hi >= lo) { "时长必须为正数，最长不得小于最短" }
                    JSONObject().put("min", lo).put("max", hi)
                } else null
                change { json ->
                    val mode = json.getJSONObject("modes").getJSONObject(key)
                    mode.put("loopMode", kind)
                    if (nextModeId.isEmpty()) mode.remove("nextMode") else mode.put("nextMode", nextModeId)
                    if (newDuration != null) {
                        mode.put("duration", newDuration)
                        mode.put("finishCycle", finish.isChecked)
                    }
                }
                onSaved()
            })
        }
    }

    private fun showMode(key: String) {
        modeId = key
        pausedAt=null
        bulkSelected.clear()
        section("动画·$key", "mode")
        val m = root.getJSONObject("modes").getJSONObject(key)

        val preview = RoleAnimationPreview(this).apply {
            onReplay = { pausedAt=null;markPausedFrame();animate(this, key) }
            onModeClick = { selected ->
                if (root.optJSONObject("modes")?.has(selected) == true) modeDetails(selected)
            }
            contentDescription = "动画实时预览，点击动画链名称查看详情，右上角重新播放"
        }
        panel.addView(preview, LinearLayout.LayoutParams(-1, -2))
        if(RigModes.skeletal(m)) {
            val line=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
            val style=StudioStyle(this)
            val toggle=style.chip("暂停",true){pausePreview?.invoke()}
            preview.showGuides=false
            preview.compact=true
            preview.clipToOutline=true
            preview.background=style.stage()
            playbackButton=toggle
            line.addView(toggle)
            val slider=SeekBar(this).apply {
                contentDescription="定位动画帧"
                max=(rigFrames(key).length()-1).coerceAtLeast(0)
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onStartTrackingTouch(v:SeekBar){}
                    override fun onStopTrackingTouch(v:SeekBar){}
                    override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){if(user)seekPreview?.invoke(n)}
                })
            }
            frameSlider=slider
            line.addView(slider,LinearLayout.LayoutParams(0,px(44),1f))
            fun mirrorControl(){
                val icon=style.icon("mirror","镜像",preview.mirrored){
                    preview.mirrored=!preview.mirrored;preview.invalidate()
                    line.removeViewAt(2);mirrorControl()
                }
                line.addView(icon,2,LinearLayout.LayoutParams(px(41),px(40)))
            }
            mirrorControl()
            fun helpers(){
                while(line.childCount>3)line.removeViewAt(3)
                line.addView(style.icon("focus","显示定位辅助线",preview.showGuides){
                    preview.showGuides=!preview.showGuides;preview.invalidate();helpers()
                },px(41),px(40))
                line.addView(style.icon("bones","显示骨架",rigOverlay){
                    rigOverlay=!rigOverlay;refreshOverlay?.invoke();helpers()
                },px(41),px(40))
            }
            helpers()
            panel.addView(line,-1,-2)
        } else { playbackButton=null;frameSlider=null }
        if(!linkedReadOnly)panel.addView(StudioStyle(this).chip(if(RigModes.skeletal(m))"漫画表现 · 睡姿 · 位移" else "位移方式"){
            StudioStyle(this).comicPanel(m){cue,travel->
                change{doc->
                    val mode=doc.getJSONObject("modes").getJSONObject(key)
                    mode.put("movement",travel.takeIf{it.isNotBlank()})
                    mode.put("comic",cue.takeIf{it.length()>0})
                }
                showMode(key)
            }
        },-1,px(41))
        // The preview is moved into the RecyclerView header later in this method.
        // Start only after its final attachment; a tick during reparenting would
        // otherwise return early and leave an empty preview until manual replay.
        preview.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (screen == "mode" && modeId == key) animate(preview, key)
            }
            override fun onViewDetachedFromWindow(v: View) {
                stopAnimation()
                previewRefreshers.remove(preview)
            }
        })
        // Compact playback and links above the shared frame list.
        val mode = root.getJSONObject("modes").getJSONObject(key)
        val playbackCard = detailSection()
        playbackCard.addView(detailSectionHeader("播放循环", playbackSummary(mode)) {
            playbackSettings(key) { showMode(key) }
        }.apply { setPadding(0, px(8), 0, px(8)) })
        if (playbackKind(mode) != "infinite") {
            playbackCard.addView(View(this).apply {
                setBackgroundColor(getColor(R.color.cp_divider))
            }, LinearLayout.LayoutParams(-1, px(1)).apply {
                leftMargin = px(4)
                rightMargin = px(4)
            })
            playbackCard.addView(detailSectionHeader("后续动画", successorSummary(mode)) {
                val previous = mode.optString("nextMode").takeUnless { it == "null" }.orEmpty()
                chooseModes(single = true,
                    initial = listOfNotNull(previous.takeIf { it.isNotEmpty() }),
                    headerDescription = "当前动画 · $key") { selected ->
                    val chosen = selected.firstOrNull().orEmpty()
                    change { json ->
                        json.getJSONObject("modes").getJSONObject(key).put("nextMode",
                            if (chosen.isEmpty()) JSONObject.NULL else chosen)
                    }
                    showMode(key)
                }
            }.apply { setPadding(0, px(8), 0, px(8)) })
        }
        panel.addView(playbackCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })

        val associations = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun compactSetting(title: String, summary: String, click: () -> Unit): LinearLayout =
            detailSection().apply {
                val titleRow = LinearLayout(this@RolePackEditorActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                titleRow.addView(text(title, 14f).apply {
                    setPadding(0, 0, 0, 0)
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                titleRow.addView(text("›", 19f).apply {
                    setPadding(0, 0, 0, 0)
                    setTextColor(getColor(R.color.cp_note))
                })
                addView(titleRow)
                addView(text(summary, 11f).apply {
                    setPadding(0, px(3), 0, 0)
                    setTextColor(getColor(R.color.cp_note))
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                })
                rippleClick(this) { click() }
            }
        associations.addView(compactSetting("绑定功能", modeBindingSummary(key)) {
            bindModeToFunctions(key) { showMode(key) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = px(5) })
        associations.addView(compactSetting("碎碎念配置", modeThinkingSummary(mode)) {
            thinkingConfigDialog(modeId = key) { showMode(key) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = px(5) })
        panel.addView(associations, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = px(9)
            bottomMargin = px(8)
        })
        if(m.has("keyframes")){
            val palette=StudioStyle(this)
            val settings=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;visibility=View.GONE}
            panel.removeView(playbackCard)
            panel.removeView(associations)
            settings.addView(playbackCard)
            settings.addView(associations)
            settings.addView(palette.chip("更换骨骼模型"){pickModel(target=key)},-1,-2)
            val summary=LinearLayout(this).apply{
                gravity=Gravity.CENTER_VERTICAL
                background=studioShape(palette.card,px(14))
                setPadding(px(12),0,px(10),0)
            }
            val loop=palette.label(playbackSummary(mode),13,true,palette.ink).apply{gravity=Gravity.START or Gravity.CENTER_VERTICAL}
            summary.addView(loop,LinearLayout.LayoutParams(0,px(42),1f))
            val expand=palette.label("播放与关联 ▾",12,true,palette.accent)
            summary.addView(expand)
            summary.setOnClickListener{
                val open=settings.visibility==View.GONE
                settings.visibility=if(open)View.VISIBLE else View.GONE
                expand.text=if(open)"收起 ▴" else "播放与关联 ▾"
            }
            panel.addView(summary,LinearLayout.LayoutParams(-1,px(42)).apply{topMargin=px(4)})
            panel.addView(settings)
        }
        if(m.has("motion")){
            editProgramMode(key,m,preview)
            return
        }
        val field=frameField(m)
        val rig=field=="keyframes"
        if(!m.has(field)){
            panel.addView(text("没有可编辑的帧"))
            return
        }
        val style=StudioStyle(this)
        var art=StudioArt(this,id,draft)
        frameArt=art
        var frames=m.getJSONArray(field)
        val frameHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Give the frame-section heading a little breathing room without
            // changing the RecyclerView surface or frame-card geometry.
            setPadding(px(4), px(4), px(4), px(4))
        }
        val frameCountLabel = text("逐帧编辑 · ${frames.length()} 帧", 14f).apply{setPadding(0,0,0,0)}
        frameHeader.addView(frameCountLabel, LinearLayout.LayoutParams(0, -2, 1f))
        val frameSection = detailSection().apply { background = null }
        frameSection.addView(frameHeader,LinearLayout.LayoutParams(-1,-2))
        frameHeader.addView(style.chip("＋ 添加帧",true){
            if(rig)chooseFramePose(key,emptyList(),frames.length())
            else showImageChooser(ImagePickRequest(key,"after",frames.length()-1))
        })
        if(!rig)frameHeader.addView(style.chip("GIF 覆盖"){
            showConfirmDialog(title="GIF 覆盖动画",
                bodyHtml="用 GIF 替换此动画的所有帧？",positiveText="继续"){
                startUpload(true,action="overwrite",mode=key)
            }
        },LinearLayout.LayoutParams(-2,-2).apply{leftMargin=px(4)})
        panel.addView(frameSection, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = px(9)
            bottomMargin = 0
        })
        val order = (0 until frames.length()).toMutableList()
        // The page's ONE RecyclerView scrolls both header controls and all
        // frames. No nested scrolling or wrap-content RecyclerView measurement.
        val pageHeader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // RecyclerView already provides the shared 16dp horizontal gutter.
            // Padding this header again made playback/association cards 16dp
            // narrower on each side than the frame-section surface.
            setPadding(0, px(16), 0, 0)
            layoutParams = RecyclerView.LayoutParams(-1, -2)
        }
        while (panel.childCount > 0) {
            val child = panel.getChildAt(0)
            panel.removeViewAt(0)
            pageHeader.addView(child)
        }
        val recycler = RecyclerView(this).apply {
            id = android.R.id.list
            layoutManager = LinearLayoutManager(this@RolePackEditorActivity)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
            setPadding(px(16), 0, px(16), px(120))
        }
        activeFrameRecycler = recycler
        // Draw ONE section surface behind the frame toolbar AND frame rows.
        // The list stays a single RecyclerView; no nested scrolling or card-width hacks.
        recycler.addItemDecoration(object : RecyclerView.ItemDecoration() {
            private val surface = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = px(12).toFloat()
                setColor(getColor(R.color.cp_card_bg))
                setStroke(px(1), getColor(R.color.cp_divider))
            }
            override fun onDraw(canvas: android.graphics.Canvas, parent: RecyclerView,
                                state: RecyclerView.State) {
                var top = Int.MAX_VALUE
                var bottom = Int.MIN_VALUE
                var headerVisible = false
                for (i in 0 until parent.childCount) {
                    val child = parent.getChildAt(i)
                    if (parent.getChildAdapterPosition(child) == 0) {
                        // Include only the frame toolbar, not the preview and other cards.
                        top = minOf(top, child.top + frameSection.top + px(16))
                        headerVisible = true
                    } else if (parent.getChildAdapterPosition(child) > 0) {
                        top = minOf(top, child.top)
                        bottom = maxOf(bottom, child.bottom)
                    }
                }
                if (top == Int.MAX_VALUE) return
                if (bottom == Int.MIN_VALUE) {
                    val header = parent.getChildAt(0)
                    if (!headerVisible || parent.getChildAdapterPosition(header) != 0) return
                    bottom = header.bottom
                }
                surface.setBounds(px(16), maxOf(0, top - px(2)),
                    parent.width - px(16), minOf(parent.height, bottom + px(8)))
                surface.draw(canvas)
            }
        })
        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = order.size + 1
            override fun getItemViewType(position: Int): Int =
                if (position == 0) 1 else 0

            override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                if (viewType == 1) return object : RecyclerView.ViewHolder(pageHeader) {}
                val card = LinearLayout(this@RolePackEditorActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.card_bg)
                    rippleCard(this)
                    setPadding(px(8), px(3), px(8), px(3))
                    minimumHeight = px(64)
                    layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                        topMargin = px(3)
                        bottomMargin = px(3)
                    }
                }
                card.addView(ImageView(this@RolePackEditorActivity).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundResource(R.drawable.bg_thumb_border)
                }, LinearLayout.LayoutParams(px(52), px(52)))
                val labels = LinearLayout(this@RolePackEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(px(8), 0, 0, 0)
                }
                val headline = LinearLayout(this@RolePackEditorActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                headline.addView(text("", 15f).apply {
                    setPadding(px(4), px(2), px(4), px(2))
                })
                headline.addView(text("", 11f).apply {
                    setPadding(px(4), 0, px(4), 0)
                    setTextColor(style.subtle)
                    setSingleLine(false)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    leftMargin = px(8)
                })
                (headline.getChildAt(0) as TextView).includeFontPadding = false
                (headline.getChildAt(1) as TextView).includeFontPadding = false
                labels.addView(headline)
                labels.addView(text("", 11f).apply {
                    setPadding(px(4), 0, px(4), 0)
                    includeFontPadding = false
                    setTextColor(style.subtle)
                    setSingleLine(false)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                labels.addView(text("", 11f).apply {
                    setPadding(px(4), 0, px(4), 0)
                    includeFontPadding = false
                    setTextColor(style.subtle)
                    setSingleLine(false)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                card.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(text("⋮", 24f).apply {
                    gravity = Gravity.CENTER
                    isClickable = true
                }, LinearLayout.LayoutParams(px(40), -1))
                val rootRow = LinearLayout(this@RolePackEditorActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = px(72)
                    layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                        topMargin = px(3)
                        bottomMargin = px(3)
                    }
                }
                rootRow.addView(CheckBox(this@RolePackEditorActivity),
                    LinearLayout.LayoutParams(px(43), px(54)))
                rootRow.addView(card, LinearLayout.LayoutParams(0, -2, 1f))
                return object : RecyclerView.ViewHolder(rootRow) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                if (position == 0) return
                val frameIndex = position - 1
                val frame = frames.getJSONObject(order[frameIndex])
                val source = frame.optString("res")
                val rootRow = holder.itemView as LinearLayout
                val select = rootRow.getChildAt(0) as CheckBox
                val card = rootRow.getChildAt(1) as LinearLayout
                val doc=root
                val ordinal=order[frameIndex]
                val old=card.getChildAt(0)
                val transform=frame.optString("transform","none")
                val tag=System.identityHashCode(art).toString()+"/"+if(rig)"frame/"+frame.toString() else "res/"+source+"/"+transform
                val reader=art
                val image=if(old.tag==tag) old as ImageView else {
                    card.removeViewAt(0)
                    art.image(tag){
                        val bitmap=if(rig)reader.picture(doc,key,ordinal) else reader.readThumbnail(File(draft,source))
                        bitmap?.let{transformedThumb(it,transform)}
                    }.apply{
                        this.tag=tag
                        background=android.graphics.drawable.StateListDrawable().apply{
                            addState(intArrayOf(android.R.attr.state_selected),studioShape(style.soft,px(12),style.accent,px(2)))
                            addState(intArrayOf(),studioShape(style.quiet,px(12)))
                        }
                        setPadding(px(3),px(3),px(3),px(3))
                        card.addView(this,0,LinearLayout.LayoutParams(px(54),px(54)))
                    }
                }
                image.isSelected=pausedAt==frameIndex
                select.buttonTintList=android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(style.accent,style.subtle))
                select.contentDescription="选择第 "+(frameIndex+1)+" 帧"
                image.contentDescription="第 "+(frameIndex+1)+" 帧"
                image.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
                image.setOnClickListener {
                    val i=holder.bindingAdapterPosition-1
                    if(i in order.indices) {
                        if(bulkSelected.isNotEmpty())select.toggle()
                        else if(rig)inspectFrame(i) else card.performClick()
                    }
                }
                val labels = card.getChildAt(1) as LinearLayout
                val headline = labels.getChildAt(0) as LinearLayout
                (headline.getChildAt(0) as TextView).text = "帧 ${frameIndex + 1}"
                val rawDelay = frame.opt("delay")
                val delayText=frameDuration(rawDelay)
                val frameInfo = headline.getChildAt(1) as TextView

                // Display only configured coordinates; an explicit zero is not a default.
                fun coord(name: String): String = if (frame.has(name) && !frame.isNull(name)) {
                    val value = frame.opt(name)
                    if (value is Number) {
                        val number = value.toDouble()
                        if (number.isFinite() && number % 1.0 == 0.0) number.toLong().toString()
                        else value.toString()
                    } else value.toString()
                } else "-"
                val x = coord("anchorX")
                val y = coord("anchorY")
                val dx = coord("dx")
                val dy = coord("dy")
                val selectedTransform = frame.optString("transform", "none")
                val transformLabel = frameTransforms.firstOrNull { it.second == selectedTransform }?.first
                    .orEmpty().takeUnless { it == "关闭" }.orEmpty()
                frameInfo.text = delayText + if (transformLabel.isBlank()) "" else "  $transformLabel"
                val coords = mutableListOf<String>()
                if (x != "-" || y != "-") coords.add("锚点($x,$y)")
                if (dx != "-" || dy != "-") coords.add("位移($dx,$dy)")
                (labels.getChildAt(1) as TextView).apply {
                    text = coords.joinToString("  ")
                    visibility = if (coords.isEmpty()) View.GONE else View.VISIBLE
                }
                (labels.getChildAt(2) as TextView).text = if(rig)buildList<String>{
                    val pose=frame.optString("pose","idle")
                    add(if(pose=="idle")"静坐" else pose)
                    if(frame.has("eyes")||frame.has("eyeCues"))add("表情")
                    if(frame.has("look"))add("形象")
                }.joinToString(" · ") else source
                image.scaleX = 1f
                val at = holder.bindingAdapterPosition - 1
                select.setOnCheckedChangeListener(null)
                select.isChecked = at in bulkSelected
                select.setOnCheckedChangeListener { _, checked ->
                    if (syncingBulkSelection) return@setOnCheckedChangeListener
                    val index = holder.bindingAdapterPosition - 1
                    if (index in order.indices) {
                        if (checked) bulkSelected.add(index) else bulkSelected.remove(index)
                        refreshVisibleFrameSelection(recycler)
                        updateBulkBar(key)
                    }
                }
                val more = card.getChildAt(2) as TextView
                more.contentDescription="第 "+(frameIndex+1)+" 帧操作"
                more.visibility = if (bulkSelected.isEmpty()) View.VISIBLE else View.INVISIBLE
                more.setOnClickListener {
                    val index = holder.bindingAdapterPosition - 1
                    if (index in order.indices && bulkSelected.isEmpty())
                        showFrameOptions(more, key, index)
                }
                rippleClick(card) {
                    val index = holder.bindingAdapterPosition - 1
                    if (index in order.indices) {
                        if (bulkSelected.isEmpty()) showFrameOptions(more, key, index)
                        else {
                            // Reuse checkbox handling, avoiding a full list rebind.
                            select.isChecked = !select.isChecked
                        }
                    }
                }
            }
        }
        recycler.adapter = adapter
        activeFrameUpdater = { mutation ->
            // Commit has already replaced root. Keep the existing RecyclerView,
            // preview, header, scroll anchor and drag helper attached.
            frames = root.getJSONObject("modes").getJSONObject(key).getJSONArray(field)
            order.clear()
            order.addAll(0 until frames.length())
            frameCountLabel.text = "逐帧编辑 · ${frames.length()} 帧"
            if(bulkSelected.isEmpty())removeBulkBar()
            if(rig){
                frameSlider?.max=(frames.length()-1).coerceAtLeast(0)
                pausedAt=pausedAt?.let {current->
                    val shifted=current-mutation.deleted.count{it<current}+
                        if(mutation.insertedCount>0 && mutation.insertedAt<=current)mutation.insertedCount else 0
                    shifted.coerceIn(0,(frames.length()-1).coerceAtLeast(0))
                }
            }
            if (mutation.replaceAll) {
                art=StudioArt(this,id,draft)
                frameArt=art
                bulkSelected.clear()
                removeBulkBar()
                adapter.notifyDataSetChanged()
            } else {
                if (mutation.deleted.isNotEmpty() || mutation.insertedCount > 0) {
                    bulkSelected.clear()
                    removeBulkBar()
                }
                mutation.deleted.sortedDescending().forEach { adapter.notifyItemRemoved(it + 1) }
                if (mutation.insertedCount > 0)
                    adapter.notifyItemRangeInserted(mutation.insertedAt + 1, mutation.insertedCount)
                mutation.changed.distinct().filter { it in order.indices }.forEach {
                    adapter.notifyItemChanged(it + 1)
                }
                val firstShift = listOfNotNull(
                    mutation.deleted.minOrNull(), mutation.insertedAt.takeIf { mutation.insertedCount > 0 }
                ).minOrNull()
                if (firstShift != null) {
                    val start = (firstShift + 1).coerceAtMost(adapter.itemCount)
                    val count = adapter.itemCount - start
                    if (count > 0) adapter.notifyItemRangeChanged(start, count)
                }
            }
            // Bulk selection is cleared by some edits; update surviving visible
            // checkboxes without rebuilding their cards.
            refreshVisibleFrameSelection(recycler)
        }
        var changed = false
        val touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun isLongPressDragEnabled(): Boolean = bulkSelected.isEmpty()
            override fun getMovementFlags(rv: RecyclerView, holder: RecyclerView.ViewHolder): Int =
                if (holder.bindingAdapterPosition <= 0 || bulkSelected.isNotEmpty()) 0
                else makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder,
                                target: RecyclerView.ViewHolder): Boolean {
                val a = from.bindingAdapterPosition - 1
                val b = target.bindingAdapterPosition - 1
                if (a !in order.indices || b !in order.indices) return false
                order.add(b, order.removeAt(a))
                adapter.notifyItemMoved(a + 1, b + 1)
                changed = true
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}
            override fun clearView(rv: RecyclerView, holder: RecyclerView.ViewHolder) {
                super.clearView(rv, holder)
                if (changed) {
                    changed = false
                    attempt {
                        change {
                            it.getJSONObject("modes").getJSONObject(key)
                                .put(field, remapFrames(frames, order))
                        }
                        pausedAt=pausedAt?.let { order.indexOf(it).takeIf{n->n>=0} }
                        frames = root.getJSONObject("modes").getJSONObject(key).getJSONArray(field)
                        order.clear()
                        order.addAll(0 until frames.length())
                        adapter.notifyItemRangeChanged(1, order.size)
                    }
                }
            }
        })
        touch.attachToRecyclerView(recycler)
        // The header lives inside the same RecyclerView as frames. Hiding the
        // obsolete ScrollView prevents it from intercepting any frame gestures.
        val rootLayout = scroll.parent as android.view.ViewGroup
        val scrollPosition = rootLayout.indexOfChild(scroll)
        rootLayout.addView(recycler, scrollPosition + 1,
            LinearLayout.LayoutParams(-1, 0, 1f))
        scroll.visibility = View.GONE
        modePageRecycler = recycler
        // The RecyclerView header is attached asynchronously; its attach
        // listener above starts the playback after it becomes visible.
    }
    private val detailPreviewTasks = mutableMapOf<RoleAnimationPreview, Runnable>()
    /** All live previews observe successful material edits instead of retaining stale managers. */
    private val previewRefreshers = mutableMapOf<RoleAnimationPreview, () -> Unit>()
    private fun refreshLivePreviews() {
        previewRefreshers.toMap().forEach { (view, refresh) ->
            if (view.isAttachedToWindow) view.post { if (view.isAttachedToWindow) refresh() }
            else previewRefreshers.remove(view)
        }
    }

    /** Render actual ModeClip state; never infer frame timings from the UI clock. */
    private fun renderModePreview(view: RoleAnimationPreview, manager: ImageModeManager,
                                  clip: ImageModeManager.ModeClip, start: String,
                                  status: String, refresh: Boolean = true) {
        val duration = if (clip.debugLoopKind == "timed") {
            val min = clip.debugDurationMinMs ?: 3000L
            val max = clip.debugDurationMaxMs ?: min
            "（$min–${max}ms）"
        } else ""
        view.update(
            view.frameFor(clip, rigOverlay && screen == "mode", refresh),
            manager.previewContentBounds(clip.currentResName, clip.currentVerticalAlign, clip.currentTransform),
            clip.currentAnchor(), clip.debugMotionX, clip.debugMotionY,
            manager.currentPack.anchorRes,
            RoleAnimationPreview.State(
                chain = modeChain(start, root.getJSONObject("modes")),
                current = clip.currentModeId,
                frame = clip.currentFrameIndex,
                frameCount = clip.debugFrameCount,
                primaryProgress = when {
                    clip.debugLoopKind == "timed" -> {
                        val target = clip.debugTargetMs
                        if (target != null && target > 0L)
                            (clip.debugElapsedMs.toFloat() / target).coerceIn(0f, 1f)
                        else if (status == "等待调度" || clip.debugWaitingForCycle) 1f
                        else -1f
                    }
                    clip.isEnded || clip.debugCycleCount > 0 -> 1f
                    else -> -1f
                },
                frameFraction = if (clip.isEnded) 1f
                    else (clip.debugFrameElapsedMs.toFloat() /
                        clip.debugFrameDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f),
                loopKind = clip.debugLoopKind,
                duration = duration,
                status = status
            )
        )
    }

    /** Page preview uses the same renderer as dialogs but follows the page lifecycle. */
    private fun animate(view: RoleAnimationPreview, key: String) {
        if (!view.isAttachedToWindow || screen != "mode" || modeId != key) return
        stopAnimation()
        previewRefreshers[view] = { animate(view, key) }
        view.resetReference()
        val manager = ImageModeManager(this, loadPackMeta(this, id, RoleSource.FILES))
        var clip = manager.createClip(key) ?: run {
            view.update(null, android.graphics.RectF(), 0 to 0, 0, 0, 128,
                RoleAnimationPreview.State(chain = modeChain(key, root.getJSONObject("modes")),
                    current = key, status = "无法播放"))
            return
        }
        // Show frame one immediately, rather than leaving a blank area while
        // the playback runnable waits for the next UI message.
        renderModePreview(view, manager, clip, key, "播放中")
        var paused=false
        playbackButton?.text="暂停"
        val tick = object : Runnable {
            override fun run() {
                if (screen != "mode" || modeId != key || !view.isAttachedToWindow) return
                if (!view.isShown || view.windowVisibility != View.VISIBLE) {
                    handler.postDelayed(this, 250)
                    return
                }
                if(paused)return
                val step = clip.advance(50, allowModeSwitch = true)
                if(clip.currentModeId==key)frameSlider?.progress=clip.currentFrameIndex
                if(step.ended||step.timerRequested)playbackButton?.text="重播"
                renderModePreview(view, manager, clip, key, when {
                    step.ended -> "已结束"
                    step.timerRequested -> "等待调度"
                    else -> "播放中"
                }, step.visualChanged)
                if (!step.ended && !step.timerRequested && !clip.fixedPreview()) handler.postDelayed(this, 50)
            }
        }
        animation = tick
        frameSlider?.progress=0
        pausePreview={
            if(clip.isEnded||playbackButton?.text=="重播"){pausedAt=null;markPausedFrame();animate(view,key)}
            else {
                paused=!paused
                pausedAt=if(paused&&clip.currentModeId==key)clip.currentFrameIndex else null
                markPausedFrame()
                handler.removeCallbacks(tick)
                playbackButton?.text=if(paused)"播放" else "暂停"
                if(!paused)handler.postDelayed(tick,50)
                else renderModePreview(view,manager,clip,key,"已暂停")
            }
        }
        refreshOverlay={renderModePreview(view,manager,clip,key,if(paused)"已暂停" else if(clip.isEnded)"已结束" else "播放中")}
        seekPreview={ n->
            pausedAt=n
            markPausedFrame()
            frameSlider?.progress=n
            handler.removeCallbacks(tick)
            paused=true
            playbackButton?.text="播放"
            manager.createClip(key)?.let {
                clip=it
                it.seekPreview(n)
                renderModePreview(view,manager,it,key,"已暂停")
            }
        }
        val restore=pausedAt
        if(restore!=null && frameSlider!=null)seekPreview?.invoke(restore.coerceIn(0,frameSlider?.max?:0))
        else if(!clip.fixedPreview())handler.postDelayed(tick, 50)
    }

    /** Each dialog owns its playback clock, replay control, and cancellation. */
    private fun addDialogPreview(parent: LinearLayout, key: String,
                                 currentKey: () -> String = { key }): RoleAnimationPreview {
        val preview = RoleAnimationPreview(this).apply {
            showGuides=false
            background=StudioStyle(context).stage()
            clipToOutline=true
            onModeClick = { selected ->
                // Do not stack a duplicate dialog when its own mode is tapped.
                if (selected != currentKey() && root.optJSONObject("modes")?.has(selected) == true)
                    modeDetails(selected)
            }
            contentDescription = "动画实时预览，点击动画链名称查看详情，右上角重新播放"
        }
        parent.addView(preview, LinearLayout.LayoutParams(-1, -2))
        // For embedded read-only packs use the actual descriptor asset directory,
        // not a guessed files/roles path. The editor's root already comes from here.
        fun freshManager(): ImageModeManager {
            val pack = if (linkedReadOnly) SpritePack(
                id = linkedPack.id,
                base = linkedPack.rootPath,
                source = RoleSource.ASSETS,
                resolve = { file -> "${linkedPack.rootPath}/$file" },
                configPath = "${linkedPack.rootPath}/modes.jsonc"
            ) else loadPackMeta(this, id, RoleSource.FILES)
            return ImageModeManager(this, pack)
        }
        var tick: Runnable? = null
        fun cancel() {
            tick?.let { handler.removeCallbacks(it) }
            detailPreviewTasks.remove(preview)
        }
        fun replay() {
            cancel()
            if (!preview.isAttachedToWindow) return
            preview.resetReference()
            val activeKey = currentKey()
            val manager = freshManager()
            val clip = manager.createClip(activeKey)
            if (clip == null) {
                preview.update(null, android.graphics.RectF(), 0 to 0, 0, 0,
                    manager.currentPack.anchorRes,
                    RoleAnimationPreview.State(
                        chain = modeChain(activeKey, root.getJSONObject("modes")),
                        current = activeKey, status = "无法播放"))
                return
            }
            // New material configuration is already loaded; render immediately
            // before scheduling the next frame so a refreshed dialog never
            // displays an uninitialized canvas.
            renderModePreview(preview, manager, clip, activeKey, "播放中")
            if (clip.fixedPreview()) return
            val runner = object : Runnable {
                override fun run() {
                    if (!preview.isAttachedToWindow || currentKey() != activeKey) return
                    if (!preview.isShown || preview.windowVisibility != View.VISIBLE) {
                        handler.postDelayed(this, 250)
                        return
                    }
                    val step = clip.advance(50, allowModeSwitch = true)
                    renderModePreview(preview, manager, clip, activeKey, when {
                        step.ended -> "已结束"
                        step.timerRequested -> "等待调度"
                        else -> "播放中"
                    }, step.visualChanged)
                    if (!step.ended && !step.timerRequested && !clip.fixedPreview()) handler.postDelayed(this, 50)
                }
            }
            tick = runner
            detailPreviewTasks[preview] = runner
            handler.postDelayed(runner, 50)
        }
        preview.onReplay = { replay() }
        previewRefreshers[preview] = { replay() }
        preview.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                // Restore refresh registration after a temporary dialog detach.
                previewRefreshers[preview] = { replay() }
                replay()
            }
            override fun onViewDetachedFromWindow(v: View) {
                cancel()
                previewRefreshers.remove(preview)
            }
        })
        return preview
    }
    private fun stopAnimation() {
        pausePreview=null;seekPreview=null;refreshOverlay=null
        animation?.let { handler.removeCallbacks(it) }
        animation = null
    }
    /** The active loop policy is independent of stored inactive timer settings. */
    private fun playbackKind(mode: JSONObject): String = RolePackageContract.playbackMode(mode)

    private fun playbackSummary(mode: JSONObject): String {
        val duration = mode.optJSONObject("duration")
        return when (playbackKind(mode)) {
            "infinite" -> "无限循环"
            "timed" -> "定时循环 · "+frameDuration(JSONArray().put(duration?.optLong("min",3000)?:3000).put(duration?.optLong("max",4000)?:4000))
            else -> "播放一次"
        }
    }

    private fun successorSummary(mode: JSONObject): String {
        val next = mode.optString("nextMode").takeUnless { it == "null" }.orEmpty()
        return if (next.isEmpty()) "自动"
            else modeChainText(next, root.getJSONObject("modes"))
    }

    private fun attributes(key: String) {
        val mode = root.getJSONObject("modes").getJSONObject(key)
        editor("动画属性") { box ->
            val name = entry(box, "动画名称", key)
            (name.parent as? LinearLayout)?.let { field ->
                (field.getChildAt(0) as? TextView)?.setTextColor(getColor(R.color.cp_title))
            }
            val playbackModes = listOf("播放一次", "定时循环", "无限循环")
            val previous = mode.optJSONObject("duration")
            val playback = Spinner(this)
            val initialPosition = when (playbackKind(mode)) {
                "timed" -> 1
                "infinite" -> 2
                else -> 0
            }
            SettingsSpinnerBinder.bind(playback, playbackModes, initialPosition) { }
            val playbackRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, px(12), 0, px(8))
            }
            playbackRow.addView(text("播放循环", 14f).apply {
                setTextColor(getColor(R.color.cp_title))
                setPadding(0, 0, px(12), 0)
            })
            playbackRow.addView(playback, LinearLayout.LayoutParams(0, px(48), 1f))
            box.addView(playbackRow, LinearLayout.LayoutParams(-1, -2))
            val timedFields = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val rangeRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val min = entry(rangeRow, "最短时长（ms）",
                previous?.optLong("min", 3000)?.toString() ?: "3000", compact = true)
            val max = entry(rangeRow, "最长时长（ms）",
                previous?.optLong("max", 4000)?.toString() ?: "4000", compact = true)
            (min.parent as? View)?.layoutParams =
                LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = px(5) }
            (max.parent as? View)?.layoutParams =
                LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = px(5) }
            timedFields.addView(rangeRow)
            val finish = Switch(this).apply {
                text = "结束前播完当前一轮"
                isChecked = mode.optBoolean("finishCycle", true)
            }
            timedFields.addView(finish)
            timedFields.setPadding(px(12), 0, 0, px(5))
            box.addView(timedFields)

            // This is a subordinate setting of loop playback: hidden for infinite
            // playback, but its stored value is never erased by changing the mode.
            var nextModeId = mode.optString("nextMode").takeUnless { it == "null" }.orEmpty()
            val nextFields = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, px(8), 0, px(8))
            }
            nextFields.addView(text("后续动画", 14f).apply {
                setPadding(0, 0, px(12), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val nextChoice = TextView(this).apply {
                text = if (nextModeId.isEmpty()) "自动（由系统决定）  ▾" else "$nextModeId  ▾"
                textSize = 13f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setTextColor(getColor(R.color.cp_title))
                setBackgroundResource(R.drawable.bg_input)
                setPadding(px(12), 0, px(12), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    chooseModes(single = true,
                        initial = listOfNotNull(nextModeId.takeIf { it.isNotEmpty() }),
                        headerDescription = "当前动画 · $key") { chosen ->
                        nextModeId = chosen.firstOrNull().orEmpty()
                        text = if (nextModeId.isEmpty()) "自动（由系统决定）  ▾" else "$nextModeId  ▾"
                    }
                }
            }
            nextFields.addView(nextChoice, LinearLayout.LayoutParams(0, px(44), 1f))
            box.addView(nextFields)
            fun refreshFields() {
                val selected = playback.selectedItemPosition
                timedFields.visibility = if (selected == 1) View.VISIBLE else View.GONE
                nextFields.visibility = if (selected == 2) View.GONE else View.VISIBLE
            }
            playback.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?, view: View?, position: Int, itemId: Long
                ) { refreshFields() }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
            refreshFields()
            val save: () -> Unit = {
                val renamed = name.text.toString().trim()
                validId(renamed)
                require(renamed == key || !root.getJSONObject("modes").has(renamed)) { "动画名称已存在" }
                val target = nextModeId.trim()
                require(target.isEmpty() || target == key || root.getJSONObject("modes").has(target)) { "后续动画不存在" }
                val loopMode = when (playback.selectedItemPosition) {
                    1 -> "timed"
                    2 -> "infinite"
                    else -> "off"
                }
                // Keep inactive duration, finishCycle and nextMode values.
                // Only a selected timed mode validates and updates the timer inputs.
                val duration = if (loopMode == "timed") {
                    val lo = min.text.toString().toLong()
                    val hi = max.text.toString().toLong()
                    require(lo > 0 && hi >= lo) { "时长必须为正数，最长不得小于最短" }
                    JSONObject().put("min", lo).put("max", hi)
                } else null
                change { json ->
                    val modes = json.getJSONObject("modes")
                    val m = modes.getJSONObject(key)
                    m.put("loopMode", loopMode)
                    if (target.isEmpty()) m.remove("nextMode") else m.put("nextMode", target)
                    if (duration != null) m.put("duration", duration)
                    if (loopMode == "timed") m.put("finishCycle", finish.isChecked)
                    if (renamed != key) {
                        modes.remove(key)
                        modes.put(renamed, m)
                        modes.keys().forEach { n ->
                            val entry = modes.getJSONObject(n)
                            if (entry.optString("nextMode") == key) entry.put("nextMode", renamed)
                        }
                        substitute(json.getJSONObject("functions"), key, renamed)
                    }
                }
                showMode(renamed)
            }
            save
        }
    }
    private fun naturalOrder(path: String): String =
        Regex("\\d+").replace(path.lowercase()) { it.value.padStart(12, '0') }

    private fun frameDelayFor(path: String): Int {
        val file = File(draft, path)
        val metadata = File(file.parentFile, "frames.json")
        if (metadata.isFile) {
            runCatching {
                val frames = JSONObject(metadata.readText()).getJSONArray("frames")
                for (i in 0 until frames.length()) {
                    val item = frames.getJSONObject(i)
                    if (item.optString("file") == file.name)
                        return item.getInt("delay").coerceAtLeast(20)
                }
            }
        }
        return 120
    }

    private fun newFrameFor(path: String): JSONObject =
        JSONObject().put("res", path).put("delay", frameDelayFor(path))

    private fun appendFrames(key: String, paths: List<String>) {
        require(paths.isNotEmpty())
        val insertion = root.getJSONObject("modes").getJSONObject(key).getJSONArray("frames").length()
        change { json ->
            val frames = json.getJSONObject("modes").getJSONObject(key).getJSONArray("frames")
            paths.forEach { frames.put(newFrameFor(it)) }
        }
        bulkSelected.clear()
        refreshFrames(key, FrameMutation(insertedAt = insertion, insertedCount = paths.size))
    }

    private fun applyImageSelection(request: ImagePickRequest, paths: List<String>) {
        require(paths.isNotEmpty()) { "请至少选择一张图片" }
        if (request.action == "batch") require(paths.size == 1) { "批量替换只能选择一张图片" }
        val key = request.mode
        change { json ->
            val modes = json.getJSONObject("modes")
            val current = modes.getJSONObject(key).getJSONArray("frames")
            val list = (0 until current.length()).map {
                JSONObject(current.getJSONObject(it).toString())
            }.toMutableList()
            when (request.action) {
                "replace" -> {
                    require(request.index in list.indices)
                    val previous = list.removeAt(request.index)
                    list.addAll(request.index, paths.map {
                        JSONObject(previous.toString()).put("res", it)
                    })
                }
                "before", "after" -> {
                    val insertion = if (request.action == "after" && request.index == -1 && list.isEmpty()) 0
                    else {
                        require(request.index in list.indices)
                        request.index + if (request.action == "after") 1 else 0
                    }
                    list.addAll(insertion, paths.map(::newFrameFor))
                }
                "batch" -> request.batch.forEach { index ->
                    if (index in list.indices) list[index].put("res", paths.first())
                }
                else -> error("未知图片操作")
            }
            modes.getJSONObject(key).put("frames", JSONArray().also { arr ->
                list.forEach { arr.put(it) }
            })
        }
        bulkSelected.clear()
        val mutation = when (request.action) {
            "replace" -> FrameMutation(
                changed = listOf(request.index),
                insertedAt = request.index + 1,
                insertedCount = (paths.size - 1).coerceAtLeast(0))
            "before" -> FrameMutation(insertedAt = request.index, insertedCount = paths.size)
            "after" -> FrameMutation(insertedAt = request.index + 1, insertedCount = paths.size)
            "batch" -> FrameMutation(changed = request.batch)
            else -> FrameMutation(replaceAll = true)
        }
        refreshFrames(key, mutation)
    }

    /** Make a visible, uniquely numbered directory before returning to the image picker. */
    private fun newResourceFolder(parentPath: String = "", afterCreated: () -> Unit) {
        editor("新建文件夹", compact = true) { box ->
            val field = entry(box, "文件夹名称", "", compact = true)
            val save: () -> Unit = {
                val name = field.text.toString().trim()
                require(name.isNotEmpty() && name != "." && name != ".." &&
                    name.length <= 80 && name.none {
                        it == '/' || it == '\\' || it.code < 32 || it == ':'
                    }) { "请输入有效的文件夹名称" }
                resourceChange { working, _, tx ->
                    val parent = File(working, parentPath).canonicalFile
                    require(parent.isDirectory && parent.toPath().startsWith(working.canonicalFile.toPath())) { "无效文件夹" }
                    val directory = File(parent, RolePackEditing.uniqueName(parent, name))
                    tx.mkdir(directory)
                    expandResourceParents(directory.relativeTo(working.canonicalFile).invariantSeparatorsPath + "/child")
                }
                handler.post { afterCreated() }
            }
            save
        }
    }


    // External resources are copied only after the external selection is confirmed.
    private fun externalRoot(pack: RoleDescriptor): JSONObject =
        if (pack.source == RoleSource.ASSETS)
            assets.open("${pack.rootPath}/modes.jsonc").bufferedReader().use { parseJsonc(it.readText()) }
        else parseJsonc(File(RolePackEditing.dir(this, pack.rootPath), "modes.jsonc").readText())

    private fun externalStream(pack: RoleDescriptor, relative: String): java.io.InputStream {
        require(relative.isNotBlank() && !relative.startsWith("/") &&
            relative.split('/').none { it == ".." || it == "." || it.isBlank() } &&
            !relative.contains(92.toChar())) { "非法资源路径" }
        if (pack.source == RoleSource.ASSETS) return assets.open("${pack.rootPath}/$relative")
        val base = RolePackEditing.dir(this, pack.rootPath).canonicalFile
        val file = File(base, relative).canonicalFile
        require(file.toPath().startsWith(base.toPath()) && isImage(file)) { "无效图片资源" }
        return file.inputStream()
    }

    private fun externalImages(pack: RoleDescriptor): List<String> {
        if (pack.source == RoleSource.FILES) {
            val base = RolePackEditing.dir(this, pack.rootPath)
            return base.walkTopDown().filter(::isImage).map { it.relativeTo(base).invariantSeparatorsPath }.toList()
        }
        val result = mutableListOf<String>()
        fun visit(relative: String) {
            val full = if (relative.isEmpty()) pack.rootPath else "${pack.rootPath}/$relative"
            assets.list(full).orEmpty().forEach { name ->
                val child = if (relative.isEmpty()) name else "$relative/$name"
                if (name.substringAfterLast('.', "").lowercase() in setOf("png", "webp", "jpg", "jpeg")) result.add(child)
                else visit(child)
            }
        }
        visit("")
        return result
    }

    private fun externalPackButton(body: LinearLayout, kind: String, single: Boolean,
                                   imported: (List<String>) -> Unit) {
        body.addView(dialogButton("其他素材包 ›", primary = false) {
            val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
            val (frame, content) = pickerShell(dialog, "选择素材包", "从其他素材包复制资源", dismissOnOutside = true)
            val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            content.addView(ScrollView(this).apply { addView(rows) },
                LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * .48f).toInt()))
            val packs = RoleStore.orderedCatalog(this).filter { it.id != id }
            if (packs.isEmpty()) rows.addView(text("暂无其他素材包", 13f))
            packs.forEach { pack ->
                val row = detailListRow()
                val image = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    runCatching {
                        val config = externalRoot(pack)
                        val modes = config.optJSONObject("modes") ?: JSONObject()
                        val preview = config.optJSONObject("functions")?.optJSONObject("menu")
                            ?.optJSONObject("preview")?.optJSONArray("modes")?.optString(0)
                        val mode = preview?.let { modes.optJSONObject(it) }
                            ?: modes.optJSONObject(modes.keys().asSequence().firstOrNull().orEmpty())
                        val res = mode?.optJSONArray("frames")?.optJSONObject(0)?.optString("res").orEmpty()
                        if (res.isNotBlank()) externalStream(pack, res).use {
                            setImageBitmap(BitmapFactory.decodeStream(it))
                        }
                    }
                }
                row.addView(image, LinearLayout.LayoutParams(px(56), px(56)))
                row.addView(text(pack.displayName, 14f), LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(text("›", 18f))
                selectionSurface(row)
                rippleClick(row) {
                    attempt { showExternalResources(pack, kind, single, imported); dialog.dismiss() }
                }
                rows.addView(row, selectionRowParams())
            }
            dialog.setContentView(frame)
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dialog.show()
            dialog.window?.setLayout(-1, -2)
        }, LinearLayout.LayoutParams(-1, px(44)))
    }

    private fun showExternalResources(pack: RoleDescriptor, kind: String, single: Boolean,
                                      imported: (List<String>) -> Unit) {
        val source = externalRoot(pack)
        val modes = source.optJSONObject("modes") ?: JSONObject()
        val thinkings = source.optJSONObject("thinkings") ?: JSONObject()
        val names = when (kind) {
            "image" -> externalImages(pack)
            "mode" -> modes.keys().asSequence().toList()
            else -> thinkings.keys().asSequence().toList()
        }
        val grouped = linkedMapOf<String, MutableList<String>>()
        names.forEach { name ->
            val groups = when (kind) {
                "image" -> listOf(name.substringBeforeLast('/', "未分组"))
                "mode" -> jsonStrings(modes.optJSONObject(name)?.optJSONArray("groups"))
                else -> jsonStrings(thinkings.optJSONObject(name)?.optJSONArray("groups"))
            }.ifEmpty { listOf("未分组") }
            groups.forEach { grouped.getOrPut(it) { mutableListOf() }.add(name) }
        }
        val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
        val (frame, body) = pickerShell(dialog, "选择并导入资源", pack.displayName)
        body.addView(text("确认后复制到当前素材包，不会修改来源素材包。", 12f))
        val info = text("", 12f).apply { setTextColor(getColor(R.color.cp_note)) }
        body.addView(info)
        val selected = linkedSetOf<String>()
        val expanded = mutableSetOf<String>()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(list) }
        body.addView(scroll, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * .50f).toInt()))
        val refreshers = mutableListOf<() -> Unit>()
        var syncing = false
        fun refresh() {
            syncing = true
            try {
                info.text = when (kind) {
                    "image" -> "已选择 ${selected.size} 张图片"
                    "mode" -> "已选择 ${selected.size} 个动画"
                    else -> "已选择 ${selected.size} 条碎碎念"
                }
                refreshers.forEach { it() }
            } finally { syncing = false }
        }
        fun redraw() {
            list.removeAllViews()
            refreshers.clear()
            grouped.forEach { (group, entries) ->
                val header = pickerGroupHeader(group, group in expanded,
                    entries.count { it in selected }, entries.size) {
                    if (!expanded.add(group)) expanded.remove(group)
                    redraw()
                }
                refreshers.add { header.counter.text = "${entries.count { it in selected }}/${entries.size}" }
                if (!single) {
                    val (check, update) = pickerFolderCheckbox(group, entries, { it in selected }) { all ->
                        if (all) selected.addAll(entries) else selected.removeAll(entries.toSet())
                        refresh()
                    }
                    insertPickerFolderCheckbox(header.card, check, 7)
                    refreshers.add(update)
                }
                list.addView(header.card, selectionRowParams())
                if (group in expanded) entries.forEach { name ->
                    val row = detailListRow()
                    val check: CompoundButton = if (single) RadioButton(this) else CheckBox(this)
                    fun toggle() {
                        if (single) { selected.clear(); selected.add(name) }
                        else if (!selected.add(name)) selected.remove(name)
                        refresh()
                    }
                    check.setOnClickListener { if (!syncing) toggle() }
                    refreshers.add { check.isChecked = name in selected }
                    row.addView(check, LinearLayout.LayoutParams(px(42), px(48)))
                    if (kind == "image") row.addView(ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        runCatching { externalStream(pack, name).use { setImageBitmap(BitmapFactory.decodeStream(it)) } }
                    }, LinearLayout.LayoutParams(px(44), px(44)))
                    if (kind == "mode") addChainThumbnail(row, name, modes, 36, pack)
                    val label = when (kind) {
                        "image" -> name.substringAfterLast('/')
                        "mode" -> modeChainText(name, modes)
                        else -> thinkings.optJSONObject(name)?.optString("text") ?: thinkings.optString(name)
                    }
                    row.addView(text(label, 13f), LinearLayout.LayoutParams(0, -2, 1f))
                    selectionSurface(row)
                    rippleClick(row) { toggle() }
                    list.addView(row, selectionRowParams(1))
                }
            }
            refresh()
        }
        redraw()
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(12), 0, 0)
        }
        actions.addView(dialogButton("取消", primary = false) { dialog.dismiss() },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = px(5) })
        actions.addView(dialogButton("选择并导入", primary = true) {
            attempt {
                require(selected.isNotEmpty()) { "请先选择资源" }
                require(!linkedMode || !linkedReadOnly && linkedApproved) { "请先确认共享素材修改" }
                val result = importExternalResources(pack, source, kind, selected.toList())
                imported(result)
                dialog.dismiss()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(5) })
        body.addView(actions)
        dialog.setContentView(frame)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
    }

    private fun importExternalResources(pack: RoleDescriptor, source: JSONObject,
                                        kind: String, names: List<String>): List<String> {
        val result = mutableListOf<String>()
        val suffix = pack.displayName.map { if (it == '/' || it.code == 92 || it.code < 32 || it == ':') '_' else it }
            .joinToString("").take(40).ifBlank { "导入" }
        resourceChange { working, candidate, tx ->
            val sourceModes = source.optJSONObject("modes") ?: JSONObject()
            val sourceTexts = source.optJSONObject("thinkings") ?: JSONObject()
            val targetModes = candidate.getJSONObject("modes")
            val targetTexts = candidate.optJSONObject("thinkings") ?: JSONObject().also { candidate.put("thinkings", it) }
            val images = mutableMapOf<String, String>()
            val animations = mutableMapOf<String, String>()
            val texts = mutableMapOf<String, String>()
            fun addGroups(entry: JSONObject, field: String) {
                val order = candidate.optJSONArray(field) ?: JSONArray().also { candidate.put(field, it) }
                val existing = jsonStrings(order).toMutableSet()
                jsonStrings(entry.optJSONArray("groups")).forEach { if (existing.add(it)) order.put(it) }
            }
            fun image(name: String): String = images.getOrPut(name) {
                val bytes = externalStream(pack, name).use { it.readBytes() }
                val original = File(working, name).canonicalFile
                require(original.toPath().startsWith(working.canonicalFile.toPath())) { "非法资源路径" }
                val parent = requireNotNull(original.parentFile)
                val rigAsset = name.endsWith(".cp3d.json", true)
                val stem = if (rigAsset) original.name.dropLast(10) else original.nameWithoutExtension
                val ext = if (rigAsset) "cp3d.json" else original.extension
                var target = original
                var n = 1
                while (target.exists() && (!target.isFile || !target.readBytes().contentEquals(bytes))) {
                    val extra = if (n == 1) "" else "-$n"
                    target = File(parent, "$stem-$suffix$extra.$ext")
                    n++
                }
                if (!target.exists()) {
                    tx.mkdir(parent)
                    tx.created(target)
                    target.writeBytes(bytes)
                }
                target.relativeTo(working.canonicalFile).invariantSeparatorsPath
            }
            fun thinking(name: String): String = texts.getOrPut(name) {
                val raw = sourceTexts.opt(name) ?: error("缺失碎碎念：$name")
                val entry = if (raw is JSONObject) JSONObject(raw.toString()) else JSONObject().put("text", raw.toString())
                val body = entry.optString("text")
                val existing = targetTexts.keys().asSequence().firstOrNull { key ->
                    val value = targetTexts.opt(key)
                    (if (value is JSONObject) value.optString("text") else value?.toString()) == body
                }
                if (existing != null) existing else {
                    var target = name
                    var n = 2
                    while (targetTexts.has(target)) { target = "$name-${n++}" }
                    targetTexts.put(target, entry)
                    addGroups(entry, "thinkingGroups")
                    target
                }
            }
            // Reserve every reachable animation name before rewriting its successor; cycles terminate.
            val reachable = linkedSetOf<String>()
            fun collect(name: String) {
                if (!reachable.add(name)) return
                val mode = sourceModes.optJSONObject(name) ?: error("缺失动画：$name")
                val next = mode.optString("nextMode").takeUnless { it == "null" }.orEmpty()
                if (next.isNotBlank() && sourceModes.has(next)) collect(next)
            }
            if (kind == "mode") names.forEach(::collect)
            val prepared = linkedMapOf<String, JSONObject>()
            reachable.forEach { name ->
                val entry = JSONObject(sourceModes.getJSONObject(name).toString())
                if (entry.has("rig")) entry.put("rig", image(entry.getString("rig")))
                if (RigModes.skeletal(entry) && !candidate.has("appearance"))
                    source.optJSONObject("appearance")?.let { candidate.put("appearance", JSONObject(it.toString())) }
                val frames = entry.optJSONArray("frames") ?: JSONArray()
                for (i in 0 until frames.length()) {
                    val frame = frames.getJSONObject(i)
                    frame.put("res", image(frame.getString("res")))
                }
                entry.optJSONObject("thinking")?.let { config ->
                    val pool = config.optJSONObject("pool")
                    if (pool != null) {
                        val mapped = JSONObject()
                        pool.keys().asSequence().forEach { key -> mapped.put(thinking(key), pool.get(key)) }
                        config.put("pool", mapped)
                    }
                }
                prepared[name] = entry
                var target = name
                var n = 1
                while (targetModes.has(target) || target in animations.values) {
                    val existing = targetModes.optJSONObject(target)
                    if (existing != null && existing.toString() == entry.toString() && target !in animations.values) break
                    val extra = if (n == 1) "" else "-$n"
                    target = "$name-$suffix$extra"
                    n++
                }
                animations[name] = target
            }
            // Existing modes may be reused only if their final remapped definitions still match.
            var changed: Boolean
            do {
                changed = false
                prepared.forEach { (name, entry) ->
                    val target = animations.getValue(name)
                    val copy = JSONObject(entry.toString())
                    val next = entry.optString("nextMode").takeUnless { it == "null" }.orEmpty()
                    if (next.isNotBlank()) copy.put("nextMode", animations[next] ?: JSONObject.NULL)
                    val existing = targetModes.optJSONObject(target)
                    if (existing != null && existing.toString() != copy.toString()) {
                        var replacement = "$name-$suffix"
                        var n = 2
                        while (targetModes.has(replacement) || replacement in animations.values)
                            replacement = "$name-$suffix-${n++}"
                        animations[name] = replacement
                        changed = true
                    }
                }
            } while (changed)
            prepared.forEach { (name, entry) ->
                val next = entry.optString("nextMode").takeUnless { it == "null" }.orEmpty()
                if (next.isNotBlank()) entry.put("nextMode", animations[next] ?: JSONObject.NULL)
                val target = animations.getValue(name)
                if (!targetModes.has(target)) {
                    targetModes.put(target, entry)
                    addGroups(entry, "modeGroups")
                }
            }
            names.forEach { name ->
                result.add(when (kind) {
                    "image" -> image(name)
                    "mode" -> animations.getValue(name)
                    else -> thinking(name)
                })
            }
        }
        refreshLivePreviews()
        return result
    }

    private fun showImageChooser(request: ImagePickRequest, initial: List<String> = emptyList()) {
        val single = request.action == "batch"
        val selected = linkedSetOf<String>().apply {
            addAll(initial.filter { File(draft, it).let(::isImage) })
            if (single && size > 1) {
                val first = first()
                clear()
                add(first)
            }
        }
        val expanded = mutableSetOf<String>()
        // Preserve selection and reopen the folder that received a newly imported image.
        val thumbnails = mutableMapOf<String, android.graphics.Bitmap?>()
        initial.forEach { path ->
            var parent = File(path).parent?.replace('\\', '/')
            while (!parent.isNullOrEmpty()) {
                expanded.add(parent)
                parent = File(parent).parent?.replace('\\', '/')
            }
        }
        val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
        val (outer, body) = pickerShell(dialog, "选择素材",
            "动画 · ${request.mode}" + if (request.index >= 0) " · 第 ${request.index} 帧" else "")
        lateinit var redraw: () -> Unit
        var refreshImported: (List<String>) -> Unit = {}
        externalPackButton(body, "image", single) { imported -> refreshImported(imported) }
        val info = text("", 12f).apply { setTextColor(getColor(R.color.cp_note)) }
        body.addView(info)
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tools.addView(dialogButton("导入图片", primary = false) {
            dialog.dismiss()
            startUpload(false, "", "chooser", request.mode, request, selected.toList())
        }, LinearLayout.LayoutParams(0, px(44), 1f).apply { rightMargin = px(5) })
        tools.addView(dialogButton("新建文件夹", primary = false) {
            dialog.dismiss()
            newResourceFolder {
                showImageChooser(request, selected.toList())
            }
        }, LinearLayout.LayoutParams(0, px(44), 1f).apply { leftMargin = px(5) })
        body.addView(tools, LinearLayout.LayoutParams(-1, px(44)).apply { bottomMargin = px(8) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scrollList = ScrollView(this).apply { addView(list) }
        body.addView(scrollList, LinearLayout.LayoutParams(-1,
            (resources.displayMetrics.heightPixels * 0.54f).toInt()))
        // Only structural changes (expanding a folder) rebuild the rows.
        // Selection changes refresh the existing checkboxes and folder counts in place.
        val selectionRefreshers = mutableListOf<() -> Unit>()
        var syncingSelection = false
        fun refreshSelection() {
            syncingSelection = true
            try {
                info.text = "已选择 ${selected.size} 张图片"
                selectionRefreshers.forEach { it() }
            } finally {
                syncingSelection = false
            }
        }
        redraw = {
            list.removeAllViews()
            selectionRefreshers.clear()
            fun visit(dir: File, depth: Int) {
                dir.listFiles().orEmpty()
                    .filter { isImage(it) || it.isDirectory && !it.name.startsWith(".") }
                    .sortedWith(compareBy<File>({ !it.isDirectory }, { naturalOrder(it.name) }))
                    .forEach { file ->
                        val path = file.relativeTo(draft).invariantSeparatorsPath
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            selectionSurface(this, isFolder = file.isDirectory)
                            setPadding(px(6 + depth * 10), px(3), px(6), px(3))
                        }
                        if (file.isDirectory) {
                            val descendants = file.walkTopDown().filter(::isImage)
                                .map { it.relativeTo(draft).invariantSeparatorsPath }.toList()
                            val folderLabel = text("", 14f).apply {
                                isClickable = true
                                setOnClickListener {
                                    if (!expanded.add(path)) expanded.remove(path)
                                    val previousScroll = scrollList.scrollY
                                    redraw()
                                    scrollList.post { scrollList.scrollTo(0, previousScroll) }
                                }
                            }
                            val folderPrefix = (if (path in expanded) "▾ 📂  " else "▸ 📁  ") + file.name
                            if (!single) {
                                val (checkbox, refreshFolder) = pickerFolderCheckbox(
                                    file.name, descendants, { it in selected }) { all ->
                                    if (all) selected.addAll(descendants)
                                    else selected.removeAll(descendants.toSet())
                                    refreshSelection()
                                }
                                row.addView(checkbox, LinearLayout.LayoutParams(px(40), px(46)))
                                selectionRefreshers.add {
                                    refreshFolder()
                                    val count = descendants.count { it in selected }
                                    folderLabel.text = "$folderPrefix ($count/${descendants.size})"
                                }
                            } else {
                                selectionRefreshers.add {
                                    val count = descendants.count { it in selected }
                                    folderLabel.text = "$folderPrefix ($count/${descendants.size})"
                                }
                            }
                            row.addView(folderLabel, LinearLayout.LayoutParams(0, px(46), 1f))
                            row.addView(text("+", 22f).apply {
                                gravity = Gravity.CENTER
                                isClickable = true
                                setOnClickListener { anchor ->
                                    dialog.dismiss()
                                    startUpload(false, path, "chooser", request.mode, request, selected.toList())
                                }
                            }, LinearLayout.LayoutParams(px(40), px(46)))
                            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                                bottomMargin = px(5)
                            })
                            if (path in expanded) visit(file, depth + 1)
                        } else {
                            val cb = CheckBox(this)
                            fun toggle(yes: Boolean) {
                                if (single) selected.clear()
                                if (yes) selected.add(path) else selected.remove(path)
                                refreshSelection()
                            }
                            cb.setOnCheckedChangeListener { _, yes ->
                                if (!syncingSelection) toggle(yes)
                            }
                            selectionRefreshers.add { cb.isChecked = path in selected }
                            row.addView(cb, LinearLayout.LayoutParams(px(40), px(48)))
                            row.addView(ImageView(this).apply {
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                setImageBitmap(thumbnails.getOrPut(path) { thumb(file, 72) })
                            }, LinearLayout.LayoutParams(px(44), px(44)))
                            row.addView(text(file.name, 13f).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                isClickable = true
                                setOnClickListener { toggle(path !in selected) }
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                                bottomMargin = px(5)
                            })
                        }
                    }
            }
            visit(draft, 0)
            refreshSelection()
        }
        refreshImported = { imported ->
            val previousScroll = scrollList.scrollY
            if (single) selected.clear()
            selected.addAll(imported)
            redraw()
            scrollList.post { scrollList.scrollTo(0, previousScroll) }
        }
        redraw()
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, px(12), 0, 0) }
        buttons.addView(dialogButton("取消", primary = false) { dialog.dismiss() },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = px(4) })
        buttons.addView(dialogButton("确认", primary = true) {
            if (selected.isEmpty()) Toast.makeText(this, "请至少选择一张图片", Toast.LENGTH_SHORT).show()
            else attempt {
                val paths = selected.sortedWith(compareBy(::naturalOrder))
                applyImageSelection(request, paths)
                dialog.dismiss()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(4) })
        body.addView(buttons)
        dialog.setContentView(outer)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
    }

    private fun removeBulkBar() {
        bulkBar?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        bulkBar = null
        bulkCountView = null
    }

    /**
     * Selection updates only visible checkbox and menu state. Row measurements,
     * images, titles and scroll ranges remain untouched.
     */
    private fun refreshVisibleFrameSelection(recycler: RecyclerView) {
        syncingBulkSelection = true
        try {
            for (i in 0 until recycler.childCount) {
                val row = recycler.getChildAt(i) as? LinearLayout ?: continue
                val position = recycler.getChildViewHolder(row).bindingAdapterPosition - 1
                if (position !in 0 until (recycler.adapter?.itemCount ?: 1) - 1) continue
                (row.getChildAt(0) as CheckBox).isChecked = position in bulkSelected
                val card = row.getChildAt(1) as LinearLayout
                (card.getChildAt(2) as TextView).visibility =
                    if (bulkSelected.isEmpty()) View.VISIBLE else View.INVISIBLE
            }
        } finally {
            syncingBulkSelection = false
        }
    }

    private fun updateBulkBar(key: String) {
        if (bulkSelected.isEmpty()) {
            removeBulkBar()
            return
        }
        // Reuse the toolbar instead of repeatedly removing and adding a layout.
        if (bulkBar != null) {
            bulkCountView?.text = "已选择 ${bulkSelected.size} 帧"
            return
        }
        val colors=StudioStyle(this)
        val host = findViewById<FrameLayout>(android.R.id.content)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(8), px(12), px(8))
            background=studioShape(colors.card,px(20),colors.edge,px(1))
            elevation = px(8).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bulkCountView = text("已选择 ${bulkSelected.size} 帧", 14f)
        header.addView(bulkCountView,
            LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("全选", 13f).apply {
            isClickable = true; setTextColor(colors.accent)
            setOnClickListener {
                val n = editableFrames(key).length()
                bulkSelected.clear()
                bulkSelected.addAll(0 until n)
                activeFrameRecycler?.let { refreshVisibleFrameSelection(it) }
                updateBulkBar(key)
            }
        })
        header.addView(text("清空", 13f).apply {
            isClickable = true; setTextColor(colors.accent)
            setOnClickListener {
                bulkSelected.clear()
                activeFrameRecycler?.let { refreshVisibleFrameSelection(it) }
                updateBulkBar(key)
            }
        })
        body.addView(header)
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(colors.chip("编辑属性",true) { editBulkFrameProperties(key) },
            LinearLayout.LayoutParams(0, px(44), 1f).apply { rightMargin = px(4) })
        buttons.addView(colors.chip("删除") { deleteBulkFrames(key) }.apply{setTextColor(getColor(R.color.cp_danger))},
            LinearLayout.LayoutParams(0, px(44), 1f).apply { rightMargin = px(4) })
        buttons.addView(colors.chip(if(frameField(key)=="keyframes")"换姿势" else "替换") {
            if(frameField(key)=="keyframes")chooseFramePose(key,bulkSelected.sorted())
            else showImageChooser(ImagePickRequest(key, "batch", batch = bulkSelected.sorted()))
        }, LinearLayout.LayoutParams(0, px(44), 1f))
        body.addView(buttons)
        bulkBar = body
        host.addView(body, FrameLayout.LayoutParams(-1, px(102), Gravity.BOTTOM).apply {
            leftMargin = px(12)
            rightMargin = px(12)
            bottomMargin = px(8)
        })
    }

    private fun deleteBulkFrames(key: String) {
        val frames = root.getJSONObject("modes").getJSONObject(key).getJSONArray(frameField(key))
        val indices = bulkSelected.toSet()
        if (indices.isEmpty()) return
        if (indices.size >= frames.length()) {
            Toast.makeText(this, "至少需要保留一帧", Toast.LENGTH_SHORT).show()
            return
        }
        showConfirmDialog(
            title = "批量删除",
            bodyHtml = "确认删除选中的 ${indices.size} 帧？",
            positiveText = "删除",
            titleColorRes = R.color.cp_danger
        ) {
            attempt {
                change { json ->
                    val current = json.getJSONObject("modes").getJSONObject(key).getJSONArray(frameField(key))
                    json.getJSONObject("modes").getJSONObject(key).put(frameField(key),
                        remapFrames(current, (0 until current.length()).filter { it !in indices }))
                }
                bulkSelected.clear()
                refreshFrames(key, FrameMutation(deleted = indices.toList()))
            }
        }
    }

    private val frameTransforms = listOf(
        "关闭" to "none", "左右镜像" to "flipX", "上下镜像" to "flipY",
        "顺时针旋转 90°" to "rotate90", "旋转 180°" to "rotate180",
        "顺时针旋转 270°" to "rotate270"
    )
    private val frameAlignments = listOf(
        "顶部对齐" to "top", "居中对齐" to "center", "底部对齐" to "bottom"
    )

    private fun frameGroup(box: LinearLayout, title: String, note: String = ""): LinearLayout {
        // Compact spacing belongs to frame-property dialogs only, not all editor forms.
        val group = dialogSection().apply {
            setPadding(px(10), px(7), px(10), px(7))
        }
        group.addView(text(title, 15f).apply {
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
        })
        if (note.isNotBlank()) group.addView(text(note, 11f).apply {
            includeFontPadding = false
            setTextColor(getColor(R.color.cp_note))
            setPadding(0, 0, 0, px(4))
        })
        else group.getChildAt(0).setPadding(0, 0, 0, px(4))
        addDetailSection(box, group)
        return group
    }
    private fun frameFields(box: LinearLayout, a: String, av: String, b: String, bv: String,
                            ah: String = "", bh: String = ""): Pair<EditText, EditText> {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = entry(row, a, av, compact = true)
        val right = entry(row, b, bv, compact = true)
        formFieldOf(left).layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = px(5) }
        formFieldOf(right).layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = px(5) }
        if (ah.isNotBlank()) formFieldOf(left).setPlaceholderText(ah)
        if (bh.isNotBlank()) formFieldOf(right).setPlaceholderText(bh)
        box.addView(row)
        return left to right
    }
    private fun frameSelect(box: LinearLayout, title: String,
                            choices: List<Pair<String, String>>, selected: String,
                            onChoose: (String) -> Unit = {}): Spinner {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(text(title, 13f).apply {
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val dropdown = Spinner(this)
        SettingsSpinnerBinder.bind(dropdown, choices.map { it.first },
            choices.indexOfFirst { it.second == selected }.coerceAtLeast(0)) {
            onChoose(choices[it].second)
        }
        row.addView(dropdown, LinearLayout.LayoutParams(0, px(46), 1f))
        box.addView(row)
        return dropdown
    }
    private fun delayRange(f: JSONObject): Pair<String, String> = when (val raw = f.opt("delay")) {
        is JSONArray -> raw.optLong(0, 120).toString() to raw.optLong(1, 120).toString()
        is Number -> raw.toLong().toString() to raw.toLong().toString()
        else -> "120" to "120"
    }
    private fun makeDelay(min: EditText, max: EditText): Any {
        val lo = min.text.toString().trim().toLongOrNull()
        val hi = max.text.toString().trim().toLongOrNull()
        require(lo != null && hi != null && lo > 0 && hi >= lo) {
            "播放时间必须为正整数，最长时间不能小于最短时间"
        }
        return if (lo == hi) lo else JSONArray().put(lo).put(hi)
    }
    private fun putOptionalInt(frame: JSONObject, name: String, input: EditText) {
        val value = input.text.toString().trim()
        if (value.isEmpty()) frame.remove(name)
        else frame.put(name, value.toIntOrNull() ?: throw IllegalArgumentException("$name 请输入整数"))
    }
    private fun bindThumbnail(view: ImageView, source: String, transform: String,
                              cache: MutableMap<String, android.graphics.Bitmap?>) {
        val key = source + "|" + transform
        if (!RigModes.token(source)) {
            view.setImageBitmap(cache.getOrPut(key) { thumb(File(draft, source))?.let { transformedThumb(it, transform) } })
            return
        }
        cache[key]?.let { view.setImageBitmap(it); return }
        // Only a thumbnail that actually enters the viewport needs a native render.
        view.setImageDrawable(object : android.graphics.drawable.Drawable() {
            private var requested = false
            override fun draw(canvas: android.graphics.Canvas) {
                if (requested || !view.isAttachedToWindow) return
                requested = true
                view.post {
                    if (view.drawable !== this) return@post
                    if (!view.isAttachedToWindow) { requested = false; return@post }
                    val pack = editorRig()
                    RigPlayback().request(null, {
                        pack.render(source)?.let { transformedThumb(it, transform) }
                    }) {
                        if (view.drawable === this && rigCache === pack) {
                            cache[key] = it
                            view.setImageBitmap(it)
                        }
                    }
                }
            }
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
        })
    }

    private fun transformedThumb(source: android.graphics.Bitmap, transform: String): android.graphics.Bitmap {
        if (transform == "none") return source
        val matrix = android.graphics.Matrix()
        when (transform) {
            "flipX" -> matrix.setScale(-1f, 1f)
            "flipY" -> matrix.setScale(1f, -1f)
            "rotate90" -> matrix.setRotate(90f)
            "rotate180" -> matrix.setRotate(180f)
            "rotate270" -> matrix.setRotate(270f)
            else -> return source
        }
        return android.graphics.Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun editBulkFrameProperties(key: String) {
        val frames = root.getJSONObject("modes").getJSONObject(key).getJSONArray(frameField(key))
        val indices = bulkSelected.sorted()
        if (indices.isEmpty()) return
        editor("批量编辑帧属性", compact = true,
            subtitle = "动画 · $key · 已选 ${indices.size} 帧") { box ->
            val first = frames.getJSONObject(indices.first())
            val touched = mutableSetOf<String>()
            fun watch(input: EditText, name: String) {
                input.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) { touched.add(name) }
                })
            }
            val time = frameGroup(box, "播放时间（毫秒）")
            val range = delayRange(first)
            val (min, max) = frameFields(time, "最短时间", range.first, "最长时间", range.second)
            watch(min, "delay"); watch(max, "delay")
            val move = frameGroup(box, "帧位移")
            val (dx, dy) = frameFields(move, "水平 X", optional(first, "dx"), "垂直 Y", optional(first, "dy"), "0", "0")
            watch(dx, "dx"); watch(dy, "dy")
            val anchor = frameGroup(box, "定位点")
            val (ax, ay) = frameFields(anchor, "水平 X（原图像素）", optional(first, "anchorX"),
                "垂直 Y（原图像素）", optional(first, "anchorY"), "自动居中", "图片底边")
            watch(ax, "anchorX"); watch(ay, "anchorY")
            val image = frameGroup(box, "图片处理")
            var transformValue = first.optString("transform", "none")
            frameSelect(image, "图片变换", frameTransforms, transformValue) { value ->
                if (value != transformValue) touched.add("transform")
                transformValue = value
            }
            ({
                if (touched.isNotEmpty()) {
                    val delay = if ("delay" in touched) makeDelay(min, max) else null
                    val numeric = mapOf("dx" to dx, "dy" to dy, "anchorX" to ax, "anchorY" to ay)
                        .filterKeys { it in touched }
                        .mapValues { (_, input) ->
                            input.text.toString().trim().let { str ->
                                if (str.isEmpty()) null else str.toIntOrNull()
                                    ?: throw IllegalArgumentException("位移与锚点必须是整数")
                            }
                        }
                    change { json ->
                        val target = json.getJSONObject("modes").getJSONObject(key).getJSONArray(frameField(key))
                        indices.forEach { index ->
                            val frame = target.getJSONObject(index)
                            applyFrameProperties(frame,delay,numeric,transformValue.takeIf{"transform" in touched})
                        }
                    }
                }
                bulkSelected.clear()
                refreshFrames(key, FrameMutation(changed = indices))
            })
        }
    }
    private fun showFrameOptions(anchor: View, key: String, index: Int) {
        if(frameField(key)=="keyframes"){rigFrameOptions(anchor,key,index);return}
        UnifiedOptionMenu.show(anchor,
            listOf("编辑", "替换", "在上方插入", "在下方插入", "删除"), setOf("删除")) { choice ->
            when (choice) {
                "编辑" -> editFrame(key, index)
                "替换" -> showImageChooser(ImagePickRequest(key, "replace", index))
                "在上方插入" -> showImageChooser(ImagePickRequest(key, "before", index))
                "在下方插入" -> showImageChooser(ImagePickRequest(key, "after", index))
                "删除" -> showConfirmDialog(
                    title = "删除帧",
                    bodyHtml = "确认删除帧 ${index + 1}？",
                    positiveText = "删除",
                    titleColorRes = R.color.cp_danger
                ) {
                    attempt {
                        val old = root.getJSONObject("modes").getJSONObject(key).getJSONArray("frames")
                        require(old.length() > 1) { "至少保留一帧" }
                        change {
                            it.getJSONObject("modes").getJSONObject(key).put("frames",
                                remapFrames(old, (0 until old.length()).filter { n -> n != index }))
                        }
                        refreshFrames(key, FrameMutation(deleted = listOf(index)))
                    }
                }
            }
        }
    }

    private fun editFrame(key: String, index: Int) {
        val frame = root.getJSONObject("modes").getJSONObject(key).getJSONArray("frames").getJSONObject(index)
        editor("编辑第 ${index + 1} 帧", compact = true,
            subtitle = "动画 · $key") { box ->
            val time = frameGroup(box, "播放时间（毫秒）")
            val range = delayRange(frame)
            val (min, max) = frameFields(time, "最短时间", range.first, "最长时间", range.second)
            val move = frameGroup(box, "帧位移")
            val (dx, dy) = frameFields(move, "水平 X", optional(frame, "dx"),
                "垂直 Y", optional(frame, "dy"), "0", "0")
            val anchor = frameGroup(box, "定位点")
            val (ax, ay) = frameFields(anchor, "水平 X（原图像素）", optional(frame, "anchorX"),
                "垂直 Y（原图像素）", optional(frame, "anchorY"), "自动居中", "图片底边")
            val image = frameGroup(box, "图片处理")
            val transform = frameSelect(image, "图片变换", frameTransforms, frame.optString("transform", "none"))
            ({
                val delay = makeDelay(min, max)
                change { json ->
                    val current = json.getJSONObject("modes").getJSONObject(key)
                        .getJSONArray("frames").getJSONObject(index)
                    current.put("delay", delay)
                    putOptionalInt(current, "dx", dx); putOptionalInt(current, "dy", dy)
                    putOptionalInt(current, "anchorX", ax); putOptionalInt(current, "anchorY", ay)
                    val transformation = frameTransforms[transform.selectedItemPosition].second
                    if (transformation == "none") current.remove("transform")
                    else current.put("transform", transformation)
                    current.remove("verticalAlign")
                    current.remove("flipX")
                }
                refreshFrames(key, FrameMutation(changed = listOf(index)))
            })
        }
    }
    private fun optional(obj: JSONObject, key: String) = if (obj.isNull(key)) "" else obj.optString(key)
    private fun copyMode(key: String) {
        editor("复制动画") { box ->
            val name = entry(box, "新动画名称", key + "副本")
            val save: () -> Unit = {
                val target = name.text.toString().trim()
                validId(target)
                require(!root.getJSONObject("modes").has(target)) { "动画名称已存在，请更换名称" }
                change {
                    val m = it.getJSONObject("modes")
                    m.put(target, JSONObject(m.getJSONObject(key).toString()))
                }
                showMode(target)
            }
            save
        }
    }
    private fun validId(id: String) {
        require(id.isNotBlank() && id.length <= 40 &&
            id.none { it == '/' || it == '\\' || it == '\n' || it == '\r' }) {
            "动画名称不能为空、不能超过 40 字，且不能包含斜杠或换行"
        }
    }
    private fun substitute(obj: JSONObject, from: String, to: String) {
        obj.keys().forEach { key ->
            when(val value = obj.opt(key)) {
                is JSONObject -> substitute(value, from, to)
                is JSONArray -> for (i in 0 until value.length()) if (value.optString(i) == from) value.put(i, to)
            }
        }
    }
    /** Delete a Mode and remove every inbound Function/nextMode reference. */
    private fun removeModeReferences(json: JSONObject, key: String) {
        val modes = json.getJSONObject("modes")
        modes.remove(key)
        modes.keys().forEach { name ->
            val mode = modes.optJSONObject(name) ?: return@forEach
            if (mode.optString("nextMode") == key) mode.put("nextMode", JSONObject.NULL)
        }
        fun visit(node: JSONObject) {
            node.keys().asSequence().toList().forEach { field ->
                if (field in setOf("thinking", "note", "usage")) return@forEach
                when (val child = node.opt(field)) {
                    is JSONArray -> {
                        val kept = JSONArray()
                        for (i in 0 until child.length()) {
                            val value = child.opt(i)
                            if (value != key) kept.put(value)
                        }
                        node.put(field, kept)
                    }
                    is JSONObject -> if (child.has("modes")) {
                        child.optJSONArray("modes")?.let { choices ->
                            val kept = JSONArray()
                            for (i in 0 until choices.length()) {
                                val value = choices.opt(i)
                                if (value != key) kept.put(value)
                            }
                            child.put("modes", kept)
                        }
                    } else visit(child)
                }
            }
        }
        if (FunctionAvailability.isConfigured(json)) v2Entries(json).forEach { (_,fn) -> ActionTree.removeAnimation(fn.optJSONArray("actions"),key) } else visit(json.getJSONObject("functions"))
    }

    private fun modeRemovalConsequence(path: List<String>): String =
        "该动画引用将不再有可播放的候选"

    private fun deleteMode(key: String) {
        // The configured editor reports affected animation actions directly.
        val after = if(FunctionAvailability.isConfigured(root)) null else JSONObject(root.toString()).also { removeModeReferences(it,key) }
        val imageReady: (String) -> Boolean = { relative ->
            runCatching {
                val file = File(draft, relative).canonicalFile
                file.toPath().startsWith(draft.canonicalFile.toPath()) && file.isFile
            }.getOrDefault(false)
        }
        val risks = if(FunctionAvailability.isConfigured(root)) v2Entries().filter { (_,fn) ->
            v2Actions(fn).filter { it.optString("type")=="animation.set" }.any { action ->
                val modes=jsonStrings(action.optJSONArray("modes"))
                key in modes && modes.filter { it!=key }.none(::playableMode)
            }
        }.map { listOf(it.first) } else RolePackNormalizer.supportedPaths.filter { path ->
            MaterialFunctionSupport.available(root, path, imageReady) &&
                !MaterialFunctionSupport.available(after ?: root, path, imageReady)
        }
        val impact = risks.joinToString("<br>") { path ->
            "<font color='#B3261E'>" +
                android.text.TextUtils.htmlEncode(functionPathName(path)) + "：" +
                android.text.TextUtils.htmlEncode(if(FunctionAvailability.isConfigured(root)) "该功能中的部分动画行为将失去有效动画" else modeRemovalConsequence(path)) + "</font>"
        }
        showConfirmDialog(
            title = "删除动画",
            bodyHtml = "确定删除「" + android.text.TextUtils.htmlEncode(key) + "」？" +
                if (impact.isEmpty()) "" else "<br><br>删除后以下功能中的动画行为将受影响：<br>" + impact,
            positiveText = "删除",
            titleColorRes = R.color.cp_danger
        ) {
            attempt {
                change { json -> removeModeReferences(json, key) }
                modes()
            }
        }
    }
    private fun functionPathName(path: List<String>): String =
        if(path.size==1) v2Name(path[0]) else path.joinToString(" / ")

    // Folder presentation only: keep each page's tree operations and data semantics intact.
    private val folderGlyphWidthDp = 43
    private val folderMinHeightDp = 56
    private val folderHeadingSp = 15f
    private val folderSubtitleSp = 10f

    private fun functionItem(node: LinearLayout, title: String, subtitle: String,
                             level: Int, immediate: Boolean = false, description: String = "",
                             examplePath: List<String>? = null,
                             folderCount: String? = null,
                             folderOpened: Boolean = false, disabledClick: (() -> Unit)? = null,
                             conditionFirst: Boolean = false,
                             platform: String? = null,
                             issues: List<PackDiagnostics.Issue> = emptyList(),
                             click: () -> Unit): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The full editor uses page cards; linked dialogs need visible
            // folder outlines and contrasting option surfaces.
            if (linkedMode) selectionSurface(this, isFolder = folderCount != null)
            else {
                setBackgroundResource(R.drawable.card_bg)
                rippleCard(this)
            }
            setPadding(if (examplePath != null) px(6) else px(12),
                px(if (folderCount != null) 6 else 5), px(8),
                px(if (folderCount != null) 6 else 5))
            isClickable = true
            if (immediate) setOnClickListener { click() }
            else rippleClick(this) { click() }
        }
        if (folderCount != null) {
            card.minimumHeight = px(folderMinHeightDp)
            card.addView(text(if (folderOpened) "▾ 📂" else "▸ 📁", folderHeadingSp).apply {
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(px(folderGlyphWidthDp), -2))
        }
        val names = examplePath?.let(::functionAnimationsAt).orEmpty()
        val validNames = names.filter(::playableMode)
        if (examplePath != null) {
            val isExample = validNames.isEmpty()
            val bitmap = if (isExample) templateRandomFrame(examplePath) else roleRandomFrame(examplePath, validNames)
            val preview = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            preview.addView(ImageView(this).apply {
                if (bitmap != null) setImageBitmap(bitmap)
                else {
                    setImageResource(android.R.drawable.ic_menu_gallery)
                    imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.cp_note))
                    setPadding(px(9), px(9), px(9), px(9))
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
                isClickable = false
                isFocusable = false
            }, LinearLayout.LayoutParams(px(52), px(52)))
            if (isExample && bitmap != null) preview.addView(text("示例效果", 6f).apply {
                setTextColor(getColor(R.color.cp_note))
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(0, 0, 0, 0)
            }, LinearLayout.LayoutParams(-1, -2))
            card.addView(preview, LinearLayout.LayoutParams(px(52), -2).apply {
                rightMargin = px(7)
            })
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun addTitle(row: LinearLayout, size: Float) {
            row.addView(text(title,size).apply { setPadding(0,0,0,0); maxLines=1; ellipsize=TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-2,-2).apply { weight=0f })
            if(issues.isNotEmpty() || platform!=null) {
                (row.getChildAt(0) as? TextView)?.layoutParams=LinearLayout.LayoutParams(-2,-2,1f)
            }
            if(platform!=null)row.addView(v2Text(FunctionSwitches.platforms[platform]?:"未知平台",10f).apply {
                background=studioShape(getColor(R.color.cp_bg),px(4))
                setTextColor(getColor(R.color.cp_title))
                setPadding(px(5),px(2),px(5),px(2))
            },LinearLayout.LayoutParams(-2,-2).apply { leftMargin=px(4) })
            disabledClick?.let { action ->
                row.addView(v2Text("禁用",10f).apply {
                    setTextColor(getColor(R.color.cp_danger))
                    background=android.graphics.drawable.GradientDrawable().apply { setColor(getColor(R.color.cp_danger_soft)); cornerRadius=px(6).toFloat() }
                    setPadding(px(4),px(2),px(4),px(2))
                    setOnClickListener { action() }
                },LinearLayout.LayoutParams(-2,-2).apply { leftMargin=px(5) })
            }
            issueBadge(row,title,issues,click)
        }
        if (folderCount != null) {
            val headingRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
            addTitle(titleRow,folderHeadingSp)
            headingRow.addView(titleRow,LinearLayout.LayoutParams(0,-2,1f))
            headingRow.addView(text(folderCount, folderSubtitleSp).apply {
                setTextColor(getColor(R.color.cp_note))
                gravity = Gravity.END
                setPadding(px(6), 0, 0, 0)
            })
            content.addView(headingRow)
        } else {
            val titleRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
            addTitle(titleRow,if(examplePath!=null) 13f else 15f)
            content.addView(titleRow)
        }
        if (conditionFirst && subtitle.isNotBlank()) content.addView(v2CompactNote(subtitle).apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END })
        if (description.isNotBlank()) content.addView(text(description, if(conditionFirst) 10f else folderSubtitleSp).apply {
            if(conditionFirst) { maxLines=1; ellipsize=TextUtils.TruncateAt.END; includeFontPadding=false }
            setPadding(0, px(if (conditionFirst) 1 else if (folderCount != null) 2 else 3), 0, 0)
            setTextColor(getColor(R.color.cp_note))
        })
        if (examplePath != null) {
            if (validNames.isEmpty()) {
                content.addView(text("无有效动画", 10f).apply {
                    setPadding(0, px(3), 0, 0)
                    setTextColor(getColor(R.color.cp_danger))
                })
            }
            content.addView(linkedModeChains(names, root.getJSONObject("modes"),
                "当前动画：", 10f) { mode ->
                if (linkedMode && linkedReadOnly) linkedReadonlyMode(mode)
                else openModeFromDetail(mode)
            }.apply { setPadding(0, px(3), 0, 0) })
        } else if (!conditionFirst && subtitle.isNotBlank()) {
            content.addView(text(subtitle, 10f).apply {
                setPadding(0, px(3), 0, 0)
                setTextColor(getColor(R.color.cp_note))
            })
        }
        card.addView(content, LinearLayout.LayoutParams(0, -2, 1f))
        if (examplePath != null) {
            card.addView(text("⋮", 23f).apply {
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.cp_title))
                isClickable = true
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(px(38), px(52)))
        }
        node.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = px((level * 12).coerceAtMost(48))
            topMargin = px(4)
            bottomMargin = px(4)
        })
        return card
    }

    private fun displayReady(): Boolean = FunctionAvailability.displayFrames(root).any { frame ->
        val res = frame.optString("res")
        if (RigModes.token(res)) return@any editorRig().ready(res)
        runCatching {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (linkedReadOnly) assets.open("${linkedPack.rootPath}/$res").use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
            else {
                val base = draft.canonicalFile
                val file = java.io.File(base, res).canonicalFile
                if (!file.toPath().startsWith(base.toPath()) || !file.isFile) return@runCatching false
                android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
            }
            opts.outWidth > 0 && opts.outHeight > 0
        }.getOrDefault(false)
    }

    // V2 editor: dialog drafts are JSON only, never runtime instances.
    private val v2Expanded = mutableSetOf<String>()
    private val v2AllGroup = "@all-functions"
    private data class V2FunctionDrag(val group: String, val key: String? = null)

    private fun v2MoveFunctionCard(source: V2FunctionDrag, target: V2FunctionDrag, after: Boolean) {
        if (source == target) return
        if (source.key == null) {
            if (target.key != null || source.group in setOf(v2AllGroup,"未分组") ||
                target.group in setOf(v2AllGroup,"未分组")) return
            val groups = v2Groups().toMutableList()
            if (!groups.remove(source.group) || target.group !in groups) return
            groups.add(groups.indexOf(target.group) + if(after) 1 else 0, source.group)
            change(silent=true) { it.put("functionGroups",v2Array(groups)) }
            return
        }
        val key = source.key
        if(root.optJSONObject("functions")?.has(key)!=true) return
        change(silent=true) { j ->
            val fn = j.getJSONObject("functions").getJSONObject(key)
            val memberships = jsonStrings(fn.optJSONArray("groups")).toMutableList()
            if(source.group != target.group && target.group != v2AllGroup) {
                if(source.group !in setOf(v2AllGroup,"未分组")) memberships.remove(source.group)
                if(target.group=="未分组") {
                    // Removing a real membership preserves all other memberships.
                    // In the all view, there is no single source group to remove.
                    if(source.group==v2AllGroup) memberships.clear()
                } else if(target.group !in memberships) memberships.add(target.group)
                fn.put("groups",v2Array(memberships.distinct()))
            }
            val order = v2Entries(j).map { it.first }.toMutableList()
            order.remove(key)
            val targetKey=target.key
            val index=when {
                targetKey!=null && targetKey in order -> order.indexOf(targetKey)+(if(after) 1 else 0)
                target.group==v2AllGroup -> order.size
                else -> {
                    val members=v2Entries(j).filter { (id, other) ->
                        val gs=jsonStrings(other.optJSONArray("groups"))
                        id!=key && (if(target.group=="未分组") gs.isEmpty() else target.group in gs)
                    }.map { it.first }.toSet()
                    order.indexOfLast { it in members }.let { if(it<0) order.size else it+1 }
                }
            }
            order.add(index.coerceIn(0,order.size),key)
            j.put("functionOrder",v2Array(order))
            if(target.group!=v2AllGroup) v2Expanded.add(target.group)
        }
    }

    private fun attachV2FunctionDrag(view: View, item: V2FunctionDrag) {
        view.setOnLongClickListener {
            if(screen!="functions" || v2Filters.isNotEmpty()) false
            else view.startDragAndDrop(android.content.ClipData.newPlainText("function",item.key ?: item.group),
                View.DragShadowBuilder(view),item,0)
        }
    }

    /** Same long-press, hover expansion and edge scrolling as the image library.
     * A drop changes JSON metadata only; no resource file is moved. */
    private fun installV2FunctionDrag(targets: Map<View,V2FunctionDrag>, expanders: Map<View,()->Unit>) {
        var source: V2FunctionDrag? = null
        var hover: View? = null
        var hoverSince=0L
        var oldForeground: android.graphics.drawable.Drawable? = null
        var pointerX=0f; var pointerY=0f; var inside=false
        fun clearHover() {
            hover?.foreground=oldForeground
            hover=null; oldForeground=null
        }
        fun targetAt(): View? {
            val src=source ?: return null
            val loc=IntArray(2); scroll.getLocationOnScreen(loc)
            val x=loc[0]+pointerX; val y=loc[1]+pointerY
            return targets.entries.firstOrNull { (view,dest) ->
                if(!view.isShown || src==dest ||
                    (src.key==null && (dest.key!=null || dest.group in setOf(v2AllGroup,"未分组")))) false
                else {
                    val rect=android.graphics.Rect()
                    if(!view.getLocalVisibleRect(rect)) false else {
                        val p=IntArray(2); view.getLocationOnScreen(p)
                        rect.offset(p[0],p[1])
                        rect.contains(x.toInt(),y.toInt())
                    }
                }
            }?.key
        }
        fun updateHover() {
            val target=targetAt()
            if(target!==hover) {
                clearHover(); hover=target; hoverSince=android.os.SystemClock.uptimeMillis()
                if(target!=null) {
                    oldForeground=target.foreground
                    target.foreground=android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius=px(12).toFloat(); setColor(0x1833AA66); setStroke(px(2),getColor(R.color.cp_mint_ink))
                    }
                }
            } else if(target!=null && source?.key!=null &&
                android.os.SystemClock.uptimeMillis()-hoverSince>=550) expanders[target]?.invoke()
        }
        val ticker=object:Runnable {
            override fun run() {
                if(source==null || screen!="functions" || !scroll.isAttachedToWindow) { clearHover(); return }
                if(inside) {
                    val edge=px(64)
                    if(pointerY<edge) scroll.scrollBy(0,-px(12))
                    else if(pointerY>scroll.height-edge) scroll.scrollBy(0,px(12))
                    updateHover()
                }
                scroll.postDelayed(this,50)
            }
        }
        scroll.setOnDragListener { _, event ->
            when(event.action) {
                android.view.DragEvent.ACTION_DRAG_STARTED -> {
                    val drag=event.localState as? V2FunctionDrag
                    if(drag==null || screen!="functions" || v2Filters.isNotEmpty()) false else {
                        source=drag; scroll.removeCallbacks(ticker); scroll.post(ticker); true
                    }
                }
                android.view.DragEvent.ACTION_DRAG_ENTERED,android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                    inside=true; pointerX=event.x; pointerY=event.y; updateHover(); true
                }
                android.view.DragEvent.ACTION_DRAG_EXITED -> { inside=false; clearHover(); true }
                android.view.DragEvent.ACTION_DROP -> {
                    pointerX=event.x; pointerY=event.y
                    val view=targetAt(); val dest=targets[view]; val src=source
                    val pos=IntArray(2); scroll.getLocationOnScreen(pos)
                    val loc=IntArray(2); view?.getLocationOnScreen(loc)
                    val after=view!=null && pos[1]+pointerY>=loc[1]+view.height/2f
                    clearHover(); inside=false; source=null; scroll.removeCallbacks(ticker)
                    if(src!=null && dest!=null) {
                        scroll.post { attempt { v2MoveFunctionCard(src,dest,after) } }; true
                    } else false
                }
                android.view.DragEvent.ACTION_DRAG_ENDED -> {
                    source=null; inside=false; clearHover(); scroll.removeCallbacks(ticker); true
                }
                else -> true
            }
        }
    }
    private val v2Filters = linkedSetOf<String>()
    private fun v2Facts(node: JSONObject): List<JSONObject> {
        for (kind in listOf("all","any")) node.optJSONArray(kind)?.let {
            return EngineRegistry.objects(it).flatMap(::v2Facts)
        }
        return listOf(node)
    }
    private fun v2FilterOptions(): Map<String, JSONObject> =
        v2Entries().flatMap { (_,fn) -> fn.optJSONObject("conditions")?.let(::v2Facts).orEmpty() }
            .associateBy { it.toString() }
    private fun v2GroupIds(group: JSONObject): List<String> =
        EngineRegistry.items(group.optJSONArray("functions")).mapNotNull { item ->
            if (item is JSONObject) item.optString("id").takeIf { it.isNotBlank() } else item as? String
        }

    private fun v2RuleRank(group: JSONObject, id: String): Int {
        val item = EngineRegistry.items(group.optJSONArray("functions")).filterIsInstance<JSONObject>().firstOrNull { it.optString("id") == id }
        return if (group.optString("type") == "priority") (v2GroupIds(group).indexOf(id) + 1).coerceAtLeast(1)
            else item?.optInt("priority", 1)?.coerceAtLeast(1) ?: 1
    }
    private fun v2RuleWeight(group: JSONObject, id: String): Double =
        EngineRegistry.items(group.optJSONArray("functions")).filterIsInstance<JSONObject>().firstOrNull { it.optString("id") == id }
            ?.optDouble("weight", 1.0)?.takeIf { it.isFinite() && it > 0 } ?: 1.0
    private fun v2RuleSummary(rule: JSONObject): String {
        val groups = EngineRegistry.objects(rule.optJSONArray("selection")).map { g ->
            val ranked = g.optString("type") in setOf("priority", "ranked")
            val names = v2GroupIds(g).sortedBy { v2RuleRank(g,it) }.map { id ->
                v2Name(id) + if (ranked) " · " + v2RuleRank(g,id) + "级" else ""
            }
            (if (ranked) "优先执行其中一个" else "随机执行其中一个") + "：" + names.joinToString("、")
        }
        val disabled = jsonStrings(rule.optJSONArray("exclude"))
        val order = jsonStrings(rule.optJSONArray("order"))
        val exclusive = jsonStrings(rule.optJSONArray("exclusiveResources")).map(::v2RuleResourceLabel)
        return (groups + listOfNotNull(disabled.takeIf { it.isNotEmpty() }?.let { "此时不执行："+it.joinToString("、",transform=::v2Name) },
            order.takeIf { it.isNotEmpty() }?.let { "执行顺序："+it.joinToString(" → ",transform=::v2Name) },
            exclusive.takeIf { it.isNotEmpty() }?.let { "只执行首个："+it.joinToString("、") })).joinToString("\n").ifBlank { "满足条件的功能均可执行" }
    }
    private fun v2RuleResourceLabel(id: String): String =
        EngineRegistry.Catalog.resourceLabels[id] ?: if (id.startsWith("variable:")) v2ReferenceLabel("self.vars." + id.removePrefix("variable:")) else id
    private data class V2RuleDraft(val id: String, val function: JSONObject, val pending: MutableMap<String, JSONObject?>,
                                   val baseline: Map<String, String>)
    private fun v2RuleFunctions(draft: V2RuleDraft? = null): List<Pair<String,JSONObject>> {
        val entries = v2Entries().toMap().toMutableMap()
        if (draft != null) entries[draft.id] = draft.function
        return entries.entries.sortedBy { it.key }.map { it.key to it.value }
    }
    private fun v2RuleEntries(draft: V2RuleDraft? = null): List<Pair<String,JSONObject>> {
        val entries = v2Entries(field = "rules").toMap().toMutableMap()
        draft?.pending?.forEach { (id, rule) -> if (rule == null) entries.remove(id) else entries[id] = rule }
        return entries.entries.sortedBy { it.key }.map { it.key to it.value }
    }
    private fun v2ExpandedCondition(node:JSONObject):JSONObject = CompoundConditions.expandedCondition(root,node)
    private fun v2SceneMatches(a:JSONObject,b:JSONObject):Boolean = RuleEngine.sceneMatches(v2ExpandedCondition(a),v2ExpandedCondition(b))
    private fun v2SameScene(a:JSONObject,b:JSONObject):Boolean = RuleEngine.sameScene(v2ExpandedCondition(a),v2ExpandedCondition(b))
    private fun v2RuleBranches(node:JSONObject):List<List<JSONObject>>? = RuleEngine.branches(v2ExpandedCondition(node))
    private fun v2ExpandedFunction(fn:JSONObject):JSONObject = CompoundConditions.expandedEntry(root,fn,fn.optString("scope","role"))
    private fun v2CompactRuleFacts(original:JSONObject, missing:List<JSONObject>):List<JSONObject> {
        val compounds=mutableListOf<JSONObject>()
        fun visit(node:JSONObject) {
            if(node.has("compound")) compounds.add(node)
            else if(node.has("not") && CompoundConditions.containsReference(node)) compounds.add(node)
            else for(kind in listOf("all","any")) EngineRegistry.objects(node.optJSONArray(kind)).forEach(::visit)
        }
        visit(original)
        return missing.map { fact ->
            compounds.firstOrNull { ref ->
                v2RuleBranches(ref).orEmpty().flatten().any { RuleEngine.sameScene(it,fact) }
            } ?: fact
        }.distinctBy { it.toString() }
    }
    private fun v2RuleScope(rule: JSONObject): String {
        rule.optString("scope").takeIf { it in setOf("role", "preview", "food") }?.let { return it }
        val ids = EngineRegistry.objects(rule.optJSONArray("selection")).flatMap(::v2GroupIds) +
            jsonStrings(rule.optJSONArray("exclude")) + jsonStrings(rule.optJSONArray("order"))
        return v2Entries().filter { it.first in ids }.map { it.second.optString("scope", "role") }.distinct().singleOrNull() ?: "role"
    }
    private data class V2RelatedFunction(val id: String, val fn: JSONObject, val matched: Boolean, val additions: List<List<JSONObject>>)
    private fun v2RelatedFunctions(scene: JSONObject, scope: String, draft: V2RuleDraft?): List<V2RelatedFunction> =
        v2RuleFunctions(draft).mapNotNull { (id,fn) ->
            if (fn.optString("scope","role") != scope) return@mapNotNull null
            val condition = fn.optJSONObject("conditions") ?: return@mapNotNull null
            val additions = RuleEngine.additions(v2ExpandedCondition(condition), v2ExpandedCondition(scene), forDispatch = true)
            if (additions.isEmpty()) return@mapNotNull null
            val matched = additions.any { it.isEmpty() } && v2SceneMatches(condition, scene)
            V2RelatedFunction(id,fn,matched,additions.map { v2CompactRuleFacts(condition,it) })
        }
    private fun v2RuleProbability(fn: JSONObject): String {
        val value = fn.opt("probability") ?: 1.0
        if (value is Number) {
            val percent = value.toDouble() * 100
            return if (percent == 100.0) "" else "触发概率：" + v2FormulaDisplay(percent) + "%"
        }
        return "触发概率：" + v2DisplayValue(value)
    }
    private fun v2RuleActionText(fn: JSONObject): String {
        fun summarize(a: JSONObject, depth: Int = 0): String {
            if(ActionTree.isGroup(a)) {
                val children=ActionTree.children(a)
                return ActionTree.label(a.optString("type"))+"（"+if(depth>=2) "${children.size} 项行为）"
                    else v2CompactList(children.map { summarize(it,depth+1) },2)+"）"
            }
            val value = v2FormulaDisplay(a.opt("value"))
            return when (a.optString("type")) {
                "animation.set" -> "动画：" + v2ActionSummary(a)
                "thinking.set" -> "碎碎念：" + if (a.optString("policy", "cycle") == "off") "不播放" else v2ActionSummary(a)
                "variable.set" -> v2ActionSummary(a)
                "variable.clear" -> "清除变量：" + v2ActionSummary(a)
                "size.set" -> "大小 = $value"
                "size.add" -> "大小 + $value"
                "size.subtract" -> "大小 − $value"
                "size.multiply" -> "大小 × $value"
                "size.reset" -> "恢复默认大小"
                "facing.set" -> when (a.optString("direction")) {
                    "left" -> "朝左"
                    "right" -> "朝右"
                    else -> "设置朝向"
                }
                "facing.randomize" -> "随机朝向"
                "facing.reverse" -> "反转朝向"
                "vibration.play" -> "振动 " + v2FormulaDisplay(a.opt("duration") ?: 30) + "ms"
                else -> v2ActionLabel(a) + v2ActionSummary(a).takeIf { it.isNotBlank() }?.let { "：" + it }.orEmpty()
            }
        }
        val summaries=EngineRegistry.objects(fn.optJSONArray("actions")).map { summarize(it) }
        return (summaries.take(3).joinToString("；") +
            if (summaries.size > 3) "；共 ${summaries.size} 项行为" else "").ifBlank { "未配置行为" }
    }

    private fun v2VariableUses(key: String, system: Boolean = false): List<Triple<String,String,String>> {
        val ref=if(system) key else "self.vars.$key"
        fun read(value: Any?): Boolean = when(value) {
            is String -> value == "[$ref]" || value.contains("[$ref.") || value.contains("[$ref]")
            is JSONObject -> value.keys().asSequence().any { read(value.opt(it)) }
            is JSONArray -> EngineRegistry.items(value).any(::read)
            else -> false
        }
        fun write(value: Any?): Boolean = when(value) {
            is JSONObject -> (!system && (value.optString("saveAs")==key || value.optJSONObject("capture")?.let { cap -> cap.keys().asSequence().any { cap.optString(it)==key } } == true ||
                (value.optString("type") in setOf("variable.set","variable.clear") && value.optString("variable").removePrefix("self.vars.")==key))) ||
                value.keys().asSequence().any { write(value.opt(it)) }
            is JSONArray -> EngineRegistry.items(value).any(::write)
            else -> false
        }
        return buildList {
            v2Entries().forEach { (id,fn) ->
                val uses=mutableListOf<String>()
                val expanded=v2ExpandedFunction(fn)
                if(read(expanded.opt("conditions"))) uses.add("条件读取")
                if(write(expanded.opt("conditions"))) uses.add("条件赋值")
                if(read(fn.opt("probability"))) uses.add("触发概率")
                if(read(expanded.opt("continuation"))) uses.add("持续动画条件")
                if(write(expanded.opt("continuation"))) uses.add("持续条件保存")
                ActionTree.nodes(expanded.optJSONArray("actions")).forEach { a ->
                    if(read(a)) uses.add("读取（"+v2ActionLabel(a)+"）")
                    if(write(a)) uses.add("修改（"+v2ActionLabel(a)+"）")
                }
                if(uses.isNotEmpty()) add(Triple("functions",id,uses.distinct().joinToString(" · ")))
            }
            v2Entries(field="rules").forEach { (id,r) -> if(r.optJSONObject("conditions")?.let { read(v2ExpandedCondition(it)) }==true) add(Triple("rules",id,"规则条件读取")) }
            v2Entries(field=CompoundConditions.FIELD).forEach { (id,d) ->
                val body=d.optJSONObject("conditions") ?: return@forEach
                val expanded=v2ExpandedCondition(body)
                if(read(body) || write(body) || read(expanded) || write(expanded)) add(Triple(CompoundConditions.FIELD,id,"复合条件"))
            }
        }
    }
    private fun v2Entries(json: JSONObject = root, field: String = "functions"): List<Pair<String, JSONObject>> {
        val obj = json.optJSONObject(field) ?: return emptyList()
        val keys = obj.keys().asSequence().toList()
        // Display order is not a condition-combination rule or runtime priority.
        val ordered = if (field=="functions") (jsonStrings(json.optJSONArray("functionOrder")) + keys).distinct() else keys
        return ordered.mapNotNull { key -> obj.optJSONObject(key)?.let { key to it } }
    }
    private fun v2Id(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(12)
    private fun v2Actions(fn: JSONObject) = ActionTree.leaves(fn.optJSONArray("actions"))
    private fun v2Name(key: String) = root.optJSONObject("functions")?.optJSONObject(key)?.optString("name", key) ?: key
    private fun v2Array(values: Iterable<Any?>) = JSONArray().apply { values.forEach { put(it) } }
    private fun v2Text(value: String, size: Float = 13f): TextView = text(value, size).apply {
        includeFontPadding = false
        setPadding(0, 0, 0, 0)
        setLineSpacing(px(1).toFloat(), 1f)
    }
    private fun v2Note(value: String): TextView = v2Text(value, 12f).apply { setTextColor(getColor(R.color.cp_note)) }
    private var diagnosticRoot: JSONObject?=null
    private var diagnosticCache: PackDiagnostics?=null
    private val diagnosticImages=mutableMapOf<String,String>()
    private fun diagnostics():PackDiagnostics {
        if(diagnosticRoot !== root || diagnosticCache==null) {
            diagnosticRoot=root
            diagnosticCache=PackDiagnostics(root) { res ->
                if (RigModes.token(res)) return@PackDiagnostics if (editorRig().ready(res)) null else "骨骼模型或姿势无法读取"
                diagnosticImages.getOrPut(res) {
                    (if(linkedReadOnly) PackDiagnostics.imageProblem(this,linkedPack.rootPath,RoleSource.ASSETS,res)
                    else PackDiagnostics.imageProblem(this,id,RoleSource.FILES,res)).orEmpty()
                }.takeIf { it.isNotEmpty() }
            }
        }
        return diagnosticCache!!
    }
    private fun issueBadge(row:LinearLayout,title:String,issues:List<PackDiagnostics.Issue>,edit:(()->Unit)?=null) {
        if(issues.isEmpty()) return
        row.addView(PackDiagnostics.badge(this,issues,title,edit),LinearLayout.LayoutParams(-2,-2).apply { leftMargin=px(5) })
    }
    private fun issueTitle(body:LinearLayout,title:String,issues:List<PackDiagnostics.Issue>) {
        if(issues.isEmpty() || body.childCount==0) return
        val old=body.getChildAt(0)
        if(old is LinearLayout) {
            issueBadge(old,title,issues)
            (old.getChildAt(0) as? TextView)?.apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END; layoutParams=LinearLayout.LayoutParams(-2,-2,1f) }
            return
        }
        body.removeViewAt(0)
        val heading=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; orientation=LinearLayout.HORIZONTAL }
        (old as? TextView)?.apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END }
        heading.addView(old,LinearLayout.LayoutParams(-2,-2,1f))
        issueBadge(heading,title,issues)
        body.addView(heading,0,LinearLayout.LayoutParams(-1,-2))
    }
    private fun v2CompactNote(value: String): TextView = v2Text(value,10f).apply {
        setTextColor(getColor(R.color.cp_note))
    }

    // Function editor only: compact, independently clickable help/add/menu and
    // one body click target for both title and summary.
    private fun v2TreeHeader(title: String, count: String, summary: String,
                             expanded: Boolean, titleSize: Float,
                             help: String? = null, trailing: String = "⋮",
                             trailingDescription: String = "更多操作",
                             trailingClick: (() -> Unit)? = null,
                             issues: List<PackDiagnostics.Issue> = emptyList(),
                             toggle: () -> Unit): LinearLayout {
        val row=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            setPadding(px(6),0,px(2),0)
            if (expanded) setBackgroundResource(R.drawable.cp_soft)
            contentDescription = title + if (expanded) "，已展开" else "，已收起"
            setOnClickListener { toggle() }
        }
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(0,px(3),0,px(3))
            setOnClickListener { toggle() }
        }
        val heading=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            addView(v2Text(if(expanded) "▾" else "▸",13f).apply {
                gravity=Gravity.CENTER_VERTICAL
                setTextColor(getColor(R.color.cp_note))
            },LinearLayout.LayoutParams(px(14),-2))
            addView(v2Text(title,titleSize).apply { if (expanded) setTextColor(getColor(R.color.cp_accent)); maxLines=1; ellipsize=TextUtils.TruncateAt.END },LinearLayout.LayoutParams(-2,-2))
            if(help!=null) addView(v2HelpIcon(title,help),LinearLayout.LayoutParams(px(26),px(28)))
            addView(v2CompactNote(count).apply { maxLines=1 },LinearLayout.LayoutParams(-2,-2).apply {
                leftMargin=px(if(help!=null) 2 else 5)
            })
            issueBadge(this,title,issues)
            if(issues.isNotEmpty()) (getChildAt(1) as? TextView)?.layoutParams=LinearLayout.LayoutParams(-2,-2,1f)
        }
        body.addView(heading,LinearLayout.LayoutParams(-1,-2))
        if(summary.isNotBlank()) body.addView(v2CompactNote(summary).apply {
            maxLines=2; ellipsize=TextUtils.TruncateAt.END
        },LinearLayout.LayoutParams(-1,-2).apply { leftMargin=px(14); topMargin=px(1) })
        row.addView(body,LinearLayout.LayoutParams(0,-2,1f))
        row.addView(v2Text(trailing,if(trailing=="⋮" || trailing=="›") 21f else 13f).apply {
            gravity=Gravity.CENTER
            setTextColor(getColor(R.color.cp_note))
            contentDescription=trailingDescription
            setOnClickListener { (trailingClick ?: toggle)() }
        },LinearLayout.LayoutParams(px(if(trailing.startsWith("＋")) 64 else 36),px(44)))
        return row
    }

    private fun v2TreeAdd(label: String, click: () -> Unit): TextView = v2Text(label,13f).apply {
        gravity=Gravity.CENTER_VERTICAL
        setTextColor(getColor(R.color.cp_note))
        minimumHeight=px(36)
        setPadding(px(4),0,px(4),0)
        setOnClickListener { click() }
    }

    // Keep the existing random animation / chain / frame sampler; the pool
    // is the current draft action's pool, not the entire function.
    private fun v2FunctionActionPreview(modes: List<String>, bitmap: android.graphics.Bitmap?, click: () -> Unit): ImageView =
        ImageView(this).apply {
            if(bitmap!=null) setImageBitmap(bitmap) else {
                setImageResource(android.R.drawable.ic_menu_gallery)
                imageTintList=android.content.res.ColorStateList.valueOf(getColor(R.color.cp_note))
                setPadding(px(8),px(8),px(8),px(8))
            }
            scaleType=ImageView.ScaleType.FIT_CENTER
            contentDescription=if(modes.isEmpty()) "设置动画" else "动画预览，编辑动画行为"
            setOnClickListener { click() }
        }
    private fun v2Section(): LinearLayout = dialogSection().apply { setPadding(px(8), px(6), px(8), px(6)) }
    private fun v2AddSection(parent: LinearLayout, child: View) {
        parent.addView(child, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
    }
    private fun v2Header(title: String, info: String, click: (() -> Unit)? = null): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(36)
            setPadding(px(2), px(3), px(2), px(3))
            addView(v2Text(title, 14f), LinearLayout.LayoutParams(0, -2, 1f))
            if (info.isNotBlank() || click != null) addView(v2Note(info + if (click != null) "  ›" else "").apply {
                gravity = Gravity.END
                maxWidth = (resources.displayMetrics.widthPixels * 0.40f).toInt()
                setPadding(px(4), 0, 0, 0)
            }, LinearLayout.LayoutParams(-2, -2))
            if (click != null) { rippleCard(this); rippleClick(this) { click() } }
        }
    private fun v2ShortDivider(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(getColor(R.color.cp_divider)) },
            LinearLayout.LayoutParams(-1, px(1).coerceAtLeast(1)).apply {
                leftMargin = px(6); rightMargin = px(6); topMargin = px(4); bottomMargin = px(4)
            })
    }
    private fun v2SwitchRow(title: String, note: String, control: Switch): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(40)
        val labels = LinearLayout(this@RolePackEditorActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(v2Text(title, 14f))
            if (note.isNotBlank()) addView(v2Note(note), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2) })
        }
        addView(labels, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = px(8) })
        control.text = ""
        control.contentDescription = title
        addView(control, LinearLayout.LayoutParams(-2, -2))
        labels.setOnClickListener { control.isChecked = !control.isChecked }
    }

    private fun v2Select(form: LinearLayout, title: String, values: List<String>, labels: List<String>, current: String): () -> String {
        val row = detailListRow()
        row.addView(v2Text(title, 13f), LinearLayout.LayoutParams(0, -2, 1f))
        if (values.isEmpty()) {
            row.addView(v2Text("暂无可选项",12f).apply { setTextColor(getColor(R.color.cp_note)) }, LinearLayout.LayoutParams(0,-2,1f))
            form.addView(row)
            return { current }
        }
        val spinner = Spinner(this)
        SettingsSpinnerBinder.bind(spinner, labels, values.indexOf(current).coerceAtLeast(0)) { }
        row.addView(spinner, LinearLayout.LayoutParams(0, px(38), 1f))
        form.addView(row)
        return { values.getOrNull(spinner.selectedItemPosition) ?: current }
    }
    private fun v2VariableName(raw: String): String {
        val key = raw.removeSurrounding("[", "]").removePrefix("self.vars.").substringBefore('.')
        return root.optJSONObject("variables")?.optJSONObject(key)?.optString("name")
            ?.takeIf { it.isNotBlank() } ?: "未定义变量"
    }
    private fun v2ReferenceLabel(raw: String): String {
        val ref = raw.removeSurrounding("[", "]")
        val id = if (root.optJSONObject("variables")?.has(ref.substringBefore('.')) == true) "self.vars.$ref" else ref
        val catalog = EngineRegistry.Catalog
        // Custom variables must be resolved before object properties: the catalog
        // also contains the generic object "self", which otherwise matches self.vars.*.
        if (id.startsWith("self.vars.")) {
            val key = id.removePrefix("self.vars.").substringBefore('.')
            val name = v2VariableName(key)
            val property = id.removePrefix("self.vars.$key").removePrefix(".")
            return if (property.isEmpty()) "[$name]" else "[$name]的${v2FoodPropertyLabel(property)}"
        }
        catalog.variableDefinitions[id]?.let { return "[_${catalog.variableName(it)}]" }
        if (id.startsWith("event.")) return if (id == "event.role") "本次互动角色" else "事件参数：" + catalog.parameterLabel(id.removePrefix("event."))
        catalog.variableDefinitions.values.filter { it.type=="object" && id.startsWith(it.id+".") }.maxByOrNull { it.id.length }?.let {
            return "[_${catalog.variableName(it)}]的${v2FoodPropertyLabel(id.removePrefix(it.id+"."))}"
        }
        if (id == "food") return "查询到的食物"
        if (id == "role") return "查询到的角色"
        val property = id.substringAfter('.', "")
        if (catalog.objectProperties.any { it.id == property }) return (if (id.startsWith("role")) "角色的" else "食物的") + v2FoodPropertyLabel(property)
        return "未找到的变量"
    }

    private fun v2ReferenceValueLabel(raw:String):String {
        val id=raw.removeSurrounding("[","]")
        val unit=EngineRegistry.Catalog.variableUnit(id)
        return v2ReferenceLabel(id)+if(EngineRegistry.Catalog.unitAlternatives(id).size>1) " ($unit)" else if(v2DisplayFactor(id)!=1.0) " (比例)" else ""
    }
    private fun v2FoodPropertyLabel(id: String): String = when (id) {
        "object" -> "对象"; "held" -> "手持状态"; "distance" -> "距离"
        "routeDistance" -> "沿墙距离"; "inActivityRange" -> "位于活动范围"
        "distancePx" -> "距离"; "alpha" -> "透明度"; "viewHeight" -> "显示高度"; "viewWidth" -> "显示宽度"
        "vx" -> "横向速度"; "vy" -> "纵向速度"; "facing" -> "朝向"; "x" -> "横向位置"; "y" -> "纵向位置"
        else -> EngineRegistry.Catalog.parameterLabel(id)
    }

    private fun v2DisplayValue(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "无"
        is Boolean -> if (value) "是" else "否"
        is JSONObject -> when {
            value.optBoolean("initial") -> "恢复初始值"
            value.has("objectTarget") -> value.optJSONObject("objectTarget")?.let { target ->
                val kind=if(target.optString("source")=="food") "食物" else "角色"
                when(target.optString("match")) { "name" -> "$kind「${target.optString("value")}」"; "pack" -> "素材包「${target.optString("value")}」的角色"; else -> "最近的$kind" }
            } ?: "未设置对象"
            value.has("calc") || value.has("expression") -> v2FormulaDisplay(value)
            value.has("random") -> value.optJSONObject("random")?.let { range ->
                (if (range.optBoolean("integer")) "随机整数" else "随机数") + "（" + v2DisplayValue(range.opt("min")) + "～" + v2DisplayValue(range.opt("max")) + "）"
            } ?: "无效随机范围"
            else -> v2DisplayValue(value.optString("expression", value.toString()))
        }
        is String -> {
            // Older material may use an unwrapped reference in a display summary.
            if (value.startsWith("self.vars.") || root.optJSONObject("variables")?.has(value) == true)
                v2ReferenceLabel(value)
            else Regex("\\[([^\\]]+)\\]").replace(value) { match ->
                val ref = match.groupValues[1]
                if (ref.startsWith("self.") || ref.startsWith("event.") ||
                    root.optJSONObject("variables")?.has(ref.substringBefore('.')) == true ||
                    ref.substringBefore('.') in setOf("role","food","candidate","roleCandidate"))
                    v2ReferenceValueLabel(ref) else match.value
            }
        }
        else -> value.toString()
    }

    /** Card body edits directly; secondary operations have a separate hit target. */
    private fun v2EditRow(title: String, summary: String = "", edit: () -> Unit, menu: (() -> Unit)? = null): LinearLayout {
        val row = detailListRow().apply {
            selectionSurface(this)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(5) }
            setPadding(px(8), 0, px(4), 0)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(3), px(5), px(3), px(5))
            addView(v2Text(title, 13f))
            if (summary.isNotBlank()) addView(v2Note(summary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2) })
            rippleClick(this) { edit() }
        }
        row.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(v2Text(if (menu == null) "›" else "⋮", 22f).apply {
            gravity = Gravity.CENTER
            contentDescription = if (menu == null) "编辑" else "更多操作"
            setOnClickListener { (menu ?: edit)() }
        }, LinearLayout.LayoutParams(px(36), px(40)))
        return row
    }

    private val v2PreviewSources = linkedMapOf("standby" to "普通", "static_pool" to "静止", "summoned" to "已召唤")
    private fun v2PreviewSourceLabel(value: String): String = when (value) {
        "preview" -> "旧版预览"
        else -> v2PreviewSources[value] ?: value
    }

    private fun v2ConditionLabel(node: JSONObject): String {
        if(node.has("compound")) return CompoundConditions.definition(root,node.optString("compound"))?.optString("name") ?: "未定义的复合条件 · "+node.optString("compound")
        node.optJSONObject("signal")?.let { signal ->
            val saved = signal.optJSONObject("capture")?.let { cap -> cap.keys().asSequence().map { field ->
                EngineRegistry.Catalog.parameterLabel(field) + " → " + v2ReferenceLabel("self.vars."+cap.optString(field))
            }.joinToString("、") }.orEmpty()
            return signalLabel(signal) + if(saved.isBlank()) "" else " · 保存 $saved"
        }
        node.optJSONObject("timeRange")?.let { return "当前时间 · " + formatMinute(it.optInt("start")) + " ～ " + formatMinute(it.optInt("end")) }
        node.optJSONObject("timerState")?.let { return "倒计时「" + it.optString("name") + "」" + (if(it.optString("field")=="state") " · " + (mapOf("running" to "运行中","paused" to "已暂停","stopped" to "已停止","ended" to "已结束")[it.optString("value")] ?: it.optString("value")) else "剩余 " + it.optString("op") + " " + it.optString("value") + " 秒") }
        node.optJSONObject("proximity")?.let { p ->
            val mode = when(p.optString("mode")) { "leave" -> "离开范围"; "inside" -> "处于范围内"; else -> "进入范围" }
            val target = when(p.optString("targetType","any")) { "name" -> "角色「"+p.optString("target")+"」"; "pack" -> "素材包「"+p.optString("target")+"」"; "object" -> v2DisplayValue(p.opt("target")); else -> "任意角色" }
            val save = p.optString("saveAs")
            return "$target · $mode · ${v2FormulaDisplay(p.opt("distance"))} ${p.optString("unit","rw")}" + if(save.isBlank()) "" else " · 保存至 ${v2ReferenceLabel("self.vars.$save")}"
        }
        val event = node.optString("event")
        if (event.isNotBlank()) return if (event == "input.doubleTap") "双击角色" else EngineRegistry.Catalog.eventDefinitions[event]?.name ?: event
        node.optJSONArray("compare")?.let { a ->
            val raw = a.optString(0).removeSurrounding("[", "]")
            val label = v2ReferenceLabel(raw)
            if(raw=="self.appPackage" && a.optString(1)=="==" && a.opt(2) is String && !a.optString(2).startsWith("[")) return "当前处于 " + appLabel(a.optString(2))
            if(a.isNull(2) && a.optString(1) in setOf("==","!=")) return "$label"+if(a.optString(1)=="!=") " 存在" else " 不存在"
            val value = when (val rawValue=a.opt(2)) {
                is Boolean -> EngineRegistry.Catalog.booleanValueLabel(raw, rawValue)
                else -> v2ComparisonOptions(raw).firstOrNull { (v,_) -> v.toString()==rawValue.toString() || (v is Number && rawValue is Number && v.toDouble()==rawValue.toDouble()) }?.second
                    ?: if(raw=="self.previewStyle" || raw=="self.previewSource") v2PreviewSourceLabel(rawValue.toString()) else if(rawValue is Number) v2FormulaDisplay(rawValue.toDouble()*v2DisplayFactor(raw)) else v2DisplayValue(rawValue)
            }
            val op=when(a.optString(1)) { "=="->"="; "!="->"≠"; ">="->"≥"; "<="->"≤"; else->a.optString(1) }
            if (a.opt(2) is Boolean && a.optString(1) in listOf("==", "!=")) {
                val positive = (a.optBoolean(2) == (a.optString(1) == "=="))
                return "$label = ${EngineRegistry.Catalog.booleanValueLabel(raw, positive)}"
            }
            val unit = if (a.opt(2) is Number && v2ComparisonOptions(raw).isEmpty()) (if(v2DisplayFactor(raw)!=1.0) "%" else EngineRegistry.Catalog.variableUnit(raw)).let { if(it.isBlank()) "" else " $it" } else ""
            return "$label $op $value$unit"
        }
        node.optJSONObject("query")?.let {
            val selector = if (it.optString("select") == "nearest") "最近" else "沿墙最近"
            val save=it.optString("saveAs")
            if(it.optBoolean("simple")) {
                val filters=EngineRegistry.objects(it.optJSONObject("where")?.optJSONArray("all")).mapNotNull { f -> f.optJSONArray("compare") }
                val name=filters.firstOrNull { f -> f.optString(0)=="[candidate.name]" }?.opt(2)?.toString() ?: "任意食物"
                val distance=filters.firstOrNull { f -> f.optString(0)=="[candidate.distancePx]" }?.opt(2)
                return "存在食物 · $name"+(distance?.let { d -> " · ≤ $d px" } ?: "")+
                    (if(filters.any { f -> f.optString(0)=="[candidate.inActivityRange]" }) " · 活动范围内" else "")+
                    (if(filters.any { f -> f.optString(0)=="[candidate.held]" }) " · 手持" else "")+
                    (if(save.isBlank()) "" else " · $selector · 保存至 "+v2ReferenceLabel("self.vars.$save"))
            }
            val filter = it.optJSONObject("where")?.let(::v2ConditionLabel).orEmpty()
            return (if (it.optString("source") == "role") "附近角色" else "存在食物") + (if(save.isBlank() && it.optString("output").isBlank()) "" else " · $selector") + (if (filter.isBlank()) "" else "（$filter）") + (if(save.isBlank()) "" else " · 保存至 "+v2ReferenceLabel("self.vars.$save"))
        }
        node.optJSONObject("not")?.let { return "非（${v2ConditionLabel(it)}）" }
        for (key in listOf("all", "any")) node.optJSONArray(key)?.let {
            return EngineRegistry.objects(it).joinToString(if (key == "all") " 且 " else " 或 ") { child ->
                val label = v2ConditionLabel(child)
                if (child.has(if (key == "all") "any" else "all")) "（$label）" else label
            }.ifBlank { if(key=="all") "无额外条件" else "无可满足条件" }
        }
        return "未定义条件"
    }
    private fun v2ActionLabel(a: JSONObject): String = when {
        ActionTree.isGroup(a) -> ActionTree.label(a.optString("type"))
        a.optString("type")=="config.set" && a.optString("setting")=="alpha" -> "修改透明度"
        a.optString("type").startsWith("size.") -> "修改大小"
        a.optString("type").startsWith("facing.") && a.optString("type")!="facing.food" -> "修改朝向"
        a.optString("type").startsWith("timer.") -> "管理倒计时"
        a.optString("type")=="physics.leapTo" -> "飞跃"
        else -> EngineRegistry.Catalog.actionDefinitions[a.optString("type")]?.name ?: a.optString("type")
    }
    private fun v2Groups(): List<String> = (jsonStrings(root.optJSONArray("functionGroups")) +
        v2Entries().flatMap { jsonStrings(it.second.optJSONArray("groups")) }).distinct()
    private fun v2ToggleFunction(key:String) {
        val fn=root.optJSONObject("functions")?.optJSONObject(key) ?: return
        val enable=!FunctionSwitches.ownEnabled(fn)
        val verb=if(enable) "启用" else "禁用"
        showConfirmDialog(title=verb+"功能",bodyHtml="确认"+verb+"该功能？",positiveText=verb) {
            change { j -> j.getJSONObject("functions").getJSONObject(key).put("enabled",enable) }
        }
    }
    private fun v2ToggleGroup(group:String) {
        val enable=group in FunctionSwitches.disabledGroups(root)
        val verb=if(enable) "启用" else "禁用"
        showConfirmDialog(title=verb+"功能组",bodyHtml="确认"+verb+"该功能组？",positiveText=verb) {
            change { j ->
                val disabled=FunctionSwitches.disabledGroups(j).toMutableSet()
                if(enable) disabled.remove(group) else disabled.add(group)
                j.put("disabledFunctionGroups",v2Array(disabled))
            }
        }
    }
    private fun v2GroupMenu(anchor: View, group: String) {
        UnifiedOptionMenu.show(anchor,listOf("重命名分组",if(group in FunctionSwitches.disabledGroups(root)) "启用" else "禁用","删除分组"),setOf("删除分组")) { choice ->
            when(choice) {
                "重命名分组" -> editor("重命名分组",compact=true) { form ->
                    val input=entry(form,"分组名称",group)
                    ({ val name=input.text.toString().trim()
                        require(name.isNotBlank() && name !in setOf("未分组","全部") && (name==group || name !in v2Groups())) { "分组名称无效或已存在" }
                        v2Expanded.remove(group); v2Expanded.add(name)
                        change { j ->
                            j.put("functionGroups",v2Array(v2Groups().map { if(it==group) name else it }.distinct()))
                            j.put("disabledFunctionGroups",v2Array(FunctionSwitches.disabledGroups(j).map { if(it==group) name else it }.distinct()))
                            v2Entries(j).forEach { (_,fn) -> fn.put("groups",v2Array(jsonStrings(fn.optJSONArray("groups")).map { if(it==group) name else it }.distinct())) }
                        }
                    })
                }
                "删除分组" -> showConfirmDialog(title="删除分组",bodyHtml="仅删除分组，保留其中的全部功能。",positiveText="删除") {
                    v2Expanded.remove(group)
                    change { j ->
                        j.put("functionGroups",v2Array(v2Groups().filter { it!=group }))
                        j.put("disabledFunctionGroups",v2Array(FunctionSwitches.disabledGroups(j).filter { it!=group }))
                        v2Entries(j).forEach { (_,fn) -> fn.put("groups",v2Array(jsonStrings(fn.optJSONArray("groups")).filter { it!=group })) }
                    }
                }
                "启用","禁用" -> v2ToggleGroup(group)
            }
        }
    }
    private fun v2ChooseGroups(initial: List<String>, done: (List<String>) -> Unit) {
        editor("选择功能分组",compact=true) { form ->
            val selected=initial.toMutableSet()
            v2Groups().forEach { group ->
                form.addView(CheckBox(this).apply { text=group; isChecked=group in selected
                    setOnCheckedChangeListener { _,checked -> if(checked) selected.add(group) else selected.remove(group) }
                })
            }
            ({ done(selected.toList()) })
        }
    }
    private fun v2CompactList(items: List<String>, limit: Int = 3): String =
        items.take(limit).joinToString("、") + if (items.size > limit) " 等 ${items.size} 项" else ""

    private fun v2FunctionSummary(fn: JSONObject): String {
        val actions = v2Actions(fn)
        val animations = actions.filter { it.optString("type") == "animation.set" }
        val thinking = actions.filter { it.optString("type") == "thinking.set" }
        val others = actions.filter { it.optString("type") !in setOf("animation.set", "thinking.set") }
        return listOfNotNull(
            animations.takeIf { it.isNotEmpty() }?.let { "动画 ${it.sumOf { a -> jsonStrings(a.optJSONArray("modes")).size }} 项" },
            thinking.takeIf { it.isNotEmpty() }?.let { if (it.all { a -> a.optString("policy") == "off" }) "不播放碎碎念" else "碎碎念 ${it.sumOf { a -> thinkingPoolJson(a).size }} 条" },
            others.takeIf { it.isNotEmpty() }?.let { v2CompactList(it.map(::v2ActionLabel).distinct(), 2) }
        ).joinToString("、").ifBlank { "未配置行为" }
    }

    private fun v2ConditionSummary(node: JSONObject): String {
        if (node.has("any")) return "任一条件组合（${EngineRegistry.objects(node.optJSONArray("any")).size} 组）"
        val facts = if (node.has("all")) EngineRegistry.objects(node.optJSONArray("all")) else listOf(node)
        return v2CompactList(facts.map(::v2ConditionLabel), 2).ifBlank { "无额外条件" }
    }

    private fun v2ActionSummary(a: JSONObject): String = when(a.optString("type")) {
        in ActionTree.kinds -> "${ActionTree.children(a).size} 项行为"
        "config.set" -> {
            val setting=a.optString("setting")
            val op=a.optString("operation","set")
            val raw=a.opt("value")
            val id="self.config.$setting"
            val factor=if(op=="multiply") 1.0 else v2DisplayFactor(id)
            val value=when(raw) {
                is Boolean -> if(raw) "开" else "关"
                is Number -> v2FormulaDisplay(raw.toDouble()*factor)+if(op=="multiply") " 倍" else if(factor!=1.0) "%" else EngineRegistry.Catalog.variableUnit(id).let { if(it.isBlank()) "" else " $it" }
                else -> v2DisplayValue(raw)
            }
            (RoleSettingCapabilities.entries[setting]?.label ?: setting)+" · "+when(op) {
                "reset"->"恢复默认"; "toggle"->"反转"; "add"->"增加 $value"; "subtract"->"减少 $value"; "multiply"->"乘以 $value"; else->"设置为 $value"
            }
        }
        "variable.set" -> {
            val name = v2ReferenceLabel("self.vars." + a.optString("variable").removePrefix("self.vars."))
            val value = v2DisplayValue(a.opt("value"))
            when (a.optString("operation", "set")) {
                "add" -> "$name 增加 $value"; "subtract" -> "$name 减少 $value"; "multiply" -> "$name 乘以 $value"; "divide" -> "$name 除以 $value"
                "toggle" -> "反转$name"; "reset" -> "$name 恢复初始值"; else -> "$name 设置为 $value"
            }
        }
        "variable.clear" -> v2ReferenceLabel("self.vars." + a.optString("variable").removePrefix("self.vars."))
        "size.set" -> "设置为 "+v2DisplayValue(a.opt("value"))
        "size.add" -> "增加 "+v2DisplayValue(a.opt("value"))
        "size.subtract" -> "减少 "+v2DisplayValue(a.opt("value"))
        "size.multiply" -> "按 "+v2DisplayValue(a.opt("value"))+" 倍缩放"
        "size.reset" -> "恢复默认大小"
        "facing.set" -> if(a.optString("direction")=="left") "朝左" else "朝右"
        "facing.reverse" -> "反转朝向"
        "facing.randomize" -> "随机朝向"
        "facing.target" -> "朝向 "+v2DisplayValue(a.opt("target"))
        "timer.start" -> "开始 "+a.optString("timer")+" · "+v2DisplayValue(a.opt("seconds"))+" s"
        "timer.pause" -> "暂停 "+a.optString("timer")
        "timer.resume" -> "恢复 "+a.optString("timer")
        "timer.stop" -> "停止 "+a.optString("timer")
        "physics.leap" -> if(a.optString("target")=="randomOtherWall") "随机其他边缘" else edgeName(a.optString("target"))
        "physics.leapTo" -> "飞向 "+v2DisplayValue(a.opt("target"))
        "movement.position","movement.approach","movement.retreat" -> {
            val target=if(a.optString("type")=="movement.position") listOf("xRatio","yRatio").map { k ->
                val value=a.opt(k); if(value is Number) v2FormulaDisplay(value.toDouble()*100)+"%" else v2DisplayValue(value)
            }.joinToString("，") else v2DisplayValue(a.opt("target"))
            val distance=if(a.has("distance")) " · 间距 "+v2DisplayValue(a.opt("distance"))+" "+a.optString("distanceUnit","rw") else ""
            target+distance+" · 速度 "+v2DisplayValue(a.opt("speed"))+" "+a.optString("speedUnit","rw/s")
        }
        "animation.set" -> v2CompactList(jsonStrings(a.optJSONArray("modes"))).ifBlank { "未选择动画" }
        "thinking.set" -> if (a.optString("policy", "cycle") == "off") "不播放碎碎念" else
            (if (a.optString("policy") == "hold") "持续" else "轮播") + "（${thinkingPoolJson(a).size} 条）"
        else -> EngineRegistry.Catalog.actionDefinitions[a.optString("type")]?.parameters.orEmpty().mapNotNull { p ->
            if(a.has(p.id)) {
                val raw=a.opt(p.id)
                val value=if(p.type=="edge" && raw is Number) {
                    if(a.optString("type")=="physics.attach" && raw.toInt()==-1) "最近可吸附边"
                    else listOf("下边","左边","右边","上边").getOrElse(raw.toInt()) { "未知边缘" }
                } else v2DisplayValue(raw)
                val label=when { a.optString("type")=="velocity.set" && p.id=="x" -> "横向速度"; a.optString("type")=="velocity.set" && p.id=="y" -> "纵向速度"; else -> v2ParamLabel(p.id) }
                val unit=when { a.optString("type")=="velocity.set" || p.id in setOf("vx","vy") -> " px/s"; a.optString("type")=="vibration.play" -> " ms"; else -> "" }
                "$label：$value$unit"
            } else null
        }.joinToString(" · ")
    }
    private fun v2ParamLabel(id: String): String = EngineRegistry.Catalog.parameterLabel(id)
    private fun v2InspectFunctions() {
        editor("功能配置检查",readOnly=true) { form ->
            val variables=root.optJSONObject("variables")
            val functions=root.optJSONObject("functions")
            var count=0
            functions?.keys()?.forEach { id ->
                val fn=functions.optJSONObject(id)
                val issues=if(fn==null) listOf("功能结构不受支持") else diagnostics().function(fn).all.map { "${it.location}：${it.message}" }
                if(issues.isNotEmpty()) {
                    count++
                    val card=v2Section()
                    card.addView(v2Header(fn?.optString("name",id) ?: id,"查看") {
                        if(fn!=null) v2FunctionEditor(id)
                    })
                    issues.forEach { card.addView(v2Text(it,12f).apply { setTextColor(getColor(R.color.cp_danger)) }) }
                    v2AddSection(form,card)
                }
            }
            v2Entries(field="rules").forEach { (id,rule) ->
                val refs=jsonStrings(rule.optJSONArray("exclude"))+jsonStrings(rule.optJSONArray("order"))+
                    EngineRegistry.objects(rule.optJSONArray("selection")).flatMap { group ->
                        EngineRegistry.items(group.optJSONArray("functions")).mapNotNull { if(it is JSONObject) it.optString("id") else it as? String }
                    }
                val missing=refs.distinct().filter { functions?.has(it)!=true }
                val conditionIssue=rule.optJSONObject("conditions")?.let { condition ->
                    runCatching { CompoundConditions.expand(root,condition,v2RuleScope(rule)) }.exceptionOrNull()?.message
                }
                if(missing.isNotEmpty() || conditionIssue!=null) {
                    count++
                    val card=v2Section()
                    card.addView(v2Header("规则 · "+v2ConditionLabel(rule.optJSONObject("conditions") ?: JSONObject()),"查看") { v2RuleEditor(id,null) })
                    if(missing.isNotEmpty()) card.addView(v2Text("引用了不存在的功能："+missing.joinToString("、"),12f))
                    if(conditionIssue!=null) card.addView(v2Text(conditionIssue,12f))
                    v2AddSection(form,card)
                }
            }
            v2Entries(field=CompoundConditions.FIELD).forEach { (id,d) ->
                val issues=runCatching {
                    val scope=d.optString("scope","role")
                    val expanded=CompoundConditions.expand(root,CompoundConditions.reference(id),scope)
                    val probe=JSONObject().put("scope",scope).put("conditions",expanded).put("actions",JSONArray())
                    EngineRegistry.Catalog.inspectFunction(probe,variables).filterNot { it=="未配置行为" }
                }.getOrElse { listOf(it.message ?: "复合条件无效") }
                if(issues.isNotEmpty()) {
                    count++
                    form.addView(v2EditRow(d.optString("name",id),issues.joinToString("；"),{ v2CompoundEditor(id,d.optString("scope","role")) {} }))
                }
            }
            form.addView(v2Text(if(count==0) "未发现配置结构或引用问题" else "共 $count 项配置需要检查",13f))
            form.addView(v2Text("仅检查配置结构及部分引用，不模拟角色运行，也不会阻止保存。",12f))
            ({})
        }
    }
    private fun v2PageMenu(anchor: View) {
        UnifiedOptionMenu.show(anchor, listOf("新建功能", "新建分组", "条件组合规则", "变量管理", "复合条件管理", "检查功能配置", "功能说明"), emptySet()) { choice ->
            when (choice) {
                "新建功能" -> v2FunctionEditor(null)
                "新建分组" -> v2NewGroup()
                "条件组合规则" -> v2Rules()
                "变量管理" -> v2Variables()
                "复合条件管理" -> v2CompoundManager()
                "检查功能配置" -> v2InspectFunctions()
                "功能说明" -> v2Help("功能", "条件决定功能何时执行，行为决定执行时做什么。多个功能同时满足条件时，可通过条件组合规则设置执行关系。")
            }
        }
    }
    private fun v2NewGroup() {
            editor("新建分组", compact = true) { form ->
                val name = entry(form, "分组名称", "")
                ({ val value = name.text.toString().trim(); require(value.isNotBlank() && value !in setOf("未分组","全部") && value !in v2Groups()) { "分组名称无效或已存在" }
                    change { j -> val a = jsonStrings(j.optJSONArray("functionGroups"))
                        j.put("functionGroups", v2Array((a + value).distinct())) }
                    v2Expanded.add(value); v2Functions() })
            }

    }
    private fun v2Help(title: String, message: String) {
        editor(title, compact = true, readOnly = true) { form ->
            form.addView(v2Text(message, 14f))
            ({})
        }
    }
    private fun v2HelpIcon(title: String, explanation: String): TextView = v2Text("ⓘ", 14f).apply {
        gravity = Gravity.CENTER
        setTextColor(getColor(R.color.cp_note))
        contentDescription = "$title 说明"
        setOnClickListener { v2Help(title, explanation) }
    }
    private fun v2TitleWithHelp(title: String, explanation: String, size: Float): LinearLayout =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(v2Text(title, size), LinearLayout.LayoutParams(-2, -2).apply { weight = 0f })
            addView(v2HelpIcon(title, explanation), LinearLayout.LayoutParams(px(28), px(32)))
        }
    private fun v2HelpRow(title: String, info: String, explanation: String, click: () -> Unit): LinearLayout {
        val row = v2Header(title, info, click)
        row.removeViewAt(0)
        row.addView(v2TitleWithHelp(title, explanation, 15f), 0, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }
    private fun v2CompoundHelp(id:String):String {
        val def=CompoundConditions.definition(root,id) ?: return "此复合条件定义不存在，请替换或移除该条件。"
        val body=def.optJSONObject("conditions") ?: return "此复合条件缺少内部条件。"
        val expanded=runCatching { CompoundConditions.expand(root,body,def.optString("scope","role")) }.getOrElse { return it.message ?: "内部条件无效" }
        fun lines(node:JSONObject,depth:Int):List<String> {
            val prefix="　".repeat(depth.coerceAtMost(8))
            for(kind in listOf("all","any","not")) if(node.has(kind)) {
                val children=if(kind=="not") listOfNotNull(node.optJSONObject(kind)) else EngineRegistry.objects(node.optJSONArray(kind))
                return listOf(prefix+when(kind) { "all"->"同时满足";"any"->"任一满足";else->"不满足" })+children.flatMap { lines(it,depth+1) }
            }
            return listOf(prefix+v2ConditionLabel(node))
        }
        return listOf(def.optString("description").trim(),"内部条件",lines(expanded,0).joinToString("\n")).filter { it.isNotBlank() }.joinToString("\n\n")
    }
    private fun v2CompoundUses(id:String):List<Triple<String,String,String>> = buildList {
        for(field in listOf("functions","rules",CompoundConditions.FIELD)) {
            v2Entries(field=field).forEach { (key,value) ->
                if(field==CompoundConditions.FIELD && key==id) return@forEach
                val count=CompoundConditions.references(value,id)
                if(count>0) add(Triple(field,key,"$count 处引用"))
            }
        }
    }
    private fun v2CompoundManager(scope:String="all",onChanged:()->Unit={}) {
        editor("复合条件管理",readOnly=true) { form ->
            fun draw() {
                form.removeAllViews()
                if(!linkedReadOnly) form.addView(v2Header("＋ 新建复合条件","") {
                    if(scope=="all") optionsDialog("适用对象",listOf("桌面角色","首页预览","食物")) { i ->
                        v2CompoundEditor(null,listOf("role","preview","food")[i]) { draw(); onChanged() }
                    } else v2CompoundEditor(null,scope) { draw(); onChanged() }
                })
                val entries=v2Entries(field=CompoundConditions.FIELD).filter { (_,d) -> scope=="all" || d.optString("scope","role")==scope }
                if(entries.isEmpty()) form.addView(v2Note("还没有复合条件。可以将常用的条件组合保存后重复使用。"))
                entries.groupBy { it.second.optString("group","自定义条件") }.forEach { (group,items) ->
                    val section=v2Section()
                    section.addView(v2Text(group,14f))
                    items.forEach { (id,d) ->
                        val name=d.optString("name",id)
                        val use=v2CompoundUses(id)
                        val count=use.sumOf { it.third.substringBefore(" ").toIntOrNull() ?: 0 }
                        val scopeName=mapOf("role" to "桌面角色","preview" to "首页预览","food" to "食物")[d.optString("scope","role")].orEmpty()
                        val row=v2EditRow(name,(if(scope=="all") "$scopeName · " else "")+"当前引用 · $count",{
                            if(linkedReadOnly) v2Help(name,v2CompoundHelp(id))
                            else v2CompoundEditor(id,d.optString("scope","role")) { draw(); onChanged() }
                        },if(linkedReadOnly) null else ({
                            optionsDialog(name,listOf("查看引用","复制","删除")) { choice ->
                                when(choice) {
                                    0 -> v2ShowVariableUses(name) { v2CompoundUses(id) }
                                    1 -> v2CompoundEditor(null,d.optString("scope","role"),d.optJSONObject("conditions"),d) { draw(); onChanged() }
                                    2 -> if(v2CompoundUses(id).isNotEmpty()) Toast.makeText(this,"请先移除或解除所有引用",Toast.LENGTH_LONG).show()
                                        else showConfirmDialog(title="删除复合条件",bodyHtml="删除该条件定义。",positiveText="删除") {
                                            change { j -> require(listOf("functions","rules",CompoundConditions.FIELD).all { field ->
                                                CompoundConditions.references(j.optJSONObject(field),id)==0
                                            }) { "该条件仍在使用" }; j.getJSONObject(CompoundConditions.FIELD).remove(id) }
                                            draw(); onChanged()
                                        }
                                }
                            }
                        }))
                        val rowBody=row.getChildAt(0) as LinearLayout
                        rowBody.removeViewAt(0); rowBody.addView(v2TitleWithHelp(name,v2CompoundHelp(id),13f),0)
                        section.addView(row)
                    }
                    v2AddSection(form,section)
                }
            }
            draw()
            v2RefreshVariableReferencesOnReturn(form) { draw(); onChanged() }
            ({})
        }
    }
    private fun v2CompoundEditor(key:String?,scope:String,initial:JSONObject?=null,copy:JSONObject?=null,done:(String)->Unit) {
        val id=key ?: v2Id("c")
        val old=key?.let { CompoundConditions.definition(root,it) }
        val source=old ?: copy
        val original=old?.toString()
        var condition=JSONObject((initial ?: old?.optJSONObject("conditions") ?: JSONObject().put("all",JSONArray())).toString())
        editor(if(key==null) "新建复合条件" else "编辑复合条件",compact=true) { form ->
            val name=entry(form,"名称",source?.optString("name").orEmpty()+if(copy!=null) "（副本）" else "")
            val groups=(EngineRegistry.Catalog.conditionGroupOrder(scope).filter { it !in setOf("逻辑组合","自定义变量") }+listOf("自定义条件")).distinct()
            val description=entry(form,"说明",source?.optString("description").orEmpty(), multiline=true)
            val group=v2Select(form,"所属分组",groups,groups,source?.optString("group","自定义条件") ?: "自定义条件")
            if(key!=null) form.addView(v2Note("修改定义会同步影响所有使用该条件的功能和规则。"))
            val card=v2Section()
            fun draw() {
                card.removeAllViews()
                card.addView(v2Header("内部条件","编辑") { v2EditCondition(condition,scope) { condition=it; draw() } })
                val kind=listOf("all","any","not").firstOrNull { condition.has(it) }
                val children=if(kind=="not") listOfNotNull(condition.optJSONObject("not")) else if(kind!=null) EngineRegistry.objects(condition.optJSONArray(kind)) else listOf(condition)
                card.addView(v2Note(when(kind) { "any"->"任一满足";"not"->"不满足";else->"同时满足" }))
                fun saveChildren(items:List<JSONObject>) {
                    condition=if(kind=="not") JSONObject().put("not",items.firstOrNull() ?: JSONObject()) else JSONObject().put(kind ?: "all",v2Array(items))
                    draw()
                }
                children.forEachIndexed { i,child ->
                    if(child.length()>0) card.addView(v2ConditionTree(child,edit={ v2EditCondition(child,scope) { changed -> saveChildren(children.mapIndexed { n,c -> if(n==i) changed else c }) } },menu={
                        optionsDialog("条件",listOf("替换条件","删除")) { choice ->
                            if(choice==0) v2ChooseCondition(scope) { changed -> saveChildren(children.mapIndexed { n,c -> if(n==i) changed else c }) }
                            else saveChildren(children.filterIndexed { n,_ -> n!=i })
                        }
                    }),LinearLayout.LayoutParams(-1,-2).apply { leftMargin=px(8) })
                }
                if(kind!="not" || children.none { it.length()>0 }) card.addView(v2Header("＋ 添加条件","") {
                    v2ChooseCondition(scope) { added -> saveChildren(children.filter { it.length()>0 }+added) }
                })
            }
            draw(); v2AddSection(form,card)
            ({
                val title=name.text.toString().trim()
                require(title.isNotBlank()) { "请输入复合条件名称" }
                require(condition.length()==1 && condition.optJSONArray("all")?.length()!=0 && condition.optJSONArray("any")?.length()!=0 && condition.optJSONObject("not")?.length()!=0) { "请至少配置一个有效条件" }
                change { j ->
                    val definitions=j.optJSONObject(CompoundConditions.FIELD) ?: JSONObject().also { j.put(CompoundConditions.FIELD,it) }
                    require(definitions.optJSONObject(id)?.toString()==original) { "该定义已经被修改，请重新打开" }
                    require(definitions.keys().asSequence().none { other -> other!=id && definitions.optJSONObject(other)?.let { it.optString("scope","role")==scope && it.optString("name")==title }==true }) { "已存在同名复合条件" }
                    val definition=JSONObject().put("name",title).put("group",group()).put("scope",scope)
                        .put("description",description.text.toString().trim()).put("conditions",condition)
                    definitions.put(id,definition)
                    val expanded=CompoundConditions.expand(j,CompoundConditions.reference(id),scope)
                    val probe=JSONObject().put("scope",scope).put("conditions",expanded).put("actions",JSONArray())
                    val issues=EngineRegistry.Catalog.inspectFunction(probe,j.optJSONObject("variables")).filterNot { it=="未配置行为" }
                    require(issues.isEmpty()) { issues.joinToString("；") }
                    // Refuse changes which introduce invalid references or unsupported conditions into an existing function.
                    val affected=CompoundConditions.dependentIds(j,id)
                    v2Entries(j).filter { (_,fn) -> affected.any { CompoundConditions.references(fn,it)>0 } }.forEach { (fid,fn) ->
                        val before=root.optJSONObject("functions")?.optJSONObject(fid)
                        val previous=before?.let { EngineRegistry.Catalog.inspectFunction(CompoundConditions.expandedEntry(root,it,it.optString("scope","role")),root.optJSONObject("variables")) }.orEmpty()
                        val next=EngineRegistry.Catalog.inspectFunction(CompoundConditions.expandedEntry(j,fn,fn.optString("scope","role")),j.optJSONObject("variables"))
                        require(next.all { it in previous }) { "修改后功能「"+fn.optString("name",fid)+"」配置无效" }
                    }
                    v2Entries(j, "rules").filter { (_,rule) -> affected.any { CompoundConditions.references(rule,it)>0 } }.forEach { (_,rule) ->
                        rule.optJSONObject("conditions")?.let { CompoundConditions.expand(j,it,v2RuleScope(rule)) }
                    }
                }
                done(id)
            })
        }
    }
    private fun v2ConditionTree(node: JSONObject, edit: () -> Unit, menu: (() -> Unit)? = null, depth: Int = 0,
                                compactTree: Boolean = false, collapsed: MutableSet<JSONObject>? = null,
                                report: PackDiagnostics.Report? = null): LinearLayout {
        val kind = listOf("all", "any", "not").firstOrNull { node.has(it) }
        if (kind == null) {
            val title=v2ConditionLabel(node)
            val row=v2EditRow(title, edit = edit, menu = menu)
            val body=row.getChildAt(0) as LinearLayout
            body.removeViewAt(0)
            body.addView(v2TitleWithHelp(title,v2PickerHelp(node),13f),0)
            issueTitle(body,title,report?.at(node).orEmpty())
            return row
        }
        val children = if (kind == "not") listOfNotNull(node.optJSONObject("not")) else EngineRegistry.objects(node.optJSONArray(kind))
        val box = v2Section()
        val title = when (kind) { "all" -> "同时满足"; "any" -> "任一满足"; else -> "不满足" }
        if(compactTree) {
            var open=collapsed?.contains(node)!=true
            val nested=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            fun drawHeader() {
                if(box.childCount>0) box.removeViewAt(0)
                box.addView(v2TreeHeader(title,"${children.size} 项",
                    if(open) "" else v2CompactList(children.map(::v2ConditionLabel),2),
                    open,13f,trailing=if(menu!=null) "⋮" else "›",
                    trailingDescription=if(menu!=null) "更多操作" else "编辑逻辑组合",
                    trailingClick=menu ?: edit,issues=report?.at(node).orEmpty()) {
                    open=!open
                    if(open) collapsed?.remove(node) else collapsed?.add(node)
                    drawHeader()
                    nested.visibility=if(open) View.VISIBLE else View.GONE
                },0)
            }
            // Insert the header before adding the children to keep its index stable.
            drawHeader()
            children.forEach { child ->
                nested.addView(v2ConditionTree(child,edit,depth=depth+1,compactTree=true,collapsed=collapsed,report=report),
                    LinearLayout.LayoutParams(-1,-2).apply { leftMargin=if(depth<3) px(8) else 0; topMargin=px(5) })
            }
            nested.visibility=if(open) View.VISIBLE else View.GONE
            box.addView(nested)
        } else {
            val header = v2EditRow(title, edit = edit, menu = menu)
            header.background = null
            box.addView(header)
            children.forEach { child ->
                box.addView(v2ConditionTree(child, edit, depth = depth + 1), LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = if (depth < 3) px(8) else 0
                    topMargin = px(5)
                })
            }
        }
        return box
    }
    private var functionQuery=""
    private fun v2Functions() {
        val previousScroll=if(screen=="functions") scroll.scrollY else 0
        section("功能", "functions")
        val functionStyle=StudioStyle(this)
        if(!linkedMode)panel.addView(functionStyle.chip("玩法方案与设置页  ›",true){
            Creator130(functionStyle,root){ data ->
                change { it.put("version","1.30").put("behavior",data.getJSONObject("behavior")).put("functions",data.getJSONObject("functions")) }
                v2Functions()
            }.open()
        },-1,px(46))
        val query=EditText(this).apply{
            contentDescription="搜索功能";hint="搜索功能、条件或动画";setSingleLine();textSize=14f
            background=studioShape(functionStyle.card,px(16),functionStyle.edge,px(1))
            setPadding(px(15),0,px(15),0)
        }
        val search=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        search.addView(query,LinearLayout.LayoutParams(0,px(46),1f))
        val resultCount=functionStyle.label("",12,true,functionStyle.subtle).apply{visibility=View.GONE}
        search.addView(resultCount,-2,px(42))
        panel.addView(search,LinearLayout.LayoutParams(-1,px(46)).apply {bottomMargin=px(6)})
        val refreshSearch=mutableListOf<(String)->Unit>()
        val filterOptions=v2FilterOptions()
        v2Filters.retainAll(filterOptions.keys)
        val filter=FrameLayout(this)
        search.addView(filter,LinearLayout.LayoutParams(px(48),px(46)).apply {leftMargin=px(5)})
        filter.addView(functionStyle.icon("filter","条件筛选",v2Filters.isNotEmpty()){
            editor("条件筛选",compact=true) { form ->
                val chosen=v2Filters.toMutableSet()
                val checks=mutableListOf<CheckBox>()
                form.addView(functionStyle.chip("清空筛选"){checks.forEach{it.isChecked=false}})
                filterOptions.forEach { (key,node) -> form.addView(CheckBox(this).apply {
                    checks.add(this)
                    text=v2ConditionLabel(node); isChecked=key in chosen
                    setOnCheckedChangeListener { _,on -> if(on) chosen.add(key) else chosen.remove(key) }
                }) }
                ({ v2Filters.clear(); v2Filters.addAll(chosen); v2Functions() })
            }
        },-1,-1)
        if(v2Filters.isNotEmpty())filter.addView(functionStyle.label(v2Filters.size.toString(),11,true,functionStyle.accent).apply {
            background=studioShape(functionStyle.soft,px(10))
        },FrameLayout.LayoutParams(px(20),px(20),Gravity.TOP or Gravity.END))
        val entries = v2Entries().filter { (_,fn) ->
            val condition = fn.optJSONObject("conditions")
            val selected = v2Filters.mapNotNull { filterOptions[it] }
            val branches = if (condition?.has("any") == true) EngineRegistry.objects(condition.optJSONArray("any")) else listOfNotNull(condition)
            selected.isEmpty() || branches.any { branch ->
                v2SceneMatches(JSONObject().put("all", v2Array(selected)), branch)
            }
        }
        val reports=diagnostics().functions()
        val groups = (listOf(v2AllGroup) + v2Groups() + "未分组").distinct()
        val targets=linkedMapOf<View,V2FunctionDrag>()
        val expanders=linkedMapOf<View,()->Unit>()
        for (group in groups) {
            val all = group==v2AllGroup
            val members = entries.filter { (_, fn) ->
                val gs = jsonStrings(fn.optJSONArray("groups"))
                all || if (group == "未分组") gs.isEmpty() else group in gs
            }
            if(!all && v2Filters.isNotEmpty() && members.isEmpty()) continue
            val section = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            panel.addView(section,LinearLayout.LayoutParams(-1,-2))
            val children=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            var populated=false
            val searchable=mutableListOf<Pair<View,String>>()
            lateinit var folderCard: LinearLayout
            fun isOpen() = group in v2Expanded || (!all && v2Filters.isNotEmpty())
            fun populate() {
                if(populated) return
                populated=true
            for ((key, fn) in members) {
                val summary=fn.optJSONObject("conditions")?.let(::v2ConditionSummary).orEmpty()
                val lifecycle = FoodLifecycle.isLifecycle(fn)
                val conditionText = if (lifecycle) "食物出现时 · 食物被吃时" else "条件：" + summary.ifBlank { "未配置" }
                val card = functionItem(children, fn.optString("name", key),
                    conditionText, 1, description = "行为：" + v2FunctionSummary(fn), conditionFirst=true,
                    disabledClick=if(!FunctionSwitches.ownEnabled(fn)) ({ v2ToggleFunction(key) }) else null,
                    platform=FunctionSwitches.target(fn),issues=reports[key].orEmpty()) { v2FunctionEditor(key) }
                (card.getChildAt(0) as? LinearLayout)?.let { labels ->
                    for(i in 1 until labels.childCount) (labels.getChildAt(i) as? TextView)?.apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END }
                }
                val modes = v2Actions(fn).filter { it.optString("type") == "animation.set" }.flatMap { jsonStrings(it.optJSONArray("modes")) }
                val first=modes.firstOrNull{root.getJSONObject("modes").has(it)}
                val icon=ImageView(this).apply {
                    scaleType=ImageView.ScaleType.FIT_CENTER
                    background=studioShape(functionStyle.soft,px(13))
                    setPadding(px(3),px(3),px(3),px(3))
                    if(first==null)setImageResource(android.R.drawable.ic_menu_manage)
                    else {
                        contentDescription="预览"+first
                        bindChainThumbnail(this,first,root.getJSONObject("modes"))
                        setOnClickListener{modeDetails(first)}
                    }
                }
                card.addView(icon,0,LinearLayout.LayoutParams(px(54),px(54)).apply{rightMargin=px(9)})
                searchable.add(card to (fn.optString("name",key)+" "+conditionText+" "+modes.joinToString()+" "+v2FunctionSummary(fn)))
                val drag = V2FunctionDrag(group,key)
                targets[card]=drag
                attachV2FunctionDrag(card,drag)
                card.addView(v2Text("⋮", 23f).apply { gravity = Gravity.CENTER; setOnClickListener { anchor ->
                    v2CardOptions(anchor,key)
                } }, LinearLayout.LayoutParams(px(38), px(52)))
            }

            }
            fun refreshFolder() {
                val open=isOpen()
                (folderCard.getChildAt(0) as? TextView)?.text=if(open) "▾ 📂" else "▸ 📁"
                if(open) populate()
                children.visibility=if(open) View.VISIBLE else View.GONE
            }
            folderCard=functionItem(section, if(all) "全部" else group, "", 0, immediate = true,
                folderCount = "${members.size}项", folderOpened=isOpen(),
                disabledClick = if(!all && group in FunctionSwitches.disabledGroups(root)) ({ v2ToggleGroup(group) }) else null,
                issues=members.flatMap { reports[it.first].orEmpty() }.distinct()) {
                if(all || v2Filters.isEmpty()) {
                    if(!v2Expanded.add(group)) v2Expanded.remove(group)
                    refreshFolder()
                }
            }
            val drag=V2FunctionDrag(group)
            targets[folderCard]=drag
            expanders[folderCard]={ if(v2Expanded.add(group)) refreshFolder() }
            if(!all && group!="未分组") attachV2FunctionDrag(folderCard,drag)
            folderCard.addView(v2Text("+",22f).apply {
                gravity=Gravity.CENTER
                contentDescription="新建功能"
                setOnClickListener {
                    v2Expanded.add(group)
                    v2FunctionEditor(null,group.takeUnless { it in setOf(v2AllGroup,"未分组") })
                }
            },LinearLayout.LayoutParams(px(36),px(42)))
            if(!all && group!="未分组") folderCard.addView(v2Text("⋮",23f).apply {
                gravity=Gravity.CENTER
                setOnClickListener { anchor -> v2GroupMenu(anchor,group) }
            },LinearLayout.LayoutParams(px(38),px(42)))
            val found=functionStyle.label("",13,true,functionStyle.subtle).apply{visibility=View.GONE}
            if(all)section.addView(found,-1,px(40))
            section.addView(children,LinearLayout.LayoutParams(-1,-2))
            refreshSearch.add { value->
                found.visibility=View.GONE
                if(all)resultCount.visibility=View.GONE
                folderCard.visibility=if(value.isBlank())View.VISIBLE else View.GONE
                if(value.isBlank()){
                    section.visibility=View.VISIBLE
                    searchable.forEach{ it.first.visibility=View.VISIBLE }
                    refreshFolder()
                }else {
                    section.visibility=if(all)View.VISIBLE else View.GONE
                    if(all){
                        populate()
                        children.visibility=View.VISIBLE
                        var count=0
                        searchable.forEach{(row,content)->
                            val match=content.contains(value,true)
                            if(match)count++
                            row.visibility=if(match)View.VISIBLE else View.GONE
                        }
                        if(count==0){
                            found.visibility=View.VISIBLE
                            found.text="没有匹配的功能"
                        }else if(count>1){
                            resultCount.visibility=View.VISIBLE
                            resultCount.text="  "+count+" 项"
                        }
                    }
                }
            }
            refreshFolder()
        }
        query.doAfterTextChanged {
            functionQuery=it.toString()
            val value=functionQuery.trim()
            refreshSearch.forEach{update->update(value)}
            if(query.hasFocus())scroll.scrollTo(0,0)
        }
        if(functionQuery.isNotEmpty()){query.setText(functionQuery);query.setSelection(query.length())}
        installV2FunctionDrag(targets,expanders)
        scroll.post { if(screen=="functions") scroll.scrollTo(0,previousScroll) }
    }
    private fun v2CardOptions(anchor: View, key: String) {
        val fn = root.optJSONObject("functions")?.optJSONObject(key) ?: return
        UnifiedOptionMenu.show(anchor,listOf("编辑","复制",if(FunctionSwitches.ownEnabled(fn)) "禁用" else "启用","删除"),setOf("删除")) { choice ->
            val action = {
                when(choice) {
                    "编辑" -> v2FunctionEditor(key)
                    "复制" -> change { j -> j.getJSONObject("functions").put(v2Id("f"),JSONObject(fn.toString()).put("name",fn.optString("name")+" 副本")) }
                    "删除" -> v2DeleteFunction(key)
                    "禁用","启用" -> v2ToggleFunction(key)
                }
                Unit
            }
            if(linkedMode) linkedConsent { action() } else action()
        }
    }
    private fun v2DeleteFunction(key: String) {
        showConfirmDialog(title = "删除功能", bodyHtml = "删除该功能及规则中的引用？", positiveText = "删除") { deleteFunction(key) }
    }
    private fun deleteFunction(key: String) {
            change { j ->
                j.getJSONObject("functions").remove(key)
                if(j.has("functionOrder")) j.put("functionOrder",v2Array(jsonStrings(j.optJSONArray("functionOrder")).filter { it!=key }))
                v2Entries(j, "rules").forEach { (_, rule) ->
                    for (field in listOf("exclude", "order")) rule.optJSONArray(field)?.let { rule.put(field, v2Array(jsonStrings(it).filter { id -> id != key })) }
                    EngineRegistry.objects(rule.optJSONArray("selection")).forEach { group ->
                        group.optJSONArray("functions")?.let { a -> group.put("functions", v2Array(EngineRegistry.items(a).filter { item ->
                            (if (item is JSONObject) item.optString("id") else item) != key })) }
                    }
                }
            }
    }
    private fun renderV2LinkedCards(container: LinearLayout) {
        val foodOnly = intent.getBooleanExtra("linked_food", false)
        val ids=FunctionAvailability.related(root,linkedPaths)
        val members=v2Entries().filter { if (foodOnly) it.second.optString("scope") == "food" else it.first in ids }
        if (foodOnly && !linkedReadOnly) container.addView(button("＋ 食物") { linkedConsent { v2FunctionEditor(null, "食物") } })
        if(members.isEmpty()) container.addView(v2Text("暂无关联功能，可在素材包中创建。",12f))
        members.forEach { (key,fn) ->
            val card = functionItem(container,fn.optString("name",key),if (foodOnly) "食物功能" else fn.optJSONObject("conditions")?.let(::v2ConditionLabel).orEmpty(),0,
                description=v2Actions(fn).joinToString(" · ",transform=::v2ActionLabel),platform=FunctionSwitches.target(fn),issues=diagnostics().function(fn).all) {
                if(linkedReadOnly) v2ReadonlyFunction(key) else linkedConsent { v2FunctionEditor(key) }
            }
            if (foodOnly && !linkedReadOnly) card.addView(v2Text("⋮",23f).apply {
                gravity = Gravity.CENTER; setOnClickListener { anchor -> v2CardOptions(anchor,key) }
            }, LinearLayout.LayoutParams(px(38),px(52)))
        }
    }
    private fun v2ReadonlyFunction(key: String) {
        val fn=root.optJSONObject("functions")?.optJSONObject(key) ?: return
        editor(fn.optString("name",key),readOnly=true,subtitle=if (directFood) "素材包：$linkedPackName · 只读" else null) { form ->
            val c=v2Section(); c.addView(v2Text("条件",15f))
            c.addView(v2Text(fn.optJSONObject("conditions")?.let(::v2ConditionLabel).orEmpty(),12f))
            if (!FoodLifecycle.isLifecycle(fn)) v2AddSection(form,c)
            val a=v2Section(); if (!FoodLifecycle.isLifecycle(fn)) a.addView(v2Text("行为",15f))
            fun display(parent: LinearLayout, array: JSONArray?, depth: Int) {
                if(depth>48) return
                EngineRegistry.objects(array).forEach { action ->
                    val group=ActionTree.isGroup(action)
                    val card=if(group) v2Section() else LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
                    card.addView(v2Text(v2ActionLabel(action),14f))
                    action.optJSONObject("conditions")?.let { card.addView(v2Note("执行条件："+v2ConditionSummary(it))) }
                    if(action.optString("type")=="animation.set") jsonStrings(action.optJSONArray("modes")).forEach { mode ->
                        card.addView(v2Header(mode,"查看") { linkedReadonlyMode(mode) })
                    }
                    if(action.optString("type")=="thinking.set") thinkingPoolJson(action).keys.forEach { id -> card.addView(v2Text(thinkingBody(id),12f)) }
                    if(group) {
                        val children=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(if(depth<3) px(7) else 0,0,0,0) }
                        display(children,action.optJSONArray("actions"),depth+1); card.addView(children)
                    }
                    parent.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=px(5) })
                }
            }
            if (FoodLifecycle.isLifecycle(fn)) {
                listOf(FoodLifecycle.CREATED, FoodLifecycle.EATEN).forEach { event ->
                    val stage = v2Section(); stage.addView(v2Text(FoodLifecycle.stageLabel(event),15f))
                    display(stage,FoodLifecycle.stageOrNull(fn,event)?.optJSONArray("actions"),0)
                    v2AddSection(form,stage)
                }
            } else { display(a,fn.optJSONArray("actions"),0); v2AddSection(form,a) }
            ({})
        }
    }
    private fun v2FunctionEditor(key: String?, initialGroup: String? = null) {
        if(linkedReadOnly) { key?.let(::v2ReadonlyFunction); return }
        val original=key?.let { root.optJSONObject("functions")?.optJSONObject(it)?.toString() }
        fun emptyDraft(scope: String): JSONObject = JSONObject().put("scope", scope)
            .put("conditions", JSONObject().put("all", JSONArray())).put("actions", JSONArray()).let {
                if (scope == "food") FoodLifecycle.prepare(it) else it
            }
        var fn = original?.let { JSONObject(it) }
            ?: emptyDraft(if (initialGroup == "食物") "food" else "role").put("name", "").put("groups", v2Array(listOfNotNull(initialGroup)))
        if (fn.optString("scope") == "food") FoodLifecycle.prepare(fn, preserveLegacyGrowth = key != null)
        val labels = linkedMapOf("role" to "桌面角色", "preview" to "首页预览", "food" to "食物")
        var currentScope = fn.optString("scope", "role").takeIf { it in labels } ?: "role"
        val originalScope = currentScope
        val drafts = linkedMapOf(currentScope to fn)
        val ruleDrafts = linkedMapOf<String, MutableMap<String, JSONObject?>>()
        val draftId = key ?: v2Id("f")
        val ruleBaseline = v2Entries(field = "rules").associate { it.first to it.second.toString() }
        var switchScope: (String) -> Unit = {}
        val scopeControl = v2Text(labels.getValue(currentScope) + "  ▾", 13f).apply {
            setTextColor(getColor(R.color.cp_title))
            background = v2FormulaOutline()
            gravity = Gravity.CENTER
            minHeight = px(36)
            setPadding(px(9), px(5), px(9), px(5))
            contentDescription = "适用对象：${labels.getValue(currentScope)}"
            setOnClickListener { anchor ->
                val popup = PopupMenu(this@RolePackEditorActivity, anchor)
                labels.entries.forEachIndexed { index, (id, title) ->
                    popup.menu.add(1, index + 1, index, title).apply { isCheckable = true; isChecked = id == currentScope }
                }
                popup.menu.setGroupCheckable(1, true, true)
                popup.setOnMenuItemClickListener { item -> labels.keys.elementAtOrNull(item.itemId - 1)?.let(switchScope); true }
                popup.show()
            }
        }
        var platform=FunctionSwitches.target(fn)
        var enabled=FunctionSwitches.ownEnabled(fn)
        val status=v2Text("",11f)
        val inherited=v2Text("",10f).apply { setTextColor(getColor(R.color.cp_danger)) }
        val footer=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; addView(status); addView(inherited) }
        fun redrawStatus(groups:List<String>) {
            status.text=if(enabled) "启用 ▾" else "禁用 ▾"
            status.setTextColor(getColor(if(enabled) R.color.cp_note else R.color.cp_danger))
            inherited.text="所属分组已禁用"
            inherited.visibility=if(groups.any { it in FunctionSwitches.disabledGroups(root) }) View.VISIBLE else View.GONE
        }
        var name = fn.optString("name")
        val dialog = editor(name.ifBlank { if (currentScope == "food") "新建食物" else "新建功能" }, headingAccessory = scopeControl, footerAccessory=footer, subtitle=directFoodSubtitle) { form ->
            var groups=jsonStrings(fn.optJSONArray("groups"))
            redrawStatus(groups)
            status.setOnClickListener { anchor ->
                PopupMenu(this,anchor).apply {
                    menu.add("启用"); menu.add("禁用")
                    setOnMenuItemClickListener { item -> enabled=item.title=="启用"; redrawStatus(groups); true }
                    show()
                }
            }
            val groupCard=v2Section()
            fun redrawGroups() {
                groupCard.removeAllViews()
                groupCard.addView(v2Header("所属分组",groups.joinToString(" · ").ifBlank { "未分组" }) {
                    v2ChooseGroups(groups) { groups=it; redrawGroups(); redrawStatus(groups) }
                })
                val platforms=FunctionSwitches.platforms
                groupCard.addView(v2Header("适用平台",platforms[platform]?:"未知平台") {
                    optionsDialog("适用平台",platforms.values.toList()) { index ->
                        platform=platforms.keys.elementAt(index)
                        redrawGroups()
                    }
                })
            }
            redrawGroups(); v2AddSection(form,groupCard)
            val scope = { currentScope }
            fun pendingRules() = ruleDrafts.getOrPut(currentScope) { linkedMapOf() }
            var probability: Any = fn.opt("probability") ?: 1.0
            val probabilityCard = v2Section()
            var redrawOther: () -> Unit = {}
            fun probabilityLabel(): String = if (probability is Number) {
                val percent = (probability as Number).toDouble() * 100
                (if (percent == percent.toLong().toDouble()) percent.toLong().toString() else percent.toString()) + "%"
            } else v2DisplayValue(probability)
            fun drawProbability() {
                probabilityCard.removeAllViews()
                probabilityCard.addView(v2Header("触发概率", probabilityLabel()) {
                    editor("触发概率", compact = true) { box ->
                        var selected: Any = probability
                        val value = entry(box, "概率（%）", if (selected is Number) ((selected as Number).toDouble() * 100).toString() else "")
                        value.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                        val reference = v2Text(if (selected is String) v2DisplayValue(selected) else "固定概率", 12f)
                        box.addView(reference)
                        box.addView(button("选择概率变量") {
                            val options = EngineRegistry.Catalog.variableDefinitions.values.filter { scope() in it.scopes && it.type == "number" }.map { it.id to it.name } +
                                v2Entries(field = "variables").filter { it.second.optString("type") == "number" }.map { "self.vars." + it.first to v2VariableName(it.first) }
                            if (options.isNotEmpty()) optionsDialog("概率变量（值为0至1）", options.map { it.second }) { i ->
                                selected = "[${options[i].first}]"; value.setText(""); reference.text = options[i].second
                            }
                        })
                        ({
                            val raw = value.text.toString().trim()
                            probability = if (raw.isBlank() && selected is String) selected else
                                ((raw.toDoubleOrNull() ?: error("请输入有效概率")) / 100).also { require(it in 0.0..1.0) }
                            drawProbability(); redrawOther()
                        })
                    }
                })
            }
            drawProbability()
            val conditions = v2Section()
            val actions = v2Section()
            val openByScope = mutableMapOf<String, Boolean>()
            val actionOpenByScope=mutableMapOf<String,Boolean>()
            val collapsedConditionBranches=mutableSetOf<JSONObject>()
            val collapsedConditionGroups=mutableSetOf<JSONObject>()
            var conditionsOpen = key == null
            var actionsOpen=true
            fun drawConditions() {
                conditions.removeAllViews()
                conditions.visibility = if (scope() == "food") View.GONE else View.VISIBLE
                if (scope() == "food") return
                val current = fn.optJSONObject("conditions") ?: JSONObject().put("all", JSONArray())
                val count = v2Facts(current).size
                val report=diagnostics().function(fn,scope())
                val branches = (if (current.has("any")) EngineRegistry.objects(current.optJSONArray("any")) else listOf(current)).ifEmpty { listOf(JSONObject().put("all", JSONArray())) }
                fun saveBranches(items: List<JSONObject>) {
                    fn.put("conditions", if (items.size == 1) items.first() else JSONObject().put("any", v2Array(items)))
                    drawConditions()
                }
                fun addBranch() {
                    v2ChooseCondition(scope()) { added ->
                        saveBranches(if(branches.size==1 && branches.first().optJSONArray("all")?.length()==0) listOf(added) else branches+added)
                    }
                }
                conditions.addView(v2TreeHeader("条件","$count 项",v2ConditionSummary(current),conditionsOpen,15f,
                    help="设置功能在什么情况下执行。同一组条件需要同时满足，多组条件只需满足其中一组。",
                    trailing=if(conditionsOpen) "＋ 条件" else "›",
                    trailingDescription=if(conditionsOpen) "添加条件组合" else "展开条件",
                    trailingClick=if(conditionsOpen) ({ addBranch() }) else null,issues=report.conditions) {
                    conditionsOpen=!conditionsOpen; drawConditions()
                })
                if(!conditionsOpen) return
                fun openRelationship(branch: JSONObject) {
                    val snapshot = JSONObject(fn.toString()).put("name",name.ifBlank { "当前功能" })
                        .put("scope",scope()).put("probability",probability)
                    v2Rules(branch, scope(), V2RuleDraft(draftId,snapshot,pendingRules(),ruleBaseline))
                }
                branches.forEachIndexed { index, branch ->
                    if (index > 0) conditions.addView(v2Text("或", 12f).apply { gravity = Gravity.CENTER; setTextColor(getColor(R.color.cp_note)) })
                    val block = v2Section()
                    fun saveBranch(updated: JSONObject) {
                        if(collapsedConditionBranches.remove(branch)) collapsedConditionBranches.add(updated)
                        saveBranches(branches.mapIndexed { i,b -> if(i==index) updated else b })
                    }
                    val facts = if (branch.has("all")) EngineRegistry.objects(branch.optJSONArray("all")) else listOf(branch)
                    fun saveFacts(items: List<JSONObject>) = saveBranch(if (items.size == 1) items.first() else JSONObject().put("all", v2Array(items)))
                    val groupOpen=branch !in collapsedConditionBranches
                    val groupHeader=v2TreeHeader(if(branches.size==1) "同时满足" else "条件组合 ${index+1} · 同时满足",
                        "${facts.size} 项",if(groupOpen) "" else v2ConditionSummary(branch),groupOpen,13f,
                        issues=report.at(branch),trailingClick={
                            optionsDialog("条件组合",listOf("查看执行关系","编辑逻辑组合","复制组合","封装为复合条件","删除组合")) { option ->
                                when(option) {
                                    0 -> openRelationship(branch)
                                    1 -> v2EditCondition(branch,scope()) { saveBranch(it) }
                                    2 -> saveBranches(branches+JSONObject(branch.toString()))
                                    3 -> v2CompoundEditor(null,scope(),branch) { saveBranch(CompoundConditions.reference(it)) }
                                    4 -> if(branches.size>1) {
                                        collapsedConditionBranches.remove(branch)
                                        saveBranches(branches.filterIndexed { i,_ -> i!=index })
                                    } else saveBranch(JSONObject().put("all",JSONArray()))
                                }
                            }
                        }) {
                        if(!collapsedConditionBranches.add(branch)) collapsedConditionBranches.remove(branch)
                        drawConditions()
                    }
                    block.addView(groupHeader)
                    if(!groupOpen) {
                        v2AddSection(conditions,block)
                        return@forEachIndexed
                    }
                    facts.forEachIndexed { i, fact ->
                        val row = v2ConditionTree(fact, edit = {
                            v2EditCondition(fact, scope()) { updated -> saveFacts(facts.mapIndexed { n, f -> if (n == i) updated else f }) }
                        }, menu = {
                            val logical=fact.has("all") || fact.has("any") || fact.has("not")
                            val ops=listOf("替换条件","复制","删除")+if(fact.has("compound")) listOf("解除封装") else if(logical) listOf("封装为复合条件","编辑逻辑组合") else emptyList()
                            optionsDialog("条件", ops) { option ->
                                when (option) {
                                    0 -> v2ChooseCondition(scope(), context = branch) { updated -> saveFacts(facts.mapIndexed { n, f -> if (n == i) updated else f }) }
                                    1 -> saveFacts(facts.toMutableList().apply { add(i + 1, JSONObject(fact.toString())) })
                                    2 -> saveFacts(facts.filterIndexed { n, _ -> n != i })
                                    3 -> if(fact.has("compound")) {
                                        val def=CompoundConditions.definition(root,fact.optString("compound"))?.optJSONObject("conditions")
                                        if(def!=null) saveFacts(facts.flatMapIndexed { n,f -> if(n!=i) listOf(f) else if(def.has("all")) EngineRegistry.objects(def.optJSONArray("all")).map { JSONObject(it.toString()) } else listOf(JSONObject(def.toString())) })
                                    } else v2CompoundEditor(null,scope(),fact) { id -> saveFacts(facts.mapIndexed { n,f -> if(n==i) CompoundConditions.reference(id) else f }) }
                                    4 -> v2EditCondition(fact,scope()) { updated -> saveFacts(facts.mapIndexed { n,f -> if(n==i) updated else f }) }
                                }
                            }
                        }, compactTree=true, collapsed=collapsedConditionGroups,report=report)
                        block.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(5); leftMargin = px(8) })
                    }
                    block.addView(v2TreeAdd("＋ 条件") {
                        v2ChooseCondition(scope(), context = branch) { added -> saveFacts(facts + added) }
                    }, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = px(8) })
                    v2AddSection(conditions, block)
                }
            }
            val collapsedActions=mutableSetOf<JSONObject>()
            EngineRegistry.objects(fn.optJSONArray("actions")).forEach { parent ->
                EngineRegistry.objects(parent.optJSONArray("actions")).filterTo(collapsedActions) { ActionTree.isGroup(it) }
            }
            val flowStyle=StudioStyle(this)
            val flowArt=StudioArt(this,id,draft)
            val flowDoc=root
            fun actionImage(name:String):ImageView {
                val modes=flowDoc.getJSONObject("modes")
                val frames=modes.optJSONObject(name)?.optJSONArray("keyframes")
                if(frames!=null && frames.length()>0 && flowDoc.optJSONObject("appearance")?.optBoolean("skeletonEnabled",true)!=false){
                    return flowArt.image("action/"+name){flowArt.picture(flowDoc,name,frames.length()/2)}
                }
                return ImageView(this).apply {
                    scaleType=ImageView.ScaleType.FIT_CENTER
                    bindChainThumbnail(this,name,modes)
                }
            }
            fun previewRow(entry:JSONObject,step:Int,edit:()->Unit):View {
                val strip=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
                val modes=root.getJSONObject("modes")
                val candidates=jsonStrings(entry.optJSONArray("modes"))
                candidates.forEachIndexed { n,start->
                    if(n>0)strip.addView(flowStyle.label("或",12,true,flowStyle.subtle),px(28),px(35))
                    modeChain(start,modes).forEachIndexed { j,mode->
                        if(j>0)strip.addView(flowStyle.label("›",20,true,flowStyle.accent),px(18),px(35))
                        if(modes.has(mode)){
                            strip.addView(flowStyle.tile(mode,actionImage(mode),h=46){modeDetails(mode)},px(92),-2)
                        }else strip.addView(flowStyle.label(mode,13,true,flowStyle.subtle),-2,px(35))
                    }
                }
                if(candidates.isEmpty())strip.addView(flowStyle.chip("选择动画",true){edit()})
                return HorizontalScrollView(this).apply {
                    contentDescription="第 "+step+" 项行为的动画预览"
                    isHorizontalScrollBarEnabled=false
                    addView(strip)
                }
            }
            fun drawActions() {
                actions.removeAllViews()
                val count=fn.optJSONArray("actions")?.length() ?: 0
                val report=diagnostics().function(fn,scope())
                if (scope() != "food") actions.addView(v2TreeHeader("行为","$count 项",if(actionsOpen)"" else v2FunctionSummary(fn),actionsOpen,15f,
                    help="依次执行满足条件的行为。行为可以嵌套组合，前面修改的变量可供后续行为使用。",
                    trailing=if(actionsOpen) "＋ 行为" else "›",
                    trailingDescription=if(actionsOpen) "添加行为" else "展开行为",
                    trailingClick=if(actionsOpen) ({
                        v2ChooseAction(scope(),fn.optJSONObject("conditions")) { a ->
                            fn.getJSONArray("actions").put(a); drawActions()
                        }
                    }) else null,issues=report.actions) {
                    actionsOpen=!actionsOpen; drawActions()
                })
                if(!actionsOpen && scope() != "food") return

                fun drawTree(parent: LinearLayout, owner: JSONObject, depth: Int, inherited: JSONObject?) {
                    val list=owner.optJSONArray("actions") ?: JSONArray().also { owner.put("actions",it) }
                    if(depth>48) return
                    EngineRegistry.items(list).forEachIndexed { index,item ->
                        val a=item as? JSONObject
                        if(a==null) {
                            parent.addView(v2Header("未支持的行为","移除") { list.remove(index); drawActions() })
                            return@forEachIndexed
                        }
                        val group=ActionTree.isGroup(a)
                        val card=if(group) v2Section() else LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
                        val guard=a.optJSONObject("conditions")
                        val combined=if(guard==null) inherited else JSONObject().put("all",v2Array(listOfNotNull(inherited,guard)))
                        val weighted=owner.optString("type")==ActionTree.RANDOM
                        fun editParameters() {
                            if(group || EngineRegistry.Catalog.actionDefinitions.containsKey(a.optString("type"))) {
                                val actionScope = if (scope() == "food" && FoodLifecycle.EATEN in v2EventIds(inherited)) "role" else scope()
                                v2EditAction(a,actionScope,v2QueryOutputs(inherited),inherited) { updated ->
                                    if(weighted && a.has("weight")) updated.put("weight",ActionTree.weight(a))
                                    if(collapsedActions.remove(a) && ActionTree.isGroup(updated)) collapsedActions.add(updated)
                                    list.put(index,updated); drawActions()
                                }
                            } else Toast.makeText(this,"当前版本不支持该行为，原配置已保留",Toast.LENGTH_LONG).show()
                        }
                        fun menu() {
                            val options=listOf("编辑","上移","下移","复制","删除") + if(weighted) listOf("设置权重") else emptyList()
                            optionsDialog(v2ActionLabel(a),options) { option ->
                                when(option) {
                                    0 -> editParameters()
                                    1,2 -> {
                                        val other=index+if(option==1) -1 else 1
                                        if(other in 0 until list.length()) {
                                            val tmp=list.opt(other); list.put(other,a); list.put(index,tmp)
                                        }
                                        drawActions()
                                    }
                                    3 -> {
                                        val copy=EngineRegistry.items(list).toMutableList()
                                        copy.add(index+1,JSONObject(a.toString()))
                                        owner.put("actions",v2Array(copy)); drawActions()
                                    }
                                    4 -> { list.remove(index); drawActions() }
                                    5 -> editor("选择权重",compact=true) { form ->
                                        val input=entry(form,"权重",ActionTree.weight(a).toString())
                                        input.inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                                        ({ val weight=input.text.toString().toDoubleOrNull() ?: error("请输入权重")
                                            require(weight.isFinite() && weight>0) { "权重必须大于 0" }
                                            a.put("weight",weight); drawActions() })
                                    }
                                }
                            }
                        }
                        val groupOpen=a !in collapsedActions
                        val actionType=a.optString("type")
                        val simpleTitle=when(actionType){
                            "animation.set"->v2ActionSummary(a)
                            "variable.set"->{
                                val op=a.optString("operation")
                                if(op in listOf("add","subtract")){
                                    val name=v2ReferenceLabel("self.vars."+a.optString("variable").removePrefix("self.vars."))
                                        .removeSurrounding("[","]").removeSurrounding("［","］")
                                    name+(if(op=="add")" +" else " −")+v2DisplayValue(a.opt("value"))
                                }else v2ActionSummary(a)
                            }
                            else->null
                        }
                        val title=simpleTitle?:v2ActionLabel(a)
                        val summary=listOfNotNull(
                            if(group) {
                                if(guard==null && !groupOpen) v2CompactList(ActionTree.children(a).map(::v2ActionLabel),3) else null
                            } else if(simpleTitle==null)v2ActionSummary(a).takeIf { it.isNotBlank() } else null,
                            guard?.let {
                                val compare=it.optJSONArray("compare")
                                if(compare!=null && it.length()==1 && compare.optString(0)=="[self.snapped]" &&
                                    compare.optString(1)=="==" && compare.opt(2) is Boolean)
                                    if(compare.getBoolean(2))"吸附时" else "未吸附时"
                                else v2ConditionSummary(it)
                            },
                            if(weighted) "权重 " + v2FormulaDisplay(ActionTree.weight(a)) else null).joinToString("\n")
                        val row=if(group) v2TreeHeader(v2ActionLabel(a),"${ActionTree.children(a).size} 项行为",
                            summary,groupOpen,13f,trailingClick={ menu() },issues=report.at(a)) {
                            if(!collapsedActions.add(a)) collapsedActions.remove(a)
                            drawActions()
                        } else v2EditRow(title,summary,{ editParameters() },{ menu() }).apply {
                            val body=getChildAt(0) as LinearLayout
                            if(body.childCount>1) (body.getChildAt(1) as? TextView)?.apply {
                                textSize=11f
                                setTextColor(flowStyle.subtle)
                                (layoutParams as? LinearLayout.LayoutParams)?.topMargin=px(1)
                            }
                            issueTitle(body,title,report.at(a))
                            background=null
                            minimumHeight=px(50)
                            setPadding(px(2),0,0,0)
                        }
                        val position=flowStyle.label((index+1).toString(),13,true,flowStyle.accent).apply {
                            contentDescription="行为 "+(index+1)+"，长按拖动排序"
                        }
                        row.addView(position,0,LinearLayout.LayoutParams(px(28),px(28)).apply{rightMargin=px(4)})
                        StudioOrder.bind(row,list,index){from,to->
                            if(owner.optJSONArray("actions")===list){StudioOrder.move(list,from,to);drawActions()}
                        }
                        position.setOnLongClickListener{row.performLongClick()}
                        card.addView(row)
                        if(!group){
                            card.background=studioShape(flowStyle.quiet,px(15))
                            card.setPadding(px(5),0,px(2),px(2))
                            when(a.optString("type")){
                                "animation.set"->{
                                    val only=jsonStrings(a.optJSONArray("modes")).singleOrNull()
                                    val modes=flowDoc.getJSONObject("modes")
                                    if(only!=null && modes.has(only) && modeChain(only,modes).size==1){
                                        val picture=actionImage(only).apply {
                                            setPadding(px(3),px(3),px(3),px(3))
                                            contentDescription="预览"+only
                                            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                            setOnClickListener {modeDetails(only)}
                                        }
                                        row.addView(picture,1,LinearLayout.LayoutParams(px(51),px(51)).apply{
                                            rightMargin=px(4);topMargin=px(4);bottomMargin=px(4)
                                        })
                                    }else card.addView(previewRow(a,index+1){editParameters()},-1,-2)
                                }
                                "thinking.set"->{
                                    val id=thinkingPoolJson(a).keys.firstOrNull()
                                    val quote=id?.let {root.optJSONObject("thinkings")?.optJSONObject(it)?.optString("text")}
                                    if(!quote.isNullOrBlank()&&a.optString("policy")!="off")
                                        card.addView(flowStyle.chip("“"+quote+"”"){editParameters()},-1,-2)
                                }
                            }
                        }
                        if(group && a !in collapsedActions) {
                            val children=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(if(depth<3) px(7) else 0,0,0,0) }
                            drawTree(children,a,depth+1,combined)
                            children.addView(v2TreeAdd("＋ 行为") {
                                if(depth>=48) return@v2TreeAdd
                                v2ChooseAction(scope(),combined) { child -> a.getJSONArray("actions").put(child); drawActions() }
                            })
                            card.addView(children)
                        }
                        parent.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=px(5) })
                    }
                }
                if (scope() == "food") {
                    listOf(FoodLifecycle.CREATED, FoodLifecycle.EATEN).forEach { event ->
                        val stage = FoodLifecycle.stage(fn, event)
                        val card = v2Section()
                        val eventCondition = FoodLifecycle.event(event)
                        card.addView(v2Header(FoodLifecycle.stageLabel(event), "＋ 行为") {
                            v2ChooseAction("food", eventCondition) { child -> stage.getJSONArray("actions").put(child); drawActions() }
                        })
                        if (event == FoodLifecycle.EATEN) card.addView(v2Note("作用对象：吃掉该食物的角色"))
                        drawTree(card, stage, 0, eventCondition)
                        actions.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(5) })
                    }
                } else drawTree(actions,fn,0,fn.optJSONObject("conditions"))
            }
            drawConditions(); drawActions()
            v2AddSection(form, conditions)
            val continuationCard = v2Section()
            fun drawContinuation() {
                continuationCard.removeAllViews()
                val header=v2Header("持续动画条件", fn.optJSONObject("continuation")?.let(::v2ConditionLabel) ?: "未设置") {
                    v2EditCondition(fn.optJSONObject("continuation") ?: JSONObject().put("all", JSONArray()), scope()) {
                        fn.put("continuation", it); drawContinuation(); redrawOther()
                    }
                }
                val issues=diagnostics().function(fn,scope()).other
                if(issues.isNotEmpty()) issueBadge(header,"持续动画条件",issues)
                continuationCard.addView(header)
                if (fn.has("continuation")) continuationCard.addView(button("移除持续条件") { fn.remove("continuation"); drawContinuation(); redrawOther() })
            }
            drawContinuation()
            v2AddSection(form, actions)
            val configuredExtras = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            form.addView(configuredExtras)
            val otherCard = v2Section()
            var otherOpen = false
            fun drawOther() {
                // Reparent the existing controls so unsaved values survive collapsing.
                configuredExtras.removeAllViews(); otherCard.removeAllViews()
                if (scope() == "food") { otherCard.visibility = View.GONE; return }
                (probabilityCard.parent as? android.view.ViewGroup)?.removeView(probabilityCard)
                (continuationCard.parent as? android.view.ViewGroup)?.removeView(continuationCard)
                val hasProbability = (probability as? Number)?.toDouble() != 1.0
                val supportsContinuation = scope() != "food"
                val hasContinuation = supportsContinuation && fn.has("continuation")
                fun styleExtra(card: LinearLayout, nested: Boolean) {
                    card.background = if (nested) null else v2Section().background
                    card.setPadding(px(if (nested) 0 else 8), px(if (nested) 0 else 6), px(if (nested) 0 else 8), px(if (nested) 0 else 6))
                }
                styleExtra(probabilityCard, !hasProbability)
                styleExtra(continuationCard, !hasContinuation)
                if (hasProbability) v2AddSection(configuredExtras, probabilityCard)
                if (hasContinuation) v2AddSection(configuredExtras, continuationCard)
                otherCard.visibility = if (hasProbability && (!supportsContinuation || hasContinuation)) View.GONE else View.VISIBLE
                otherCard.addView(v2Header("其他配置", if (otherOpen) "收起" else "展开") { otherOpen = !otherOpen; drawOther() })
                if (otherOpen) {
                    if (!hasProbability) { v2ShortDivider(otherCard); otherCard.addView(probabilityCard) }
                    if (supportsContinuation && !hasContinuation) { v2ShortDivider(otherCard); otherCard.addView(continuationCard) }
                }
            }
            redrawOther = { drawOther() }
            drawOther(); v2AddSection(form, otherCard)
            v2RefreshVariableReferencesOnReturn(form) { drawProbability(); drawConditions(); drawActions(); drawContinuation(); drawOther() }
            switchScope = { next ->
                if (next != currentScope && next in labels) {
                    fn.put("probability", probability)
                    openByScope[currentScope] = conditionsOpen
                    actionOpenByScope[currentScope] = actionsOpen
                    currentScope = next
                    fn = drafts.getOrPut(next) { emptyDraft(next) }
                    if (next == "food" && groups.isEmpty()) { groups = listOf("食物"); redrawGroups(); redrawStatus(groups) }
                    probability = fn.opt("probability") ?: 1.0
                    conditionsOpen = openByScope[next] ?: true
                    actionsOpen = actionOpenByScope[next] ?: true
                    scopeControl.text = labels.getValue(next) + "  ▾"
                    scopeControl.contentDescription = "适用对象：${labels.getValue(next)}"
                    drawProbability(); drawConditions(); drawActions(); drawContinuation(); drawOther()
                    (form.parent as? ScrollView)?.scrollTo(0, 0)
                }
            }
            ({
                val title = name.trim(); require(title.isNotBlank()) { "请输入功能名称" }
                if (key == null || currentScope != originalScope) require(fn.optJSONObject("conditions")?.optJSONArray("all")?.length() != 0) { "请至少添加一个条件" }
                fn.put("name",title).put("scope",scope()).put("probability",if (scope() == "food") 1.0 else probability)
                    .put("groups", v2Array(groups)).put("enabled",enabled).put("platform",platform)
                // Keep abnormal references editable; the diagnostics show their exact locations.
                if (RoleSettingCapabilities.hasInitialization(fn.optJSONObject("conditions")?.let(::v2ExpandedCondition))) require(ActionTree.leaves(fn.optJSONArray("actions")).all { it.optString("type") in RoleSettingCapabilities.initializationActions }) { "实例初始化仅支持修改角色设置和大小" }
                if (key == null || currentScope != originalScope) {
                    val issues = EngineRegistry.Catalog.inspectFunction(v2ExpandedFunction(fn), root.optJSONObject("variables")).filterNot { it == "未配置行为" }
                    require(issues.isEmpty()) { issues.joinToString("；") }
                }
                val pendingRules = pendingRules()
                change { j ->
                    require(key==null || j.getJSONObject("functions").optJSONObject(key)?.toString()==original) { "该功能已在其他窗口修改，请关闭后重新编辑" }
                    if (key != null && currentScope != originalScope) {
                        // The old domain cannot reference a function that now runs on another object.
                        v2Entries(j, "rules").forEach { (_, rule) ->
                            if (v2RuleScope(rule) == currentScope) return@forEach
                            for (field in listOf("exclude", "order")) rule.optJSONArray(field)?.let {
                                rule.put(field, v2Array(jsonStrings(it).filter { id -> id != draftId }))
                            }
                            rule.optJSONArray("selection")?.let { arr ->
                                val groups = EngineRegistry.objects(arr).mapNotNull { group ->
                                    val members = EngineRegistry.items(group.optJSONArray("functions"))
                                    val kept = members.filter { item -> (if (item is JSONObject) item.optString("id") else item) != draftId }
                                    if (kept.size == members.size) group
                                    else if (kept.size < 2) null else group.put("functions", v2Array(kept))
                                }
                                rule.put("selection", v2Array(groups))
                            }
                        }
                    }
                    j.getJSONObject("functions").put(draftId, fn)
                    if (scope() == "food") {
                        val folders = jsonStrings(j.optJSONArray("functionGroups"))
                        if (groups.contains("食物") && "食物" !in folders) j.put("functionGroups", v2Array(folders + "食物"))
                    }
                    if (pendingRules.isNotEmpty()) {
                        val rules = j.optJSONObject("rules") ?: JSONObject().also { j.put("rules",it) }
                        pendingRules.forEach { (id, rule) ->
                            require(root.optJSONObject("rules")?.optJSONObject(id)?.toString() == ruleBaseline[id]) { "执行关系已在其他窗口修改，请重新编辑" }
                            if (rule == null) rules.remove(id)
                            else {
                                val condition = rule.getJSONObject("conditions")
                                val same = v2Entries(j,"rules").firstOrNull { (other,r) -> other != id &&
                                    r.optString("scope") == rule.optString("scope") &&
                                    r.optJSONObject("conditions")?.let { v2SameScene(it,condition) } == true && !pendingRules.containsKey(other) }
                                require(same == null) { "已有相同条件组合的规则，请重新编辑" }
                                rules.put(id,rule)
                            }
                        }
                    }
                }
            })
        }
        val heading = dialog.findViewById<TextView>(R.id.tv_title)
        fun refreshHeading() {
            val title = name.ifBlank { "新建功能" }
            val label = android.text.SpannableString("$title  ✎")
            label.setSpan(android.text.style.UnderlineSpan(), 0, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            heading.text = label
        }
        heading.setOnClickListener {
            editor("重命名功能", compact = true, renameLayout = true) { form ->
                val field = entry(form, "功能名称", name, compact = true)
                ({
                    val updated = field.text.toString().trim()
                    require(updated.isNotBlank()) { "请输入功能名称" }
                    name = updated
                    refreshHeading()
                })
            }
        }
        refreshHeading()
    }
    private fun v2EventIds(node: JSONObject?): Set<String> {
        node?.optJSONObject("proximity")?.let { return when(it.optString("mode")) { "leave" -> setOf("role.nearLeft"); "enter" -> setOf("role.nearEntered"); else -> emptySet() } }
        if (node == null) return emptySet()
        node.optJSONObject("signal")?.let { return setOf(it.optString("event")) }
        return buildSet {
            node.optString("event").takeIf { it.isNotBlank() }?.let { add(it) }
            for (kind in listOf("all", "any")) EngineRegistry.objects(node.optJSONArray(kind)).forEach { addAll(v2EventIds(it)) }
            // A negated event does not supply a payload.
        }
    }

    private fun v2GroupedPicker(title: String, groups: Map<String, List<Pair<String, JSONObject>>>,
                                direct: Set<String> = emptySet(),
                                opensDetails: (JSONObject) -> Boolean = { true },
                                dynamicGroups: (() -> Map<String,List<Pair<String,JSONObject>>>)?=null,
                                manage: ((()->Unit)->Unit)?=null,
                                choose: (JSONObject, () -> Unit) -> Unit) {
        lateinit var dialog: android.app.Dialog
        dialog = editor(title, readOnly = true) { form ->
            val opened = mutableSetOf<String>()
            val expandedItems = mutableSetOf<String>()
            val search = EditText(this).apply {
                hint = "搜索"
                setSingleLine(true)
                textSize = 14f
                inputType = InputType.TYPE_CLASS_TEXT
            }
            form.addView(search, LinearLayout.LayoutParams(-1,px(44)))
            val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            form.addView(content)
            fun select(node: JSONObject) { choose(node) { dialog.dismiss() } }
            fun matchesSelf(name: String, node: JSONObject, term: String): Boolean =
                term.isBlank() || name.contains(term,true) || node.optString("pickerSearch").contains(term,true)
            fun matches(name: String, node: JSONObject, term: String): Boolean {
                if (matchesSelf(name,node,term)) return true
                return EngineRegistry.objects(node.optJSONArray("pickerChildren")).any { matches(it.optString("label"),it.getJSONObject("node"),term) }
            }
            fun item(name: String, node: JSONObject, term: String): LinearLayout {
                val result = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val children = EngineRegistry.objects(node.optJSONArray("pickerChildren"))
                val key = node.toString()
                val branch = children.isNotEmpty()
                val row = v2EditRow(name, edit = {
                    if(branch) {
                        if (!expandedItems.add(key)) expandedItems.remove(key)
                        val childBox = result.getChildAt(1)
                        childBox.visibility = if(key in expandedItems || term.isNotBlank()) View.VISIBLE else View.GONE
                        ((result.getChildAt(0) as LinearLayout).getChildAt(1) as TextView).text = if(childBox.visibility==View.VISIBLE) "▾" else "▸"
                    } else select(node)
                })
                if (!branch) {
                    val body = row.getChildAt(0) as LinearLayout
                    body.removeViewAt(0)
                    body.addView(v2TitleWithHelp(name, v2PickerHelp(node), 13f), 0)
                }
                (row.getChildAt(1) as TextView).apply {
                    text = if(branch) { if(key in expandedItems || term.isNotBlank()) "▾" else "▸" } else if(opensDetails(node)) "›" else "○"
                    contentDescription = if (branch) "展开分类" else if (opensDetails(node)) "打开详细设置" else "直接确认选择"
                }
                result.addView(row)
                if(branch) {
                    val nested = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        visibility = if(key in expandedItems || term.isNotBlank()) View.VISIBLE else View.GONE
                        setPadding(px(12),0,0,0)
                    }
                    children.forEach { child ->
                        val label = child.optString("label")
                        val value = child.getJSONObject("node")
                        val childTerm = if (matchesSelf(name,node,term)) "" else term
                        if(matches(label,value,childTerm)) nested.addView(item(label,value,childTerm))
                    }
                    result.addView(nested)
                }
                return result
            }
            fun redraw() {
                content.removeAllViews()
                val term = search.text.toString().trim()
                (dynamicGroups?.invoke() ?: groups).forEach { (group, items) ->
                    val visible = items.filter { term.isBlank() || group.contains(term,true) || matches(it.first,it.second,term) }
                    if(visible.isEmpty()) return@forEach
                    val section = v2Section()
                    val expanded = group in direct || group in opened || term.isNotBlank()
                    section.addView(v2Header(group, if(expanded) "收起" else "${visible.size} 项") {
                        if(group !in direct) { if (!opened.add(group)) opened.remove(group); redraw() }
                    })
                    if(expanded) visible.forEach { (name,node) -> section.addView(item(name,node,if(group.contains(term,true)) "" else term)) }
                    else section.addView(v2Text(v2CompactList(visible.map { it.first },3),12f).apply { setTextColor(getColor(R.color.cp_note)) })
                    v2AddSection(content,section)
                }
            }
            if(manage!=null) form.addView(v2Text("复合条件管理  ›",12f).apply {
                gravity=Gravity.END; setTextColor(getColor(R.color.cp_note)); setPadding(px(8),px(10),px(8),px(8))
                setOnClickListener { manage.invoke { redraw() } }
            })
            search.addTextChangedListener(object: android.text.TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { redraw() }
                override fun afterTextChanged(s:android.text.Editable?) {}
            })
            redraw()
            ({})
        }
    }
    private fun v2PickerBranch(items: List<Pair<String,JSONObject>>): JSONObject =
        JSONObject().put("pickerChildren",JSONArray().apply { items.forEach { (label,node) -> put(JSONObject().put("label",label).put("node",node)) } })

    private fun v2PickerHelp(node: JSONObject): String {
        val catalog = EngineRegistry.Catalog
        if(node.has("compound")) return v2CompoundHelp(node.optString("compound"))
        if (node.has("pickerChildren")) return "选择其中需要判断的属性或角色设置。"
        when (node.optString("pickerFamily")) {
            "角色位置" -> return "判断角色的横向或纵向位置，可使用坐标或位置比例。"
            "移动速度" -> return "判断角色当前的合速度、横向速度或纵向速度。"
            "显示尺寸" -> return "判断角色在屏幕上的显示宽度或高度。"
            "充电状态变化" -> return "选择开始充电或停止充电时触发。"
            "输入法状态变化" -> return "选择输入法弹出或收起时触发。"
            "应用进出" -> return "进入或离开指定应用时触发。"
        }
        if (node.has("edgeDistance")) return "判断角色与活动边缘的距离，可选择进入、离开或处于范围内。"
        if (node.has("timeRange")) return "判断手机当前时间是否处于指定范围，支持跨午夜。"
        if (node.has("timerState")) return "读取本角色指定倒计时的状态或剩余时间。"
        if (node.optJSONObject("signal")?.optString("event")=="environment.appCurrent") return "判断当前手机前台应用，需要启用无障碍服务。"
        if (node.has("signal")) {
            val signal = node.getJSONObject("signal")
            if (signal.optString("event") == "input.clicks" && node.optBoolean("pickerImmediate")) {
                exactClickCount(signal)?.let { return "连续点击角色 $it 次时触发。" }
            }
            return catalog.help(signal.optString("event"))
        }
        if (node.has("event")) return catalog.help(node.optString("event"))
        if (node.optString("type") == "config.set") RoleSettingCapabilities.help(node.optString("setting"), modify = true)?.let { return it }
        if (ActionTree.isGroup(node)) return ActionTree.help(node.optString("type"))
        if (node.has("type")) return catalog.help(node.optString("type"))
        if (node.has("all")) return "组合中的所有条件都满足时，组合才满足。"
        if (node.has("any")) return "组合中至少有一个条件满足时，组合即满足。"
        if (node.has("not")) return "所选条件不满足时成立。"
        if (node.has("proximity")) return "判断其他角色是否进入、离开或处于指定距离范围，可保存对应角色。"
        if (node.has("query")) return "判断是否存在符合指定条件的对象，可将找到的对象保存至变量。"
        if (node.optBoolean("newUserVariable") || node.optBoolean("new")) return "创建素材包的自定义变量。同一素材包的不同角色分别保存各自的变量值。"
        val id = node.optJSONArray("compare")?.optString(0)?.removeSurrounding("[", "]") ?: node.optString("id")
        if (id.startsWith("self.vars.")) {
            val parts = id.removePrefix("self.vars.").split(".")
            if (parts.size > 1) return catalog.help("property." + parts.drop(1).joinToString("."))
            val variable = root.optJSONObject("variables")?.optJSONObject(parts.first())
            return "读取当前角色的「${v2VariableName(parts.first())}」变量值。初始值：${v2DisplayValue(variable?.opt("default"))}。"
        }
        if (id.startsWith("event.")) return catalog.help(id)
        if (id in catalog.variableDefinitions) return catalog.help(id)
        return catalog.help("property." + id.substringAfter("."))
    }
    private fun v2OrderedGroups(groups: Map<String, List<Pair<String, JSONObject>>>, order: List<String>): Map<String, List<Pair<String, JSONObject>>> =
        (order + groups.keys.filter { it !in order }).distinct().mapNotNull { key -> groups[key]?.let { key to it } }.toMap(linkedMapOf())

    private fun signalFilter(key: String, value: Any, op: String = "==") =
        JSONObject().put("compare", JSONArray().put("[event.$key]").put(op).put(value))
    private fun signalValue(signal: JSONObject, key: String): Any? =
        EngineRegistry.objects(signal.optJSONArray("filters")).mapNotNull { it.optJSONArray("compare") }
            .firstOrNull { it.optString(0) == "[event.$key]" }?.opt(2)
    private fun clickCountLabel(count: Int): String = when(count) {
        1 -> "单击角色"
        2 -> "双击角色"
        3 -> "三击角色"
        4 -> "四击角色"
        else -> "连续点击角色 $count 次"
    }
    private fun exactClickCount(signal: JSONObject): Int? {
        val filter = EngineRegistry.objects(signal.optJSONArray("filters")).mapNotNull { it.optJSONArray("compare") }
            .singleOrNull { it.optString(0) == "[event.count]" && it.optString(1) == "==" } ?: return null
        val value = filter.opt(2) as? Number ?: return null
        val count = value.toInt()
        return count.takeIf { it > 0 && value.toDouble() == it.toDouble() }
    }
    private fun signalLabel(signal: JSONObject): String {
        val event = signal.optString("event")
        if (event == "config.changed") {
            val key = signalValue(signal,"setting")?.toString()
            val name = RoleSettingCapabilities.entries[key]?.label ?: "设置"
            return name + when (signalValue(signal,"newValue")) { true -> "被开启时"; false -> "被关闭时"; else -> "发生变化时" }
        }
        val title=EngineRegistry.Catalog.eventDefinitions[event]?.name ?: event
        return when(event) {
            "input.clicks" -> exactClickCount(signal)?.let(::clickCountLabel) ?: "点击角色"
            "physics.edgeEntered","physics.edgeLeft" -> title + " · " + edgeName(signalValue(signal,"edge")?.toString().orEmpty()) + " · " + (signalValue(signal,"threshold") ?: 100) + " " + signal.optString("unit","rw")
            "input.holdReached","input.holdReleased" -> title + " · " + (signalValue(signal,"seconds") ?: 0.5) + " 秒"
            "food.unreachable" -> title + " · " + (signalValue(signal,"seconds") ?: 3) + " 秒"
            "time.minute" -> "到达 " + formatMinute((signalValue(signal,"minute") as? Number)?.toInt() ?: 0)
            "timer.ended" -> "倒计时「" + (signalValue(signal,"timer") ?: "") + "」结束"
            "environment.appEntered","environment.appLeft" -> title + " · " + (signalValue(signal,"package")?.toString()?.let(::appLabel) ?: "任意应用")
            "environment.appChanged" -> title+" · "+(signalValue(signal,"oldPackage")?.toString()?.let(::appLabel) ?: "任意应用")+" → "+(signalValue(signal,"package")?.toString()?.let(::appLabel) ?: "任意应用")
            "food.consumed" -> title+" · "+listOf("name","art","definitionId","mode","packName","ownerName").mapNotNull {signalValue(signal,"food.$it")}.joinToString(" · ").ifBlank { "任意食物" }
            "menu.actionSelected" -> title+" · "+(signalValue(signal,"mode") ?: "任意动作")
            "physics.bounce","physics.throwEnded" -> title + ((signalValue(signal,if(event=="physics.bounce") "side" else "landingSide") as? Number)?.toInt()?.let { " · "+listOf("下边","左边","右边","上边").getOrElse(it) { "未知边缘" } } ?: "")
            "environment.orientationChanged" -> title + when(signalValue(signal,"orientation")) { "portrait" -> " · 竖屏"; "landscape" -> " · 横屏"; else -> "" }
            "movement.targetReached","movement.targetLost" -> title + ((signalValue(signal,"target.name") ?: signalValue(signal,"target.packName"))?.let { " · $it" } ?: "")
            else -> title
        }
    }
    private fun edgeName(edge:String) = mapOf("left" to "左边","right" to "右边","top" to "上边","bottom" to "下边")[edge] ?: edge
    private fun formatMinute(minute:Int) = "%02d:%02d".format(java.util.Locale.ROOT,minute/60,minute%60)
    private fun parseMinute(value:String):Int {
        val p=value.trim().split(":"); require(p.size==2) { "请输入 HH:mm" }
        val h=p[0].toIntOrNull() ?: error("小时无效"); val m=p[1].toIntOrNull() ?: error("分钟无效")
        require(h in 0..23 && m in 0..59) { "时间无效" }; return h*60+m
    }
    private fun appLabel(pkg:String):String = if(pkg.isBlank()) "未选择" else runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg,0)).toString() }.getOrDefault(pkg)
    private fun chooseAuthoredSetting(includeAppearance:Boolean=true,done:(String)->Unit) {
        val groups=RoleSettingCapabilities.entries.values.filter { includeAppearance || it.key !in setOf("scale","alpha") }.groupBy { RoleSettingCapabilities.group(it) }.mapValues { (_,defs) ->
            defs.map { d -> d.label to JSONObject().put("id","self.config."+d.key).put("setting",d.key) }
        }
        v2GroupedPicker("选择设置项",groups,opensDetails={false}) { node,finish -> done(node.optString("setting")); finish() }
    }
    private fun editSignal(signal: JSONObject, done: (JSONObject) -> Unit) {
        val event = signal.optString("event")
        if(event!="config.changed") { editOtherSignal(signal,done); return }
        editor("设置发生变化",compact = true) { form ->
            val settings = RoleSettingCapabilities.entries.values.toList()
            var chosen = signalValue(signal,"setting")?.toString()?.takeIf { it in RoleSettingCapabilities.entries } ?: settings.first().key
            var mode = when (signalValue(signal,"newValue")) { true -> "on"; false -> "off"; else -> "any" }
            val card = v2Section()
            val captureCard=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            var captureSignal=JSONObject(signal.toString())
            var captures:()->JSONObject={JSONObject()}
            fun draw() {
                card.removeAllViews()
                val def = RoleSettingCapabilities.entries.getValue(chosen)
                card.addView(v2HelpRow("设置项",def.label,RoleSettingCapabilities.help(chosen).orEmpty()) { chooseAuthoredSetting {
                    val oldType=RoleSettingCapabilities.entries.getValue(chosen).type
                    val saved=captures()
                    chosen=it; mode="any"
                    if(oldType==RoleSettingCapabilities.entries.getValue(chosen).type) captureSignal.put("capture",saved) else captureSignal.remove("capture")
                    draw()
                } })
                if (def.type == "boolean") card.addView(v2Header("触发方式", mapOf("on" to "被开启时","off" to "被关闭时","any" to "发生变化时").getValue(mode)) {
                    optionsDialog("触发方式",listOf("发生变化时","被开启时","被关闭时")) { i -> captureSignal.put("capture",captures()); mode=listOf("any","on","off")[i]; draw() }
                })
                captureCard.removeAllViews()
                captures=v2EventCaptures(captureCard,captureSignal,def.type)
            }
            draw(); v2AddSection(form,card); form.addView(captureCard)
            ({ val filters=JSONArray().put(signalFilter("setting",chosen)); if (mode!="any") filters.put(signalFilter("newValue",mode=="on"))
                val result=JSONObject().put("event",event).put("filters",filters); val saved=captures(); if(saved.length()>0) result.put("capture",saved)
                done(JSONObject().put("signal",result)) })
        }
    }
    private fun timerNameEntry(form:LinearLayout,initial:String):EditText {
        val input=entry(form,"倒计时名称",initial)
        val names=linkedSetOf<String>()
        fun visit(value:Any?) {
            when(value) {
                is JSONObject -> {
                    if(value.optString("type").startsWith("timer.")) value.optString("timer").takeIf(RoleAutomation::validTimerName)?.let(names::add)
                    value.optJSONObject("timerState")?.optString("name")?.takeIf(RoleAutomation::validTimerName)?.let(names::add)
                    value.optJSONObject("signal")?.takeIf { it.optString("event")=="timer.ended" }?.let { signalValue(it,"timer")?.toString()?.takeIf(RoleAutomation::validTimerName)?.let(names::add) }
                    value.keys().forEach { visit(value.opt(it)) }
                }
                is JSONArray -> for(i in 0 until value.length()) visit(value.opt(i))
            }
        }
        visit(root.opt("functions"))
        if(names.isNotEmpty()) form.addView(v2Header("引用已有倒计时","选择") { optionsDialog("选择倒计时",names.toList()) { i -> input.setText(names.elementAt(i)) } })
        return input
    }
    private fun v2ApplicationChoice(form:LinearLayout,label:String,initial:String,allowAny:Boolean):()->String {
        var pkg=initial
        val card=v2Section()
        fun draw() {
            card.removeAllViews()
            card.addView(v2Header(label,if(pkg.isBlank() && allowAny) "任意应用" else appLabel(pkg)) {
                val intent=android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                val apps=packageManager.queryIntentActivities(intent,0).distinctBy { it.activityInfo.packageName }.sortedBy { it.loadLabel(packageManager).toString() }
                val options=(if(allowAny) listOf("任意应用") else emptyList())+apps.map { it.loadLabel(packageManager).toString() }+"手动填写包名"
                optionsDialog("选择应用",options) { i ->
                    val n=i-if(allowAny) 1 else 0
                    if(n<0) { pkg=""; draw() }
                    else if(n<apps.size) { pkg=apps[n].activityInfo.packageName; draw() }
                    else editor("应用包名",compact=true) { box -> val input=entry(box,"包名",pkg); ({ pkg=input.text.toString().trim(); draw() }) }
                }
            })
        }
        draw(); v2AddSection(form,card)
        return { pkg }
    }
    private fun v2TimeEntry(form:LinearLayout,label:String,initial:String):EditText {
        val input=entry(form,label,initial)
        input.isFocusable=false
        input.setOnClickListener {
            val minute=runCatching { parseMinute(input.text.toString()) }.getOrDefault(0)
            android.app.TimePickerDialog(this,{ _,h,m -> input.setText(formatMinute(h*60+m)) },minute/60,minute%60,true).apply {
                setCanceledOnTouchOutside(false)
            }.show()
        }
        return input
    }
    private fun editOtherSignal(signal:JSONObject,done:(JSONObject)->Unit) {
        val event=signal.optString("event")
        val appTransition = event in setOf("environment.appEntered","environment.appLeft")
        editor(when {
            appTransition -> "应用进出"
            event == "environment.appCurrent" -> "当前处于指定应用"
            else -> EngineRegistry.Catalog.eventDefinitions[event]?.name ?: "条件"
        },compact=true) { form ->
            val eventChoice = if (appTransition) v2Select(form,"触发方式",listOf("environment.appEntered","environment.appLeft"),
                listOf("进入应用","离开应用"),event) else ({ event })
            val filters=JSONArray()
            var signalUnit=signal.optString("unit",if(signal.optJSONArray("filters")==null) "px" else "rw")
            var collect:()->Unit={}
            when(event) {
                "food.consumed","food.eaten","food.unreachable" -> {
                val labels=linkedMapOf("name" to "食物名称","art" to "食物外观","definitionId" to "食物功能 ID",
                    "mode" to "食物动画","packName" to "素材包名称","ownerName" to "所属角色")
                form.addView(v2Note("留空表示不限。多个条件同时满足时触发。"))
                val original=EngineRegistry.objects(signal.optJSONArray("filters")).toList()
                val keys=labels.keys.map { "[event.food.$it]" }
                val fields=labels.mapValues { (key,title)->
                    val before=original.firstOrNull { val c=it.optJSONArray("compare")
                        c?.optString(0)=="[event.food.$key]"&&c.optString(1)=="==" }
                    entry(form,title,before?.optJSONArray("compare")?.optString(2).orEmpty())
                }
                form.addView(button("选择预装或自定义食物") {
                    val arts=FoodArt.stock + EngineRegistry.objects(root.optJSONArray("foodImages")).map {it.optString("id")}
                    optionsDialog("食物外观",arts.map {FoodArt.label(this,root,it)}) { fields.getValue("art").setText(arts[it]) }
                })
                collect={
                    original.forEach { item->
                        val c=item.optJSONArray("compare")
                        if(c==null||c.optString(0) !in keys||c.optString(1)!="==")filters.put(item)
                    }
                    fields.forEach { (k,v)->v.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        filters.put(signalFilter("food.$k",it))
                    }}
                }
            }
            "menu.actionSelected" -> {
                    val names=listOf("")+root.optJSONObject("modes")?.keys()?.asSequence()?.toList().orEmpty()
                    val pick=v2Select(form,"菜单动作",names,names.map { it.ifBlank { "任意动作" } },signalValue(signal,"mode")?.toString().orEmpty())
                    collect={ if(pick().isNotBlank()) filters.put(signalFilter("mode",pick())) }
                }
                "physics.bounce","physics.throwEnded" -> {
                    val field=if(event=="physics.bounce") "side" else "landingSide"
                    val keys=listOf("","0","1","2","3")
                    val pick=v2Select(form,"边缘",keys,listOf("任意边缘","下边","左边","右边","上边"),signalValue(signal,field)?.toString().orEmpty())
                    collect={ if(pick().isNotBlank()) filters.put(signalFilter(field,pick().toInt())) }
                }
                "environment.orientationChanged" -> {
                    val pick=v2Select(form,"变化后方向",listOf("","portrait","landscape"),listOf("任意方向","竖屏","横屏"),signalValue(signal,"orientation")?.toString().orEmpty())
                    collect={ if(pick().isNotBlank()) filters.put(signalFilter("orientation",pick())) }
                }
                "movement.targetReached","movement.targetLost" -> {
                    val target=v2Select(form,"目标",listOf("any","name","pack"),listOf("任意目标","指定名称","指定素材包"),when { signalValue(signal,"target.name")!=null->"name"; signalValue(signal,"target.packName")!=null->"pack"; else->"any" })
                    val input=entry(form,"名称",(signalValue(signal,"target.name") ?: signalValue(signal,"target.packName"))?.toString().orEmpty())
                    val spinner=(form.getChildAt(0) as LinearLayout).getChildAt(1) as Spinner
                    fun refresh() { formFieldOf(input).visibility=if(target()=="any") View.GONE else View.VISIBLE }
                    spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                        override fun onNothingSelected(parent:AdapterView<*>?) {}
                        override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) { refresh() }
                    }
                    refresh()
                    collect={ if(target()!="any") filters.put(signalFilter(if(target()=="name") "target.name" else "target.packName",input.text.toString().trim().also { require(it.isNotBlank()) })) }
                }
                "environment.appChanged" -> {
                    val from=v2ApplicationChoice(form,"原应用",signalValue(signal,"oldPackage")?.toString().orEmpty(),true)
                    val to=v2ApplicationChoice(form,"新应用",signalValue(signal,"package")?.toString().orEmpty(),true)
                    collect={ if(from().isNotBlank()) filters.put(signalFilter("oldPackage",from())); if(to().isNotBlank()) filters.put(signalFilter("package",to())) }
                }
                "input.clicks" -> {
                    val input=entry(form,"连续点击次数",(signalValue(signal,"count") ?: 1).toString())
                    input.inputType=InputType.TYPE_CLASS_NUMBER
                    collect={ val n=input.text.toString().toIntOrNull() ?: error("请输入次数"); require(n in 1..99); filters.put(signalFilter("count",n)) }
                }
                "food.unreachable" -> {
                    val input=entry(form,"持续时间（秒）",(signalValue(signal,"seconds") ?: 3).toString())
                    input.inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    collect={ val n=input.text.toString().toDoubleOrNull() ?: error("请输入时长"); require(n in 0.1..3600.0) { "时长需在 0.1～3600 秒之间" }; filters.put(signalFilter("seconds",n)) }
                }
                "input.holdReached","input.holdReleased" -> {
                    val input=entry(form,if(event=="input.holdReached") "达到时长（秒）" else "至少按住（秒）",(signalValue(signal,"seconds") ?: 0.5).toString())
                    input.inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    collect={ val n=input.text.toString().toDoubleOrNull() ?: error("请输入时长"); require(n in 0.1..60.0); filters.put(signalFilter("seconds",n,if(event=="input.holdReached") "==" else ">=")) }
                }
                "physics.edgeEntered","physics.edgeLeft" -> {
                    val keys=listOf("left","right","top","bottom")
                    val edge=v2Select(form,"活动边缘",keys,keys.map(::edgeName),signalValue(signal,"edge")?.toString() ?: "bottom")
                    val input=entry(form,"距离",(signalValue(signal,"threshold") ?: if(signalUnit=="px") 100 else 1).toString())
                    input.inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    val unit=v2Select(form,"单位",listOf("px","rw"),listOf("px","rw"),signalUnit)
                    collect={ val n=input.text.toString().toDoubleOrNull() ?: error("请输入距离"); require(n.isFinite() && n>=0) { "距离无效" }; signalUnit=unit(); filters.put(signalFilter("edge",edge())).put(signalFilter("threshold",n)) }
                }
                "time.minute" -> {
                    val input=v2TimeEntry(form,"时间",formatMinute((signalValue(signal,"minute") as? Number)?.toInt() ?: 420))
                    collect={ filters.put(signalFilter("minute",parseMinute(input.text.toString()))) }
                }
                "timer.ended" -> {
                    val input=timerNameEntry(form,signalValue(signal,"timer")?.toString().orEmpty())
                    collect={ val name=input.text.toString().trim(); require(RoleAutomation.validTimerName(name)) { "请输入有效名称（不含 . 或方括号）" }; filters.put(signalFilter("timer",name)) }
                }
                "environment.appEntered","environment.appLeft","environment.appCurrent" -> {
                    val app=v2ApplicationChoice(form,"应用",signalValue(signal,"package")?.toString().orEmpty(),event!="environment.appCurrent")
                    form.addView(v2Note(if(event=="environment.appCurrent") "需要开启无障碍服务。" else "需要开启无障碍服务。应用切换时触发。"))
                    collect={ if(app().isNotBlank()) filters.put(signalFilter("package",app())) else require(event!="environment.appCurrent") { "请选择应用" } }
                }
                else -> collect={ EngineRegistry.objects(signal.optJSONArray("filters")).forEach { filters.put(it) } }
            }
            val captures=v2EventCaptures(form,signal)
            ({ collect(); if(event=="environment.appCurrent") done(RoleAutomation.compare("self.appPackage","==",filters.getJSONObject(0).getJSONArray("compare").get(2))) else {
                val result=JSONObject().put("event",eventChoice()).put("filters",filters); val saved=captures(); if(saved.length()>0) result.put("capture",saved)
                if(event in setOf("physics.edgeEntered","physics.edgeLeft")) result.put("unit",signalUnit)
                done(JSONObject().put("signal",result))
            } })
        }
    }
    private fun editTimeRange(node:JSONObject,done:(JSONObject)->Unit) {
        val old=node.optJSONObject("timeRange")
        editor("当前时间范围",compact=true) { form ->
            val start=v2TimeEntry(form,"开始时间",formatMinute(old?.optInt("start",1380) ?: 1380))
            val end=v2TimeEntry(form,"结束时间",formatMinute(old?.optInt("end",420) ?: 420))
            form.addView(v2Note("结束时间早于开始时间时，时间范围跨越午夜。"))
            ({ done(JSONObject().put("timeRange",JSONObject().put("start",parseMinute(start.text.toString())).put("end",parseMinute(end.text.toString())))) })
        }
    }
    private fun editLeapAction(original:JSONObject,scope:String,locals:List<String>,context:JSONObject?,done:(JSONObject)->Unit) {
        val a=JSONObject(original.toString())
        editor("飞跃",compact=true) { form ->
            val mode=v2Select(form,"目标",listOf("random","edge","object"),listOf("随机其他边缘","指定边缘","指定对象"),if(a.optString("type")=="physics.leapTo") "object" else if(a.optString("target") in setOf("bottom","left","right","top")) "edge" else "random")
            val sides=listOf("bottom","left","right","top")
            val sideCard=v2Section()
            val edge=v2Select(sideCard,"边缘",sides,sides.map(::edgeName),a.optString("target","top"))
            v2AddSection(form,sideCard)
            var target=a.opt("target").takeIf { a.optString("type")=="physics.leapTo" }
            val card=v2Section()
            fun draw() {
                card.removeAllViews()
                card.addView(v2Header("目标对象",target?.let(::v2DisplayValue) ?: "选择变量") {
                    v2ChooseObjectTarget(scope,locals,context,target) { target=it; draw() }
                })
            }
            draw(); v2AddSection(form,card)
            val spinner=(form.getChildAt(0) as LinearLayout).getChildAt(1) as Spinner
            fun refresh() { card.visibility=if(mode()=="object") View.VISIBLE else View.GONE; sideCard.visibility=if(mode()=="edge") View.VISIBLE else View.GONE }
            spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent:AdapterView<*>?) {}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) { refresh() }
            }
            refresh(); v2AddSection(form,v2ActionGuardCard(a,scope))
            ({ if(mode()=="object") a.put("type","physics.leapTo").put("target",requireNotNull(target) { "请选择目标对象" })
                else a.put("type","physics.leap").put("target",if(mode()=="edge") edge() else "randomOtherWall")
                done(a) })
        }
    }
    private fun editTimerAction(original:JSONObject,scope:String,locals:List<String>,context:JSONObject?,done:(JSONObject)->Unit) {
        val a=JSONObject(original.toString()); val type=a.optString("type")
        editor("管理倒计时",compact=true) { form ->
            val op=v2Select(form,"操作",listOf("timer.start","timer.pause","timer.resume","timer.stop"),listOf("开始","暂停","恢复","停止"),type)
            val name=timerNameEntry(form,a.optString("timer"))
            val timeCard=v2Section()
            val time=v2ValueSource(timeCard,"时长",a.opt("seconds") ?: 60,"number",scope,locals,context)
            val unit=v2Select(timeCard,"单位",listOf("1","60","3600"),listOf("秒","分钟","小时"),"1")
            v2AddSection(form,timeCard)
            fun refresh() { timeCard.visibility=if(op()=="timer.start") View.VISIBLE else View.GONE }
            val spinner=(form.getChildAt(0) as LinearLayout).getChildAt(1) as Spinner
            spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent:AdapterView<*>?) {}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) { refresh() }
            }
            refresh()
            v2AddSection(form,v2ActionGuardCard(a,scope))
            ({ val n=name.text.toString().trim(); require(RoleAutomation.validTimerName(n)) { "请输入有效名称" }; a.put("timer",n).put("type",op())
                if(op()=="timer.start") { val raw=time(); val factor=unit().toDouble()
                    if(raw is Number) { require(raw.toDouble()*factor in 0.1..31536000.0) { "时长超出范围" }; a.put("seconds",raw.toDouble()*factor) }
                    else a.put("seconds",if(factor==1.0) raw else JSONObject().put("calc",JSONObject().put("left",raw).put("op","*").put("right",factor)))
                } else a.remove("seconds"); done(a)
            })
        }
    }
    private fun editTimerState(node:JSONObject,done:(JSONObject)->Unit) {
        val old=node.optJSONObject("timerState") ?: JSONObject()
        editor("倒计时状态",compact=true) { form ->
            val name=timerNameEntry(form,old.optString("name"))
            var field=old.optString("field","state")
            var state=if(field=="state") old.optString("value","running") else "running"
            var op=old.optString("op","<=")
            var remain=if(field=="remaining") old.optString("value","10") else "10"
            val card=v2Section()
            var read:()->Unit={}
            fun draw() {
                card.removeAllViews()
                card.addView(v2Header("判断内容",if(field=="state") "运行状态" else "剩余时间") {
                    read(); optionsDialog("判断内容",listOf("运行状态","剩余时间")) { field=if(it==0) "state" else "remaining"; draw() }
                })
                if(field=="state") {
                    val pick=v2Select(card,"运行状态",listOf("running","paused","stopped","ended"),listOf("运行中","已暂停","已停止","已结束"),state)
                    read={ state=pick() }
                } else {
                    val pick=v2Select(card,"比较方式",listOf("==","<=",">=","<",">"),listOf("=","≤","≥","<",">"),op)
                    val input=entry(card,"剩余时间（秒）",remain)
                    input.inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    read={ op=pick(); remain=input.text.toString() }
                }
            }
            draw(); v2AddSection(form,card)
            ({ read(); val n=name.text.toString().trim(); require(RoleAutomation.validTimerName(n)) { "请输入有效名称" }
                val value:Any=if(field=="state") state else (remain.toDoubleOrNull()?.takeIf { it.isFinite() && it>=0 } ?: error("剩余时间无效"))
                done(JSONObject().put("timerState",JSONObject().put("name",n).put("field",field).put("op",if(field=="state") "==" else op).put("value",value)))
            })
        }
    }
    private fun editSettingAction(original: JSONObject, scope: String, locals: List<String>, context: JSONObject?, done: (JSONObject)->Unit) {
        val a=JSONObject(original.toString())
        val settings=RoleSettingCapabilities.entries.values.toList()
        val fixedAlpha=a.optString("setting")=="alpha"
        editor(if(fixedAlpha) "修改透明度" else "修改角色设置",compact=true) { form ->
            var chosen=a.optString("setting").takeIf { it in RoleSettingCapabilities.entries } ?: settings.first().key
            var op=a.optString("operation","set")
            var value: Any?=a.opt("value")
            var read:(()->Any)?=null
            val card=v2Section()
            fun remember() { read?.let { value=runCatching(it).getOrNull() ?: value } }
            fun draw() {
                card.removeAllViews(); read=null
                val def=RoleSettingCapabilities.entries.getValue(chosen)
                if(!fixedAlpha) card.addView(v2HelpRow("设置项",def.label,RoleSettingCapabilities.help(chosen, modify = true).orEmpty()) { chooseAuthoredSetting(includeAppearance=false) { chosen=it; op="set"; value=null; draw() } })
                else card.addView(v2TitleWithHelp(def.label,RoleSettingCapabilities.help(chosen, modify = true).orEmpty(),13f))
                val ops=if(def.type=="boolean") listOf("set" to "设置为","toggle" to "反转开关","reset" to "恢复默认值") else listOf("set" to "设置为","add" to "增加","subtract" to "减少","multiply" to "乘以倍率","reset" to "恢复默认值")
                if (ops.none { it.first==op }) op="set"
                val method=v2FormulaColumn().apply {
                    addView(v2FormulaLabel("修改方式"))
                    addView(v2FormulaMenu(ops.first { it.first==op }.second,ops,op) { next -> remember(); op=next; value=null; draw() })
                }
                if(op in setOf("reset","toggle")) card.addView(method)
                else {
                    var refresh:()->Unit={}
                    val id="self.config.$chosen"
                    val factor=if(op=="multiply") 1.0 else v2DisplayFactor(id)
                    val initial=value ?: if(op=="set") def.read(PetConfigData()) else if(op=="multiply") 1.0 else 0.0
                    val module=v2ValueModule(initial,def.type,scope,locals,context,displayFactor=factor,booleanLabels=listOf("开","关"),changed={refresh()})
                    read=module.read
                    val unit=if(op=="multiply" || factor!=1.0) "" else EngineRegistry.Catalog.variableUnit(id)
                    if(unit.isNotBlank()) module.view.addView(v2Note(unit))
                    refresh=v2FormulaLayout(card,listOf(method to 1f,module.view to 1.4f),module.wrap)
                }
            }
            draw(); v2AddSection(form,card); v2AddSection(form,v2ActionGuardCard(a,scope))
            ({ a.put("setting",chosen).put("operation",op); if(op in setOf("reset","toggle")) a.remove("value") else a.put("value",read?.invoke() ?: error("请设置值")); done(a) })
        }
    }

    /** The same predicate controls both the picker indicator and the click route. */
    private fun v2ConditionOpensDetails(node: JSONObject): Boolean =
        !node.optBoolean("pickerImmediate") && !node.has("compound") && (node.has("pickerFamily") || node.optBoolean("newUserVariable") || !node.has("event"))

    // Presentation families only: each saved comparison still refers to one existing variable.
    private fun v2ComparisonFamily(id: String): Pair<String,List<String>>? {
        val families = listOf(
            "角色位置" to listOf("self.x","self.y","self.xRatio","self.yRatio"),
            "移动速度" to listOf("self.speed","self.vx","self.vy"),
            "显示尺寸" to listOf("self.viewWidth","self.viewHeight")
        )
        return families.firstOrNull { id in it.second }
    }
    // These are alternative transitions, not a new event type.
    private fun v2TransitionFamily(id: String): Pair<String,List<String>>? = listOf(
        "充电状态变化" to listOf("environment.chargingStarted","environment.chargingStopped"),
        "输入法状态变化" to listOf("environment.keyboardShown","environment.keyboardHidden"),
        "应用进出" to listOf("environment.appEntered","environment.appLeft")
    ).firstOrNull { id in it.second }

    private fun v2ConditionPickerId(node: JSONObject): String =
        node.optJSONObject("signal")?.optString("event")?.takeIf { it.isNotBlank() }
            ?: node.optString("event").takeIf { it.isNotBlank() }
            ?: node.optJSONArray("compare")?.optString(0)?.removeSurrounding("[","]")
            ?: node.optString("compound").takeIf { it.isNotBlank() }
            ?: listOf("timeRange","timerState","edgeDistance","proximity","query").firstOrNull { node.has(it) }.orEmpty()

    private fun v2ConditionTopic(group: String, id: String): String? = when(group) {
        "玩家交互" -> when(id) {
            "input.holdReached","input.holdReleased","self.pressed","self.holdSeconds" -> "长按角色"
            "input.dragStart","input.dragEnd","self.dragging" -> "拖动角色"
            else -> null
        }
        "角色状态" -> when(id) {
            "self.idle","self.snapIdle","c_idle","c_snap_idle" -> "待机"
            "self.snapped","self.snapSide","physics.snapEntered","physics.snapExited" -> "吸附"
            "self.climbing","self.climbSide","physics.climbStarted","physics.climbEnded" -> "攀岩"
            "self.throwing","physics.rollEntered","physics.throwEnded" -> "抛掷"
            "self.flying","physics.leapStarted","physics.leapLanded" -> "飞跃"
            else -> null
        }
        "移动与位置" -> when(id) {
            "self.target","self.targetMoving","movement.targetReached","movement.targetLost" -> "移动目标"
            "edgeDistance","physics.bounce" -> "边缘"
            "self.snapSide","self.climbSide","self.gravitySide" -> "边缘与方向"
            else -> null
        }
        "食物交互" -> when(id) {
            "food.forageRequested","food.forageStarted","food.unreachable","self.forageTravelActive","self.forageAvailable" -> "觅食"
            "food.lureStarted","food.lureLost","self.foodLureActive" -> "吸引"
            "query","self.foodCount" -> "食物查询"
            else -> null
        }
        "时间与计时" -> when(id) {
            "time.minute","timeRange" -> "时间"
            "time.dateChanged","self.date","self.weekday" -> "日期与星期"
            "timerState","timer.ended" -> "倒计时"
            else -> null
        }
        "系统环境" -> when(id) {
            "environment.appEntered","environment.appLeft","environment.appChanged","environment.appCurrent","self.appSeconds" -> "应用"
            "environment.keyboardShown","environment.keyboardHidden","self.keyboard" -> "输入法"
            "environment.chargingStarted","environment.chargingStopped","self.charging" -> "充电"
            "environment.batteryChanged","self.battery" -> "电量"
            "environment.screenOn","environment.screenOff","environment.orientationChanged","self.screenOn","self.orientation" -> "屏幕"
            else -> null
        }
        "角色属性" -> when(id) {
            "self.name","self.packName" -> "角色信息"
            else -> null
        }
        else -> null
    }
    private fun v2OrganizeConditions(group: String, items: List<Pair<String,JSONObject>>): List<Pair<String,JSONObject>> {
        // Combine equivalent comparison entry points; keep the concrete variable in the saved node.
        val emittedFamilies = mutableSetOf<String>()
        val entries = items.mapNotNull { (label,node) ->
            val id = v2ConditionPickerId(node)
            val family = if (node.has("compare")) v2ComparisonFamily(id)
                else if (node.has("event") || node.has("signal")) v2TransitionFamily(id) else null
            if (family == null) label to node
            else if (!emittedFamilies.add(family.first)) null
            else {
                val available = items.filter { (_,n) -> v2ConditionPickerId(n) in family.second &&
                    if (node.has("compare")) n.has("compare") else n.has("event") || n.has("signal") }
                val first = available.first()
                if (available.size == 1) first else family.first to JSONObject(first.second.toString())
                    .put("pickerFamily",family.first).put("pickerSearch",available.joinToString(" ") { it.first })
            }
        }
        val topics = entries.groupBy { (_,node) -> v2ConditionTopic(group,v2ConditionPickerId(node)) }
        val emittedTopics = mutableSetOf<String>()
        return entries.mapNotNull { item ->
            val topic = v2ConditionTopic(group,v2ConditionPickerId(item.second))
            val members = topics[topic].orEmpty()
            if (topic == null || members.size < 2) item
            else if (emittedTopics.add(topic)) topic to v2PickerBranch(members)
            else null
        }
    }

    private fun v2ChooseCondition(scope: String, queryAlias: String? = null, context: JSONObject? = null, done: (JSONObject) -> Unit) {
        val catalog = EngineRegistry.Catalog
        val choices = linkedMapOf<String, MutableList<Pair<String, JSONObject>>>()
        fun add(group: String, label: String, node: JSONObject) { choices.getOrPut(group) { mutableListOf() }.add(label to node) }
        fun compare(id: String, type: String): JSONObject = JSONObject().put("compare", JSONArray().put("[$id]").put(if(type=="object") "!=" else "==").put(
            when (type) { "boolean" -> true; "number" -> 0; "object" -> JSONObject.NULL; else -> "" }))
        val events = catalog.eventDefinitions.values.filter { scope == "all" || scope in it.scopes }
        if (queryAlias == null) events.filter { it.id !in setOf("role.nearEntered","role.nearLeft","input.doubleTap","config.movementChanged","state.scan","physics.edgeEntered","physics.edgeLeft") }.forEach {
            val details = it.id in RoleAutomation.parameterizedEvents || catalog.captureFields(it.id).isNotEmpty() || it.id in setOf("menu.actionSelected","environment.orientationChanged")
            if (it.id == "input.clicks") {
                val presets = (1..4).map { count ->
                    clickCountLabel(count) to JSONObject().put("signal", JSONObject().put("event",it.id)
                        .put("filters",JSONArray().put(signalFilter("count",count)))).put("pickerImmediate",true)
                }
                add(catalog.eventGroup(it), "点击角色", v2PickerBranch(presets +
                    ("自定义点击次数" to JSONObject().put("signal",JSONObject().put("event",it.id)))))
            } else add(catalog.eventGroup(it), it.name, if(details) JSONObject().put("signal", JSONObject().put("event",it.id)) else JSONObject().put("event",it.id))
        }
        val defs = catalog.variableDefinitions.values.filter { (scope == "all" || scope in it.scopes) && it.id !in catalog.hiddenVariables }
        defs.filter { (!it.id.startsWith("self.config.") || it.id=="self.config.alpha") && !it.id.startsWith("self.edge") }.forEach {
            val group = if (it.id in setOf("self.snapSide","self.climbSide")) "角色状态" else catalog.variableGroup(it,scope)
            if(it.type=="object" && it.id!="self") {
                val items = listOf("对象是否存在" to compare(it.id,it.type)) + catalog.publicProperties(if(it.id=="self.target") "target" else "any").map { p -> v2FoodPropertyLabel(p.id) to compare(it.id+"."+p.id,p.type) }
                add(group,catalog.variableName(it),v2PickerBranch(items))
            } else add(group,catalog.variableName(it),compare(it.id,it.type))
        }
        defs.filter { it.id.startsWith("self.config.") && it.id!="self.config.alpha" }.groupBy { d -> RoleSettingCapabilities.entries[d.id.removePrefix("self.config.")]?.let(RoleSettingCapabilities::group) ?: "其他设置" }.forEach { (group, items) ->
            add(catalog.ownSettingGroup(scope),group,v2PickerBranch(items.map { catalog.variableName(it) to compare(it.id,it.type) }))
        }
        v2Entries(field="variables").forEach { (id,v) ->
            val base = "self.vars.$id"
            val name = v2ReferenceLabel("self.vars.$id")
            val type = v.optString("type")
            if(type=="object") add("自定义变量",name,v2PickerBranch(listOf("对象是否存在" to compare(base,type)) +
                catalog.publicProperties(v.optString("objectKind","any")).map { p -> v2FoodPropertyLabel(p.id) to compare("$base.${p.id}",p.type) }))
            else add("自定义变量",name,compare(base,type))
        }
        add("自定义变量","＋ 新建变量",JSONObject().put("newUserVariable",true))
        if(queryAlias != null) {
            val kind = if(queryAlias.startsWith("role")) "role" else "food"
            add("自定义变量","候选对象",v2PickerBranch(catalog.publicProperties(kind).map { p -> v2FoodPropertyLabel(p.id) to compare("$queryAlias.${p.id}",p.type) }))
        } else {
            if(scope=="role" || scope=="all") {
                add("时间与计时","当前时间范围",JSONObject().put("timeRange",JSONObject()))
                add("移动与位置","边缘距离",JSONObject().put("edgeDistance",JSONObject()))
                add("时间与计时","倒计时状态",JSONObject().put("timerState",JSONObject()))
                add("系统环境","当前处于指定应用",JSONObject().put("signal",JSONObject().put("event","environment.appCurrent")))
                add("角色交互","角色距离",JSONObject().put("proximity",JSONObject().put("mode","inside").put("unit","px").put("distance",100)))
                add("食物交互","存在食物",JSONObject().put("query",JSONObject().put("source","food").put("simple",true)))
            }
        }
        add("逻辑组合","同时满足",JSONObject().put("all",JSONArray()))
        add("逻辑组合","任一满足",JSONObject().put("any",JSONArray()))
        add("逻辑组合","不满足",JSONObject().put("not",JSONObject()))
        fun groups():Map<String,List<Pair<String,JSONObject>>> {
            val aliases=mapOf("self.idle" to "c_idle","self.snapIdle" to "c_snap_idle","self.interactionReady" to "c_ready")
            val combined=choices.mapValues { (_,items) -> items.filterNot { (_,node) ->
                val key=node.optJSONArray("compare")?.optString(0)?.removeSurrounding("[","]")
                aliases[key]?.let { CompoundConditions.definition(root,it)!=null }==true
            }.toMutableList() }.toMutableMap()
            v2Entries(field=CompoundConditions.FIELD).filter { (_,d) -> scope=="all" || d.optString("scope","role")==scope }.forEach { (id,d) ->
                combined.getOrPut(d.optString("group","自定义条件")) { mutableListOf() }.add(d.optString("name",id) to CompoundConditions.reference(id))
            }
            return v2OrderedGroups(combined.mapValues { (group,items) -> v2OrganizeConditions(group,items) },catalog.conditionGroupOrder(scope))
        }
        v2GroupedPicker("添加条件",groups(),opensDetails=::v2ConditionOpensDetails, dynamicGroups=::groups,
            manage={ refresh -> v2CompoundManager(scope,refresh) }) { node,finish ->
            val accept: (JSONObject)->Unit = { done(JSONObject(it.toString()).apply {
                remove("pickerImmediate"); remove("pickerSearch"); remove("pickerFamily")
            }); finish() }
            if(node.optBoolean("newUserVariable")) v2CreateVariable { id ->
                val variable = root.optJSONObject("variables")?.optJSONObject(id)
                v2EditCondition(compare("self.vars.$id",variable?.optString("type") ?: "number"),scope,queryAlias,accept)
            } else if(v2ConditionOpensDetails(node)) v2EditCondition(node,scope,queryAlias,accept) else accept(node)
        }
    }

    private fun v2ChooseAction(scope: String, context: JSONObject?, done: (JSONObject) -> Unit) {
        val catalog = EngineRegistry.Catalog
        val initializing=RoleSettingCapabilities.hasInitialization(context?.let(::v2ExpandedCondition))
        val eatenPhase = scope == "food" && FoodLifecycle.EATEN in v2EventIds(context)
        val actionScope = if (eatenPhase) "role" else scope
        val choices = catalog.actionDefinitions.values.filter { actionScope in it.scopes && (!initializing || it.id in RoleSettingCapabilities.initializationActions) && it.id !in setOf("facing.target", "variable.clear", "size.add", "size.subtract", "size.set", "size.reset", "size.multiply", "facing.reverse", "facing.randomize", "facing.set", "facing.food", "movement.drag", "vibration.bounce", "physics.roll", "food.consume", "physics.leapTo", "movement.retreat", "timer.stop", "timer.pause", "timer.resume") }
        val groups = linkedMapOf<String, MutableList<Pair<String, JSONObject>>>()
        choices.forEach { c ->
            val group = catalog.actionGroup(c, actionScope)
            groups.getOrPut(group) { mutableListOf() }.add((if(c.id=="movement.approach") "靠近／远离对象" else c.name) to JSONObject().put("type", c.id))
        }
        if (actionScope == "role") groups.getOrPut(catalog.ownPropertyGroup(actionScope)) { mutableListOf() }.addAll(0, listOf("修改大小" to JSONObject().put("type", "size.modify")) + if(initializing) emptyList() else listOf("修改朝向" to JSONObject().put("type", "facing.modify")))
        if (actionScope == "role") {
            groups.getOrPut(catalog.ownPropertyGroup(actionScope)) { mutableListOf() }.add("修改透明度" to JSONObject().put("type","config.set").put("setting","alpha"))
            groups.values.forEach { entries ->
                val i = entries.indexOfFirst { it.second.optString("type")=="timer.start" }
                if(i>=0) entries[i] = "管理倒计时" to JSONObject().put("type","timer.start")
                val leap = entries.indexOfFirst { it.second.optString("type")=="physics.leap" }
                if(leap>=0) entries[leap] = "飞跃" to JSONObject().put("type","leap.modify")
            }
        }
        val ordered = linkedMapOf<String,List<Pair<String,JSONObject>>>()
        ordered["行为组合"] = ActionTree.kinds.map { type -> ActionTree.label(type) to JSONObject().put("type",type).put("actions",JSONArray()) }
        ordered.putAll(v2OrderedGroups(groups, catalog.actionGroupOrder(actionScope)))
        fun details(node:JSONObject):Boolean {
            val type=node.optString("type")
            return !ActionTree.isGroup(node) && type!="food.lure.stop" && (catalog.actionDefinitions[type]?.parameters?.isNotEmpty() ?: true)
        }
        v2GroupedPicker("添加行为", ordered, setOf("行为组合","动画与碎碎念"), opensDetails = ::details) { node, finish ->
            if(details(node)) v2EditAction(node, actionScope, v2QueryOutputs(context), context) { done(it); finish() }
            else { done(JSONObject(node.toString())); finish() }
        }
    }

    /** A single inline optional assignment selector; the empty value never creates a variable. */
    private fun v2CaptureSelect(form:LinearLayout,label:String,type:String,kind:String?,initial:String,changed:()->Unit={}):()->String {
        val row=detailListRow()
        row.addView(v2Text(label,13f),LinearLayout.LayoutParams(0,-2,1f))
        val value=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        row.addView(value,LinearLayout.LayoutParams(0,-2,1.2f))
        var selected=initial
        fun draw() {
            value.removeAllViews()
            val choices=v2Entries(field="variables").filter { (_,v) ->
                (type=="value" || v.optString("type")==type) &&
                    (type!="object" || kind==null || v.optString("objectKind","any") in setOf(kind,"any"))
            }
            val options=listOf("" to "不保存")+choices.map { (id,_) -> id to v2ReferenceLabel("self.vars.$id") }+listOf("+new" to "＋ 新建变量")
            value.addView(v2FormulaMenu(if(selected.isBlank()) "不保存" else v2ReferenceLabel("self.vars.$selected"),options,selected) { next ->
                if(next=="+new") v2CreateVariable(type.takeUnless { it=="value" },kind) { id -> selected=id; draw(); changed() }
                else { selected=next; draw(); changed() }
            })
        }
        draw(); form.addView(row)
        return {
            if(selected.isNotBlank()) {
                val def=root.optJSONObject("variables")?.optJSONObject(selected) ?: error("所选变量不存在")
                require(type=="value" || def.optString("type")==type) { "所选变量类型不匹配" }
                require(type!="object" || kind==null || def.optString("objectKind","any") in setOf(kind,"any")) { "所选对象类型不匹配" }
            }
            selected
        }
    }

    private fun editRoleDistance(p:JSONObject,done:(JSONObject)->Unit) {
        editor("角色距离",compact=true) { form ->
            val mode=v2Select(form,"满足方式",listOf("enter","leave","inside"),listOf("进入范围时","离开范围时","处于范围内"),p.optString("mode","inside"))
            val kind=v2Select(form,"目标角色",listOf("any","name","pack","object"),listOf("任意角色","指定角色名称","指定素材包","对象变量"),p.optString("targetType","any"))
            val targetCard=v2Section()
            val name=entry(targetCard,"名称",p.optString("target").takeUnless { it.startsWith("[") }.orEmpty())
            var target=p.optString("target").takeIf { it.startsWith("[") }
            val obj=v2Section()
            fun drawObject() {
                obj.removeAllViews()
                obj.addView(v2Header("对象",target?.let(::v2DisplayValue) ?: "选择变量") {
                    v2ChooseValueSource("role",emptyList(),null,"object",objectKind="role") { target=it; drawObject() }
                })
            }
            drawObject(); targetCard.addView(obj); v2AddSection(form,targetCard)
            val spinner=(form.getChildAt(1) as? LinearLayout)?.getChildAt(1) as? Spinner
            fun refreshTarget() {
                targetCard.visibility=if(kind()=="any") View.GONE else View.VISIBLE
                formFieldOf(name).visibility=if(kind()=="object") View.GONE else View.VISIBLE
                obj.visibility=if(kind()=="object") View.VISIBLE else View.GONE
            }
            spinner?.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent:AdapterView<*>?) {}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) { refreshTarget() }
            }
            refreshTarget()
            val (distance,unit)=v2DistanceRow(form,"距离",p.optString("distance","100"),p.optString("unit","rw"))
            form.addView(v2Note("进入或离开范围时触发一次；处于范围内是可与其他条件组合的持续判断。"))
            val save=v2CaptureSelect(form,"保存对象至","object","role",p.optString("saveAs"))
            ({ val d=distance.text.toString().toDoubleOrNull()?.takeIf { it.isFinite() && it>=0 } ?: error("请输入有效距离")
                val result=JSONObject(p.toString()).put("mode",mode()).put("targetType",kind()).put("distance",d).put("unit",unit())
                when(kind()) {
                    "any" -> result.remove("target")
                    "object" -> result.put("target",requireNotNull(target) { "请选择对象变量" })
                    else -> result.put("target",name.text.toString().trim().also { require(it.isNotBlank()) { "请输入名称" } })
                }
                val variable=save(); if(variable.isBlank()) result.remove("saveAs") else result.put("saveAs",variable)
                done(JSONObject().put("proximity",result))
            })
        }
    }

    private fun editSimpleFoodQuery(q:JSONObject,done:(JSONObject)->Unit) {
        editor("存在食物",compact=true) { form ->
            val where=q.optJSONObject("where")
            val filters=EngineRegistry.objects(where?.optJSONArray("all"))
            fun old(field:String):Any? = filters.mapNotNull { it.optJSONArray("compare") }.firstOrNull { it.optString(0)=="[candidate.$field]" }?.opt(2)
            val kind=v2Select(form,"目标食物",listOf("any","name"),listOf("任意食物","指定名称"),if(old("name")!=null) "name" else "any")
            val name=entry(form,"食物名称",old("name")?.toString().orEmpty())
            val nameSpinner=(form.getChildAt(0) as? LinearLayout)?.getChildAt(1) as? Spinner
            fun refreshName() { formFieldOf(name).visibility=if(kind()=="name") View.VISIBLE else View.GONE }
            nameSpinner?.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent:AdapterView<*>?) {}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) { refreshName() }
            }
            refreshName()
            val distance=entry(form,"最大距离",old("distancePx")?.toString().orEmpty())
            form.addView(v2Note("px · 留空不限"))
            distance.inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            val reachable=Switch(this).apply { text="仅活动范围内"; isChecked=old("inActivityRange")==true }
            form.addView(reachable)
            val held=Switch(this).apply { text="仅被拿起的食物"; isChecked=old("held")==true }
            form.addView(held)
            val strategy=v2Section()
            var refreshStrategy:()->Unit={}
            val save=v2CaptureSelect(form,"保存对象至","object","food",q.optString("saveAs")) { refreshStrategy() }
            val selector=v2Select(strategy,"选择方式",listOf("nearest","shortestWallRoute"),listOf("最近","沿墙最短路线"),q.optString("select","nearest"))
            v2AddSection(form,strategy)
            refreshStrategy={ strategy.visibility=if(save().isBlank()) View.GONE else View.VISIBLE }
            refreshStrategy()
            ({ val list=JSONArray()
                if(kind()=="name") list.put(RoleAutomation.compare("candidate.name","==",name.text.toString().trim().also { require(it.isNotBlank()) }))
                if(distance.text.isNotBlank()) list.put(RoleAutomation.compare("candidate.distancePx","<=",distance.text.toString().toDoubleOrNull()?.takeIf { it.isFinite() && it>=0 } ?: error("距离无效")))
                if(reachable.isChecked) list.put(RoleAutomation.compare("candidate.inActivityRange","==",true))
                if(held.isChecked) list.put(RoleAutomation.compare("candidate.held","==",true))
                val result=JSONObject().put("source","food").put("simple",true).put("as","candidate").put("select",selector()).put("where",JSONObject().put("all",list))
                val variable=save(); if(variable.isNotBlank()) result.put("saveAs",variable)
                done(JSONObject().put("query",result))
            })
        }
    }

    private fun v2EventCaptures(form:LinearLayout,signal:JSONObject,valueType:String?=null):()->JSONObject {
        val fields=EngineRegistry.Catalog.captureFields(signal.optString("event"))
        if(fields.isEmpty()) return { JSONObject() }
        val old=signal.optJSONObject("capture")
        val card=v2Section()
        val enabled=Switch(this).apply { isChecked=(old?.length() ?: 0)>0 }
        card.addView(v2SwitchRow("保存事件数据","",enabled))
        val body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        card.addView(body)
        val readers=fields.map { f ->
            val type=if(f.type=="edge") "number" else if(f.type=="value") valueType ?: "value" else f.type
            val kind=if(f.id=="food") "food" else null
            f.id to v2CaptureSelect(body,EngineRegistry.Catalog.parameterLabel(f.id),type,kind,old?.optString(f.id).orEmpty())
        }
        body.visibility=if(enabled.isChecked) View.VISIBLE else View.GONE
        enabled.setOnCheckedChangeListener { _,checked -> body.visibility=if(checked) View.VISIBLE else View.GONE }
        v2AddSection(form,card)
        return { JSONObject().apply { if(enabled.isChecked) readers.forEach { (field,read) -> read().takeIf { it.isNotBlank() }?.let { put(field,it) } } } }
    }

    private fun editEdgeDistance(node:JSONObject,done:(JSONObject)->Unit) {
        val signal=node.optJSONObject("signal")
        val compare=node.optJSONArray("compare")
        val raw=compare?.optString(0)?.removeSurrounding("[","]").orEmpty()
        val oldEdge=signal?.let { signalValue(it,"edge")?.toString() } ?: when {
            raw.contains("Left")->"left"; raw.contains("Right")->"right"; raw.contains("Top")->"top"; else->"bottom"
        }
        val oldUnit=signal?.optString("unit","rw") ?: if(raw.isBlank() || raw.endsWith("Px")) "px" else "rw"
        val oldMode=when(signal?.optString("event")) { "physics.edgeEntered"->"enter"; "physics.edgeLeft"->"leave"; else->"inside" }
        val oldValue=signal?.let { signalValue(it,"threshold") } ?: compare?.opt(2) ?: 100
        editor("边缘距离",compact=true) { form ->
            val sides=listOf("left","right","top","bottom")
            val edge=v2Select(form,"边缘",sides,sides.map(::edgeName),oldEdge)
            val mode=v2Select(form,"满足方式",listOf("inside","enter","leave"),listOf("处于范围内","进入范围时","离开范围时"),oldMode)
            val (distance,unit)=v2DistanceRow(form,"距离",oldValue.toString(),oldUnit)
            ({ val d=distance.text.toString().toDoubleOrNull()?.takeIf { it.isFinite() && it>=0 } ?: error("请输入有效距离")
                if(mode()=="inside") {
                    val name=mapOf("left" to "Left","right" to "Right","top" to "Top","bottom" to "Bottom").getValue(edge())
                    done(RoleAutomation.compare("self.edge"+name+if(unit()=="px") "Px" else "","<=",d))
                } else {
                    done(JSONObject().put("signal",JSONObject().put("event",if(mode()=="enter") "physics.edgeEntered" else "physics.edgeLeft")
                        .put("unit",unit()).put("filters",JSONArray().put(signalFilter("edge",edge())).put(signalFilter("threshold",d)))))
                }
            })
        }
    }
    private fun v2DistanceRow(form:LinearLayout,label:String,initial:String,initialUnit:String):Pair<EditText,()->String> {
        val row=detailListRow()
        row.addView(v2Text(label,13f),LinearLayout.LayoutParams(0,-2,1f))
        val input=v2FormulaInput(initial,true)
        row.addView(input,LinearLayout.LayoutParams(0,-2,1.5f))
        val unit=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        row.addView(unit,LinearLayout.LayoutParams(0,-2,0.8f).apply { leftMargin=px(5) })
        var selected=initialUnit.takeIf { it in setOf("px","rw") } ?: "px"
        fun draw() {
            unit.removeAllViews()
            unit.addView(v2FormulaMenu(selected,listOf("px" to "px","rw" to "rw"),selected) { selected=it; draw() })
        }
        draw(); form.addView(row)
        return input to { selected }
    }
    private fun v2DisplayFactor(id:String):Double = if(id in setOf("self.xRatio","self.yRatio","self.config.leapProbability","self.config.feedingFishAlpha")) 100.0 else 1.0
    private fun v2ComparisonOptions(id:String):List<Pair<Any,String>> = when {
        id in setOf("self.snapSide","self.climbSide","self.gravitySide") -> listOf(0 to "下边",1 to "左边",2 to "右边",3 to "上边")
        id=="self.foragePath" -> listOf("edge" to "边缘", "track" to "跟踪")
        id=="self.weekday" -> (1..7).map { it to listOf("周一","周二","周三","周四","周五","周六","周日")[it-1] }
        id=="self.orientation" -> listOf("portrait" to "竖屏","landscape" to "横屏")
        id=="self.facing" || id.endsWith(".facing") -> listOf("left" to "朝左","right" to "朝右")
        id=="self.animation" -> root.optJSONObject("modes")?.keys()?.asSequence()?.map { it to it }?.toList().orEmpty()
        else -> emptyList()
    }
    private fun v2EditCondition(original: JSONObject, scope: String, queryAlias: String? = null, done: (JSONObject) -> Unit) {
        val node = JSONObject(original.toString())
        if(node.has("compound")) {
            val id=node.optString("compound")
            val def=CompoundConditions.definition(root,id)
            if(def==null) { v2ChooseCondition(scope,queryAlias,done=done); return }
            v2CompoundEditor(id,def.optString("scope","role")) { done(CompoundConditions.reference(it)) }
            return
        }
        if(node.has("edgeDistance")) { editEdgeDistance(node,done); return }
        if(node.optJSONObject("signal")?.optString("event") in setOf("physics.edgeEntered","physics.edgeLeft")) { editEdgeDistance(node,done); return }
        node.optJSONArray("compare")?.let { a ->
            val key=a.optString(0).removeSurrounding("[","]")
            if(key in setOf("self.edgeLeft","self.edgeRight","self.edgeTop","self.edgeBottom","self.edgeLeftPx","self.edgeRightPx","self.edgeTopPx","self.edgeBottomPx") && a.optString(1)=="<=" && a.opt(2) is Number) {
                editEdgeDistance(node,done); return
            }
            if(a.optString(0)=="[self.appPackage]" && a.optString(1)=="==" && a.opt(2) is String && !a.optString(2).startsWith("[")) {
                editOtherSignal(JSONObject().put("event","environment.appCurrent").put("filters",JSONArray().put(signalFilter("package",a.optString(2)))),done); return
            }
        }
        if(node.has("timeRange")) { editTimeRange(node,done); return }
        if(node.has("timerState")) { editTimerState(node,done); return }
        if(node.optString("event")=="input.doubleTap" && scope=="role") { editOtherSignal(JSONObject().put("event","input.clicks").put("filters",JSONArray().put(signalFilter("count",2))),done); return }
        if (node.has("event")) {
            val event = node.optString("event")
            val family = v2TransitionFamily(event)
            if (family != null && (scope == "role" || scope == "all")) {
                if (event in setOf("environment.appEntered","environment.appLeft")) {
                    editOtherSignal(JSONObject().put("event",event),done)
                } else editor(family.first,compact=true) { form ->
                    val pick = v2Select(form,"触发方式",family.second,
                        family.second.map { EngineRegistry.Catalog.eventDefinitions[it]?.name ?: it },event)
                    ({ done(JSONObject(node.toString()).apply {
                        put("event",pick()); remove("pickerFamily"); remove("pickerSearch")
                    }) })
                }
                return
            }
        }
        node.optJSONObject("signal")?.let { editSignal(it, done); return }
        if(node.optString("event") in setOf("role.nearEntered","role.nearLeft")) {
            editRoleDistance(JSONObject().put("mode",if(node.optString("event")=="role.nearLeft") "leave" else "enter").put("distance",1).put("unit","rw"),done); return
        }
        if(node.has("event") && (EngineRegistry.Catalog.captureFields(node.optString("event")).isNotEmpty() || node.optString("event") in RoleAutomation.parameterizedEvents || node.optString("event") in setOf("menu.actionSelected","environment.orientationChanged"))) {
            editSignal(JSONObject().put("event",node.optString("event")),done); return
        }
        node.optJSONObject("proximity")?.let { p ->
            editRoleDistance(p,done); return
        }
        node.optJSONObject("query")?.let { q ->
            if(q.optBoolean("simple") || q.length() <= 1) { editSimpleFoodQuery(q,done); return }
        }
        editor("编辑条件", compact = true) { form ->
            val typeNames=linkedMapOf("all" to "同时满足","any" to "任一满足","not" to "不满足","event" to "事件","compare" to "变量比较","query" to "寻找食物")
            if(scope!="role" && scope!="all" && !node.has("query")) typeNames.remove("query")
            val types=typeNames.keys.toList()
            val recognized=types.firstOrNull { node.has(it) }
            val current = recognized ?: "all"
            val group = current in listOf("all", "any", "not")
            val allowed = if (group) listOf("all", "any", "not") else listOf(current)
            val type = if (group) v2Select(form, "组合关系", allowed, allowed.map { typeNames.getValue(it) }, current) else ({ current })
            val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            form.addView(content)
            var collect: () -> JSONObject = { node }
            val groupChildren = if (current == "not") listOfNotNull(node.optJSONObject("not")).filter { it.length() > 0 }.toMutableList() else EngineRegistry.objects(node.optJSONArray(current)).toMutableList()
            fun draw(kind: String) {
                content.removeAllViews()
                when (kind) {
                    "all","any","not" -> {
                        val children = groupChildren
                        fun refresh() {
                            content.removeAllViews()
                            children.forEachIndexed { i, child ->
                                content.addView(v2ConditionTree(child, edit = {
                                    v2EditCondition(child, scope, queryAlias) { children[i] = it; refresh() }
                                }, menu = {
                                    val ops=listOf("替换条件","删除")+if(child.has("compound")) listOf("解除封装") else if(child.has("all") || child.has("any") || child.has("not")) listOf("封装为复合条件") else emptyList()
                                    optionsDialog("条件",ops) { option ->
                                        when(option) {
                                            0 -> v2ChooseCondition(scope,queryAlias) { children[i]=it; refresh() }
                                            1 -> { children.removeAt(i); refresh() }
                                            2 -> if(child.has("compound")) {
                                                CompoundConditions.definition(root,child.optString("compound"))?.optJSONObject("conditions")?.let { children[i]=JSONObject(it.toString()); refresh() }
                                            } else v2CompoundEditor(null,scope,child) { id -> children[i]=CompoundConditions.reference(id); refresh() }
                                        }
                                    }
                                }), LinearLayout.LayoutParams(-1, -2).apply { leftMargin = px(12); topMargin = px(5) })
                            }
                            if (kind != "not" || children.isEmpty()) content.addView(button("添加条件") {
                                v2ChooseCondition(scope, queryAlias) { children.add(it); refresh() }
                            })
                        }
                        refresh()
                        collect = { if (kind == "not") JSONObject().put(kind,if (children.size == 1) children.first() else JSONObject().put("all", v2Array(children)).also { require(children.isNotEmpty()) { "请选择一个条件" } })
                            else JSONObject().put(kind,v2Array(children)) }
                    }
                    "event" -> {
                        val defs = EngineRegistry.Catalog.eventDefinitions.values.filter { scope == "all" || scope in it.scopes }
                        val old=node.optString("event")
                        val ids=(defs.map { it.id }+listOf(old).filter { it.isNotBlank() }).distinct()
                        val selected = v2Select(content,"事件",ids,ids.map { id -> defs.firstOrNull { it.id==id }?.name ?: "未支持 · $id" },old)
                        collect = { JSONObject().put("event",selected()) }
                    }
                    "compare" -> {
                        val a = node.optJSONArray("compare")
                        val catalog = EngineRegistry.Catalog
                        val defs = catalog.variableDefinitions.values.filter { scope == "all" || scope in it.scopes }
                        val custom = v2Entries(field = "variables")
                        val properties = if (queryAlias == null) emptyList() else if (queryAlias.startsWith("role")) catalog.roleProperties else catalog.foodProperties
                        val fields = catalog.eventDefinitions.values.filter { scope == "all" || scope in it.scopes }.flatMap { it.parameters }.distinctBy { it.id }
                        val typesById = linkedMapOf<String, String>()
                        custom.forEach { (id, variable) ->
                            typesById["self.vars.$id"] = variable.optString("type")
                            if (variable.optString("type") == "object") (catalog.objectProperties+catalog.publicProperties(variable.optString("objectKind","any"))).forEach { typesById["self.vars.$id.${it.id}"] = it.type }
                        }
                        defs.forEach { d ->
                            typesById[d.id]=d.type
                            if(d.type=="object") catalog.publicProperties(if(d.id=="self.target") "target" else "any").forEach { typesById[d.id+"."+it.id]=it.type }
                        }
                        fields.forEach { typesById["event.${it.id}"] = it.type }
                        properties.forEach { typesById["$queryAlias.${it.id}"] = it.type }
                        val old = a?.optString(0).orEmpty().removeSurrounding("[", "]")
                        // A previously chosen query output keeps its property type when edited.
                        if (old.startsWith("role.") || old.startsWith("food.")) {
                            val alias = old.substringBefore(".")
                            (if (alias == "role") catalog.roleProperties else catalog.foodProperties).forEach { typesById["$alias.${it.id}"] = it.type }
                        }
                        val keys = (typesById.keys + listOf(old).filter { it.isNotBlank() }).distinct().ifEmpty { listOf("self") }
                        var lhs = old.takeIf { it in keys } ?: keys.first()
                        var previous: Any? = a?.opt(2)
                        var op = a?.optString(1) ?: "=="
                        var read: () -> Any = { JSONObject.NULL }
                        val card = v2Section()
                        fun drawComparison() {
                            card.removeAllViews()
                            val options=v2ComparisonOptions(lhs)
                            val type = if(lhs in setOf("self.snapSide","self.climbSide","self.gravitySide")) "edge" else typesById[lhs] ?: "string"
                            val ops = if (type == "number" && options.isEmpty()) listOf("==","!=",">",">=","<","<=") else listOf("==","!=")
                            if (op !in ops) op = "=="
                            fun chooseReference(next: String) {
                                if(next != lhs) {
                                    val familySwitch = v2ComparisonFamily(lhs)?.second?.contains(next) == true
                                    val sameUnit = v2DisplayFactor(next)==v2DisplayFactor(lhs) && catalog.variableUnit(next)==catalog.variableUnit(lhs)
                                    previous = if(typesById[next]==typesById[lhs] && (!familySwitch || sameUnit))
                                        runCatching { read() }.getOrNull() else null
                                    val base = next.removePrefix("self.vars.").substringBefore('.')
                                    if(next !in typesById) typesById[next] = root.optJSONObject("variables")?.optJSONObject(base)?.optString("type") ?: "number"
                                    lhs=next; drawComparison()
                                }
                            }
                            fun chooseOtherReference() {
                                v2ChooseValueSource(scope,listOfNotNull(queryAlias),null,"value") { ref ->
                                    chooseReference(ref.removeSurrounding("[","]"))
                                }
                            }
                            val family = v2ComparisonFamily(lhs)
                            val left = v2FormulaColumn().apply {
                                addView(v2FormulaLabel(family?.first ?: "变量"))
                                val members = family?.second.orEmpty().filter { it in typesById }
                                if (members.size > 1) addView(v2FormulaMenu(v2ReferenceLabel(lhs),
                                    members.map { it to v2ReferenceLabel(it) } + ("+other" to "其他变量"), lhs) { next ->
                                    if (next == "+other") chooseOtherReference() else chooseReference(next)
                                }) else addView(v2FormulaChoice(v2ReferenceLabel(lhs)) { chooseOtherReference() })
                            }
                            val middle = v2FormulaColumn()
                            fun drawOperator() {
                                middle.removeAllViews()
                                middle.addView(v2FormulaLabel(""))
                                middle.addView(v2FormulaMenu(v2OperatorLabel(op), ops.map { it to v2OperatorLabel(it) }, op) { op = it; drawOperator() })
                            }
                            drawOperator()
                            var refresh: () -> Unit = {}
                            val right = if ((lhs == "self.previewStyle" || lhs == "self.previewSource") && !v2IsReference(previous)) {
                                val view = v2FormulaColumn()
                                // Opening an old condition must not silently change its saved value to standby.
                                val saved = previous as? String
                                val options = v2PreviewSources.entries.map { it.key to it.value }.toMutableList()
                                if (!saved.isNullOrBlank() && saved !in v2PreviewSources) {
                                    options.add(saved to v2PreviewSourceLabel(saved))
                                }
                                var selected = saved?.takeIf { it.isNotBlank() } ?: options.first().first
                                fun redraw() {
                                    view.removeAllViews()
                                    view.addView(v2FormulaLabel("首页展示方式"))
                                    view.addView(v2FormulaMenu(options.first { it.first == selected }.second, options, selected) { selected = it; redraw() })
                                }
                                redraw()
                                V2ValueModule(view, { selected }, { false })
                            } else v2ValueModule(previous ?: when (type) { "number" -> 0.0; "boolean" -> true; "object" -> JSONObject.NULL; else -> "" },
                                type, scope, listOfNotNull(queryAlias), null, false, type == "number", allowEmpty = type == "object",
                                booleanLabels = listOf(catalog.booleanValueLabel(lhs, true), catalog.booleanValueLabel(lhs, false)),
                                fixedOptions=options,displayFactor=v2DisplayFactor(lhs),dateValue=lhs=="self.date",changed = { refresh() })
                            read = right.read
                            val units = catalog.unitAlternatives(lhs)
                            val currentUnit = if(v2DisplayFactor(lhs)!=1.0) "%" else catalog.variableUnit(lhs)
                            if(units.size>1) right.view.addView(v2FormulaMenu(currentUnit,units.map { it to catalog.variableUnit(it) },lhs) { next ->
                                previous = runCatching { read() }.getOrNull()
                                lhs=next; drawComparison()
                            }) else if(currentUnit.isNotBlank() && v2DisplayFactor(lhs)==1.0) right.view.addView(v2Note(currentUnit))
                            refresh = v2FormulaLayout(card, listOf(left to 4f, middle to 1.7f, right.view to 4f), right.wrap)
                        }
                        drawComparison()
                        v2AddSection(content, card)
                        collect = { JSONObject().put("compare", JSONArray().put("[$lhs]").put(op).put(read())) }
                    }
                    else -> {
                        val q = node.optJSONObject("query")?.let { JSONObject(it.toString()) } ?: JSONObject()
                        val isRole = q.optString("source") == "role"
                        val alias = q.optString("as", if (isRole) "roleCandidate" else "candidate")
                        val selector = if (isRole) ({ "nearest" }) else v2Select(content,"选择方式",listOf("nearest","shortestWallRoute"),listOf("最近","沿墙最短路线"),q.optString("select"))
                        var saved = q.optString("saveAs")
                        val saveCard = v2Section()
                        fun drawSaved() {
                            saveCard.removeAllViews()
                            saveCard.addView(v2Header("保存结果", if (saved.isBlank()) "仅本次使用" else v2ReferenceLabel("self.vars.$saved")) {
                                v2ChooseUserVariable("object", allowNone = true) { saved = it; drawSaved() }
                            })
                        }
                        drawSaved(); v2AddSection(content, saveCard)
                        var where = q.optJSONObject("where") ?: JSONObject().put("compare", if (isRole) JSONArray().put("[$alias.distance]").put("<=").put(1.0) else JSONArray().put("[$alias.held]").put("==").put(true))
                        if (isRole && !where.has("all") && !where.has("any")) where = JSONObject().put("all", JSONArray().put(where))
                        val filter = v2Text(v2ConditionLabel(where),12f)
                        content.addView(filter)
                        content.addView(button("编辑筛选条件") { v2EditCondition(where,scope,alias) { where=it; filter.text=v2ConditionLabel(it) } })
                        collect = { JSONObject().put("query",q.put("source",if (isRole) "role" else "food").put("as",alias).put("output",q.optString("output",if (isRole) "role" else "food")).put("where",where).put("select",selector()).apply {
                            if(saved.isBlank()) remove("saveAs") else put("saveAs",saved)
                        }) }
                    }
                }
            }
            draw(current)
            var drawnKind = current
            if (group) {
                val row = form.getChildAt(0) as LinearLayout
                val spinner = row.getChildAt(1) as Spinner
                spinner.onItemSelectedListener = object: AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        if (type() != drawnKind) { drawnKind = type(); draw(drawnKind) }
                    }
                }
            }
            ({ done(if(recognized==null && drawnKind==current && EngineRegistry.objects(node.optJSONArray(current)).isEmpty()) {
                val result=collect(); if(result.optJSONArray(current)?.length()==0) node else result
            } else collect()) })
        }
    }
    private fun v2ChooseValueSource(scope: String, locals: List<String>, context: JSONObject?, expected: String, objectKind:String?=null, done: (String) -> Unit) {
        val catalog = EngineRegistry.Catalog
        fun compatible(type:String) = expected=="value" || type==expected || (expected=="edge" && type=="number")
        val groups = linkedMapOf<String, MutableList<Pair<String,JSONObject>>>()
        fun add(group:String,label:String,node:JSONObject) { groups.getOrPut(group){mutableListOf()}.add(label to node) }
        fun ref(id:String) = JSONObject().put("id",id)
        fun objectEntry(group:String,label:String,id:String,kind:String) {
            val children = mutableListOf<Pair<String,JSONObject>>()
            if(compatible("object") && (objectKind==null || kind==objectKind)) children.add("对象本身" to ref(id))
            catalog.publicProperties(kind).filter { compatible(it.type) }.forEach { p -> children.add(v2FoodPropertyLabel(p.id) to ref("$id.${p.id}")) }
            if(children.size==1 && children.first().first=="对象本身") add(group,label,ref(id))
            else if(children.isNotEmpty()) add(group,label,v2PickerBranch(children))
        }
        v2Entries(field="variables").forEach { (id,v) ->
            val type=v.optString("type"); val key="self.vars.$id"; val label=v2ReferenceLabel(key)
            if(type=="object") {
                val kind=v.optString("objectKind","any")
                if(expected!="object" || objectKind==null || kind==objectKind) objectEntry("自定义变量",label,key,kind)
            }
            else if(compatible(type)) add("自定义变量",label,ref(key))
        }
        val newType = when(expected) { "number","boolean","string","object" -> expected; "edge" -> "number"; else -> null }
        add("自定义变量","＋ 新建变量",JSONObject().put("new",true))
        catalog.variableDefinitions.values.filter { (scope=="all" || scope in it.scopes) && it.id !in catalog.hiddenVariables }.groupBy { catalog.variableGroup(it,scope) }.forEach { (category, defs) ->
            val entries = mutableListOf<Pair<String,JSONObject>>()
            defs.forEach { d ->
                val label=v2ReferenceLabel(d.id)
                if(d.type=="object") {
                    val props=mutableListOf<Pair<String,JSONObject>>()
                    if(compatible("object") && objectKind==null) props.add("对象本身" to ref(d.id))
                    catalog.publicProperties(if(d.id=="self.target") "target" else "any").filter { compatible(it.type) }.forEach { p -> props.add(v2FoodPropertyLabel(p.id) to ref(d.id+"."+p.id)) }
                    if(props.isNotEmpty()) entries.add(label to v2PickerBranch(props))
                } else if(compatible(d.type)) {
                    val alternatives=catalog.unitAlternatives(d.id)
                    if(alternatives.size>1) entries.add(label to v2PickerBranch(alternatives.map { catalog.variableUnit(it) to ref(it) }))
                    else entries.add(label to ref(d.id))
                }
            }
            if(entries.isNotEmpty()) add("系统变量",category,v2PickerBranch(entries))
        }
        if (compatible("string") && v2EventIds(context).any { it in setOf("food.consumed","food.unreachable",FoodLifecycle.EATEN) }) {
            for(k in FoodArt.fields) add("事件参数",catalog.parameterLabel("food.$k"),ref("event.food.$k"))
        }
        if (FoodLifecycle.EATEN in v2EventIds(context)) {
            catalog.eventDefinitions[FoodLifecycle.EATEN]?.parameters.orEmpty().filter { compatible(it.type) }.forEach { p ->
                if (p.id in setOf("role.name", "role.packName", "role.scale")) add("事件参数", "吃者" + catalog.parameterLabel(p.id.removePrefix("role.")), ref("event."+p.id))
            }
        }
        // Keep already-authored local aliases usable when editing older query conditions.
        locals.forEach { id -> objectEntry("当前条件对象",if(id.startsWith("role")) "查询角色" else "查询食物",id,if(id.startsWith("role")) "role" else "food") }
        v2GroupedPicker("选择变量",groups,opensDetails={it.optBoolean("new")}) { selected,finish ->
            if(selected.optBoolean("new")) v2CreateVariable(newType,objectKind) { done("[self.vars.$it]"); finish() }
            else { done("[${selected.optString("id")}]"); finish() }
        }
    }
    private fun v2QueryOutputs(node: JSONObject?): List<String> {
        if(node==null) return emptyList()
        node.optJSONObject("query")?.let { return listOf(it.optString("output")).filter { id -> id.isNotBlank() } }
        return ConditionEvaluator.queryOutputs(v2ExpandedCondition(node)).toList()
    }
    private fun v2Value(raw: String, previous: Any? = null): Any {
        if(previous is JSONObject && previous.optString("expression")==raw.trim()) return previous
        val product=raw.trim().split("*")
        if(product.size==2 && product[0].trim().startsWith("[") && product[0].trim().endsWith("]") && product[1].trim().toDoubleOrNull()!=null)
            return JSONObject().put("expression",raw.trim())
        return v2Literal(raw)
    }
    private fun v2Literal(raw: String): Any {
        val value = raw.trim()
        return when(value) { "true","是" -> true; "false","否" -> false; "null","无" -> JSONObject.NULL; else -> value.toDoubleOrNull() ?: value }
    }
    private fun v2ActionGuardCard(a: JSONObject, scope: String): LinearLayout {
        val card = v2Section()
        fun draw() {
            card.removeAllViews()
            card.addView(v2Header("行为执行条件", a.optJSONObject("conditions")?.let(::v2ConditionLabel) ?: "无条件") {
                v2EditCondition(a.optJSONObject("conditions") ?: JSONObject().put("all", JSONArray()), scope) { a.put("conditions", it); draw() }
            })
            a.optJSONObject("conditions")?.let { condition -> card.addView(v2ConditionTree(condition, { v2EditCondition(condition, scope) { a.put("conditions", it); draw() } }), LinearLayout.LayoutParams(-1, -2).apply { leftMargin = px(8) }) }
            if (a.has("conditions")) card.addView(button("移除执行条件") { a.remove("conditions"); draw() })
        }
        draw(); return card
    }

    private fun v2RadioOptions(parent: LinearLayout, options: List<Pair<String, String>>, selected: String, changed: (String) -> Unit) {
        val group = android.widget.RadioGroup(this).apply { orientation = LinearLayout.VERTICAL }
        val ids = linkedMapOf<Int, String>()
        options.forEach { (key, label) ->
            val radio = RadioButton(this).apply { id = View.generateViewId(); text = label; textSize = 14f }
            ids[radio.id] = key
            group.addView(radio, android.widget.RadioGroup.LayoutParams(-1, -2))
            if (key == selected) group.check(radio.id)
        }
        group.setOnCheckedChangeListener { _, id -> ids[id]?.let(changed) }
        parent.addView(group)
    }

    private fun v2IsReference(value: Any?): Boolean = value is String && value.startsWith("[") && value.endsWith("]")
    private fun v2FormulaDisplay(value: Any?): String {
        if (v2IsReference(value)) return v2ReferenceValueLabel(value.toString())
        if (value is Number) {
            val d = value.toDouble()
            return if (d.isFinite() && d >= Long.MIN_VALUE.toDouble() && d < Long.MAX_VALUE.toDouble() && d == d.toLong().toDouble()) d.toLong().toString() else value.toString()
        }
        if (value is JSONObject && value.has("calc")) {
            val calc = value.optJSONObject("calc") ?: return "无效表达式"
            fun part(raw: Any?): String = if (raw is JSONObject && (raw.has("calc") || raw.has("expression"))) "（${v2FormulaDisplay(raw)}）" else v2FormulaDisplay(raw)
            return part(calc.opt("left")) + " " + v2OperatorLabel(calc.optString("op")) + " " + part(calc.opt("right"))
        }
        if (value is JSONObject && value.has("expression")) {
            val pieces = value.optString("expression").split("*")
            if (pieces.size == 2) return v2FormulaDisplay(pieces[0].trim()) + " × " + v2DisplayValue(pieces[1].trim())
            return "无效表达式"
        }
        if (value is JSONObject && value.has("random")) {
            val range = value.optJSONObject("random") ?: return "无效随机范围"
            return v2FormulaDisplay(range.opt("min")) + " ～ " + v2FormulaDisplay(range.opt("max")) + if (range.optBoolean("integer")) "（整数）" else ""
        }
        return v2DisplayValue(value)
    }
    private fun v2OperatorLabel(op: String): String = when (op) { "*" -> "×"; "/" -> "÷"; "-" -> "−"; "==" -> "="; "!=" -> "≠"; ">=" -> "≥"; "<=" -> "≤"; else -> op }
    private fun v2FormulaOutline(): android.graphics.drawable.GradientDrawable = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = px(6).toFloat()
        setColor(getColor(R.color.cp_bg))
        setStroke(px(1).coerceAtLeast(1), getColor(R.color.cp_divider))
    }
    private fun v2FormulaColumn(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun v2FormulaLabel(label: String): TextView = v2Note(label).apply {
        minHeight = px(24)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(2), 0, 0, 0)
    }
    private fun v2FormulaChoice(label: String, subtle: Boolean = false, arrow: Boolean = true, click: (View) -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(if (subtle) 24 else 36)
            setPadding(px(if (subtle) 2 else 6), px(if (subtle) 1 else 5), px(if (subtle) 2 else 5), px(if (subtle) 1 else 5))
            if (!subtle) background = v2FormulaOutline()
            addView(v2Text(label, if (subtle) 12f else 13f).apply {
                if (subtle) setTextColor(getColor(R.color.cp_note))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (arrow) addView(v2Note("▾").apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(px(12), -2))
            rippleCard(this)
            setOnClickListener { click(this) }
        }
    private fun v2FormulaMenu(label: String, options: List<Pair<String, String>>, selected: String, subtle: Boolean = false, changed: (String) -> Unit): LinearLayout =
        v2FormulaChoice(label, subtle) { anchor ->
            val popup = PopupMenu(this, anchor)
            options.forEachIndexed { index, (key, name) ->
                popup.menu.add(1, index + 1, index, name).apply { isCheckable = true; isChecked = key == selected }
            }
            popup.menu.setGroupCheckable(1, true, true)
            popup.setOnMenuItemClickListener { item -> options.getOrNull(item.itemId - 1)?.let { changed(it.first) }; true }
            popup.show()
        }
    private fun v2FormulaInput(initial: String, numeric: Boolean): EditText = EditText(this).apply {
        textSize = 13f
        setTextColor(getColor(R.color.cp_title))
        includeFontPadding = false
        background = v2FormulaOutline()
        minimumHeight = px(36)
        minWidth = 0
        setPadding(px(6), px(5), px(6), px(5))
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        setSingleLine(numeric)
        if (!numeric) minLines = 1
        gravity = Gravity.CENTER_VERTICAL
        setText(initial)
    }
    private fun v2FormulaBodyFits(label: String, width: Int): Boolean {
        if (width <= px(24)) return false
        val paint = android.text.TextPaint().apply { textSize = 13f * resources.displayMetrics.scaledDensity }
        val layout = android.text.StaticLayout.Builder.obtain(label, 0, label.length, paint, (width - px(26)).coerceAtLeast(1))
            .setIncludePad(false).build()
        return layout.lineCount <= 3
    }
    private data class V2ValueModule(val view: LinearLayout, val read: () -> Any, val wrap: (Int) -> Boolean)
    // Preserve upper-row widths if the complete final module moves below.
    private fun v2FormulaLayout(parent: LinearLayout, parts: List<Pair<View, Float>>, wrapLast: (Int) -> Boolean = { false }): () -> Unit {
        val host = v2FormulaColumn()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        val continuation = v2FormulaColumn().apply { visibility = View.GONE }
        host.addView(row, LinearLayout.LayoutParams(-1, -2))
        host.addView(continuation, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = px(12); topMargin = px(4) })
        parent.addView(host, LinearLayout.LayoutParams(-1, -2))
        var wrapped = false
        fun arrange(next: Boolean) {
            row.removeAllViews(); continuation.removeAllViews()
            parts.forEachIndexed { index, (view, weight) ->
                val moved = next && index == parts.lastIndex
                row.addView(if (moved) View(this) else view, LinearLayout.LayoutParams(0, -2, weight).apply {
                    if (index > 0) leftMargin = px(5)
                })
                if (moved) continuation.addView(view, LinearLayout.LayoutParams(-1, -2))
            }
            continuation.visibility = if (next) View.VISIBLE else View.GONE
            wrapped = next
        }
        arrange(false)
        fun refresh() {
            if (host.width <= 0 || parts.size < 2) return
            val available = (host.width - px(5) * (parts.size - 1)).coerceAtLeast(1)
            val weight = parts.sumOf { it.second.toDouble() }.coerceAtLeast(1.0)
            val width = (available * parts.last().second / weight).toInt()
            val next = wrapLast(width)
            if (next != wrapped) arrange(next)
        }
        host.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) host.post { refresh() }
        }
        return { refresh() }
    }

    private fun v2ValueModule(previous: Any?, type: String, scope: String, locals: List<String>, context: JSONObject?,
                              allowRandom: Boolean = true, allowCalculation: Boolean = true, depth: Int = 0,
                              allowEmpty: Boolean = false, booleanLabels: List<String> = listOf("是", "否"),
                              objectKind:String?=null, fixedOptions:List<Pair<Any,String>> = emptyList(), displayFactor:Double=1.0, dateValue:Boolean=false,
                              changed: () -> Unit = {}): V2ValueModule {
        val view = v2FormulaColumn()
        val modes = mutableListOf<Pair<String, String>>()
        if (type != "object") modes.add("fixed" to "固定值")
        if(type=="object" && scope=="role") modes.add("objectTarget" to "直接指定对象")
        modes.add("reference" to "变量")
        if (type == "number" && allowRandom) modes.add("random" to "随机数")
        if (type == "number" && allowCalculation) modes.add("calc" to "表达式")
        if (allowEmpty) modes.add("empty" to "无")
        fun kind(value: Any?): String = when {
            value == JSONObject.NULL && allowEmpty -> "empty"
            v2IsReference(value) -> "reference"
            value is JSONObject && value.has("objectTarget") -> "objectTarget"
            value is JSONObject && value.has("random") -> "random"
            value is JSONObject && (value.has("calc") || value.has("expression")) -> "calc"
            type == "object" -> if(scope=="role") "objectTarget" else "reference"
            else -> "fixed"
        }
        val values = mutableMapOf<String, Any?>()
        val initial = kind(previous)
        values[initial] = previous
        var mode = initial.takeIf { key -> modes.any { it.first == key } } ?: modes.first().first
        var read: () -> Any? = { values[mode] }
        fun draw() {
            view.removeAllViews()
            val current = values[mode]
            read = { values[mode] }
            val selected = modes.first { it.first == mode }.second
            view.addView(v2FormulaMenu(selected, modes, mode, subtle = true) { next ->
                if (next != mode) {
                    values[mode] = runCatching { read() }.getOrNull()
                    mode = next; draw(); changed()
                }
            }, LinearLayout.LayoutParams(-1, -2))
            when (mode) {
                "fixed" -> if(dateValue) {
                    val cal=java.util.Calendar.getInstance()
                    val parts=current?.toString()?.split("-")
                    if(parts!=null && parts.size==3) runCatching { cal.set(parts[0].toInt(),parts[1].toInt()-1,parts[2].toInt()) }
                    val date="%04d-%02d-%02d".format(java.util.Locale.ROOT,cal.get(java.util.Calendar.YEAR),cal.get(java.util.Calendar.MONTH)+1,cal.get(java.util.Calendar.DAY_OF_MONTH))
                    read={date}
                    view.addView(v2FormulaChoice(date) {
                        android.app.DatePickerDialog(this,{ _,y,m,d ->
                            values["fixed"]="%04d-%02d-%02d".format(java.util.Locale.ROOT,y,m+1,d)
                            draw(); changed()
                        },cal.get(java.util.Calendar.YEAR),cal.get(java.util.Calendar.MONTH),cal.get(java.util.Calendar.DAY_OF_MONTH)).apply {
                            setCanceledOnTouchOutside(false)
                        }.show()
                    })
                } else if(fixedOptions.isNotEmpty()) {
                    val chosen=fixedOptions.firstOrNull { (v,_) -> v.toString()==current?.toString() || (v is Number && current is Number && v.toDouble()==current.toDouble()) } ?: fixedOptions.first()
                    read={ chosen.first }
                    view.addView(v2FormulaMenu(chosen.second,fixedOptions.map { it.first.toString() to it.second },chosen.first.toString()) { next ->
                        values["fixed"]=fixedOptions.first { it.first.toString()==next }.first; draw(); changed()
                    })
                } else when (type) {
                    "boolean" -> {
                        val state = (current as? Boolean ?: false).toString()
                        val options = listOf("true" to booleanLabels[0], "false" to booleanLabels[1])
                        read = { state == "true" }
                        view.addView(v2FormulaMenu(options.first { it.first == state }.second, options, state) { next -> values["fixed"] = next == "true"; draw(); changed() })
                    }
                    "edge" -> {
                        val options = listOf("0" to "下边", "1" to "左边", "2" to "右边", "3" to "上边")
                        val state = (current as? Number)?.toInt()?.toString()?.takeIf { key -> options.any { it.first == key } } ?: "0"
                        read = { state.toInt() }
                        view.addView(v2FormulaMenu(options.first { it.first == state }.second, options, state) { next -> values["fixed"] = next.toInt(); draw(); changed() })
                    }
                    else -> {
                        val input = v2FormulaInput(current?.takeUnless { it == JSONObject.NULL }?.let { if (it is Number) v2FormulaDisplay(it.toDouble()*displayFactor) else it.toString() } ?: if (type == "number") "0" else "", type == "number")
                        view.addView(input, LinearLayout.LayoutParams(-1, -2))
                        read = { if (type == "number") (input.text.toString().toDoubleOrNull()?.takeIf { it.isFinite() } ?: error("请输入有效数值"))/displayFactor else input.text.toString() }
                    }
                }
                "objectTarget" -> view.addView(v2FormulaChoice(current?.let(::v2DisplayValue) ?: "选择对象") {
                    v2EditDirectObject(current,objectKind) { values["objectTarget"]=it; draw(); changed() }
                })
                "reference" -> view.addView(v2FormulaChoice(current?.let(::v2FormulaDisplay) ?: "选择变量") {
                    v2ChooseValueSource(scope, locals, context, type,objectKind) { values["reference"] = it; draw(); changed() }
                })
                "random" -> view.addView(v2FormulaChoice(current?.let(::v2FormulaDisplay) ?: "设置范围", arrow = false) {
                    v2EditRandomValue(current, scope, locals, context) { values["random"] = it; draw(); changed() }
                })
                "calc" -> view.addView(v2FormulaChoice(current?.let(::v2FormulaDisplay) ?: "编辑表达式", arrow = false) {
                    v2EditCalculation(current, scope, locals, context, depth, allowRandom) { values["calc"] = it; draw(); changed() }
                })
                "empty" -> {
                    view.addView(v2Note("无"))
                    read = { JSONObject.NULL }
                }
            }
            if(displayFactor!=1.0) view.addView(v2Note(if(mode=="fixed") "%" else "比例（0～1）"))
        }
        draw()
        return V2ValueModule(view, {
            val result=read() ?: error("请配置${modes.first { it.first == mode }.second}")
            if(type=="object" && objectKind!=null && result!=JSONObject.NULL) {
                if(result is JSONObject && result.has("objectTarget")) require(result.optJSONObject("objectTarget")?.optString("source")==objectKind) { "目标对象类型不匹配" }
                if(result is String && result.startsWith("[self.vars.")) {
                    val id=result.removeSurrounding("[","]").removePrefix("self.vars.")
                    val variable=root.optJSONObject("variables")?.optJSONObject(id) ?: error("目标变量不存在")
                    require(variable.optString("type")=="object" && variable.optString("objectKind","any") in setOf(objectKind,"any")) { "目标对象类型不匹配" }
                }
            }
            result
        }, { width ->
            mode in setOf("calc", "reference", "random") && values[mode]?.let { !v2FormulaBodyFits(v2FormulaDisplay(it), width) } == true
        })
    }
    private fun v2ValueSource(form: LinearLayout, label: String, previous: Any?, type: String, scope: String,
                              locals: List<String>, context: JSONObject?, allowRandom: Boolean = true,
                              allowCalculation: Boolean = true, depth: Int = 0, allowEmpty: Boolean = false): () -> Any {
        val card = v2Section()
        card.addView(v2Text(label, 13f))
        val value = v2ValueModule(previous, type, scope, locals, context, allowRandom, allowCalculation, depth, allowEmpty)
        card.addView(value.view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2) })
        v2AddSection(form, card)
        return value.read
    }
    private fun v2EditRandomValue(previous: Any?, scope: String, locals: List<String>, context: JSONObject?, done: (JSONObject) -> Unit) {
        val old = (previous as? JSONObject)?.optJSONObject("random")
        editor("随机数", compact = true) { form ->
            val card = v2Section()
            var refresh: () -> Unit = {}
            val low = v2ValueModule(old?.opt("min") ?: 0.0, "number", scope, locals, context, false, false, changed = { refresh() })
            val high = v2ValueModule(old?.opt("max") ?: 1.0, "number", scope, locals, context, false, false, changed = { refresh() })
            val middle = v2FormulaColumn().apply {
                addView(v2FormulaLabel(""))
                addView(v2Text("～", 16f).apply { gravity = Gravity.CENTER; minHeight = px(36) })
            }
            card.addView(v2Note("最小值 ～ 最大值"))
            refresh = v2FormulaLayout(card, listOf(low.view to 4f, middle to 1f, high.view to 4f), high.wrap)
            var integer = old?.optBoolean("integer") ?: false
            val control = Switch(this).apply { isChecked = integer; setOnCheckedChangeListener { _, checked -> integer = checked } }
            v2ShortDivider(card)
            card.addView(v2SwitchRow("仅整数", "", control))
            v2AddSection(form, card)
            form.addView(v2Note("每次执行时重新取值。范围无效时不执行本次修改。"))
            ({
                val min = low.read(); val max = high.read()
                if (min is Number && max is Number) {
                    require(min.toDouble() <= max.toDouble()) { "最小值不能大于最大值" }
                    if (integer) require(kotlin.math.ceil(min.toDouble()) <= kotlin.math.floor(max.toDouble()) && min.toDouble() >= -9007199254740991.0 && max.toDouble() <= 9007199254740991.0) { "范围内没有有效整数" }
                }
                done(JSONObject().put("random", JSONObject().put("min", min).put("max", max).put("integer", integer)))
            })
        }
    }
    private fun v2EditCalculation(previous: Any?, scope: String, locals: List<String>, context: JSONObject?, depth: Int, allowRandom: Boolean, done: (JSONObject) -> Unit) {
        val old = (previous as? JSONObject)?.optJSONObject("calc")
        val legacy = (previous as? JSONObject)?.optString("expression").orEmpty().split("*")
        val left = old?.opt("left") ?: legacy.takeIf { it.size == 2 }?.first()?.trim() ?: 0.0
        val right = old?.opt("right") ?: legacy.takeIf { it.size == 2 }?.last()?.trim()?.toDoubleOrNull() ?: 1.0
        editor("表达式", compact = true) { form ->
            val card = v2Section()
            var refresh: () -> Unit = {}
            val first = v2ValueModule(left, "number", scope, locals, context, allowRandom, depth < 5, depth + 1, changed = { refresh() })
            val second = v2ValueModule(right, "number", scope, locals, context, allowRandom, depth < 5, depth + 1, changed = { refresh() })
            val options = listOf("+", "-", "*", "/").map { it to v2OperatorLabel(it) }
            var op = old?.optString("op")?.takeIf { key -> options.any { it.first == key } } ?: if (legacy.size == 2) "*" else "+"
            val middle = v2FormulaColumn()
            fun drawOperator() {
                middle.removeAllViews()
                middle.addView(v2FormulaLabel(""))
                middle.addView(v2FormulaMenu(v2OperatorLabel(op), options, op) { op = it; drawOperator() })
            }
            drawOperator()
            refresh = v2FormulaLayout(card, listOf(first.view to 4f, middle to 1.6f, second.view to 4f), second.wrap)
            v2AddSection(form, card)
            ({
                val a = first.read(); val b = second.read()
                if (op == "/" && b is Number) require(b.toDouble() != 0.0) { "除数不能为零" }
                done(JSONObject().put("calc", JSONObject().put("left", a).put("op", op).put("right", b)))
            })
        }
    }

    private fun v2EditSizeAction(original: JSONObject, scope: String, locals: List<String>, context: JSONObject?, done: (JSONObject) -> Unit) {
        val action = JSONObject(original.toString())
        editor("修改大小", compact = true) { form ->
            val ids = listOf("size.set", "size.add", "size.subtract", "size.multiply", "size.reset")
            val options = ids.zip(listOf("设置大小", "增加数值", "减少数值", "按倍率缩放", "恢复默认大小"))
            var mode = action.optString("type").takeIf { it in ids } ?: "size.set"
            var previous: Any? = action.opt("value") ?: 1.0
            var read: (() -> Any)? = null
            val card = v2Section()
            if (FoodLifecycle.EATEN in v2EventIds(context)) form.addView(v2Note("作用对象：吃掉该食物的角色"))
            fun draw() {
                card.removeAllViews()
                val method = v2FormulaColumn().apply {
                    addView(v2FormulaLabel("修改方式"))
                    addView(v2FormulaMenu(options.first { it.first == mode }.second, options, mode) { next ->
                        read?.let { previous = runCatching(it).getOrNull() ?: previous }
                        mode = next; draw()
                    })
                }
                if (mode == "size.reset") { read = null; card.addView(method) }
                else {
                    var refresh: () -> Unit = {}
                    val operand = v2ValueModule(previous, "number", scope, locals, context, changed = { refresh() })
                    read = operand.read
                    refresh = v2FormulaLayout(card, listOf(method to 1f, operand.view to 1f), operand.wrap)
                }
                card.addView(v2Note("实际大小受角色大小设置约束。"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) })
            }
            draw(); v2AddSection(form, card)
            v2AddSection(form, v2ActionGuardCard(action, scope))
            ({
                action.put("type", mode); action.remove("limit")
                if (mode == "size.reset") action.remove("value")
                else {
                    val n = read?.invoke() ?: error("请设置数值")
                    if (n is Number) require(n.toDouble() >= 0.0) { "大小数值不能为负数" }
                    action.put("value", n)
                }
                done(action)
            })
        }
    }
    private fun v2EditFacingAction(original: JSONObject, scope: String, locals: List<String>, context: JSONObject?, done: (JSONObject) -> Unit) {
        val action = JSONObject(original.toString())
        editor("修改朝向", compact = true) { form ->
            val ids = listOf("left", "right", "reverse", "random", "target")
            val old = when (action.optString("type")) {
                "facing.reverse" -> "reverse"; "facing.randomize" -> "random"; "facing.target" -> "target"; else -> action.optString("direction", "left")
            }
            val mode = v2Select(form, "修改方式", ids, listOf("朝左", "朝右", "反转朝向", "随机朝向", "朝向对象"), old)
            var target: Any? = action.opt("target") ?: v2DefaultTarget(locals, context)
            val targetCard = v2Section()
            fun drawTarget() {
                targetCard.removeAllViews()
                targetCard.addView(v2Header("目标", target?.let(::v2DisplayValue) ?: "选择对象") {
                    v2ChooseObjectTarget(scope,locals,context,target) { target=it; drawTarget() }
                })
            }
            drawTarget(); v2AddSection(form, targetCard)
            val spinner = (form.getChildAt(0) as? LinearLayout)?.getChildAt(1) as? Spinner
            targetCard.visibility = if (mode() == "target") View.VISIBLE else View.GONE
            spinner?.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { targetCard.visibility = if (mode() == "target") View.VISIBLE else View.GONE }
            }
            v2AddSection(form, v2ActionGuardCard(action, scope))
            ({
                action.remove("direction"); action.remove("target")
                when (mode()) {
                    "target" -> { require(target != null) { "请选择目标对象" }; action.put("type", "facing.target").put("target", target) }
                    "reverse" -> action.put("type", "facing.reverse")
                    "random" -> action.put("type", "facing.randomize")
                    else -> action.put("type", "facing.set").put("direction", mode())
                }
                done(action)
            })
        }
    }

    private fun v2EditVariableAction(original: JSONObject, scope: String, locals: List<String>, context: JSONObject?, done: (JSONObject) -> Unit) {
        val action = JSONObject(original.toString())
        var id = action.optString("variable").removePrefix("self.vars.")
        var operation = if (action.optString("type") == "variable.clear" || (action.opt("value") as? JSONObject)?.optBoolean("initial") == true) "reset" else action.optString("operation", "set")
        action.put("type", "variable.set")
        var value: Any? = action.opt("value").takeUnless { (it as? JSONObject)?.has("initial") == true }
        var capture: (() -> Any)? = null
        editor("修改变量", compact = true) { form ->
            val content = v2Section()
            fun draw() {
                content.removeAllViews()
                capture = null
                val variable = root.optJSONObject("variables")?.optJSONObject(id)
                val type = variable?.optString("type").orEmpty()
                val target = v2FormulaColumn().apply {
                    addView(v2FormulaLabel("将"))
                    addView(v2FormulaChoice(variable?.let { v2ReferenceLabel("self.vars.$id") } ?: "选择变量") {
                        v2ChooseUserVariable { selected ->
                            if (id != selected) { id = selected; operation = "set"; value = null; draw() }
                        }
                    })
                }
                if (variable == null) {
                    v2FormulaLayout(content, listOf(target to 3f, View(this) to 7f)); return
                }
                val ops = when (type) {
                    "number" -> listOf("set" to "设置为", "add" to "增加", "subtract" to "减少", "multiply" to "乘以", "divide" to "除以", "reset" to "恢复初始值")
                    "boolean" -> listOf("set" to "设置为", "toggle" to "反转状态", "reset" to "恢复初始值")
                    "object" -> listOf("set" to "设置目标", "reset" to "恢复初始值")
                    else -> listOf("set" to "设置为", "reset" to "恢复初始值")
                }
                if (ops.none { it.first == operation }) operation = "set"
                val method = v2FormulaColumn().apply {
                    addView(v2FormulaLabel("进行"))
                    addView(v2FormulaMenu(ops.first { it.first == operation }.second, ops, operation) { next ->
                        if (next != operation) {
                            capture?.let { value = runCatching(it).getOrNull() ?: value }
                            operation = next; draw()
                        }
                    })
                }
                if (operation in setOf("reset", "toggle")) {
                    v2FormulaLayout(content, listOf(target to 3f, method to 2.8f, View(this) to 4.2f))
                } else {
                    var refresh: () -> Unit = {}
                    val operand = v2ValueModule(value, type, scope, locals, context, objectKind=variable?.optString("objectKind","any")?.takeIf { it!="any" },changed = { refresh() })
                    capture = operand.read
                    refresh = v2FormulaLayout(content, listOf(target to 3f, method to 2.8f, operand.view to 4.2f), operand.wrap)
                }
            }
            draw()
            v2AddSection(form, content)
            v2AddSection(form, v2ActionGuardCard(action, scope))
            ({
                require(root.optJSONObject("variables")?.optJSONObject(id) != null) { "请选择自定义变量" }
                action.put("operation", operation)
                if (operation in setOf("reset", "toggle")) action.put("value", JSONObject().put("initial", operation == "reset"))
                else {
                    val operand = capture?.invoke() ?: error("请设置值")
                    if (operation == "divide" && operand is Number) require(operand.toDouble() != 0.0) { "除数不能为零" }
                    action.put("value", operand)
                }
                action.put("variable", id)
                done(action)
            })
        }
    }

    private fun v2EditThinkingAction(original: JSONObject, scope: String, done: (JSONObject) -> Unit) {
        val action = JSONObject(original.toString())
        editor("设置碎碎念", compact = true) { form ->
            val codes = listOf("cycle", "hold", "off")
            val labels = listOf("轮播", "持续", "不播放")
            var policy = action.optString("policy", "cycle").takeIf { it in codes } ?: "cycle"
            var selected = thinkingPoolJson(action)
            var changed = false
            val strategy = v2Section()
            val pool = v2Section()
            val pick = v2Select(strategy, "播放策略", codes, labels, policy)
            fun drawPool() {
                pool.removeAllViews()
                pool.addView(v2Header("碎碎念清单", "${selected.size} 条") {
                    chooseThinkingPool(selected, "设置碎碎念") { selected = LinkedHashMap(it); changed = true; drawPool() }
                })
                if (selected.isEmpty()) pool.addView(v2Note("尚未选择文本"))
                else selected.entries.forEach { (id, time) ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    row.addView(v2Text(thinkingBody(id), 12f), LinearLayout.LayoutParams(0, -2, 1f))
                    row.addView(v2Note("${time.first}–${time.second}ms"), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(5) })
                    pool.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4); bottomMargin = px(3) })
                }
                pool.visibility = if (policy == "off") View.GONE else View.VISIBLE
            }
            val spinner = (strategy.getChildAt(0) as LinearLayout).getChildAt(1) as Spinner
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { policy = pick(); drawPool() }
            }
            drawPool()
            v2AddSection(form, strategy); v2AddSection(form, pool)
            v2AddSection(form, v2ActionGuardCard(action, scope))
            ({
                action.put("policy", pick())
                if (changed) action.put("pool", JSONObject().apply {
                    selected.forEach { (id, time) -> put(id, JSONObject().put("min", time.first).put("max", time.second)) }
                })
                done(action)
            })
        }
    }

    private fun v2DefaultTarget(locals: List<String>, context: JSONObject?): String? =
        when { "role" in locals -> "[role]"; "food" in locals -> "[food]"; else -> null }

    private fun v2EditDirectObject(previous:Any?,objectKind:String?=null,done:(JSONObject)->Unit) {
        val old=(previous as? JSONObject)?.optJSONObject("objectTarget") ?: JSONObject()
        editor("指定对象",compact=true) { form ->
            val kinds=if(objectKind==null) listOf("role","food") else listOf(objectKind)
            val kind=v2Select(form,"对象",kinds,kinds.map { if(it=="food") "食物" else "角色" },old.optString("source",kinds.first()))
            val modes=if(objectKind=="food") listOf("nearest","name") else listOf("nearest","name","pack")
            val mode=v2Select(form,"选择方式",modes,modes.map { when(it) { "name"->"指定名称"; "pack"->"指定素材包"; else->"最近的对象" } },old.optString("match","nearest"))
            val name=entry(form,"名称",old.optString("value"))
            fun refresh() { formFieldOf(name).visibility=if(mode()=="nearest") View.GONE else View.VISIBLE }
            val spinner=(form.getChildAt(1) as LinearLayout).getChildAt(1) as Spinner
            spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent:AdapterView<*>?) {}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) { refresh() }
            }
            refresh()
            ({ require(kind()!="food" || mode()!="pack") { "食物不支持按素材包选择" }
                val value=JSONObject().put("source",kind()).put("match",mode())
                if(mode()!="nearest") value.put("value",name.text.toString().trim().also { require(it.isNotBlank()) { "请输入名称" } })
                done(JSONObject().put("objectTarget",value))
            })
        }
    }
    private fun v2ChooseObjectTarget(scope:String,locals:List<String>,context:JSONObject?,previous:Any?,done:(Any)->Unit) {
        optionsDialog("选择目标",listOf("直接指定对象","使用变量")) { i ->
            if(i==0) v2EditDirectObject(previous) { done(it) }
            else v2ChooseValueSource(scope,locals,context,"object") { done(it) }
        }
    }
    private fun editPositionAction(original:JSONObject,scope:String,locals:List<String>,context:JSONObject?,done:(JSONObject)->Unit) {
        val a=JSONObject(original.toString())
        val presets=listOf(0.0,0.5,1.0).flatMap { y -> listOf(0.0,0.5,1.0).map { x -> x to y } }
        val labels=listOf("左上","上方","右上","左侧","中央","右侧","左下","下方","右下")
        val oldX=a.opt("xRatio"); val oldY=a.opt("yRatio")
        val oldIndex=presets.indexOfFirst { (x,y) -> oldX is Number && oldY is Number && oldX.toDouble()==x && oldY.toDouble()==y }
        editor("移动到指定位置",compact=true) { form ->
            val mode=v2Select(form,"位置",listOf("preset","custom"),listOf("选择位置","自定义位置"),if(oldIndex>=0 || !a.has("xRatio")) "preset" else "custom")
            val grid=v2Section()
            var index=oldIndex.takeIf { it>=0 } ?: 4
            fun drawGrid() {
                grid.removeAllViews()
                for(r in 0..2) {
                    val row=detailListRow()
                    for(col in 0..2) {
                        val i=r*3+col
                        val tile=v2FormulaChoice(labels[i]+if(index==i) " ✓" else "",arrow=false) { index=i; drawGrid() }
                        row.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply { leftMargin=if(col==0) 0 else px(5) })
                    }
                    grid.addView(row)
                }
            }
            drawGrid(); v2AddSection(form,grid)
            val custom=v2Section()
            val x=v2ValueModule(oldX ?: 0.5,"number",scope,locals,context,displayFactor=100.0)
            val y=v2ValueModule(oldY ?: 0.5,"number",scope,locals,context,displayFactor=100.0)
            custom.addView(v2Text("横向位置",13f)); custom.addView(x.view)
            custom.addView(v2Text("纵向位置",13f)); custom.addView(y.view)
            v2AddSection(form,custom)
            val spinner=(form.getChildAt(0) as LinearLayout).getChildAt(1) as Spinner
            fun refresh() { grid.visibility=if(mode()=="preset") View.VISIBLE else View.GONE; custom.visibility=if(mode()=="custom") View.VISIBLE else View.GONE }
            spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent:AdapterView<*>?) {}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) { refresh() }
            }
            refresh()
            val speed=v2ValueSource(form,"速度",a.opt("speed") ?: if(a.length()==1) 150 else 1,"number",scope,locals,context)
            val unit=v2Select(form,"单位",listOf("px/s","rw/s"),listOf("px/s","rw/s"),a.optString("speedUnit",if(a.length()==1) "px/s" else "rw/s"))
            v2AddSection(form,v2ActionGuardCard(a,scope))
            ({
                val rx:Any=if(mode()=="preset") presets[index].first else x.read()
                val ry:Any=if(mode()=="preset") presets[index].second else y.read()
                listOf(rx,ry).forEach { if(it is Number) require(it.toDouble() in 0.0..1.0) { "位置必须在 0～100% 之间" } }
                a.put("xRatio",rx).put("yRatio",ry).put("speed",speed()).put("speedUnit",unit())
                done(a)
            })
        }
    }
    private fun v2EditAction(original: JSONObject, scope: String = "role", locals: List<String> = emptyList(), context: JSONObject? = null, done: (JSONObject) -> Unit) {
        if(ActionTree.isGroup(original)) {
            val group=JSONObject(original.toString())
            editor("行为组合",compact=true) { form ->
                val kind=v2Select(form,"执行方式",ActionTree.kinds,ActionTree.kinds.map(ActionTree::label),group.optString("type"))
                v2AddSection(form,v2ActionGuardCard(group,scope))
                ({ group.put("type",kind()); done(group) })
            }
            return
        }
        if (original.optString("type").startsWith("timer.")) { editTimerAction(original,scope,locals,context,done); return }
        if (original.optString("type") in setOf("leap.modify","physics.leap","physics.leapTo")) {
            editLeapAction(original,scope,locals,context,done); return
        }
        if (original.optString("type") == "config.set") { editSettingAction(original,scope,locals,context,done); return }
        if(original.optString("type")=="movement.position") { editPositionAction(original,scope,locals,context,done); return }
        if (original.optString("type") == "thinking.set") { v2EditThinkingAction(original, scope, done); return }
        if (original.optString("type").startsWith("size.")) {
            v2EditSizeAction(original, scope, locals, context, done); return
        }
        if (original.optString("type") in setOf("facing.modify", "facing.set", "facing.reverse", "facing.randomize", "facing.target")) {
            v2EditFacingAction(original, scope, locals, context, done); return
        }
        if (original.optString("type") in setOf("variable.set", "variable.clear")) {
            v2EditVariableAction(original, scope, locals, context, done)
            return
        }
        val a = JSONObject(original.toString())
        val d = EngineRegistry.Catalog.actionDefinitions[a.optString("type")] ?: return
        var refreshChains: (() -> Unit)? = null
        val relative=d.id in setOf("movement.approach","movement.retreat")
        val actionDialog = editor(if(relative) "靠近／远离对象" else d.name, compact = true) { form ->
            val moveKind=if(relative) v2Select(form,"移动方式",listOf("movement.approach","movement.retreat"),listOf("靠近","远离"),d.id) else ({ d.id })
            if (d.id.startsWith("size.")) form.addView(v2Text("大小以角色设置中的倍率为单位，受大小阈值限制；修改会同步到该角色的大小设置。恢复大小使用软件默认倍率。", 12f).apply { setTextColor(getColor(R.color.cp_note)) })
            val saves = mutableListOf<() -> Unit>()
            var animationOptions: LinearLayout? = null
            for (parameter in d.parameters) {
                val key = parameter.id
                if(d.id=="food.lure.stop" && key=="resume") continue
                when(parameter.type) {
                    "animationPool" -> {
                        var selected = jsonStrings(a.optJSONArray(key))
                        var changed=false
                        val card = v2Section()
                        fun drawPool() {
                            card.removeAllViews()
                            card.addView(v2Header("动画清单", "选择 · ${selected.size} 项") {
                                chooseModes(false, selected) { selected=it; changed=true; drawPool() }
                            })
                            if (selected.isEmpty()) card.addView(v2Text("尚未选择动画", 12f).apply { setTextColor(getColor(R.color.cp_note)) })
                            selected.forEach { mode ->
                                val row = detailListRow()
                                row.layoutParams = selectionRowParams()
                                addChainThumbnail(row, mode, root.getJSONObject("modes"), 40)
                                row.addView(linkedModeChains(listOf(mode), root.getJSONObject("modes"), "", 13f) { id -> openModeFromDetail(id) }.apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    setPadding(0, px(3), px(6), px(3))
                                }, LinearLayout.LayoutParams(0, -2, 1f))
                                row.addView(v2Text("−", 22f).apply {
                                    gravity = Gravity.CENTER
                                    contentDescription = "移除 $mode"
                                    setOnClickListener { selected=selected.filter { it != mode }; changed=true; drawPool() }
                                }, LinearLayout.LayoutParams(px(36), px(40)))
                                card.addView(row)
                            }
                        }
                        drawPool(); v2AddSection(form, card)
                        refreshChains = { drawPool() }
                        saves.add { if(changed || !a.has(key)) a.put(key,v2Array(selected)) }
                    }
                    "boolean" -> {
                        val control = Switch(this).apply { isChecked=a.optBoolean(key,parameter.defaultValue=="true") }
                        val note = when (key) {
                            "interrupt" -> "允许打断当前正在播放的动画。"
                            "avoidCurrent" -> "有其他动画可选时，避免再次选中当前动画。"
                            else -> ""
                        }
                        val card = if (d.id == "animation.set") animationOptions ?: v2Section().also { animationOptions = it; v2AddSection(form, it) }
                            else v2Section().also { v2AddSection(form, it) }
                        if (card.childCount > 0) v2ShortDivider(card)
                        card.addView(v2SwitchRow(v2ParamLabel(key), note, control))
                        val initial=control.isChecked
                        saves.add { if(a.has(key) || parameter.required || control.isChecked!=initial) a.put(key,control.isChecked) }
                    }
                    "enum" -> {
                        if(parameter.choices.isNotEmpty()) {
                            val originalValue=a.optString(key,parameter.defaultValue.orEmpty())
                            val choices=(parameter.choices+listOf(originalValue).filter { it.isNotBlank() }).distinct()
                            val pick=v2Select(form,v2ParamLabel(key),choices,choices.map { EngineRegistry.Catalog.choiceLabel(it) },originalValue)
                            val initial=originalValue.ifBlank { choices.first() }
                            saves.add { if(a.has(key) || parameter.required || pick()!=initial) a.put(key,pick()) }
                        }
                    }
                    "variable" -> {
                        val variables=v2Entries(field="variables")
                        if(variables.isNotEmpty()) {
                            val old=a.optString(key).removePrefix("self.vars.")
                            val ids=(variables.map { it.first }+listOf(old).filter { it.isNotBlank() }).distinct()
                            val labels=ids.map(::v2VariableName)
                            val pick=v2Select(form,"变量",ids,labels,old)
                            saves.add { if(pick()!=old || !a.has(key)) a.put(key,pick()) }
                        } else form.addView(v2Text("请先创建变量",12f))
                    }
                    else -> {
                        val previous=a.opt(key)
                        val travel=d.id in setOf("movement.approach","movement.retreat","movement.position")
                        val newTravel=travel && original.length()==1
                        val unitKey=if(travel && key in setOf("distance","speed")) key+"Unit" else ""
                        var unit=if(unitKey.isNotBlank()) a.optString(unitKey,if(newTravel) { if(key=="distance") "px" else "px/s" } else { if(key=="distance") "rw" else "rw/s" })
                            else when { d.id=="velocity.set" || key in setOf("vx","vy") -> "px/s"; d.id=="vibration.play" && key=="duration" -> "ms"; else -> "" }
                        var value: Any? = previous ?: if(newTravel && key=="speed") 150 else if(newTravel && key=="distance") { if(d.id=="movement.retreat") 200 else 50 } else parameter.defaultValue?.let { v2Value(it) } ?: if (key == "target" && parameter.type == "object" && d.id in setOf("movement.approach", "movement.retreat", "physics.leapTo")) v2DefaultTarget(locals, context) else null
                        if(d.id=="physics.throw" && key=="coefficient" && !a.has(key)) continue
                        val parameterCard=v2Section()
                        val label=when {
                            d.id=="velocity.set" && key=="x" -> "横向速度"
                            d.id=="velocity.set" && key=="y" -> "纵向速度"
                            else -> v2ParamLabel(key)
                        }
                        val kind=if(parameter.type=="object" && d.id in setOf("food.lure.start","movement.forage")) "food" else null
                        if(kind=="food" && value==null) value=JSONObject().put("objectTarget",JSONObject().put("source","food").put("match","nearest"))
                        val factor=if(key in setOf("xRatio","yRatio")) 100.0 else 1.0
                        if(factor!=1.0) unit=""
                        var refresh:()->Unit={}
                        val fixedOptions: List<Pair<Any,String>> = if(d.id=="physics.attach" && key=="side")
                            listOf(-1 to "最近可吸附边", 0 to "下边", 1 to "左边", 2 to "右边", 3 to "上边")
                            else emptyList()
                        val module=v2ValueModule(value,parameter.type,scope,locals,context,parameter.type=="number",parameter.type=="number",objectKind=kind,displayFactor=factor,fixedOptions=fixedOptions,changed={refresh()})
                        val left=v2FormulaColumn().apply { addView(v2FormulaLabel(label)) }
                        val controls=mutableListOf<Pair<View,Float>>(left to 2.6f,module.view to 5f)
                        if(unitKey.isNotBlank()) {
                            val options=if(key=="distance") listOf("px","rw") else listOf("px/s","rw/s")
                            val unitCard=v2FormulaColumn()
                            fun drawUnit() { unitCard.removeAllViews(); unitCard.addView(v2FormulaLabel("单位")); unitCard.addView(v2FormulaMenu(unit,options.map { it to it },unit) { unit=it; drawUnit() }) }
                            drawUnit(); controls.add(unitCard to 2.4f)
                        } else if(unit.isNotBlank()) controls.add(v2Note(unit) to 1.5f)
                        refresh=v2FormulaLayout(parameterCard,controls,module.wrap)
                        v2AddSection(form,parameterCard)
                        saves.add {
                            val result=module.read()
                            if(factor!=1.0 && result is Number) require(result.toDouble() in 0.0..1.0) { "位置必须在 0～100% 之间" }
                            if(kind=="food" && result is JSONObject && result.has("objectTarget")) {
                                result.optJSONObject("objectTarget")?.put(if(d.id=="food.lure.start") "heldOnly" else "reachableOnly",true)
                            }
                            a.put(key,result)
                            if(unitKey.isNotBlank()) a.put(unitKey,unit)
                        }
                    }
                }
            }
            v2AddSection(form, v2ActionGuardCard(a, scope))
            ({ saves.forEach { it() }; a.put("type",moveKind()); require(d.parameters.filter { it.required }.all { a.has(it.id) }) { "请补齐必填参数" }; done(a) })
        }
        refreshChains?.let { refresh -> modeChainPickerRefreshers[actionDialog] = refresh }
    }
    private fun v2RefreshVariableReferencesOnReturn(form: LinearLayout, redraw: () -> Unit) {
        var displayedRoot = root
        form.viewTreeObserver.addOnWindowFocusChangeListener { focused ->
            if (focused && displayedRoot !== root) {
                displayedRoot = root
                redraw()
            }
        }
    }

    private fun v2ShowVariableUses(name: String, uses: () -> List<Triple<String,String,String>>) {
        editor("使用关系 · $name", readOnly = true) { form ->
            fun draw() {
                form.removeAllViews()
                val current = uses()
                if (current.isEmpty()) form.addView(v2Text("尚未被功能或规则使用", 13f))
                current.forEach { (field, id, how) ->
                    val title = if (field == "functions") v2Name(id)
                        else if(field==CompoundConditions.FIELD) CompoundConditions.definition(root,id)?.optString("name",id) ?: id
                        else root.optJSONObject("rules")?.optJSONObject(id)?.optJSONObject("conditions")
                            ?.let { "规则 · " + v2ConditionLabel(it) } ?: "条件组合规则"
                    form.addView(v2EditRow(title, how, {
                        if (field == "functions") v2FunctionEditor(id)
                        else if(field==CompoundConditions.FIELD) v2CompoundEditor(id,CompoundConditions.definition(root,id)?.optString("scope","role") ?: "role") {}
                        else v2RuleEditor(id, null)
                    }))
                }
            }
            draw()
            v2RefreshVariableReferencesOnReturn(form) { draw() }
            ({})
        }
    }
    private fun v2CreateVariable(type: String? = null, objectKind: String? = null, done: (String) -> Unit) {
        val id = v2Id("v")
        v2VariableEditor(null, newKey = id, initialType = type ?: "number", fixedType = type != null, requiredObjectKind = objectKind) { done(id) }
    }
    private fun v2ChooseUserVariable(type: String? = null, allowNone: Boolean = false, done: (String) -> Unit) {
        val choices = v2Entries(field = "variables").filter { (_, v) -> type == null || v.optString("type") == type }
        val names = (if (allowNone) listOf("仅本次使用") else emptyList()) +
            choices.map { (id, _) -> v2ReferenceLabel("self.vars.$id") } + "＋ 新建变量"
        optionsDialog("选择自定义变量", names) { i ->
            val index = i - if (allowNone) 1 else 0
            when {
                index < 0 -> done("")
                index == choices.size -> v2CreateVariable(type, done = done)
                else -> done(choices[index].first)
            }
        }
    }
    private fun v2Variables() {
        editor("变量管理", readOnly = true) { form ->
            fun draw() {
                form.removeAllViews()
                form.addView(v2Header("自定义变量", "新建") { v2CreateVariable { draw() } })
                val entries = v2Entries(field = "variables")
                if (entries.isEmpty()) form.addView(v2Text("暂无自定义变量。可用于记录状态、数值或对象。", 12f))
                entries.forEach { (key, v) ->
                    val refs = v2VariableUses(key)
                    val summary = v2TypeLabel(v.optString("type")) + "（初始值：" + v2DisplayValue(v.opt("default")) + "）" + "\n" + "${refs.size} 处使用"
                    val card = v2Section()
                    card.addView(v2EditRow(v2ReferenceLabel("self.vars.$key"), summary, { v2VariableEditor(key) { draw() } }) {
                        optionsDialog(v2VariableName(key), listOf("使用关系", "删除")) { option ->
                            if (option == 0) v2ShowVariableUses(v2VariableName(key)) { v2VariableUses(key) }
                            else if (v2VariableUses(key).isNotEmpty()) Toast.makeText(this, "请先移除使用该变量的条件或行为", Toast.LENGTH_LONG).show()
                            else showConfirmDialog(title="删除变量", bodyHtml="删除该变量定义。", positiveText="删除") {
                                change { it.getJSONObject("variables").remove(key) }; draw()
                            }
                        }
                    })
                    v2AddSection(form, card)
                }
                val system = v2Section()
                system.addView(v2Header("系统变量", "${EngineRegistry.Catalog.variableDefinitions.size} 项") {
                    editor("系统变量", readOnly = true) { box ->
                        fun drawSystem() {
                            box.removeAllViews()
                            EngineRegistry.Catalog.variableDefinitions.values.filter { it.id !in EngineRegistry.Catalog.hiddenVariables || v2VariableUses(it.id,true).isNotEmpty() }.groupBy { d ->
                                EngineRegistry.Catalog.variableGroup(d,"role")
                            }.forEach { (category, definitions) ->
                                val section = v2Section()
                                section.addView(v2Text(category, 14f))
                                definitions.forEach { d ->
                                    val count = v2VariableUses(d.id, true).size
                                    val row = v2EditRow(v2ReferenceLabel(d.id), v2TypeLabel(d.type) + " · $count 处使用", {
                                        v2ShowVariableUses(d.name) { v2VariableUses(d.id, true) }
                                    })
                                    val body = row.getChildAt(0) as LinearLayout
                                    body.removeViewAt(0)
                                    val title = v2TitleWithHelp(v2ReferenceValueLabel(d.id), EngineRegistry.Catalog.help(d.id), 13f)
                                    // Wrap the title and help as a unit, leaving the arrow at the far right.
                                    val titleText = title.getChildAt(0)
                                    titleText.layoutParams = (titleText.layoutParams as LinearLayout.LayoutParams).apply { weight = 1f }
                                    body.addView(title, 0, LinearLayout.LayoutParams(-2, -2))
                                    section.addView(row)
                                }
                                v2AddSection(box, section)
                            }
                        }
                        drawSystem()
                        v2RefreshVariableReferencesOnReturn(box) { drawSystem() }
                        ({})
                    }
                })
                v2AddSection(form, system)
            }
            draw()
            v2RefreshVariableReferencesOnReturn(form) { draw() }
            ({})
        }
    }
    private fun v2TypeLabel(type:String):String=when(type) { "number"->"数值"; "boolean"->"是 / 否"; "string"->"文本"; "object"->"对象"; else->type }
    private fun v2VariableEditor(key: String?, newKey: String? = null, initialType: String = "number", fixedType: Boolean = false, requiredObjectKind: String? = null, onSaved: () -> Unit = {}) {
        val old=key?.let { root.optJSONObject("variables")?.optJSONObject(it) } ?: JSONObject()
        editor(if(key==null) "新建变量" else "变量 · ${old.optString("name")}") { form ->
            val name=entry(form,"名称",old.optString("name"))
            val type=v2Select(form,"记录内容",listOf("number","boolean","string","object"),listOf("数值","是 / 否","文本","对象"),old.optString("type",initialType))
            if (fixedType || (key!=null && v2VariableUses(key).isNotEmpty())) ((form.getChildAt(1) as LinearLayout).getChildAt(1) as Spinner).isEnabled = false
            val objectKind = v2Select(form,"对象类型",listOf("any","role","food"),listOf("任意对象","角色","食物"),requiredObjectKind ?: old.optString("objectKind","any"))
            val kindRow = form.getChildAt(form.childCount-1)
            if(requiredObjectKind!=null || (key!=null && v2VariableUses(key).isNotEmpty())) (kindRow as? LinearLayout)?.getChildAt(1)?.isEnabled=false
            form.addView(v2Text("数值：次数、心情等\n是 / 否：状态\n文本：名称或文字\n对象：角色或食物，可读取对象属性", 12f).apply { setTextColor(getColor(R.color.cp_note)) })
            val initial=entry(form,"初始值",old.optString("default",if(initialType=="number") "0" else ""))
            val initialRow=formFieldOf(initial)
            val boolInitial=v2Select(form,"初始状态",listOf("true","false"),listOf("是","否"),old.optString("default","false"))
            val boolRow=form.getChildAt(form.childCount-1)
            fun refreshInitial() {
                kindRow.visibility=if(type()=="object") View.VISIBLE else View.GONE
                initialRow.visibility=if(type() in listOf("boolean","object")) View.GONE else View.VISIBLE
                boolRow.visibility=if(type()=="boolean") View.VISIBLE else View.GONE
                initial.inputType=if(type()=="number") InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED else InputType.TYPE_CLASS_TEXT
            }
            refreshInitial()
            (form.getChildAt(1) as LinearLayout).getChildAt(1).let { it as Spinner }.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { refreshInitial() }
            }
            if(key!=null) {
                form.addView(v2Header("使用关系", "${v2VariableUses(key).size} 处") {
                    v2ShowVariableUses(v2ReferenceLabel("self.vars.$key")) { v2VariableUses(key) }
                })
                form.addView(button("删除变量") {
                    val uses=v2VariableUses(key)
                    if(uses.isNotEmpty()) Toast.makeText(this,"请先解除 ${uses.size} 处功能或规则引用",Toast.LENGTH_LONG).show()
                    else showConfirmDialog(title="删除变量",bodyHtml="删除变量定义，不影响其他素材。",positiveText="删除") {
                        change { it.getJSONObject("variables").remove(key) }; onSaved(); navigationDialogs.lastOrNull()?.dismiss()
                    }
                })
            }
            ({ val label=name.text.toString().trim()
                require(label.isNotBlank() && !label.startsWith("_") && label.none { it in "[]" }) { "变量名称不能为空、不能以下划线开头或包含方括号" }
                require(v2Entries(field="variables").none { (id,v) -> id!=key && v.optString("name").trim()==label }) { "变量名称已存在" }
                val t=type()
                if(key!=null && v2VariableUses(key).isNotEmpty()) {
                    require(t==old.optString("type") && (t!="object" || objectKind()==old.optString("objectKind","any"))) { "变量正在使用，不能修改类型" }
                }
                val value:Any = when(t) { "object" -> JSONObject.NULL; "number" -> initial.text.toString().ifBlank { "0" }.toDoubleOrNull() ?: error("请输入数值"); "boolean" -> boolInitial()=="true"; else -> initial.text.toString() }
                change { j -> val vars=j.optJSONObject("variables") ?: JSONObject().also { j.put("variables",it) }
                    vars.put(key ?: newKey ?: v2Id("v"),JSONObject(old.toString()).put("name",label).put("type",t).put("default",value).apply {
                        if(t=="object") put("objectKind",objectKind()) else remove("objectKind")
                    }) }; onSaved()
            })
        }
    }
    private fun v2Rules(initial: JSONObject? = null, scope: String = "role", draft: V2RuleDraft? = null) {
        if (initial != null) {
            v2RuleEditor(null, initial, scope, draft)
            return
        }
        editor("条件组合规则", readOnly = true) { form ->
            fun draw() {
                form.removeAllViews()
                val saved = v2Section()
                saved.addView(v2Header("已配置的关系",""))
                val entries = v2RuleEntries()
                if (entries.isEmpty()) saved.addView(v2Note("尚未单独配置，满足条件的功能均可执行。"))
                entries.forEach { (id,rule) ->
                    val condition = rule.optJSONObject("conditions") ?: return@forEach
                    saved.addView(v2EditRow(v2ConditionLabel(condition),v2RuleSummary(rule),{ v2RuleEditor(id,null,onSaved = { draw() }) }))
                }
                v2AddSection(form,saved)
                val explore = v2Section()
                explore.addView(v2Header("查看其他条件组合","选择条件") { v2RuleEditor(null,null,onSaved = { draw() }) })
                val events = v2RuleFunctions().flatMap { (_,fn) ->
                    val scope = fn.optString("scope","role")
                    v2EventIds(fn.optJSONObject("conditions")).map { scope to it }
                }.groupingBy { it }.eachCount().filterValues { it > 1 }
                events.entries.sortedByDescending { it.value }.forEach { (item,count) ->
                    val (scope,event) = item
                    val condition = JSONObject().put("event",event)
                    explore.addView(v2EditRow(v2ConditionLabel(condition),"${count} 个功能使用此事件",{ v2RuleEditor(null,condition,scope,onSaved = { draw() }) }))
                }
                v2AddSection(form,explore)
            }
            draw()
            ({})
        }
    }

    // A single scene editor: the user sees functions and their actual relationship, not engine stages.
    private fun v2RuleEditor(key: String?, initial: JSONObject?, scopeHint: String? = null,
                             draft: V2RuleDraft? = null, onSaved: () -> Unit = {}) {
        val originalRule = key?.let { id -> v2RuleEntries(draft).firstOrNull { it.first == id }?.second }
        var scope = scopeHint ?: originalRule?.let(::v2RuleScope) ?: "role"
        var scenario = JSONObject((initial ?: originalRule?.optJSONObject("conditions") ?: JSONObject().put("all",JSONArray())).toString())
        var editKey: String? = null
        var loadedVersion: String? = null
        var dirty = false
        var inheritCount = 0
        var selection = mutableListOf<JSONObject>()
        var excluded = linkedSetOf<String>()
        var order = mutableListOf<String>()
        var exclusive = linkedSetOf<String>()
        val scopeLabels = linkedMapOf("role" to "桌面角色", "preview" to "首页预览", "food" to "食物")
        fun allowedRules() = v2RuleEntries(draft).filter { (_,r) -> v2RuleScope(r) == scope }
        fun load(preferred: String? = null) {
            val entries = allowedRules()
            val exact = entries.firstOrNull { (id,r) -> id == preferred } ?: entries.firstOrNull { (_,r) ->
                r.optString("scope") == scope && r.optJSONObject("conditions")?.let { v2SameScene(it,scenario) } == true
            }
            editKey = exact?.first
            loadedVersion = exact?.second?.toString()
            val matching = entries.filter { (_,r) -> r.optJSONObject("conditions")?.let { v2SceneMatches(it,scenario) } == true }
            val effective = if (exact != null) listOf(exact.second) else RuleEngine.effective(matching.map { CompoundConditions.expandedEntry(root,it.second,scope) })
            inheritCount = if (exact == null) effective.size else 0
            selection = effective.flatMap { EngineRegistry.objects(it.optJSONArray("selection")) }.map { JSONObject(it.toString()) }.toMutableList()
            excluded = effective.flatMap { jsonStrings(it.optJSONArray("exclude")) }.toCollection(linkedSetOf())
            order = effective.flatMap { jsonStrings(it.optJSONArray("order")) }.distinct().toMutableList()
            exclusive = effective.flatMap { jsonStrings(it.optJSONArray("exclusiveResources")) }.toCollection(linkedSetOf())
            dirty = false
        }
        load(key)
        editor("条件组合规则", compact = true) { form ->
            lateinit var draw: () -> Unit
            fun save() {
                if (!dirty) return
                CompoundConditions.expand(root,scenario,scope)
                require(v2RuleBranches(scenario)?.any(RuleEngine::consistent) != false) { "当前条件组合无法同时满足" }
                val id = editKey ?: v2Id("r")
                val old = v2RuleEntries(draft).firstOrNull { it.first == id }?.second
                require(old?.toString() == loadedVersion) { "此规则已被修改，请重新打开" }
                val rule = JSONObject().put("conditions",scenario)
                    .put("exclude",v2Array(excluded)).put("selection",v2Array(selection))
                    .put("order",v2Array(order)).put("exclusiveResources",v2Array(exclusive))
                val savedScope = scope
                if (savedScope.isNotBlank()) rule.put("scope",savedScope)
                if (draft != null) draft.pending[id] = rule
                else change { j ->
                    val rules = j.optJSONObject("rules") ?: JSONObject().also { j.put("rules",it) }
                    require(rules.optJSONObject(id)?.toString() == loadedVersion) { "此规则已被修改，请重新打开" }
                    require(v2Entries(j,"rules").none { (other,r) -> other != id && r.optString("scope") == savedScope &&
                        r.optJSONObject("conditions")?.let { v2SameScene(it,scenario) } == true }) { "已有相同条件组合的规则，请重新打开" }
                    rules.put(id,rule)
                }
                editKey = id
                loadedVersion = rule.toString()
                dirty = false
                inheritCount = 0
                onSaved()
            }
            fun switchScene(next: JSONObject, nextScope: String = scope, preferred: String? = null) {
                if (nextScope == scope && preferred == null && v2SameScene(next,scenario)) return
                if (v2RuleBranches(next)?.any(RuleEngine::consistent) == false) {
                    Toast.makeText(this,"这些条件不能同时满足",Toast.LENGTH_SHORT).show(); return
                }
                fun go() { scenario = JSONObject(next.toString()); scope = nextScope; load(preferred); draw() }
                if (!dirty) go()
                else optionsDialog("当前关系尚未保存",listOf("保存并切换条件","放弃本次修改并切换")) { choice ->
                    if (choice == 0) runCatching { save() }.onSuccess { go() }.onFailure {
                        Toast.makeText(this,it.message ?: "保存失败",Toast.LENGTH_LONG).show()
                    } else go()
                }
            }
            fun resetRule() {
                val id = editKey ?: return
                val delete = {
                    val old = v2RuleEntries(draft).firstOrNull { it.first == id }?.second
                    require(old?.toString() == loadedVersion) { "此规则已被修改，请重新打开" }
                    if (draft != null) draft.pending[id] = null
                    else change { it.getJSONObject("rules").remove(id) }
                    load(); onSaved(); draw()
                }
                optionsDialog("恢复已有配置",listOf("移除当前条件组合的单独配置")) {
                    runCatching(delete).onFailure { Toast.makeText(this,it.message ?: "操作失败",Toast.LENGTH_LONG).show() }
                }
            }
            fun removeMembership(ids: Set<String>, keep: JSONObject? = null) {
                selection.filter { it !== keep }.forEach { g ->
                    g.put("functions",v2Array(EngineRegistry.items(g.optJSONArray("functions")).filter { item ->
                        (if (item is JSONObject) item.optString("id") else item as? String) !in ids
                    }))
                }
                selection.removeAll { it !== keep && v2GroupIds(it).isEmpty() }
            }
            fun modified() { dirty = true; draw() }
            fun name(id: String): String = v2RuleFunctions(draft).firstOrNull { it.first == id }?.second?.optString("name",id) ?: id
            fun detail(id: String, fn: JSONObject?) {
                if (fn == null) return
                if (draft?.id == id) {
                    editor("当前功能",readOnly = true) { box ->
                        box.addView(v2Text(fn.optString("name"),15f))
                        box.addView(v2Note(fn.optJSONObject("conditions")?.let(::v2ConditionLabel).orEmpty()))
                        box.addView(v2Text(v2RuleActionText(fn),13f))
                        ({})
                    }
                } else v2FunctionEditor(id)
            }
            fun conditionText(missing: List<List<JSONObject>>): String =
                missing.filter { it.isNotEmpty() }.joinToString("；或 ") { branch -> branch.joinToString("、",transform=::v2ConditionLabel) }
            fun extendScene(relation: V2RelatedFunction) {
                val alternatives = relation.additions.filter { it.isNotEmpty() }
                if (alternatives.isEmpty()) {
                    relation.fn.optJSONObject("conditions")?.let { condition ->
                        switchScene(JSONObject().put("all",v2Array(listOf(scenario,condition))))
                    }
                    return
                }
                fun use(branch: List<JSONObject>) {
                    val facts = (if (scenario.has("all")) EngineRegistry.objects(scenario.optJSONArray("all")) else listOf(scenario)) + branch
                    val unique = facts.distinctBy { it.toString() }
                    switchScene(if (unique.size == 1) unique.first() else JSONObject().put("all",v2Array(unique)))
                }
                if (alternatives.size == 1) use(alternatives.first())
                else optionsDialog("补充哪组条件",alternatives.map { it.joinToString("、",transform=::v2ConditionLabel) }) { use(alternatives[it]) }
            }
            fun editGroup(index: Int?, seeds: List<String> = emptyList()) {
                val old = index?.let { selection.getOrNull(it) }
                val related = v2RelatedFunctions(scenario,scope,draft).associateBy { it.id }
                val previous = old?.let(::v2GroupIds).orEmpty()
                val ids = (previous + seeds + related.keys).distinct()
                val all = v2RuleFunctions(draft).associate { it.first to it.second }
                val chosen = (previous + seeds).toMutableSet()
                val ranks = ids.associateWith { id -> (old?.let { v2RuleRank(it,id) } ?: 1).toString() }.toMutableMap()
                val weights = ids.associateWith { id -> v2FormulaDisplay(old?.let { v2RuleWeight(it,id) } ?: 1.0) }.toMutableMap()
                var ranked = old?.optString("type") in setOf("ranked","priority")
                var allExecute = false
                editor("调整执行关系",compact = true) { box ->
                    val panel = v2Section()
                    val inputs = mutableMapOf<String,Pair<EditText?,EditText>>()
                    fun capture() { inputs.forEach { (id,pair) ->
                        pair.first?.let { ranks[id] = it.text.toString() }
                        weights[id] = pair.second.text.toString()
                    } }
                    fun rows() {
                        panel.removeAllViews(); inputs.clear()
                        val mode = if (allExecute) "all" else if (ranked) "ranked" else "random"
                        val options = listOf("all" to "满足条件的都执行","random" to "随机执行其中一个","ranked" to "优先执行其中一个")
                        panel.addView(v2FormulaMenu(options.first { it.first == mode }.second,options,mode) {
                            capture(); allExecute = it == "all"; ranked = it == "ranked"; rows()
                        })
                        if (!allExecute) {
                            val heading = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                            heading.addView(v2Note("参与竞争的功能"),LinearLayout.LayoutParams(0,-2,1f))
                            if (ranked) heading.addView(v2Note("优先级").apply { gravity = Gravity.CENTER },LinearLayout.LayoutParams(px(47),-2))
                            heading.addView(v2Note("权重").apply { gravity = Gravity.CENTER },LinearLayout.LayoutParams(px(47),-2))
                            panel.addView(heading,LinearLayout.LayoutParams(-1,-2).apply { topMargin = px(6) })
                        }
                        ids.forEach { id ->
                            val fn = all[id]
                            val relation = related[id]
                            val row = detailListRow().apply { selectionSurface(this); setPadding(px(2),px(3),px(4),px(3)) }
                            val check = CheckBox(this).apply {
                                isChecked = id in chosen
                                contentDescription = name(id)
                                setOnCheckedChangeListener { _,checked ->
                                    capture(); if (checked) chosen.add(id) else chosen.remove(id); rows()
                                }
                            }
                            row.addView(check,LinearLayout.LayoutParams(px(36),px(42)))
                            val labels = v2FormulaColumn()
                            labels.addView(v2Text(name(id),13f))
                            val notes = listOfNotNull(fn?.let(::v2RuleActionText),fn?.let(::v2RuleProbability)?.takeIf { it.isNotBlank() },
                                if (relation == null) "当前条件下不参与" else if (!relation.matched) "还需："+conditionText(relation.additions).ifBlank { "其他条件" } else null,
                                if (id in excluded) "此时不执行" else null,
                                if (selection.any { it !== old && id in v2GroupIds(it) }) "已在其他执行关系中" else null)
                            if (notes.isNotEmpty()) labels.addView(v2Note(notes.joinToString("\n")),LinearLayout.LayoutParams(-1,-2).apply { topMargin = px(2) })
                            row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
                            labels.setOnClickListener { check.isChecked = !check.isChecked }
                            if (!allExecute && id in chosen) {
                                val rank = if (ranked) v2FormulaInput(ranks[id] ?: "1",true).apply { gravity = Gravity.CENTER; inputType = InputType.TYPE_CLASS_NUMBER } else null
                                rank?.let { row.addView(it,LinearLayout.LayoutParams(px(45),-2).apply { leftMargin = px(3) }) }
                                val weight = v2FormulaInput(weights[id] ?: "1",true).apply { gravity = Gravity.CENTER }
                                row.addView(weight,LinearLayout.LayoutParams(px(45),-2).apply { leftMargin = px(3) })
                                inputs[id] = rank to weight
                            }
                            panel.addView(row,LinearLayout.LayoutParams(-1,-2).apply { topMargin = px(5) })
                        }
                        if (!allExecute) panel.addView(v2Note(if (ranked) "数字越小越优先，同级按权重随机。功能自身的触发概率仍然有效。" else "从本次满足条件且通过概率判断的功能中按权重选一个。"),
                            LinearLayout.LayoutParams(-1,-2).apply { topMargin = px(5) })
                    }
                    rows(); v2AddSection(box,panel)
                    ({
                        capture()
                        if (!allExecute) require(chosen.size >= 2) { "请选择至少两个功能" }
                        val next = if (allExecute) null else JSONObject().put("type",if (ranked) "ranked" else "random").put("functions",v2Array(
                            ids.filter { it in chosen }.map { id ->
                                val weight = weights[id]?.toDoubleOrNull() ?: error("请输入有效权重")
                                require(weight.isFinite() && weight > 0) { "权重必须大于零" }
                                val rank = if (ranked) ranks[id]?.toIntOrNull() ?: error("优先级必须为正整数") else 1
                                require(rank >= 1) { "优先级必须为正整数" }
                                JSONObject().put("id",id).put("weight",weight).apply { if (ranked) put("priority",rank) }
                            }
                        ))
                        if (old != null) selection.remove(old)
                        removeMembership(chosen)
                        excluded.removeAll(chosen)
                        if (next != null) selection.add((index ?: selection.size).coerceAtMost(selection.size),next)
                        modified()
                    })
                }
            }
            fun functionMenu(id: String, fn: JSONObject?) {
                val group = selection.indexOfFirst { id in v2GroupIds(it) }
                val options = mutableListOf(if (id in excluded) "恢复执行" else "此时不执行")
                if (group >= 0) options.add("退出择一关系")
                options.add("与其他功能调整执行关系")
                if (fn != null) options.add("查看功能")
                optionsDialog(name(id),options) { n ->
                    when (options[n]) {
                        "恢复执行" -> { excluded.remove(id); modified() }
                        "此时不执行" -> { excluded.add(id); modified() }
                        "退出择一关系" -> { removeMembership(setOf(id)); modified() }
                        "与其他功能调整执行关系" -> editGroup(group.takeIf { it >= 0 },listOf(id))
                        "查看功能" -> detail(id,fn)
                    }
                }
            }
            fun editOrder(related: List<V2RelatedFunction>) {
                val ids = (related.map { it.id }.filter { it !in excluded } + order).distinct().sorted().toMutableList()
                val current = order.filter { it in ids }.distinct()
                val slots = ids.indices.filter { ids[it] in current }
                slots.forEachIndexed { i,slot -> ids[slot] = current[i] }
                var useDefault = order.isEmpty()
                editor("执行顺序",compact = true) { box ->
                    val list = v2Section()
                    fun rows() {
                        list.removeAllViews()
                        list.addView(v2Note("只调整已经选中的功能的先后顺序，不改变谁能执行。"))
                        ids.forEachIndexed { i,id ->
                            val row = detailListRow()
                            row.addView(v2Text("${i+1}. ${name(id)}",13f),LinearLayout.LayoutParams(0,-2,1f))
                            listOf("↑" to -1,"↓" to 1).forEach { (label,delta) ->
                                row.addView(v2Text(label,20f).apply {
                                    gravity = Gravity.CENTER; isEnabled = i+delta in ids.indices
                                    setOnClickListener { if (i+delta in ids.indices) { java.util.Collections.swap(ids,i,i+delta); useDefault = false; rows() } }
                                },LinearLayout.LayoutParams(px(36),px(40)))
                            }
                            list.addView(row)
                        }
                        list.addView(v2Header("恢复默认顺序",if (useDefault) "已使用" else "") { ids.sort(); useDefault = true; rows() })
                    }
                    rows(); v2AddSection(box,list)
                    ({ order = if (useDefault) mutableListOf() else ids.toMutableList(); modified() })
                }
            }
            fun editResource(resource: String) {
                editor(v2RuleResourceLabel(resource)+"执行方式",compact = true) { box ->
                    var onlyFirst = resource in exclusive
                    val card = v2Section()
                    fun rows() {
                        card.removeAllViews()
                        card.addView(v2FormulaMenu(if (onlyFirst) "仅执行首个" else if (resource == "animation") "依次播放" else "全部执行",
                            listOf("all" to if (resource == "animation") "依次播放" else "全部执行","first" to "仅执行首个"),
                            if (onlyFirst) "first" else "all") { onlyFirst = it == "first"; rows() })
                        card.addView(v2Note("只影响此类行为；其他行为仍可执行。首个以实际执行顺序为准。"))
                    }
                    rows(); v2AddSection(box,card)
                    ({ if (onlyFirst) exclusive.add(resource) else exclusive.remove(resource); modified() })
                }
            }
            draw = {
                form.removeAllViews()
                val conditions = v2Section()
                conditions.addView(v2Header("当以下条件满足时","编辑") { v2EditCondition(scenario,scope) { switchScene(it) } })
                val facts = if (scenario.has("all")) EngineRegistry.objects(scenario.optJSONArray("all")) else listOf(scenario)
                if (facts.isEmpty()) conditions.addView(v2Note("请选择要查看的条件。"))
                else facts.forEach { node ->
                    conditions.addView(v2TitleWithHelp(v2ConditionLabel(node),v2PickerHelp(node),13f),LinearLayout.LayoutParams(-1,-2).apply { leftMargin = px(8); topMargin = px(3); bottomMargin = px(2) })
                }
                conditions.addView(v2Header("＋ 添加条件","") {
                    v2ChooseCondition(scope,context = scenario) { added ->
                        switchScene(JSONObject().put("all",v2Array(facts + added)))
                    }
                })
                if (draft == null) {
                    val choices = scopeLabels.entries.map { it.key to it.value }
                    val row = detailListRow()
                    row.addView(v2Note("适用对象"),LinearLayout.LayoutParams(0,-2,1f))
                    row.addView(v2FormulaMenu(scopeLabels[scope] ?: scope,choices,scope,true) { next ->
                        if (next != scope) switchScene(JSONObject().put("all",JSONArray()),next)
                    },LinearLayout.LayoutParams(0,-2,1f))
                    conditions.addView(row)
                }
                v2AddSection(form,conditions)
                if (facts.isEmpty()) {
                    if (editKey == null) form.addView(v2Note("选择条件后展示可能执行的功能。"))
                    else form.addView(v2Header("恢复已有配置","") { resetRule() })
                } else {
                    val related = v2RelatedFunctions(scenario,scope,draft)
                    val byId = related.associateBy { it.id }
                    val all = v2RuleFunctions(draft).associate { it.first to it.second }
                    val direct = related.filter { it.matched }
                    val possible = related.filterNot { it.matched }
                    val groups = selection.map { v2GroupIds(it).toSet() }
                    val members = groups.flatten().toSet()
                    val card = v2Section()
                    val status = if (dirty) "待保存" else if (editKey != null) "已单独配置" else if (inheritCount > 0) "沿用已有配置" else "默认"
                    card.addView(v2Header("功能执行关系",status))
                    if (inheritCount > 1) card.addView(v2Note("当前沿用多处配置。单独保存后，本组合将按此处显示的关系执行。"))
                    else if (editKey == null && selection.isEmpty() && excluded.isEmpty()) card.addView(v2Note("满足自身条件及触发概率的功能均可执行。"))
                    fun functionRow(id: String, group: JSONObject? = null): LinearLayout {
                        val fn = all[id]
                        val relation = byId[id]
                        val title = name(id) + if (draft?.id == id) " · 当前功能" else ""
                        val notes = listOfNotNull(fn?.let(::v2RuleActionText),fn?.let(::v2RuleProbability)?.takeIf { it.isNotBlank() },
                            if (relation == null) "当前条件下不参与" else if (!relation.matched) "还需满足："+conditionText(relation.additions).ifBlank { "其他条件" } else null,
                            if (id in excluded) "此时不执行" else null)
                        val row = v2EditRow(title,notes.joinToString("\n"),{ detail(id,fn) }) { functionMenu(id,fn) }
                        if (group != null) {
                            val ranked = group.optString("type") in setOf("ranked","priority")
                            val weight = v2RuleWeight(group,id)
                            val rankText = if (ranked) "${v2RuleRank(group,id)}级" else ""
                            val weightText = if (group.optString("type") != "priority") "权重 ${v2FormulaDisplay(weight)}" else ""
                            row.addView(v2Note(listOf(rankText,weightText).filter { it.isNotEmpty() }.joinToString("\n")).apply { gravity = Gravity.END },
                                row.childCount-1,LinearLayout.LayoutParams(-2,-2).apply { leftMargin = px(4) })
                        }
                        return row
                    }
                    selection.forEachIndexed { index,g ->
                        val ids = v2GroupIds(g)
                        // Keep unrelated inherited groups intact, but do not fill this screen with them.
                        val visible = ids.filter { it in byId || all[it] == null }
                        if (visible.isNotEmpty() || (editKey != null && ids.isNotEmpty())) {
                            val group = v2Section()
                            val ranked = g.optString("type") in setOf("ranked","priority")
                            group.addView(v2EditRow(if (ranked) "优先执行其中一个" else "随机执行其中一个","",{ editGroup(index) }) {
                                optionsDialog("执行关系",listOf("编辑关系","移除关系")) { option ->
                                    if (option == 0) editGroup(index) else { selection.removeAt(index); modified() }
                                }
                            }.apply { background = null })
                            visible.sortedBy { v2RuleRank(g,it) }.forEach { id -> group.addView(functionRow(id,g),LinearLayout.LayoutParams(-1,-2).apply { leftMargin = px(4); topMargin = px(4) }) }
                            if (ids.size > visible.size) group.addView(v2Note("另有 ${ids.size-visible.size} 个成员不参与当前条件。点击标题查看。"))
                            if (ranked && g.optString("type") == "ranked") group.addView(v2Note("优先级数字越小越优先，同级按权重随机。"))
                            v2AddSection(card,group)
                        }
                    }
                    direct.filter { it.id !in members && it.id !in excluded }.forEach { card.addView(functionRow(it.id)) }
                    val disabled = excluded.filter { it !in members && (it in byId || editKey != null) }
                    if (disabled.isNotEmpty()) {
                        v2ShortDivider(card); card.addView(v2Note("此时不执行"))
                        disabled.forEach { card.addView(functionRow(it)) }
                    }
                    if (direct.isEmpty() && selection.none { g -> v2GroupIds(g).any { it in byId } }) card.addView(v2Note("目前没有确定满足条件的功能。"))
                    if (members.size != groups.sumOf { it.size }) card.addView(v2Note("部分功能在多个已有关系中，按关系顺序进行选择；重新调整时将移出原关系。"))
                    // A shared resource is actionable only when two functions can actually participate together.
                    val resourceMap = linkedMapOf<String,MutableList<V2RelatedFunction>>()
                    related.filter { it.id !in excluded }.forEach { item ->
                        v2Actions(item.fn).mapNotNull(EngineRegistry.Catalog::resource).distinct().forEach { resource ->
                            resourceMap.getOrPut(resource) { mutableListOf() }.add(item)
                        }
                    }
                    fun canCompete(a: V2RelatedFunction,b: V2RelatedFunction): Boolean {
                        if (groups.any { a.id in it && b.id in it }) return false
                        val ac = a.fn.optJSONObject("conditions") ?: return false
                        val bc = b.fn.optJSONObject("conditions") ?: return false
                        val joint = JSONObject().put("all",v2Array(listOf(scenario,ac,bc)))
                        return v2RuleBranches(joint)?.any(RuleEngine::consistent) != false
                    }
                    val competition = resourceMap.mapValues { (_,items) ->
                        items.filter { a -> items.any { b -> a.id != b.id && canCompete(a,b) } }
                    }.filterValues { it.size >= 2 }
                    if (competition.isNotEmpty() || exclusive.isNotEmpty()) {
                        v2ShortDivider(card)
                        for (resource in (competition.keys + exclusive).distinct()) {
                            val items = competition[resource].orEmpty()
                            val names = items.joinToString("、") { name(it.id) }
                            val label = v2RuleResourceLabel(resource)
                            val summary = (if (items.isNotEmpty()) names+"\n" else "") +
                                (when {
                                    resource in exclusive -> "仅执行首个对应行为"
                                    resource == "animation" -> "可能同时播放动画"
                                    resource == "thinking" -> "可能同时设置碎碎念"
                                    else -> "可能同时修改"+label
                                })
                            val row = v2EditRow(label,summary,{
                                if (items.size < 2) editResource(resource)
                                else optionsDialog("调整"+label+"关系",listOf("调整功能执行关系","仅调整"+label+"执行方式")) { option ->
                                    if (option == 0) editGroup(null,items.map { it.id }) else editResource(resource)
                                }
                            })
                            card.addView(row)
                        }
                    }
                    if (related.size >= 2) {
                        card.addView(v2Header("＋ 调整其他功能关系","") { editGroup(null) })
                        card.addView(v2Header("执行顺序",if (order.isEmpty()) "默认" else "已调整") { editOrder(related) })
                    }
                    if (editKey != null) card.addView(v2Header("恢复已有配置","") { resetRule() })
                    v2AddSection(form,card)
                    val extra = possible.filter { it.id !in members && it.id !in excluded }
                    if (extra.isNotEmpty()) {
                        val others = v2Section()
                        others.addView(v2Header("还可能触发的功能","${extra.size} 项"))
                        extra.forEach { item ->
                            val note = listOfNotNull(v2RuleActionText(item.fn),v2RuleProbability(item.fn).takeIf { it.isNotBlank() },
                                "还需满足："+conditionText(item.additions).ifBlank { "其他条件组合" }).joinToString("\n")
                            others.addView(v2EditRow(name(item.id),note,{ extendScene(item) }) {
                                optionsDialog(name(item.id),listOf("补充条件并查看","查看功能","与其他功能调整执行关系")) { option ->
                                    when (option) {
                                        0 -> extendScene(item)
                                        1 -> detail(item.id,item.fn)
                                        2 -> editGroup(null,listOf(item.id))
                                    }
                                }
                            })
                        }
                        v2AddSection(form,others)
                    }
                    val specials = allowedRules().filter { (_,r) ->
                        val cond = r.optJSONObject("conditions")
                        cond != null && !v2SameScene(scenario,cond) && v2SceneMatches(scenario,cond)
                    }
                    if (specials.isNotEmpty()) {
                        val more = v2Section()
                        more.addView(v2Header("其他已配置的条件组合",""))
                        specials.forEach { (id,r) ->
                            val cond = r.getJSONObject("conditions")
                            more.addView(v2EditRow(v2ConditionLabel(cond),v2RuleSummary(r),{ switchScene(cond,scope,id) }))
                        }
                        v2AddSection(form,more)
                    }
                }
                if (draft != null && (dirty || draft.pending.isNotEmpty())) form.addView(v2Note("规则随当前功能一同保存。"))
            }
            draw()
            ({ save() })
        }
    }

    private fun functions() = v2Functions()

    private fun bindModeToFunctions(modeId: String, onSaved: () -> Unit = {}) {
        editor("绑定功能",subtitle="动画 · $modeId") { form ->
            val original=v2Entries().associate { (id,fn) -> id to fn.toString() }
            val entries=original.map { (id,json) -> id to JSONObject(json) }
            val expandedFunctions=mutableSetOf<String>()
            val expandedGroups=mutableSetOf<String>()
            fun refs(fn: JSONObject)=v2Actions(fn).filter { it.optString("type")=="animation.set" }
            fun count(fn: JSONObject)=refs(fn).count { modeId in jsonStrings(it.optJSONArray("modes")) }
            entries.filter { (_,fn) -> count(fn)>0 }.forEach { (id,fn) ->
                expandedFunctions.add(id)
                expandedGroups.addAll(jsonStrings(fn.optJSONArray("groups")).ifEmpty { listOf("未分组") })
            }
            val summary=v2Note("")
            val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            form.addView(summary); form.addView(list)
            fun draw() {
                list.removeAllViews()
                val bound=entries.count { count(it.second)>0 }
                val total=entries.sumOf { count(it.second) }
                summary.text=if(total==0) "未绑定功能" else "已绑定 $bound 个功能 · $total 处引用"
                fun animationRow(parent: LinearLayout, owner: JSONObject, action: JSONObject, title: String) {
                    val modes=jsonStrings(action.optJSONArray("modes"))
                    val row=detailListRow(); selectionSurface(row)
                    val check=CheckBox(this).apply { isChecked=modeId in modes }
                    row.addView(check,LinearLayout.LayoutParams(px(42),px(42)))
                    val labels=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
                    labels.addView(v2Text(title,13f))
                    val desc=listOfNotNull(v2ActionSummary(action),
                        action.optJSONObject("conditions")?.let { "执行条件："+v2ConditionSummary(it) }).joinToString("\n")
                    labels.addView(v2Note(desc))
                    row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
                    parent.addView(row,selectionRowParams(0))
                    check.setOnCheckedChangeListener { _,on ->
                        if(on) {
                            action.put("modes",v2Array((modes+modeId).distinct())); draw()
                        } else if(modes.size==1 && modeId in modes) {
                            showConfirmDialog(title="取消绑定",bodyHtml="这是该动画行为中的最后一个动画。取消绑定将移除此动画行为，其他行为与组合保持不变。",positiveText="取消绑定") {
                                owner.optJSONArray("actions")?.let { ActionTree.remove(it,action) }; draw()
                            }
                            // Restore the check until the confirmation has been accepted.
                            draw()
                        } else { action.put("modes",v2Array(modes.filter { it!=modeId })); draw() }
                    }
                    rippleClick(row) { check.isChecked=!check.isChecked }
                }
                fun drawBindings(parent: LinearLayout, owner: JSONObject, fn: JSONObject, depth: Int, inherited: JSONObject?) {
                    if(depth>48) return
                    val array=owner.optJSONArray("actions") ?: JSONArray().also { owner.put("actions",it) }
                    EngineRegistry.objects(array).forEach { action ->
                        if(action.optString("type")=="animation.set") animationRow(parent,owner,action,"播放动画")
                        else if(ActionTree.isGroup(action)) {
                            val box=v2Section()
                            box.addView(v2Text(ActionTree.label(action.optString("type")),13f))
                            action.optJSONObject("conditions")?.let { box.addView(v2Note("执行条件："+v2ConditionSummary(it))) }
                            val children=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(if(depth<3) px(7) else 0,0,0,0) }
                            val combined=action.optJSONObject("conditions")?.let { guard ->
                                JSONObject().put("all",v2Array(listOfNotNull(inherited,guard)))
                            } ?: inherited
                            drawBindings(children,action,fn,depth+1,combined); box.addView(children)
                            parent.addView(box,LinearLayout.LayoutParams(-1,-2).apply { topMargin=px(4) })
                        }
                    }
                    val initializing=RoleSettingCapabilities.hasInitialization(fn.optJSONObject("conditions")?.let(::v2ExpandedCondition))
                    if(!initializing && depth<48) parent.addView(v2Header("＋ 新建动画行为","") {
                        val scope=fn.optString("scope","role")
                        val initial=JSONObject().put("type","animation.set").put("modes",v2Array(listOf(modeId)))
                        v2EditAction(initial,scope,v2QueryOutputs(inherited),inherited) { action ->
                            if(modeId !in jsonStrings(action.optJSONArray("modes"))) action.put("modes",v2Array(jsonStrings(action.optJSONArray("modes"))+modeId))
                            array.put(action); draw()
                        }
                    })
                }
                for(group in (v2Groups()+"未分组").distinct()) {
                    val members=entries.filter { (_,fn) -> group in jsonStrings(fn.optJSONArray("groups")).ifEmpty { listOf("未分组") } }
                    if(members.isEmpty()) continue
                    functionItem(list,group,"",0,immediate=true,folderCount="${members.size}项",folderOpened=group in expandedGroups) {
                        if(!expandedGroups.add(group)) expandedGroups.remove(group); draw()
                    }
                    if(group !in expandedGroups) continue
                    members.forEach { (id,fn) ->
                        val card=v2Section()
                        val title=fn.optString("name",id)
                        val condition=fn.optJSONObject("conditions")?.let(::v2ConditionSummary).orEmpty()
                        val count=count(fn); val refs=refs(fn)
                        val simple=refs.size==1 && EngineRegistry.objects(fn.optJSONArray("actions")).none(ActionTree::isGroup)
                        if(simple) {
                            animationRow(card,fn,refs.first(),title)
                            card.addView(v2Note("功能条件："+condition))
                            card.addView(v2Header("其他绑定位置",if(id in expandedFunctions) "收起" else "展开") {
                                if(!expandedFunctions.add(id)) expandedFunctions.remove(id); draw()
                            })
                        } else card.addView(v2EditRow((if(id in expandedFunctions) "▾ " else "▸ ")+title,
                            listOf(condition,if(count>0) "$count 处引用" else "未绑定").filter { it.isNotBlank() }.joinToString("\n"),{
                                if(!expandedFunctions.add(id)) expandedFunctions.remove(id); draw()
                            }))
                        if(id in expandedFunctions) {
                            val nested=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(px(7),0,0,0) }
                            if(simple) {
                                val initializing=RoleSettingCapabilities.hasInitialization(fn.optJSONObject("conditions")?.let(::v2ExpandedCondition))
                                if(!initializing) nested.addView(v2Header("＋ 新建动画行为","") {
                                    val initial=JSONObject().put("type","animation.set").put("modes",v2Array(listOf(modeId)))
                                    v2EditAction(initial,fn.optString("scope","role"),v2QueryOutputs(fn.optJSONObject("conditions")),fn.optJSONObject("conditions")) { action ->
                                        if(modeId !in jsonStrings(action.optJSONArray("modes"))) action.put("modes",v2Array(jsonStrings(action.optJSONArray("modes"))+modeId))
                                        fn.getJSONArray("actions").put(action); draw()
                                    }
                                })
                            } else drawBindings(nested,fn,fn,0,fn.optJSONObject("conditions"))
                            card.addView(nested)
                        }
                        list.addView(card,selectionRowParams(1))
                    }
                }
            }
            draw()
            ({ val changed=entries.filter { (id,fn) -> fn.toString()!=original[id] }
                if(changed.isNotEmpty()) change { json ->
                    val functions=json.getJSONObject("functions")
                    changed.forEach { (id,fn) ->
                        require(functions.optJSONObject(id)?.toString()==original[id]) { "功能已在其他窗口修改，请重新打开绑定弹窗" }
                        functions.put(id,fn)
                    }
                }
                onSaved()
            })
        }
    }

    private fun chooseModes(single: Boolean, initial: List<String>,
                            headerTitle: String? = null, headerDescription: String? = null,
                            footerNote: String? = null, onConfirm: (List<String>) -> Unit) {
        val modeIds = ids()
        val selected = linkedSetOf<String>().apply {
            val valid = initial.filter { it in modeIds }
            addAll(if (single) valid.take(1) else valid)
        }
        fun currentGroupedModes(): List<Pair<String, List<String>>> {
            val currentIds = ids()
            val groups = (knownGroups() + "未分组").distinct()
            val memberships = currentIds.associateWith { modeGroups(it) }
            return groups.mapNotNull { group ->
                val candidates = currentIds.filter { modeId ->
                    val belonging = memberships[modeId].orEmpty()
                    if (group == "未分组") belonging.isEmpty() else group in belonging
                }
                if (candidates.isEmpty()) null else group to candidates
            }
        }
        var groupedModes = currentGroupedModes()
        // A successor initially expands only the group containing the current choice.
        val expanded = mutableSetOf<String>()
        if (single) selected.firstOrNull()?.let { mode ->
            expanded.add(groupedModes.firstOrNull { (group, candidates) ->
                mode in candidates
            }?.first ?: "未分组")
        }
        val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
        val (frame, body) = pickerShell(dialog,
            headerTitle ?: if (single) "选择后续动画" else "选择功能动画",
            headerDescription)
        var refreshImported: (List<String>) -> Unit = {}
        externalPackButton(body, "mode", single) { imported -> refreshImported(imported) }
        if (!footerNote.isNullOrBlank()) body.addView(text(footerNote, 11f).apply {
            setTextColor(getColor(R.color.cp_sub))
            setPadding(0, px(6), 0, px(8))
        })
        val selectionInfo = text("", 12f).apply { setTextColor(getColor(R.color.cp_note)) }
        body.addView(selectionInfo)
        val listing = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val viewport = ScrollView(this).apply { addView(listing) }
        body.addView(viewport,
            LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * .55f).toInt()))

        // Keep each group's views alive. Expanding only changes its child container,
        // exactly as the main animation folder list does.
        val choiceButtons = mutableMapOf<String, MutableList<android.widget.CompoundButton>>()
        val chainLabels = mutableListOf<Pair<String, TextView>>()
        val chainImages = mutableListOf<Pair<String, ImageView>>()
        val groupCounts = mutableMapOf<String, TextView>()
        val folderCheckRefreshers = mutableListOf<() -> Unit>()
        var automaticRadio: android.widget.RadioButton? = null
        var syncingChoices = false
        fun refreshSelection() {
            syncingChoices = true
            selectionInfo.text = if (single) "后续动画：${selected.firstOrNull() ?: "自动（由系统决定）"}"
                else "已选 ${selected.size} 个动画"
            automaticRadio?.isChecked = selected.isEmpty()
            choiceButtons.forEach { (name, controls) ->
                controls.forEach { it.isChecked = name in selected }
            }
            groupedModes.forEach { (group, candidates) ->
                groupCounts[group]?.text = "${candidates.count { it in selected }}/${candidates.size}"
            }
            folderCheckRefreshers.forEach { it() }
            syncingChoices = false
        }
        fun selectMode(name: String) {
            if (single) {
                if (selected.size != 1 || name !in selected) {
                    selected.clear()
                    selected.add(name)
                }
            } else if (!selected.add(name)) selected.remove(name)
            refreshSelection()
        }
        fun redrawGroups() {
            val previousScroll = viewport.scrollY
            listing.removeAllViews()
            choiceButtons.clear()
            chainLabels.clear()
            chainImages.clear()
            groupCounts.clear()
            folderCheckRefreshers.clear()
            automaticRadio = null
            groupedModes = currentGroupedModes()
            if (single) {
                val automatic = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    selectionSurface(this)
                    setPadding(px(10), 0, px(8), 0)
                    minimumHeight = px(46)
                }
                automaticRadio = android.widget.RadioButton(this).apply {
                    isChecked = selected.isEmpty()
                    contentDescription = "自动（由系统决定）"
                    setOnClickListener {
                        if (selected.isNotEmpty()) {
                            selected.clear()
                            refreshSelection()
                        } else isChecked = true
                    }
                }
                automatic.addView(automaticRadio, LinearLayout.LayoutParams(px(42), px(46)))
                automatic.addView(text("自动（由系统决定）", 15f).apply {
                    setPadding(0, 0, 0, 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                rippleClick(automatic) {
                    if (selected.isNotEmpty()) {
                        selected.clear()
                        refreshSelection()
                    }
                }
                listing.addView(automatic, selectionRowParams())
            }
            groupedModes.forEach { (group, candidates) ->
                val children = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = if (group in expanded) View.VISIBLE else View.GONE
                }
                fun fillChildren() {
                    if (children.childCount != 0) return
                    candidates.forEach { name ->
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            selectionSurface(this)
                            setPadding(px(10), 0, px(5), 0)
                            minimumHeight = px(48)
                        }
                        val check: android.widget.CompoundButton = if (single) {
                            android.widget.RadioButton(this).apply {
                                isChecked = name in selected
                                contentDescription = "选择后续动画：$name"
                                setOnClickListener { selectMode(name) }
                            }
                        } else {
                            CheckBox(this).apply {
                                isChecked = name in selected
                                setOnCheckedChangeListener { _, checked ->
                                    if (syncingChoices) return@setOnCheckedChangeListener
                                    if (checked) selected.add(name) else selected.remove(name)
                                    refreshSelection()
                                }
                            }
                        }
                        choiceButtons.getOrPut(name) { mutableListOf() }.add(check)
                        row.addView(check, LinearLayout.LayoutParams(px(42), px(48)))
                        chainImages.add(name to addChainThumbnail(row, name, root.getJSONObject("modes"), 36))
                        val chainLabel = linkedModeChains(listOf(name), root.getJSONObject("modes"),
                            "", 12f) { mode -> openModeFromDetail(mode) }.apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, px(2), px(6), px(2))
                        }
                        chainLabels.add(name to chainLabel)
                        row.addView(chainLabel, LinearLayout.LayoutParams(0, -2, 1f))
                        children.addView(row, selectionRowParams(1))
                        rippleClick(row) {
                            if (single) selectMode(name) else check.isChecked = !check.isChecked
                        }
                    }
                }
                lateinit var header: PickerGroupHeader
                header = pickerGroupHeader(group, group in expanded,
                    candidates.count { it in selected }, candidates.size) {
                    // Do not rebuild the list or wait for the ripple to finish.
                    val open = if (group in expanded) {
                        expanded.remove(group)
                        false
                    } else {
                        expanded.add(group)
                        true
                    }
                    if (open) fillChildren()
                    children.visibility = if (open) View.VISIBLE else View.GONE
                    header.glyph.text = if (open) "▾ 📂" else "▸ 📁"
                }
                groupCounts[group] = header.counter
                if (!single) {
                    val (folderCheck, refreshCheck) = pickerFolderCheckbox(
                        group, candidates, { it in selected }) { all ->
                        if (all) selected.addAll(candidates)
                        else selected.removeAll(candidates.toSet())
                        refreshSelection()
                    }
                    folderCheckRefreshers.add(refreshCheck)
                    insertPickerFolderCheckbox(header.card, folderCheck, 10)
                }
                listing.addView(header.card, selectionRowParams())
                listing.addView(children)
                if (group in expanded) fillChildren()
            }
            refreshSelection()
            viewport.post { viewport.scrollTo(0, previousScroll) }
        }
        refreshImported = { imported ->
            if (single) selected.clear()
            selected.addAll(imported)
            redrawGroups()
        }
        redrawGroups()

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, px(12), 0, 0) }
        actions.addView(dialogButton("取消", primary = false) { dialog.dismiss() },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = px(5) })
        actions.addView(dialogButton("确认", primary = true) {
            onConfirm(selected.toList())
            dialog.dismiss()
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(5) })
        body.addView(actions)
        dialog.setContentView(frame)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
        navigationDialogs.add(dialog)
        modeChainPickerRefreshers[dialog] = {
            // Recompute only the displayed chain spans; do not rebuild option rows.
            chainLabels.forEach { (name, label) ->
                val latest = linkedModeChains(listOf(name), root.getJSONObject("modes"),
                    "", 12f) { mode -> openModeFromDetail(mode) }
                label.setText(latest.text, TextView.BufferType.SPANNABLE)
            }
            chainImages.forEach { (name, image) ->
                bindChainThumbnail(image, name, root.getJSONObject("modes"))
            }
        }
        dialog.setOnDismissListener {
            navigationDialogs.remove(dialog)
            modeChainPickerRefreshers.remove(dialog)
        }
    }

    private fun imageUses(): Map<String, List<Pair<String, Int>>> {
        val used = mutableMapOf<String, MutableList<Pair<String, Int>>>()
        val modes = root.getJSONObject("modes")
        modes.keys().forEach { mode ->
            val frames = modes.optJSONObject(mode)?.optJSONArray("frames") ?: return@forEach
            for (i in 0 until frames.length()) {
                val res = frames.optJSONObject(i)?.optString("res") ?: continue
                used.getOrPut(res) { mutableListOf() }.add(mode to i)
            }
        }
        return used
    }

    private fun isImage(file: File): Boolean =
        file.isFile && file.extension.lowercase() in setOf("png", "webp", "jpg", "jpeg")

    /** A small undo log for the specific files touched by an image edit.
     * No image or unrelated folder is cloned. All paths stay inside this pack.
     */
    private class ResourceEdits(private val pack: File) {
        private val undo = mutableListOf<() -> Unit>()
        private val garbage = mutableListOf<File>()
        private fun inside(file: File): File {
            val canonical = file.canonicalFile
            require(canonical.toPath().startsWith(pack.canonicalFile.toPath()) &&
                canonical != pack.canonicalFile) { "非法资源路径" }
            return canonical
        }
        fun mkdir(directory: File) {
            if (directory.canonicalFile == pack.canonicalFile) return
            val target = inside(directory)
            if (target.isDirectory) return
            val missing = generateSequence(target) { it.parentFile }
                .takeWhile { it != pack.canonicalFile && !it.exists() }.toList()
            check(target.mkdirs()) { "创建文件夹失败" }
            missing.asReversed().forEach { created ->
                undo.add { if (created.exists()) check(created.delete()) { "回滚文件夹失败" } }
            }
        }
        fun created(file: File) {
            val target = inside(file)
            require(!target.exists()) { "资源已存在：${target.name}" }
            undo.add { if (target.exists()) check(target.deleteRecursively()) { "回滚新增资源失败" } }
        }
        fun rename(from: File, to: File) {
            val source = inside(from)
            val target = inside(to)
            require(source.exists() && !target.exists()) { "移动目标冲突" }
            check(source.renameTo(target)) { "无法移动文件：${source.name}" }
            undo.add { check(target.renameTo(source)) { "恢复文件位置失败" } }
        }
        fun delete(file: File) {
            val source = inside(file)
            require(source.exists()) { "资源不存在" }
            val backup = File(pack.parentFile, ".cakepet-edit-${System.nanoTime()}-${source.name}")
            check(source.renameTo(backup)) { "暂存资源失败" }
            undo.add { check(backup.renameTo(source)) { "恢复资源失败" } }
            garbage.add(backup)
        }
        fun deleteEmpty(directory: File) {
            val target = inside(directory)
            check(target.isDirectory && target.delete()) { "无法解散文件夹" }
            undo.add { check(target.mkdir()) { "恢复文件夹失败" } }
        }
        fun replace(file: File, write: (File) -> Unit) {
            val target = inside(file)
            if (target.exists()) delete(target)
            created(target)
            write(target)
        }
        fun recordNewChildren(parent: File, block: () -> Unit) {
            val before = parent.listFiles().orEmpty().map { it.name }.toSet()
            try { block() }
            finally {
                parent.listFiles().orEmpty().filter { it.name !in before }.forEach {
                    val target = inside(it)
                    undo.add { if (target.exists()) check(target.deleteRecursively()) }
                }
            }
        }
        fun rollback() {
            undo.asReversed().forEach { it() }
            undo.clear()
            garbage.clear()
        }
        fun finish() {
            garbage.forEach { if (it.exists()) check(it.deleteRecursively()) }
            garbage.clear()
            undo.clear()
        }
    }

    /** Save JSONC atomically; only the changed image paths participate in rollback. */
    private fun resourceChange(operation: (File, JSONObject, ResourceEdits) -> Unit) {
        val tx = ResourceEdits(draft)
        val candidate = JSONObject(root.toString())
        try {
            operation(draft, candidate, tx)
            RolePackEditing.commit(this, id, draft, candidate, resourcesChanged = true)
            root = candidate
            diagnosticImages.clear()
            modeAvailability.clear()
            roleExamples.clear()
            invalidateChainThumbs()
            tx.finish()
            rootImageListRevision++
            refreshLivePreviews()
        } catch (failure: Exception) {
            try { tx.rollback() }
            catch (rollbackFailure: Exception) { failure.addSuppressed(rollbackFailure) }
            throw failure
        }
    }

    private fun renameResource(relative: String, newBase: String, directory: Boolean) {
        require(newBase.isNotBlank() && newBase != "." && newBase != ".." &&
            newBase.length <= 100 &&
            newBase.none { it == '/' || it == '\\' || it.code < 32 }) {
            "名称不能为空，不能包含斜杠或控制字符"
        }
        resourceChange { working, candidate, tx ->
            val from = File(working, relative)
            require(from.exists() && from.isDirectory == directory) { "原文件不存在" }
            val newName = if (directory) newBase else newBase + "." + from.extension
            val to = File(from.parentFile, newName)
            require(!to.exists()) { "名称已经存在" }
            tx.rename(from, to)
            // GIF frame timing metadata is keyed by filename; keep it in sync on image rename.
            if (!directory) {
                val manifest = File(to.parentFile, "frames.json")
                if (manifest.isFile) {
                    val json = JSONObject(manifest.readText())
                    val items = json.optJSONArray("frames")
                    if (items != null) {
                        for (i in 0 until items.length()) {
                            val frame = items.getJSONObject(i)
                            if (frame.optString("file") == from.name) frame.put("file", to.name)
                        }
                        tx.replace(manifest) { it.writeText(json.toString(2)) }
                    }
                }
            }
            val updated = to.relativeTo(working).invariantSeparatorsPath
            if (directory) {
                // Rename the nested folder key in place, retaining its complete subtree.
                ResourceFolderOrder.rename(candidate, working, relative, newBase)
            }
            val prefix = "$relative/"
            val modes = candidate.getJSONObject("modes")
            modes.keys().forEach { mode ->
                val frames = modes.getJSONObject(mode).optJSONArray("frames") ?: return@forEach
                for (i in 0 until frames.length()) {
                    val frame = frames.getJSONObject(i)
                    val before = frame.optString("res")
                    val after = when {
                        directory && before.startsWith(prefix) -> updated + "/" + before.removePrefix(prefix)
                        !directory && before == relative -> updated
                        else -> before
                    }
                    if (after != before) frame.put("res", after)
                }
            }
        }
        images()
    }

    private fun renameDialog(relative: String, directory: Boolean) {
        val file = File(draft, relative)
        editor(if (directory) "重命名文件夹" else "重命名图片",
            compact = true, renameLayout = true,
            subtitle = if (directory) "当前文件夹 · $relative" else "当前图片 · $relative") { box ->
            val input = entry(box, "名称", if (directory) file.name else file.nameWithoutExtension, compact = true)
            val save: () -> Unit = {
                renameResource(relative, input.text.toString().trim(), directory)
            }
            save
        }
    }

    /** Dissolve a real folder into its parent, updating all animation paths atomically. */
    private fun dissolveResourceFolder(relative: String) {
        resourceChange { working, json, tx ->
            val base = working.canonicalFile
            val folder = File(base, relative).canonicalFile
            require(folder.isDirectory && folder != base &&
                folder.toPath().startsWith(base.toPath())) { "无效文件夹" }
            val parent = requireNotNull(folder.parentFile)
            val moved = linkedMapOf<String, String>()
            folder.listFiles().orEmpty().forEach { child ->
                val original = child.relativeTo(base).invariantSeparatorsPath
                val name = if (File(parent, child.name).exists()) {
                    if (child.isDirectory) RolePackEditing.uniqueName(parent, child.name)
                    else RolePackEditing.uniqueName(parent, child.nameWithoutExtension,
                        if (child.extension.isBlank()) "" else "." + child.extension)
                } else child.name
                val target = File(parent, name)
                tx.rename(child, target)
                moved[original] = target.relativeTo(base).invariantSeparatorsPath
            }
            tx.deleteEmpty(folder)
            fun remap(path: String): String {
                for ((before, after) in moved) {
                    if (path == before) return after
                    if (path.startsWith(before + "/")) return after + path.removePrefix(before)
                }
                return path
            }
            val modes = json.getJSONObject("modes")
            modes.keys().forEach { key ->
                val frames = modes.optJSONObject(key)?.optJSONArray("frames") ?: return@forEach
                for (i in 0 until frames.length()) {
                    val frame = frames.optJSONObject(i) ?: continue
                    val old = frame.optString("res")
                    val updated = remap(old)
                    if (updated != old) frame.put("res", updated)
                }
            }
            // Promote child folder subtrees without losing their display order.
            ResourceFolderOrder.dissolve(json, working, relative, moved)
        }
        expandedResourceFolders.remove(relative)
        expandedResourceFolders.removeAll { it.startsWith(relative + "/") }
        if (!relative.contains('/')) expandedResourceFolders.add("__root_ungrouped__")
        images()
    }

    private fun validMoveTarget(source: String, target: String): Boolean {
        if (source.isBlank() || target == source || target.startsWith("$source/") ||
            target == source.substringBeforeLast('/', "")) return false
        val base = draft.canonicalFile
        val from = File(base, source)
        val to = File(base, target)
        return from.exists() && to.isDirectory &&
            from.canonicalFile.toPath().startsWith(base.toPath()) &&
            to.canonicalFile.toPath().startsWith(base.toPath())
    }

    /** Move one real resource, keeping frame references and GIF timing metadata. */
    private fun moveResource(source: String, destination: String): String {
        require(validMoveTarget(source, destination)) { "请选择其他有效文件夹" }
        var updated = source
        val sourceWasFolder = File(draft, source).isDirectory
        resourceChange { working, json, tx ->
            val base = working.canonicalFile
            val from = File(base, source).canonicalFile
            val parent = File(base, destination).canonicalFile
            val folder = from.isDirectory
            val name = if (!File(parent, from.name).exists()) from.name
                else if (folder) RolePackEditing.uniqueName(parent, from.name)
                else RolePackEditing.uniqueName(parent, from.nameWithoutExtension, "." + from.extension)
            val target = File(parent, name)
            updated = target.relativeTo(base).invariantSeparatorsPath
            // Preserve the old folder tree before the disk move is reconciled.
            if (folder) ResourceFolderOrder.move(json, working, source, updated)
            tx.rename(from, target)
            if (!folder) {
                val oldManifest = File(from.parentFile, "frames.json")
                val oldJson = if (oldManifest.isFile) JSONObject(oldManifest.readText()) else null
                val entries = oldJson?.optJSONArray("frames")
                var timing: JSONObject? = null
                if (oldJson != null && entries != null) {
                    val kept = JSONArray()
                    for (index in 0 until entries.length()) {
                        val item = entries.opt(index)
                        if ((item as? JSONObject)?.optString("file") == from.name)
                            timing = JSONObject(item.toString()).put("file", target.name)
                        else kept.put(item)
                    }
                    if (kept.length() != entries.length()) {
                        oldJson.put("frames", kept)
                        tx.replace(oldManifest) { it.writeText(oldJson.toString(2)) }
                    }
                }
                val newManifest = File(parent, "frames.json")
                if (timing != null || newManifest.isFile) {
                    val newJson = if (newManifest.isFile) JSONObject(newManifest.readText()) else JSONObject()
                    val existing = newJson.optJSONArray("frames") ?: JSONArray()
                    val kept = JSONArray()
                    for (index in 0 until existing.length()) {
                        val item = existing.opt(index)
                        if ((item as? JSONObject)?.optString("file") != target.name) kept.put(item)
                    }
                    timing?.let { kept.put(it) }
                    newJson.put("frames", kept)
                    tx.replace(newManifest) { it.writeText(newJson.toString(2)) }
                }
            }
            remapResourcePaths(json, mapOf(source to updated))
        }
        if (sourceWasFolder) {
            val oldExpanded = expandedResourceFolders.filter { it == source || it.startsWith("$source/") }
            expandedResourceFolders.removeAll(oldExpanded.toSet())
            oldExpanded.forEach { expandedResourceFolders.add(updated + it.removePrefix(source)) }
        }
        expandResourceParents(updated)
        if (destination.isBlank()) expandedResourceFolders.add("__root_ungrouped__")
        images()
        Toast.makeText(this, "已移动至${destination.ifBlank { "未分组" }}", Toast.LENGTH_SHORT).show()
        return updated
    }

    /** Exact image paths and directory prefixes; never alter frame properties. */
    private fun remapResourcePaths(json: JSONObject, moved: Map<String, String>) {
        fun visit(value: Any?) {
            fun remap(old: String): String {
                for ((from, to) in moved) {
                    if (old == from) return to
                    if (old.startsWith("$from/")) return to + old.removePrefix(from)
                }
                return old
            }
            when (value) {
                is JSONObject -> value.keys().asSequence().toList().forEach { key ->
                    if (key != "resourceOrder" && key !in setOf("note", "usage", "text", "groups", "name", "shortName", "authors")) {
                        when (val child = value.opt(key)) {
                            is String -> if (key == "res" || child.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp")) {
                                val next = remap(child)
                                if (next != child) value.put(key, next)
                            }
                            else -> visit(child)
                        }
                    }
                }
                is JSONArray -> for (index in 0 until value.length()) {
                    val child = value.opt(index)
                    if (child is String && child.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp")) {
                        val next = remap(child)
                        if (next != child) value.put(index, next)
                    } else if (child !is String) visit(child)
                }
            }
        }
        visit(json)
    }

    private fun chooseResourceDestination(source: String, onMoved: (String) -> Unit = {}) {
        var selected: String? = null
        editor("移动到", compact = true, subtitle = File(source).name, confirmLabel = "移动") { box ->
            val choices = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
            fun add(path: String, label: String, depth: Int) {
                val radio = RadioButton(this).apply {
                    id = View.generateViewId()
                    text = label
                    isEnabled = validMoveTarget(source, path)
                    setPadding(px(8 + depth.coerceAtMost(8) * 12), px(4), px(8), px(4))
                    setOnClickListener { selected = path }
                }
                choices.addView(radio, RadioGroup.LayoutParams(-1, -2))
            }
            add("", "未分组（根目录）", 0)
            fun visit(directory: File, depth: Int) {
                directory.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }
                    .sortedBy { naturalOrder(it.name) }.forEach { folder ->
                        val path = folder.relativeTo(draft).invariantSeparatorsPath
                        if (path != source && !path.startsWith("$source/") &&
                            folder.canonicalFile == File(directory.canonicalFile, folder.name)) {
                            add(path, folder.name, depth)
                            visit(folder, depth + 1)
                        }
                    }
            }
            visit(draft, 0)
            box.addView(choices)
            val save: () -> Unit = {
                val target = requireNotNull(selected) { "请选择目标文件夹" }
                onMoved(moveResource(source, target))
            }
            save
        }
    }

    private data class ResourceDropTarget(val path: String, val expand: () -> Unit)
    private data class ResourceDrag(val path: String)
    private fun attachResourceDrag(row: View, path: String) {
        row.setOnLongClickListener {
            if (screen != "images") false
            else row.startDragAndDrop(android.content.ClipData.newPlainText("resource", path),
                View.DragShadowBuilder(row), ResourceDrag(path), 0)
        }
    }

    /** One drag receiver on the outer list, so nested folders share one coordinate space. */
    private fun installResourceDrag(recycler: RecyclerView) {
        var source: String? = null
        var hover: View? = null
        var hoverSince = 0L
        var oldForeground: android.graphics.drawable.Drawable? = null
        var pointerX = 0f
        var pointerY = 0f
        var inside = false
        fun clearHover() {
            hover?.foreground = oldForeground
            hover = null
            oldForeground = null
        }
        fun targetAt(): View? {
            val loc = IntArray(2)
            recycler.getLocationOnScreen(loc)
            val x = loc[0] + pointerX
            val y = loc[1] + pointerY
            val src = source ?: return null
            fun find(view: View): View? {
                if (!view.isShown) return null
                val rect = android.graphics.Rect()
                if (!view.getLocalVisibleRect(rect)) return null
                val xy = IntArray(2)
                view.getLocationOnScreen(xy)
                rect.offset(xy[0], xy[1])
                if (!rect.contains(x.toInt(), y.toInt())) return null
                if (view is android.view.ViewGroup) {
                    for (i in view.childCount - 1 downTo 0) find(view.getChildAt(i))?.let { return it }
                }
                val target = view.tag as? ResourceDropTarget
                return if (target != null && validMoveTarget(src, target.path)) view else null
            }
            return find(recycler)
        }
        fun updateHover() {
            val target = targetAt()
            if (target !== hover) {
                clearHover()
                hover = target
                hoverSince = android.os.SystemClock.uptimeMillis()
                if (target != null) {
                    oldForeground = target.foreground
                    target.foreground = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = px(12).toFloat()
                        setColor(0x1833AA66)
                        setStroke(px(2), getColor(R.color.cp_mint_ink))
                    }
                }
            } else if (target != null && android.os.SystemClock.uptimeMillis() - hoverSince >= 550) {
                (target.tag as? ResourceDropTarget)?.expand?.invoke()
            }
        }
        val ticker = object : Runnable {
            override fun run() {
                if (source == null || !recycler.isAttachedToWindow) { clearHover(); return }
                if (inside) {
                    val edge = px(64)
                    if (pointerY < edge) recycler.scrollBy(0, -px(12))
                    else if (pointerY > recycler.height - edge) recycler.scrollBy(0, px(12))
                    updateHover()
                }
                recycler.postDelayed(this, 50)
            }
        }
        recycler.setOnDragListener { _, event ->
            when (event.action) {
                android.view.DragEvent.ACTION_DRAG_STARTED -> {
                    val drag = event.localState as? ResourceDrag
                    if (drag == null) false else {
                        source = drag.path
                        recycler.removeCallbacks(ticker)
                        recycler.post(ticker)
                        true
                    }
                }
                android.view.DragEvent.ACTION_DRAG_ENTERED, android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                    inside = true
                    pointerX = event.x
                    pointerY = event.y
                    updateHover()
                    true
                }
                android.view.DragEvent.ACTION_DRAG_EXITED -> { inside = false; clearHover(); true }
                android.view.DragEvent.ACTION_DROP -> {
                    pointerX = event.x
                    pointerY = event.y
                    val destination = (targetAt()?.tag as? ResourceDropTarget)?.path
                    val src = source
                    clearHover()
                    inside = false
                    if (src != null && destination != null) {
                        source = null
                        recycler.removeCallbacks(ticker)
                        recycler.post { attempt { moveResource(src, destination) } }
                        true
                    } else false
                }
                android.view.DragEvent.ACTION_DRAG_ENDED -> {
                    source = null
                    inside = false
                    clearHover()
                    recycler.removeCallbacks(ticker)
                    true
                }
                else -> true
            }
        }
    }

    private fun confirmResourceDeletion(relative: String, directory: Boolean) {
        val file = File(draft, relative)
        val refs = imageUses().filterKeys { it == relative || directory && it.startsWith("$relative/") }
        val missing = refs.values.flatten().groupingBy { it.first }.eachCount()
        val modes = root.getJSONObject("modes")
        val affected = modes.keys().asSequence().filter { name ->
            modeChain(name, modes).any { it in missing }
        }.toList()
        // Report authored functions by their IDs, not legacy fixed engine paths.
        val lostFunctions = if (FunctionAvailability.isConfigured(root)) {
            v2Entries().filter { (_, fn) ->
                v2Actions(fn).filter { it.optString("type") == "animation.set" }.any { action ->
                    val valid = jsonStrings(action.optJSONArray("modes")).filter(::playableMode)
                    valid.isNotEmpty() && valid.all { it in affected }
                }
            }.map { listOf(it.first) }
        } else RolePackNormalizer.supportedPaths.filter { path ->
            val valid = functionAnimationsAt(path).filter(::playableMode)
            valid.isNotEmpty() && valid.all { it in affected }
        }
        val imageCount = if (directory) file.walkTopDown().count(::isImage) else 1
        val revision = RolePackEditing.revision(id)
        val kind = if (directory) "文件夹" else "图片"
        editor("删除$kind", compact = true,
            subtitle = if (directory) "${file.name} · $imageCount 张图片及子文件夹" else file.name,
            confirmLabel = "确认删除") { box ->
            box.addView(text("删除后无法恢复。", 13f))
            if (affected.isNotEmpty()) {
                box.addView(text("受影响的动画", 14f).apply { setTextColor(getColor(R.color.cp_danger)) })
                affected.forEach { name ->
                    val row = detailListRow()
                    row.addView(text(name + " · " + (missing[name]?.let { "缺失 $it 帧" } ?: "后续动画链失效"), 12f))
                    box.addView(row, selectionRowParams())
                }
                if (lostFunctions.isNotEmpty()) {
                    box.addView(text("以下功能的动画行为将失去可用动画：", 13f).apply { setTextColor(getColor(R.color.cp_danger)) })
                    lostFunctions.forEach { box.addView(text(functionPathName(it), 12f)) }
                }
                box.addView(text("动画帧及功能绑定将保留，可替换缺失图片修复。", 12f))
            }
            val save: () -> Unit = {
                require(RolePackEditing.revision(id) == revision) { "素材包已变化，请重新确认删除" }
                if (directory) {
                    resourceChange { work, _, tx ->
                        val target = File(work, relative)
                        require(target.isDirectory && target.canonicalFile != work.canonicalFile) { "无效文件夹" }
                        tx.delete(target)
                    }
                    expandedResourceFolders.removeAll { it == relative || it.startsWith("$relative/") }
                    images()
                } else deleteImage(relative)
            }
            save
        }
    }

    private fun showResourceFolderOptions(anchor: View, relative: String) {
        UnifiedOptionMenu.show(anchor, listOf("新建子文件夹", "重命名", "移动到", "解散", "删除"), setOf("解散", "删除")) { choice ->
            when (choice) {
                "新建子文件夹" -> newResourceFolder(relative) { images() }
                "移动到" -> chooseResourceDestination(relative)
                "删除" -> confirmResourceDeletion(relative, true)
                "重命名" -> renameDialog(relative, true)
                "解散" -> showConfirmDialog(
                    title = "解散文件夹",
                    bodyHtml = "确认解散「" +
                        android.text.TextUtils.htmlEncode(File(relative).name) +
                        "」？其中图片和子文件夹将移至上一级，图片引用保持有效。",
                    positiveText = "解散"
                ) { attempt { dissolveResourceFolder(relative) } }
            }
        }
    }

    private fun deleteImage(relative: String) {
        resourceChange { working, _, tx ->
            val file = File(working, relative)
            require(isImage(file))
            tx.delete(file)
            val manifest = File(file.parentFile, "frames.json")
            if (manifest.isFile) {
                val json = JSONObject(manifest.readText())
                val frames = json.optJSONArray("frames")
                if (frames != null) {
                    val kept = JSONArray()
                    for (i in 0 until frames.length()) {
                        val item = frames.opt(i)
                        if ((item as? JSONObject)?.optString("file") != file.name) kept.put(item)
                    }
                    if (kept.length() != frames.length()) {
                        json.put("frames", kept)
                        tx.replace(manifest) { it.writeText(json.toString(2)) }
                    }
                }
            }
        }
        images()
    }

    private fun imageDetails(relative: String) {
        val uses = imageUses()[relative].orEmpty()
        var popup: android.app.Dialog? = null
        popup = editor("图片详情", compact = true, readOnly = true,
            subtitle = File(relative).name, extraAction = {
            popup?.dismiss()
            renameDialog(relative, false)
        }) { box ->
            val previewCard = dialogSection()
            previewCard.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundResource(R.drawable.bg_thumb_border)
                setImageBitmap(thumb(File(draft, relative), 400))
            }, LinearLayout.LayoutParams(-1, px(200)))
            previewCard.addView(detailSectionHeader("所属文件夹",
                relative.substringBeforeLast('/', "").ifBlank { "未分组" }) {
                chooseResourceDestination(relative) { updated ->
                    popup?.dismiss()
                    imageDetails(updated)
                }
            })
            addDetailSection(box, previewCard)

            val references = dialogSection()
            val summary = if (uses.isEmpty()) "未使用"
                else "${uses.map { it.first }.distinct().size} 个动画 · ${uses.size} 帧"
            references.addView(detailSectionHeader("被引用位置", summary))
            if (uses.isEmpty()) references.addView(text("未使用", 12f).apply {
                setTextColor(getColor(R.color.cp_note))
            })
            uses.forEachIndexed { number, (mode, index) ->
                val row = detailListRow()
                row.addView(detailNumber(number))
                row.addView(text("动画 · $mode / 第 ${index + 1} 帧", 12f).apply {
                    setPadding(0, px(3), 0, px(3))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(text("›", 18f).apply {
                    gravity = Gravity.CENTER
                    setTextColor(getColor(R.color.cp_note))
                    setPadding(0, 0, 0, 0)
                }, LinearLayout.LayoutParams(px(22), -2))
                rippleClick(row) { openModeFromDetail(mode) }
                references.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = px(8)
                    topMargin = px(4)
                })
            }
            addDetailSection(box, references)
            ({ })
        }
    }

    private fun actionPairForDialog(parent: LinearLayout, left: String,
                                    onLeft: () -> Unit, right: String, onRight: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(10), 0, 0)
        }
        row.addView(dialogButton(left, primary = false, click = onLeft), LinearLayout.LayoutParams(-2, -2).apply {
            rightMargin = px(5)
        })
        row.addView(dialogButton(right, primary = true, click = onRight), LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = px(5)
        })
        parent.addView(row)
    }

    private fun imageOptions(anchor: View, relative: String) {
        UnifiedOptionMenu.show(anchor, listOf("大图及引用详情", "重命名", "移动到", "替换图片", "删除"), setOf("删除")) { selected ->
            when (selected) {
                "大图及引用详情" -> imageDetails(relative)
                "重命名" -> renameDialog(relative, false)
                "移动到" -> chooseResourceDestination(relative)
                "替换图片" -> {
                    resourceReplacePath = relative
                    resourcePicker.launch(arrayOf("image/*"))
                }
                "删除" -> confirmResourceDeletion(relative, false)
            }
        }
    }

    private var rootUngroupedInitialized = false

    private fun resourceBranch(directory: File, level: Int,
                               uses: Map<String, List<Pair<String, Int>>>,
                               target: LinearLayout = panel) {
        val parentPath = if (level == 0) "" else directory.relativeTo(draft).invariantSeparatorsPath
        val order = ResourceFolderOrder.names(draft, parentPath)
        val ranks = order.withIndex().associate { it.value to it.index }
        val rows = mutableListOf<Pair<String, LinearLayout>>()
        val cachedUngrouped = if (level == 0) cachedResourceGroup("images", "u:未分组") else null
        directory.listFiles().orEmpty()
            .filter { isImage(it) || it.isDirectory && !it.name.startsWith(".") }
            .sortedWith(compareBy<File>({ !it.isDirectory },
                { if (it.isDirectory) ranks[it.name] ?: Int.MAX_VALUE else Int.MAX_VALUE },
                { it.name.lowercase() }))
            .forEach { file ->
                val path = file.relativeTo(draft).invariantSeparatorsPath
                val isFolder = file.isDirectory
                if (level == 0 && isFolder) {
                    val key = "d:" + file.name
                    cachedResourceGroup("images", key)?.let { reused ->
                        rows.add(key to reused)
                        return@forEach
                    }
                }
                if (level == 0 && file.isFile && cachedUngrouped != null) return@forEach
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    // Resource tree items are cards, not picker options: keep the
                    // same white rounded surface as other editor cards.
                    setBackgroundResource(R.drawable.card_bg)
                    rippleCard(this)
                    setPadding(if (isFolder) px(12) else px(8),
                        if (isFolder) px(6) else px(4), px(4),
                        if (isFolder) px(6) else px(4))
                    if (isFolder) minimumHeight = px(folderMinHeightDp)
                }
                val main = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = false
                }
                if (isFolder) {
                    main.addView(text(if (path in expandedResourceFolders) "▾ 📂" else "▸ 📁",
                        folderHeadingSp), LinearLayout.LayoutParams(px(folderGlyphWidthDp), -2))
                } else {
                    main.addView(ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageBitmap(thumb(file, 96))
                    }, LinearLayout.LayoutParams(px(52), px(52)))
                }
                val words = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(if (isFolder) 0 else px(8), 0, 0, 0)
                }
                words.addView(text(file.name, if (isFolder) folderHeadingSp else 14f).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, 0, 0, 0)
                })
                val subtitle = if (isFolder) {
                    "${file.walkTopDown().count { isImage(it) }} 张图片"
                } else {
                    val refs = uses[path].orEmpty()
                    if (refs.isEmpty()) "未使用"
                    else "${refs.map { it.first }.distinct().take(2).joinToString("、")} · ${refs.size} 帧引用"
                }
                words.addView(text(subtitle, if (isFolder) folderSubtitleSp else 11f).apply {
                    setTextColor(getColor(R.color.cp_note))
                    setPadding(0, if (isFolder) px(2) else 0, 0, 0)
                    maxLines = 2
                })
                main.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(main, LinearLayout.LayoutParams(0, -2, 1f))
                val children = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                var populated = false
                fun refreshResourceFolder() {
                    if (isFolder) {
                        val opened = path in expandedResourceFolders
                        (main.getChildAt(0) as TextView).text =
                            if (opened) "▾ 📂" else "▸ 📁"
                        if (opened && !populated) {
                            populated = true
                            resourceBranch(File(draft, path), level + 1, uses, children)
                        }
                        children.visibility = if (opened) View.VISIBLE else View.GONE
                    }
                }
                row.setOnClickListener {
                    if (isFolder) {
                        if (!expandedResourceFolders.add(path)) expandedResourceFolders.remove(path)
                        refreshResourceFolder()
                    } else imageDetails(path)
                }
                attachResourceDrag(row, path)
                if (isFolder) {
                    row.tag = ResourceDropTarget(path) {
                        if (expandedResourceFolders.add(path)) refreshResourceFolder()
                    }
                    row.addView(text("+", 22f).apply {
                        gravity = Gravity.CENTER
                        isClickable = true
                        setOnClickListener { anchor ->
                            startUpload(false, path, "library")
                        }
                    }, LinearLayout.LayoutParams(px(36), px(48)))
                }
                row.addView(text("⋮", 23f).apply {
                    gravity = Gravity.CENTER
                    isClickable = true
                    setOnClickListener { anchor ->
                        if (isFolder) showResourceFolderOptions(anchor, path)
                        else imageOptions(anchor, path)
                    }
                }, LinearLayout.LayoutParams(px(40), px(48)))
                val item = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                item.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = px((level * 12).coerceAtMost(48))
                    topMargin = px(4)
                })
                if (isFolder) {
                    item.addView(children, LinearLayout.LayoutParams(-1, -2))
                    refreshResourceFolder()
                }
                rows.add((if (isFolder) "d:" else "f:") + file.name to item)
            }
        if (level == 0 && cachedUngrouped != null) {
            rows.add("u:未分组" to cachedUngrouped)
        } else if (level == 0) {
            // Root files have no real parent folder. Show them in a virtual,
            // non-renamable "未分组" folder; their actual paths remain unchanged.
            val loose = rows.filter { it.first.startsWith("f:") }
            rows.removeAll(loose)
            val virtualKey = "__root_ungrouped__"
            if (!rootUngroupedInitialized) {
                expandedResourceFolders.add(virtualKey)
                rootUngroupedInitialized = true
            }
            val opened = virtualKey in expandedResourceFolders
            val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.card_bg)
                rippleCard(this)
                setPadding(px(12), px(6), px(12), px(6))
                minimumHeight = px(folderMinHeightDp)
            }
            val glyph = text(if (opened) "▾ 📂" else "▸ 📁", folderHeadingSp)
            header.addView(glyph, LinearLayout.LayoutParams(px(folderGlyphWidthDp), -2))
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(text("未分组", folderHeadingSp))
            labels.addView(text(loose.size.toString() + " 张图片", folderSubtitleSp).apply {
                setTextColor(getColor(R.color.cp_note))
                setPadding(0, px(2), 0, 0)
            })
            header.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            val children = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (opened) View.VISIBLE else View.GONE
            }
            loose.forEach { children.addView(it.second) }
            header.setOnClickListener {
                if (!expandedResourceFolders.add(virtualKey)) expandedResourceFolders.remove(virtualKey)
                val isOpen = virtualKey in expandedResourceFolders
                glyph.text = if (isOpen) "▾ 📂" else "▸ 📁"
                children.visibility = if (isOpen) View.VISIBLE else View.GONE
            }
            header.tag = ResourceDropTarget("") {
                if (expandedResourceFolders.add(virtualKey)) {
                    glyph.text = "▾ 📂"
                    children.visibility = View.VISIBLE
                }
            }
            group.addView(header, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
            group.addView(children)
            rows.add("u:未分组" to group)
        }
        val canReorder: (String) -> Boolean = { false }
        val persist: (List<String>) -> Unit = { names ->
            change { json ->
                ResourceFolderOrder.reorder(json, draft, parentPath,
                    names.map { it.removePrefix("d:") })
            }
        }
        if (target === panel && level == 0) {
            installSortableFolderPage(rows, canReorder, persist)
        } else {
            target.addView(sortableFolderRecycler(rows, canReorder, persist),
                LinearLayout.LayoutParams(-1, -2))
        }
    }


    // ===== 碎碎念资源与引用编辑 =====
    private fun jsonStrings(arr: JSONArray?): List<String> =
        if (arr == null) emptyList() else (0 until arr.length())
            .mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.distinct()

    private fun thinkingObject(): JSONObject =
        root.optJSONObject("thinkings") ?: JSONObject()

    private fun thinkingBody(id: String): String {
        val raw = thinkingObject().opt(id)
        return if (raw is JSONObject) raw.optString("text") else (raw as? String).orEmpty()
    }

    private fun thinkingGroups(id: String): List<String> =
        jsonStrings(thinkingObject().optJSONObject(id)?.optJSONArray("groups"))

    private fun allThinkingGroups(): List<String> =
        jsonStrings(root.optJSONArray("thinkingGroups"))

    private fun allThinkingIds(): List<String> =
        thinkingObject().keys().asSequence().toList()
            .sortedWith(compareBy<String> { thinkingBody(it).isBlank() }.thenBy { it })

    private data class ThinkingReference(val functionPath: List<String>? = null, val modeId: String? = null) {
        fun label(functionName: (List<String>) -> String): String =
            if (functionPath != null) "功能 · ${functionName(functionPath)}" else "动画 · ${modeId.orEmpty()}"
    }
    private fun thinkingUses(id: String): List<ThinkingReference> {
        val uses = mutableListOf<ThinkingReference>()
        fun check(node: JSONObject, path: List<String>) {
            val pool = node.optJSONObject("thinking")?.opt("pool")
            val referenced = when (pool) {
                is JSONObject -> pool.has(id)
                is JSONArray -> jsonStrings(pool).contains(id)
                else -> false
            }
            if (referenced && node.optJSONArray("modes") != null) uses += ThinkingReference(functionPath = path)
            val keys = node.keys().asSequence().toList()
            keys.filter { it != "thinking" && it != "modes" }.forEach { key ->
                node.optJSONObject(key)?.let { check(it, path + key) }
            }
        }
        if(FunctionAvailability.isConfigured(root)) v2Entries().forEach { (key,fn) ->
            if(v2Actions(fn).any { it.optString("type")=="thinking.set" && id in thinkingPoolJson(it) }) uses.add(ThinkingReference(functionPath=listOf(key)))
        } else root.optJSONObject("functions")?.let { check(it, emptyList()) }
        root.optJSONObject("modes")?.let { modes ->
            modes.keys().asSequence().toList().forEach { key ->
                val pool = modes.optJSONObject(key)?.optJSONObject("thinking")?.opt("pool")
                if ((pool is JSONObject && pool.has(id)) ||
                    (pool is JSONArray && id in jsonStrings(pool))) uses += ThinkingReference(modeId = key)
            }
        }
        return uses
    }

    private val thinkingBulkSelected = linkedSetOf<String>()
    private val thinkingSelectionRefreshers = mutableMapOf<String, () -> Unit>()
    private var syncingThinkingSelection = false
    private var thinkingBulkBar: View? = null
    private var thinkingBulkCount: TextView? = null

    private fun removeThinkingBulkBar() {
        thinkingBulkBar?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        thinkingBulkBar = null
        thinkingBulkCount = null
        if (screen == "thinkings") modePageRecycler?.let {
            it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, px(16))
        }
    }

    private fun refreshThinkingSelection() {
        syncingThinkingSelection = true
        try {
            thinkingSelectionRefreshers.values.forEach { it() }
        } finally {
            syncingThinkingSelection = false
        }
        updateThinkingBulkBar()
    }

    private fun toggleThinkingSelection(id: String, checked: Boolean) {
        if (checked) thinkingBulkSelected.add(id) else thinkingBulkSelected.remove(id)
        refreshThinkingSelection()
    }

    private fun updateThinkingBulkBar() {
        if (screen != "thinkings" || thinkingBulkSelected.isEmpty()) {
            removeThinkingBulkBar()
            return
        }
        thinkingBulkCount?.text = "已选择 ${thinkingBulkSelected.size} 条碎碎念"
        if (thinkingBulkBar != null) return
        val host = findViewById<FrameLayout>(android.R.id.content)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(8), px(12), px(8))
            setBackgroundResource(R.drawable.card_bg)
            elevation = px(8).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        thinkingBulkCount = text("已选择 ${thinkingBulkSelected.size} 条碎碎念", 14f)
        header.addView(thinkingBulkCount, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("全选", 13f).apply {
            setOnClickListener {
                thinkingBulkSelected.addAll(allThinkingIds())
                refreshThinkingSelection()
            }
        })
        header.addView(text("清空", 13f).apply {
            setOnClickListener {
                thinkingBulkSelected.clear()
                refreshThinkingSelection()
            }
        })
        body.addView(header)
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(button("增加组") { editBulkThinkingGroups(true) },
            LinearLayout.LayoutParams(0, px(44), 1f).apply { rightMargin = px(4) })
        buttons.addView(button("移除组") { editBulkThinkingGroups(false) },
            LinearLayout.LayoutParams(0, px(44), 1f).apply { rightMargin = px(4) })
        buttons.addView(button("删除") { confirmBulkThinkingDelete() }.apply {
            setTextColor(getColor(R.color.cp_danger))
        }, LinearLayout.LayoutParams(0, px(44), 1f))
        body.addView(buttons)
        thinkingBulkBar = body
        host.addView(body, FrameLayout.LayoutParams(-1, px(102), Gravity.BOTTOM).apply {
            leftMargin = px(12)
            rightMargin = px(12)
            bottomMargin = px(8)
        })
        // Keep the last list item reachable above the overlay.
        modePageRecycler?.let {
            it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, px(126))
        }
    }

    private fun thinkingResources() {
        section("碎碎念文本", "thinkings")
        thinkingBulkSelected.retainAll(allThinkingIds().toSet())
        panel.addView(text("管理角色的底部消息文本。\n点击“+”创建文本；点击“文本卡片”进行编辑。", 12f).apply {
            setTextColor(getColor(R.color.cp_note))
        })
        twoActions("＋ 新建碎碎念", { thinkingDetails(null) },
            "＋ 新建碎碎念组", { newThinkingGroup() })
        renderThinkingGroups(panel)
        refreshThinkingSelection()
    }

    private fun newThinkingGroup() {
        editor("新建碎碎念组", compact = true) { box ->
            val field = entry(box, "碎碎念组名称", "", compact = true)
            val save: () -> Unit = {
                val name = field.text.toString().trim()
                require(validModeGroupName(name)) { "碎碎念组名称不合法" }
                require(name !in allThinkingGroups()) { "碎碎念组已存在" }
                change { json ->
                    val groups = json.optJSONArray("thinkingGroups") ?: JSONArray()
                    groups.put(name)
                    json.put("thinkingGroups", groups)
                }
                thinkingResources()
            }
            save
        }
    }

    /** Single shared grouped tree renderer for the full editor and linked preview dialog. */
    private fun renderThinkingGroups(target: LinearLayout, linkedPreview: Boolean = false) {
        val grouped = linkedMapOf<String, MutableList<String>>()
        grouped["全部"] = allThinkingIds().toMutableList()
        allThinkingGroups().filter { it != "全部" }.forEach { grouped[it] = mutableListOf() }
        allThinkingIds().forEach { id ->
            val groups = thinkingGroups(id)
            if (groups.isEmpty()) grouped.getOrPut("未分组") { mutableListOf() }.add(id)
            else groups.forEach { grouped.getOrPut(it) { mutableListOf() }.add(id) }
        }
        val folderRows = mutableListOf<Pair<String, LinearLayout>>()
        val selectable = !linkedPreview && !linkedReadOnly && target === panel
        if (selectable) thinkingSelectionRefreshers.keys.retainAll(grouped.keys)
        for ((group, ids) in grouped) {
            if (!linkedPreview && target === panel) {
                val reused = cachedResourceGroup("thinkings", group)
                if (reused != null) {
                    folderRows.add(group to reused)
                    continue
                }
            }
            val groupRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val opened = expandedThinkingGroups.contains(group)
            // Match the action layout already used by animation group headers.
            val folder = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.card_bg)
                rippleCard(this)
                setPadding(px(12), px(6), px(12), px(6))
                minimumHeight = px(folderMinHeightDp)
            }
            val selectionUpdates = mutableListOf<() -> Unit>()
            if (selectable) {
                val (check, refresh) = pickerFolderCheckbox(group, ids, { it in thinkingBulkSelected }) { all ->
                    if (all) thinkingBulkSelected.addAll(ids)
                    else thinkingBulkSelected.removeAll(ids.toSet())
                    refreshThinkingSelection()
                }
                check.isEnabled = ids.isNotEmpty()
                folder.addView(check, LinearLayout.LayoutParams(px(40), px(44)))
                selectionUpdates.add(refresh)
            }
            folder.addView(text(if (opened) "▾ 📂" else "▸ 📁", folderHeadingSp),
                LinearLayout.LayoutParams(px(folderGlyphWidthDp), -2))
            val groupLabels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            groupLabels.addView(text(group, folderHeadingSp))
            val groupCount = text("${ids.size}条碎碎念", folderSubtitleSp).apply {
                setTextColor(getColor(R.color.cp_note))
                setPadding(0, px(2), 0, 0)
            }
            groupLabels.addView(groupCount)
            if (selectable) selectionUpdates.add {
                groupCount.text = if (thinkingBulkSelected.isEmpty()) "${ids.size}条碎碎念"
                    else "${ids.count { it in thinkingBulkSelected }}/${ids.size}条碎碎念"
            }
            folder.addView(groupLabels, LinearLayout.LayoutParams(0, -2, 1f))
            val groupActions = mutableListOf<View>()
            if (!linkedPreview && group != "全部") folder.addView(text("+", 23f).apply {
                groupActions.add(this)
                gravity = Gravity.CENTER
                isClickable = true
                contentDescription = if (group == "未分组") "新建未分组碎碎念" else "在${group}中新建碎碎念"
                setOnClickListener {
                    thinkingDetails(null, group.takeUnless { it == "未分组" })
                }
            }, LinearLayout.LayoutParams(px(38), px(44)))
            if (!linkedPreview && group != "全部" && group != "未分组")
                folder.addView(text("⋮", 23f).apply {
                    groupActions.add(this)
                    gravity = Gravity.CENTER
                    isClickable = true
                    contentDescription = "$group 分组操作"
                    setOnClickListener { anchor -> showThinkingGroupOptions(anchor, group) }
                }, LinearLayout.LayoutParams(px(38), px(44)))
            if (selectable) selectionUpdates.add {
                groupActions.forEach {
                    it.visibility = if (thinkingBulkSelected.isEmpty()) View.VISIBLE else View.INVISIBLE
                }
            }
            groupRow.addView(folder, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
            folder.setOnClickListener {
                if (!expandedThinkingGroups.add(group)) expandedThinkingGroups.remove(group)
                if (linkedPreview) {
                    target.removeAllViews()
                    renderThinkingGroups(target, true)
                } else thinkingResources()
            }
            if (opened) for (id in ids) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.card_bg)
                    rippleCard(this)
                    setPadding(px(12), px(4), px(6), px(4))
                }
                val select = if (selectable) CheckBox(this).apply {
                    contentDescription = "选择碎碎念"
                    isChecked = id in thinkingBulkSelected
                    setOnCheckedChangeListener { _, checked ->
                        if (!syncingThinkingSelection) toggleThinkingSelection(id, checked)
                    }
                } else null
                if (select != null) {
                    row.addView(select, LinearLayout.LayoutParams(px(40), px(44)))
                    selectionUpdates.add { select.isChecked = id in thinkingBulkSelected }
                }
                val textContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                textContainer.addView(text(thinkingBody(id).ifBlank { "无效碎碎念 · 文本为空（点击修复）" }, 14f).apply {
                    if (thinkingBody(id).isBlank()) setTextColor(getColor(R.color.cp_danger))
                    maxLines = 5
                    ellipsize = TextUtils.TruncateAt.END
                })
                val references = thinkingUses(id).size
                textContainer.addView(text(if (references == 0) "未被引用" else "${references}次引用", 11f).apply {
                    setTextColor(getColor(R.color.cp_note))
                    setPadding(0, px(2), 0, 0)
                })
                row.addView(textContainer, LinearLayout.LayoutParams(0, -2, 1f))
                if (!linkedPreview) row.addView(text("⋮", 23f).apply {
                    val more = this
                    if (selectable) selectionUpdates.add {
                        more.visibility = if (thinkingBulkSelected.isEmpty()) View.VISIBLE else View.INVISIBLE
                    }
                    gravity = Gravity.CENTER
                    setOnClickListener { view ->
                        UnifiedOptionMenu.show(view, listOf("详情 / 编辑", "选择碎碎念组", "删除"),
                            setOf("删除")) { action ->
                            when (action) {
                                "详情 / 编辑" -> thinkingDetails(id)
                                "选择碎碎念组" -> chooseThinkingGroups(thinkingGroups(id)) { selected, created ->
                                    if (selected != thinkingGroups(id) || created.isNotEmpty()) {
                                        change { json ->
                                            val catalog = json.optJSONArray("thinkingGroups") ?: JSONArray().also {
                                                json.put("thinkingGroups", it)
                                            }
                                            val known = jsonStrings(catalog).toMutableSet()
                                            created.filter { it !in known }.forEach { group ->
                                                catalog.put(group)
                                                known.add(group)
                                            }
                                            val texts = json.getJSONObject("thinkings")
                                            val item = texts.optJSONObject(id) ?: JSONObject().apply {
                                                put("text", thinkingBody(id))
                                            }.also { texts.put(id, it) }
                                            item.put("groups", JSONArray().apply {
                                                selected.distinct().forEach { put(it) }
                                            })
                                        }
                                        thinkingResources()
                                    }
                                }
                                "删除" -> confirmThinkingDelete(id)
                            }
                        }
                    }
                }, LinearLayout.LayoutParams(px(42), px(42)))
                if (linkedPreview) {
                    if (!linkedReadOnly) rippleClick(row) { openLinkedThinkingEditor() }
                } else rippleClick(row) {
                    if (selectable && thinkingBulkSelected.isNotEmpty())
                        toggleThinkingSelection(id, id !in thinkingBulkSelected)
                    else thinkingDetails(id)
                }
                groupRow.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = px(12)
                    topMargin = px(4)
                })
            }
            if (selectable) thinkingSelectionRefreshers[group] = {
                selectionUpdates.forEach { it() }
            }
            if (linkedPreview) target.addView(groupRow)
            else folderRows.add(group to groupRow)
        }
        if (!linkedPreview && target === panel) {
            installSortableFolderPage(folderRows, { it != "全部" && it != "未分组" }) { order ->
                change { json ->
                    json.put("thinkingGroups", JSONArray().apply {
                        order.forEach { put(it) }
                    })
                }
            }
        }
    }

    /** Editing a shared pack is confirmed by the same existing material consent. */
    private fun openLinkedThinkingEditor() {
        if (linkedReadOnly) return
        linkedConsent {
            launchLinkedEditor(Intent(this, RolePackEditorActivity::class.java).apply {
                putExtra("role_id", id)
                putExtra("initial_thinking_resources", true)
                putExtra("return_to_linked_settings", true)
            })
        }
    }

    private val expandedThinkingGroups = mutableSetOf<String>()

    /** Reuse the animation-group menu semantics; membership is stored on each text. */
    private fun showThinkingGroupOptions(anchor: View, group: String) {
        if (group == "全部" || group == "未分组") return
        UnifiedOptionMenu.show(anchor, listOf("重命名", "解散"), setOf("解散")) { choice ->
            when (choice) {
                "重命名" -> editor("重命名碎碎念组", compact = true,
                    subtitle = "当前分组 · $group", renameLayout = true) { box ->
                    val field = entry(box, "碎碎念组名称", group, compact = true)
                    ({
                        val target = field.text.toString().trim()
                        require(target.isNotEmpty() && target.length <= 40 &&
                            target != "全部" && target != "未分组" &&
                            target.none { ch -> ch == '/' || ch == '\\' || ch == '\n' || ch == '\r' }) {
                            "碎碎念组名称不合法"
                        }
                        require(target == group || target !in allThinkingGroups()) {
                            "碎碎念组已存在"
                        }
                        if (target != group) {
                            change { json ->
                                val order = json.getJSONArray("thinkingGroups")
                                for (index in 0 until order.length()) {
                                    if (order.optString(index) == group) order.put(index, target)
                                }
                                val texts = json.getJSONObject("thinkings")
                                texts.keys().asSequence().toList().forEach { id ->
                                    val item = texts.optJSONObject(id) ?: return@forEach
                                    val groups = item.optJSONArray("groups") ?: return@forEach
                                    for (index in 0 until groups.length()) {
                                        if (groups.optString(index) == group) groups.put(index, target)
                                    }
                                }
                            }
                            if (expandedThinkingGroups.remove(group))
                                expandedThinkingGroups.add(target)
                            thinkingResources()
                        }
                    })
                }
                "解散" -> showConfirmDialog(
                    title = "解散碎碎念组",
                    bodyHtml = "确认解散「${android.text.TextUtils.htmlEncode(group)}」？组内碎碎念不会删除，已存在的功能和动画引用不会改变。",
                    positiveText = "解散"
                ) {
                    attempt {
                        change { json ->
                            val order = json.getJSONArray("thinkingGroups")
                            json.put("thinkingGroups", JSONArray().apply {
                                for (index in 0 until order.length()) {
                                    val value = order.optString(index)
                                    if (value != group) put(value)
                                }
                            })
                            val texts = json.getJSONObject("thinkings")
                            texts.keys().asSequence().toList().forEach { id ->
                                val item = texts.optJSONObject(id) ?: return@forEach
                                val old = item.optJSONArray("groups") ?: return@forEach
                                val kept = JSONArray()
                                for (index in 0 until old.length()) {
                                    val name = old.optString(index)
                                    if (name != group) kept.put(name)
                                }
                                item.put("groups", kept)
                            }
                        }
                        expandedThinkingGroups.remove(group)
                        thinkingResources()
                    }
                }
            }
        }
    }

    private fun functionAnimationsAt(path: List<String>): List<String> {
        if (FunctionAvailability.isConfigured(root)) {
            val fn = if (path.size == 1) root.optJSONObject("functions")?.optJSONObject(path[0]) else null
            return if (fn != null) v2Actions(fn).filter { it.optString("type") == "animation.set" }.flatMap { jsonStrings(it.optJSONArray("modes")) }.distinct() else FunctionAvailability.project(root)[path].orEmpty()
        }
        var node: Any? = root.optJSONObject("functions")
        for (part in path) node = (node as? JSONObject)?.opt(part)
        return when (node) {
            is JSONArray -> jsonStrings(node)
            is JSONObject -> jsonStrings(node.optJSONArray("modes"))
            else -> emptyList()
        }
    }

    /** Autosave valid text with debounce, and flush before closing or navigating. */
    private fun thinkingDetails(id: String?, initialGroup: String? = null,
                                readOnly: Boolean = false, onSaved: (() -> Unit)? = null) {
        // Group-local creation prefills membership; nothing is committed until Save.
        val originalText = id?.let(::thinkingBody).orEmpty()
        val draftGroups = id?.let(::thinkingGroups)?.toMutableList()
            ?: mutableListOf<String>().apply {
                if (initialGroup != null && initialGroup != "全部" && initialGroup != "未分组")
                    add(initialGroup)
            }
        editor(if (id == null) "新建碎碎念" else "碎碎念详情",
            compact = true, readOnly = readOnly, subtitle = "角色底部消息文本") { box ->
            val textCard = dialogSection()
            val textField = FormInputField(this)
            val field = textField.configure("文本内容", originalText,
                placeholder = "输入碎碎念文本", multiline = true)
            if (readOnly) field.isEnabled = false
            textCard.addView(textField, LinearLayout.LayoutParams(-1, -2))
            addDetailSection(box, textCard)

            val draftNewGroups = mutableSetOf<String>()
            val groupCard = dialogSection()
            val groupInfo = text("", 12f).apply {
                setTextColor(getColor(R.color.cp_note))
                gravity = Gravity.END
            }
            fun refreshGroups() {
                groupInfo.text = draftGroups.ifEmpty { listOf("未分组") }.joinToString("、")
            }
            refreshGroups()
            val groupHeader = detailSectionHeader("所属分组", "",
                if (readOnly) null else ({
                    chooseThinkingGroups(draftGroups, draftNewGroups.toList()) { selected, created ->
                        draftNewGroups.addAll(created)
                        draftGroups.clear()
                        draftGroups.addAll(selected)
                        refreshGroups()
                    }
                }))
            groupHeader.removeViewAt(1)
            val groupValue = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            groupValue.addView(groupInfo, LinearLayout.LayoutParams(0, -2, 1f))
            if (!readOnly) groupValue.addView(text("›", 17f).apply {
                setTextColor(getColor(R.color.cp_note))
                setPadding(px(4), 0, 0, 0)
            })
            groupHeader.addView(groupValue)
            groupCard.addView(groupHeader)
            addDetailSection(box, groupCard)

            val referencesCard = dialogSection()
            val refs = id?.let(::thinkingUses).orEmpty()
            val uncheckedReferences = mutableSetOf<ThinkingReference>()
            referencesCard.addView(detailSectionHeader("被引用位置",
                if (refs.isEmpty()) "未被引用" else "${refs.size} 次引用"))
            if (refs.isNotEmpty()) referencesCard.addView(text("取消勾选将取消引用", 11f).apply {
                setTextColor(getColor(R.color.cp_note))
                setPadding(px(4), 0, px(4), px(2))
            })
            refs.forEachIndexed { index, reference ->
                val row = detailListRow()
                if (!readOnly) row.addView(CheckBox(this).apply {
                    isChecked = true
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) uncheckedReferences.remove(reference)
                        else uncheckedReferences.add(reference)
                    }
                }, LinearLayout.LayoutParams(px(42), px(42)))
                row.addView(detailNumber(index))
                row.addView(text(reference.label(::functionPathName), 12f).apply {
                    setPadding(0, px(3), 0, px(3))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (!readOnly) row.addView(text("›", 18f).apply {
                    gravity = Gravity.CENTER
                    setTextColor(getColor(R.color.cp_note))
                    setPadding(0, 0, 0, 0)
                }, LinearLayout.LayoutParams(px(22), -2))
                if (!readOnly) rippleClick(row) {
                    val functionPath = reference.functionPath
                    if (functionPath != null) functionDetails(functionPath, functionAnimationsAt(functionPath))
                    else reference.modeId?.let { openModeFromDetail(it) }
                }
                referencesCard.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = px(8)
                    topMargin = px(4)
                })
            }
            addDetailSection(box, referencesCard)
            ({
                val content = field.text.toString().trim()
                require(content.isNotBlank()) { "文本内容不能为空" }
                val currentGroups = draftGroups.distinct()
                // Merge this entry only; preserve independent changes made to
                // Function/Mode data while this detail dialog was open.
                change { json ->
                    val catalog = json.optJSONArray("thinkingGroups") ?: JSONArray().also {
                        json.put("thinkingGroups", it)
                    }
                    val known = jsonStrings(catalog).toMutableSet()
                    draftNewGroups.filter { it !in known }.forEach { group ->
                        catalog.put(group)
                        known.add(group)
                    }
                    val texts = json.optJSONObject("thinkings") ?: JSONObject().also {
                        json.put("thinkings", it)
                    }
                    val key = id ?: "t_" + UUID.randomUUID().toString().replace("-", "").take(12)
                    val item = texts.optJSONObject(key) ?: JSONObject()
                    item.put("text", content)
                    item.put("groups", JSONArray().apply { currentGroups.forEach { put(it) } })
                    texts.put(key, item)
                    if (id != null && uncheckedReferences.isNotEmpty()) {
                        // Unbind only this text from unchecked Function/Mode pools.
                        // Do not change the text resource, playback policy or other entries.
                        uncheckedReferences.forEach { reference ->
                            val owner = if (reference.functionPath != null) {
                                var node: JSONObject? = json.optJSONObject("functions")
                                reference.functionPath.forEach { part -> node = node?.optJSONObject(part) }
                                node
                            } else reference.modeId?.let { json.optJSONObject("modes")?.optJSONObject(it) }
                            val thinking = owner?.optJSONObject("thinking")
                            when (val pool = thinking?.opt("pool")) {
                                is JSONObject -> pool.remove(id)
                                is JSONArray -> {
                                    val remaining = JSONArray()
                                    for (index in 0 until pool.length()) {
                                        val value = pool.opt(index)
                                        val refId = if (value is JSONObject) value.optString("id")
                                            else value?.toString()
                                        if (refId != id) remaining.put(value)
                                    }
                                    thinking?.put("pool", remaining)
                                }
                            }
                        }
                    }
                }
                if (screen == "thinkings") thinkingResources()
                onSaved?.invoke()
            })
        }
    }

    /** Existing checkboxes and locally created groups share one Confirm action. */
    private fun chooseThinkingGroups(initialGroups: List<String>,
                                    pendingGroups: List<String> = emptyList(),
                                    onConfirm: (List<String>, List<String>) -> Unit) {
        editor("选择碎碎念组", compact = true, confirmLabel = "确认") { box ->
            val existing = allThinkingGroups()
            val groups = (existing + pendingGroups).distinct().toMutableList()
            val checked = initialGroups.toMutableSet()
            val choices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            fun redraw() {
                choices.removeAllViews()
                groups.forEach { group ->
                    choices.addView(CheckBox(this).apply {
                        text = group
                        isChecked = group in checked
                        setOnCheckedChangeListener { _, on ->
                            if (on) checked.add(group) else checked.remove(group)
                        }
                    })
                }
            }
            box.addView(choices)
            addMembershipGroupCreator(box, groups, checked, "碎碎念", ::redraw)
            redraw()
            ({
                onConfirm(groups.filter { it in checked }, groups.filter { it !in existing })
            })
        }
    }

    private fun editBulkThinkingGroups(add: Boolean) {
        val ids = thinkingBulkSelected.toList().filter { thinkingObject().has(it) }
        if (ids.isEmpty()) return
        val memberships = ids.associateWith(::thinkingGroups)
        val counts = mutableMapOf<String, Int>()
        memberships.values.forEach { groups ->
            groups.distinct().forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        val existing = allThinkingGroups().filter(::validModeGroupName).distinct()
        val groups = (if (add) existing else (existing + counts.keys)
            .distinct().filter { (counts[it] ?: 0) > 0 && validModeGroupName(it) }).toMutableList()
        val selected = linkedSetOf<String>()
        editor(if (add) "批量增加组" else "批量移除组", compact = true,
            confirmLabel = "确认", subtitle = "已选择 ${ids.size} 条碎碎念") { box ->
            val note = if (add) "增加所选组，保留原有所属组。"
                else "仅移除所选组，不删除碎碎念或解散组。没有所属组的碎碎念将归入未分组。"
            box.addView(text(note, 12f).apply { setTextColor(getColor(R.color.cp_note)) })
            val choices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            fun redraw() {
                choices.removeAllViews()
                if (groups.isEmpty()) choices.addView(text(
                    if (add) "暂无碎碎念组，可在下方新建。" else "选中的碎碎念均未分组。", 12f
                ).apply { setTextColor(getColor(R.color.cp_note)) })
                groups.forEach { group ->
                    val count = counts[group] ?: 0
                    val enabled = !add || count < ids.size
                    val row = detailListRow()
                    val check = CheckBox(this).apply {
                        isChecked = group in selected
                        isEnabled = enabled
                        contentDescription = "$group，$count/${ids.size} 已属于该组"
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) selected.add(group) else selected.remove(group)
                        }
                    }
                    row.addView(check, LinearLayout.LayoutParams(px(40), px(44)))
                    row.addView(text(group, 14f).apply {
                        if (!enabled) setTextColor(getColor(R.color.cp_note))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    row.addView(text("$count/${ids.size}", 12f).apply {
                        setTextColor(getColor(R.color.cp_note))
                        gravity = Gravity.END
                    })
                    if (enabled) row.setOnClickListener { check.isChecked = !check.isChecked }
                    choices.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4) })
                }
            }
            box.addView(choices)
            if (add) addMembershipGroupCreator(box, groups, selected, "碎碎念", ::redraw)
            redraw()
            ({
                if (selected.isNotEmpty()) {
                    change { json ->
                        val catalog = json.optJSONArray("thinkingGroups") ?: JSONArray().also {
                            json.put("thinkingGroups", it)
                        }
                        if (add) {
                            val known = jsonStrings(catalog).toMutableSet()
                            selected.forEach { group -> if (known.add(group)) catalog.put(group) }
                        }
                        val texts = json.getJSONObject("thinkings")
                        ids.forEach { id ->
                            val raw = texts.opt(id) ?: return@forEach
                            val item = raw as? JSONObject ?: JSONObject().put("text", raw as? String ?: "")
                            val old = jsonStrings(item.optJSONArray("groups"))
                            val next = if (add) (old + selected).distinct()
                                else old.filter { it !in selected }
                            if (old != next) {
                                item.put("groups", JSONArray().apply { next.forEach { put(it) } })
                                texts.put(id, item)
                            }
                        }
                    }
                    thinkingResources()
                }
            })
        }
    }

    /** Scan references once, not once per selected text. */
    private fun thinkingReferenceCounts(ids: Set<String>): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        fun check(node: JSONObject) {
            val pool = node.optJSONObject("thinking")?.opt("pool")
            val refs = when (pool) {
                is JSONObject -> pool.keys().asSequence().toSet()
                is JSONArray -> (0 until pool.length()).mapNotNull { index ->
                    val value = pool.opt(index)
                    if (value is JSONObject) value.optString("id").takeIf { it.isNotBlank() }
                    else value as? String
                }.toSet()
                else -> emptySet()
            }
            refs.filter { it in ids }.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        fun visit(node: JSONObject) {
            check(node)
            node.keys().asSequence().filter { it != "thinking" && it != "modes" }
                .forEach { node.optJSONObject(it)?.let(::visit) }
        }
        if(FunctionAvailability.isConfigured(root)) v2Entries().forEach { (_,fn) ->
            v2Actions(fn).filter { it.optString("type")=="thinking.set" }.forEach { a -> thinkingPoolJson(a).keys.filter { it in ids }.forEach { counts[it]=(counts[it]?:0)+1 } }
        } else root.optJSONObject("functions")?.let(::visit)
        root.optJSONObject("modes")?.let { modes ->
            modes.keys().forEach { modes.optJSONObject(it)?.let(::check) }
        }
        return counts
    }

    private fun confirmBulkThinkingDelete() {
        val ids = thinkingBulkSelected.filter { thinkingObject().has(it) }.toSet()
        if (ids.isEmpty()) return
        val counts = thinkingReferenceCounts(ids)
        val referenced = counts.values.count { it > 0 }
        val total = counts.values.sum()
        val body = buildString {
            append("确认删除选中的 ${ids.size} 条碎碎念？")
            if (referenced > 0) {
                append("<br><font color='#")
                append(String.format("%06X", getColor(R.color.cp_danger) and 0xFFFFFF))
                append("'>其中 $referenced 条存在引用，共 $total 处引用，删除后将同时取消相关引用。</font>")
            }
            append("<br><br>")
            ids.forEach { id ->
                val value = android.text.TextUtils.htmlEncode(thinkingBody(id).ifBlank { "无效碎碎念" })
                val count = counts[id] ?: 0
                if (count > 0) {
                    append("<font color='#")
                    append(String.format("%06X", getColor(R.color.cp_danger) and 0xFFFFFF))
                    append("'>$value · ${count}次引用</font>")
                } else append("$value · 未被引用")
                append("<br>")
            }
        }
        showConfirmDialog(title = "批量删除碎碎念", bodyHtml = body,
            positiveText = "删除", titleColorRes = R.color.cp_danger) {
            deleteThinkingIds(ids, clearSelection = true)
        }
    }

    private fun confirmThinkingDelete(id: String) {
        showConfirmDialog(
            title = "删除碎碎念",
            bodyHtml = "确认删除「" + android.text.TextUtils.htmlEncode(thinkingBody(id)) + "」？",
            positiveText = "删除",
            titleColorRes = R.color.cp_danger
        ) { deleteThinkingIds(setOf(id)) }
    }

    private fun deleteThinkingIds(ids: Set<String>, clearSelection: Boolean = false) {
        attempt {
            change { json ->
                val texts = json.getJSONObject("thinkings")
                ids.forEach { texts.remove(it) }
                fun prune(config: JSONObject?) {
                    val thinking = config?.optJSONObject("thinking") ?: return
                    when (val pool = thinking.opt("pool")) {
                        is JSONObject -> ids.forEach { pool.remove(it) }
                        is JSONArray -> {
                            val kept = JSONArray()
                            for (index in 0 until pool.length()) {
                                val value = pool.opt(index)
                                val refId = if (value is JSONObject) value.optString("id")
                                    else value?.toString()
                                if (refId !in ids) kept.put(value)
                            }
                            thinking.put("pool", kept)
                        }
                    }
                }
                fun visit(node: JSONObject) {
                    prune(node)
                    node.keys().asSequence().toList().filter { it !in setOf("thinking", "modes") }
                        .forEach { name -> node.optJSONObject(name)?.let(::visit) }
                }
                if(FunctionAvailability.isConfigured(json)) v2Entries(json).forEach { (_,fn) -> v2Actions(fn).filter { it.optString("type")=="thinking.set" }.forEach { a ->
                    val pool=thinkingPoolJson(a).filterKeys { it !in ids }; a.put("pool",JSONObject().apply { pool.forEach { (id,t) -> put(id,JSONObject().put("min",t.first).put("max",t.second)) } })
                } } else json.optJSONObject("functions")?.let(::visit)
                json.optJSONObject("modes")?.let { modes ->
                    modes.keys().forEach { name -> prune(modes.optJSONObject(name)) }
                }
            }
            if (clearSelection) thinkingBulkSelected.clear() else thinkingBulkSelected.removeAll(ids)
            thinkingResources()
        }
    }

    /**
     * Only direct Function data is shown. Display paths use the existing Chinese mapping,
     * while selection and saving continue to use the canonical internal keys.
     */
    private fun functionDetails(path: List<String>, selected: List<String>) {
        val direct=path.singleOrNull()?.takeIf { root.optJSONObject("functions")?.has(it)==true }
        if(direct!=null) { if(linkedReadOnly) v2ReadonlyFunction(direct) else linkedConsent { v2FunctionEditor(direct) }; return }
        val related=FunctionAvailability.related(root,listOf(path.joinToString("/")))
        editor("关联功能",readOnly=true) { form ->
            if(related.isEmpty()) form.addView(text("暂无关联功能，请在功能页新建。",12f))
            related.forEach { id -> form.addView(detailSectionHeader(v2Name(id),"查看") { if(linkedReadOnly) v2ReadonlyFunction(id) else linkedConsent { v2FunctionEditor(id) } }) }
            ({})
        }
    }

    private fun thinkingPoolJson(config: JSONObject?): LinkedHashMap<String, Pair<Long, Long>> {
        val result = linkedMapOf<String, Pair<Long, Long>>()
        val baseMin = config?.optLong("min", DEFAULT_THINKING_MIN_MS) ?: DEFAULT_THINKING_MIN_MS
        val baseMax = config?.optLong("max", DEFAULT_THINKING_MAX_MS) ?: DEFAULT_THINKING_MAX_MS
        when (val pool = config?.opt("pool")) {
            is JSONObject -> pool.keys().asSequence().toList().forEach { key ->
                val time = pool.optJSONObject(key)
                result[key] = (time?.optLong("min", baseMin) ?: baseMin) to
                    (time?.optLong("max", baseMax) ?: baseMax)
            }
            is JSONArray -> jsonStrings(pool).forEach { result[it] = baseMin to baseMax }
        }
        return result
    }

    private fun thinkingConfigDialog(modeId: String, onSaved: () -> Unit = {}) {
        val target = root.getJSONObject("modes").getJSONObject(modeId)
        val old = target.optJSONObject("thinking")
        val selected = thinkingPoolJson(old)
        val variants = listOf("跟随功能", "轮播", "持续", "不播放")
        val codes = listOf("inherit", "cycle", "hold", "off")
        editor("碎碎念配置", compact = true,
            subtitle = "动画 · $modeId") { box ->
            val strategyCard = v2Section()
            val strategyRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            strategyRow.addView(v2Text("播放方式", 14f), LinearLayout.LayoutParams(0, -2, 1f))
            val spinner = Spinner(this)
            SettingsSpinnerBinder.bind(spinner, variants,
                codes.indexOf(old?.optString("policy", "inherit")).coerceAtLeast(0)) { }
            strategyRow.addView(spinner, LinearLayout.LayoutParams(0, px(38), 1f))
            strategyCard.addView(strategyRow)
            v2AddSection(box, strategyCard)
            val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            box.addView(content)
            fun redraw() {
                content.removeAllViews()
                val policy = codes[spinner.selectedItemPosition.coerceIn(codes.indices)]
                if (policy == "inherit" || policy == "off") {
                    content.addView(v2Text(if (policy == "inherit") "使用当前功能的碎碎念设置"
                        else "保持休息状态，不选择新文本", 12f).apply {
                        gravity = Gravity.START
                        setTextColor(getColor(R.color.cp_sub))
                        setPadding(px(3), px(7), px(3), px(4))
                    })
                } else {
                    val listCard = v2Section()
                    listCard.addView(v2Header("碎碎念文本", "${selected.size} 条") {
                        chooseThinkingPool(selected,
                            "动画 · $modeId") { changed ->
                            selected.clear()
                            selected.putAll(changed)
                            redraw()
                        }
                    })
                    if (selected.isEmpty()) listCard.addView(v2Text("尚未选择文本", 12f).apply {
                        setTextColor(getColor(R.color.cp_note))
                    })
                    selected.entries.forEachIndexed { index, (id, time) ->
                        val line = detailListRow()
                        line.addView(detailNumber(index))
                        line.addView(v2Text(thinkingBody(id), 12f).apply {
                            setPadding(0, px(3), 0, px(3))
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        line.addView(v2Text("${time.first}–${time.second}ms", 10f).apply {
                            setTextColor(getColor(R.color.cp_note))
                            setPadding(px(4), px(3), 0, px(3))
                        })
                        listCard.addView(line, LinearLayout.LayoutParams(-1, -2).apply {
                            leftMargin = px(8)
                            topMargin = px(4)
                        })
                    }
                    v2AddSection(content, listCard)
                }
            }
            spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { redraw() }
            }
            redraw()
            ({
                val policy = codes[spinner.selectedItemPosition.coerceIn(codes.indices)]
                selected.forEach { (id, time) ->
                    require(time.first >= 0 && time.second >= time.first) { "时长范围不合法：${thinkingBody(id)}" }
                }
                change { json ->
                    val obj = json.getJSONObject("modes").getJSONObject(modeId)
                    val pool = JSONObject()
                    selected.forEach { (key, pair) ->
                        pool.put(key, JSONObject().put("min", pair.first).put("max", pair.second))
                    }
                    obj.put("thinking", JSONObject().put("policy", policy).put("pool", pool))
                }
                onSaved()
                if (detailDialogs.none { it.isShowing }) {
                    if (screen == "mode") showMode(modeId)
                }
            })
        }
    }

    private fun chooseThinkingPool(initial: Map<String, Pair<Long, Long>>,
                                   subtitle: String,
                                   confirm: (Map<String, Pair<Long, Long>>) -> Unit) {
        val chosen = LinkedHashMap(initial)
        val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
        val (frame, body) = pickerShell(dialog, "选择碎碎念", subtitle)
        var refreshImported: (List<String>) -> Unit = {}
        externalPackButton(body, "thinking", false) { imported -> refreshImported(imported) }
        val info = text("", 12f).apply { setTextColor(getColor(R.color.cp_sub)) }
        body.addView(info)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val viewport = ScrollView(this).apply { addView(list) }
        body.addView(viewport, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * .55f).toInt()))
        val opened = mutableSetOf<String>()
        val choiceButtons = mutableMapOf<String, MutableList<CheckBox>>()
        val folderRefreshers = mutableListOf<() -> Unit>()
        var syncingChoices = false
        fun refreshChoices() {
            syncingChoices = true
            try {
                info.text = "已选择 ${chosen.size} 条"
                choiceButtons.forEach { (id, buttons) ->
                    buttons.forEach { it.isChecked = id in chosen }
                }
                folderRefreshers.forEach { it() }
            } finally {
                syncingChoices = false
            }
        }
        fun redraw() {
            val previousScroll = viewport.scrollY
            list.removeAllViews()
            choiceButtons.clear()
            folderRefreshers.clear()
            val grouped = linkedMapOf<String, MutableList<String>>()
            allThinkingGroups().forEach { grouped[it] = mutableListOf() }
            allThinkingIds().forEach { id ->
                val groups = thinkingGroups(id)
                if (groups.isEmpty()) grouped.getOrPut("未分组") { mutableListOf() }.add(id)
                else groups.forEach { grouped.getOrPut(it) { mutableListOf() }.add(id) }
            }
            for ((group, ids) in grouped) {
                val header = pickerGroupHeader(group, group in opened,
                    ids.count { it in chosen }, ids.size) {
                    if (!opened.add(group)) opened.remove(group)
                    redraw()
                }
                val counter = header.counter
                val (folderCheck, refreshFolder) = pickerFolderCheckbox(
                    group, ids, { it in chosen }) { all ->
                    if (all) ids.forEach {
                        chosen.putIfAbsent(it, DEFAULT_THINKING_MIN_MS to DEFAULT_THINKING_MAX_MS)
                    } else ids.forEach { chosen.remove(it) }
                    refreshChoices()
                }
                folderRefreshers.add {
                    refreshFolder()
                    counter.text = "${ids.count { it in chosen }}/${ids.size}"
                }
                insertPickerFolderCheckbox(header.card, folderCheck, 7)
                list.addView(header.card, selectionRowParams())
                if (group in opened) for (id in ids) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        selectionSurface(this)
                        setPadding(px(7), px(4), px(6), px(4))
                    }
                    val check = CheckBox(this).apply {
                        text = ""
                        isChecked = id in chosen
                        minWidth = 0
                        minimumWidth = 0
                        setPadding(0, 0, 0, 0)
                        setOnCheckedChangeListener { _, enabled ->
                            if (!syncingChoices) {
                                if (enabled) chosen.putIfAbsent(id,
                                    DEFAULT_THINKING_MIN_MS to DEFAULT_THINKING_MAX_MS)
                                else chosen.remove(id)
                                refreshChoices()
                            }
                        }
                    }
                    choiceButtons.getOrPut(id) { mutableListOf() }.add(check)
                    row.addView(check, LinearLayout.LayoutParams(px(42), px(44)))
                    val itemText = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    itemText.addView(text(thinkingBody(id), 12f))
                    val range = chosen[id] ?: (DEFAULT_THINKING_MIN_MS to DEFAULT_THINKING_MAX_MS)
                    itemText.addView(text("持续时间：${range.first}–${range.second}ms", 10f).apply {
                        setTextColor(getColor(R.color.cp_note))
                        setPadding(0, px(2), 0, 0)
                    })
                    row.addView(itemText, LinearLayout.LayoutParams(0, -2, 1f))
                    rippleClick(row) { check.isChecked = !check.isChecked }
                    row.addView(text("⋮", 23f).apply {
                        gravity = Gravity.CENTER
                        setOnClickListener {
                            if (id !in chosen) chosen[id] = DEFAULT_THINKING_MIN_MS to DEFAULT_THINKING_MAX_MS
                            editor("碎碎念设置", compact = true,
                                subtitle = "碎碎念文本 · ${thinkingBody(id).take(28)}") { box ->
                                val textCard = dialogSection()
                                val textField = FormInputField(this@RolePackEditorActivity)
                                val field = textField.configure("文本内容", thinkingBody(id),
                                    placeholder = "输入碎碎念文本",
                                    helper = "将影响全部引用位置（${thinkingUses(id).size}次引用）",
                                    multiline = true)
                                textCard.addView(textField, LinearLayout.LayoutParams(-1, -2))
                                addDetailSection(box, textCard)
                                val time = chosen[id]!!
                                val timeCard = dialogSection()
                                timeCard.addView(text("持续时间", 15f))
                                val rangeRow = LinearLayout(this@RolePackEditorActivity).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                }
                                val minField = entry(rangeRow, "Min（毫秒）", time.first.toString(), compact = true)
                                val maxField = entry(rangeRow, "Max（毫秒）", time.second.toString(), compact = true)
                                formFieldOf(minField).layoutParams =
                                    LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = px(5) }
                                formFieldOf(maxField).layoutParams =
                                    LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = px(5) }
                                timeCard.addView(rangeRow)
                                addDetailSection(box, timeCard)
                                ({
                                    val updatedText = field.text.toString().trim()
                                    require(updatedText.isNotBlank()) { "文本内容不能为空" }
                                    val lo = minField.text.toString().toLong()
                                    val hi = maxField.text.toString().toLong()
                                    require(lo >= 0 && hi >= lo) { "要求 0 ≤ Min ≤ Max" }
                                    if (updatedText != thinkingBody(id)) change { json ->
                                        json.getJSONObject("thinkings").getJSONObject(id).put("text", updatedText)
                                    }
                                    chosen[id] = lo to hi
                                    redraw()
                                })
                            }
                        }
                    }, LinearLayout.LayoutParams(px(44), px(46)))
                    list.addView(row, selectionRowParams(1))
                }
            }
            refreshChoices()
            viewport.post { viewport.scrollTo(0, previousScroll) }
        }
        refreshImported = { imported ->
            imported.forEach { chosen.putIfAbsent(it, DEFAULT_THINKING_MIN_MS to DEFAULT_THINKING_MAX_MS) }
            redraw()
        }
        redraw()
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(12), 0, 0)
        }
        actions.addView(dialogButton("取消", primary = false) { dialog.dismiss() },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = px(5) })
        actions.addView(dialogButton("确认", primary = true) { confirm(chosen); dialog.dismiss() },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(5) })
        body.addView(actions)
        dialog.setContentView(frame)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
    }

    /** A reference is retained even when its playback policy is currently disabled.
     * Group membership is only an editor organization aid, never a usage reference.
     * Keep incoming links from every animation, including unbound animations.
     */
    private fun unusedAnimations(): List<String> {
        val used = mutableSetOf<String>()
        fun visit(node: JSONObject) {
            node.keys().asSequence().forEach { field ->
                if (field in setOf("thinking", "note", "usage", "groups")) return@forEach
                when (val value = node.opt(field)) {
                    is JSONArray -> used.addAll(jsonStrings(value))
                    is JSONObject -> visit(value)
                }
            }
        }
        // In v2 every authored animation action counts, including disabled functions,
        // conditional actions and all role/food/preview scopes. Retain legacy references too.
        if (FunctionAvailability.isConfigured(root)) {
            v2Entries().forEach { (_, fn) ->
                v2Actions(fn).filter { it.optString("type") == "animation.set" }.forEach { action ->
                    used.addAll(jsonStrings(action.optJSONArray("modes")))
                }
            }
        } else root.optJSONObject("functions")?.let(::visit)
        val modes = root.getJSONObject("modes")
        modes.keys().asSequence().forEach { key ->
            val next = modes.optJSONObject(key)?.opt("nextMode") as? String
            if (!next.isNullOrBlank()) used.add(next)
        }
        return ids().filter { it !in used }
    }

    private fun unusedImages(): List<String> {
        val base = draft.canonicalFile
        val referenced = mutableSetOf<File>()
        // Frame paths are the ordinary references. Also retain any matching image
        // path in other configuration fields, including unknown imported fields.
        fun visit(value: Any?) {
            when (value) {
                is JSONObject -> value.keys().asSequence().forEach { key ->
                    if (key != "resourceOrder") visit(value.opt(key))
                }
                is JSONArray -> for (i in 0 until value.length()) visit(value.opt(i))
                is String -> if (value.substringAfterLast('.').lowercase() in
                    setOf("png", "webp", "jpg", "jpeg")) {
                    runCatching {
                        val file = File(base, value).canonicalFile
                        if (file.toPath().startsWith(base.toPath())) referenced.add(file)
                    }
                }
            }
        }
        visit(root)
        fun collect(directory: File): List<String> {
            val ranks = ResourceFolderOrder.names(draft,
                if (directory == draft) "" else directory.relativeTo(draft).invariantSeparatorsPath)
                .withIndex().associate { it.value to it.index }
            return directory.listFiles().orEmpty()
                .filter { isImage(it) || it.isDirectory && !it.name.startsWith(".") }
                .sortedWith(compareBy<File>({ !it.isDirectory },
                    { if (it.isDirectory) ranks[it.name] ?: Int.MAX_VALUE else Int.MAX_VALUE },
                    { it.name.lowercase() }))
                .flatMap { file ->
                    // Never traverse a symlink or delete an image outside the pack.
                    val expected = File(directory.canonicalFile, file.name)
                    if (file.canonicalFile != expected ||
                        !expected.toPath().startsWith(base.toPath())) emptyList()
                    else if (file.isDirectory) collect(file)
                    else if (expected in referenced) emptyList()
                    else listOf(file.relativeTo(draft).invariantSeparatorsPath)
                }
        }
        return collect(draft)
    }

    private fun unusedResources(page: String): List<String> = when (page) {
        "modes" -> unusedAnimations()
        "thinkings" -> {
            val ids = allThinkingIds()
            val counts = thinkingReferenceCounts(ids.toSet())
            ids.filter { (counts[it] ?: 0) == 0 }
        }
        "images" -> unusedImages()
        else -> emptyList()
    }

    private fun confirmResourceCleanup(page: String) {
        val candidates = unusedResources(page)
        if (candidates.isEmpty()) {
            showConfirmDialog("清理资源", "没有未被引用的资源", "知道了", showNegative = false) {}
            return
        }
        val kind = when (page) {
            "modes" -> "动画"
            "thinkings" -> "碎碎念"
            else -> "图片"
        }
        val frame = layoutInflater.inflate(R.layout.dialog_content_shell, null)
        frame.findViewById<TextView>(R.id.tv_title).text = "清理资源"
        frame.findViewById<TextView>(R.id.tv_subtitle).apply {
            visibility = View.VISIBLE
            text = "以下 ${candidates.size} 项${kind}未被引用，清理后无法恢复。"
        }
        val dialog = android.app.Dialog(this, R.style.Theme_CakePet_ConfirmDialog)
        val openedRevisionForCleanup = RolePackEditing.revision(id)
        // Lazy thumbnail decoding and view recycling keep large packs responsive.
        val list = object : RecyclerView(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val limit = (resources.displayMetrics.heightPixels * 0.55f).toInt().coerceAtLeast(1)
                val parentLimit = View.MeasureSpec.getSize(heightSpec)
                val height = if (View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.UNSPECIFIED)
                    limit else minOf(limit, parentLimit)
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            layoutManager = LinearLayoutManager(this@RolePackEditorActivity)
            isVerticalScrollBarEnabled = true
            adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = candidates.size
                override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val row = detailListRow().apply {
                        layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = px(4) }
                        setPadding(px(8), px(6), px(8), px(6))
                    }
                    return object : RecyclerView.ViewHolder(row) {}
                }
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    val key = candidates[position]
                    val row = holder.itemView as LinearLayout
                    row.removeAllViews()
                    if (page != "thinkings") {
                        val bitmap = if (page == "images") thumb(File(draft, key), 96)
                            else {
                                val first = root.optJSONObject("modes")?.optJSONObject(key)
                                    ?.let { RigModes.frames(key,it) }?.optJSONObject(0)
                                val source = first?.optString("res").orEmpty()
                                if (source.isBlank() || RigModes.token(source)) null else thumb(File(draft, source), 96)?.let {
                                    transformedThumb(it, first?.optString("transform", "none") ?: "none")
                                }
                            }
                        row.addView(ImageView(this@RolePackEditorActivity).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setBackgroundResource(R.drawable.bg_thumb_border)
                            if(page=="modes" && bitmap==null)bindChainThumbnail(this,key,root.getJSONObject("modes"))
                            else setImageBitmap(bitmap)
                        }, LinearLayout.LayoutParams(px(48), px(48)).apply { rightMargin = px(8) })
                    }
                    val labels = LinearLayout(this@RolePackEditorActivity).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    val heading = when (page) {
                        "images" -> File(key).name
                        "thinkings" -> thinkingBody(key).ifBlank { "无效碎碎念" }
                        else -> key
                    }
                    labels.addView(text(heading, 13f).apply { setPadding(0, 0, 0, 0) })
                    val note = when (page) {
                        "images" -> key.substringBeforeLast('/', "").ifBlank { "未分组" }
                        "thinkings" -> key
                        else -> "${root.optJSONObject("modes")?.optJSONObject(key)?.let {RigModes.frames(key,it)}?.length() ?: 0} 帧"
                    }
                    labels.addView(text(note, 11f).apply {
                        setPadding(0, px(2), 0, 0)
                        setTextColor(getColor(R.color.cp_note))
                    })
                    row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                }
            }
        }
        frame.findViewById<FrameLayout>(R.id.dialog_body_slot)
            .addView(list, FrameLayout.LayoutParams(-1, -2))
        frame.findViewById<View>(R.id.btn_close_x).setOnClickListener { dialog.dismiss() }
        frame.findViewById<TextView>(R.id.btn_negative).apply {
            text = "取消"
            setOnClickListener { dialog.dismiss() }
        }
        frame.findViewById<TextView>(R.id.btn_positive).apply {
            text = "确认清理"
            setOnClickListener {
                attempt {
                    // Recheck at confirmation; never silently add newly eligible resources.
                    require(RolePackEditing.revision(this@RolePackEditorActivity.id) == openedRevisionForCleanup &&
                        unusedResources(page).toSet().containsAll(candidates)) {
                        "资源引用已变化，请重新打开清理资源"
                    }
                    when (page) {
                        "modes" -> change {
                            val modes = it.getJSONObject("modes")
                            candidates.forEach { key -> modes.remove(key) }
                        }
                        "thinkings" -> {
                            change {
                                val texts = it.getJSONObject("thinkings")
                                candidates.forEach { key -> texts.remove(key) }
                            }
                            thinkingBulkSelected.removeAll(candidates.toSet())
                            thinkingResources()
                        }
                        "images" -> {
                            resourceChange { working, _, tx ->
                                val files = candidates.map { File(working, it) }
                                files.forEach { file ->
                                    require(isImage(file)) { "图片资源已变化，请重新清理" }
                                    tx.delete(file)
                                }
                                // GIF import timing index is metadata, not an animation reference.
                                // Remove only entries for deleted images and keep the directory.
                                files.groupBy { it.parentFile }.forEach { (parent, removed) ->
                                    val manifest = File(parent, "frames.json")
                                    if (manifest.isFile) {
                                        val json = runCatching { JSONObject(manifest.readText()) }.getOrNull()
                                        val frames = json?.optJSONArray("frames")
                                        if (json != null && frames != null) {
                                            val names = removed.map { it.name }.toSet()
                                            val kept = JSONArray()
                                            for (index in 0 until frames.length()) {
                                                val item = frames.opt(index)
                                                if ((item as? JSONObject)?.optString("file") !in names)
                                                    kept.put(item)
                                            }
                                            if (kept.length() != frames.length()) {
                                                json.put("frames", kept)
                                                tx.replace(manifest) { it.writeText(json.toString(2)) }
                                            }
                                        }
                                    }
                                }
                            }
                            images()
                        }
                    }
                    dialog.dismiss()
                }
            }
        }
        dialog.setContentView(frame)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        dialog.window?.setLayout(-1, -2)
        navigationDialogs.add(dialog)
        dialog.setOnDismissListener { navigationDialogs.remove(dialog) }
    }

    private fun images() {
        section("图片资源", "images")
        panel.addView(text("管理角色使用的图片资源。\n点击文件夹展开，点击图片查看详情。", 12f).apply {
            setPadding(px(4), 0, px(4), px(6))
            setTextColor(getColor(R.color.cp_note))
        })
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolbar.addView(button("导入资源") {
            optionsDialog("导入资源", listOf("导入图片", "导入 GIF")) { choice ->
                startUpload(choice == 1, folder = "", action = "library")
            }
        }, LinearLayout.LayoutParams(0, px(44), 1f).apply { rightMargin = px(5) })
        toolbar.addView(button("新建文件夹") {
            newResourceFolder { images() }
        }, LinearLayout.LayoutParams(0, px(44), 1f).apply { leftMargin = px(5) })
        panel.addView(toolbar, LinearLayout.LayoutParams(-1, px(44)).apply {
            topMargin = px(8)
            bottomMargin = px(8)
        })
        resourceBranch(draft, 0, imageUses())
    }
}


// Both image and rig editors retain the complete frame occurrence, including custom fields.
internal fun remapFrames(old:JSONArray,orderedIndices:List<Int>):JSONArray {
    require(orderedIndices.isNotEmpty()){"至少保留一帧"}
    return JSONArray().also {result->orderedIndices.forEach{result.put(old.getJSONObject(it).deep())}}
}

internal fun applyFrameProperties(frame:JSONObject,delay:Any?,numeric:Map<String,Int?>,transform:String?){
    if(delay!=null)frame.put("delay",if(delay is JSONArray)JSONArray(delay.toString()) else delay)
    numeric.forEach{(name,value)->if(value==null)frame.remove(name)else frame.put(name,value)}
    if(transform!=null){
        if(transform=="none")frame.remove("transform") else frame.put("transform",transform)
    }
}
