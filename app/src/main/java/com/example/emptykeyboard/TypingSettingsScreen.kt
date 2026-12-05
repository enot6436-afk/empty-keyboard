package com.example.emptykeyboard

import android.widget.LinearLayout

/**
 * Раздел «Ввод»: вибрация и звук, ряд цифр, порог удержания, автокоррекция,
 * свайп и клавиши-переключатели.
 */
internal fun showTypingSettings(activity: MainActivity, rows: SettingsRows) {
    rows.screen(
        title = rows.text(R.string.settings_section_typing),
        onBack = { activity.showSettingsHub() }
    ) { body ->
        val prefs = activity.sharedPrefs

        rows.addSection(body, R.string.settings_group_feedback)
        val feedback = rows.card(body)
        rows.addSwitch(
            feedback,
            R.string.main_switch_vibration,
            R.string.main_switch_vibration_hint,
            prefs.getBoolean("vibration", true)
        ) { checked -> prefs.edit().putBoolean("vibration", checked).apply() }
        rows.addSwitch(
            feedback,
            R.string.main_switch_sound,
            R.string.main_switch_sound_hint,
            prefs.getBoolean("sound", true)
        ) { checked -> prefs.edit().putBoolean("sound", checked).apply() }
        val soundSet = KeySoundSets.normalize(prefs.getString(KeySoundPrefs.SET, null))
        val soundVolume = prefs.getInt(KeySoundPrefs.VOLUME, KeySoundPrefs.DEFAULT_VOLUME)
        rows.addAction(
            feedback,
            R.string.main_sounds_row,
            rows.text(
                R.string.main_sounds_row_hint,
                KeySoundSets.titleOf(soundSet),
                soundVolume
            )
        ) { activity.showSoundsScreen() }

        rows.addSection(body, R.string.settings_group_keyboard)
        val keyboard = rows.card(body)
        addDigitRowSettings(activity, rows, keyboard)
        rows.addSwitch(
            keyboard,
            R.string.main_switch_key_symbols,
            R.string.main_switch_key_symbols_hint,
            prefs.getBoolean(PREF_KEY_SYMBOLS, true)
        ) { checked -> prefs.edit().putBoolean(PREF_KEY_SYMBOLS, checked).apply() }
        rows.addSlider(
            keyboard,
            R.string.main_long_press_delay,
            prefs.getInt(PREF_LONG_PRESS_DELAY, DEFAULT_LONG_PRESS_DELAY_MS)
                .coerceIn(MIN_LONG_PRESS_DELAY_MS, MAX_LONG_PRESS_DELAY_MS),
            MIN_LONG_PRESS_DELAY_MS,
            MAX_LONG_PRESS_DELAY_MS,
            10,
            { value -> rows.text(R.string.main_long_press_delay_hint, value) },
            { value -> prefs.edit().putInt(PREF_LONG_PRESS_DELAY, value).apply() }
        )

        rows.addHint(body, R.string.settings_digit_row_note)

        rows.addSection(body, R.string.settings_group_typing)
        val typing = rows.card(body)
        rows.addSwitch(
            typing,
            R.string.main_switch_autocorrect,
            R.string.main_switch_autocorrect_hint,
            prefs.getBoolean("autocorrect", true)
        ) { checked -> prefs.edit().putBoolean("autocorrect", checked).apply() }
        rows.addSwitch(
            typing,
            R.string.main_switch_backspace_words,
            R.string.main_switch_backspace_words_hint,
            prefs.getBoolean(PREF_BACKSPACE_DELETE_WORDS, false)
        ) { checked ->
            prefs.edit().putBoolean(PREF_BACKSPACE_DELETE_WORDS, checked).apply()
        }
        rows.addSwitch(
            typing,
            R.string.main_switch_profanity,
            R.string.main_switch_profanity_hint,
            prefs.getBoolean(PREF_PROFANITY_SUGGESTIONS, true)
        ) { checked ->
            prefs.edit().putBoolean(PREF_PROFANITY_SUGGESTIONS, checked).apply()
        }
        rows.addSwitch(
            typing,
            R.string.main_switch_swipe,
            R.string.main_switch_swipe_hint,
            prefs.getBoolean(PREF_SWIPE_TYPING, false)
        ) { checked -> prefs.edit().putBoolean(PREF_SWIPE_TYPING, checked).apply() }
        rows.addSwitch(
            typing,
            R.string.main_switch_swipe_trail,
            R.string.main_switch_swipe_trail_hint,
            prefs.getBoolean(PREF_SWIPE_TRAIL, true)
        ) { checked -> prefs.edit().putBoolean(PREF_SWIPE_TRAIL, checked).apply() }

        rows.addSection(body, R.string.settings_group_keys)
        val keys = rows.card(body)
        rows.addSwitch(
            keys,
            R.string.main_switch_globe_key,
            R.string.main_switch_globe_key_hint,
            prefs.getBoolean(PREF_GLOBE_KEY, false)
        ) { checked -> prefs.edit().putBoolean(PREF_GLOBE_KEY, checked).apply() }
        rows.addSwitch(
            keys,
            R.string.main_switch_enter_swap,
            R.string.main_switch_enter_swap_hint,
            prefs.getBoolean(PREF_ENTER_SWAP, false)
        ) { checked -> prefs.edit().putBoolean(PREF_ENTER_SWAP, checked).apply() }
        rows.addSwitch(
            keys,
            R.string.main_switch_space_swipe_language,
            R.string.main_switch_space_swipe_language_hint,
            prefs.getBoolean(PREF_SPACE_SWIPE_LANGUAGE, true)
        ) { checked ->
            prefs.edit().putBoolean(PREF_SPACE_SWIPE_LANGUAGE, checked).apply()
        }
    }
}

/**
 * Быстрая настройка ряда цифр без конструктора раскладки.
 *
 * Правит сам ряд во всех раскладках: показ, высоту и ширину. Клавиатура
 * подхватывает новые значения при следующем показе.
 */
private fun addDigitRowSettings(
    activity: MainActivity,
    rows: SettingsRows,
    container: LinearLayout
) {
    val bundle = activity.layoutRepository.load()
    val digitRows = allDigitRows(bundle)
    val reference = bundle.layouts[activity.currentLayoutId]
        ?.rows
        ?.firstOrNull { it.isDigitRow() }
        ?: digitRows.firstOrNull()
    val visible = reference?.let { !it.hidden } ?: true
    val height = (reference?.height?.toInt() ?: 48).coerceIn(24, 60)
    val width = ((reference?.widthScale ?: 1f) * 100).toInt().coerceIn(70, 110)

    rows.addSwitch(
        container,
        R.string.main_digit_row,
        R.string.main_digit_row_hint,
        visible
    ) { checked -> updateDigitRows(activity) { row -> row.hidden = !checked } }

    rows.addSlider(
        container,
        R.string.main_digit_row_height,
        height,
        24,
        60,
        1,
        { value -> rows.text(R.string.main_digit_row_height_hint, value) },
        {},
        { value ->
            updateDigitRows(activity) { row ->
                row.height = value.toFloat()
                for (key in row.keys) key.rowHeight = row.height
            }
        }
    )

    rows.addSlider(
        container,
        R.string.main_digit_row_width,
        width,
        70,
        110,
        1,
        { value -> rows.text(R.string.main_digit_row_width_hint, value) },
        {},
        { value ->
            updateDigitRows(activity) { row -> row.widthScale = value / 100f }
        }
    )
}

private fun allDigitRows(bundle: LayoutBundle): List<KeyRow> =
    bundle.layouts.values.flatMap { layout ->
        layout.rows.filter { it.isDigitRow() }
    }

private fun updateDigitRows(activity: MainActivity, transform: (KeyRow) -> Unit) {
    val current = activity.layoutRepository.load()
    val rows = allDigitRows(current)
    if (rows.isEmpty()) return
    for (row in rows) transform(row)
    activity.layoutRepository.save(current)
}
