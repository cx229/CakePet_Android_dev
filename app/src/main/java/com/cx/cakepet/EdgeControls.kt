package com.cx.cakepet

/** Session overrides only. Always combine with the current settings of each role. */
internal data class EdgeControls(
    val dim: Boolean = false,
    val quiet: Boolean = false,
    val pauseRefresh: Boolean = false,
    val pauseForage: Boolean = false,
    val hideThinking: Boolean = false,
    val passThrough: Boolean = false,
    val hiddenRoles: Set<String> = emptySet(),
    val pauseMotion: Boolean = false,
    val disableSnap: Boolean = false,
    val disableClimb: Boolean = false,
    val disableLeap: Boolean = false,
    val disableGravity: Boolean = false,
    val size: Size = Size.ROLE,
    val foodSize: Size = Size.ROLE,
    val foodDim: Boolean = false,
    val rolePercent: Int = 100,
    val foodPercent: Int = 100
) {
    enum class Size { ROLE, SMALL, DEFAULT, CUSTOM }

    fun resize(roles: Boolean, food: Boolean, mode: Size, percent: Int = 100) = copy(
        size = if (roles) mode else size,
        foodSize = if (food) mode else foodSize,
        rolePercent = if (roles) percent else rolePercent,
        foodPercent = if (food) percent else foodPercent
    )

    fun toggleDim(roles: Boolean, food: Boolean): EdgeControls {
        val on = (roles && !dim) || (food && !foodDim)
        return copy(dim = if (roles) on else dim, foodDim = if (food) on else foodDim)
    }

    fun isHidden(id: String) = quiet || id in hiddenRoles

    // Showing one role during quiet mode must not reveal its neighbours.
    fun showRole(id: String, active: Set<String>) = copy(
        quiet = false, hiddenRoles = (if (quiet) active else hiddenRoles) - id
    )

    fun allowMotion(enabled: Boolean) = enabled && !pauseMotion
    val blockRefresh get() = quiet || pauseRefresh
    fun canSpawn(id: String) = !pauseRefresh && !isHidden(id)
    fun allowForage(enabled: Boolean, id: String? = null) =
        enabled && !quiet && !pauseForage && !pauseMotion && id !in hiddenRoles
    fun showThinking(enabled: Boolean) = enabled && !quiet && !hideThinking
    fun opacity(alpha: Float) = if (dim) alpha * 0.5f else alpha
    fun foodOpacity(alpha: Float) = if (foodDim) alpha * 0.5f else alpha
    fun scale(roleScale: Float, defaultScale: Float) = scaled(size, rolePercent, roleScale, defaultScale)
    fun foodScale(scale: Float, defaultScale: Float) = scaled(foodSize, foodPercent, scale, defaultScale)

    private fun scaled(mode: Size, percent: Int, roleScale: Float, defaultScale: Float) = when (mode) {
        Size.ROLE -> roleScale
        Size.SMALL -> minOf(roleScale, defaultScale / 2f)
        Size.DEFAULT -> defaultScale
        Size.CUSTOM -> roleScale * percent.coerceIn(25, 150) / 100f
    }
}

/** Position as a fraction of the height available to the collapsed handle. */
internal data class EdgeDock(val right: Boolean = true, val position: Float = 0.36f) {
    fun top(travel: Int) = (position.coerceIn(0f, 1f) * travel.coerceAtLeast(0)).toInt()
    fun moved(toRight: Boolean, top: Int, travel: Int) =
        EdgeDock(toRight, if (travel > 0) top.coerceIn(0, travel).toFloat() / travel else position)
}
