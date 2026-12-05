package com.example.emptykeyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Офлайн-сцены: простые пейзажи, нарисованные на устройстве.
 *
 * Это не нейросеть и не фотография, а честная процедурная картинка:
 * небо, солнце или луна, горы, море, лес, город, снег и машина на дороге.
 * Слова описания выбирают сцену, палитра приходит из стиля или из
 * выбранного цвета. Ничего не отправляется в сеть.
 */
internal object OfflineScenes {

    enum class Scene(val label: String) {
        SNOW("Снег"),
        SEA("Море"),
        NIGHT("Ночь"),
        SUNSET("Закат"),
        FOREST("Лес"),
        CITY("Город"),
        MINIMAL("Минимализм")
    }

    /** Сцена по словам описания; null — слов не хватило, рисуем узор. */
    fun sceneForPrompt(prompt: String): Scene? {
        val text = prompt.lowercase()
        fun has(vararg needles: String) = needles.any { text.contains(it) }
        return when {
            has("снег", "снеж", "зим", "лёд", "лед", "мороз", "snow", "winter", "ice", "frost") ->
                Scene.SNOW
            has("мор", "океан", "волн", "вод", "река", "пляж", "sea", "ocean", "wave", "water", "river", "beach") ->
                Scene.SEA
            has("ноч", "звезд", "космос", "луна", "space", "star", "night", "moon", "galaxy") ->
                Scene.NIGHT
            has("закат", "рассвет", "солнц", "тепл", "sunset", "sunrise", "sun", "warm") ->
                Scene.SUNSET
            has("лес", "природ", "трава", "зелен", "forest", "nature", "grass", "green", "tree") ->
                Scene.FOREST
            has("город", "улиц", "неон", "кибер", "city", "street", "neon", "cyber", "building") ->
                Scene.CITY
            has("минимал", "просто", "чист", "minimal", "simple", "clean") ->
                Scene.MINIMAL
            else -> null
        }
    }

    fun randomScene(random: Random): Scene =
        Scene.values()[random.nextInt(Scene.values().size)]

    /** Рисует выбранную сцену. Результат зависит только от seed и палитры. */
    fun generate(
        scene: Scene,
        seed: Long,
        palette: OfflineWallpaperGenerator.Palette,
        width: Int,
        height: Int,
        prompt: String = ""
    ): Bitmap {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val random = Random(seed)
        when (scene) {
            Scene.SNOW -> drawSnow(canvas, w, h, palette, random, prompt)
            Scene.SEA -> drawSea(canvas, w, h, palette, random)
            Scene.NIGHT -> drawNight(canvas, w, h, palette, random)
            Scene.SUNSET -> drawSunset(canvas, w, h, palette, random)
            Scene.FOREST -> drawForest(canvas, w, h, palette, random)
            Scene.CITY -> drawCity(canvas, w, h, palette, random)
            Scene.MINIMAL -> drawMinimal(canvas, w, h, palette, random)
        }
        ScenePaint.vignette(canvas, w, h)
        return bitmap
    }

    // ---------- Сцены ----------

    private fun drawSnow(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: OfflineWallpaperGenerator.Palette,
        random: Random,
        prompt: String
    ) {
        val light = ScenePaint.mix(palette.colors.getOrElse(1) { Color.WHITE }, Color.WHITE, 0.55f)
        ScenePaint.sky(canvas, w, h, ScenePaint.mix(palette.background, Color.BLACK, 0.2f), light)
        val sunColor = ScenePaint.mix(palette.colors[0], Color.WHITE, 0.75f)
        val sunX = w * (0.24f + random.nextFloat() * 0.52f)
        val sunY = h * (0.2f + random.nextFloat() * 0.12f)
        ScenePaint.glow(canvas, sunX, sunY, h * 0.16f, sunColor, 70)
        ScenePaint.disc(canvas, sunX, sunY, h * 0.045f, ScenePaint.withAlpha(sunColor, 235))

        ScenePaint.ridge(canvas, w, h, h * 0.47f, h * 0.09f, ScenePaint.mix(palette.background, palette.colors[2], 0.35f), random)
        ScenePaint.ridge(canvas, w, h, h * 0.55f, h * 0.07f, ScenePaint.mix(palette.background, palette.colors[2], 0.55f), random)

        val groundTop = h * 0.58f
        ScenePaint.paintRectGradient(
            canvas, 0f, groundTop, w.toFloat(), h.toFloat(),
            ScenePaint.mix(palette.colors[0], Color.WHITE, 0.55f),
            ScenePaint.mix(palette.colors[0], Color.WHITE, 0.82f)
        )
        // Сугробы: мягкие белые волны у горизонта.
        val drift = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ScenePaint.withAlpha(Color.WHITE, 90)
        }
        for (i in 0 until 4) {
            val y = groundTop + h * (0.02f + i * 0.055f)
            val path = Path()
            path.moveTo(0f, y)
            var x = 0f
            while (x <= w) {
                path.lineTo(x, y + sin(x / w * PI.toFloat() * (2f + i)) * h * 0.015f)
                x += w / 32f
            }
            path.lineTo(w.toFloat(), y + h * 0.05f)
            path.lineTo(0f, y + h * 0.05f)
            path.close()
            canvas.drawPath(path, drift)
        }

        if (ScenePaint.promptContains(prompt, "машин", "авто", "car", "auto", "truck")) {
            // Дорога и машина: главный предмет описания не теряется.
            val road = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ScenePaint.withAlpha(ScenePaint.mix(palette.background, Color.BLACK, 0.35f), 210)
            }
            val roadY = h * 0.76f
            canvas.drawRect(0f, roadY, w.toFloat(), h.toFloat(), road)
            val lane = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ScenePaint.withAlpha(Color.WHITE, 170)
                strokeWidth = h * 0.006f
            }
            canvas.drawLine(0f, roadY + h * 0.12f, w.toFloat(), roadY + h * 0.12f, lane)
            ScenePaint.car(canvas, w, h, roadY + h * 0.03f, palette)
        } else {
            ScenePaint.pines(canvas, w, groundTop, h * 0.2f, ScenePaint.mix(palette.background, Color.BLACK, 0.2f), random, 7)
        }
        ScenePaint.snowflakes(canvas, w, h, random, 140)
    }

    private fun drawSea(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: OfflineWallpaperGenerator.Palette,
        random: Random
    ) {
        val horizon = h * 0.46f
        val skyTop = ScenePaint.mix(palette.background, palette.colors[2], 0.35f)
        val skyBottom = ScenePaint.mix(palette.colors[0], Color.WHITE, 0.35f)
        ScenePaint.sky(canvas, w, h, skyTop, skyBottom, horizon)
        val sunColor = ScenePaint.mix(palette.colors[3], Color.WHITE, 0.6f)
        val sunX = w * (0.3f + random.nextFloat() * 0.4f)
        val sunY = horizon - h * 0.06f
        ScenePaint.glow(canvas, sunX, sunY, h * 0.14f, sunColor, 80)
        ScenePaint.disc(canvas, sunX, sunY, h * 0.04f, ScenePaint.withAlpha(sunColor, 240))
        ScenePaint.clouds(canvas, w, h, horizon * 0.55f, palette, random, 3)

        val seaTop = ScenePaint.mix(palette.background, palette.colors[2], 0.6f)
        ScenePaint.paintRectGradient(
            canvas, 0f, horizon, w.toFloat(), h.toFloat(),
            seaTop, ScenePaint.mix(palette.background, Color.BLACK, 0.35f)
        )
        // Дорожка отражения под солнцем.
        val reflection = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                sunX, horizon, sunX, h.toFloat(),
                ScenePaint.withAlpha(sunColor, 120), ScenePaint.withAlpha(sunColor, 0),
                Shader.TileMode.CLAMP
            )
        }
        val path = Path()
        path.moveTo(sunX - w * 0.06f, horizon)
        path.lineTo(sunX + w * 0.06f, horizon)
        path.lineTo(sunX + w * 0.16f, h.toFloat())
        path.lineTo(sunX - w * 0.16f, h.toFloat())
        path.close()
        canvas.drawPath(path, reflection)

        val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.5f, h * 0.0025f)
        }
        repeat(16) {
            val y = horizon + (h - horizon) * (it + 1) / 18f
            wave.color = ScenePaint.withAlpha(ScenePaint.mix(palette.colors[0], Color.WHITE, 0.5f), 35 + random.nextInt(60))
            val start = random.nextFloat() * w * 0.4f
            val end = start + w * (0.25f + random.nextFloat() * 0.45f)
            canvas.drawLine(start, y, end, y + (random.nextFloat() - 0.5f) * h * 0.01f, wave)
        }
        // Остров на горизонте.
        val island = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ScenePaint.withAlpha(ScenePaint.mix(palette.background, Color.BLACK, 0.45f), 190)
        }
        val ix = w * (0.12f + random.nextFloat() * 0.2f)
        val islandPath = Path()
        islandPath.moveTo(ix, horizon)
        islandPath.lineTo(ix + w * 0.06f, horizon - h * 0.035f)
        islandPath.lineTo(ix + w * 0.12f, horizon - h * 0.01f)
        islandPath.lineTo(ix + w * 0.17f, horizon)
        islandPath.close()
        canvas.drawPath(islandPath, island)
    }

    private fun drawNight(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: OfflineWallpaperGenerator.Palette,
        random: Random
    ) {
        ScenePaint.sky(canvas, w, h, ScenePaint.mix(palette.background, Color.BLACK, 0.6f), ScenePaint.mix(palette.background, palette.colors[2], 0.3f))
        val nebula = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(3) {
            val color = palette.colors[random.nextInt(palette.colors.size)]
            val cx = random.nextFloat() * w
            val cy = random.nextFloat() * h * 0.65f
            val radius = (0.18f + random.nextFloat() * 0.3f) * max(w, h)
            nebula.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(ScenePaint.withAlpha(color, 70), ScenePaint.withAlpha(color, 0)),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, nebula)
        }
        ScenePaint.stars(canvas, w, h, random, max(90, w * h / 2600))
        val moonX = w * (0.68f + random.nextFloat() * 0.16f)
        val moonY = h * (0.18f + random.nextFloat() * 0.08f)
        ScenePaint.glow(canvas, moonX, moonY, h * 0.1f, Color.WHITE, 70)
        ScenePaint.disc(canvas, moonX, moonY, h * 0.04f, Color.WHITE)
        ScenePaint.disc(canvas, moonX + h * 0.017f, moonY - h * 0.006f, h * 0.036f,
            ScenePaint.mix(palette.background, Color.BLACK, 0.55f))
        ScenePaint.ridge(canvas, w, h, h * 0.72f, h * 0.12f, ScenePaint.mix(palette.background, Color.BLACK, 0.65f), random)
        ScenePaint.ridge(canvas, w, h, h * 0.82f, h * 0.08f, ScenePaint.mix(palette.background, Color.BLACK, 0.8f), random)
    }

    private fun drawSunset(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: OfflineWallpaperGenerator.Palette,
        random: Random
    ) {
        val horizon = h * 0.62f
        ScenePaint.sky(canvas, w, h,
            ScenePaint.mix(palette.colors[2], palette.background, 0.55f),
            ScenePaint.mix(palette.colors[0], Color.WHITE, 0.2f), horizon)
        val sunColor = ScenePaint.mix(palette.colors[3], Color.WHITE, 0.35f)
        val sunX = w * (0.38f + random.nextFloat() * 0.24f)
        val sunY = horizon - h * 0.02f
        ScenePaint.glow(canvas, sunX, sunY, h * 0.28f, sunColor, 90)
        ScenePaint.disc(canvas, sunX, sunY, h * 0.075f, ScenePaint.withAlpha(sunColor, 245))
        ScenePaint.clouds(canvas, w, h, horizon * 0.35f, palette, random, 4)
        ScenePaint.ridge(canvas, w, h, horizon, h * 0.1f, ScenePaint.mix(palette.background, palette.colors[2], 0.45f), random)
        ScenePaint.paintRectGradient(
            canvas, 0f, horizon, w.toFloat(), h.toFloat(),
            ScenePaint.mix(palette.background, palette.colors[2], 0.35f),
            ScenePaint.mix(palette.background, Color.BLACK, 0.45f)
        )
        val reflection = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                sunX, horizon, sunX, h.toFloat(),
                ScenePaint.withAlpha(sunColor, 110), ScenePaint.withAlpha(sunColor, 0),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(sunX - w * 0.1f, horizon, sunX + w * 0.1f, h.toFloat(), reflection)
    }

    private fun drawForest(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: OfflineWallpaperGenerator.Palette,
        random: Random
    ) {
        ScenePaint.sky(canvas, w, h, ScenePaint.mix(palette.background, palette.colors[1], 0.25f), ScenePaint.mix(palette.colors[1], Color.WHITE, 0.45f))
        val sunColor = ScenePaint.mix(palette.colors[3], Color.WHITE, 0.6f)
        ScenePaint.glow(canvas, w * 0.7f, h * 0.22f, h * 0.24f, sunColor, 80)
        // Дальние и ближние ели: три плана дают глубину.
        ScenePaint.pines(canvas, w, h * 0.72f, h * 0.3f, ScenePaint.mix(palette.colors[0], palette.background, 0.55f), random, 12)
        ScenePaint.fog(canvas, w, h, h * 0.55f, 90)
        ScenePaint.pines(canvas, w, h * 0.86f, h * 0.36f, ScenePaint.mix(palette.colors[0], palette.background, 0.25f), random, 8)
        ScenePaint.paintRectGradient(
            canvas, 0f, h * 0.86f, w.toFloat(), h.toFloat(),
            ScenePaint.mix(palette.background, palette.colors[1], 0.3f),
            ScenePaint.mix(palette.background, Color.BLACK, 0.5f)
        )
        ScenePaint.pines(canvas, w, h * 1.02f, h * 0.42f, ScenePaint.mix(palette.background, Color.BLACK, 0.4f), random, 5)
    }

    private fun drawCity(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: OfflineWallpaperGenerator.Palette,
        random: Random
    ) {
        val horizon = h * 0.72f
        ScenePaint.sky(canvas, w, h,
            ScenePaint.mix(palette.background, palette.colors[3], 0.2f),
            ScenePaint.mix(palette.colors[2], Color.WHITE, 0.25f), horizon)
        ScenePaint.glow(canvas, w * 0.2f, h * 0.22f, h * 0.2f, ScenePaint.mix(palette.colors[3], Color.WHITE, 0.5f), 70)
        val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ScenePaint.mix(palette.background, Color.BLACK, 0.55f) }
        val window = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ScenePaint.withAlpha(ScenePaint.mix(palette.colors[3], Color.WHITE, 0.4f), 200)
        }
        var x = 0f
        while (x < w) {
            val buildingWidth = w * (0.05f + random.nextFloat() * 0.07f)
            val buildingHeight = h * (0.1f + random.nextFloat() * 0.3f)
            val top = horizon - buildingHeight
            canvas.drawRect(x, top, x + buildingWidth, h.toFloat(), base)
            var wy = top + h * 0.02f
            while (wy < h - h * 0.02f) {
                var wx = x + buildingWidth * 0.18f
                while (wx < x + buildingWidth * 0.82f) {
                    if (random.nextFloat() < 0.55f) {
                        canvas.drawRect(wx, wy, wx + buildingWidth * 0.16f,
                            wy + h * 0.012f, window)
                    }
                    wx += buildingWidth * 0.28f
                }
                wy += h * 0.026f
            }
            x += buildingWidth + w * 0.012f
        }
        // Мокрая дорога с отражениями.
        ScenePaint.paintRectGradient(
            canvas, 0f, h * 0.86f, w.toFloat(), h.toFloat(),
            ScenePaint.mix(palette.background, Color.BLACK, 0.25f),
            ScenePaint.mix(palette.background, Color.BLACK, 0.65f)
        )
        val reflection = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ScenePaint.withAlpha(palette.colors[3], 45)
        }
        repeat(6) {
            val rx = random.nextFloat() * w
            canvas.drawRect(rx, h * 0.87f, rx + w * 0.03f, h * (0.9f + random.nextFloat() * 0.08f), reflection)
        }
    }

    private fun drawMinimal(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: OfflineWallpaperGenerator.Palette,
        random: Random
    ) {
        canvas.drawColor(ScenePaint.mix(palette.background, palette.colors[1], 0.2f))
        val accent = palette.colors[random.nextInt(palette.colors.size)]
        ScenePaint.disc(canvas, w * (0.3f + random.nextFloat() * 0.4f), h * (0.28f + random.nextFloat() * 0.2f),
            h * (0.12f + random.nextFloat() * 0.1f), ScenePaint.withAlpha(accent, 210))
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2f, h * 0.006f)
            color = ScenePaint.withAlpha(ScenePaint.mix(accent, Color.WHITE, 0.4f), 220)
        }
        val y = h * (0.6f + random.nextFloat() * 0.15f)
        canvas.drawLine(w * 0.15f, y, w * 0.85f, y, line)
        ScenePaint.disc(canvas, w * 0.5f, h * 0.83f, h * 0.04f, ScenePaint.withAlpha(accent, 150))
    }
}
