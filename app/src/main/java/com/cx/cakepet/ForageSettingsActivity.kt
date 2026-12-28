package com.cx.cakepet

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.slider.Slider
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class ForageSettingsActivity : AppCompatActivity() {
    private val roleId by lazy { intent.getStringExtra("role_id") ?: RoleRegistry.DEFAULT.id }
    private val config by lazy { PetConfig.forRole(this, roleId) }
    private val bounds by lazy { PetBounds.forRole(this, roleId) }
    private lateinit var master: Switch
    private lateinit var leap: Switch
    private lateinit var path: Spinner
    private lateinit var bar: Slider
    private lateinit var probability: Slider
    private lateinit var probabilityLabel: TextView
    private lateinit var value: EditText
    private lateinit var folds: SettingsFoldController
    private lateinit var bound: SliderBound
    private var suppress = false
    private var pending: Int? = null
    private var pendingPath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_forage_settings)
        findViewById<TextView>(R.id.tv_title_sub).text = RoleStore.resolveDisplayName(this, roleId)
        val spacer = findViewById<View>(R.id.status_bar_spacer)
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        spacer.layoutParams.height = if (id > 0) resources.getDimensionPixelSize(id) else (24 * resources.displayMetrics.density).toInt()
        findViewById<ImageView>(R.id.iv_back).setOnClickListener { finish() }
        val more = findViewById<ImageView>(R.id.btn_more)
        val menu = PopupMenuHelper(anchor = more, popupLayoutRes = R.layout.popup_settings_more_simple,
            items = mapOf(R.id.item_threshold to {
                startActivity(Intent(this, ForageThresholdActivity::class.java).putExtra("role_id", roleId))
            }))
        more.setOnClickListener { menu.show() }
        master = findViewById(R.id.sw_auto_forage)
        leap = findViewById(R.id.sw_forage_leap)
        path = findViewById(R.id.forage_path)
        bar = findViewById(R.id.foragespeed_bar)
        probability = findViewById(R.id.forage_probability_bar)
        probabilityLabel = findViewById(R.id.forage_probability_value)
        value = findViewById(R.id.foragespeed_value)
        val initial = config.getBlocking()
        master.isChecked = initial.autoForage
        leap.isChecked = initial.forageLeap
        folds = SettingsFoldController(this).apply {
            add(R.id.sw_auto_forage, listOf(R.id.group_forage_path, R.id.sw_forage_leap, R.id.group_forage_probability, R.id.foragespeed_bar),
                dependency = { it.moveEnabled }, unavailableText = "移动总开关已关闭，此功能暂不生效")
        }
        SettingsMaterialLink.attach(this, roleId, R.id.sw_auto_forage, "自动觅食", "自动觅食", "climb/forage")
        SettingsSpinnerBinder.bind(path, listOf("边缘", "跟踪"), if (initial.foragePath == "track") 1 else 0) { index ->
            val selected = if (index == 1) "track" else "edge"
            if (!suppress && selected != (pendingPath ?: config.getBlocking().foragePath)) {
                pendingPath = selected
                folds.setChildHidden(R.id.sw_forage_leap, selected != "edge")
                lifecycleScope.launch { config.update { it.copy(foragePath = selected) } }
            }
        }
        master.setOnCheckedChangeListener { _, checked ->
            if (!suppress) lifecycleScope.launch { config.update { it.copy(autoForage = checked) } }
        }
        leap.setOnCheckedChangeListener { _, checked ->
            if (!suppress) lifecycleScope.launch { config.update { it.copy(forageLeap = checked) } }
        }
        probability.addOnChangeListener { _, raw, fromUser ->
            probabilityLabel.text = "${raw.toInt()}%"
            if (fromUser && !suppress) lifecycleScope.launch { config.update { it.copy(forageLeapProbability = raw / 100f) } }
        }
        bindRange(initial)
        lifecycleScope.launch { config.configFlow.collect { applyConfig(it) } }
    }

    private fun bindRange(c: PetConfigData) {
        probability.valueFrom = 0f
        probability.valueTo = 100f
        probability.stepSize = 1f
        probability.value = kotlin.math.round(c.forageLeapProbability * 100f).coerceIn(0f,100f)
        probabilityLabel.text = "${probability.value.toInt()}%"
        bound = bounds.getBlocking(SettingsPage.FORAGE).sliders.first { it.key == "forageMultiplier" }
        pending = null
        bar.applyBizRange(bound.from, bound.to, c.forageMultiplier, { "%.2f".format(it) }) { raw ->
            val v = raw.coerceIn(bound.from, bound.to)
            pending = bizToSliderValue(v, bound.from, bound.to).toInt()
            EditSync.setText(value, "%.2f".format(v))
            lifecycleScope.launch { config.update { it.copy(forageMultiplier = v) } }
        }
        EditSync.bind(value, parse = { it.toFloatOrNull() }, format = { "%.2f".format(it) },
            clamp = { it.coerceIn(bound.from, bound.to) }, defaultValue = bound.default) { v ->
            bar.value = bizToSliderValue(v, bound.from, bound.to)
            lifecycleScope.launch { config.update { it.copy(forageMultiplier = v) } }
        }
    }

    private fun applyConfig(c: PetConfigData) {
        suppress = true
        master.isChecked = c.autoForage
        leap.isChecked = c.forageLeap
        if (pendingPath == null || pendingPath == c.foragePath) {
            pendingPath = null
            path.setSelection(if (c.foragePath == "track") 1 else 0)
        }
        folds.setChildHidden(R.id.sw_forage_leap, (pendingPath ?: c.foragePath) != "edge" || !c.autoForage)
        folds.setChildHidden(R.id.group_forage_probability, !c.autoForage || !c.forageLeap || (pendingPath ?: c.foragePath) != "edge")
        probability.value = kotlin.math.round(c.forageLeapProbability * 100f).coerceIn(0f,100f)
        probabilityLabel.text = "${probability.value.toInt()}%"
        folds.setChildHidden(R.id.group_forage_path, !c.autoForage)
        folds.setChildHidden(R.id.foragespeed_bar, !c.autoForage)
        if (bar.setValueFromConfig(bizToSliderValue(c.forageMultiplier, bound.from, bound.to), pending)) {
            pending = null
            EditSync.setText(value, "%.2f".format(c.forageMultiplier))
        }
        folds.refresh(c)
        suppress = false
    }

    override fun onResume() {
        super.onResume()
        SettingsNames.refresh(this, roleId)
        SettingsMaterialLink.refresh(this, roleId)
        val c = config.getBlocking()
        bindRange(c)
        applyConfig(c)
    }
}
