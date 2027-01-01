package com.cx.cakepet

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.app.AlertDialog
import android.graphics.BitmapFactory
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/** A compact projection of material food functions. Edits use the existing function editor. */
internal object FoodFunctionCards {
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private data class Key(val source:RoleSource,val base:String,val rev:Long,val res:String,val art:String)
    private val cache = object : android.util.LruCache<Key,Bitmap>(2 shl 20) {
        override fun sizeOf(key:Key,value:Bitmap) = value.allocationByteCount
    }

    // Settings can start collapsed. Only draw a thumbnail after the row enters the viewport.
    private class Thumbnail(private val host:ComponentActivity, private val key:Key?,
                            private var load:(() -> Bitmap?)?) : ImageView(host), ViewTreeObserver.OnPreDrawListener {
        private val area=Rect()
        private var job:Job?=null
        init {
            scaleType=ScaleType.FIT_CENTER
            setImageResource(android.R.drawable.ic_menu_gallery)
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if(key!=null && load!=null)viewTreeObserver.addOnPreDrawListener(this)
        }
        override fun onPreDraw():Boolean {
            val read=load ?: return true
            if(key==null || !isShown || !getLocalVisibleRect(area))return true
            viewTreeObserver.removeOnPreDrawListener(this)
            job=host.lifecycleScope.launch {
                val result=withContext(worker) {
                    cache.get(key) ?: runCatching { read() }.getOrNull()?.also { cache.put(key,it) }
                }
                load=null
                if(result!=null && isAttachedToWindow)setImageBitmap(result)
            }
            return true
        }
        override fun onDetachedFromWindow() {
            if(viewTreeObserver.isAlive)viewTreeObserver.removeOnPreDrawListener(this)
            job?.cancel()
            job=null
            super.onDetachedFromWindow()
        }
    }

    fun render(host: ComponentActivity, list: LinearLayout, root: JSONObject?, pack: RoleDescriptor?, config: PetConfigData,
               edit: (String) -> Unit, onMenu: (String, String) -> Unit, add: () -> Unit,
               setWeight: (String, Int) -> Unit) {
        list.removeAllViews()
        fun dp(n: Int) = (host.resources.displayMetrics.density * n + 0.5f).toInt()
        fun label(value: String, size: Float, note: Boolean = false) = TextView(host).apply {
            text = value; textSize = size
            setTextColor(host.getColor(if (note) R.color.cp_note else R.color.cp_title))
        }
        val editable = pack?.source == RoleSource.FILES
        val header = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        header.addView(label("食物",14f), LinearLayout.LayoutParams(0,-2,1f))
        if (editable) header.addView(label("＋ 食物",14f).apply {
            setPadding(dp(12),dp(8),dp(12),dp(8)); setOnClickListener { add() }
        })
        list.addView(header)
        if (root == null || pack == null) return
        val foods = FoodArt.options(root,FoodLifecycle.entries(root))
        val lifecycleMode = foods.any { FoodLifecycle.isLifecycle(it.second) }
        val card = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.card_bg)
            dividerDrawable = host.getDrawable(R.drawable.item_divider); showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        list.addView(card, LinearLayout.LayoutParams(-1,-2))
        if (foods.isEmpty()) card.addView(label("暂无食物",12f,true).apply { setPadding(dp(16),dp(12),dp(16),dp(12)) })
        val app=host.applicationContext
        val rig by lazy { RigPack(app,pack.rootPath,pack.source,root) }
        val rev=RolePackEditing.revision(pack.id)
        for ((id, fn) in foods) {
            val definition=FoodArt.definition(id)
            val art=FoodArt.art(id)
            val row = SettingsRippleRow(host).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12),dp(8),dp(8),dp(8)); setOnClickListener { edit(definition) }
            }
            val actions = if (FoodLifecycle.isLifecycle(fn)) FoodLifecycle.stageOrNull(fn,FoodLifecycle.CREATED)?.optJSONArray("actions") else fn.optJSONArray("actions")
            val mode = ActionTree.leaves(actions).filter { it.optString("type") == "animation.set" }
                .flatMap { EngineRegistry.strings(it.optJSONArray("modes")) }.firstOrNull()
            val res = mode?.let { key -> root.optJSONObject("modes")?.optJSONObject(key)?.let { RigModes.frames(key, it) }?.optJSONObject(0)?.optString("res") }
            val path=res?.takeIf { it.isNotBlank() && !it.startsWith("/") && it.split('/').none { p -> p == ".." } }
            val key=path?.let { Key(pack.source,pack.rootPath,rev,it,art) }
            val image=Thumbnail(host,key) {
                when {
                    path==null -> null
                    RigModes.token(path) -> (if(art.isEmpty())rig else rig.withMeal(MealLook(art,rig))).render(path)
                    else -> {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        openPackResource(app,pack.rootPath,pack.source,path)?.use { BitmapFactory.decodeStream(it,null,bounds) }
                        var sample = 1
                        while (maxOf(bounds.outWidth,bounds.outHeight) / sample > 256) sample *= 2
                        openPackResource(app,pack.rootPath,pack.source,path)?.use {
                            BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                    }
                }
            }
            row.addView(image,LinearLayout.LayoutParams(dp(48),dp(48)).apply { rightMargin = dp(8) })
            val body = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
            body.addView(label(if(art.isBlank())fn.optString("name",id) else FoodArt.label(host,root,art),14f).apply { maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END })
            val enabled = FunctionSwitches.effective(root, fn)
            val effectCount = ActionTree.leaves(FoodLifecycle.stageOrNull(fn,FoodLifecycle.EATEN)?.optJSONArray("actions")).size
            body.addView(label(if (!enabled) "已禁用" else if (FoodLifecycle.isLifecycle(fn)) "被吃时 · $effectCount 项行为" else "食物功能",11f,true))
            row.addView(body,LinearLayout.LayoutParams(0,-2,1f))
            if (lifecycleMode) row.addView(label("权重 "+FoodLifecycle.weight(config,pack.id,id),11f,true).apply {
                setPadding(dp(7),dp(10),dp(7),dp(10))
                setOnClickListener {
                    val input = EditText(host).apply {
                        inputType = android.text.InputType.TYPE_CLASS_NUMBER
                        setText(FoodLifecycle.weight(config,pack.id,id).toString()); selectAll()
                    }
                    val dialog = AlertDialog.Builder(host).setTitle("刷新权重")
                        .setMessage("0 不自动刷新；权重越大，出现得越频繁。")
                        .setView(input).setNegativeButton("取消",null).setPositiveButton("保存",null).create()
                    dialog.setOnShowListener {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            val value = input.text.toString().toIntOrNull()
                            if (value == null || value !in 0..100) input.error = "请输入 0～100"
                            else { setWeight(id,value); dialog.dismiss() }
                        }
                    }
                    dialog.show()
                }
            })
            if (editable) row.addView(label("⋮",23f).apply {
                gravity = Gravity.CENTER; contentDescription = "食物更多操作"
                setOnClickListener { anchor ->
                    android.widget.PopupMenu(host,anchor).apply {
                        val commands = listOf("edit" to "编辑", "copy" to "复制", "delete" to "删除", "toggle" to if (FunctionSwitches.ownEnabled(fn)) "禁用" else "启用")
                        commands.forEachIndexed { index, command -> this.menu.add(0,index+1,index,command.second) }
                        setOnMenuItemClickListener { item -> commands.getOrNull(item.itemId-1)?.let { onMenu(definition,it.first) }; true }
                        show()
                    }
                }
            },LinearLayout.LayoutParams(dp(36),dp(44)))
            card.addView(row,LinearLayout.LayoutParams(-1,-2))
        }
    }
}
