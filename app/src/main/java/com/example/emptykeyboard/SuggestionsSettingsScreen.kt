package com.example.emptykeyboard

/**
 * Раздел «Подсказки»: включение, нейросеть, вычисления, исправление по
 * попаданиям и учёт приложения.
 */
internal fun showSuggestionsSettings(activity: MainActivity, rows: SettingsRows) {
    rows.screen(
        title = rows.text(R.string.settings_section_suggestions),
        onBack = { activity.showSettingsHub() }
    ) { body ->
        val prefs = activity.sharedPrefs

        rows.addSection(body, R.string.settings_group_suggestions)
        val suggestions = rows.card(body)
        rows.addSwitch(
            suggestions,
            R.string.main_switch_suggestions,
            R.string.main_switch_suggestions_hint,
            prefs.getBoolean(PREF_SUGGESTIONS_ENABLED, true)
        ) { checked ->
            prefs.edit().putBoolean(PREF_SUGGESTIONS_ENABLED, checked).apply()
        }
        rows.addSwitch(
            suggestions,
            R.string.main_switch_neural,
            R.string.main_switch_neural_hint,
            prefs.getBoolean(PREF_NEURAL_SUGGESTIONS, true)
        ) { checked ->
            prefs.edit().putBoolean(PREF_NEURAL_SUGGESTIONS, checked).apply()
        }
        rows.addSwitch(
            suggestions,
            R.string.main_switch_app_context,
            R.string.main_switch_app_context_hint,
            prefs.getBoolean(PREF_APP_CONTEXT, true)
        ) { checked -> prefs.edit().putBoolean(PREF_APP_CONTEXT, checked).apply() }

        rows.addSection(body, R.string.settings_group_calculator)
        val calculator = rows.card(body)
        rows.addSwitch(
            calculator,
            R.string.main_switch_calculator,
            R.string.main_switch_calculator_hint,
            prefs.getBoolean(PREF_CALCULATOR_ENABLED, true)
        ) { checked ->
            prefs.edit().putBoolean(PREF_CALCULATOR_ENABLED, checked).apply()
        }
        rows.addChoice(
            calculator,
            R.string.main_calculator_format,
            R.string.main_calculator_format_hint,
            calculatorFormatOptions(activity),
            prefs.getString(PREF_CALCULATOR_FORMAT, CalculatorFormats.RESULT)
                ?: CalculatorFormats.RESULT
        ) { value -> prefs.edit().putString(PREF_CALCULATOR_FORMAT, value).apply() }

        rows.addSection(body, R.string.settings_group_correction)
        val correction = rows.card(body)
        val threshold = prefs.getInt(
            PREF_TOUCH_THRESHOLD,
            SuggestionEngine.DEFAULT_TOUCH_THRESHOLD_TENTHS
        )
        rows.addSlider(
            correction,
            R.string.main_touch_threshold,
            threshold.coerceIn(0, 100),
            0,
            100,
            1,
            { value ->
                rows.text(
                    R.string.main_touch_threshold_hint,
                    rows.text(R.string.main_touch_threshold_value, value / 10.0)
                )
            },
            { value -> prefs.edit().putInt(PREF_TOUCH_THRESHOLD, value).apply() }
        )
    }
}

/** Форматы вставки результата вычисления. */
private fun calculatorFormatOptions(activity: MainActivity): List<Pair<String, String>> =
    listOf(
        CalculatorFormats.RESULT to
            activity.getString(R.string.main_calculator_format_result),
        CalculatorFormats.EXPRESSION to
            activity.getString(R.string.main_calculator_format_expression)
    )
