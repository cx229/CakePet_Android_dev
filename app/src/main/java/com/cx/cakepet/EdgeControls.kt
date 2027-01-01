package com.cx.cakepet

/** Session overrides only. Always combine with the current settings of each role. */
internal data class EdgeControls(
    val quiet: Boolean = false,
    val pauseRefresh: Boolean = false,
    val pauseForage: Boolean = false,
    val hideThinking: Boolean = false,
    val passThrough: Boolean = false,
    val size: Size = Size.ROLE
) {
    enum class Size { ROLE, SMALL, DEFAULT }

    val blockRefresh get() = quiet || pauseRefresh
    fun allowForage(enabled: Boolean) = enabled && !quiet && !pauseForage
    fun showThinking(enabled: Boolean) = enabled && !quiet && !hideThinking
    fun scale(roleScale: Float, defaultScale: Float) = when (size) {
        Size.ROLE -> roleScale
        Size.SMALL -> minOf(roleScale, defaultScale / 2f)
        Size.DEFAULT -> defaultScale
    }
}

/** Position as a fraction of the height available to the collapsed handle. */
internal data class EdgeDock(val right: Boolean = true, val position: Float = 0.36f) {
    fun top(travel: Int) = (position.coerceIn(0f, 1f) * travel.coerceAtLeast(0)).toInt()
    fun moved(toRight: Boolean, top: Int, travel: Int) =
        EdgeDock(toRight, if (travel > 0) top.coerceIn(0, travel).toFloat() / travel else position)
}
