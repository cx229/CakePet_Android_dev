package com.cx.cakepet

import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Switch
import android.widget.SeekBar
import android.widget.CheckBox
import kotlin.math.abs
import kotlin.math.roundToInt

/** One non-modal overlay, retained throughout an interaction. */
internal class EdgeMenu(private val service: PetService, private val wm: WindowManager) {
    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).roundToInt()
    private val root = FrameLayout(service)
    private val lp = LayoutParams().apply {
        type = LayoutParams.TYPE_APPLICATION_OVERLAY
        format = PixelFormat.TRANSLUCENT
        gravity = Gravity.TOP or Gravity.LEFT
        flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        title = "CakePet 侧边栏"
    }
    private var attached = false
    private var expanded = false
    private var dock = PersonalizationPrefs.edgeDock(service)
    private var bounds = Rect()
    private val handleHeight get() = minOf(dp(76), bounds.height())
    private val travel get() = bounds.height() - handleHeight
    private val controls get() = service.edgeControls
    private var pendingRaise = false
    private var gesture: DockGesture? = null
    private val rows = mutableMapOf<String, View>()
    private val tabs = listOf(R.id.edge_quick_tab, R.id.edge_roles_tab, R.id.edge_switch_tab, R.id.edge_more_tab)
    private val pages = listOf(R.id.edge_quick, R.id.edge_roles, R.id.edge_switches, R.id.edge_more)
    private var page = 0
    private fun view(id: Int) = root.requireViewById<View>(id)
    private fun label(id: Int) = root.requireViewById<TextView>(id)

    init {
        root.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                collapse()
                true
            } else false
        }
    }

    private fun safeArea(): Rect {
        val area = service.getScreenBounds()
        if (Build.VERSION.SDK_INT >= 30) {
            val inset = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            area.inset(inset.left, inset.top, inset.right, inset.bottom)
        }
        return area
    }

    fun show() {
        if (!attached) render(false) else {
            refresh()
            raise()
        }
    }

    private var panelMode = 0
    fun onThemeChanged() {
        if (!expanded || panelMode == service.menuContext().resources.configuration.uiMode) return
        val selected = page
        render(true)
        if (expanded) selectPage(selected)
    }

    fun onScreenChanged() {
        val next = safeArea()
        if (!attached || next.isEmpty || bounds == next) return
        resizeHandle = null
        gesture?.cancel()
        bounds = next
        place()
    }

    fun collapse() {
        if (attached && expanded) render(false)
    }

    fun close() {
        resizeHandle = null
        gesture?.cancel()
        root.removeCallbacks(raiseWindow)
        root.removeCallbacks(restoreNote)
        pendingRaise = false
        if (attached) runCatching { wm.removeViewImmediate(root) }
        attached = false
        expanded = false
        rows.clear()
    }

    // WindowManager can only raise this overlay by detaching it. Never do this
    // to the open panel, or to the handle underneath a finger.
    private val raiseWindow = Runnable {
        if (attached && pendingRaise && !expanded && gesture?.active != true) {
            pendingRaise = false
            runCatching { wm.removeViewImmediate(root) }.onSuccess {
                attached = false
                publish()
            }
        }
    }

    fun raise() {
        if (!attached) return
        pendingRaise = true
        root.removeCallbacks(raiseWindow)
        if (!expanded) root.post(raiseWindow)
    }

    private fun publish() {
        try {
            if (attached) wm.updateViewLayout(root, lp)
            else {
                wm.addView(root, lp)
                attached = true
            }
        } catch (e: RuntimeException) {
            Log.w("EdgeMenu", "无法显示侧边栏", e)
            close()
            service.applyEdgeControls(EdgeControls())
        }
    }

    private val heightKey: String get() {
        val tab = service.resources.getResourceEntryName(pages[page])
        return tab + if (bounds.width() > bounds.height()) "_land" else "_port"
    }
    private var resizeHandle: View? = null
    private val minHeight get() = minOf(dp(184), bounds.height())

    // Move only the grabbed edge. Use screen coordinates even while the window moves.
    private inner class ResizeGesture(private val top: Boolean) : View.OnTouchListener {
        private val slop = ViewConfiguration.get(service).scaledTouchSlop
        private var startY = 0f
        private var y = 0
        private var height = 0
        private var moved = false
        private var lastTap = -1L

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                if (gesture?.active == true || resizeHandle != null) return false
                resizeHandle = v
                startY = e.rawY
                y = lp.y
                height = lp.height
                moved = false
                return true
            }
            if (resizeHandle !== v) return false
            val delta = (e.rawY - startY).roundToInt()
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (!moved && abs(delta) > slop) {
                        moved = true
                        lastTap = -1L
                    }
                    if (moved) {
                        val bottom = y + height
                        val newTop = if (top) (y + delta).coerceIn(bounds.top, bottom - minHeight) else y
                        val newBottom = if (top) bottom else (bottom + delta).coerceIn(y + minHeight, bounds.bottom)
                        if (lp.y != newTop || lp.height != newBottom - newTop) {
                            lp.y = newTop
                            lp.height = newBottom - newTop
                            publish()
                        }
                    }
                    if (e.actionMasked == MotionEvent.ACTION_UP) {
                        resizeHandle = null
                        if (moved) {
                            PersonalizationPrefs.saveEdgeHeight(service, heightKey, lp.height.toFloat() / bounds.height())
                        } else if (lastTap >= 0 && e.eventTime - lastTap <= ViewConfiguration.getDoubleTapTimeout()) {
                            lastTap = -1L
                            v.performClick()
                        } else lastTap = e.eventTime
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    resizeHandle = null
                    lp.y = y
                    lp.height = height
                    publish()
                }
            }
            return true
        }
    }

    private fun bindResize(id: Int, top: Boolean) {
        view(id).apply {
            setOnTouchListener(ResizeGesture(top))
            setOnClickListener {
                PersonalizationPrefs.saveEdgeHeight(service, heightKey, null)
                place()
            }
        }
    }

    private var targetRoles = true
    private var targetFood = false

    private fun place() {
        lp.width = minOf(dp(if (expanded) 264 else 22), bounds.width())
        lp.height = if (!expanded) handleHeight else {
            val limit = bounds.height()
            val fraction = PersonalizationPrefs.edgeHeight(service, heightKey)
            val desired = if (fraction != null) (fraction * limit).roundToInt() else {
                val panel = root.getChildAt(0)
                panel.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                minOf(panel.measuredHeight, limit * 9 / 10)
            }
            desired.coerceIn(minHeight, limit)
        }
        lp.x = if (dock.right) bounds.right - lp.width else bounds.left
        lp.y = (bounds.top + dock.top(travel) + (handleHeight - lp.height) / 2)
            .coerceIn(bounds.top, bounds.bottom - lp.height)
        root.systemGestureExclusionRects = if (expanded) emptyList() else listOf(Rect(0, 0, lp.width, lp.height))
        publish()
    }

    private fun render(open: Boolean) {
        val area = safeArea()
        if (area.isEmpty) return
        bounds = area
        resizeHandle = null
        gesture?.cancel()
        root.removeCallbacks(restoreNote)
        expanded = open
        page = 0
        rows.clear()
        root.removeAllViews()
        lp.flags = if (open) lp.flags or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            else lp.flags and LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
        if (open) {
            val context = service.menuContext()
            panelMode = context.resources.configuration.uiMode
            LayoutInflater.from(context).inflate(R.layout.edge_menu, root, true)
            bindPanel()
        } else {
            val handle = FrameLayout(service).apply {
                contentDescription = "打开侧边栏，长按拖动换边"
                setOnClickListener { render(true) }
            }
            gesture = DockGesture(handle, true)
            val line = View(service).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(service.menuContext().getColor(if (controls == EdgeControls()) R.color.cp_sub else R.color.cp_accent))
                    setStroke(dp(1), Color.parseColor("#AAFFFFFF"))
                }
            }
            handle.addView(line, FrameLayout.LayoutParams(dp(6), dp(58), lineGravity())
                .apply { leftMargin = dp(2); rightMargin = dp(2) })
            root.addView(handle)
        }
        place()
        if (open) {
            val panel = root.getChildAt(0)
            panel.translationX = dp(if (dock.right) 16 else -16).toFloat()
            panel.alpha = 0.5f
            panel.animate().translationX(0f).alpha(1f).setDuration(120).start()
        } else if (pendingRaise) raise()
    }

    private fun lineGravity() = (if (dock.right) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL

    private inner class DockGesture(val target: View, val handle: Boolean) : View.OnTouchListener {
        private val slop = ViewConfiguration.get(service).scaledTouchSlop
        private var startX = 0f
        private var startY = 0f
        private var x = 0
        private var y = 0
        private var moved = false
        private var dragging = false
        var active = false
            private set
        private val hold = Runnable {
            if (active && !moved) {
                dragging = true
                target.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                target.alpha = 0.72f
            }
        }

        init { target.setOnTouchListener(this) }

        fun cancel() {
            active = false
            target.removeCallbacks(hold)
            target.alpha = 1f
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                if (resizeHandle != null) return false
                active = true
                dragging = false
                moved = false
                x = lp.x
                y = lp.y
                startX = e.rawX
                startY = e.rawY
                target.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            if (!active) return true
            val dx = (e.rawX - startX).roundToInt()
            val dy = (e.rawY - startY).roundToInt()
            if (!moved && maxOf(abs(dx), abs(dy)) > slop) {
                moved = true
                target.removeCallbacks(hold)
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (dragging && moved) {
                    lp.x = (x + dx).coerceIn(bounds.left, bounds.right - lp.width)
                    lp.y = (y + dy).coerceIn(bounds.top, bounds.bottom - lp.height)
                    publish()
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                    cancel()
                    place()
                }
                MotionEvent.ACTION_UP -> {
                    cancel()
                    val inward = if (dock.right) -dx else dx
                    if (dragging && moved) {
                        val right = if (lp.width == bounds.width()) e.rawX >= bounds.centerX()
                            else x + dx + lp.width / 2 >= bounds.centerX()
                        val top = if (abs(dy) <= slop) dock.top(travel)
                            else y + dy - bounds.top + (lp.height - handleHeight) / 2
                        dock = dock.moved(right, top, travel)
                        PersonalizationPrefs.saveEdgeDock(service, dock)
                        if (handle) {
                            val line = (target as FrameLayout).getChildAt(0)
                            line.layoutParams = (line.layoutParams as FrameLayout.LayoutParams).apply {
                                gravity = lineGravity()
                            }
                        }
                        place()
                    } else if (handle && !dragging && (!moved || inward > maxOf(slop, abs(dy)))) {
                        target.performClick()
                    }
                }
            }
            if (!active && pendingRaise && !expanded) raise()
            return true
        }
    }

    private fun openSettings(role: String? = null) {
        val screen = if (role == null) GlobalSettingsActivity::class.java else SettingsActivity::class.java
        val intent = Intent(service, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (role != null) intent.putExtra(PetService.EXTRA_ROLE_ID, role)
        service.startActivity(intent)
        collapse()
    }

    private fun bindPanel() {
        gesture = DockGesture(view(R.id.edge_header), false)
        bindResize(R.id.edge_resize_top, true)
        bindResize(R.id.edge_resize_bottom, false)
        view(R.id.edge_close).setOnClickListener { collapse() }
        view(R.id.edge_settings).setOnClickListener { openSettings() }
        tabs.forEachIndexed { index, id -> view(id).setOnClickListener { selectPage(index) } }
        fun action(id: Int, change: EdgeControls.() -> EdgeControls) {
            view(id).setOnClickListener { service.applyEdgeControls(controls.change()) }
        }
        action(R.id.edge_hide) { copy(hiddenRoles = service.edgeRoles().keys.toSet()) }
        action(R.id.edge_show) { copy(quiet = false, hiddenRoles = emptySet()) }
        action(R.id.edge_motion) { copy(pauseMotion = !pauseMotion) }
        action(R.id.edge_pass) { copy(passThrough = !passThrough) }
        action(R.id.edge_quiet) { copy(quiet = !quiet) }
        view(R.id.edge_plus).setOnClickListener { selectPage(3) }
        action(R.id.edge_move) { copy(pauseMotion = !pauseMotion) }
        action(R.id.edge_climb) { copy(disableClimb = !disableClimb) }
        action(R.id.edge_leap) { copy(disableLeap = !disableLeap) }
        action(R.id.edge_gravity) { copy(disableGravity = !disableGravity) }
        action(R.id.edge_role_size) { resize(targetRoles, targetFood, EdgeControls.Size.ROLE) }
        action(R.id.edge_small) { resize(targetRoles, targetFood, EdgeControls.Size.SMALL) }
        action(R.id.edge_default) { resize(targetRoles, targetFood, EdgeControls.Size.DEFAULT) }
        root.requireViewById<CheckBox>(R.id.edge_apply_role).apply {
            isChecked = targetRoles
            setOnCheckedChangeListener { _, on -> targetRoles = on; refreshAppearance() }
        }
        root.requireViewById<CheckBox>(R.id.edge_apply_food).apply {
            isChecked = targetFood
            setOnCheckedChangeListener { _, on -> targetFood = on; refreshAppearance() }
        }
        root.requireViewById<SeekBar>(R.id.edge_scale).setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                if (user) label(R.id.edge_summary).text = "${25 + value * 5}%"
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                val percent = 25 + bar.progress * 5
                val mode = if (percent == 100) EdgeControls.Size.ROLE else EdgeControls.Size.CUSTOM
                service.applyEdgeControls(controls.resize(targetRoles, targetFood, mode, percent))
                refreshAppearance()
            }
        })
        view(R.id.edge_feed).setOnClickListener { feed() }
        view(R.id.edge_clear).setOnClickListener {
            service.clearAllFish()
            feedback("已清空食物")
        }
        view(R.id.edge_home).setOnClickListener {
            service.returnAllHome()
            feedback("全部角色已归位")
        }
        view(R.id.edge_next).setOnClickListener { cycleRole(1) }
        view(R.id.edge_prev).setOnClickListener { cycleRole(-1) }
        action(R.id.edge_snap) { copy(disableSnap = !disableSnap) }
        action(R.id.edge_refresh) { copy(pauseRefresh = !pauseRefresh) }
        action(R.id.edge_forage) { copy(pauseForage = !pauseForage) }
        action(R.id.edge_thinking) { copy(hideThinking = !hideThinking) }
        selectPage(0)
    }

    private fun selectPage(index: Int) {
        val resize = page != index
        if (resize) resizeHandle = null
        page = index
        root.removeCallbacks(restoreNote)
        tabs.forEachIndexed { i, id -> view(id).isSelected = i == page }
        pages.forEachIndexed { i, id -> view(id).visibility = if (i == page) View.VISIBLE else View.GONE }
        view(R.id.edge_scroll).scrollTo(0, 0)
        refresh()
        if (resize) place()
    }

    private fun feed(id: String? = null) {
        feedback(when {
            controls.quiet -> "请先结束免打扰"
            id != null && controls.isHidden(id) -> "请先显示该角色"
            service.edgeRoles().keys.all(controls::isHidden) -> "请先显示角色"
            service.feedFromEdge(id) -> "已投放一份食物"
            else -> "食物已达上限或暂无可用食物"
        })
    }

    private val restoreNote = Runnable { refresh() }
    private fun feedback(text: String) {
        label(R.id.edge_note).text = text
        root.removeCallbacks(restoreNote)
        root.postDelayed(restoreNote, 1800)
    }

    fun refresh() {
        if (!expanded) return
        root.removeCallbacks(restoreNote)
        val roles = service.edgeRoles()
        val state = controls
        val hidden = roles.keys.count(state::isHidden)
        view(R.id.edge_note).visibility = if (page == 3) View.GONE else View.VISIBLE
        label(R.id.edge_note).text = when {
            page == 3 -> ""
            page == 2 -> when {
                state.quiet -> "免打扰中 · 仅修改所选角色设置"
                state != EdgeControls() -> "仅修改所选角色 · 临时控制优先"
                else -> "仅修改所选角色 · 自动保存"
            }
            state.quiet -> "免打扰中 · 角色、食物与定格已隐藏"
            page == 1 -> "已召唤 ${roles.size} 个"
            else -> "显示 ${roles.size - hidden}  ·  已隐藏 $hidden"
        }
        fun toggle(id: Int, active: Boolean) {
            val tile = view(id)
            tile.isSelected = active
            if (Build.VERSION.SDK_INT >= 30) tile.stateDescription = if (active) "已开启" else "已关闭"
        }
        toggle(R.id.edge_motion, !state.pauseMotion)
        toggle(R.id.edge_move, !state.pauseMotion)
        toggle(R.id.edge_climb, !state.disableClimb)
        toggle(R.id.edge_leap, !state.disableLeap)
        toggle(R.id.edge_gravity, !state.disableGravity)
        toggle(R.id.edge_pass, state.passThrough)
        toggle(R.id.edge_quiet, state.quiet)
        toggle(R.id.edge_snap, !state.disableSnap)
        toggle(R.id.edge_refresh, !state.pauseRefresh)
        toggle(R.id.edge_forage, !state.pauseForage)
        toggle(R.id.edge_thinking, !state.hideThinking)
        view(R.id.edge_hide).isSelected = roles.isNotEmpty() && hidden == roles.size
        if (page == 3) refreshAppearance()
        if (page == 1) {
            val countChanged = rows.size != roles.size
            updateRoles(roles)
            if (countChanged && gesture?.active != true && resizeHandle == null &&
                PersonalizationPrefs.edgeHeight(service, heightKey) == null) place()
        }
        if (page == 2) refreshSwitches(roles)
    }

    private fun refreshAppearance() {
        val c = controls
        val enabled = targetRoles || targetFood
        view(R.id.edge_appearance).alpha = if (enabled) 1f else 0.38f
        for (id in intArrayOf(R.id.edge_dim, R.id.edge_role_size, R.id.edge_small, R.id.edge_default, R.id.edge_scale)) {
            view(id).isEnabled = enabled
        }
        val both = targetRoles && targetFood
        val mode = if (targetRoles) c.size else c.foodSize
        val percent = if (targetRoles) c.rolePercent else c.foodPercent
        val mixed = both && (c.size != c.foodSize || c.rolePercent != c.foodPercent)
        root.requireViewById<Switch>(R.id.edge_dim).apply {
            setOnCheckedChangeListener(null)
            text = if (both && c.dim != c.foodDim) "半透明 · 部分" else "半透明"
            isChecked = enabled && (!targetRoles || c.dim) && (!targetFood || c.foodDim)
            setOnCheckedChangeListener { _, _ -> service.applyEdgeControls(controls.toggleDim(targetRoles, targetFood)) }
        }
        view(R.id.edge_role_size).isSelected = enabled && !mixed && mode == EdgeControls.Size.ROLE
        view(R.id.edge_small).isSelected = enabled && !mixed && mode == EdgeControls.Size.SMALL
        view(R.id.edge_default).isSelected = enabled && !mixed && mode == EdgeControls.Size.DEFAULT
        label(R.id.edge_summary).text = when {
            !enabled || mixed -> "—"
            mode == EdgeControls.Size.SMALL -> "小"
            mode == EdgeControls.Size.DEFAULT -> "默认"
            else -> "$percent%"
        }
        root.requireViewById<SeekBar>(R.id.edge_scale).progress = when {
            !enabled || mixed -> 15
            mode == EdgeControls.Size.SMALL -> 5
            else -> (percent - 25) / 5
        }
    }

    private var switchRole: String? = null

    private fun cycleRole(delta: Int) {
        val roles = service.edgeRoles()
        if (roles.size < 2) return
        val ids = roles.keys.toList()
        switchRole = ids[(ids.indexOf(switchRole) + delta + ids.size) % ids.size]
        refresh()
    }

    // Capture the owner at bind time. Another menu may change the service's current role.
    fun refreshSwitches(roles: Map<String, String>? = null) {
        if (!expanded || page != 2) return
        val names = roles ?: service.edgeRoles()
        val id = switchRole?.takeIf { it in names } ?: names.keys.firstOrNull { !controls.isHidden(it) }
            ?: names.keys.firstOrNull()
        switchRole = id
        val arrows = if (names.size > 1) View.VISIBLE else View.INVISIBLE
        view(R.id.edge_prev).visibility = arrows
        view(R.id.edge_next).visibility = arrows
        val title = label(R.id.edge_target)
        title.text = if (id == null) "暂无已召唤角色"
            else "${names.keys.indexOf(id) + 1}/${names.size}   ${names[id]}"
        val c = id?.let { service.edgeConfig(it) }
        fun bind(key: Int, checked: Boolean?, update: PetConfigData.(Boolean) -> PetConfigData) {
            val button = root.requireViewById<Switch>(key)
            button.setOnCheckedChangeListener(null)
            button.isEnabled = checked != null
            button.isChecked = checked == true
            if (id == null || c == null) return
            button.setOnCheckedChangeListener { _, on ->
                if (on && key == R.id.edge_sw_leap && (!c.moveEnabled || !c.wallClimb)) {
                    refreshSwitches()
                    feedback("飞跃需要先开启移动和攀岩")
                } else {
                    root.removeCallbacks(restoreNote)
                    val blocked = when (key) {
                        R.id.edge_sw_move -> controls.pauseMotion
                        R.id.edge_sw_climb -> controls.pauseMotion || controls.disableClimb
                        R.id.edge_sw_leap -> controls.pauseMotion || controls.disableClimb || controls.disableLeap
                        R.id.edge_sw_attach -> controls.disableSnap
                        R.id.edge_sw_spawn -> controls.pauseRefresh
                        R.id.edge_sw_seek -> controls.pauseMotion || controls.pauseForage
                        R.id.edge_sw_chat -> controls.hideThinking
                        else -> false
                    }
                    if (on && blocked) feedback("已保存 · 请在「更多」打开对应总开关")
                    else label(R.id.edge_note).text = "仅修改所选角色 · 自动保存"
                    service.updateConfig(id) { update(on) }
                }
            }
        }
        bind(R.id.edge_sw_move, c?.moveEnabled) { copy(moveEnabled = it) }
        bind(R.id.edge_sw_climb, c?.wallClimb) { copy(wallClimb = it) }
        bind(R.id.edge_sw_leap, c?.leapEnabled) { copy(leapEnabled = it) }
        bind(R.id.edge_sw_attach, c?.snapEnabled) { copy(snapEnabled = it) }
        bind(R.id.edge_sw_spawn, c?.feedingEnabled) { copy(feedingEnabled = it) }
        bind(R.id.edge_sw_seek, c?.autoForage) { copy(autoForage = it) }
        bind(R.id.edge_sw_through, c?.clickThrough) { copy(clickThrough = it) }
        bind(R.id.edge_sw_chat, c?.thinkingEnabled) { copy(thinkingEnabled = it) }
    }

    private fun updateRoles(roles: Map<String, String>) {
        val parent = root.requireViewById<LinearLayout>(R.id.edge_roles)
        for (id in rows.keys - roles.keys) parent.removeView(rows.remove(id))
        for ((id, name) in roles) {
            val row = rows.getOrPut(id) {
                val item = LayoutInflater.from(parent.context).inflate(R.layout.edge_role, parent, false)
                item.requireViewById<View>(R.id.edge_name).setOnClickListener {
                    switchRole = id
                    selectPage(2)
                }
                item.requireViewById<View>(R.id.edge_edit).setOnClickListener { openSettings(id) }
                item.requireViewById<View>(R.id.edge_visibility).setOnClickListener {
                    if (controls.isHidden(id)) service.showRole(id)
                    else service.applyEdgeControls(controls.copy(hiddenRoles = controls.hiddenRoles + id))
                }
                item.requireViewById<View>(R.id.edge_role_home).setOnClickListener {
                    service.returnHome(id)
                    feedback("角色已归位")
                }
                item.requireViewById<View>(R.id.edge_role_feed).setOnClickListener { feed(id) }
                item.requireViewById<View>(R.id.edge_recall).setOnClickListener { service.recall(id) }
                parent.addView(item)
                item
            }
            val hidden = controls.isHidden(id)
            row.requireViewById<TextView>(R.id.edge_name).text = name
            row.requireViewById<TextView>(R.id.edge_state).apply {
                text = if (hidden) "已隐藏" else "已召唤"
                setBackgroundResource(if (hidden) R.drawable.cp_apricot else R.drawable.cp_mint)
                setTextColor(context.getColor(if (hidden) R.color.cp_apricot_ink else R.color.cp_mint_ink))
            }
            row.requireViewById<View>(R.id.edge_edit).contentDescription = "$name 的设置"
            row.requireViewById<TextView>(R.id.edge_visibility).apply {
                if (compoundDrawables[1] == null || isSelected != hidden) {
                    setCompoundDrawablesWithIntrinsicBounds(0, if (hidden) R.drawable.ic_edge_show else R.drawable.ic_edge_hide, 0, 0)
                }
                text = if (hidden) "显示" else "隐藏"
                isSelected = hidden
            }
        }
    }
}
