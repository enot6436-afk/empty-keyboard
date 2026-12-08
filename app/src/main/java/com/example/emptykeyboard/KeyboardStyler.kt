package com.example.emptykeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.TextView
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Параметры оформления клавиш.
 * Вынесены в начало файла, чтобы быстро подстроить вид нажатой клавиши.
 */
internal object KeyStyleTuning {
    /** Минимальная сила свечения нажатой клавиши при полной интенсивности. */
    const val PRESSED_GLOW_STRENGTH = 0.55f

    /** Насколько сильнее светится нажатая клавиша. */
    const val PRESSED_GLOW_BOOST = 1.6f

    /** Число слоёв тени под клавишей. */
    const val SHADOW_LAYERS = 3

    /** Шаг тени под клавишей, px. */
    const val SHADOW_STEP_PX = 2

    /** Прозрачность одного слоя тени. */
    const val SHADOW_ALPHA = 26

    /** Число слоёв свечения вокруг клавиши. */
    const val GLOW_LAYERS = 3

    /** Шаг свечения вокруг клавиши, px. */
    const val GLOW_STEP_PX = 2

    /** Прозрачность одного слоя свечения. */
    const val GLOW_ALPHA = 34

    /** Минимальная сила мягкого вертикального градиента клавиши. */
    const val MIN_GRADIENT_STRENGTH = 0.08f

    /** Насколько верх клавиши светлее низа при максимальной силе градиента. */
    const val GRADIENT_TOP_LIGHTEN = 0.20f

    /** Насколько низ клавиши темнее верха при максимальной силе градиента. */
    const val GRADIENT_BOTTOM_DARKEN = 0.22f

    /** Прозрачность «ряби» на нажатой клавише. */
    const val RIPPLE_ALPHA = 64

    /** Прозрачность искр на нажатой клавише. */
    const val SPARK_ALPHA = 200

    /** Радиус искры, px. */
    const val SPARK_RADIUS_PX = 3

    /** Насколько клавиша гаснет при «ряби». */
    const val RIPPLE_ALPHA_FACTOR = 0.88f

    /** Насколько клавиша гаснет при «искрах». */
    const val SPARKS_ALPHA_FACTOR = 0.6f

    /** Высота свечения при нажатии, px. */
    const val GLOW_ELEVATION_PX = 6
}

/**
 * Форма клавиши.
 *
 * Форма задаётся темой (`rounded`, `circle`, `square`, `hexagon`, `tombstone`).
 * Если тема оставила обычное скругление, а раскладка попросила «надгробье»
 * (`KeyShape.GRAVE`), рисуется надгробье.
 */
internal enum class CapShape { ROUNDED, CIRCLE, SQUARE, HEXAGON, TOMBSTONE }

/**
 * Фон клавиши.
 *
 * Рисует всё, что задаёт тема для одной клавиши: форму, мягкий вертикальный
 * градиент, обводку, тень, свечение, полупрозрачность стекла и мелкий символ
 * в правом верхнем углу (подсказка долгого нажатия).
 *
 * Фон собирается один раз при показе клавиатуры и дальше только показывается
 * готовым: в обработчике нажатия ничего не рисуется и не создаётся.
 */
internal class KeyCapDrawable(
    private val theme: KeyboardTheme,
    private val shape: CapShape,
    private val fillColor: Int,
    private val pressed: Boolean,
    private val pressedGlow: Float,
    private val gapPx: Int,
    private val radiusPx: Float,
    private val borderWidthPx: Float,
    private val hintText: String,
    private val hintColor: Int,
    private val hintSizePx: Float,
    private val typeface: Typeface?
) : Drawable() {

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val effectPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyRect = Rect()
    private val path = Path()
    private val scratchPath = Path()
    private var rippleShader: RadialGradient? = null

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        if (bodyRect.isEmpty) updateBodyRect()
        if (bodyRect.isEmpty) return

        drawShadow(canvas)
        drawGlow(canvas)
        drawBody(canvas)
        drawBorder(canvas)
        drawPressEffect(canvas)
        drawHint(canvas)
    }

    override fun onBoundsChange(bounds: Rect) {
        updateBodyRect()
    }

    /** Прозрачность фона не меняется: цвет задан темой. */
    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT

    override fun setAlpha(alpha: Int) {
        bodyPaint.alpha = alpha
    }

    /** Цветовой фильтр не применяется: цвет задан темой. */
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
    }

    /** Контур клавиши: по нему идёт тень от подъёма по Z. */
    override fun getOutline(outline: Outline) {
        if (bodyRect.isEmpty) updateBodyRect()
        if (bodyRect.isEmpty) return
        when (shape) {
            CapShape.CIRCLE -> outline.setOval(bodyRect.left, bodyRect.top, bodyRect.right, bodyRect.bottom)
            CapShape.SQUARE -> outline.setRect(bodyRect)
            else -> {
                val radius = cornerRadius()
                outline.setRoundRect(
                    bodyRect.left,
                    bodyRect.top,
                    bodyRect.right,
                    bodyRect.bottom,
                    radius
                )
            }
        }
    }

    /** Тело клавиши: всё поле кнопки минус зазор внутри. */
    private fun updateBodyRect() {
        bodyRect.set(bounds)
        if (gapPx > 0) bodyRect.inset(gapPx, gapPx, gapPx, gapPx)
        updateBodyShader()
        updateRippleShader()
    }

    /** Мягкий вертикальный градиент: верх светлее низа. */
    private fun updateBodyShader() {
        val strength = max(theme.key.gradientStrength, KeyStyleTuning.MIN_GRADIENT_STRENGTH)
        val top = lightenColor(fillColor, KeyStyleTuning.GRADIENT_TOP_LIGHTEN * strength)
        val bottom = darkenColor(fillColor, KeyStyleTuning.GRADIENT_BOTTOM_DARKEN * strength)
        bodyPaint.shader = LinearGradient(
            bodyRect.left.toFloat(),
            bodyRect.top.toFloat(),
            bodyRect.left.toFloat(),
            bodyRect.bottom.toFloat(),
            top,
            bottom,
            Shader.TileMode.CLAMP
        )
    }

    /** Радиальное пятно «ряби»: готовится один раз, а не в каждом кадре. */
    private fun updateRippleShader() {
        if (theme.effects.press != "ripple" || bodyRect.isEmpty) {
            rippleShader = null
            return
        }
        val color = theme.effects.color
        val radius = max(bodyRect.width(), bodyRect.height()) * 0.6f
        rippleShader = RadialGradient(
            bodyRect.exactCenterX(),
            bodyRect.exactCenterY(),
            radius,
            intArrayOf(
                Color.argb(
                    KeyStyleTuning.RIPPLE_ALPHA,
                    Color.red(color),
                    Color.green(color),
                    Color.blue(color)
                ),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
    }

    /** Тень под клавишей: несколько слоёв, каждый слабее предыдущего. */
    private fun drawShadow(canvas: Canvas) {
        val strength = theme.key.shadow
        if (strength <= 0f) return
        val offset = KeyStyleTuning.SHADOW_STEP_PX
        for (layer in KeyStyleTuning.SHADOW_LAYERS downTo 1) {
            val grow = offset * layer
            buildPath(expandedRect(grow), cornerRadius(), scratchPath)
            val fade = 1f - (layer - 1) / KeyStyleTuning.SHADOW_LAYERS.toFloat()
            effectPaint.color = Color.argb(
                (KeyStyleTuning.SHADOW_ALPHA * strength * fade).roundToInt().coerceIn(0, 255),
                0,
                0,
                0
            )
            canvas.save()
            canvas.translate(0f, offset.toFloat())
            canvas.drawPath(scratchPath, effectPaint)
            canvas.restore()
        }
    }

    /** Свечение вокруг клавиши: цвет акцента, нажатая клавиша светится сильнее. */
    private fun drawGlow(canvas: Canvas) {
        val themeStrength = theme.key.glow
        if (themeStrength <= 0f && !pressed) return
        val strength = if (pressed) {
            max(themeStrength, KeyStyleTuning.PRESSED_GLOW_STRENGTH * pressedGlow)
        } else {
            themeStrength
        }
        val boost = if (pressed) KeyStyleTuning.PRESSED_GLOW_BOOST else 1f
        val color = theme.colors.accent
        for (layer in KeyStyleTuning.GLOW_LAYERS downTo 1) {
            val grow = KeyStyleTuning.GLOW_STEP_PX * layer
            buildPath(expandedRect(grow), cornerRadius(), scratchPath)
            val fade = 1f - (layer - 1) / KeyStyleTuning.GLOW_LAYERS.toFloat()
            effectPaint.color = Color.argb(
                (KeyStyleTuning.GLOW_ALPHA * strength * boost * fade).roundToInt().coerceIn(0, 255),
                Color.red(color),
                Color.green(color),
                Color.blue(color)
            )
            canvas.drawPath(scratchPath, effectPaint)
        }
    }

    /** Корпус клавиши. */
    private fun drawBody(canvas: Canvas) {
        buildPath(bodyRect, cornerRadius(), path)
        bodyPaint.color = fillColor
        canvas.drawPath(path, bodyPaint)
    }

    /** Обводка клавиши: толщина и цвет из темы. */
    private fun drawBorder(canvas: Canvas) {
        if (borderWidthPx <= 0f) return
        borderPaint.color = theme.outlineColor and 0x33FFFFFF
        borderPaint.strokeWidth = borderWidthPx
        buildPath(bodyRect, cornerRadius(), path)
        canvas.drawPath(path, borderPaint)
    }

    /** Эффект нажатия из темы: «рябь» и «искры» видны только у нажатой клавиши. */
    private fun drawPressEffect(canvas: Canvas) {
        if (!pressed) return
        val color = theme.effects.color
        when (theme.effects.press) {
            "ripple" -> {
                val shader = rippleShader ?: return
                effectPaint.shader = shader
                val radius = max(bodyRect.width(), bodyRect.height()) * 0.6f
                canvas.drawCircle(bodyRect.exactCenterX(), bodyRect.exactCenterY(), radius, effectPaint)
                effectPaint.shader = null
            }
            "sparks" -> {
                effectPaint.color = Color.argb(
                    KeyStyleTuning.SPARK_ALPHA,
                    Color.red(color),
                    Color.green(color),
                    Color.blue(color)
                )
                val r = KeyStyleTuning.SPARK_RADIUS_PX.toFloat()
                val w = bodyRect.width().toFloat()
                val h = bodyRect.height().toFloat()
                canvas.drawCircle(bodyRect.left + w * 0.22f, bodyRect.top + h * 0.28f, r, effectPaint)
                canvas.drawCircle(bodyRect.left + w * 0.32f, bodyRect.top + h * 0.16f, r * 0.7f, effectPaint)
                canvas.drawCircle(bodyRect.left + w * 0.14f, bodyRect.top + h * 0.40f, r * 0.6f, effectPaint)
            }
        }
    }

    /** Мелкий символ долгого нажатия в правом верхнем углу клавиши. */
    private fun drawHint(canvas: Canvas) {
        if (hintText.isEmpty() || hintSizePx <= 0f) return
        // Символ не должен быть больше трети клавиши: иначе он налезает на подпись.
        val size = min(hintSizePx, bodyRect.height() * 0.42f)
        if (size <= 0f) return
        hintPaint.color = hintColor
        hintPaint.textSize = size
        hintPaint.typeface = typeface
        hintPaint.textAlign = Paint.Align.RIGHT
        val metrics = hintPaint.fontMetrics
        val baseline = bodyRect.top - metrics.top
        val right = bodyRect.right - size * 0.35f
        canvas.drawText(hintText, right, baseline, hintPaint)
    }

    /** Радиус скругления с учётом формы. */
    private fun cornerRadius(): Float {
        val limit = min(bodyRect.width(), bodyRect.height()) / 2f
        return min(radiusPx, limit).coerceAtLeast(0f)
    }

    /** Прямоугольник, расширенный на заданное число пикселей. */
    private fun expandedRect(grow: Int): Rect =
        Rect(bodyRect.left - grow, bodyRect.top - grow, bodyRect.right + grow, bodyRect.bottom + grow)

    /** Контур клавиши заданной формы. */
    private fun buildPath(rect: Rect, radius: Float, out: Path) {
        out.reset()
        val box = RectF(rect)
        when (shape) {
            CapShape.CIRCLE -> out.addOval(box, Path.Direction.CW)
            CapShape.SQUARE -> out.addRect(box, Path.Direction.CW)
            CapShape.HEXAGON -> {
                val w = box.width()
                val h = box.height()
                val inset = min(radius, w * 0.25f)
                val midY = box.top + h * 0.5f
                out.moveTo(box.left + inset, box.top + h * 0.22f)
                out.lineTo(box.right - inset, box.top + h * 0.22f)
                out.lineTo(box.right, midY)
                out.lineTo(box.right - inset, box.bottom - h * 0.22f)
                out.lineTo(box.left + inset, box.bottom - h * 0.22f)
                out.lineTo(box.left, midY)
                out.close()
            }
            CapShape.TOMBSTONE -> {
                val r = radius
                val bottom = min(r * 0.25f, min(box.width(), box.height()) * 0.12f)
                out.addRoundRect(
                    box,
                    floatArrayOf(r, r, r, r, bottom, bottom, bottom, bottom),
                    Path.Direction.CW
                )
            }
            CapShape.ROUNDED -> out.addRoundRect(box, radius, radius, Path.Direction.CW)
        }
    }
}

/**
 * Кэш фоновых картинок темы.
 *
 * Картинка читается один раз: из неё делается размытая и затемнённая
 * копия (оба действия уже сделаны в кэше), а из неё — центральный кроп
 * под размер клавиатуры. Готовые картинки переиспользуются: при каждом
 * показе клавиатуры ничего не декодируется заново.
 */
internal object ThemeBackgroundCache {

    /** Размер кэша исходных картинок. */
    private const val SOURCE_CACHE_SIZE = 4

    /** Размер кэша обрезанных картинок. */
    private const val CROP_CACHE_SIZE = 6

    private val sourceCache = LruCache<String, Bitmap>(SOURCE_CACHE_SIZE)
    private val cropCache = LruCache<String, Bitmap>(CROP_CACHE_SIZE)

    /** Очистка кэша фоновых картинок темы (для полного сброса). */
    fun clear() {
        sourceCache.evictAll()
        cropCache.evictAll()
    }

    /**
     * Исходная картинка темы: размытая и затемнённая.
     *
     * Возвращает `null`, если файла нет или он не читается: тема остаётся
     * рабочей, просто без картинки.
     */
    fun source(context: Context, theme: KeyboardTheme, fileName: String): Bitmap? {
        val name = fileName.trim()
        if (name.isEmpty()) return null
        val dim = theme.background.dim.coerceIn(0f, 1f)
        val blur = theme.background.blur.coerceIn(0f, 1f)
        val key = "$name|$dim|$blur"
        sourceCache.get(key)?.let { return it }
        val decoded = decode(context, name) ?: return null
        val prepared = prepare(decoded, dim, blur)
        sourceCache.put(key, prepared)
        return prepared
    }

    /**
     * Центральный кроп картинки под размер клавиатуры.
     *
     * Масштаб и смещения из темы двигают центр кропа: картинка остаётся
     * обрезанной по центру, но может быть увеличена или сдвинута.
     */
    fun cropped(
        source: Bitmap,
        sourceKey: String,
        width: Int,
        height: Int,
        background: ThemeBackground
    ): Bitmap {
        if (width <= 0 || height <= 0) return source
        val key = "$sourceKey|${background.scale}|${background.offsetX}|${background.offsetY}|$width x $height"
        cropCache.get(key)?.let { return it }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val scale = max(
            width.toFloat() / source.width.toFloat(),
            height.toFloat() / source.height.toFloat()
        ) * background.scale.coerceAtLeast(0.1f)
        val srcWidth = width / scale
        val srcHeight = height / scale
        val centerX = source.width / 2f + background.offsetX * source.width
        val centerY = source.height / 2f + background.offsetY * source.height
        val left = (centerX - srcWidth / 2f).coerceIn(0f, max(0f, source.width - srcWidth))
        val top = (centerY - srcHeight / 2f).coerceIn(0f, max(0f, source.height - srcHeight))
        val src = Rect(
            left.roundToInt(),
            top.roundToInt(),
            (left + srcWidth).roundToInt(),
            (top + srcHeight).roundToInt()
        )
        val dst = RectF(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(source, src, dst, paint)
        cropCache.put(key, out)
        return out
    }

    /** Читает картинку: сначала из встроенных тем, потом из папки пользователя. */
    private fun decode(context: Context, name: String): Bitmap? {
        try {
            context.assets.open("themes/$name").use { input ->
                return BitmapFactory.decodeStream(input)
            }
        } catch (_: Throwable) {
        }
        val userFile = File(context.filesDir, "themes/$name")
        if (userFile.isFile) {
            val bitmap = try { BitmapFactory.decodeFile(userFile.absolutePath) } catch (_: Throwable) { null }
            if (bitmap != null) return bitmap
        }
        val backgroundFile = File(context.filesDir, "backgrounds/$name")
        if (backgroundFile.isFile) {
            return try {
                BitmapFactory.decodeFile(backgroundFile.absolutePath)
            } catch (_: Throwable) {
                null
            }
        }
        return null
    }

    /** Размытие и затемнение — делаются один раз, до кэша. */
    private fun prepare(bitmap: Bitmap, dim: Float, blur: Float): Bitmap {
        var result = bitmap
        if (blur > 0f) {
            result = blurBitmap(result, blur)
        }
        if (dim > 0f) {
            result = dimBitmap(result, dim)
        }
        return result
    }

    /** Мягкое размытие: уменьшение и обратное увеличение с фильтрацией. */
    private fun blurBitmap(bitmap: Bitmap, amount: Float): Bitmap {
        val factor = 1f + amount * 12f
        val width = max(1, (bitmap.width / factor).roundToInt())
        val height = max(1, (bitmap.height / factor).roundToInt())
        val small = Bitmap.createScaledBitmap(bitmap, width, height, true)
        return Bitmap.createScaledBitmap(small, bitmap.width, bitmap.height, true)
    }

    /** Затемнение: чёрная полупрозрачная заливка поверх картинки. */
    private fun dimBitmap(bitmap: Bitmap, amount: Float): Bitmap {
        val out = try {
            bitmap.copy(Bitmap.Config.ARGB_8888, true)
        } catch (_: Throwable) {
            null
        } ?: return bitmap
        val canvas = Canvas(out)
        val paint = Paint().apply {
            color = Color.BLACK
            alpha = (amount * 255f).roundToInt().coerceIn(0, 255)
        }
        canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
        return out
    }
}

/**
 * Применение темы: цвета, фоны кнопок, фон клавиатуры и оформление пузыря подсказки.
 *
 * Все стили собираются здесь, один раз при показе клавиатуры: обработчик
 * нажатия только переключает готовые фоны и свойства кнопки.
 */
internal class KeyboardStyler(private val service: EmptyKeyboardService) {

    private companion object {
        /** Во сколько раз подсказка о свайпе мельче подписи пробела. */
        const val SWIPE_HINT_SIZE_SCALE = 0.6f
    }

    /** Затухание эффекта нажатия: своё для каждого вида эффекта. */
    private val pressInterpolator = DecelerateInterpolator()

    /** Шрифт темы: пересобирается только при смене темы. */
    private var typefaceKey: String? = null
    private var typefaceValue: Typeface? = null

    /** Фон пузыря над клавишей: собирается один раз на тему. */
    private var popupBackgroundKey: String? = null
    private var popupBackgroundValue: Drawable? = null

    /** Живой фон: пересобирается только при смене темы или настроек анимации. */
    private var animatedWallpaperKey: String? = null
    private var animatedWallpaperValue: AnimatedWallpaperDrawable? = null

    /** Режим регистра подписей, под которым собрана текущая клавиатура. */
    private var builtCapsMode: String? = null

    /** Версия оформления и корень, для которых тема уже применена. */
    private var appliedStyleRevision = -1
    private var appliedStyleRoot: View? = null

    /** Фоны клавиши Shift: два состояния, собираются один раз на тему. */
    private val shiftIdleBackgrounds = HashMap<Button, Pair<Drawable, Drawable>>()
    private val shiftActiveBackgrounds = HashMap<Button, Pair<Drawable, Drawable>>()
    private var shiftBackgroundsKey: String? = null

    /** Слушатель, который перерисовывает фон, когда меняется размер клавиатуры. */
    private var backgroundLayoutListener: View.OnLayoutChangeListener? = null

    /** Клавиатура, к которой подключён слушатель фона. */
    private var backgroundLayoutView: View? = null

    /** Размер, под который уже обрезан фон. */
    private var backgroundWidth = 0
    private var backgroundHeight = 0

    fun applyThemeToKeyboard() {
        // Повторный показ без изменений темы, обоев, эффектов и раскладки:
        // оформление уже собрано, второй проход по всем клавишам не нужен.
        val guardRoot = service.keyboardRoot
        if (guardRoot != null &&
            appliedStyleRevision == service.styleRevision &&
            appliedStyleRoot === guardRoot &&
            builtCapsMode == service.keyboardTheme.font.caps
        ) {
            return
        }
        try {
            applyWindowBackground()
            if (rebuildIfCapsChanged()) {
                // Клавиатура пересобрана под новый регистр подписей.
                Diag.d("KB", "keyboard rebuilt for caps mode")
            }
            val root = service.keyboardRoot ?: return
            applyKeyboardBackground(root)
            // Место системной панели снизу не занимаем: нижний ряд должен
            // оставаться выше зоны системных жестов.
            root.setPadding(0, 0, 0, service.lastBottomInsetPx)
            // Ряды прозрачные: фон клавиатуры виден целиком, капсулы лежат поверх.
            for (row in service.suggestionRows) {
                row.setBackgroundColor(Color.TRANSPARENT)
            }
            for (row in service.toolbarRows) {
                row.setBackgroundColor(Color.TRANSPARENT)
            }
            for (row in service.keyRowViews) {
                row.setBackgroundColor(Color.TRANSPARENT)
            }
            service.keyPopup.refreshTheme()
            for (entry in service.keyEntries) {
                refreshEntryBackgrounds(entry)
                applyKeyFont(entry.button, entry.spec)
                entry.button.setTextColor(keyTextColor(entry.spec))
                // Иконка глобуса подкрашивается цветом темы заново: спан
                // держит свой Drawable с собственным tint.
                if (entry.spec.type == KeyRole.LANG) applyGlobeIcon(entry.button, entry.spec)
                // Иконка Enter по действию поля: обновляется при каждом
                // показе клавиатуры без пересборки view.
                if (entry.spec.type == KeyRole.ENTER) applyEnterIcon(entry.button, entry.spec)
            }
            applySpaceCaptions()
            for (i in service.suggestionButtons.indices) {
                val b = service.suggestionButtons[i]
                val offset = i % 3
                // Перед обновлением слот сбрасывается: остались ли трансформации
                // от прошлой анимации — размер и положение всегда исходные.
                b.translationX = 0f
                b.translationY = 0f
                b.translationZ = 0f
                b.scaleX = 1f
                b.scaleY = 1f
                b.setTextColor(suggestionTextColor(offset == 1))
                applyKeyFont(b, suggestionSpec())
                if (i < service.suggestionBackgrounds.size) {
                    service.suggestionBackgrounds[i] =
                        makeSuggestionBackground(false) to makeSuggestionBackground(true)
                }
                applyThemedBackground(
                    b,
                    service.suggestionBackgrounds.getOrNull(i)?.let {
                        if (offset == 1) it.second else it.first
                    } ?: makeSuggestionBackground(offset == 1)
                )
            }
            for (b in service.clipboardButtons) {
                val open = service.clipboardPanel.isOpen(b)
                applyThemedBackground(b, makeSuggestionBackground(open))
                b.setImageTintList(android.content.res.ColorStateList.valueOf(clipboardIconTint(open)))
            }
            for (b in service.snippetButtons) {
                applyThemedBackground(b, makeSuggestionBackground(true))
                b.setTextColor(suggestionTextColor(true))
                applyKeyFont(b, suggestionSpec())
            }
            service.clipboardPanel.refreshAll()
            service.clipboardPanel.applyTheme()
            service.toolbar.applyTheme()
            service.voiceInput.applyTheme()
            service.translationPanel.applyTheme()
            service.replyPanel.applyTheme()
            service.emojiPanel.applyTheme()
            appliedStyleRevision = service.styleRevision
            appliedStyleRoot = service.keyboardRoot
        } catch (t: Throwable) {
            Diag.e("KB", "applyThemeToKeyboard failed", t)
        }
    }

    fun applyWindowBackground() {
        try {
            val window = service.getWindow().window ?: return
            val wallpaper = service.wallpaperAverageColor
            val color = wallpaper ?: service.keyboardTheme.backgroundColor
            // Само окно прозрачное: фон рисует корень клавиатуры. Если
            // система оставила окно выше содержимого, лишняя полоса сверху
            // не закрашивается и не выглядит пустым местом клавиатуры.
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            // На жест-навигации панель прозрачная: низ клавиатуры виден
            // под ней, и нет полосы пустого цвета под клавишами.
            window.navigationBarColor = if (service.isGestureNavigation()) {
                Color.TRANSPARENT
            } else {
                color
            }
        } catch (t: Throwable) {
            Diag.e("KB", "applyWindowBackground failed", t)
        }
    }

    /**
     * Фон клавиатуры: сплошной цвет, градиент или картинка.
     *
     * Картинка берётся из кэша (размытие и затемнение уже сделаны) и
     * обрезается по центру под размер клавиатуры. Если размер ещё неизвестен,
     * фон перерисовывается после раскладки.
     */
    fun applyKeyboardBackground(root: View) {
        try {
            backgroundWidth = root.width
            backgroundHeight = root.height
            root.background = buildKeyboardBackground(root.width, root.height)
            scheduleBackgroundUpdate(root)
        } catch (t: Throwable) {
            Diag.e("KB", "applyKeyboardBackground failed", t)
        }
    }

    /**
     * Регистр подписей изменился: клавиатура пересобирается, чтобы подписи
     * клавиш были в новом регистре.
     *
     * Пересборка идёт при показе клавиатуры, а не в обработчике нажатия.
     */
    private fun rebuildIfCapsChanged(): Boolean {
        val caps = service.keyboardTheme.font.caps
        val built = builtCapsMode
        if (built == null || built == caps) return false
        return try {
            val newRoot = service.viewBuilder.createKeyboardView()
            service.keyboardRoot = newRoot
            service.setInputView(newRoot)
            true
        } catch (t: Throwable) {
            Diag.e("KB", "keyboard rebuild failed", t)
            false
        }
    }

    /** Фон по теме: solid, gradient или image. */
    private fun buildKeyboardBackground(width: Int, height: Int): Drawable {
        val theme = service.keyboardTheme
        // Живой фон важнее обоев и темы: он и есть выбранные обои.
        animatedWallpaperBackground()?.let { return it }
        // Обои важнее темы: картинка лежит под всеми клавишами.
        wallpaperBackground(width, height)?.let { return it }
        return when (theme.background.type) {
            "gradient" -> gradientBackground(theme)
            "image" -> imageBackground(theme, width, height) ?: solidBackground(theme)
            else -> solidBackground(theme)
        }
    }

    /**
     * Анимированные обои: градиент, снег, дождь или звёзды.
     *
     * Фон один на клавиатуру и пересобирается только при смене темы или
     * настроек анимации. Сервис сам запускает и останавливает кадры по
     * видимости окна клавиатуры.
     */
    private fun animatedWallpaperBackground(): AnimatedWallpaperDrawable? {
        if (!service.animatedWallpaperEnabled) {
            animatedWallpaperValue?.stop()
            animatedWallpaperValue = null
            animatedWallpaperKey = null
            service.installAnimatedWallpaper(null)
            return null
        }
        val theme = service.keyboardTheme
        val key = theme.id + ":" + service.animatedWallpaperStyle + ":" +
            service.animatedWallpaperBatterySaver
        val cached = animatedWallpaperValue
        if (cached != null && animatedWallpaperKey == key) {
            service.installAnimatedWallpaper(cached)
            return cached
        }
        cached?.stop()
        val created = AnimatedWallpaperDrawable(
            service,
            theme,
            service.animatedWallpaperStyle,
            service.animatedWallpaperBatterySaver
        )
        animatedWallpaperKey = key
        animatedWallpaperValue = created
        service.installAnimatedWallpaper(created)
        return created
    }

    /**
     * Фон-обои: картинка из приватной папки, обрезанная под размер
     * клавиатуры.
     *
     * Масштаб и смещения обоев двигают кроп так же, как в превью
     * приложения, поэтому картинка выглядит одинаково в обоих местах.
     */
    private fun wallpaperBackground(width: Int, height: Int): Drawable? {
        val settings = service.wallpaperSettings ?: return null
        val bitmap = service.wallpaperBitmap ?: return null
        val targetWidth = if (width > 0) {
            width
        } else {
            service.resources.displayMetrics.widthPixels
        }
        val targetHeight = if (height > 0) {
            height
        } else {
            service.resources.displayMetrics.heightPixels / 3
        }
        val cropped = WallpaperCache.cropped(
            bitmap,
            settings,
            targetWidth,
            targetHeight
        )
        return fillBitmapDrawable(cropped)
    }

    /**
     * BitmapDrawable, который только заполняет вид и не задаёт его размер.
     *
     * `View` учитывает `Drawable.getMinimumHeight()` фона в
     * `getSuggestedMinimumHeight()`. У BitmapDrawable это высота картинки,
     * поэтому клавиатура с обоями не могла стать ниже уже нарисованного
     * фона: после закрытия панели буфера окно оставалось высоким, а снизу
     * была пустая полоса. Обои должны заполнять клавиатуру, а не
     * диктовать ей высоту.
     */
    private fun fillBitmapDrawable(bitmap: Bitmap): BitmapDrawable =
        object : BitmapDrawable(service.resources, bitmap) {
            init {
                gravity = Gravity.FILL
            }

            override fun getIntrinsicWidth(): Int = -1

            override fun getIntrinsicHeight(): Int = -1

            override fun getMinimumWidth(): Int = 0

            override fun getMinimumHeight(): Int = 0
        }

    /** Сплошной фон: цвет темы. */
    private fun solidBackground(theme: KeyboardTheme): Drawable =
        ColorDrawable(theme.backgroundColor)

    /** Градиентный фон: цвета и угол из темы. */
    private fun gradientBackground(theme: KeyboardTheme): Drawable {
        val colors = theme.background.colors.ifEmpty { listOf(theme.backgroundColor) }
        val drawable = GradientDrawable()
        drawable.orientation = gradientOrientation(theme.background.angle)
        drawable.setColors(colors.map { it }.toIntArray())
        return drawable
    }

    /** Фон-картинка: кэш, центральный кроп под размер клавиатуры. */
    private fun imageBackground(theme: KeyboardTheme, width: Int, height: Int): Drawable? {
        val name = theme.background.imageFile.trim()
        if (name.isEmpty()) return null
        val source = ThemeBackgroundCache.source(service, theme, name) ?: return null
        val targetWidth = if (width > 0) {
            width
        } else {
            service.resources.displayMetrics.widthPixels
        }
        val targetHeight = if (height > 0) {
            height
        } else {
            service.resources.displayMetrics.heightPixels / 3
        }
        val cropped = ThemeBackgroundCache.cropped(
            source = source,
            sourceKey = "$name|${theme.background.dim.coerceIn(0f, 1f)}|" +
                "${theme.background.blur.coerceIn(0f, 1f)}",
            width = targetWidth,
            height = targetHeight,
            background = theme.background
        )
        return fillBitmapDrawable(cropped)
    }

    /** Угол градиента: 0 — сверху вниз, 90 — слева направо. */
    private fun gradientOrientation(angle: Int): GradientDrawable.Orientation {
        val normalized = ((angle % 360) + 360) % 360
        return when (normalized) {
            45 -> GradientDrawable.Orientation.TR_BL
            90 -> GradientDrawable.Orientation.LEFT_RIGHT
            135 -> GradientDrawable.Orientation.BR_TL
            180 -> GradientDrawable.Orientation.BOTTOM_TOP
            225 -> GradientDrawable.Orientation.BL_TR
            270 -> GradientDrawable.Orientation.RIGHT_LEFT
            315 -> GradientDrawable.Orientation.TL_BR
            else -> GradientDrawable.Orientation.TOP_BOTTOM
        }
    }

    /**
     * Фон перерисовывается, когда меняется размер клавиатуры: картинка
     * обрезается по центру под новый размер.
     */
    private fun scheduleBackgroundUpdate(root: View) {
        try {
            val oldView = backgroundLayoutView
            val oldListener = backgroundLayoutListener
            if (oldView != null && oldListener != null && oldView !== root) {
                oldView.removeOnLayoutChangeListener(oldListener)
            }
            if (oldView === root && oldListener != null) {
                root.removeOnLayoutChangeListener(oldListener)
            }
            val listener = object : View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View,
                    l: Int,
                    t: Int,
                    r: Int,
                    b: Int,
                    oldLeft: Int,
                    oldTop: Int,
                    oldRight: Int,
                    oldBottom: Int
                ) {
                    if (v.width <= 0 || v.height <= 0) return
                    if (v.width == backgroundWidth && v.height == backgroundHeight) return
                    backgroundWidth = v.width
                    backgroundHeight = v.height
                    v.background = buildKeyboardBackground(v.width, v.height)
                }
            }
            backgroundLayoutView = root
            backgroundLayoutListener = listener
            root.addOnLayoutChangeListener(listener)
        } catch (t: Throwable) {
            Diag.e("KB", "background layout listener failed", t)
        }
    }

    /**
     * Фон кнопки из темы: без системной подкраски.
     *
     * Кнопка берёт подкраску из системной темы, а цвета темы оформления
     * должны быть ровно такими, какие заданы в пакете темы.
     */
    fun applyThemedBackground(view: View, drawable: Drawable) {
        try {
            view.backgroundTintList = null
            view.background = drawable
        } catch (t: Throwable) {
            Diag.e("KB", "applyThemedBackground failed", t)
        }
    }

    /**
     * Фоны клавиши: обычный и нажатый.
     *
     * Оба собираются здесь, при показе клавиатуры: обработчик нажатия только
     * переключает их.
     */
    fun refreshEntryBackgrounds(entry: KeyEntry) {
        try {
            if (entry.spec.type == KeyRole.SHIFT) {
                val pair = shiftBackgroundsFor(entry)
                entry.backgroundNormal = pair.first
                entry.backgroundPressed = pair.second
            } else {
                entry.backgroundNormal = makeKeyBackground(entry.spec, false)
                entry.backgroundPressed = makeKeyBackground(entry.spec, true)
            }
            applyThemedBackground(entry.button, entry.backgroundNormal ?: return)
        } catch (t: Throwable) {
            Diag.e("KB", "failed to cache key background", t)
        }
    }

    /**
     * Фоны клавиши Shift: два состояния (не нажата и нажата) собираются один
     * раз и дальше переиспользуются.
     *
     * Иначе каждое нажатие Shift рисовало бы фоны заново прямо в обработчике
     * нажатия.
     */
    private fun shiftBackgroundsFor(entry: KeyEntry): Pair<Drawable, Drawable> {
        val theme = service.keyboardTheme
        val key = theme.id + ":" + theme.serviceKeyColor + ":" + theme.accentColor + ":" +
            theme.key.radius + ":" + theme.key.borderWidth
        if (shiftBackgroundsKey != key) {
            shiftIdleBackgrounds.clear()
            shiftActiveBackgrounds.clear()
            shiftBackgroundsKey = key
        }
        val cache = if (service.shiftActive) shiftActiveBackgrounds else shiftIdleBackgrounds
        val cached = cache[entry.button]
        if (cached != null) return cached
        val active = service.shiftActive
        val pair = makeKeyBackground(entry.spec, false, active) to
            makeKeyBackground(entry.spec, true, active)
        cache[entry.button] = pair
        return pair
    }

    fun themeCornerRadiusPx(): Float =
        when (service.keyboardTheme.shape) {
            "circle" -> service.dp(28).toFloat()
            "square" -> 0f
            else -> service.dp(service.keyboardTheme.cornerRadius.toInt()).toFloat()
        }

    /** Радиус капсулы: половина высоты кнопки строки подсказок (44dp). */
    fun capsuleRadiusPx(): Float = service.dp(22).toFloat()

    fun keyTextColor(spec: KeySpec): Int {
        val manual = spec.textColor?.trim()?.takeIf { it.isNotEmpty() }
        val preferred = manual?.let { parseColorOrNull(it) } ?: defaultKeyTextColor(spec)
        return Contrast.readableOn(visibleKeyColor(spec), preferred)
    }

    /**
     * Цвет клавиши так, как его видит человек.
     *
     * Прозрачная клавиша подмешана к картинке под ней: текст подбирается
     * под этот смешанный фон, иначе подписи могли бы не читаться.
     */
    private fun visibleKeyColor(spec: KeySpec): Int {
        val base = keyBackgroundColor(spec)
        val transparency = service.wallpaperSettings?.safeKeyTransparency() ?: 0
        if (transparency <= 0) return base
        val behind = service.wallpaperAverageColor ?: return base
        return WallpaperTheme.mix(behind, base, (100 - transparency) / 100f)
    }

    /**
     * Цвет клавиши с учётом прозрачности.
     *
     * Прозрачность стекла из темы и прозрачность обоев складываются: чем
     * прозрачнее клавиша, тем больше картинки видно сквозь неё.
     */
    private fun keyFillColor(color: Int): Int {
        val theme = service.keyboardTheme
        val glass = theme.key.glassAlpha.coerceIn(0, ThemeDefaults.MAX_GLASS_ALPHA)
        val themeAlpha = if (glass > 0) (255 * glass / 100).coerceIn(0, 255) else 255
        val transparency = service.wallpaperSettings?.safeKeyTransparency() ?: 0
        val alpha = (
            Color.alpha(color) * (themeAlpha / 255f) * ((100 - transparency) / 100f)
            ).roundToInt().coerceIn(0, 255)
        if (alpha >= 255) return color
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    /**
     * Фон клавиши без нажатия: заданный в раскладке или цвет темы по роли.
     * Один источник для фона и для текста на нём.
     */
    fun keyBackgroundColor(spec: KeySpec, shiftActive: Boolean = service.shiftActive): Int {
        val manual = spec.backgroundColor
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { parseColorOrNull(it) }
        if (manual != null) return manual
        return roleBackgroundColor(spec.type, shiftActive)
    }

    /** Фон клавиши по её роли: акцент у Enter и нажатого Shift. */
    private fun roleBackgroundColor(type: KeyRole, shiftActive: Boolean = service.shiftActive): Int {
        val theme = service.keyboardTheme
        return when (type) {
            KeyRole.ENTER -> theme.accentColor
            KeyRole.SHIFT -> if (shiftActive) theme.accentColor else theme.serviceKeyColor
            KeyRole.SERVICE, KeyRole.SPACE, KeyRole.LANG -> theme.serviceKeyColor
            KeyRole.DIGIT -> theme.digitKeyColor
            else -> theme.letterKeyColor
        }
    }

    /** Цвет подписи клавиши по умолчанию: служебные клавиши светлее остальных. */
    private fun defaultKeyTextColor(spec: KeySpec): Int {
        val theme = service.keyboardTheme
        return when (spec.type) {
            KeyRole.SERVICE, KeyRole.SPACE, KeyRole.SHIFT, KeyRole.LANG -> theme.serviceTextColor
            else -> theme.textColor
        }
    }

    /**
     * Цвет подсказки: боковые слоты лежат на фоне капсулы, средний — на акценте.
     * В обоих случаях текст берётся тот, что читается на своём фоне.
     */
    fun suggestionTextColor(center: Boolean): Int {
        val theme = service.keyboardTheme
        return if (center) {
            ThemeSurfaces.suggestionCenter(theme).text
        } else {
            ThemeSurfaces.suggestionSide(theme).text
        }
    }

    /** Цвет подписи в пузыре над клавишей. */
    fun popupTextColor(): Int = ThemeSurfaces.popup(service.keyboardTheme).text

    /**
     * Фон пузыря над клавишей.
     *
     * Собирается один раз на тему и переиспользуется: при каждом нажатии
     * новый фон не создаётся.
     */
    fun makePopupBackground(): Drawable {
        val theme = service.keyboardTheme
        val key = theme.id + ":" + theme.serviceKeyColor + ":" + theme.outlineColor +
            ":" + theme.key.borderWidth + ":" + theme.key.radius
        val cachedKey = popupBackgroundKey
        val cached = popupBackgroundValue
        if (cached != null && cachedKey == key) return cached
        val shape = GradientDrawable().apply {
            setColor(theme.serviceKeyColor)
            cornerRadius = themeCornerRadiusPx()
            val stroke = theme.key.borderWidth.toInt().coerceAtLeast(0)
            if (stroke > 0) {
                setStroke(service.dp(stroke), theme.outlineColor)
            }
        }
        popupBackgroundKey = key
        popupBackgroundValue = shape
        return shape
    }

    /** Цвет подписи в меню альтернатив. */
    fun altMenuTextColor(): Int = ThemeSurfaces.altMenu(service.keyboardTheme).text

    /** Цвет текста на фоне служебной клавиши. */
    fun serviceTextOnService(): Int = ThemeSurfaces.service(service.keyboardTheme).text

    /** Цвет текста на акцентном фоне: кнопки панелей и закреплённые элементы. */
    fun accentTextColor(): Int = ThemeSurfaces.voiceStop(service.keyboardTheme).text

    /** Цвет текста на фоне строки подсказок: значки и подписи панелей. */
    fun rowTextColor(): Int = ThemeSurfaces.voiceLabel(service.keyboardTheme).text

    /** Цвет текста элемента списка панели. */
    fun listItemTextColor(): Int = ThemeSurfaces.translationItem(service.keyboardTheme).text

    fun parseColorOrNull(value: String): Int? = try {
        Color.parseColor(value.trim())
    } catch (_: Throwable) {
        null
    }

    /**
     * Фон кнопок строки подсказок: капсулы, средняя — акцентная.
     */
    fun makeSuggestionBackground(main: Boolean): Drawable {
        val shape = GradientDrawable().apply {
            setColor(
                if (main) service.keyboardTheme.accentColor else service.keyboardTheme.suggestionBarColor
            )
            cornerRadius = capsuleRadiusPx()
        }
        return withGap(shape)
    }

    /** Фон кнопок панели буфера обмена: «Вставить текущее» и «Очистить всё». */
    fun makeClipboardButtonBackground(): Drawable {
        val shape = GradientDrawable().apply {
            setColor(service.keyboardTheme.serviceKeyColor)
            cornerRadius = capsuleRadiusPx()
            setStroke(
                (service.keyboardTheme.gap.coerceAtLeast(0f) / 2f).toInt().coerceAtLeast(0),
                service.keyboardTheme.outlineColor and 0x33FFFFFF
            )
        }
        return withGap(shape)
    }

    /** Фон капсулы скопированного текста: акцент темы с прозрачностью 20%. */
    fun makeClipboardCapsuleBackground(): Drawable {
        val theme = service.keyboardTheme
        val shape = GradientDrawable().apply {
            setColor((theme.accentColor and 0x00FFFFFF) or 0x33000000)
            cornerRadius = capsuleRadiusPx()
        }
        return withGap(shape)
    }

    /** Фон элемента списка: закреплённый элемент выделяется цветом темы. */
    fun makeClipboardItemBackground(pinned: Boolean): Drawable {
        val theme = service.keyboardTheme
        val shape = GradientDrawable().apply {
            setColor(if (pinned) theme.accentColor else theme.serviceKeyColor)
            cornerRadius = capsuleRadiusPx()
            setStroke(
                (theme.gap.coerceAtLeast(0f) / 2f).toInt().coerceAtLeast(0),
                theme.outlineColor and 0x33FFFFFF
            )
        }
        return withGap(shape)
    }

    /** Цвет значка буфера: на закрытой кнопке светлый, на открытой тёмный. */
    fun clipboardIconTint(open: Boolean): Int {
        val theme = service.keyboardTheme
        return if (open) {
            ThemeSurfaces.clipboardIconOpen(theme).text
        } else {
            ThemeSurfaces.clipboardIcon(theme).text
        }
    }

    /** Цвет значка микрофона: во время записи тёмный на акцентном фоне. */
    fun voiceIconTint(recording: Boolean): Int {
        val theme = service.keyboardTheme
        return if (recording) {
            ThemeSurfaces.voiceIconOpen(theme).text
        } else {
            ThemeSurfaces.voiceIcon(theme).text
        }
    }

    /** Цвет значка эмодзи: на открытой панели тёмный, на закрытой светлый. */
    fun emojiIconTint(open: Boolean): Int {
        val theme = service.keyboardTheme
        return if (open) {
            ThemeSurfaces.emojiIconOpen(theme).text
        } else {
            ThemeSurfaces.emojiIcon(theme).text
        }
    }

    /** Цвет значка перевода: на открытой панели тёмный, на закрытой светлый. */
    fun translationIconTint(open: Boolean): Int {
        val theme = service.keyboardTheme
        return if (open) {
            ThemeSurfaces.translationIconOpen(theme).text
        } else {
            ThemeSurfaces.translationIcon(theme).text
        }
    }

    /** Цвет значка ответа: на открытой панели тёмный, на закрытой светлый. */
    fun replyIconTint(open: Boolean): Int {
        val theme = service.keyboardTheme
        return if (open) {
            ThemeSurfaces.replyIconOpen(theme).text
        } else {
            ThemeSurfaces.replyIcon(theme).text
        }
    }

    /** Цвет значка верхней панели: на фоне строки подсказок. */
    fun toolbarIconTint(): Int = ThemeSurfaces.toolbarIcon(service.keyboardTheme).text

    /** Фон кнопки «Отменить» в панели перевода: акцентный цвет темы. */
    fun makeTranslationUndoBackground(): Drawable {
        val shape = GradientDrawable().apply {
            setColor(service.keyboardTheme.accentColor)
            cornerRadius = capsuleRadiusPx()
            setStroke(
                (service.keyboardTheme.gap.coerceAtLeast(0f) / 2f).toInt().coerceAtLeast(0),
                service.keyboardTheme.outlineColor and 0x33FFFFFF
            )
        }
        return withGap(shape)
    }

    /** Фон элемента списка языков в панели перевода. */
    fun makeTranslationItemBackground(): Drawable {
        val theme = service.keyboardTheme
        val shape = GradientDrawable().apply {
            setColor(theme.serviceKeyColor)
            cornerRadius = capsuleRadiusPx()
            setStroke(
                (theme.gap.coerceAtLeast(0f) / 2f).toInt().coerceAtLeast(0),
                theme.outlineColor and 0x33FFFFFF
            )
        }
        return withGap(shape)
    }

    /** Фон кнопки остановки записи: акцентный цвет темы. */
    fun makeVoiceStopBackground(): Drawable {
        val shape = GradientDrawable().apply {
            setColor(service.keyboardTheme.accentColor)
            cornerRadius = capsuleRadiusPx()
            setStroke(
                (service.keyboardTheme.gap.coerceAtLeast(0f) / 2f).toInt().coerceAtLeast(0),
                service.keyboardTheme.outlineColor and 0x33FFFFFF
            )
        }
        return withGap(shape)
    }

    /**
     * Фон клавиши: форма, градиент, обводка, тень, свечение и стекло.
     *
     * Зазор рисуется внутри фона: кнопка занимает всю ячейку, поэтому между
     * клавишами не остаётся зон, где касание ничего не нажимает.
     *
     * Нажатая клавиша берёт фон keyFillPressed из темы, а свечение вокруг
     * рисуется акцентом; сила свечения задаётся интенсивностью подсветки.
     */
    fun makeKeyBackground(
        spec: KeySpec,
        pressed: Boolean,
        shiftActive: Boolean = service.shiftActive
    ): Drawable {
        val theme = service.keyboardTheme
        val fill = if (pressed) {
            keyFillColor(theme.pressedColor)
        } else {
            keyFillColor(keyBackgroundColor(spec, shiftActive))
        }
        val gapPx = spec.rowGap?.let {
            service.dp(it.toInt().coerceIn(0, 16))
        } ?: service.gapPx()
        return KeyCapDrawable(
            theme = theme,
            shape = capShape(spec),
            fillColor = fill,
            pressed = pressed,
            pressedGlow = service.fxIntensityOf(KeyboardAnimationStyles.HIGHLIGHT) / 100f,
            gapPx = gapPx,
            radiusPx = themeCornerRadiusPx(),
            borderWidthPx = dpf(theme.key.borderWidth.coerceAtLeast(0f)),
            hintText = if (theme.hints.show && service.keySymbolsEnabled) keyHintText(spec) else "",
            hintColor = theme.hints.color,
            hintSizePx = dpf(theme.hints.size.coerceIn(8f, 32f)),
            typeface = themeTypeface()
        )
    }

    /** Фон клавиши по роли: используется в меню альтернатив. */
    fun makeKeyBackground(type: KeyRole, pressed: Boolean): Drawable =
        makeKeyBackground(KeySpec(label = "", weight = 1f, type = type), pressed)

    /** Форма клавиши: тема задаёт форму, раскладка может попросить надгробье. */
    private fun capShape(spec: KeySpec): CapShape {
        if (spec.shapeCustom) {
            return when (spec.shape) {
                KeyShape.SQUARE -> CapShape.SQUARE
                KeyShape.CIRCLE -> CapShape.CIRCLE
                KeyShape.GRAVE -> CapShape.TOMBSTONE
                KeyShape.ROUNDED -> CapShape.ROUNDED
            }
        }
        return when (service.keyboardTheme.shape) {
            "circle" -> CapShape.CIRCLE
            "square" -> CapShape.SQUARE
            "hexagon" -> CapShape.HEXAGON
            "tombstone" -> CapShape.TOMBSTONE
            else -> CapShape.ROUNDED
        }
    }

    /**
     * Зазор вокруг клавиши рисуется внутри её фона: сама кнопка занимает всю ячейку,
     * поэтому между клавишами не остаётся зон, где касание ничего не нажимает.
     */
    private fun withGap(drawable: Drawable): Drawable {
        val gap = service.gapPx()
        if (gap <= 0) return drawable
        return InsetDrawable(drawable, gap, gap, gap, gap)
    }

    // ---------- Шрифт ----------

    /**
     * Шрифт темы: семейство и начертание.
     *
     * Шрифт один на всю клавиатуру и пересобирается только при смене темы.
     */
    fun themeTypeface(): Typeface {
        val font = service.keyboardTheme.font
        val key = font.family + ":" + font.weight
        val cachedKey = typefaceKey
        val cached = typefaceValue
        if (cachedKey == key && cached != null) return cached
        val created = createTypeface(font.family, font.weight)
        typefaceKey = key
        typefaceValue = created
        return created
    }

    /** Семейство и начертание шрифта темы. */
    private fun createTypeface(family: String, weight: Int): Typeface {
        val base = when (family) {
            "mono" -> Typeface.MONOSPACE
            "rounded" -> Typeface.create("sans-serif-rounded", Typeface.NORMAL)
            "serif" -> Typeface.SERIF
            "medium" -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.DEFAULT
        }
        val bold = weight >= 600
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, weight.coerceIn(100, 900), false)
        } else {
            Typeface.create(base, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    /** Шрифт и размер подписи клавиши: семейство, начертание и масштаб из темы. */
    fun applyKeyFont(view: TextView, spec: KeySpec) {
        try {
            val theme = service.keyboardTheme
            view.typeface = themeTypeface()
            view.setTextSize(
                TypedValue.COMPLEX_UNIT_SP,
                (spec.fontSize * theme.font.sizeScale).coerceIn(8f, 72f)
            )
            view.isAllCaps = false
            view.includeFontPadding = false
            view.setPadding(0, 0, 0, 0)
            view.minHeight = 0
            view.minimumHeight = 0
            view.gravity = Gravity.CENTER
        } catch (t: Throwable) {
            Diag.e("KB", "applyKeyFont failed", t)
        }
    }

    /**
     * Регистр подписи по теме: `upper` — всегда заглавные, `lower` — всегда
     * строчные, `shift` — регист ведёт клавиша Shift.
     */
    fun displayLabel(label: String): String = when (service.keyboardTheme.font.caps) {
        "upper" -> label.uppercase()
        "lower" -> label.lowercase()
        else -> label
    }

    /** Подпись клавиши с учётом регистра темы (только для букв). */
    fun themedSpec(spec: KeySpec): KeySpec {
        if (spec.type != KeyRole.LETTER) return spec
        val caps = service.keyboardTheme.font.caps
        if (caps != "upper" && caps != "lower") return spec
        return spec.copy(
            label = displayLabel(spec.label),
            shiftLabel = displayLabel(spec.shiftLabel)
        )
    }

    /** Запомнить режим регистра, под которым собрана клавиатура. */
    fun noteBuiltCapsMode(mode: String) {
        builtCapsMode = mode
    }

    // ---------- Пробел ----------

    /**
     * Подпись пробела: `‹ Русский ›` с языком текущей раскладки.
     *
     * Стрелки по краям — вдвое прозрачнее текста, чтобы читать язык, а не
     * стрелки. На страницах символов имени языка нет, там остаётся подпись
     * из темы. Если сейчас показывается подсказка о свайпе, под подписью
     * лежит вторая строка мелким шрифтом.
     */
    fun spaceCaption(spec: KeySpec): CharSequence {
        val theme = service.keyboardTheme
        val label = theme.space.label.trim()
        val language = languageName(spec)
        val main: CharSequence = if (language.isNotEmpty()) {
            dimmedLanguageCaption(language, spec)
        } else {
            label.ifBlank { spec.label }
        }
        if (!service.spaceSwipeHintVisible) return main
        val color = keyTextColor(spec)
        val dimmed = halfAlphaColor(color)
        val builder = SpannableStringBuilder(main).append('\n')
        val hintStart = builder.length
        builder.append(service.getString(R.string.space_swipe_hint))
        builder.setSpan(
            RelativeSizeSpan(SWIPE_HINT_SIZE_SCALE),
            hintStart,
            builder.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        builder.setSpan(
            ForegroundColorSpan(dimmed),
            hintStart,
            builder.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return builder
    }

    /** Подпись языка, у которой стрелки по краям вдвое прозрачнее текста. */
    private fun dimmedLanguageCaption(language: String, spec: KeySpec): SpannableString {
        val text = "‹ $language ›"
        val spannable = SpannableString(text)
        val dimmed = halfAlphaColor(keyTextColor(spec))
        spannable.setSpan(ForegroundColorSpan(dimmed), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        spannable.setSpan(
            ForegroundColorSpan(dimmed),
            text.length - 1,
            text.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return spannable
    }

    /** Тот же цвет с половиной прозрачности. */
    private fun halfAlphaColor(color: Int): Int = Color.argb(
        Color.alpha(color) / 2,
        Color.red(color),
        Color.green(color),
        Color.blue(color)
    )

    /** Имя языка по подписи или идентификатору клавиши пробела. */
    private fun languageName(spec: KeySpec): String = when {
        spec.id.startsWith("ru_") || spec.label == "Русский" -> "Русский"
        spec.id.startsWith("en_") || spec.label == "English" -> "English"
        else -> ""
    }

    /** Подписи пробелов обновляются при показе клавиатуры. */
    internal fun applySpaceCaptions() {
        for (entry in service.keyEntries) {
            if (entry.spec.type != KeyRole.SPACE) continue
            try {
                entry.button.text = spaceCaption(entry.spec)
            } catch (t: Throwable) {
                Diag.e("KB", "space caption failed", t)
            }
        }
    }

    // ---------- Клавиша-глобус ----------

    /**
     * Иконка глобуса на клавише языка.
     *
     * Иконка живёт в ImageView поверх кнопки (его создаёт сборщик вида):
     * после применения стиля клавиши drawable ставится заново через
     * setImageDrawable и подкрашивается setColorFilter цветом, который
     * читается на фоне клавиши.
     */
    fun applyGlobeIcon(button: Button, spec: KeySpec) {
        applyKeyIcon(button, spec, R.drawable.ic_globe, "globe", spec.label)
    }

    /**
     * Загружает векторную иконку и красит её цветом, который читается на
     * фоне клавиши (`Contrast.readableOn`).
     */
    private fun tintedIcon(res: Int, spec: KeySpec): Drawable? {
        val icon = try {
            service.getDrawable(res)?.mutate()
        } catch (t: Throwable) {
            Diag.e("KB", "icon load failed", t, "res" to res)
            null
        } ?: return null
        icon.colorFilter = PorterDuffColorFilter(keyTextColor(spec), PorterDuff.Mode.SRC_IN)
        return icon
    }

    /** Ставит иконку в ImageView клавиши, логируя выбор и видимость. */
    private fun applyKeyIcon(button: Button, spec: KeySpec, res: Int, name: String, textFallback: String) {
        val iconView = service.keyIconViews[button]
        if (iconView == null) {
            Diag.d("ICON", "imageView missing, text fallback", "name" to name)
            button.text = textFallback
            return
        }
        var icon = tintedIcon(res, spec)
        var fallback = false
        if (icon == null && res != R.drawable.ic_enter_newline) {
            fallback = true
            icon = tintedIcon(R.drawable.ic_enter_newline, spec)
        }
        if (icon == null) {
            Diag.d("ICON", "drawable missing, text fallback", "name" to name)
            iconView.setImageDrawable(null)
            button.text = textFallback
            return
        }
        button.text = ""
        iconView.setImageDrawable(icon)
        Diag.d(
            "ICON",
            "icon applied",
            "name" to name,
            "res" to service.resources.getResourceEntryName(res),
            "fallback" to fallback,
            "view_visible" to (iconView.visibility == View.VISIBLE),
            "shown" to iconView.isShown,
            "w" to iconView.width,
            "h" to iconView.height
        )
    }

    // ---------- Клавиша Enter ----------

    /**
     * Иконка Enter по действию поля: перенос, лупа, самолётик, галочка,
     * «вперёд», «далее».
     *
     * Подпись от приложения (actionLabel) важнее иконки. Действие читается
     * при показе клавиатуры, drawable и цвет ставятся заново на живой
     * ImageView — view не пересобирается. Если иконка действия не нашлась,
     * берётся запасная иконка переноса строки, а если не нашлась и она —
     * подпись «⏎», клавиша не остаётся пустой.
     */
    fun applyEnterIcon(button: Button, spec: KeySpec) {
        val label = service.inputActions.enterLabel()
        if (label.isNotEmpty()) {
            button.text = label
            service.keyIconViews[button]?.setImageDrawable(null)
            Diag.d("ICON", "enter label present drawable=null")
            return
        }
        val requested = service.inputActions.enterIconRes() ?: R.drawable.ic_enter_newline
        applyKeyIcon(button, spec, requested, "enter", spec.label.ifEmpty { "⏎" })
    }

    // ---------- Подсказка в углу клавиши ----------

    /**
     * Мелкий символ долгого нажатия в правом верхнем углу клавиши.
     *
     * Берётся из раскладки (поле longPress): это первый вариант.
     * Вариантов нет — подсказки нет, ничего не придумывается.
     */
    fun keyHintText(spec: KeySpec): String {
        if (spec.longPress.isEmpty()) return ""
        return spec.longPress.split("|").firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    }

    // ---------- Эффект нажатия ----------

    /**
     * Эффект нажатия из темы: короткая анимация свойств самой кнопки.
     *
     * Длительность — не больше 60 мс. Меняются только свойства кнопки
     * (прозрачность и высота тени), поэтому пузырь над клавишей не двигается.
     */
    fun startPressEffect(entry: KeyEntry) {
        val theme = service.keyboardTheme
        val effect = theme.effects
        val duration = effect.durationMs.coerceIn(0, ThemeDefaults.MAX_EFFECT_DURATION_MS)
        if (duration <= 0 || effect.press == "none") return
        val button = entry.button
        try {
            when (effect.press) {
                "glow" -> {
                    button.animate()
                        .translationZ(KeyStyleTuning.GLOW_ELEVATION_PX.toFloat())
                        .translationZ(0f)
                        .setDuration(duration.toLong())
                        .setInterpolator(pressInterpolator)
                        .start()
                }
                "ripple" -> {
                    button.animate()
                        .alpha(KeyStyleTuning.RIPPLE_ALPHA_FACTOR)
                        .alpha(1f)
                        .setDuration(duration.toLong())
                        .setInterpolator(pressInterpolator)
                        .start()
                }
                "sparks" -> {
                    button.animate()
                        .alpha(KeyStyleTuning.SPARKS_ALPHA_FACTOR)
                        .alpha(1f)
                        .setDuration(duration.toLong())
                        .setInterpolator(pressInterpolator)
                        .start()
                }
            }
        } catch (t: Throwable) {
            Diag.e("KB", "press effect failed", t)
        }
    }

    /** Эффект нажатия закончен: клавиша возвращается в обычное состояние. */
    fun endPressEffect(entry: KeyEntry) {
        try {
            entry.button.translationZ = 0f
        } catch (t: Throwable) {
            Diag.e("KB", "press effect reset failed", t)
        }
    }

    /** Пиксели из dp — для дробных размеров темы. */
    private fun dpf(value: Float): Float = try {
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            service.resources.displayMetrics
        )
    } catch (_: Throwable) {
        value
    }

    /** Спецификация для кнопок строки подсказок: шрифт темы, но свой размер. */
    fun suggestionSpec(): KeySpec =
        KeySpec(label = "", weight = 1f, type = KeyRole.SERVICE, fontSize = 14f)
}

/** Осветление цвета с сохранением прозрачности. */
private fun lightenColor(color: Int, factor: Float): Int {
    val a = Color.alpha(color)
    val r = (Color.red(color) + (255 - Color.red(color)) * factor).roundToInt().coerceIn(0, 255)
    val g = (Color.green(color) + (255 - Color.green(color)) * factor).roundToInt().coerceIn(0, 255)
    val b = (Color.blue(color) + (255 - Color.blue(color)) * factor).roundToInt().coerceIn(0, 255)
    return Color.argb(a, r, g, b)
}

/** Затемнение цвета с сохранением прозрачности. */
private fun darkenColor(color: Int, factor: Float): Int {
    val a = Color.alpha(color)
    val r = (Color.red(color) * (1f - factor)).roundToInt().coerceIn(0, 255)
    val g = (Color.green(color) * (1f - factor)).roundToInt().coerceIn(0, 255)
    val b = (Color.blue(color) * (1f - factor)).roundToInt().coerceIn(0, 255)
    return Color.argb(a, r, g, b)
}
