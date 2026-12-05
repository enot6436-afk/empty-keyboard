package com.example.emptykeyboard

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * Раздел «О приложении»: версия, сброс настроек, отладка для разработчика
 * и заготовка под юридические ссылки.
 */
internal fun showAboutSettings(activity: MainActivity, rows: SettingsRows) {
    rows.screen(
        title = rows.text(R.string.settings_section_about),
        onBack = { activity.showAppSettings() }
    ) { body ->
        rows.addSection(body, R.string.settings_group_about)
        val about = rows.card(body)
        rows.addInfo(
            about,
            rows.text(R.string.settings_version_title),
            activity.appVersionName()
        )
        rows.addAction(
            about,
            R.string.main_reset_all,
            rows.text(R.string.settings_reset_hint)
        ) { activity.confirmResetAllSettings() }

        rows.addSection(body, R.string.settings_group_developer)
        val developer = rows.card(body)
        val debugRows = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            visibility = View.GONE
        }
        rows.addSwitch(
            developer,
            R.string.settings_developer_mode,
            R.string.settings_developer_mode_hint,
            false
        ) { checked ->
            debugRows.visibility = if (checked) View.VISIBLE else View.GONE
        }
        developer.addView(debugRows)
        rows.addSwitch(
            debugRows,
            R.string.main_switch_debug_touch,
            R.string.main_switch_debug_touch_hint,
            activity.sharedPrefs.getBoolean(PREF_DEBUG_TOUCH, false)
        ) { checked ->
            activity.sharedPrefs.edit().putBoolean(PREF_DEBUG_TOUCH, checked).apply()
        }
        rows.addSwitch(
            debugRows,
            R.string.main_switch_sync_debug,
            R.string.main_switch_sync_debug_hint,
            activity.sharedPrefs.getBoolean(PREF_SYNC_DEBUG, false)
        ) { checked ->
            activity.sharedPrefs.edit().putBoolean(PREF_SYNC_DEBUG, checked).apply()
        }

        // Заготовка: когда появятся тексты, вернуть сюда
        // R.string.settings_privacy_policy и R.string.settings_licenses.
        val legal = legalLinks()
        if (legal.isNotEmpty()) {
            rows.addSection(body, R.string.settings_group_legal)
            val legalCard = rows.card(body)
            for (titleRes in legal) {
                rows.addAction(
                    legalCard,
                    titleRes,
                    rows.text(R.string.settings_legal_ready_hint)
                ) { }
            }
        }
    }
}

/** Пока текстов нет — список пуст, пустые ссылки не показываются. */
private fun legalLinks(): List<Int> = emptyList()
