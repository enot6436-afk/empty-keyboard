package com.example.emptykeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat

class HsvPaletteView(context: Context) : View(context) {

    var hue: Float = 210f
        set(value) { field = value.coerceIn(0f, 360f) }
    var saturation: Float = 1f
        set(value) { field = value.coerceIn(0f, 1f) }
    var onColorChanged: ((h: Float, s: Float) -> Unit)? = null

    private var bitmap: Bitmap? = null
    private val clipPath = Path()
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = ContextCompat.getColor(context, R.color.app_card_stroke)
    }
    private val pointerShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = 0x66000000
    }
    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.WHITE
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildBitmap(w, h)
    }

    private fun buildBitmap(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        val pixels = IntArray(w * h)
        val hsv = floatArrayOf(0f, 0f, 1f)
        val maxX = (w - 1).coerceAtLeast(1)
        val maxY = (h - 1).coerceAtLeast(1)
        for (y in 0 until h) {
            val s = 1f - y.toFloat() / maxY
            for (x in 0 until w) {
                hsv[0] = x.toFloat() / maxX * 360f
                hsv[1] = s
                hsv[2] = 1f
                pixels[y * w + x] = Color.HSVToColor(hsv)
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        bitmap = bmp
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val radius = 28f
        clipPath.reset()
        clipPath.addRoundRect(RectF(0f, 0f, w, h), radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        bitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        canvas.restore()
        canvas.drawRoundRect(RectF(1f, 1f, w - 1f, h - 1f), radius, radius, borderPaint)

        val cx = hue / 360f * (w - 1f)
        val cy = (1f - saturation) * (h - 1f)
        canvas.drawCircle(cx, cy, 12f, pointerShadow)
        canvas.drawCircle(cx, cy, 10f, pointerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val maxX = (width - 1).coerceAtLeast(1).toFloat()
                val maxY = (height - 1).coerceAtLeast(1).toFloat()
                hue = event.x.coerceIn(0f, maxX) / maxX * 360f
                saturation = 1f - event.y.coerceIn(0f, maxY) / maxY
                invalidate()
                onColorChanged?.invoke(hue, saturation)
                return true
            }
        }
        return true
    }
}
