package com.cx.cakepet

import android.content.Context
import android.util.Log
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.lang.ref.WeakReference

/** Editor changes replace the root rather than modifying the published snapshot. */
internal data class PageManifest(val root: JSONObject, val raw: String? = null, val draft: Boolean = false) {
    val text by lazy { raw ?: root.toString() }
}

internal data class PageVersion(val id: String, val base: String, val source: RoleSource,
                                val revision: Long = RolePackEditing.revision(id), val instance:String?=null) {
    fun current() = revision == RolePackEditing.revision(id)
}

/** Only share material data. Each view owns its own cursor and behavior state.
 * The locks serialize cold loads on workers, never UI callbacks or playback. */
internal object PageMaterials {
    private val managers = LruCache<PageVersion, WeakReference<ImageModeManager>>(12)
    private val results = LruCache<PageVersion, List<PackDiagnostics.Issue>>(12)
    private val loadLock = Mutex()
    private val scanLock = Mutex()

    fun clear() {
        managers.evictAll()
        results.evictAll()
    }

    private fun read(ctx: Context, key: PageVersion): PageManifest {
        val raw = requireNotNull(openPackResource(ctx, key.base, key.source, "modes.jsonc"))
            .bufferedReader().use { it.readText() }
        val root = parseJsonc(raw)
        RolePackMigration.migrate(root)
        PackSpace.normalize(root)
        return if(key.instance!=null)PageManifest(RoleLook130.project(ctx,key.instance,key.base,root)) else PageManifest(root, raw)
    }

    internal suspend fun manager(ctx: Context, key: PageVersion, prepared: PageManifest?) =
        withContext(Dispatchers.IO) {
            loadLock.withLock {
                if (prepared?.draft != true) managers.get(key)?.get()?.let { return@withLock it }
                val app = ctx.applicationContext
                val doc = prepared ?: read(app, key)
                val base = key.base
                val skeleton = SpritePack(id = base, base = base, source = key.source,
                    resolve = { "$base/$it" }, configPath = "$base/modes.jsonc")
                val pack = packFromManifest(skeleton, doc.root, preview = true)
                val assets = ImageModeManager(app, pack, doc.root, doc.text)
                // Validation can open PNG headers or initialize the native rig.
                // Restrict this work to actual preview candidates.
                val candidates = linkedSetOf<String>()
                val fs = pack.functionConfig?.optJSONObject("functions")
                if (fs != null) {
                    for (id in fs.keys()) {
                        val fn = fs.optJSONObject(id) ?: continue
                        if (fn.optString("scope") != "preview") continue
                        for (action in ActionTree.leaves(fn.optJSONArray("actions"))) {
                            if (action.optString("type") == "animation.set")
                                candidates.addAll(EngineRegistry.strings(action.optJSONArray("modes")))
                        }
                    }
                } else {
                    for ((path, names) in pack.functions) {
                        if (path.firstOrNull() in setOf("preview", "standby", "menu", "pat_head"))
                            candidates.addAll(names)
                    }
                }
                candidates.forEach { assets.isPlayableMode(it) }
                if (prepared?.draft != true && key.current()) managers.put(key, WeakReference(assets))
                assets
            }
        }

    suspend fun issues(ctx: Context, key: PageVersion, doc: PageManifest) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            results.get(key)?.let { return@withLock it }
            val app = ctx.applicationContext
            val rig by lazy { RigPack.playback(app, key.base, key.source, doc.root, doc.text) }
            val issues = PackDiagnostics(doc.root) { res ->
                if (RigModes.token(res)) {
                    if (rig.ready(res)) null else "骨骼模型或姿势无法读取"
                } else PackDiagnostics.imageProblem(app, key.base, key.source, res)
            }.all()
            if (key.current()) results.put(key, issues)
            issues
        }
    }
}

/** One binding per thumbnail. Detach and pause preserve the current pose and
 * event state. Recycling or a material revision discards them. */
internal class PagePreview(private val owner: AppCompatActivity, private val image: ImageView,
                           private val allowPat: Boolean = true, private val showLook: Boolean = false) :
    View.OnAttachStateChangeListener, DefaultLifecycleObserver {
    private var version: PageVersion? = null
    private var instance = ""
    private var scene = ""
    internal var player: PreviewPlayer? = null
        private set
    private var loading: Job? = null
    private var prepared: PageManifest? = null
    private var resumed = false

    init {
        image.addOnAttachStateChangeListener(this)
        if (image.isAttachedToWindow) owner.lifecycle.addObserver(this)
    }

    fun bind(role: RoleDescriptor?, identity: String, summoned: Boolean = false,
             manifest: PageManifest? = null) {
        val source = if (showLook) PersonalizationPrefs.STATIC_POOL else PersonalizationPrefs.previewSource(owner)
        if (role == null || source == PersonalizationPrefs.BLANK) {
            clear()
            image.contentDescription = "角色预览 · 空白"
            return
        }
        val next = PageVersion(role.id, role.rootPath, role.source,instance=identity.takeIf {manifest==null})
        if (instance != identity || version != next) clear()
        instance = identity
        version = next
        prepared = manifest
        scene = if (summoned) "summoned" else source
        display()
    }

    private fun display() {
        val key = version ?: return
        if (!resumed || !image.isAttachedToWindow || !key.current()) return
        val active = player
        if (active != null) {
            if (scene == "summoned") active.startSummonedPreview() else active.start(scene)
            active.resumePlayback()
            val pat = allowPat && scene != "summoned" && PersonalizationPrefs.previewPat(owner)
            image.setOnClickListener(if (pat) View.OnClickListener { active.triggerPat() } else null)
            image.isClickable = pat
            return
        }
        if (loading?.isActive == true) return
        val doc = prepared
        val app = owner.applicationContext
        loading = owner.lifecycleScope.launch {
            try {
                val session = withContext(Dispatchers.IO) {
                    PreviewSession(PageMaterials.manager(app, key, doc), app)
                }
                if (version != key || !key.current()) return@launch
                player = PreviewPlayer(session, image, image.resources.displayMetrics.density)
                display()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("PagePreview", "无法预览素材包 ${key.id}", e)
            }
        }
    }

    fun clear() {
        loading?.cancel()
        loading = null
        player?.stop()
        player = null
        prepared = null
        version = null
        image.setOnClickListener(null)
        image.isClickable = false
        image.setImageDrawable(null)
    }

    override fun onViewAttachedToWindow(v: View) { owner.lifecycle.addObserver(this) }
    override fun onViewDetachedFromWindow(v: View) {
        owner.lifecycle.removeObserver(this)
        onPause(owner)
    }
    override fun onResume(owner: LifecycleOwner) { resumed = true; display() }
    override fun onPause(owner: LifecycleOwner) {
        resumed = false
        loading?.cancel()
        loading = null
        player?.suspendPlayback()
    }
    override fun onDestroy(owner: LifecycleOwner) = clear()
}
