package com.example.emptykeyboard

import android.content.SharedPreferences

/**
 * Снимок настроек, нужных клавиатуре при показе.
 *
 * Раньше `onStartInputView` делал десятки отдельных `getBoolean/getInt/
 * getString`: каждое обращение к SharedPreferences — блокировка и поиск по
 * карте. Здесь настройки читаются одним `all` и разбираются в поля один раз.
 *
 * Значения намеренно повторяют прежние ключи и значения по умолчанию:
 * формат хранения не меняется.
 */
internal data class RuntimeSettings(
    val vibrationEnabled: Boolean,
    val soundEnabled: Boolean,
    val soundSet: String,
    val soundVolumePercent: Int,
    val soundLettersOnly: Boolean,
    val syncDebugEnabled: Boolean,
    val autocorrectEnabled: Boolean,
    val profanitySuggestionsEnabled: Boolean,
    val neuralSuggestionsEnabled: Boolean,
    val suggestionsEnabled: Boolean,
    val clipboardCapsuleEnabled: Boolean,
    val clipboardCapsuleSeconds: Int,
    val recentScreenshotsEnabled: Boolean,
    val screenshotCapsuleSeconds: Int,
    val swipeTypingEnabled: Boolean,
    val swipeTrailEnabled: Boolean,
    val globeKeyEnabled: Boolean,
    val spaceSwipeLanguageEnabled: Boolean,
    val keySymbolsEnabled: Boolean,
    val toolbarCollapsed: Boolean,
    val longPressDelayMs: Long,
    val calculatorEnabled: Boolean,
    val calculatorShowsExpression: Boolean,
    val incognitoMode: Boolean,
    val appContextEnabled: Boolean,
    val animationStyle: String,
    val popupSize: String,
    val fxIntensity: Map<String, Int>,
    val fxColor: Map<String, Int>,
    val animatedWallpaperEnabled: Boolean,
    val animatedWallpaperStyle: String,
    val animatedWallpaperBatterySaver: Boolean
) {

    /** Влияет ли снимок на уже собранное оформление клавиатуры. */
    fun hasStyleChanges(other: RuntimeSettings): Boolean =
        animationStyle != other.animationStyle ||
            popupSize != other.popupSize ||
            fxIntensity != other.fxIntensity ||
            fxColor != other.fxColor ||
            animatedWallpaperEnabled != other.animatedWallpaperEnabled ||
            animatedWallpaperStyle != other.animatedWallpaperStyle ||
            animatedWallpaperBatterySaver != other.animatedWallpaperBatterySaver

    companion object {

        fun read(prefs: SharedPreferences): RuntimeSettings {
            val values = prefs.all
            val intensity = HashMap<String, Int>(KeyboardAnimationStyles.TUNABLE.size)
            val colors = HashMap<String, Int>(KeyboardAnimationStyles.TUNABLE.size)
            for (style in KeyboardAnimationStyles.TUNABLE) {
                intensity[style] = values.int(fxIntensityKey(style), DEFAULT_FX_INTENSITY)
                    .coerceIn(0, 100)
                colors[style] = values.int(fxColorKey(style), 0)
            }
            return RuntimeSettings(
                vibrationEnabled = values.bool("vibration", true),
                soundEnabled = values.bool("sound", true),
                soundSet = KeySoundSets.normalize(
                    values.string(KeySoundPrefs.SET, KeySoundPrefs.DEFAULT_SET)
                ),
                soundVolumePercent = values.int(
                    KeySoundPrefs.VOLUME,
                    KeySoundPrefs.DEFAULT_VOLUME
                ).coerceIn(0, 100),
                soundLettersOnly = values.bool(KeySoundPrefs.LETTERS_ONLY, false),
                syncDebugEnabled = values.bool(PREF_SYNC_DEBUG, false),
                autocorrectEnabled = values.bool("autocorrect", true),
                profanitySuggestionsEnabled = values.bool(PREF_PROFANITY_SUGGESTIONS, true),
                neuralSuggestionsEnabled = values.bool(PREF_NEURAL_SUGGESTIONS, true),
                suggestionsEnabled = values.bool(PREF_SUGGESTIONS_ENABLED, true),
                clipboardCapsuleEnabled = values.bool(PREF_CLIPBOARD_CAPSULE, true),
                clipboardCapsuleSeconds = values.int(
                    PREF_CLIPBOARD_CAPSULE_SECONDS,
                    ClipboardPanel.CAPSULE_DEFAULT_SECONDS
                ).coerceIn(
                    ClipboardPanel.CAPSULE_MIN_SECONDS,
                    ClipboardPanel.CAPSULE_MAX_SECONDS
                ),
                recentScreenshotsEnabled = values.bool(PREF_RECENT_SCREENSHOTS, true),
                screenshotCapsuleSeconds = values.int(
                    PREF_SCREENSHOT_CAPSULE_SECONDS,
                    RecentScreenshots.CAPSULE_DEFAULT_SECONDS
                ).coerceIn(
                    RecentScreenshots.CAPSULE_MIN_SECONDS,
                    RecentScreenshots.CAPSULE_MAX_SECONDS
                ),
                swipeTypingEnabled = values.bool(PREF_SWIPE_TYPING, false),
                swipeTrailEnabled = values.bool(PREF_SWIPE_TRAIL, true),
                globeKeyEnabled = values.bool(PREF_GLOBE_KEY, false),
                spaceSwipeLanguageEnabled = values.bool(PREF_SPACE_SWIPE_LANGUAGE, true),
                keySymbolsEnabled = values.bool(PREF_KEY_SYMBOLS, true),
                toolbarCollapsed = values.bool(PREF_TOOLBAR_COLLAPSED, false),
                longPressDelayMs = values.int(PREF_LONG_PRESS_DELAY, DEFAULT_LONG_PRESS_DELAY_MS)
                    .coerceIn(MIN_LONG_PRESS_DELAY_MS, MAX_LONG_PRESS_DELAY_MS).toLong(),
                calculatorEnabled = values.bool(PREF_CALCULATOR_ENABLED, true),
                calculatorShowsExpression = values.string(
                    PREF_CALCULATOR_FORMAT,
                    CalculatorFormats.RESULT
                ) == CalculatorFormats.EXPRESSION,
                incognitoMode = values.bool(PREF_INCOGNITO, false),
                appContextEnabled = values.bool(PREF_APP_CONTEXT, true),
                animationStyle = values.string(
                    PREF_ANIMATION_STYLE,
                    KeyboardAnimationStyles.POPUP
                ) ?: KeyboardAnimationStyles.POPUP,
                popupSize = values.string(PREF_POPUP_SIZE, KeyboardPopupSizes.MEDIUM)
                    ?: KeyboardPopupSizes.MEDIUM,
                fxIntensity = intensity,
                fxColor = colors,
                animatedWallpaperEnabled = values.bool(PREF_ANIMATED_WALLPAPER, false),
                animatedWallpaperStyle = AnimatedWallpaperStyles.normalize(
                    values.string(PREF_ANIMATED_WALLPAPER_STYLE, AnimatedWallpaperStyles.GRADIENT)
                ),
                animatedWallpaperBatterySaver = values.bool(PREF_ANIMATED_BATTERY_SAVER, false)
            )
        }

        private fun Map<String, *>.bool(key: String, default: Boolean): Boolean =
            this[key] as? Boolean ?: default

        private fun Map<String, *>.int(key: String, default: Int): Int =
            this[key] as? Int ?: default

        private fun Map<String, *>.string(key: String, default: String): String? =
            this[key] as? String ?: default
    }
}
