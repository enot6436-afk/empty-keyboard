package com.example.emptykeyboard

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout

/**
 * Живое превью клавиатуры с текущей темой для главного экрана.
 * Логика темы берётся из ThemeStore, сам превью только рисует вид.
 *
 * Превью умеет показывать обои: картинка кладётся под клавишами
 * ([background]), а сами клавиши делаются прозрачнее ([keyAlpha]).
 */
class KeyboardPreview(private val activity: Activity) {

    private enum class Role { LETTER, DIGIT, SERVICE, SPACE, ENTER }

    private data class PreviewKey(
        val label: String,
        val role: Role,
        val weight: Float = 1f
    )

    private val keyHeightDp = 32
    private val fontSize = 12f

    /** Клавиши превью: их перекрашивают на лету, не пересобирая всё. */
    private val previewKeys = mutableListOf<Pair<Button, Role>>()

    /**
     * Рисует клавиатуру в контейнере.
     *
     * [background] — фон контейнера; если его нет, берётся цвет темы.
     * [keyAlpha] — непрозрачность клавиш в процентах: 100 — клавиши
     * обычные, меньше — сквозь них видна картинка под ними.
     * [behind] — цвет того, что под клавишами: им подкрашивается текст,
     * когда клавиши прозрачные.
     */
    fun render(
        container: LinearLayout,
        theme: KeyboardTheme,
        background: Drawable? = null,
        keyAlpha: Int = 100,
        behind: Int? = null
    ) {
        container.removeAllViews()
        previewKeys.clear()
        applyBackground(container, theme, background)
        val gap = dp(theme.gap.toInt().coerceIn(0, 16))

        for (row in rows()) {
            addRow(container, theme, gap, row, keyAlpha, behind)
        }
    }

    /**
     * Фон превью: картинка под клавишами или цвет темы.
     *
     * Фон меняется отдельно от клавиш: картинка может появиться или
     * исчезнуть, а сами клавиши остаются на месте.
     */
    fun applyBackground(container: LinearLayout, theme: KeyboardTheme, background: Drawable?) {
        container.background = background ?: GradientDrawable().apply {
            setColor(theme.backgroundColor)
            cornerRadius = dp(14).toFloat()
        }
    }

    /**
     * Меняет прозрачность клавиш на лету.
     *
     * Клавиши переиспользуются: при правке ползунка превью не собирается
     * заново, а только перекрашивается.
     */
    fun applyKeyAlpha(theme: KeyboardTheme, keyAlpha: Int, behind: Int? = null) {
        for ((button, role) in previewKeys) {
            paintKey(button, role, theme, keyAlpha, behind)
        }
    }

    private fun rows(): List<List<PreviewKey>> = listOf(
        listOf(
            PreviewKey("1", Role.DIGIT), PreviewKey("2", Role.DIGIT),
            PreviewKey("3", Role.DIGIT), PreviewKey("4", Role.DIGIT),
            PreviewKey("5", Role.DIGIT), PreviewKey("6", Role.DIGIT),
            PreviewKey("7", Role.DIGIT), PreviewKey("8", Role.DIGIT),
            PreviewKey("9", Role.DIGIT), PreviewKey("0", Role.DIGIT)
        ),
        listOf(
            PreviewKey("й", Role.LETTER), PreviewKey("ц", Role.LETTER),
            PreviewKey("у", Role.LETTER), PreviewKey("к", Role.LETTER),
            PreviewKey("е", Role.LETTER), PreviewKey("н", Role.LETTER),
            PreviewKey("г", Role.LETTER), PreviewKey("ш", Role.LETTER),
            PreviewKey("щ", Role.LETTER), PreviewKey("з", Role.LETTER),
            PreviewKey("х", Role.LETTER)
        ),
        listOf(
            PreviewKey("ф", Role.LETTER), PreviewKey("ы", Role.LETTER),
            PreviewKey("в", Role.LETTER), PreviewKey("а", Role.LETTER),
            PreviewKey("п", Role.LETTER), PreviewKey("р", Role.LETTER),
            PreviewKey("о", Role.LETTER), PreviewKey("л", Role.LETTER),
            PreviewKey("д", Role.LETTER), PreviewKey("ж", Role.LETTER),
            PreviewKey("э", Role.LETTER)
        ),
        listOf(
            PreviewKey("⇧", Role.SERVICE, 1.4f),
            PreviewKey("я", Role.LETTER), PreviewKey("ч", Role.LETTER),
            PreviewKey("с", Role.LETTER), PreviewKey("м", Role.LETTER),
            PreviewKey("и", Role.LETTER), PreviewKey("т", Role.LETTER),
            PreviewKey("ь", Role.LETTER), PreviewKey("б", Role.LETTER),
            PreviewKey("ю", Role.LETTER),
            PreviewKey("⌫", Role.SERVICE, 1.4f)
        ),
        listOf(
            PreviewKey("?123", Role.SERVICE, 1.3f),
            PreviewKey(",", Role.SERVICE),
            PreviewKey("Русский", Role.SPACE, 3f),
            PreviewKey(".", Role.SERVICE),
            PreviewKey("?", Role.SERVICE),
            PreviewKey("⏎", Role.ENTER, 1.4f)
        )
    )

    private fun addRow(
        container: LinearLayout,
        theme: KeyboardTheme,
        gap: Int,
        keys: List<PreviewKey>,
        keyAlpha: Int,
        behind: Int?
    ) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        for (key in keys) {
            row.addView(createKey(key, theme, gap, keyAlpha, behind))
        }
        container.addView(row)
    }

    private fun createKey(
        key: PreviewKey,
        theme: KeyboardTheme,
        gap: Int,
        keyAlpha: Int,
        behind: Int?
    ): Button {
        val button = Button(activity).apply {
            text = key.label
            isAllCaps = false
            textSize = fontSize
            gravity = Gravity.CENTER
            setSingleLine(true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = 0
            minHeight = 0
            setPadding(dp(2), 0, dp(2), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(keyHeightDp), key.weight).apply {
                setMargins(gap, gap, gap, gap)
            }
        }
        previewKeys.add(button to key.role)
        paintKey(button, key.role, theme, keyAlpha, behind)
        return button
    }

    /**
     * Красит клавишу: цвет с учётом прозрачности и текст, который на ней
     * читается.
     */
    private fun paintKey(
        button: Button,
        role: Role,
        theme: KeyboardTheme,
        keyAlpha: Int,
        behind: Int?
    ) {
        val fill = fillColor(role, theme, keyAlpha)
        button.setTextColor(Contrast.readableOn(visibleColor(role, theme, keyAlpha, behind), textColor(role, theme)))
        button.background = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = cornerRadius(theme)
            setStroke(dp(1), theme.outlineColor and 0x33FFFFFF)
        }
    }

    /**
     * Цвет клавиши с учётом прозрачности: клавиша подмешивается к тому,
     * что под ней, поэтому текст на ней читается.
     */
    private fun fillColor(role: Role, theme: KeyboardTheme, keyAlpha: Int): Int {
        val color = keyColor(role, theme)
        val alpha = keyAlpha.coerceIn(0, 100)
        if (alpha >= 100) return color
        return Color.argb(
            (255 * alpha / 100).coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }

    /**
     * Цвет клавиши так, как его видит человек: прозрачная клавиша
     * подмешана к картинке под ней.
     */
    private fun visibleColor(role: Role, theme: KeyboardTheme, keyAlpha: Int, behind: Int?): Int {
        val base = keyColor(role, theme)
        val alpha = keyAlpha.coerceIn(0, 100)
        val wallpaper = behind ?: return base
        if (alpha >= 100) return base
        return WallpaperTheme.mix(wallpaper, base, alpha / 100f)
    }

    private fun keyColor(role: Role, theme: KeyboardTheme): Int = when (role) {
        Role.LETTER -> theme.letterKeyColor
        Role.DIGIT -> theme.digitKeyColor
        Role.SERVICE, Role.SPACE -> theme.serviceKeyColor
        Role.ENTER -> theme.accentColor
    }

    private fun textColor(role: Role, theme: KeyboardTheme): Int = when (role) {
        Role.SERVICE, Role.SPACE -> theme.serviceTextColor
        else -> theme.textColor
    }

    private fun cornerRadius(theme: KeyboardTheme): Float = when (theme.shape) {
        "circle" -> dp(keyHeightDp / 2).toFloat()
        "square" -> 0f
        else -> dp(theme.cornerRadius.toInt().coerceIn(0, 40)).toFloat()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics
        ).toInt()
}
