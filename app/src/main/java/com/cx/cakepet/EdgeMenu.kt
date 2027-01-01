package com.cx.cakepet

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/** One small non-modal window for the entire service, including while pets are hidden. */
internal class EdgeMenu(private val service: PetService, private val wm: WindowManager) {
    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).roundToInt()
    private val root = object : FrameLayout(service) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // A food spawn must not detach a switch or a scroll view mid-gesture.
            if (event.actionMasked == MotionEvent.ACTION_DOWN) touching = true
            val handled = super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                touching = false
                if (pendingRaise) raise()
            }
            return handled
        }
    }
    private val lp = LayoutParams().apply {
        type = LayoutParams.TYPE_APPLICATION_OVERLAY
        format = PixelFormat.TRANSLUCENT
        gravity = Gravity.TOP or Gravity.LEFT
        flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        title = "CakePet 快捷菜单"
    }
    private var attached = false
    private var expanded = false
    private var dock = PersonalizationPrefs.edgeDock(service)
    private var bounds = Rect()
    private val handleHeight get() = minOf(dp(76), bounds.height())
    private val travel get() = bounds.height() - handleHeight
    private val controls get() = service.edgeControls
    private var touching = false
    private var pendingRaise = false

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
            if (expanded) updatePanel()
            raise()
        }
    }

    fun onScreenChanged() {
        if (attached) render(expanded)
    }

    fun collapse() {
        if (attached && expanded) render(false)
    }

    fun close() {
        root.removeCallbacks(raiseWindow)
        pendingRaise = false
        touching = false
        if (attached) runCatching { wm.removeViewImmediate(root) }
        attached = false
    }

    // Reorder only when another overlay has been added, never on animation frames.
    private val raiseWindow = Runnable {
        if (attached && !touching) {
            close()
            publish()
        } else pendingRaise = true
    }

    fun raise() {
        if (!attached) return
        root.removeCallbacks(raiseWindow)
        root.post(raiseWindow)
    }

    private fun publish() {
        try {
            if (attached) wm.updateViewLayout(root, lp)
            else {
                wm.addView(root, lp)
                attached = true
            }
        } catch (e: RuntimeException) {
            Log.w("EdgeMenu", "无法显示侧边快捷菜单", e)
            close()
            // Never leave pets hidden without a way back.
            service.applyEdgeControls(EdgeControls())
        }
    }

    private fun render(open: Boolean) {
        bounds = safeArea()
        if (bounds.isEmpty) return
        expanded = open
        touching = false
        root.removeAllViews()
        lp.flags = if (open) lp.flags or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            else lp.flags and LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
        if (open) {
            val ctx = service.menuContext()
            LayoutInflater.from(ctx).inflate(R.layout.edge_menu, root, true)
            root.systemGestureExclusionRects = emptyList()
            bindPanel()
            lp.width = minOf(dp(286), bounds.width())
            root.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(bounds.height(), View.MeasureSpec.AT_MOST))
            lp.height = root.measuredHeight.coerceIn(1, bounds.height())
        } else {
            lp.width = minOf(dp(22), bounds.width())
            lp.height = handleHeight
            val handle = FrameLayout(service).apply {
                contentDescription = if (controls.quiet) "打开快捷菜单，恢复角色" else "打开全角色快捷菜单"
                setOnClickListener { render(true) }
                setOnTouchListener(dragListener(true))
            }
            val line = View(service).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(if (controls == EdgeControls()) Color.parseColor("#BC697582")
                        else Color.parseColor("#E0019786"))
                    setStroke(dp(1), Color.parseColor("#AAFFFFFF"))
                }
            }
            val side = if (dock.right) Gravity.RIGHT else Gravity.LEFT
            handle.addView(line, FrameLayout.LayoutParams(dp(6), dp(58), side or Gravity.CENTER_VERTICAL)
                .apply { leftMargin = dp(2); rightMargin = dp(2) })
            root.addView(handle)
            root.systemGestureExclusionRects = listOf(Rect(0, 0, lp.width, lp.height))
        }
        lp.x = if (dock.right) bounds.right - lp.width else bounds.left
        lp.y = (bounds.top + dock.top(travel) + (handleHeight - lp.height) / 2)
            .coerceIn(bounds.top, bounds.bottom - lp.height)
        publish()
        if (open) {
            val panel = root.getChildAt(0)
            panel.translationX = dp(if (dock.right) 24 else -24).toFloat()
            panel.alpha = 0.4f
            panel.animate().translationX(0f).alpha(1f).setDuration(140).start()
        }
    }

    private fun dragListener(handle: Boolean): View.OnTouchListener {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var x = 0
        var y = 0
        var dragging = false
        var pulling = false
        return View.OnTouchListener { view, e ->
            val dx = (e.rawX - startX).roundToInt()
            val dy = (e.rawY - startY).roundToInt()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    pulling = false
                    x = lp.x
                    y = lp.y
                    startX = e.rawX
                    startY = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && maxOf(abs(dx), abs(dy)) > slop) {
                        dragging = true
                        pulling = handle && abs(dx) > abs(dy)
                    }
                    if (dragging && !pulling) {
                        if (!handle) lp.x = (x + dx).coerceIn(bounds.left, bounds.right - lp.width)
                        lp.y = (y + dy).coerceIn(bounds.top, bounds.bottom - lp.height)
                        publish()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val inward = if (dock.right) -dx else dx
                    when {
                        e.actionMasked == MotionEvent.ACTION_CANCEL -> {
                            lp.x = x
                            lp.y = y
                            publish()
                        }
                        handle && (!dragging || pulling && inward > slop) -> view.performClick()
                        dragging && !pulling -> {
                            val right = lp.x + lp.width / 2 >= bounds.centerX()
                            val top = lp.y - bounds.top + (lp.height - handleHeight) / 2
                            dock = dock.moved(right, top, travel)
                            PersonalizationPrefs.saveEdgeDock(service, dock)
                        }
                    }
                }
            }
            true
        }
    }

    private fun bindPanel() {
        root.requireViewById<View>(R.id.edge_header).setOnTouchListener(dragListener(false))
        root.requireViewById<View>(R.id.edge_close).setOnClickListener { collapse() }
        root.requireViewById<View>(R.id.edge_quiet).setOnClickListener {
            service.applyEdgeControls(controls.copy(quiet = !controls.quiet))
            collapse()
        }
        root.requireViewById<View>(R.id.edge_clear).setOnClickListener {
            service.clearAllFish()
            collapse()
        }
        updatePanel()
        fun toggle(id: Int, change: EdgeControls.(Boolean) -> EdgeControls) {
            root.requireViewById<Switch>(id).apply {
                setOnCheckedChangeListener { _, on -> service.applyEdgeControls(controls.change(on)) }
            }
        }
        toggle(R.id.edge_refresh) { copy(pauseRefresh = it) }
        toggle(R.id.edge_forage) { copy(pauseForage = it) }
        toggle(R.id.edge_thinking) { copy(hideThinking = it) }
        toggle(R.id.edge_pass) { copy(passThrough = it) }
    }

    private fun updatePanel() {
        val state = controls
        root.requireViewById<TextView>(R.id.edge_title).text = "全部角色 · ${service.activeRoleCount()}"
        root.requireViewById<TextView>(R.id.edge_quiet).text = if (state.quiet) "结束免打扰" else "一键免打扰"
        root.requireViewById<TextView>(R.id.edge_note).text = if (state.quiet)
            "角色已隐藏，下方设置将在结束免打扰后生效。" else "免打扰会暂时隐藏角色、食物和定格。"
        root.requireViewById<Switch>(R.id.edge_refresh).isChecked = state.pauseRefresh
        root.requireViewById<Switch>(R.id.edge_forage).isChecked = state.pauseForage
        root.requireViewById<Switch>(R.id.edge_thinking).isChecked = state.hideThinking
        root.requireViewById<Switch>(R.id.edge_pass).isChecked = state.passThrough
        fun sizeButton(id: Int, size: EdgeControls.Size) {
            root.requireViewById<TextView>(id).apply {
                isSelected = state.size == size
                setBackgroundResource(if (isSelected) R.drawable.bg_btn_primary else R.drawable.cell_bg)
                setTextColor(context.getColor(if (isSelected) R.color.cp_btn_primary_text else R.color.cp_title))
                setOnClickListener {
                    service.applyEdgeControls(controls.copy(size = size))
                    updatePanel()
                }
            }
        }
        sizeButton(R.id.edge_role_size, EdgeControls.Size.ROLE)
        sizeButton(R.id.edge_small, EdgeControls.Size.SMALL)
        sizeButton(R.id.edge_default, EdgeControls.Size.DEFAULT)
    }
}
