package com.cx.cakepet

import android.graphics.*
import java.nio.ByteBuffer

/** Reads one frame from the native drawing context. The destination is always a software bitmap. */
internal class RigCanvas(
    private val side: Int, private val b: ByteBuffer,
    private val image: (String, Float, Long, Int, Int, Boolean, Canvas) -> Unit
) {
    private val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val transform = Matrix()
    private val matrix = FloatArray(9).apply { this[8] = 1f }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private fun string() = String(ByteArray(b.int).also { b.get(it) }, Charsets.UTF_8)
    private fun pen() {
        paint.color = b.int
        val width = b.float
        paint.style = if (width > 0) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = width
        val n = b.int
        paint.shader = if (n == 0) null else LinearGradient(b.float, b.float, b.float, b.float,
            IntArray(n) { b.int }, FloatArray(n) { b.float }, Shader.TileMode.CLAMP)
    }
    private fun shape() {
        path.rewind()
        path.fillType = if (b.int == 0) Path.FillType.EVEN_ODD else Path.FillType.WINDING
        var n = b.int
        while (n-- > 0) {
            val verb = b.int
            val x = b.float
            val y = b.float
            when (verb) {
                0 -> path.moveTo(x, y)
                1 -> path.lineTo(x, y)
                2 -> {
                    check(b.int == 2)
                    val x2 = b.float
                    val y2 = b.float
                    check(b.int == 2)
                    path.cubicTo(x, y, x2, y2, b.float, b.float)
                    n -= 2
                }
                3 -> path.close()
                else -> error("Unknown path verb $verb")
            }
        }
    }
    private fun label() {
        val text = string()
        canvas.save()
        canvas.translate(b.float, b.float)
        val font = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textSize = b.float
        }
        val color = b.int
        val halo = b.int
        canvas.rotate(Math.toDegrees(b.float.toDouble()).toFloat())
        canvas.scale(1f, -1f)
        val baseline = -(font.ascent()+font.descent())/2
        if (halo != 0) {
            font.color = halo
            font.strokeWidth = font.textSize/5
            font.style = Paint.Style.STROKE
            canvas.drawText(text, 0f, baseline, font)
        }
        font.color = color
        font.style = Paint.Style.FILL
        canvas.drawText(text, 0f, baseline, font)
        canvas.restore()
    }
    fun render(points:MutableMap<Int,FloatArray>?=null): Bitmap {
        while (true) {
            val op = b.int
            if (op in 3..7) {
                for (i in 0..5) matrix[i] = b.float
                transform.setValues(matrix)
                canvas.setMatrix(transform)
            }
            when (op) {
                0 -> return bitmap
                1 -> canvas.save()
                2 -> canvas.restore()
                3 -> { pen(); shape(); canvas.drawPath(path, paint) }
                4 -> { shape(); canvas.clipPath(path) }
                5 -> { shape(); canvas.clipOutPath(path) }
                6 -> image(string(), b.float, b.long, b.int, b.int, b.int != 0, canvas)
                7 -> label()
                8 -> {
                    val size = b.int
                    check(size == side * side * 4)
                    val start = b.position()
                    for (i in start until start+size step 4) {
                        val blue = b[i]
                        b.put(i, b[i+2])
                        b.put(i+2, blue)
                    }
                    bitmap.copyPixelsFromBuffer(b)
                }
                9 -> RigShader.draw(b, bitmap)
                10 -> { val id=b.int; val m=FloatArray(6){b.float}; points?.put(id,m) }
                else -> error("Unknown draw command $op")
            }
        }
    }
}
