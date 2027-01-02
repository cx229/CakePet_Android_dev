package com.cx.cakepet

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/** App-wide presentation preferences, independent from any role's material or behavior. */
object PersonalizationPrefs {
    private const val FILE = "cakepet_personalization"
    private const val THEME = "theme"
    internal val modes = listOf(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
        AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES)

    internal fun theme(context: Context): Int? = prefs(context).getInt(THEME, Int.MIN_VALUE).takeIf { it in modes }

    internal fun setTheme(context: Context, mode: Int) {
        require(mode in modes)
        prefs(context).edit().putInt(THEME, mode).apply()
        AppCompatDelegate.setDefaultNightMode(mode)
        PetService.instance?.refreshOverlayTheme()
    }

    private const val SPAWN = "summon_position"
    private const val PREVIEW_SOURCE = "preview_source"
    private const val PAT = "preview_pat"
    private const val PRESENCE = "home_preview_mode"
    private const val SINGLE_CROSS_ROLE_THINKING = "single_cross_role_thinking"

    fun edgeMenuEnabled(context: Context) = prefs(context).getBoolean("edge_menu", true)

    fun setEdgeMenuEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("edge_menu", enabled).apply()
        PetService.instance?.syncEdgeMenu()
    }

    internal fun edgeDock(context: Context): EdgeDock = with(prefs(context)) {
        EdgeDock(getBoolean("edge_right", true), getFloat("edge_position", EdgeDock().position))
    }

    internal fun saveEdgeDock(context: Context, dock: EdgeDock) {
        prefs(context).edit().putBoolean("edge_right", dock.right)
            .putFloat("edge_position", dock.position).apply()
    }

    internal fun edgeHeight(context: Context, key: String) =
        prefs(context).getFloat("edge_height_$key", 0f).takeIf { it > 0f && it <= 1f }

    internal fun saveEdgeHeight(context: Context, key: String, fraction: Float?) {
        val editor = prefs(context).edit()
        if (fraction == null) editor.remove("edge_height_$key")
        else editor.putFloat("edge_height_$key", fraction)
        editor.apply()
    }

    fun singleCrossRoleThinking(context: Context): Boolean =
        prefs(context).getBoolean(SINGLE_CROSS_ROLE_THINKING, true)

    fun setSingleCrossRoleThinking(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(SINGLE_CROSS_ROLE_THINKING, enabled).apply()
        PetService.instance?.onSingleCrossRoleThinkingChanged(enabled)
    }

    const val BOTTOM_CENTER = "bottom_center"
    const val RANDOM = "random"
    const val ALWAYS = "always"
    const val DYNAMIC = "dynamic"

    const val PREVIEW = "preview"
    const val STANDBY = "standby"
    const val STATIC_POOL = "static_pool"
    const val BLANK = "blank"

    /** App-wide selection of a *playing* Function pool, never a frozen image. */
    fun previewSource(context: Context): String {
        return prefs(context).getString(PREVIEW_SOURCE, STATIC_POOL)
            ?.takeIf { it in listOf(STANDBY, STATIC_POOL, BLANK) }
            ?: STATIC_POOL
    }

    fun setPreviewSource(context: Context, value: String) {
        require(value in listOf(STANDBY, STATIC_POOL, BLANK))
        prefs(context).edit().putString(PREVIEW_SOURCE, value).apply()
    }

    fun previewFunctionPath(source: String): List<String>? = when (source) {
        STANDBY, STATIC_POOL -> listOf("preview", "display")
        else -> null
    }

    /** Factory defaults: no legacy option survives a software reset. */
    fun reset(context: Context) {
        check(prefs(context).edit().clear().commit()) { "无法重置个性化设置" }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun summonPosition(context: Context): String =
        prefs(context).getString(SPAWN, BOTTOM_CENTER)
            .takeIf { it == BOTTOM_CENTER || it == RANDOM } ?: BOTTOM_CENTER

    fun setSummonPosition(context: Context, value: String) {
        require(value == BOTTOM_CENTER || value == RANDOM)
        prefs(context).edit().putString(SPAWN, value).apply()
    }

    fun previewPat(context: Context): Boolean = prefs(context).getBoolean(PAT, true)
    fun setPreviewPat(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(PAT, enabled).apply()

    fun homePreviewMode(context: Context): String =
        prefs(context).getString(PRESENCE, DYNAMIC)
            .takeIf { it == ALWAYS || it == DYNAMIC } ?: DYNAMIC

    fun setHomePreviewMode(context: Context, mode: String) {
        require(mode == ALWAYS || mode == DYNAMIC)
        prefs(context).edit().putString(PRESENCE, mode).apply()
    }
}
