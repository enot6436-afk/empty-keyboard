package com.example.emptykeyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Запасной генератор фона без сети.
 *
 * Рисует узоры прямо на устройстве: градиенты, mesh, волны, соты, звёзды
 * и шум. Палитра берётся из выбранного стиля или собирается из одного
 * цвета. Настройки — сдвиг цвета, угол, плотность и зерно — меняют узор,
 * а seed делает результат повторимым: один и тот же seed даёт ту же
 * картинку. Результат детерминирован и никуда не отправляется.
 */
internal object OfflineWallpaperGenerator {

    enum class Pattern(val label: String) {
        SCENE("Сцена"),
        GRADIENT("Градиент"),
        MESH("Mesh"),
        WAVES("Волны"),
        HONEYCOMB("Соты"),
        STARS("Звёзды"),
        NOISE("Шум")
    }

    /** Цвета одного узора: фон и несколько акцентов. */
    data class Palette(val background: Int, val colors: List<Int>)

    /**
     * Настройки узора.
     *
     * @param hueShift сдвиг всех цветов палитры по цветовому кругу, градусы 0–360;
     * @param angle направление градиента, градусы 0–360;
     * @param density плотность узора, 0–100;
     * @param grain сила зерна поверх узора, 0–100.
     */
    data class Settings(
        val hueShift: Int = 0,
        val angle: Int = 0,
        val density: Int = 50,
        val grain: Int = 0
    )

    /**
     * Палитра стиля. Стили совпадают со списком на экране генерации,
     * поэтому офлайн-запасной вариант выглядит в том же настроении.
     */
    fun paletteForStyle(styleId: String?): Palette = when (styleId) {
        "anime" -> Palette(
            0xFF1A1030.toInt(),
            listOf(0xFFFF7EB6.toInt(), 0xFF7AD7FF.toInt(), 0xFFB388FF.toInt(), 0xFFFFD166.toInt())
        )
        "realism" -> Palette(
            0xFF101418.toInt(),
            listOf(0xFF5B7C5A.toInt(), 0xFFA7B89A.toInt(), 0xFF6B5A45.toInt(), 0xFFD9C9A8.toInt())
        )
        "art" -> Palette(
            0xFF1A0F14.toInt(),
            listOf(0xFFFF3D7F.toInt(), 0xFFFF8A3D.toInt(), 0xFF7C4DFF.toInt(), 0xFF2ED1A2.toInt())
        )
        "minimalism" -> Palette(
            0xFFEDE8E0.toInt(),
            listOf(0xFFD9D2C7.toInt(), 0xFFB8AFA2.toInt(), 0xFF6E6A66.toInt(), 0xFFF7F3EC.toInt())
        )
        "neon" -> Palette(
            0xFF05050F.toInt(),
            listOf(0xFF00F5FF.toInt(), 0xFFFF00E6.toInt(), 0xFF7CFF00.toInt(), 0xFF4B00FF.toInt())
        )
        "nature" -> Palette(
            0xFF0B1A12.toInt(),
            listOf(0xFF2E7D32.toInt(), 0xFF7CB342.toInt(), 0xFF26A69A.toInt(), 0xFFB2FF59.toInt())
        )
        "space" -> Palette(
            0xFF05030F.toInt(),
            listOf(0xFF3F51B5.toInt(), 0xFF7E57C2.toInt(), 0xFF00BCD4.toInt(), 0xFFE040FB.toInt())
        )
        "horror" -> Palette(
            0xFF0A0505.toInt(),
            listOf(0xFF8B0000.toInt(), 0xFFD32F2F.toInt(), 0xFF4A0000.toInt(), 0xFF1A1A1A.toInt())
        )
        else -> Palette(
            0xFF16121F.toInt(),
            listOf(0xFFD7A86E.toInt(), 0xFF7AD7FF.toInt(), 0xFFFF7EB6.toInt(), 0xFF7C4DFF.toInt())
        )
    }

    /**
     * Гармоничная палитра из одного цвета: главный цвет, два соседних по
     * цветовому кругу и дополняющий акцент. Фон — тёмный оттенок того же
     * цвета: поверх него читаются и клавиши, и подписи.
     */
    fun paletteFromColor(base: Int): Palette {
        val hsv = floatArrayOf(0f, 0f, 1f)
        Color.colorToHSV(base, hsv)
        return paletteFromHsv(hsv[0], hsv[1], hsv[2])
    }

    /** Случайная гармоничная палитра: для кнопки «Случайно». */
    fun randomHarmonicPalette(random: Random): Palette {
        val hue = random.nextInt(360).toFloat()
        val saturation = 0.45f + random.nextFloat() * 0.4f
        return paletteFromHsv(hue, saturation, 1f)
    }

    private fun paletteFromHsv(hue: Float, saturation: Float, brightness: Float): Palette {
        val main = Color.HSVToColor(floatArrayOf(hue, saturation, brightness))
        val warm = Color.HSVToColor(
            floatArrayOf((hue + 24f) % 360f, (saturation * 0.9f).coerceAtMost(1f), brightness)
        )
        val cool = Color.HSVToColor(
            floatArrayOf((hue + 336f) % 360f, (saturation * 0.8f).coerceAtMost(1f), brightness)
        )
        val accent = Color.HSVToColor(
            floatArrayOf((hue + 180f) % 360f, (saturation * 0.7f).coerceAtMost(1f), brightness)
        )
        val background = Color.HSVToColor(
            floatArrayOf(hue, (saturation * 0.5f).coerceAtMost(1f), 0.16f)
        )
        return Palette(background, listOf(main, warm, cool, accent))
    }

    /** Случайный узор: для кнопки «Случайно». */
    fun randomPattern(random: Random): Pattern =
        Pattern.values()[random.nextInt(Pattern.values().size)]

    /** Палитра по словам описания: снег — холодная, закат — тёплая и т. д. */
    fun paletteForPrompt(prompt: String, fallback: Palette): Palette {
        val text = prompt.lowercase()
        return when {
            containsAny(text, "снег", "снеж", "зим", "лёд", "лед", "мороз", "snow", "winter", "ice", "frost") ->
                Palette(
                    0xFF0B1622.toInt(),
                    listOf(0xFFE3F2FD.toInt(), 0xFF90CAF9.toInt(), 0xFF4FC3F7.toInt(), 0xFFB0BEC5.toInt())
                )
            containsAny(text, "ноч", "звезд", "космос", "луна", "space", "star", "night", "moon", "galaxy") ->
                paletteForStyle("space")
            containsAny(text, "мор", "океан", "волн", "вод", "река", "sea", "ocean", "wave", "water", "river") ->
                Palette(
                    0xFF04121A.toInt(),
                    listOf(0xFF00ACC1.toInt(), 0xFF26C6DA.toInt(), 0xFF00796B.toInt(), 0xFF80DEEA.toInt())
                )
            containsAny(text, "лес", "природ", "трава", "зелен", "forest", "nature", "grass", "green") ->
                paletteForStyle("nature")
            containsAny(text, "огон", "закат", "рассвет", "солнц", "тепл", "fire", "sunset", "sunrise", "sun", "warm") ->
                Palette(
                    0xFF1A0F08.toInt(),
                    listOf(0xFFFF7043.toInt(), 0xFFFFB74D.toInt(), 0xFFE64A19.toInt(), 0xFFFFD54F.toInt())
                )
            containsAny(text, "город", "улиц", "неон", "кибер", "city", "street", "neon", "cyber") ->
                paletteForStyle("neon")
            containsAny(text, "минимал", "просто", "чист", "minimal", "simple", "clean") ->
                paletteForStyle("minimalism")
            else -> fallback
        }
    }

    private fun containsAny(text: String, vararg needles: String): Boolean =
        needles.any { text.contains(it) }

    /**
     * Рисует узор в картинку заданного размера.
     *
     * Работает на обычном Canvas: ни сети, ни внешних файлов, поэтому
     * вызывается даже без интернета и без разрешений.
     */
    fun generate(
        pattern: Pattern,
        seed: Long,
        palette: Palette,
        width: Int,
        height: Int,
        settings: Settings = Settings(),
        prompt: String = ""
    ): Bitmap {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val shifted = rotatePalette(palette, settings.hueShift)
        // «Сцена» — это не абстрактный узор, а простой пейзаж по словам
        // описания. Без узнаваемых слов берём случайную сцену: пустой
        // градиент выглядел бы как заглушка.
        if (pattern == Pattern.SCENE) {
            val scene = OfflineScenes.sceneForPrompt(prompt)
                ?: OfflineScenes.randomScene(Random(seed))
            return OfflineScenes.generate(scene, seed, shifted, w, h, prompt)
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val random = Random(seed)
        when (pattern) {
            // «Сцена» обработана выше: сюда она не доходит.
            Pattern.SCENE -> Unit
            Pattern.GRADIENT -> drawGradient(canvas, w, h, shifted, random, settings)
            Pattern.MESH -> drawMesh(canvas, w, h, shifted, random, settings)
            Pattern.WAVES -> drawWaves(canvas, w, h, shifted, random, settings)
            Pattern.HONEYCOMB -> drawHoneycomb(canvas, w, h, shifted, random, settings)
            Pattern.STARS -> drawStars(canvas, w, h, shifted, random, settings)
            Pattern.NOISE -> drawNoise(canvas, w, h, shifted, random, settings)
        }
        if (pattern != Pattern.NOISE && settings.grain > 0) {
            drawGrain(canvas, w, h, random, settings.grain)
        }
        drawVignette(canvas, w, h)
        return bitmap
    }

    // ---------- Настройки ----------

    private fun rotatePalette(palette: Palette, degrees: Int): Palette {
        if (degrees % 360 == 0) return palette
        return Palette(
            rotateHue(palette.background, degrees),
            palette.colors.map { rotateHue(it, degrees) }
        )
    }

    private fun rotateHue(color: Int, degrees: Int): Int {
        val hsv = floatArrayOf(0f, 0f, 0f)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + degrees) % 360f
        return Color.HSVToColor(hsv)
    }

    /** Направление по углу в градусах: пара (dx, dy). */
    private fun angleDirection(angleDegrees: Int): Pair<Float, Float> {
        val rad = Math.toRadians(angleDegrees.toDouble())
        return cos(rad).toFloat() to sin(rad).toFloat()
    }

    /** Число свечений градиента: 1–6. */
    private fun Settings.glowCount(): Int = 1 + density * 5 / 100

    /** Число пятен mesh: 5–23. */
    private fun Settings.blobCount(): Int = 5 + density * 18 / 100

    /** Число слоёв волн: 2–8. */
    private fun Settings.waveLayers(): Int = 2 + density * 6 / 100

    /** Размер сот: плотность выше — соты мельче, фактор 1.7–0.4. */
    private fun Settings.cellFactor(): Float = 1.7f - density / 100f * 1.3f

    /** Плотность звёзд: фактор 0.3–1.7 от базового числа. */
    private fun Settings.starFactor(): Float = 0.3f + density / 100f * 1.4f

    /** Число штрихов шума: 6–30. */
    private fun Settings.streakCount(): Int = 6 + density * 24 / 100

    // ---------- Узоры ----------

    private fun drawGradient(
        canvas: Canvas,
        width: Int,
        height: Int,
        palette: Palette,
        random: Random,
        settings: Settings
    ) {
        val first = palette.colors[random.nextInt(palette.colors.size)]
        val second = palette.colors[random.nextInt(palette.colors.size)]
        val (dx, dy) = angleDirection(settings.angle)
        val cx = width / 2f
        val cy = height / 2f
        val reach = max(width, height) * 0.75f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx - dx * reach,
                cy - dy * reach,
                cx + dx * reach,
                cy + dy * reach,
                intArrayOf(
                    mix(palette.background, first, 0.75f),
                    mix(palette.background, second, 0.55f),
                    palette.background
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(settings.glowCount()) {
            val color = palette.colors[random.nextInt(palette.colors.size)]
            val gx = random.nextFloat() * width
            val gy = random.nextFloat() * height
            val radius = (0.25f + random.nextFloat() * 0.45f) * max(width, height)
            glowPaint.shader = RadialGradient(
                gx,
                gy,
                radius,
                intArrayOf(withAlpha(color, 90), withAlpha(color, 0)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(gx, gy, radius, glowPaint)
        }
    }

    private fun drawMesh(
        canvas: Canvas,
        width: Int,
        height: Int,
        palette: Palette,
        random: Random,
        settings: Settings
    ) {
        fillBase(canvas, width, height, palette, random, settings.angle)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(settings.blobCount()) {
            val color = palette.colors[random.nextInt(palette.colors.size)]
            val cx = random.nextFloat() * width
            val cy = random.nextFloat() * height
            val radius = (0.22f + random.nextFloat() * 0.55f) * max(width, height)
            paint.shader = RadialGradient(
                cx,
                cy,
                radius,
                intArrayOf(withAlpha(color, 120), withAlpha(color, 0)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, paint)
        }
    }

    private fun drawWaves(
        canvas: Canvas,
        width: Int,
        height: Int,
        palette: Palette,
        random: Random,
        settings: Settings
    ) {
        fillBase(canvas, width, height, palette, random, settings.angle)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val layers = settings.waveLayers()
        for (layer in 0 until layers) {
            val color = palette.colors[layer % palette.colors.size]
            val baseline = height * (0.15f + 0.8f * layer / layers)
            val amplitude = height * (0.06f + random.nextFloat() * 0.12f)
            val frequency = 1.2f + random.nextFloat() * 2.2f
            val phase = random.nextFloat() * (PI * 2).toFloat()
            val path = Path()
            var x = 0f
            while (x <= width) {
                val y = baseline + amplitude * sin(
                    frequency * (PI * 2).toFloat() * x / width + phase
                )
                if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                x += width / 56f
            }
            path.lineTo(width.toFloat(), height.toFloat())
            path.lineTo(0f, height.toFloat())
            path.close()
            paint.shader = LinearGradient(
                0f,
                baseline - amplitude,
                0f,
                height.toFloat(),
                withAlpha(color, 190),
                mix(palette.background, color, 0.1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, paint)
        }
    }

    private fun drawHoneycomb(
        canvas: Canvas,
        width: Int,
        height: Int,
        palette: Palette,
        random: Random,
        settings: Settings
    ) {
        fillBase(canvas, width, height, palette, random, settings.angle)
        val radius = max(14f, height / 13f * settings.cellFactor())
        val columnWidth = radius * sqrt(3f)
        val rowHeight = radius * 1.5f
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.2f, radius * 0.08f)
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        var row = 0
        var cy = -radius
        while (cy < height + radius) {
            val offset = if (row % 2 == 0) 0f else columnWidth / 2f
            var column = 0
            var cx = -columnWidth
            while (cx < width + columnWidth) {
                val path = hexPath(cx + offset, cy, radius)
                val color = palette.colors[(row + column) % palette.colors.size]
                stroke.color = withAlpha(color, 120)
                canvas.drawPath(path, stroke)
                if (random.nextFloat() < 0.08f) {
                    fill.color = withAlpha(color, 55)
                    canvas.drawPath(path, fill)
                }
                cx += columnWidth
                column++
            }
            cy += rowHeight
            row++
        }
    }

    private fun drawStars(
        canvas: Canvas,
        width: Int,
        height: Int,
        palette: Palette,
        random: Random,
        settings: Settings
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                0f,
                height.toFloat(),
                mix(palette.background, Color.BLACK, 0.55f),
                mix(palette.background, palette.colors[0], 0.25f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        val nebula = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(3) {
            val color = palette.colors[random.nextInt(palette.colors.size)]
            val cx = random.nextFloat() * width
            val cy = random.nextFloat() * height
            val radius = (0.18f + random.nextFloat() * 0.32f) * max(width, height)
            nebula.shader = RadialGradient(
                cx,
                cy,
                radius,
                intArrayOf(withAlpha(color, 65), withAlpha(color, 0)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, nebula)
        }

        val star = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val count = max(80, (width * height / 2_600f * settings.starFactor()).toInt())
        repeat(count) {
            val alpha = 70 + random.nextInt(186)
            star.color = withAlpha(Color.WHITE, alpha)
            val x = random.nextFloat() * width
            val y = random.nextFloat() * height
            val r = 0.7f + random.nextFloat() * 2.3f
            canvas.drawCircle(x, y, r, star)
            if (random.nextFloat() < 0.07f) {
                star.strokeWidth = 1.2f
                star.style = Paint.Style.STROKE
                val size = 6f + random.nextFloat() * 14f
                canvas.drawLine(x - size, y, x + size, y, star)
                canvas.drawLine(x, y - size, x, y + size, star)
                star.style = Paint.Style.FILL
            }
        }
    }

    private fun drawNoise(
        canvas: Canvas,
        width: Int,
        height: Int,
        palette: Palette,
        random: Random,
        settings: Settings
    ) {
        fillBase(canvas, width, height, palette, random, settings.angle)
        drawGrain(canvas, width, height, random, max(settings.grain, 40))

        val streak = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        repeat(settings.streakCount()) {
            val color = palette.colors[random.nextInt(palette.colors.size)]
            streak.color = withAlpha(color, 20 + random.nextInt(45))
            streak.strokeWidth = 1f + random.nextFloat() * 3f
            val y = random.nextFloat() * height
            canvas.drawLine(0f, y, width.toFloat(), y + (random.nextFloat() - 0.5f) * height * 0.2f, streak)
        }
    }

    // ---------- Общие штрихи ----------

    /** Мягкая заливка фоном с градиентом по выбранному углу. */
    private fun fillBase(
        canvas: Canvas,
        width: Int,
        height: Int,
        palette: Palette,
        random: Random,
        angle: Int
    ) {
        val accent = palette.colors[random.nextInt(palette.colors.size)]
        val (dx, dy) = angleDirection(angle)
        val cx = width / 2f
        val cy = height / 2f
        val reach = max(width, height) * 0.75f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx - dx * reach,
                cy - dy * reach,
                cx + dx * reach,
                cy + dy * reach,
                palette.background,
                mix(palette.background, accent, 0.35f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    /**
     * Зерно поверх узора: мелкий шум, который прижимает картинку
     * и не даёт градиентам выглядеть слишком чисто.
     */
    private fun drawGrain(
        canvas: Canvas,
        width: Int,
        height: Int,
        random: Random,
        grainPercent: Int
    ) {
        val alpha = (grainPercent.coerceIn(0, 100) * 90f / 100f).toInt().coerceIn(0, 90)
        if (alpha <= 0) return
        val noiseWidth = 180
        val noiseHeight = max(1, noiseWidth * height / width)
        val pixels = IntArray(noiseWidth * noiseHeight) {
            val value = random.nextInt(256)
            Color.argb(alpha, value, value, value)
        }
        val noise = Bitmap.createBitmap(noiseWidth, noiseHeight, Bitmap.Config.ARGB_8888)
        noise.setPixels(pixels, 0, noiseWidth, 0, 0, noiseWidth, noiseHeight)
        val scaled = Bitmap.createScaledBitmap(noise, width, height, true)
        canvas.drawBitmap(scaled, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        noise.recycle()
        if (scaled !== noise) scaled.recycle()
    }

    /** Затемнение по краям: картинка не выглядит плоской. */
    private fun drawVignette(canvas: Canvas, width: Int, height: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width / 2f,
                height / 2f,
                max(width, height) * 0.78f,
                intArrayOf(Color.TRANSPARENT, Color.argb(105, 0, 0, 0)),
                floatArrayOf(0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    private fun hexPath(cx: Float, cy: Float, radius: Float): Path {
        val path = Path()
        for (i in 0 until 6) {
            val angle = (PI / 3.0 * i - PI / 6.0)
            val x = cx + radius * cos(angle).toFloat()
            val y = cy + radius * sin(angle).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    private fun withAlpha(color: Int, alpha: Int): Int = Color.argb(
        alpha.coerceIn(0, 255),
        Color.red(color),
        Color.green(color),
        Color.blue(color)
    )

    /** Смешивание двух цветов: 0 — первый, 1 — второй. */
    private fun mix(first: Int, second: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(first) + (Color.red(second) - Color.red(first)) * t).toInt().coerceIn(0, 255),
            (Color.green(first) + (Color.green(second) - Color.green(first)) * t).toInt().coerceIn(0, 255),
            (Color.blue(first) + (Color.blue(second) - Color.blue(first)) * t).toInt().coerceIn(0, 255)
        )
    }
}
