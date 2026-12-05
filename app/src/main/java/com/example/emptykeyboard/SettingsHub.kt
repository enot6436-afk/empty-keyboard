package com.example.emptykeyboard

/**
 * Идентификаторы разделов настроек.
 *
 * Строки используются и в навигации, и в onSaveInstanceState: при повороте
 * экрана приложение возвращается в тот же раздел.
 */
internal object SettingsSections {
    const val APPEARANCE = "appearance"
    const val TYPING = "typing"
    const val SUGGESTIONS = "suggestions"
    const val TOOLS = "tools"
    const val PRIVACY = "privacy"
    const val ABOUT = "about"

    /** Настройки самого приложения: тема, язык, разрешения, «О приложении». */
    const val APP = "app"

    fun isValid(id: String?): Boolean = id in setOf(
        APPEARANCE,
        TYPING,
        SUGGESTIONS,
        TOOLS,
        PRIVACY,
        ABOUT,
        APP
    )
}

/**
 * Переходы в разделы настроек.
 *
 * Главный экран — обзор. Настройки клавиатуры открываются кнопкой на главном
 * экране, настройки самого приложения — шестерёнкой в шапке. Внутри — общий
 * список разделов, каждый раздел рисуется кодом поверх activity_main.
 */
internal class SettingsScreens(private val activity: MainActivity) {

    private val rows = SettingsRows(activity)

    /** Хаб «Настройки клавиатуры»: внешний вид, ввод, подсказки, инструменты. */
    fun showHub() {
        rows.screen(
            title = rows.text(R.string.settings_hub_title),
            onBack = { activity.showMainScreen() }
        ) { body ->
            val card = rows.card(body)
            rows.addNavRow(
                card,
                R.drawable.ic_palette,
                R.string.settings_section_appearance,
                R.string.settings_section_appearance_hint
            ) { activity.showSettingsSection(SettingsSections.APPEARANCE) }
            rows.addNavRow(
                card,
                R.drawable.ic_tune,
                R.string.settings_section_typing,
                R.string.settings_section_typing_hint
            ) { activity.showSettingsSection(SettingsSections.TYPING) }
            rows.addNavRow(
                card,
                R.drawable.ic_check,
                R.string.settings_section_suggestions,
                R.string.settings_section_suggestions_hint
            ) { activity.showSettingsSection(SettingsSections.SUGGESTIONS) }
            rows.addNavRow(
                card,
                R.drawable.ic_settings,
                R.string.settings_section_tools,
                R.string.settings_section_tools_hint
            ) { activity.showSettingsSection(SettingsSections.TOOLS) }
            rows.addNavRow(
                card,
                R.drawable.ic_lock,
                R.string.settings_section_privacy,
                R.string.settings_section_privacy_hint
            ) { activity.showSettingsSection(SettingsSections.PRIVACY) }
            rows.addHint(body, R.string.settings_hub_hint)
        }
    }

    fun showSection(id: String) {
        when (id) {
            SettingsSections.APPEARANCE -> showAppearanceSettings(activity, rows)
            SettingsSections.TYPING -> showTypingSettings(activity, rows)
            SettingsSections.SUGGESTIONS -> showSuggestionsSettings(activity, rows)
            SettingsSections.TOOLS -> showToolsSettings(activity, rows)
            SettingsSections.PRIVACY -> showPrivacySettings(activity, rows)
            SettingsSections.ABOUT -> showAboutSettings(activity, rows)
            SettingsSections.APP -> showAppSettings(activity, rows)
            else -> activity.showMainScreen()
        }
    }
}
