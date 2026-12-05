package com.example.emptykeyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.PowerManager
import android.view.Choreographer
import kotlin.math.sin
import kotlin.random.Random

/** Виды анимированных обоев. */
internal object AnimatedWallpaperStyles {
    const val GRADIENT = "gradient"
    const val SNOW = "snow"
    const val RAIN = "rain"
    const val STARS = "stars"

    val ALL = listOf(GRADIENT, SNOW, RAIN, STARS)

    fun normalize(value: String?): String =
        if (value in ALL) value!! else GRADIENT
}

/** Ключ настройки: включены ли анимированные обои. По умолчанию выключены. */
internal const val PREF_ANIMATED_WALLPAPER = "animated_wallpaper"

/** Ключ настройки: вид анимации обоев. */
internal const val PREF_ANIMATED_WALLPAPER_STYLE = "animated_wallpaper_style"

/** Ключ настройки: режим экономии батареи для анимации. */
internal const val PREF_ANIMATED_BATTERY_SAVER = "animated_battery_saver"

/**
 * Живой фон клавиатуры: медленный градиент, снег, дождь или звёзды.
 *
 * Кадры идут через [Choreographer] только пока клавиатура на экране: сервис
 * вызывает [start] при показе окна и [stop] при его скрытии. Обычно 30 кадров
 * в секунду; в режиме экономии батареи — 15, а при системной экономии ещё
 * реже. Частицы живут в переиспользуемых массивах, в кадре ничего не
 * создаётся.
 */
internal class AnimatedWallpaperDrawable(
    context: Context,
    private val theme: KeyboardTheme,
    styleName: String,
    private val batterySaver: Boolean
) : Drawable() {

    private val style = AnimatedWallpaperStyles.normalize(styleName)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val random = Random(System.nanoTime())
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val choreographer = Choreographer.getInstance()

    private var shader: LinearGradient? = null
    private var shaderWidth = 0
    private var shaderHeight = 0

    private var running = false
    private var lastFrameNanos = 0L
    private var lastDrawNanos = 0L
    private var elapsed = 0f

    private var particlesX = FloatArray(0)
    private var particlesY = FloatArray(0)
    private var particlesSpeed = FloatArray(0)
    private var particlesSize = FloatArray(0)
    private var particlesPhase = FloatArray(0)
    private var particleCount = 0

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val target = frameIntervalNanos()
            val dt = if (lastFrameNanos == 0L) {
                0f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
            }
            lastFrameNanos = frameTimeNanos
            if (frameTimeNanos - lastDrawNanos >= target) {
                lastDrawNanos = frameTimeNanos
                elapsed += dt
                update(dt)
                invalidateSelf()
            }
            choreographer.postFrameCallback(this)
        }
    }

    fun start() {
        if (running) return
        running = true
        lastFrameNanos = 0L
        lastDrawNanos = 0L
        choreographer.postFrameCallback(frameCallback)
    }

    fun stop() {
        if (!running) return
        running = false
        choreographer.removeFrameCallback(frameCallback)
    }

    fun isRunning(): Boolean = running

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        shaderWidth = 0
        shaderHeight = 0
        buildShader()
        initParticles()
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        drawGradient(canvas)
        when (style) {
            AnimatedWallpaperStyles.SNOW -> drawSnow(canvas)
            AnimatedWallpaperStyles.RAIN -> drawRain(canvas)
            AnimatedWallpaperStyles.STARS -> drawStars(canvas)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        gradientPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        gradientPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private fun frameIntervalNanos(): Long {
        val powerSave = batterySaver || powerManager?.isPowerSaveMode == true
        return if (powerSave) {
            1_000_000_000L / 15L
        } else {
            1_000_000_000L / 30L
        }
    }

    /** Медленный градиент: цвета темы двигаются по диагонали. */
    private fun buildShader() {
        val width = bounds.width()
        val height = bounds.height()
        if (width <= 0 || height <= 0) {
            shader = null
            return
        }
        if (shader != null && shaderWidth == width && shaderHeight == height) return
        val background = theme.backgroundColor
        val accent = theme.accentColor
        val first = WallpaperTheme.mix(background, accent, 0.20f)
        val second = WallpaperTheme.mix(background, Color.BLACK, 0.18f)
        val third = WallpaperTheme.mix(background, accent, 0.42f)
        shader = LinearGradient(
            -width.toFloat(),
            0f,
            width.toFloat(),
            height.toFloat(),
            intArrayOf(first, second, third),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        shaderWidth = width
        shaderHeight = height
    }

    private fun drawGradient(canvas: Canvas) {
        val gradient = shader ?: return
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        val phase = (elapsed * 0.035f) % 1f
        matrix.setTranslate(
            (phase - 0.5f) * width * 0.55f,
            (phase - 0.5f) * height * 0.35f
        )
        gradient.setLocalMatrix(matrix)
        gradientPaint.shader = gradient
        canvas.drawRect(bounds, gradientPaint)
        gradientPaint.shader = null
    }

    private fun initParticles() {
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        if (width <= 0f || height <= 0f) {
            particleCount = 0
            return
        }
        particleCount = when (style) {
            AnimatedWallpaperStyles.SNOW -> if (batterySaver) 32 else 64
            AnimatedWallpaperStyles.RAIN -> if (batterySaver) 42 else 88
            AnimatedWallpaperStyles.STARS -> if (batterySaver) 46 else 90
            else -> 0
        }
        if (particleCount == 0) return
        if (particlesX.size < particleCount) {
            particlesX = FloatArray(particleCount)
            particlesY = FloatArray(particleCount)
            particlesSpeed = FloatArray(particleCount)
            particlesSize = FloatArray(particleCount)
            particlesPhase = FloatArray(particleCount)
        }
        for (index in 0 until particleCount) {
            when (style) {
                AnimatedWallpaperStyles.SNOW -> {
                    particlesX[index] = random.nextFloat() * width
                    particlesY[index] = random.nextFloat() * height
                    particlesSpeed[index] = 8f + random.nextFloat() * 18f
                    particlesSize[index] = 1.5f + random.nextFloat() * 2.6f
                    particlesPhase[index] = random.nextFloat() * 6.28f
                }
                AnimatedWallpaperStyles.RAIN -> {
                    particlesX[index] = random.nextFloat() * width * 1.2f
                    particlesY[index] = random.nextFloat() * height
                    particlesSpeed[index] = 130f + random.nextFloat() * 190f
                    particlesSize[index] = 6f + random.nextFloat() * 12f
                    particlesPhase[index] = random.nextFloat() * 6.28f
                }
                AnimatedWallpaperStyles.STARS -> {
                    particlesX[index] = random.nextFloat() * width
                    particlesY[index] = random.nextFloat() * height
                    particlesSpeed[index] = 0.2f + random.nextFloat() * 0.7f
                    particlesSize[index] = 0.8f + random.nextFloat() * 1.8f
                    particlesPhase[index] = random.nextFloat() * 6.28f
                }
            }
        }
    }

    private fun update(dt: Float) {
        if (particleCount == 0 || dt <= 0f) return
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        if (width <= 0f || height <= 0f) return
        when (style) {
            AnimatedWallpaperStyles.SNOW -> {
                for (index in 0 until particleCount) {
                    particlesY[index] += particlesSpeed[index] * dt
                    particlesX[index] += sin(elapsed * 0.7f + particlesPhase[index]) * 7f * dt
                    if (particlesY[index] > height + particlesSize[index]) {
                        particlesY[index] = -particlesSize[index]
                        particlesX[index] = random.nextFloat() * width
                    }
                    if (particlesX[index] < -4f) particlesX[index] = width + 4f
                    if (particlesX[index] > width + 4f) particlesX[index] = -4f
                }
            }
            AnimatedWallpaperStyles.RAIN -> {
                for (index in 0 until particleCount) {
                    particlesY[index] += particlesSpeed[index] * dt
                    particlesX[index] -= particlesSpeed[index] * 0.22f * dt
                    if (particlesY[index] > height + particlesSize[index] ||
                        particlesX[index] < -particlesSize[index]
                    ) {
                        particlesY[index] = -particlesSize[index]
                        particlesX[index] = random.nextFloat() * width * 1.3f
                    }
                }
            }
            AnimatedWallpaperStyles.STARS -> {
                for (index in 0 until particleCount) {
                    particlesX[index] += particlesSpeed[index] * dt
                    if (particlesX[index] > width + 2f) particlesX[index] = -2f
                }
            }
        }
    }

    private fun drawSnow(canvas: Canvas) {
        val color = WallpaperTheme.mix(theme.textColor, Color.WHITE, 0.7f)
        for (index in 0 until particleCount) {
            val twinkle = 0.65f + 0.35f * sin(elapsed * 1.4f + particlesPhase[index])
            paint.color = Color.argb(
                (190 * twinkle).toInt().coerceIn(0, 255),
                Color.red(color),
                Color.green(color),
                Color.blue(color)
            )
            canvas.drawCircle(
                particlesX[index],
                particlesY[index],
                particlesSize[index],
                paint
            )
        }
    }

    private fun drawRain(canvas: Canvas) {
        val color = WallpaperTheme.mix(theme.accentColor, Color.WHITE, 0.35f)
        paint.color = Color.argb(
            150,
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        paint.strokeWidth = 1.2f
        for (index in 0 until particleCount) {
            val length = particlesSize[index]
            canvas.drawLine(
                particlesX[index],
                particlesY[index],
                particlesX[index] + length * 0.22f,
                particlesY[index] - length,
                paint
            )
        }
        paint.strokeWidth = 0f
    }

    private fun drawStars(canvas: Canvas) {
        val color = WallpaperTheme.mix(theme.textColor, Color.WHITE, 0.5f)
        for (index in 0 until particleCount) {
            val twinkle = 0.5f + 0.5f * sin(elapsed * 1.1f + particlesPhase[index])
            paint.color = Color.argb(
                (55 + 180 * twinkle).toInt().coerceIn(0, 255),
                Color.red(color),
                Color.green(color),
                Color.blue(color)
            )
            canvas.drawCircle(
                particlesX[index],
                particlesY[index],
                particlesSize[index],
                paint
            )
        }
    }
}
