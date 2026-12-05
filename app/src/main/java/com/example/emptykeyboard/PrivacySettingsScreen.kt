package com.example.emptykeyboard

/**
 * Раздел «Приватность»: приватный режим и работа с выученным.
 */
internal fun showPrivacySettings(activity: MainActivity, rows: SettingsRows) {
    rows.screen(
        title = rows.text(R.string.settings_section_privacy),
        onBack = { activity.showSettingsHub() }
    ) { body ->
        val prefs = activity.sharedPrefs

        rows.addSection(body, R.string.settings_group_privacy)
        val privacy = rows.card(body)
        rows.addSwitch(
            privacy,
            R.string.main_switch_incognito,
            R.string.main_switch_incognito_hint,
            prefs.getBoolean(PREF_INCOGNITO, false)
        ) { checked -> prefs.edit().putBoolean(PREF_INCOGNITO, checked).apply() }

        rows.addSection(body, R.string.settings_group_learned)
        val learned = rows.card(body)
        rows.addInfo(
            learned,
            rows.text(R.string.settings_learned_size_title),
            rows.text(R.string.main_learned_size, activity.learnedModelSize())
        )
        rows.addAction(
            learned,
            R.string.main_learned_export,
            rows.text(R.string.main_learned_export_hint)
        ) {
            activity.exportModelLauncher.launch("emptykeyboard-learned.bin")
        }
        rows.addAction(
            learned,
            R.string.main_learned_import,
            rows.text(R.string.main_learned_import_hint)
        ) {
            activity.importModelLauncher.launch(
                arrayOf("application/octet-stream", "*/*")
            )
        }
        rows.addAction(
            learned,
            R.string.main_clear_learned,
            rows.text(R.string.settings_clear_learned_hint)
        ) { activity.confirmClearLearnedWords() }
    }
}
