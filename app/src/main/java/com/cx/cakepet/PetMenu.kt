package com.cx.cakepet

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Switch

/**
 * 长按宠物弹出的菜单：以 TYPE_APPLICATION_OVERLAY 浮窗承载，
 * 悬浮在其它应用之上（不进入 app task、不抢前台），仅“设置”项才进入 app。
 * 圆角背景见 R.drawable.menu_bg。
 */
class PetMenu(
    private val service: PetService,
    private val petView: PetView,
    internal val roleId: String
) {
    private fun chooseFood(anchor: View) {
        val choices = service.foodChoices(roleId)
        if (choices.size <= 1) {
            service.feedNow(roleId, choices.firstOrNull()?.first)
            dismiss()
            return
        }
        android.widget.PopupMenu(anchor.context, anchor).apply {
            choices.forEachIndexed { index, choice -> menu.add(0, index + 1, index, choice.second) }
            setOnMenuItemClickListener { item ->
                choices.getOrNull(item.itemId - 1)?.let { service.feedNow(roleId, it.first) }
                dismiss()
                true
            }
            show()
        }
    }

    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: FrameLayout? = null
    private var menuView: View? = null
    private var actionsView: View? = null
    private var interactView: View? = null
    private var freezeMoreView: View? = null
    private var feedMoreView: View? = null
    private var exitConfirmView: View? = null

    private val params: WindowManager.LayoutParams
        get() = WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            format = PixelFormat.TRANSLUCENT
            // 可点击但点击外部穿透到下层，并监听 outside 关闭
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            width = minOf(service.getScreenBounds().width(), service.resources.getDimensionPixelSize(R.dimen.cp_sheet_max_width))
            height = WindowManager.LayoutParams.WRAP_CONTENT
        }

    fun show() {
        if (root != null) return
        val ctx = service.menuContext()
        // 长按打开浮窗时记录当前宠物的显示信息（位置/当前自动帧/脚朝向）：定格用这份快照，
        // 而非再次让用户选择；之后活体继续动也不影响已定格图层。
        val snap = petView.captureFreeze()
        root = FrameLayout(ctx).apply {
            // 顶部圆角卡片背景 + 点击外部关闭
            setBackgroundResource(R.drawable.menu_bg)
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_OUTSIDE) {
                    dismiss()
                    true
                } else false
            }
        }
        menuView = buildMenu(ctx, snap)
        actionsView = buildActions(ctx).also { it.visibility = View.GONE }
        interactView = buildInteract(ctx).also { it.visibility = View.GONE }
        freezeMoreView = buildFreezeMore(ctx, snap).also { it.visibility = View.GONE }
        feedMoreView = buildFeedMore(ctx).also { it.visibility = View.GONE }
        exitConfirmView = buildExitConfirm(ctx).also { it.visibility = View.GONE }
        root!!.addView(menuView)
        root!!.addView(actionsView)
        root!!.addView(interactView)
        root!!.addView(freezeMoreView)
        root!!.addView(feedMoreView)
        root!!.addView(exitConfirmView)

        // 窄屏贴底，宽屏限制菜单宽度。
        val lp = params
        lp.x = 0
        lp.y = 0
        wm.addView(root, lp)
    }

    fun dismiss() {
        if (root != null) {
            try { wm.removeView(root) } catch (_: Exception) {}
            root = null
            menuView = null
            actionsView = null
            interactView = null
            freezeMoreView = null
            feedMoreView = null
            exitConfirmView = null
        }
    }

    private fun bindSwitch(v: View, id: Int, initial: Boolean, change: (Boolean) -> Unit): Switch {
        return v.requireViewById<Switch>(id).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, on ->
                change(on)
            }
        }
    }

    // 同一设置可能出现在两个子页面，同步显示时只写入配置一次。
    private fun bindSharedSwitch(v: View, id: Int, initial: Boolean, change: (Boolean) -> Unit) {
        bindSwitch(v, id, initial) { on ->
            if (!syncing) {
                syncing = true
                try {
                    for (page in listOf(interactView, freezeMoreView, feedMoreView)) {
                        page?.findViewById<Switch>(id)?.isChecked = on
                    }
                } finally {
                    syncing = false
                }
                change(on)
            }
        }
    }

    private var syncing = false

    private fun bindFreezeDrag(v: View) =
        bindSharedSwitch(v, R.id.sw_freezeinteract, service.currentConfig(roleId).freezeDraggable) { on ->
            service.updateConfig(roleId) { copy(freezeDraggable = on) }
        }

    private fun bindFoodRefresh(v: View) =
        bindSharedSwitch(v, R.id.sw_feedrefresh, service.currentConfig(roleId).feedingEnabled) { on ->
            service.updateConfig(roleId) { copy(feedingEnabled = on) }
        }

    private fun bindSnapshot(v: View, snap: PetView.FreezeSnapshot?) {
        v.requireViewById<View>(R.id.freeze_snap).apply {
            isEnabled = snap != null
            alpha = if (isEnabled) 1f else .48f
            setOnClickListener {
                snap?.let { service.addFreezeLayer(roleId, it) }
                dismiss()
            }
        }
    }

    private fun buildMenu(ctx: Context, snap: PetView.FreezeSnapshot?): View {
        val v = LayoutInflater.from(ctx).inflate(R.layout.sheet_menu, null)
        v.requireViewById<android.widget.TextView>(R.id.sheet_pet_name).text = RoleStore.resolveShortName(service, roleId)
        v.requireViewById<View>(R.id.menu_close).setOnClickListener { dismiss() }
        v.requireViewById<View>(R.id.feed_now).setOnClickListener { chooseFood(it) }
        bindSnapshot(v, snap)
        val cfg = service.currentConfig(roleId)
        bindSwitch(v, R.id.sw_clickthrough, cfg.clickThrough) { on ->
            service.updateConfig(roleId) { copy(clickThrough = on) }
        }
        val tilt = bindSwitch(v, R.id.sw_tilt, cfg.tiltGravity) { on ->
            service.updateConfig(roleId) { copy(tiltGravity = on) }
        }
        fun showTilt(enabled: Boolean) {
            tilt.isEnabled = enabled
            tilt.alpha = if (enabled) 1f else .55f
        }
        showTilt(cfg.gravityEnabled)
        bindSwitch(v, R.id.sw_gravity, cfg.gravityEnabled) { on ->
            showTilt(on)
            service.updateConfig(roleId) { copy(gravityEnabled = on) }
        }
        bindSwitch(v, R.id.sw_forage_quick, cfg.autoForage) { on ->
            service.updateConfig(roleId) { copy(autoForage = on) }
        }.isEnabled = cfg.moveEnabled
        // Menu and double tap request the same environment-specific function.
        v.findViewById<View>(R.id.menu_pat).setOnClickListener {
            petView.triggerPatHead()
            dismiss()
        }
        // 分身与道具管理
        v.findViewById<View>(R.id.menu_interact).setOnClickListener {
            menuView?.visibility = View.GONE
            interactView?.visibility = View.VISIBLE
        }
        v.findViewById<View>(R.id.menu_actions).setOnClickListener {
            menuView?.visibility = View.GONE
            actionsView?.visibility = View.VISIBLE
        }
        v.findViewById<View>(R.id.menu_settings).setOnClickListener {
            dismiss()
            val intent = Intent(service, SettingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(PetService.EXTRA_ROLE_ID, roleId)
            }
            service.startActivity(intent)
        }
        // Match the home card: returnHome repositions the summoned role,
        // whereas recall actually removes this role's floating windows/runtime.
        v.findViewById<View>(R.id.menu_return_home).setOnClickListener {
            dismiss()
            service.returnHome(roleId)
        }
        v.findViewById<View>(R.id.menu_recall).setOnClickListener {
            dismiss()
            service.recall(roleId)
        }
        v.findViewById<View>(R.id.menu_exit).setOnClickListener {
            // 不再直接退出：进入退出确认子页，由用户二次确认
            menuView?.visibility = View.GONE
            exitConfirmView?.visibility = View.VISIBLE
        }
        return v
    }

    /**
     * 动作子页面：由本角色 functions.menu.pool 驱动。
     * 项数与内容随角色而异（差异化：如芝麻酥动作齐全、蜂蜜猫较少）；
     * 动作 Key 即显示名称，不使用冗余 label 字段。
     * 每项点击直接播放该模式（常驻类走 setMode，一次性类走 playOnce，由 PetService 判定）。
     */
    private fun buildActions(ctx: Context): View {
        val v = LayoutInflater.from(ctx).inflate(R.layout.sheet_actions, null)
        v.findViewById<View>(R.id.act_back).setOnClickListener {
            actionsView?.visibility = View.GONE
            menuView?.visibility = View.VISIBLE
        }
        val container = v.findViewById<LinearLayout>(R.id.act_container)
        val pack = service.spritePackForRole(roleId)
        val items: List<Pair<String?, String>> = pack.functionConfig?.let(FunctionAvailability::menuActions)
            ?: pack.functions[listOf("menu", "pool")].orEmpty().map { null to it }
        if (items.isEmpty()) {
            container.addView(android.widget.TextView(ctx).apply {
                text = "此角色还没有配置菜单动作"
                setTextColor(ctx.getColor(R.color.cp_sub))
                gravity = Gravity.CENTER
                minimumHeight = resources.getDimensionPixelSize(R.dimen.cp_action_height)
            })
            return v
        }

        // 每行三列，逐行构建；末行不足三列时用等宽占位补齐，保证网格整齐
        val COLS = if (ctx.resources.configuration.fontScale > 1.2f) 2 else 3
        var row: LinearLayout? = null
        for (i in items.indices) {
            if (i % COLS == 0) {
                row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = 4; bottomMargin = 4 }
                }
                container.addView(row)
            }
            val (functionId, mode) = items[i]
            val cell = LayoutInflater.from(ctx)
                .inflate(R.layout.item_menu_action, row, false) as android.widget.TextView
            cell.text = mode
            cell.setOnClickListener {
                service.performMenuMode(roleId, mode, petView, functionId)
                dismiss()
            }
            row?.addView(cell)
        }
        // 末行补占位（不可点击、无背景），保持三列等宽
        val tail = items.size % COLS
        if (tail > 0) {
            repeat(COLS - tail) {
                val spacer = View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                }
                row?.addView(spacer)
            }
        }
        return v
    }

    private fun buildInteract(ctx: Context): View {
        val v = LayoutInflater.from(ctx).inflate(R.layout.sheet_interact, null)
        bindFreezeDrag(v)
        bindFoodRefresh(v)
        v.findViewById<View>(R.id.act_back).setOnClickListener {
            interactView?.visibility = View.GONE
            menuView?.visibility = View.VISIBLE
        }
        v.findViewById<View>(R.id.freeze_more).setOnClickListener {
            interactView?.visibility = View.GONE
            freezeMoreView?.visibility = View.VISIBLE
        }
        v.findViewById<View>(R.id.reset_size).setOnClickListener {
            service.resetPetScaleToDefault(roleId)
            dismiss()
        }
        v.findViewById<View>(R.id.feed_more).setOnClickListener {
            interactView?.visibility = View.GONE
            feedMoreView?.visibility = View.VISIBLE
        }
        // 分身 归零 / -1 / +1：修改酥的数量（petCount），逻辑与调试页一致，范围 1..20；
        // 到达上下界时不再变化，并用系统 Toast 提示（「酥」）。
        // 注：点击后立即关闭浮窗，否则 Toast 会被浮窗遮住看不到。
        val PET_COUNT_MIN = 1
        val PET_COUNT_MAX = 20
        fun toast(msg: String) =
            android.widget.Toast.makeText(service, msg, android.widget.Toast.LENGTH_SHORT).show()
        // 简称随角色独立：取当前菜单所属实例的 shortName（缺省“酥”）。
        val s = RoleStore.resolveShortName(service, roleId)
        v.findViewById<View>(R.id.pet_zero).setOnClickListener {
            service.updateConfig(roleId) { copy(petCount = PET_COUNT_MIN) }
            dismiss()
            toast("「$s」已归零")
        }
        v.findViewById<View>(R.id.pet_minus).setOnClickListener {
            val cur = service.currentConfig(roleId).petCount
            if (cur <= PET_COUNT_MIN) { dismiss(); toast("「$s」不能再少了"); return@setOnClickListener }
            service.updateConfig(roleId) { copy(petCount = cur - 1) }
            dismiss()
            toast("「$s」数量：" + (cur - 1))
        }
        v.findViewById<View>(R.id.pet_plus).setOnClickListener {
            val cur = service.currentConfig(roleId).petCount
            if (cur >= PET_COUNT_MAX) { dismiss(); toast("「$s」不能再多了"); return@setOnClickListener }
            service.updateConfig(roleId) { copy(petCount = cur + 1) }
            dismiss()
            toast("「$s」数量：" + (cur + 1))
        }
        return v
    }

    /**
     * 定格-更多子页面：定格-咔嚓（用长按快照定格并退出）、定格-归位（全部定格重置到屏幕中心）、
     * 定格-清空（清除所有定格）、定格-交互开关、设置（打开主设置）。
     */
    private fun buildFreezeMore(ctx: Context, snap: PetView.FreezeSnapshot?): View {
        val v = LayoutInflater.from(ctx).inflate(R.layout.sheet_freeze_more, null)
        bindFreezeDrag(v)
        bindSnapshot(v, snap)
        v.findViewById<View>(R.id.fm_back).setOnClickListener {
            freezeMoreView?.visibility = View.GONE
            interactView?.visibility = View.VISIBLE
        }
        v.findViewById<View>(R.id.freeze_reset).setOnClickListener {
            service.resetAllFreezeToCenter(roleId)
            dismiss()
        }
        v.findViewById<View>(R.id.freeze_clear).setOnClickListener {
            service.clearAllFreeze(roleId)
            dismiss()
        }
        v.findViewById<View>(R.id.fm_settings).setOnClickListener {
            dismiss()
            val intent = Intent(service, SettingsActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); putExtra(PetService.EXTRA_ROLE_ID, roleId) }
            service.startActivity(intent)
        }
        return v
    }

    /**
     * 投食-更多子页面：投食（立即刷出一条支鱼）、投食-归位（全部鱼重置到屏幕中心）、
     * 投食-清空（清除所有鱼）、投食-刷新开关（投食随机掉落）、投食-设置（打开投食设置页）。
     */
    private fun buildFeedMore(ctx: Context): View {
        val v = LayoutInflater.from(ctx).inflate(R.layout.sheet_feed_more, null)
        bindFoodRefresh(v)
        v.findViewById<View>(R.id.fdm_back).setOnClickListener {
            feedMoreView?.visibility = View.GONE
            interactView?.visibility = View.VISIBLE
        }
        v.findViewById<View>(R.id.feed_now).setOnClickListener { anchor -> chooseFood(anchor) }
        v.findViewById<View>(R.id.feed_reset).setOnClickListener {
            service.resetAllFishToCenter(roleId)
            dismiss()
        }
        v.findViewById<View>(R.id.feed_clear).setOnClickListener {
            service.clearAllFish(roleId)
            dismiss()
        }
        v.findViewById<View>(R.id.fdm_settings).setOnClickListener {
            dismiss()
            val intent = Intent(service, FeedingSettingsActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); putExtra(PetService.EXTRA_ROLE_ID, roleId) }
            service.startActivity(intent)
        }
        return v
    }

    /**
     * 退出确认子页面：返回/取消回到主菜单；点“退出”才真正执行退出动作。
     */
    private fun buildExitConfirm(ctx: Context): View {
        val v = LayoutInflater.from(ctx).inflate(R.layout.sheet_exit_confirm, null)
        // 返回 / 取消：回到主菜单
        val backToMenu: () -> Unit = {
            exitConfirmView?.visibility = View.GONE
            menuView?.visibility = View.VISIBLE
        }
        v.findViewById<View>(R.id.exit_back).setOnClickListener { backToMenu() }
        v.findViewById<View>(R.id.exit_cancel).setOnClickListener { backToMenu() }
        v.findViewById<View>(R.id.exit_confirm).setOnClickListener {
            // 真正退出：关闭浮窗并执行退出动作
            dismiss()
            service.performAction(MenuActivity.ACTION_EXIT, petView)
        }
        return v
    }
}

// 长按菜单是 TYPE_APPLICATION_OVERLAY 浮窗，使用 Service 上下文 inflate；而 AppCompat 的
// setDefaultNightMode 只“伪装”Activity 自身的 resources，不会同步到 Service 的全局
// resources，因此必须手动用覆盖 Configuration 的方式把 night 状态（系统夜间 + 用户强制开关）
// 应用到 inflate 用的 Context，否则浮窗不会跟随夜间模式（尤其是“强制”开关）。
internal fun PetService.menuContext(): Context {
    val base = this
    val night = when (androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode()) {
        androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES -> true
        androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO -> false
        else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
    val cw = ContextThemeWrapper(base, R.style.Theme_CakePet)
    val config = Configuration(base.resources.configuration)
    config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
        if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    cw.applyOverrideConfiguration(config)
    return cw
}
