package com.cx.cakepet

import android.content.Context
import android.widget.ImageView

/** Same stable backing / scaled window approach as pets. */
internal class ScaledFoodView(context: Context, resolution: Int) : ImageView(context) {
    private val side = resolution.coerceIn(256, 2048)
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(side, side)
    }
}
