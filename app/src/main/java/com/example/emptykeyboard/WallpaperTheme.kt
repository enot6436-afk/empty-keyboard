package com.example.emptykeyboard

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.palette.graphics.Palette
import kotlin.math.roundToInt

/**
 * Тема «под цвет обоев».
 *
 * Из картинки обоев через `androidx.palette` собирается палитра: она
 * находит в картинке главные цвета — тот, что в неё больше всего попал,
 * и яркие акценты. По ним строится тема оформления: фон, клавиши и акцент.
 *
 * Цвет текста на клавишах подбирается через [Contrast]: он всегда
 * читается на своём фоне, какой бы цвет ни попался в картинке.
 */
internal object WallpaperTheme {

    /**
     * Тема по картинке обоев.
     *
     * За основу берётся текущая тема: из неё остаются шрифт, форма клавиш
     * и прочие настройки, не связанные с цветом. Меняются только цвета.
     *
     * Идентификатор темы зависит от обоев: повторное нажатие «Под цвет
     * обоев» обновляет ту же тему, а не плодит новые.
     */
    fun build(bitmap: Bitmap, base: KeyboardTheme, wallpaperId: String): KeyboardTheme {
        val palette = try {
            Palette.from(bitmap).maximumColorCount(24).generate()
        } catch (t: Throwable) {
            Log.e("WALLPAPER", "palette failed", t)
            null
        } ?: return base

        val dominant = palette.getDominantColor(base.backgroundColor)
        val muted = palette.getMutedColor(dominant)
        val vibrant = palette.getVibrantColor(dominant)
        val darkVibrant = palette.getDarkVibrantColor(dominant)

        val background = mix(dominant, Color.BLACK, 0.55f)
        val keyFill = mix(darkVibrant, muted, 0.5f)
        val specialFill = mix(dominant, Color.BLACK, 0.25f)
        val digitFill = keyFill
        val pressed = mix(keyFill, Color.WHITE, 0.25f)
        val accent = mix(vibrant, Color.WHITE, 0.1f)
        val suggestionBar = mix(dominant, Color.BLACK, 0.35f)

        val colors = ThemeColors(
            background = background,
            keyFill = keyFill,
            keyFillPressed = pressed,
            specialFill = specialFill,
            digitFill = digitFill,
            text = Contrast.readableOn(keyFill, Color.WHITE),
            specialText = Contrast.readableOn(specialFill, Color.WHITE),
            accent = accent,
            suggestionBar = suggestionBar,
            suggestionText = Contrast.readableOn(suggestionBar, Color.WHITE),
            hint = Contrast.readableOn(keyFill, Color.WHITE),
            border = accent
        )

        return base.copy(
            id = "wallpaper_theme_$wallpaperId",
            name = "Под обои",
            category = ThemeDefaults.USER_CATEGORY,
            author = "EmptyKeyboard",
            colors = colors,
            background = base.background.copy(type = "solid", colors = listOf(background)),
            isCustom = true
        )
    }

    /**
     * Смешивание двух цветов.
     *
     * `amount` — доля второго цвета: 0 — первый цвет, 1 — второй.
     */
    fun mix(first: Int, second: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(first) + (Color.red(second) - Color.red(first)) * t).roundToInt()
                .coerceIn(0, 255),
            (Color.green(first) + (Color.green(second) - Color.green(first)) * t).roundToInt()
                .coerceIn(0, 255),
            (Color.blue(first) + (Color.blue(second) - Color.blue(first)) * t).roundToInt()
                .coerceIn(0, 255)
        )
    }
}
