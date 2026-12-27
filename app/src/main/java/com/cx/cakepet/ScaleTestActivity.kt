package com.cx.cakepet

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.roundToInt

/** Only controls the experiment; the pet itself is never a child of this Activity. */
class ScaleTestActivity : AppCompatActivity() {
    private val test = ScaleOverlayExperiment
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var group: RadioGroup
    private lateinit var access: CheckBox
    private lateinit var loop: CheckBox
    private lateinit var scaleBar: SeekBar
    private lateinit var scaleLabel: TextView
    private lateinit var showButton: Button
    private lateinit var ids: IntArray
    private var updating = false
    private val refresh = object : Runnable {
        override fun run() {
            renderState()
            handler.postDelayed(this, 200L)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), statusBarHeight() + dp(12), dp(20), dp(20))
        }
        val scroll = ScrollView(this).apply {
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        setContentView(scroll)
        fun text(value: String, size: Float = 14f): TextView = TextView(this).apply {
            this.text = value
            textSize = size
            root.addView(this)
        }
        fun button(value: String, action: () -> Unit): Button = Button(this).apply {
            text = value
            isAllCaps = false
            setOnClickListener { action() }
            root.addView(this)
        }
        button("返回调试页") { finish() }
        text("缩放同步测试", 22f)
        text("图片为真实跨应用悬浮显示层。返回桌面或切换其他软件后，循环仍继续；回到此页可关闭。")
        group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        root.addView(group)
        val labels = listOf("A · 普通窗口（位置与大小一次提交）",
            "B · FLAG_SCALED（固定绘制尺寸）",
            "C · SurfaceControl（原子图层变换）")
        ids = IntArray(labels.size) { index ->
            val rb = RadioButton(this).apply {
                id = android.view.View.generateViewId()
                text = labels[index]
                if (index == 2 && Build.VERSION.SDK_INT < 34) {
                    isEnabled = false
                    text = labels[index] + " · 需要 Android 14"
                }
            }
            group.addView(rb)
            rb.id
        }
        group.check(ids[test.mode.ordinal])
        access = CheckBox(this).apply {
            text = "A/B 使用无障碍悬浮窗（与 C 同权限对照）"
            isChecked = test.accessibility
        }
        root.addView(access)
        fun selected() = ScaleOverlayExperiment.Mode.values()[ids.indexOf(group.checkedRadioButtonId).coerceAtLeast(0)]
        fun start() {
            val mode = selected()
            val useAccess = access.isChecked || mode == ScaleOverlayExperiment.Mode.C
            if (useAccess && CakePetAccessibilityService.active == null) {
                test.close()
                status.text = "请先开启 CakePet 无障碍服务，再返回点击显示"
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return
            }
            if (!useAccess && !Settings.canDrawOverlays(this)) {
                test.close()
                status.text = "请先开启悬浮窗权限，再返回点击显示"
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return
            }
            val wasLooping = test.cycling
            if (test.show(this, mode, useAccess) && wasLooping) test.setCycling(true)
            renderState()
        }
        showButton = button("显示测试图片") { start() }
        button("关闭测试图片") { test.close(); renderState() }
        scaleLabel = text("大小倍率")
        scaleBar = SeekBar(this).apply { max = 150; progress = ((test.scale - 0.5f) * 100).roundToInt() }
        root.addView(scaleBar)
        fun seek(bar: SeekBar, change: (Int) -> Unit) {
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && !updating) change(progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        seek(scaleBar) { test.setCycling(false); test.setScale(0.5f + it / 100f); renderState() }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(row)
        for ((name, value) in listOf("缩小 0.5×" to 0.5f, "放大 2×" to 2f)) {
            row.addView(Button(this).apply {
                text = name
                isAllCaps = false
                setOnClickListener { test.setCycling(false); test.setScale(value); renderState() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        loop = CheckBox(this).apply { text = "循环缩放（0.5× / 2×，每秒瞬间切换）" }
        root.addView(loop)
        loop.setOnCheckedChangeListener { _, checked ->
            if (!updating) {
                if (checked && !test.shown) start()
                test.setCycling(checked)
                renderState()
            }
        }
        text("固定锚点 · 水平位置")
        val x = SeekBar(this).apply { max = 70; progress = ((test.anchorX - 0.15f) * 100).roundToInt() }
        root.addView(x)
        seek(x) { test.setAnchor(0.15f + it / 100f, test.anchorY) }
        text("固定锚点 · 垂直位置")
        val y = SeekBar(this).apply { max = 67; progress = ((test.anchorY - 0.18f) * 100).roundToInt() }
        root.addView(y)
        seek(y) { test.setAnchor(test.anchorX, 0.18f + it / 100f) }
        status = text("")
        group.setOnCheckedChangeListener { _, _ ->
            if (!updating) {
                access.isEnabled = selected() != ScaleOverlayExperiment.Mode.C
                if (!access.isEnabled) {
                    updating = true
                    access.isChecked = true
                    updating = false
                }
                if (test.shown) start()
            }
        }
        access.setOnCheckedChangeListener { _, _ -> if (!updating && test.shown) start() }
        access.isEnabled = selected() != ScaleOverlayExperiment.Mode.C
        renderState()
    }

    private fun renderState() {
        updating = true
        try {
            scaleLabel.text = "大小倍率：%.2f×".format(test.scale)
            scaleBar.progress = ((test.scale - 0.5f) * 100).roundToInt()
            loop.isChecked = test.cycling
            showButton.text = if (test.shown) "重新显示测试图片" else "显示测试图片"
            status.text = test.status()
        } finally { updating = false }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(refresh)
        refresh.run()
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }
}
