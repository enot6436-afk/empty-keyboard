package com.example.emptykeyboard

/**
 * Настройки самого приложения, а не клавиатуры.
 *
 * Открываются шестерёнкой в шапке главного экрана. Здесь только то, что
 * относится к оболочке: тема окон, язык интерфейса, разрешения и «О приложении».
 * Всё, что меняет клавиатуру, живёт на главном экране за кнопкой
 * «Настройки клавиатуры».
 */
internal fun showAppSettings(activity: MainActivity, rows: SettingsRows) {
    rows.screen(
        title = rows.text(R.string.app_settings_title),
        onBack = { activity.showMainScreen() }
    ) { body ->
        rows.addSection(body, R.string.settings_group_application)

        val look = rows.card(body)
        rows.addChoice(
            look,
            R.string.app_theme_title,
            R.string.app_theme_hint,
            listOf(
                AppThemeModes.SYSTEM to rows.text(R.string.app_theme_system),
                AppThemeModes.LIGHT to rows.text(R.string.app_theme_light),
                AppThemeModes.DARK to rows.text(R.string.app_theme_dark)
            ),
            activity.appThemeMode()
        ) { value -> activity.setAppThemeMode(value) }

        rows.addAction(
            look,
            R.string.app_language_title,
            rows.text(R.string.app_language_hint, rows.text(R.string.app_language_ru))
        ) {
            // Перевода пока нет: честно говорим об этом, а не показываем
            // список из одного языка как рабочий выбор.
            android.widget.Toast.makeText(
                activity,
                activity.getString(R.string.app_language_soon),
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }

        rows.addSection(body, R.string.settings_group_permissions)
        val permissions = rows.card(body)
        rows.addAction(
            permissions,
            R.string.app_permission_mic,
            rows.text(
                R.string.app_permission_mic_hint,
                rows.text(
                    if (activity.isMicPermissionAllowed()) R.string.app_permission_granted
                    else R.string.app_permission_denied
                )
            )
        ) {
            if (activity.isMicPermissionAllowed()) {
                activity.openSystemAppSettings()
            } else {
                activity.requestMicPermissionFromSettings()
            }
        }
        rows.addAction(
            permissions,
            R.string.app_permission_photos,
            rows.text(
                R.string.app_permission_photos_hint,
                rows.text(
                    if (activity.isGalleryPermissionAllowed()) R.string.app_permission_granted
                    else R.string.app_permission_denied
                )
            )
        ) {
            if (activity.isGalleryPermissionAllowed()) {
                activity.openSystemAppSettings()
            } else {
                activity.requestGalleryPermissionFromSettings()
            }
        }
        rows.addHint(body, R.string.app_settings_hint)

        rows.addSection(body, R.string.settings_group_about)
        val about = rows.card(body)
        rows.addInfo(
            about,
            rows.text(R.string.settings_version_title),
            activity.appVersionName()
        )
        rows.addAction(
            about,
            R.string.settings_section_about,
            rows.text(R.string.settings_section_about_hint)
        ) { activity.showSettingsSection(SettingsSections.ABOUT) }
    }
}
