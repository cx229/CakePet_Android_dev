package com.cx.cakepet

import android.content.Context
import android.graphics.Canvas
import android.view.View

/** Fixed backing View; WMS maps it to the current image rectangle. */
class PetDisplayView(context: Context, private val petView: PetView) : View(context) {
    private var bufferSide = petView.displayBufferSide()
    var displayLeft = 0f
    var displayTop = 0f
    private var stamp: PetView.DisplayStamp? = null
    internal fun invalidateIfChanged(geometryChanged: Boolean) {
        val next = petView.displayStamp()
        if (geometryChanged || stamp != next) {
            stamp = next
            invalidate()
        }
    }
    internal fun syncBufferSize() {
        val side = petView.displayBufferSide()
        if (side != bufferSide) { bufferSide = side; requestLayout() }
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(bufferSide, bufferSide)
    }
    override fun onDraw(canvas: Canvas) {
        val (w, h) = petView.getBaseBitmapSize()
        if (width <= 0 || height <= 0) return
        val saved = canvas.save()
        // Pre-map the rectangular screen geometry into the fixed backing buffer.
        canvas.scale(width.toFloat() / w, height.toFloat() / h)
        petView.render(canvas)
        canvas.restoreToCount(saved)
    }
}
