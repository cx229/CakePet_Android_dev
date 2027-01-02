package com.cx.cakepet

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/**
 * 长按支鱼浮窗弹出的菜单（样式与 FreezeMenu / PetMenu 一致）：TYPE_APPLICATION_OVERLAY 浮窗。
 * 归位、清除和投食设置均作用于该食物所属的角色。
 * 拖动给酥时鱼会直接消失（纯清除，不弹菜单），长按才弹此菜单。
 */
class FishMenu(
    private val service: PetService,
    private val layer: PetService.FishLayer
) {
    internal val roleId get() = layer.roleId
    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: FrameLayout? = null

    private val params: WindowManager.LayoutParams
        get() = WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            format = PixelFormat.TRANSLUCENT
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
        root = FrameLayout(ctx).apply {
            setBackgroundResource(R.drawable.menu_bg)
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_OUTSIDE) {
                    dismiss()
                    true
                } else false
            }
        }
        val menuView = buildMenu(ctx)
        root!!.addView(menuView)
        val lp = params
        lp.x = 0
        lp.y = 0
        wm.addView(root, lp)
    }

    fun dismiss() {
        if (root != null) {
            try { wm.removeView(root) } catch (_: Exception) {}
            root = null
        }
    }

    private fun buildMenu(ctx: Context): View {
        val v = LayoutInflater.from(ctx).inflate(R.layout.sheet_fish, null)
        v.findViewById<TextView>(R.id.sheet_food_name).text = RoleStore.resolveShortName(service, layer.roleId) + " · 食物"
        // 投食-清除：仅本鱼，然后退出浮窗
        v.findViewById<View>(R.id.fish_clear).setOnClickListener {
            service.removeFish(layer); dismiss()
        }
        // 投食-清空：清除全部鱼（仅本角色的全部支鱼），然后退出浮窗
        v.findViewById<View>(R.id.fish_clear_all).setOnClickListener {
            service.clearAllFish(layer.roleId); dismiss()
        }
        v.requireViewById<View>(R.id.fish_return).setOnClickListener {
            service.resetAllFishToCenter(layer.roleId)
            dismiss()
        }
        // 投食-刷新：投食随机掉落开关（即时生效）
        val swFr = v.findViewById<android.widget.Switch>(R.id.sw_feedrefresh)
        swFr.isChecked = service.currentConfig(layer.roleId).feedingEnabled
        v.findViewById<View>(R.id.menu_switch_feedrefresh).setOnClickListener {
            val next = !swFr.isChecked
            swFr.isChecked = next
            service.updateConfig(layer.roleId) { copy(feedingEnabled = next) }
        }
        // 投食-设置：跳转投食设置页
        v.findViewById<View>(R.id.fish_settings).setOnClickListener {
            dismiss()
            val intent = Intent(service, FeedingSettingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(PetService.EXTRA_ROLE_ID, layer.roleId)
            }
            service.startActivity(intent)
        }
        return v
    }
}
