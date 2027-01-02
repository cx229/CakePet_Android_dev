package com.cx.cakepet

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Browse without installing anything. Only the footer commits the selected source. */
class CreateRoleDialog : DialogFragment(R.layout.dialog_create_role) {
    private data class Source(val key: String, val name: String, val short: String, val note: String,
                              val preset: String? = null, val pack: RoleDescriptor? = null)

    private var stock = emptyList<Source>()
    private var mine = emptyList<Source>()
    private var installed = emptyMap<String, Source>()
    private var adding = false
    private var personal = false
    private var selected: Source? = null
    private var previous: Source? = null
    private var draftName = ""
    private var busy = false
    private val renderer by lazy { PresetThumbnail(requireContext().applicationContext) }
    private val grid get() = requireView().requireViewById<RecyclerView>(R.id.create_sources)
    private val name get() = requireView().requireViewById<EditText>(R.id.create_name)
    private val short get() = requireView().requireViewById<EditText>(R.id.create_short)
    private fun label(id: Int) = requireView().requireViewById<TextView>(id)
    private val confirm get() = label(R.id.create_confirm)
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runAction(true) { app -> RolePackImport.read(app, uri) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setStyle(STYLE_NO_TITLE, R.style.Theme_CakePet_ConfirmDialog)
    }

    override fun onStart() {
        super.onStart()
        val config = resources.configuration
        val scale = resources.displayMetrics.density
        val width = (config.screenWidthDp - 24).coerceIn(160, 560)
        val height = (config.screenHeightDp - 36).coerceIn(220, 652)
        dialog?.window?.apply {
            setLayout((width * scale).toInt(), (height * scale).toInt())
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        val app = requireContext().applicationContext
        adding = state?.getBoolean("adding") == true
        personal = state?.getBoolean("personal") == true
        draftName = state?.getString("draft").orEmpty()
        val cfg = resources.configuration
        val columns = ((minOf(560, cfg.screenWidthDp - 24) - 24) /
            (if (cfg.fontScale > 1.2f) 116 else 94)).coerceIn(2, 5)
        grid.layoutManager = GridLayoutManager(requireContext(), columns)
        grid.itemAnimator = null
        label(R.id.create_stock).setOnClickListener { if (!busy && personal) { personal = false; showSources() } }
        label(R.id.create_mine).setOnClickListener { if (!busy && !personal) { personal = true; showSources() } }
        label(R.id.create_cancel).setOnClickListener {
            if (adding) returnToRoles(previous) else dismiss()
        }
        confirm.setOnClickListener { submit() }
        setBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val data = app.assets.open("CatProfiles.json").bufferedReader().use { JSONObject(it.readText()) }
                    val presets = RigPresets.palettes(app).keys().asSequence().map { id ->
                        val p = data.getJSONObject(id)
                        val note = p.optString("note").substringAfter("中的", "").substringBefore("。")
                        Source("preset/$id", p.optString("displayName", id), p.optString("shortName"),
                            note.ifBlank { "预装" }, preset = id)
                    }.toList()
                    presets to catalog(app)
                }
            }
            setBusy(false)
            result.onSuccess { (presets, packs) ->
                stock = presets
                updateCatalog(packs)
                previous = (stock + mine).find { it.key == state?.getString("previous") }
                showSources(state?.getString("selected"))
            }.onFailure { error(it) }
        }
    }

    private fun catalog(app: Context): Pair<List<Source>, Map<String, Source>> {
        val keys = RoleStore.getUserRoles(app).associate { it.id to it.builtin }
        val packs = RoleStore.orderedCatalog(app).map {
            Source(it.id, it.displayName, it.shortName,
                if (keys[it.id].isNullOrEmpty()) "已有素材包" else "共享预装包", pack = it)
        }
        return packs to packs.mapNotNull { source ->
            keys[source.key]?.takeIf(String::isNotEmpty)?.let { it to source }
        }.toMap()
    }

    private fun updateCatalog(packs: Pair<List<Source>, Map<String, Source>>) {
        mine = packs.first
        installed = packs.second
        label(R.id.create_mine).text = "我的素材包 · ${mine.size}"
    }

    private fun showSources(key: String? = null) {
        label(R.id.create_heading).text = if (adding) "添加素材包" else "创建角色"
        requireView().requireViewById<View>(R.id.create_tabs).visibility = if (adding) View.GONE else View.VISIBLE
        requireView().requireViewById<View>(R.id.create_short_group).visibility = if (adding) View.GONE else View.VISIBLE
        label(R.id.create_stock).isSelected = !personal
        label(R.id.create_mine).isSelected = personal
        label(R.id.create_name_label).text = if (adding) "素材包名称" else "角色名称"
        label(R.id.create_cancel).text = if (adding) "返回" else "取消"
        confirm.text = if (adding) "创建并选用" else "创建角色"
        val items = when {
            adding -> stock
            personal -> mine
            else -> stock.map { src ->
                installed[src.preset]?.copy(key = src.key, note = "共享预装包") ?: src
            }
        }
        val next = items.firstOrNull { it.key == key } ?: items.firstOrNull()
        selected = null
        grid.adapter = Cards(items)
        choose(next)
        grid.scrollToPosition(if (key != null && next != null) items.indexOf(next) + 1 else 0)
    }

    private var chosenProfile:String?=null
    private var profileJob:Job?=null
    private fun choose(source: Source?) {
        profileJob?.cancel()
        chosenProfile=null
        val button=label(R.id.create_profile)
        button.visibility=View.GONE
        if(!adding && source!=null){
            val app=requireContext().applicationContext
            profileJob=viewLifecycleOwner.lifecycleScope.launch{
                val b=withContext(Dispatchers.IO){
                    runCatching {
                        val descriptor=source.pack
                        val manifest=openPackResource(app,descriptor?.rootPath?:"baishu-rig",descriptor?.source?:RoleSource.ASSETS,"modes.jsonc")
                        val doc=parseJsonc(requireNotNull(manifest).bufferedReader().use{it.readText()})
                        Behavior130(doc,PortableRole.read(doc.obj("recommendedSettings")))
                    }.getOrNull()
                } ?: return@launch
                if(b.choices.isEmpty())return@launch
                val recommended=b.doc.obj("recommendedSettings").optString("ProfileId").takeIf{it in b.choices}
                fun select(key:String,accept:Boolean=false){
                    chosenProfile=if(accept)"recommended:"+key else key
                    button.text=(if(accept)"推荐玩法  ·  " else "玩法  ·  ")+b.profiles.obj(key).optString("name",key)+"  ▾"
                }
                select(b.id,recommended!=null)
                button.visibility=View.VISIBLE
                button.setOnClickListener{
                    val ui=StudioStyle(requireContext())
                    ui.sheet("选择玩法"){dialog,_,list->
                        if(recommended!=null)list.addView(ui.chip("采用作者推荐的玩法和设置",chosenProfile?.startsWith("recommended:")==true){
                            select(recommended,true);dialog.dismiss()
                        },-1,ui.dp(46))
                        for(k in b.choices){
                            val profile=b.profiles.obj(k)
                            list.addView(ui.chip(profile.optString("name",k),k==chosenProfile){select(k);dialog.dismiss()},-1,ui.dp(46))
                            list.addView(ui.label(profile.optString("note"),12,false,ui.subtle),-1,-2)
                        }
                    }
                }
            }
        }
        val old = selected
        selected = source
        label(R.id.create_selection).text = source?.let { "已选 · ${it.name}" } ?: "请先添加素材包"
        name.hint = source?.name.orEmpty()
        short.hint = source?.short?.ifBlank { source.name }.orEmpty()
        label(R.id.create_error).visibility = View.GONE
        confirm.isEnabled = !busy && source != null
        confirm.alpha = if (confirm.isEnabled) 1f else .45f
        val cards = grid.adapter as Cards
        for (item in listOfNotNull(old, source)) {
            val pos = cards.items.indexOf(item)
            if (pos >= 0) cards.notifyItemChanged(pos + 1, true)
        }
    }

    private fun returnToRoles(source: Source?) {
        adding = false
        name.setText(draftName)
        previous = null
        showSources(source?.key)
    }

    private fun submit() {
        val choice = selected ?: return
        val selectedProfile=chosenProfile
        val typed = name.text.toString().trim()
        val abbr = short.text.toString().trim()
        if (adding) {
            val preset = choice.preset ?: return
            runAction(true) { app -> RolePackEditing.createRig(app, typed.ifEmpty { choice.name }, preset) }
        } else {
            runAction(false) { app ->
                val pack = if (choice.pack != null) {
                    requireNotNull(RoleRegistry.byId(choice.pack.id)) { "素材包已被删除，请重新选择" }
                } else {
                    val preset = requireNotNull(choice.preset)
                    val shared = RoleStore.getUserRoles(app).firstOrNull { it.builtin == preset }
                    val id = shared?.id ?: RolePackEditing.duplicate(app, RoleRegistry.DEFAULT,
                        choice.name, RolePackEditing.newId(), preset, sharedPreset = true)
                    requireNotNull(RoleRegistry.byId(id))
                }
                val issues = RolePackEditing.validationErrorsForRole(app, pack)
                require(issues.isEmpty()) { issues.first() }
                val id = "inst_" + UUID.randomUUID().toString().replace("-", "")
                try {
                    RoleStore.addHomeRole(app, HomeRoleInstance(id, pack.id, typed, abbr))
                    Behavior130.load(app,id)?.let { (base,b) ->
                        if(b.choices.isNotEmpty()){
                            val state=if(selectedProfile?.startsWith("recommended:")==true)PortableRole.read(b.doc.obj("recommendedSettings"))
                                else b.state.put("selected",selectedProfile ?: b.id)
                            val profile=Behavior130(b.doc,state)
                            kotlinx.coroutines.runBlocking{GameplayPanel.activate(app,id,profile)}
                            Behavior130.store(app,id,base,state,refresh=false)
                        }
                    }
                } catch (e: Exception) {
                    RoleStore.removeHomeRole(app, id)
                    throw e
                }
                id
            }
        }
    }

    private fun runAction(pack: Boolean, block: (Context) -> String) {
        if (busy) return
        setBusy(true)
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { block(app) to if (pack) catalog(app) else null }
            }
            setBusy(false)
            result.onSuccess { (id, packs) ->
                if (packs != null) {
                    updateCatalog(packs)
                    personal = true
                    returnToRoles(mine.find { it.key == id })
                } else {
                    parentFragmentManager.setFragmentResult("homeRoleCreated", Bundle().apply { putString("instance", id) })
                    dismissAllowingStateLoss()
                }
            }.onFailure { error(it) }
        }
    }

    private fun setBusy(on: Boolean) {
        busy = on
        isCancelable = !on
        name.isEnabled = !on
        short.isEnabled = !on
        label(R.id.create_cancel).isEnabled = !on
        confirm.isEnabled = !on && selected != null
        confirm.text = if (on) "处理中…" else if (adding) "创建并选用" else "创建角色"
    }

    private fun error(e: Throwable) {
        label(R.id.create_error).apply {
            text = e.message ?: "无法读取素材包"
            visibility = View.VISIBLE
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("adding", adding)
        out.putBoolean("personal", personal)
        out.putString("selected", selected?.key)
        out.putString("previous", previous?.key)
        out.putString("draft", draftName)
    }

    override fun onDestroyView() {
        grid.adapter = null
        super.onDestroyView()
    }

    private inner class Tile(view: View) : RecyclerView.ViewHolder(view) {
        val art = view.requireViewById<ImageView>(R.id.source_art)
        val preview = PagePreview(requireActivity() as AppCompatActivity, art, allowPat = false, showLook = true)
        var load: Job? = null
        fun clear() {
            load?.cancel()
            preview.clear()
        }
        fun highlight(active: Boolean) {
            itemView.isSelected = active
            itemView.requireViewById<View>(R.id.source_check).visibility = if (active) View.VISIBLE else View.GONE
        }
    }

    private inner class Cards(val items: List<Source>) : RecyclerView.Adapter<Tile>() {
        override fun getItemCount() = items.size + 1
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Tile(LayoutInflater.from(parent.context).inflate(R.layout.item_create_role, parent, false))
        override fun onViewRecycled(holder: Tile) = holder.clear()
        override fun onBindViewHolder(holder: Tile, position: Int, payloads: MutableList<Any>) {
            if (payloads.isEmpty()) onBindViewHolder(holder, position)
            else holder.highlight(position > 0 && items[position-1] == selected)
        }
        override fun onBindViewHolder(holder: Tile, position: Int) {
            holder.clear()
            val item = items.getOrNull(position - 1)
            val tile = holder.itemView
            val title = item?.name ?: if (adding) "导入 ZIP" else "添加素材包"
            val note = item?.note ?: if (adding) "从手机选择" else "新建或导入"
            tile.requireViewById<TextView>(R.id.source_title).text = title
            tile.requireViewById<TextView>(R.id.source_note).text = note
            tile.requireViewById<View>(R.id.source_plus).visibility = if (item == null) View.VISIBLE else View.GONE
            tile.contentDescription = "$title，$note"
            holder.highlight(item != null && item == selected)
            if (item?.pack != null) holder.preview.bind(item.pack, item.key)
            else if (item?.preset != null) holder.load = viewLifecycleOwner.lifecycleScope.launch {
                holder.art.setImageBitmap(renderer.load(item.preset))
            }
            tile.setOnClickListener {
                if (busy) return@setOnClickListener
                when {
                    item != null -> choose(item)
                    adding -> picker.launch(RolePackImport.types)
                    else -> {
                        previous = selected
                        draftName = name.text.toString()
                        name.text.clear()
                        adding = true
                        showSources(previous?.key)
                    }
                }
            }
        }
    }
}
