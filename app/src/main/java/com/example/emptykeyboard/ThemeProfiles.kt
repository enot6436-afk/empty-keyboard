package com.example.emptykeyboard

import android.content.Context
import java.util.Calendar

/**
 * Профили «День» и «Ночь».
 *
 * У каждого профиля своя тема. Когда профили включены, тема выбирается по
 * времени суток: днём — дневная, ночью — ночная. Выбор хранится отдельно от
 * обычной выбранной темы, поэтому профили можно выключить и вернуться к
 * прежнему оформлению.
 */
internal object ThemeProfiles {

    private const val PREFS_NAME = "keyboard_profiles"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DAY_THEME = "day_theme"
    private const val KEY_NIGHT_THEME = "night_theme"
    private const val KEY_DAY_START = "day_start"
    private const val KEY_NIGHT_START = "night_start"

    /** Дневная тема по умолчанию: встроенная светлая. */
    const val DEFAULT_DAY_THEME = "light"

    /** Ночная тема по умолчанию: встроенная тёмная. */
    const val DEFAULT_NIGHT_THEME = "midnight"

    /** День начинается в 7:00. */
    const val DEFAULT_DAY_START = 7

    /** Ночь начинается в 19:00. */
    const val DEFAULT_NIGHT_START = 19

    data class Settings(
        val enabled: Boolean,
        val dayTheme: String,
        val nightTheme: String,
        val dayStart: Int,
        val nightStart: Int
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun settings(context: Context): Settings {
        val p = prefs(context)
        return Settings(
            enabled = p.getBoolean(KEY_ENABLED, false),
            dayTheme = p.getString(KEY_DAY_THEME, DEFAULT_DAY_THEME) ?: DEFAULT_DAY_THEME,
            nightTheme = p.getString(KEY_NIGHT_THEME, DEFAULT_NIGHT_THEME) ?: DEFAULT_NIGHT_THEME,
            dayStart = p.getInt(KEY_DAY_START, DEFAULT_DAY_START).coerceIn(0, 23),
            nightStart = p.getInt(KEY_NIGHT_START, DEFAULT_NIGHT_START).coerceIn(0, 23)
        )
    }

    fun isEnabled(context: Context): Boolean = settings(context).enabled

    fun dayTheme(context: Context): String = settings(context).dayTheme

    fun nightTheme(context: Context): String = settings(context).nightTheme

    fun dayStart(context: Context): Int = settings(context).dayStart

    fun nightStart(context: Context): Int = settings(context).nightStart

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun setDayTheme(context: Context, id: String) {
        prefs(context).edit().putString(KEY_DAY_THEME, id).apply()
    }

    fun setNightTheme(context: Context, id: String) {
        prefs(context).edit().putString(KEY_NIGHT_THEME, id).apply()
    }

    fun setDayStart(context: Context, hour: Int) {
        prefs(context).edit().putInt(KEY_DAY_START, hour.coerceIn(0, 23)).apply()
    }

    fun setNightStart(context: Context, hour: Int) {
        prefs(context).edit().putInt(KEY_NIGHT_START, hour.coerceIn(0, 23)).apply()
    }

    fun reset(context: Context) {
        prefs(context).edit().clear().apply()
    }

    /**
     * Тема активного профиля или `null`, если профили выключены.
     *
     * Днём считается промежуток от [Settings.dayStart] до [Settings.nightStart];
     * если день начинается позже ночи, промежуток переходит через полночь.
     */
    fun activeThemeId(context: Context, hour: Int = currentHour()): String? {
        val settings = settings(context)
        if (!settings.enabled) return null
        return if (isDay(hour, settings.dayStart, settings.nightStart)) {
            settings.dayTheme
        } else {
            settings.nightTheme
        }
    }

    internal fun isDay(hour: Int, dayStart: Int, nightStart: Int): Boolean {
        val h = hour.coerceIn(0, 23)
        val start = dayStart.coerceIn(0, 23)
        val end = nightStart.coerceIn(0, 23)
        if (start == end) return true
        return if (start < end) {
            h >= start && h < end
        } else {
            h >= start || h < end
        }
    }

    private fun currentHour(): Int =
        Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
}
