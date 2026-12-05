package com.example.emptykeyboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.Random
import kotlin.math.max

/** Общие кисти и фигуры для офлайн-сцен. */
internal object ScenePaint {
    // ---------- Общие штрихи ----------

    internal fun sky(
        canvas: Canvas,
        w: Int,
        h: Int,
        top: Int,
        bottom: Int,
        bottomY: Float = h.toFloat()
    ) {
        paintRectGradient(canvas, 0f, 0f, w.toFloat(), bottomY, top, bottom)
    }

    internal fun paintRectGradient(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        from: Int,
        to: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, top, left, bottom, from, to, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(left, top, right, bottom, paint)
    }

    internal fun glow(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, alpha: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                x, y, radius,
                intArrayOf(withAlpha(color, alpha), withAlpha(color, 0)),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(x, y, radius, paint)
    }

    internal fun disc(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.drawCircle(x, y, radius, paint)
    }

    /**
     * Горный хребет: ломаная с несколькими вершинами и заливкой вниз.
     * Чем дальше план, тем светлее цвет — так появляется глубина.
     */
    internal fun ridge(
        canvas: Canvas,
        w: Int,
        h: Int,
        baseY: Float,
        amplitude: Float,
        color: Int,
        random: Random
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val path = Path()
        path.moveTo(0f, baseY)
        var x = 0f
        while (x <= w) {
            val peak = baseY - amplitude * (0.25f + random.nextFloat() * 0.75f)
            path.lineTo(x, peak)
            x += w / (5f + random.nextInt(6))
            path.lineTo(x, baseY)
        }
        path.lineTo(w.toFloat(), h.toFloat())
        path.lineTo(0f, h.toFloat())
        path.close()
        canvas.drawPath(path, paint)
    }

    internal fun clouds(
        canvas: Canvas,
        w: Int,
        h: Int,
        y: Float,
        palette: OfflineWallpaperGenerator.Palette,
        random: Random,
        count: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(mix(palette.colors[0], Color.WHITE, 0.55f), 60)
        }
        repeat(count) {
            val cx = random.nextFloat() * w
            val cy = y + (random.nextFloat() - 0.5f) * h * 0.12f
            val cw = w * (0.2f + random.nextFloat() * 0.35f)
            val ch = h * (0.015f + random.nextFloat() * 0.025f)
            canvas.drawOval(RectF(cx - cw / 2f, cy - ch, cx + cw / 2f, cy + ch), paint)
        }
    }

    /** Ели: ствол и три треугольника. */
    internal fun pines(
        canvas: Canvas,
        w: Int,
        baseY: Float,
        height: Float,
        color: Int,
        random: Random,
        count: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        repeat(count) {
            val x = random.nextFloat() * w
            val treeHeight = height * (0.55f + random.nextFloat() * 0.45f)
            val half = treeHeight * 0.28f
            canvas.drawRect(x - half * 0.08f, baseY - treeHeight * 0.18f,
                x + half * 0.08f, baseY + treeHeight * 0.02f, paint)
            for (layer in 0 until 3) {
                val layerTop = baseY - treeHeight + treeHeight * 0.22f * layer
                val layerHalf = half * (1f - layer * 0.22f)
                val path = Path()
                path.moveTo(x, layerTop)
                path.lineTo(x - layerHalf, layerTop + treeHeight * 0.34f)
                path.lineTo(x + layerHalf, layerTop + treeHeight * 0.34f)
                path.close()
                canvas.drawPath(path, paint)
            }
        }
    }

    internal fun snowflakes(canvas: Canvas, w: Int, h: Int, random: Random, count: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.WHITE, 210) }
        repeat(count) {
            val x = random.nextFloat() * w
            val y = random.nextFloat() * h
            val radius = 0.8f + random.nextFloat() * 2.2f
            canvas.drawCircle(x, y, radius, paint)
        }
    }

    internal fun stars(canvas: Canvas, w: Int, h: Int, random: Random, count: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(count) {
            paint.color = withAlpha(Color.WHITE, 70 + random.nextInt(186))
            val x = random.nextFloat() * w
            val y = random.nextFloat() * h * 0.78f
            canvas.drawCircle(x, y, 0.7f + random.nextFloat() * 2.1f, paint)
            if (random.nextFloat() < 0.06f) {
                paint.strokeWidth = 1.2f
                paint.style = Paint.Style.STROKE
                val size = 6f + random.nextFloat() * 12f
                canvas.drawLine(x - size, y, x + size, y, paint)
                canvas.drawLine(x, y - size, x, y + size, paint)
                paint.style = Paint.Style.FILL
            }
        }
    }

    internal fun fog(canvas: Canvas, w: Int, h: Int, y: Float, alpha: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, y - h * 0.1f, 0f, y + h * 0.1f,
                Color.TRANSPARENT, withAlpha(Color.WHITE, alpha), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, y - h * 0.1f, w.toFloat(), y + h * 0.1f, paint)
    }

    internal fun car(
        canvas: Canvas,
        w: Int,
        h: Int,
        baseY: Float,
        palette: OfflineWallpaperGenerator.Palette
    ) {
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mix(palette.colors[0], Color.BLACK, 0.35f)
        }
        val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(mix(palette.colors[1], Color.WHITE, 0.35f), 220)
        }
        val carWidth = w * 0.46f
        val carHeight = h * 0.075f
        val left = w * 0.27f
        val right = left + carWidth
        val top = baseY - carHeight
        val bodyPath = Path()
        bodyPath.moveTo(left, baseY)
        bodyPath.lineTo(left + carWidth * 0.06f, top + carHeight * 0.35f)
        bodyPath.lineTo(left + carWidth * 0.22f, top + carHeight * 0.35f)
        bodyPath.lineTo(left + carWidth * 0.33f, top)
        bodyPath.lineTo(left + carWidth * 0.68f, top)
        bodyPath.lineTo(left + carWidth * 0.78f, top + carHeight * 0.35f)
        bodyPath.lineTo(right, top + carHeight * 0.35f)
        bodyPath.lineTo(right, baseY)
        bodyPath.close()
        canvas.drawPath(bodyPath, body)
        val glassPath = Path()
        glassPath.moveTo(left + carWidth * 0.36f, top + carHeight * 0.08f)
        glassPath.lineTo(left + carWidth * 0.66f, top + carHeight * 0.08f)
        glassPath.lineTo(left + carWidth * 0.73f, top + carHeight * 0.32f)
        glassPath.lineTo(left + carWidth * 0.3f, top + carHeight * 0.32f)
        glassPath.close()
        canvas.drawPath(glassPath, glass)
        val wheel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val wheelRadius = carHeight * 0.38f
        canvas.drawCircle(left + carWidth * 0.24f, baseY, wheelRadius, wheel)
        canvas.drawCircle(left + carWidth * 0.76f, baseY, wheelRadius, wheel)
        val headlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(mix(palette.colors[2], Color.WHITE, 0.5f), 240)
        }
        canvas.drawCircle(right - carWidth * 0.02f, top + carHeight * 0.45f, h * 0.008f, headlight)
        val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                right, baseY - carHeight * 0.4f, right + w * 0.16f, baseY - carHeight * 0.4f,
                withAlpha(palette.colors[2], 80), Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(right, baseY - carHeight * 0.6f, right + w * 0.16f, baseY, beam)
    }

    internal fun vignette(canvas: Canvas, w: Int, h: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w / 2f, h / 2f, max(w, h) * 0.78f,
                intArrayOf(Color.TRANSPARENT, Color.argb(90, 0, 0, 0)),
                floatArrayOf(0.45f, 1f), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    }

    internal fun promptContains(prompt: String, vararg needles: String): Boolean {
        val text = prompt.lowercase()
        return needles.any { text.contains(it) }
    }

    internal fun withAlpha(color: Int, alpha: Int): Int = Color.argb(
        alpha.coerceIn(0, 255),
        Color.red(color), Color.green(color), Color.blue(color)
    )

    internal fun mix(first: Int, second: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(first) + (Color.red(second) - Color.red(first)) * t).toInt().coerceIn(0, 255),
            (Color.green(first) + (Color.green(second) - Color.green(first)) * t).toInt().coerceIn(0, 255),
            (Color.blue(first) + (Color.blue(second) - Color.blue(first)) * t).toInt().coerceIn(0, 255)
        )
    }
}
