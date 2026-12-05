package com.example.emptykeyboard

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Раздел «Внешний вид»: темы, обои, профили «День/Ночь», эффекты нажатия
 * и живые обои.
 */
internal fun showAppearanceSettings(activity: MainActivity, rows: SettingsRows) {
    rows.screen(
        title = rows.text(R.string.settings_section_appearance),
        onBack = { activity.showSettingsHub() }
    ) { body ->
        val navigation = rows.card(body)
        rows.addAction(
            navigation,
            R.string.main_tile_themes,
            rows.text(R.string.main_tile_themes_hint)
        ) { activity.showThemesScreen() }
        rows.addAction(
            navigation,
            R.string.main_tile_wallpaper,
            rows.text(R.string.main_tile_wallpaper_hint)
        ) { activity.showWallpapersScreen() }
        rows.addAction(
            navigation,
            R.string.main_tile_layout,
            rows.text(R.string.main_tile_layout_hint)
        ) { activity.showEditorScreen() }

        rows.addSection(body, R.string.settings_group_profiles)
        val profiles = rows.card(body)
        rows.addSwitch(
            profiles,
            R.string.main_switch_profiles,
            R.string.main_switch_profiles_hint,
            ThemeProfiles.isEnabled(activity)
        ) { checked ->
            ThemeProfiles.setEnabled(activity, checked)
        }
        rows.addChoice(
            profiles,
            R.string.main_profile_day_theme,
            R.string.main_profile_theme_hint,
            themeOptions(activity),
            ThemeProfiles.dayTheme(activity)
        ) { value -> ThemeProfiles.setDayTheme(activity, value) }
        rows.addChoice(
            profiles,
            R.string.main_profile_night_theme,
            R.string.main_profile_theme_hint,
            themeOptions(activity),
            ThemeProfiles.nightTheme(activity)
        ) { value -> ThemeProfiles.setNightTheme(activity, value) }
        rows.addChoice(
            profiles,
            R.string.main_profile_day_start,
            R.string.main_profile_hour_hint,
            hourOptions(activity),
            ThemeProfiles.dayStart(activity).toString()
        ) { value ->
            ThemeProfiles.setDayStart(
                activity,
                value.toIntOrNull() ?: ThemeProfiles.DEFAULT_DAY_START
            )
        }
        rows.addChoice(
            profiles,
            R.string.main_profile_night_start,
            R.string.main_profile_hour_hint,
            hourOptions(activity),
            ThemeProfiles.nightStart(activity).toString()
        ) { value ->
            ThemeProfiles.setNightStart(
                activity,
                value.toIntOrNull() ?: ThemeProfiles.DEFAULT_NIGHT_START
            )
        }
        rows.addHint(body, R.string.settings_profiles_explanation)

        rows.addSection(body, R.string.settings_group_key_fx)
        val fx = rows.card(body)
        val currentStyle = activity.sharedPrefs
            .getString(PREF_ANIMATION_STYLE, KeyboardAnimationStyles.POPUP)
            ?: KeyboardAnimationStyles.POPUP
        val fxRows = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        rows.addChoice(
            fx,
            R.string.main_switch_anim_style,
            R.string.main_switch_anim_style_hint,
            animationStyleOptions(activity),
            currentStyle
        ) { value ->
            activity.sharedPrefs.edit().putString(PREF_ANIMATION_STYLE, value).apply()
            refreshFxRows(activity, rows, fxRows, value)
        }
        fx.addView(fxRows)
        refreshFxRows(activity, rows, fxRows, currentStyle)

        rows.addChoice(
            fx,
            R.string.main_switch_popup_size,
            R.string.main_switch_popup_size_hint,
            popupSizeOptions(activity),
            activity.sharedPrefs.getString(PREF_POPUP_SIZE, KeyboardPopupSizes.MEDIUM)
                ?: KeyboardPopupSizes.MEDIUM
        ) { value ->
            activity.sharedPrefs.edit().putString(PREF_POPUP_SIZE, value).apply()
        }
        rows.addSwitch(
            fx,
            R.string.main_switch_animations,
            R.string.main_switch_animations_hint,
            activity.isEditorAnimationsEnabled()
        ) { checked ->
            activity.sharedPrefs.edit()
                .putBoolean(MainActivity.PREFS_EDITOR_ANIMATIONS, checked)
                .apply()
        }

        rows.addSection(body, R.string.settings_group_animated_wallpaper)
        val animated = rows.card(body)
        rows.addSwitch(
            animated,
            R.string.main_switch_animated_wallpaper,
            R.string.main_switch_animated_wallpaper_hint,
            activity.sharedPrefs.getBoolean(PREF_ANIMATED_WALLPAPER, false)
        ) { checked ->
            activity.sharedPrefs.edit().putBoolean(PREF_ANIMATED_WALLPAPER, checked).apply()
        }
        rows.addChoice(
            animated,
            R.string.main_switch_animated_wallpaper_style,
            R.string.main_switch_animated_wallpaper_style_hint,
            animatedWallpaperOptions(activity),
            activity.sharedPrefs.getString(
                PREF_ANIMATED_WALLPAPER_STYLE,
                AnimatedWallpaperStyles.GRADIENT
            ) ?: AnimatedWallpaperStyles.GRADIENT
        ) { value ->
            activity.sharedPrefs.edit().putString(PREF_ANIMATED_WALLPAPER_STYLE, value).apply()
        }
        rows.addSwitch(
            animated,
            R.string.main_switch_animated_battery,
            R.string.main_switch_animated_battery_hint,
            activity.sharedPrefs.getBoolean(PREF_ANIMATED_BATTERY_SAVER, false)
        ) { checked ->
            activity.sharedPrefs.edit()
                .putBoolean(PREF_ANIMATED_BATTERY_SAVER, checked)
                .apply()
        }
    }
}

/**
 * Строки настройки эффекта выбранного стиля: ползунок интенсивности и цвет.
 * У стилей без регулировок («пузырь», «без анимации») строк нет.
 */
private fun refreshFxRows(
    activity: MainActivity,
    rows: SettingsRows,
    container: LinearLayout,
    style: String
) {
    container.removeAllViews()
    if (style !in KeyboardAnimationStyles.TUNABLE) {
        container.visibility = View.GONE
        return
    }
    container.visibility = View.VISIBLE
    addFxIntensityRow(activity, rows, container, style)
    addFxColorRow(activity, rows, container, style)
}

/** Ползунок интенсивности эффекта: 0–100%, применяется сразу. */
private fun addFxIntensityRow(
    activity: MainActivity,
    rows: SettingsRows,
    container: LinearLayout,
    style: String
) {
    val intensity = activity.sharedPrefs.getInt(fxIntensityKey(style), DEFAULT_FX_INTENSITY)
        .coerceIn(0, 100)
    val row = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        minimumHeight = rows.dp(56)
        setPadding(0, rows.dp(4), 0, rows.dp(4))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }
    val title = TextView(activity).apply {
        text = rows.text(R.string.main_fx_intensity)
        setTextColor(rows.color(R.color.app_text_primary))
        textSize = 15f
    }
    val hint = TextView(activity).apply {
        text = rows.text(R.string.main_fx_intensity_hint, intensity)
        setTextColor(rows.color(R.color.app_text_secondary))
        textSize = 13f
    }
    val seek = SeekBar(activity).apply {
        max = 100
        progress = intensity
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }
    row.addView(title)
    row.addView(hint)
    row.addView(seek)
    container.addView(row)
    seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
            if (!fromUser) return
            hint.text = rows.text(R.string.main_fx_intensity_hint, value)
            activity.sharedPrefs.edit().putInt(fxIntensityKey(style), value).apply()
        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    })
}

/** Выбор цвета эффекта: «акцент темы» и набор готовых цветов. */
private fun addFxColorRow(
    activity: MainActivity,
    rows: SettingsRows,
    container: LinearLayout,
    style: String
) {
    val current = activity.sharedPrefs.getInt(fxColorKey(style), 0)
    val options = fxColorOptions(activity)
    val selectedLabel = options.firstOrNull { it.first == current }?.second
        ?: options.first().second
    val row = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, rows.dp(4), 0, rows.dp(4))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }
    val title = TextView(activity).apply {
        text = rows.text(R.string.main_fx_color)
        setTextColor(rows.color(R.color.app_text_primary))
        textSize = 15f
    }
    val hint = TextView(activity).apply {
        text = rows.text(R.string.main_fx_color_hint, selectedLabel)
        setTextColor(rows.color(R.color.app_text_secondary))
        textSize = 13f
    }
    row.addView(title)
    row.addView(hint)
    var line: LinearLayout? = null
    for (option in options) {
        if (line == null || line.childCount == 5) {
            line = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, rows.dp(6), 0, 0)
            }
            row.addView(line)
        }
        line.addView(
            fxSwatchView(activity, rows, option.first, option.second, option.first == current) {
                activity.sharedPrefs.edit().putInt(fxColorKey(style), option.first).apply()
                refreshFxRows(activity, rows, container, style)
            }
        )
    }
    container.addView(row)
}

/** Кружок цвета: выбранный обведён. */
private fun fxSwatchView(
    activity: MainActivity,
    rows: SettingsRows,
    color: Int,
    label: String,
    selected: Boolean,
    onPick: () -> Unit
): View {
    val drawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(if (color == 0) 0xFF90A4AE.toInt() else color)
        setStroke(
            rows.dp(if (selected) 3 else 1),
            rows.color(
                if (selected) R.color.app_text_primary else R.color.app_text_secondary
            )
        )
    }
    return View(activity).apply {
        layoutParams = LinearLayout.LayoutParams(rows.dp(36), rows.dp(36)).apply {
            marginEnd = rows.dp(10)
        }
        background = drawable
        contentDescription = label
        isClickable = true
        isFocusable = true
        minimumWidth = rows.dp(48)
        minimumHeight = rows.dp(48)
        setOnClickListener { onPick() }
    }
}

private fun animationStyleOptions(activity: MainActivity): List<Pair<String, String>> = listOf(
    KeyboardAnimationStyles.POPUP to activity.getString(R.string.main_anim_style_popup),
    KeyboardAnimationStyles.HIGHLIGHT to activity.getString(R.string.main_anim_style_highlight),
    KeyboardAnimationStyles.WAVE to activity.getString(R.string.main_anim_style_wave),
    KeyboardAnimationStyles.SPARKS to activity.getString(R.string.main_anim_style_sparks),
    KeyboardAnimationStyles.TRAIL to activity.getString(R.string.main_anim_style_trail),
    KeyboardAnimationStyles.POP to activity.getString(R.string.main_anim_style_pop),
    KeyboardAnimationStyles.NONE to activity.getString(R.string.main_anim_style_none)
)

private fun popupSizeOptions(activity: MainActivity): List<Pair<String, String>> = listOf(
    KeyboardPopupSizes.SMALL to activity.getString(R.string.main_popup_size_small),
    KeyboardPopupSizes.MEDIUM to activity.getString(R.string.main_popup_size_medium),
    KeyboardPopupSizes.LARGE to activity.getString(R.string.main_popup_size_large)
)

private fun fxColorOptions(activity: MainActivity): List<Pair<Int, String>> = listOf(
    0 to activity.getString(R.string.main_fx_color_auto),
    0xFFFFFFFF.toInt() to "#FFFFFF",
    0xFFFF5252.toInt() to "#FF5252",
    0xFFFFB74D.toInt() to "#FFB74D",
    0xFFFFF176.toInt() to "#FFF176",
    0xFF69F0AE.toInt() to "#69F0AE",
    0xFF40C4FF.toInt() to "#40C4FF",
    0xFF536DFE.toInt() to "#536DFE",
    0xFFB388FF.toInt() to "#B388FF",
    0xFFF48FB1.toInt() to "#F48FB1"
)

private fun themeOptions(activity: MainActivity): List<Pair<String, String>> =
    (ThemeStore.builtInThemes(activity) + ThemeStore.userThemes(activity))
        .map { it.id to it.name }

private fun hourOptions(activity: MainActivity): List<Pair<String, String>> =
    (0..23).map { hour ->
        hour.toString() to String.format(Locale.US, "%d:00", hour)
    }

private fun animatedWallpaperOptions(activity: MainActivity): List<Pair<String, String>> = listOf(
    AnimatedWallpaperStyles.GRADIENT to
        activity.getString(R.string.main_animated_style_gradient),
    AnimatedWallpaperStyles.SNOW to
        activity.getString(R.string.main_animated_style_snow),
    AnimatedWallpaperStyles.RAIN to
        activity.getString(R.string.main_animated_style_rain),
    AnimatedWallpaperStyles.STARS to
        activity.getString(R.string.main_animated_style_stars)
)
