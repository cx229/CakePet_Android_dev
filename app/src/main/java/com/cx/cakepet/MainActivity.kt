package com.cx.cakepet

import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import androidx.recyclerview.widget.DiffUtil
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.activity.result.contract.ActivityResultContracts
import com.cx.cakepet.databinding.ActivityMainBinding
import com.cx.cakepet.AppVersion

/**
 * 入口 Activity：浮窗权限引导 + 多角色卡片（召唤 / 归位 / 召回 / 设置）。
 * 对应 PC 端无（PC 直接运行），安卓必须做 SYSTEM_ALERT_WINDOW 引导。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var initialRoleCheckFinished = false

    private val overlayLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshCards() }

    /** 读取 PetService 持久化的退出意图，避免进程重启后误把已退出的宠物复活。 */
    private fun wasExited(): Boolean {
        val prefs = getSharedPreferences("cakepet_exit", MODE_PRIVATE)
        return prefs.getBoolean("exiting", false)
    }

    /** 用户明确启动宠物时，清除先前的退出意图。 */
    private fun clearExited() {
        getSharedPreferences("cakepet_exit", MODE_PRIVATE)
            .edit().putBoolean("exiting", false).apply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // 与设置页一致：按真实状态栏高度设置占位条，使顶栏与状态栏连成整体（三点按钮不再压在状态栏上）。
        binding.statusBarSpacer.layoutParams.height = getStatusBarHeight()
        binding.statusBarSpacer.requestLayout()
        binding.homeVersion.text = AppVersion.name
        setupHomeRecycler()
        setupMainMenu()
        initializeHome()
    }

    private fun initializeHome() {
        binding.btnAddRole.isEnabled = false
        binding.btnMenu.isEnabled = false
        val appContext = applicationContext
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    RoleStore.ensureInitialRole(appContext)
                    null
                } catch (error: Exception) {
                    android.util.Log.e("MainActivity", "Unable to create the initial role", error)
                    error
                }
            }
            initialRoleCheckFinished = true
            binding.btnAddRole.isEnabled = true
            binding.btnMenu.isEnabled = true
            buildRoleCards()
            if (error != null) {
                Toast.makeText(this@MainActivity, "「${RoleRegistry.DEFAULT.displayName}」初始化失败，请重新打开应用后重试", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** 首页右上角“更多”入口：复用设置页右上角浮窗逻辑（PopupMenuHelper）。 */
    private fun setupMainMenu() {
        val mainMenu = PopupMenuHelper(
            anchor = binding.btnMenu,
            popupLayoutRes = R.layout.popup_main_menu,
            items = mapOf(
                R.id.item_role_import to {
                    // 进入角色素材管理页（模板清单 + 从存储导入 + 删除等）。
                    startActivity(Intent(this, RoleManageActivity::class.java))
                },
                R.id.item_user_habits to {
                    startActivity(Intent(this, UserHabitsActivity::class.java))
                },
                R.id.item_global_settings to {
                    startActivity(Intent(this, GlobalSettingsActivity::class.java))
                },
                R.id.item_reset_software to { confirmResetSoftware() },
                R.id.item_about to {
                    // 关于页：版本/作者/角色/感谢 + 隐私协议入口（全局页，不绑定角色）
                    startActivity(Intent(this, AboutActivity::class.java))
                }
            )
        )
        binding.homeSettings.setOnClickListener {
            startActivity(Intent(this, GlobalSettingsActivity::class.java))
        }
        binding.btnMenu.setOnClickListener { mainMenu.show() }
    }

    override fun onResume() {
        super.onResume()
        // 注册角色在屏状态变化回调：服务异步召唤/召回后即时刷新卡片（无需重新进页面）。
        PetService.onActiveRolesChanged = {
            runOnUiThread { if (::binding.isInitialized && !isFinishing && !isDestroyed) refreshCards() }
        }
        if (initialRoleCheckFinished) buildRoleCards()
    }

    override fun onPause() {
        // 取消注册，避免泄漏/对已销毁页面回调。
        PetService.onActiveRolesChanged = null
        homeLoad?.cancel()
        super.onPause()
    }

    /** 初始化首页角色列表（RecyclerView + ItemTouchHelper，与角色管理页同构）。 */
    private fun setupHomeRecycler() {
        supportFragmentManager.setFragmentResultListener("homeRoleCreated", this) { _, result ->
            buildRoleCards(result.getString("instance"))
        }
        binding.btnAddRole.setOnClickListener {
            val manager = supportFragmentManager
            if (!manager.isStateSaved && manager.findFragmentByTag("createRole") == null)
                CreateRoleDialog().showNow(manager, "createRole")
        }
        binding.roleList.layoutManager = LinearLayoutManager(this)
        homeAdapter = HomeAdapter()
        binding.roleList.adapter = homeAdapter
        // 与管理页一致的「长按拖动」重排：ItemTouchHelper 自动在长按卡片时发起拖拽。
        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                // 列表内只有角色卡片，position 即数据索引（「+」是布局中列表外的独立按钮）。
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from < 0 || to < 0 || from !in homeRoles.indices || to !in homeRoles.indices) return false
                homeAdapter.move(from, to)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}

            // 拖拽结束（手指抬起）时落定顺序：与角色管理页一致，仅在松手时持久化一次。
            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                homeAdapter.persist()
            }
        })
        touchHelper.attachToRecyclerView(binding.roleList)
    }

    /** 为每个首页实例构建一张卡片（实例绑定素材模板，但配置按 instanceId 完全独立）。 */
    private var homeLoad: kotlinx.coroutines.Job? = null
    private fun buildRoleCards(created: String? = null) {
        homeLoad?.cancel()
        homeLoad = lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { RoleStore.homeRolesFlow(applicationContext).first() }
            homeAdapter.submit(list)
            refreshCards()
            if (created != null) {
                val index = list.indexOfFirst { it.instanceId == created }
                if (index >= 0) binding.roleList.scrollToPosition(index)
            }
        }
    }

    private fun bindPresentation(holder: HomeAdapter.VH, inst: HomeRoleInstance) {
        val role = RoleRegistry.byId(inst.templateId)
        val service = PetService.instance
        val active = service?.isRoleActive(inst.instanceId) == true
        val hidden = service?.isRoleHidden(inst.instanceId) == true
        val state = when {
            hidden -> "已隐藏"
            active -> "已召唤"
            else -> "未召唤"
        }
        val authors = role?.authors.orEmpty()
        val credit = if (authors.isEmpty()) "未知作者" else "by " + authors.joinToString(", ")
        holder.name?.text = inst.displayName.takeIf { it.isNotBlank() } ?: role?.displayName ?: "未知角色"
        holder.credit?.text = credit
        val tint = when {
            hidden -> R.drawable.cp_apricot
            active -> R.drawable.cp_mint
            else -> R.drawable.cp_sky
        }
        holder.thumb?.setBackgroundResource(tint)
        holder.status?.apply {
            text = state
            setBackgroundResource(tint)
            setTextColor(context.getColor(when {
                hidden -> R.color.cp_apricot_ink
                active -> R.color.cp_mint_ink
                else -> R.color.cp_sky_ink
            }))
        }
        holder.summon?.apply {
            val secondary = active && !hidden
            text = when {
                hidden -> "显示"
                active -> "归位"
                else -> "召唤"
            }
            setTextColor(context.getColor(if (secondary) R.color.cp_accent else R.color.cp_btn_primary_text))
            backgroundTintList = context.getColorStateList(if (secondary) R.color.cp_soft else R.color.cp_btn_primary_bg)
        }
        holder.recall?.visibility = if (active && !hidden) View.VISIBLE else View.GONE
        val away = active && PersonalizationPrefs.homePreviewMode(this) == PersonalizationPrefs.DYNAMIC
        holder.preview?.bind(role, inst.instanceId, summoned = away)
    }

    private fun refreshCards() {
        val service = PetService.instance
        val shown = homeRoles.count { service != null && service.isRoleActive(it.instanceId) && !service.isRoleHidden(it.instanceId) }
        binding.homeSummary.text = if (homeRoles.isEmpty()) "添加你的第一个角色" else "共 ${homeRoles.size} 个  ·  $shown 个在桌面"
        val list = binding.roleList
        for (i in 0 until list.childCount) {
            val holder = list.getChildViewHolder(list.getChildAt(i)) as? HomeAdapter.VH ?: continue
            val inst = homeRoles.getOrNull(holder.bindingAdapterPosition) ?: continue
            if (holder.instId == inst.instanceId) bindPresentation(holder, inst)
        }
    }

    /** 首页角色列表适配器：与管理页一致，含动态预览（PreviewPlayer）与长按拖动重排。
     *  列表内【只有角色卡片】：「+」按钮是布局中位于列表之外的独立按钮（与角色素材管理页
     *  的「＋导入素材包」同级做法），不占 adapter position，故 position 即数据索引。 */
    inner class HomeAdapter : RecyclerView.Adapter<HomeAdapter.VH>() {

        override fun getItemCount(): Int = homeRoles.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_role_card, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val inst = homeRoles[position]
            holder.instId = inst.instanceId
            if (holder.itemView.isAttachedToWindow) bindPresentation(holder, inst)
            val iid = inst.instanceId
            holder.itemView.setOnClickListener { openHomeRole(inst) }
            holder.summon?.setOnClickListener { onSummon(iid) }
            holder.settings?.setOnClickListener { onSettings(iid) }
            holder.recall?.setOnClickListener { onRecall(iid) }
        }

        override fun onViewAttachedToWindow(holder: VH) {
            homeRoles.getOrNull(holder.bindingAdapterPosition)?.let { bindPresentation(holder, it) }
        }

        override fun onViewRecycled(holder: VH) {
            holder.preview?.clear()
            holder.instId = ""
        }

        fun submit(list: List<HomeRoleInstance>) {
            if (list == homeRoles) return
            val changes = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = homeRoles.size
                override fun getNewListSize() = list.size
                override fun areItemsTheSame(old: Int, new: Int) =
                    homeRoles[old].instanceId == list[new].instanceId
                override fun areContentsTheSame(old: Int, new: Int) = homeRoles[old] == list[new]
            })
            homeRoles.clear()
            homeRoles.addAll(list)
            changes.dispatchUpdatesTo(this)
        }

        /** 拖拽重排：仅角色卡片区间（列表内无「+」卡片，position 即数据索引）。 */
        fun move(from: Int, to: Int) {
            if (from == to) return
            homeLoad?.cancel()
            val it = homeRoles.removeAt(from)
            homeRoles.add(to, it)
            notifyItemMoved(from, to)
        }

        /** 顺序变化后持久化（与管理页 RoleStore.setHomeRoles 一致）。 */
        fun persist() {
            RoleStore.setHomeRoles(this@MainActivity, homeRoles.toList())
            // 顺序变化后同步（reapplyZOrder 现仅重置辅助浮层置顶，不影响宠物窗堆叠）。
            PetService.instance?.reapplyZOrder()
        }

        inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            var instId: String = ""
            // 角色卡片布局才有这些视图；末尾「+」footer 卡片布局无这些 id，故可空。
            val thumb: ImageView? = itemView.findViewById(R.id.role_thumb)
            internal val preview = thumb?.let { PagePreview(this@MainActivity, it, allowPat = false) }
            val name: TextView? = itemView.findViewById(R.id.role_name)
            val credit: TextView? = itemView.findViewById(R.id.role_credit)
            val status: TextView? = itemView.findViewById(R.id.role_status)
            val summon: Button? = itemView.findViewById(R.id.btn_summon)
            val settings: View? = itemView.findViewById(R.id.btn_settings)
            val recall: Button? = itemView.findViewById(R.id.btn_recall)
        }
    }

    private fun onSummon(instanceId: String) {
        val service = PetService.instance
        if (service?.isRoleHidden(instanceId) == true) {
            service.showRole(instanceId)
            return
        }
        if (!MaterialFunctionSupport.hasDisplay(this, instanceId)) {
            RolePackEditing.showMissingDisplay(this, instanceId)
            return
        }
        if (!hasOverlayPermission()) {
            showConfirmDialog(
                title = "开启悬浮窗权限",
                bodyHtml = "CakePet 需要悬浮窗权限，才能将桌宠显示在其他应用上方。",
                subText = "点击「前往授权」后会跳转至系统设置页面。你可以自行决定是否授权。",
                positiveText = "前往授权"
            ) {
                if (!hasOverlayPermission()) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    overlayLauncher.launch(intent)
                }
            }
            return
        }
        clearExited()
        if (PetService.instance != null) {
            PetService.instance?.summonRole(instanceId)
        } else {
            startForegroundService(Intent(this, PetService::class.java).apply {
                putExtra(PetService.EXTRA_ROLE_ID, instanceId)
            })
        }
        refreshCards()
    }

    /** 召回（退场）：撤窗、停循环，回到未召唤；不卸载、不丢配置。 */
    private fun onRecall(instanceId: String) {
        PetService.instance?.recall(instanceId)
        refreshCards()
    }

    /** 设置：打开对应实例的专属设置页（role_id 透传 instanceId，写入 pet_config_<instanceId> / pet_bounds_<instanceId>）。 */
    private var openingCard = false
    private fun openHomeRole(inst: HomeRoleInstance) {
        if (openingCard) return
        openingCard = true
        lifecycleScope.launch {
            try {
                val role = RoleRegistry.byId(inst.templateId)
                val hasRig = role != null && withContext(Dispatchers.IO) {
                    runCatching {
                        val doc = requireNotNull(openPackResource(applicationContext, role.rootPath,
                            role.source, "modes.jsonc")).bufferedReader().use { parseJsonc(it.readText()) }
                        val modes = doc.getJSONObject("modes")
                        doc.optJSONObject("appearance")?.optBoolean("skeletonEnabled", true) != false &&
                            modes.keys().asSequence().any { key ->
                                modes.optJSONObject(key)?.let(RigModes::skeletal) == true
                            }
                    }.getOrDefault(false)
                }
                if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(
                        androidx.lifecycle.Lifecycle.State.RESUMED)) return@launch
                if (hasRig) startActivity(Intent(this@MainActivity, RolePackEditorActivity::class.java)
                    .putExtra("role_id", inst.templateId)
                    .putExtra("source_instance_id", inst.instanceId)
                    .putExtra("initial_appearance", true))
                else onSettings(inst.instanceId)
            } finally { openingCard = false }
        }
    }

    private fun onSettings(instanceId: String) {
        startActivity(Intent(this, SettingsActivity::class.java).apply {
            putExtra("role_id", instanceId)
        })
    }

    /** 首页角色实例列表（Adapter 直接复用，便于拖拽重排）。 */
    private val homeRoles = mutableListOf<HomeRoleInstance>()
    private lateinit var homeAdapter: HomeAdapter

    private fun hasOverlayPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else true
    }

    /** 重置软件：二次确认弹窗（样式与“重置角色所有设置”一致）。 */
    private fun confirmResetSoftware() {
        showConfirmDialog(
            title = "重置软件",
            bodyHtml = "将删除素材包、角色和所有软件设置，恢复首次安装的状态。",
            subText = "此操作不可撤销；系统权限不会改变。",
            positiveText = "重置",
            titleColorRes = R.color.cp_danger
        ) { doResetSoftware() }
    }

    /** 执行重置：清素材库与顺序、删所有角色与设置、首页清单归位预装角色，并重启服务/刷新首页。 */
    private fun doResetSoftware() {
        val oldIds = runCatching { RoleStore.getHomeRoles(this).map { it.instanceId } }
            .getOrDefault(emptyList())
        // 1. 撤回在屏宠物，避免重置后残留窗口。
        PetService.instance?.let { svc ->
            oldIds.forEach { runCatching { svc.recall(it) } }
        }
        // 2. 所有角色设置【就地】回到系统默认（经活跃 DataStore 实例写回，内存与磁盘同时生效，
        //    不删活动角色的文件——删文件会让进程内单例缓存残留旧值，导致重置不生效/被旧值写回污染）；
        //    清素材库、顺序、首页清单（下次读取自动播种预装角色）。
        try {
            RoleStore.resetAllSoftwareData(this)
            PersonalizationPrefs.reset(this)
            ImportWatermark.reset(this)
            // Exit intent is runtime state, not a user setting.
            // Clear every app-owned SharedPreferences file via the live API.
            // This includes future global settings without hardcoding their names.
            val prefsDir = java.io.File(applicationInfo.dataDir, "shared_prefs")
            prefsDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".xml") }
                .forEach { file ->
                    val name = file.name.removeSuffix(".xml")
                    check(getSharedPreferences(name, MODE_PRIVATE).edit().clear().commit()) {
                        "无法重置设置：$name"
                    }
                }
            check(getSharedPreferences("cakepet_exit", MODE_PRIVATE).edit().clear().commit())
            check(getSharedPreferences("cakepet_background", MODE_PRIVATE).edit().clear().commit())
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "重置失败：${e.message}", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        // 3. Remove the now-unified player material library.
        if (!filesDir.resolve("roles").deleteRecursively()) {
            android.widget.Toast.makeText(this, "素材包目录删除失败，请重试", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        // Retired/unknown files are user data too. Keep only live DataStores,
        // whose values were already reset in place.
        filesDir.listFiles().orEmpty().filter { it.name !in setOf("datastore", "roles") }
            .forEach { file ->
                if (!file.deleteRecursively()) {
                    android.widget.Toast.makeText(this, "残留数据清理失败：${file.name}",
                        android.widget.Toast.LENGTH_LONG).show()
                    return
                }
            }
        // Temporary editing drafts and decoded import caches must not survive
        // a factory reset; the original files selected by the player are external.
        cacheDir.listFiles().orEmpty().forEach { file ->
            if (!file.deleteRecursively()) {
                android.util.Log.w("CakePetReset", "Failed to clear cache: ${file.name}")
            }
        }
        // The recreated home initializes the first-install pack after the file cleanup.
        // Remove remembered active pets: reset must not restore removed instances.
        getSharedPreferences("cakepet_background", MODE_PRIVATE).edit()
            .remove("summoned_roles").apply()
        // 5. Restart the foreground service with clean in-memory material state;
        //    带 EXTRA_NO_AUTO_SUMMON：重置后不自动召唤任何角色，屏幕上不留宠物，
        //    由用户在首页卡片自行召唤。再重建首页以刷新卡片。
        stopService(Intent(this, PetService::class.java))
        startForegroundService(
            Intent(this, PetService::class.java)
                .putExtra(PetService.EXTRA_NO_AUTO_SUMMON, true)
        )
        PersonalizationPrefs.setTheme(this, androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        if (!isChangingConfigurations) recreate()
    }

    /** 判断 PetService 是否正在运行 */
    private fun isServiceRunning(): Boolean {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        @Suppress("DEPRECATION")
        return am.getRunningServices(Int.MAX_VALUE).any { it.service.className == PetService::class.java.name }
    }

    /** 获取系统真实状态栏高度（px），失败时回退 24dp（与设置页各 Activity 实现一致）。 */
    private fun getStatusBarHeight(): Int {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId)
        else (resources.displayMetrics.density * 24f).toInt()
    }
}
