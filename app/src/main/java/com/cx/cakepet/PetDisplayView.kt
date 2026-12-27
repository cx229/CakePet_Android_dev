package com.cx.cakepet

import android.content.Context
import android.graphics.Canvas
import android.view.View

/**
 * Independent sprite display overlay. Its backing canvas is fixed for the material pack;
 * FLAG_SCALED maps that canvas to the screen rectangle supplied by PetService.
 * The separate PetView control window stays in actual screen pixels.
 */
class PetDisplayView(context: Context, private val petView: PetView) : View(context) {
    private var bufferSide = petView.displayBufferSide()

    /** Physical screen origin (not backing-canvas coordinates). */
    var displayLeft = 0f
    var displayTop = 0f

    /** Only a change of material resolution can resize the backing canvas. */
    internal fun syncBufferSize() {
        val side = petView.displayBufferSide()
        if (side != bufferSide) {
            bufferSide = side
            requestLayout()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Intentionally ignore the screen-size measure spec, as in scale experiment B.
        setMeasuredDimension(bufferSide, bufferSide)
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        petView.renderDisplay(canvas, width, height)
    }
}
