package com.example.emptykeyboard

import java.util.Locale

/**
 * Раздел «Инструменты»: буфер обмена, свежие скриншоты, сниппеты, перевод,
 * ответ на сообщение и состояние голосового ввода.
 */
internal fun showToolsSettings(activity: MainActivity, rows: SettingsRows) {
    rows.screen(
        title = rows.text(R.string.settings_section_tools),
        onBack = { activity.showSettingsHub() }
    ) { body ->
        val prefs = activity.sharedPrefs

        rows.addSection(body, R.string.settings_group_clipboard)
        val clipboard = rows.card(body)
        rows.addSwitch(
            clipboard,
            R.string.main_switch_clipboard_capsule,
            R.string.main_switch_clipboard_capsule_hint,
            prefs.getBoolean(PREF_CLIPBOARD_CAPSULE, true)
        ) { checked ->
            prefs.edit().putBoolean(PREF_CLIPBOARD_CAPSULE, checked).apply()
        }

        rows.addSection(body, R.string.settings_group_screenshots)
        val screenshots = rows.card(body)
        val screenshotSwitch = rows.addSwitch(
            screenshots,
            R.string.main_switch_recent_screenshots,
            R.string.main_switch_recent_screenshots_hint,
            prefs.getBoolean(PREF_RECENT_SCREENSHOTS, true)
        ) { checked -> activity.onRecentScreenshotsToggled(checked) }
        activity.screenshotSwitch = screenshotSwitch

        rows.addSection(body, R.string.settings_group_tools)
        val tools = rows.card(body)
        rows.addAction(
            tools,
            R.string.main_tile_snippets,
            rows.text(R.string.main_tile_snippets_hint)
        ) { activity.showSnippetsScreen() }
        rows.addAction(
            tools,
            R.string.main_tile_translate,
            rows.text(R.string.main_tile_translate_hint)
        ) { activity.showTranslationScreen() }

        var updateReplyHint: (() -> Unit)? = null
        val replyHint = rows.addAction(
            tools,
            R.string.main_reply_row,
            replyKeyText(activity)
        ) {
            activity.showReplyKeyDialog { updateReplyHint?.invoke() }
        }
        updateReplyHint = { replyHint.text = replyKeyText(activity) }
        replyHint.text = replyKeyText(activity)

        rows.addSection(body, R.string.settings_group_voice)
        val voice = rows.card(body)
        val voiceValue = rows.addStatus(voice, R.string.main_voice_row)
        voiceValue.text = voiceModeText(activity)
        VoiceRecognition.refresh(activity) {
            if (activity.isFinishing || activity.isDestroyed) return@refresh
            voiceValue.text = voiceModeText(activity)
        }
        rows.addHint(body, R.string.settings_voice_hint)
    }
}

private fun replyKeyText(activity: MainActivity): String =
    if (ReplySettings.hasKey(activity)) {
        activity.getString(R.string.main_reply_row_key_set)
    } else {
        activity.getString(R.string.main_reply_row_key_missing)
    }

/** Текст строки голосового ввода: офлайн или онлайн. */
private fun voiceModeText(activity: MainActivity): String {
    if (!VoiceRecognition.onDeviceAvailable(activity)) {
        return activity.getString(R.string.main_voice_row_online)
    }
    val languages = VoiceRecognition.offlineLanguages(activity)
    if (languages.isEmpty()) {
        return if (VoiceRecognition.isChecked()) {
            activity.getString(R.string.main_voice_row_online)
        } else {
            activity.getString(R.string.main_voice_row_offline_unknown)
        }
    }
    return activity.getString(
        R.string.main_voice_row_offline,
        voiceLanguageNames(activity, languages)
    )
}

/** Названия языков для строки: «русский, английский». */
private fun voiceLanguageNames(activity: MainActivity, tags: List<String>): String =
    tags.joinToString(", ") { tag ->
        when (tag.substringBefore('-').lowercase(Locale.US)) {
            "ru" -> activity.getString(R.string.main_voice_lang_ru)
            "en" -> activity.getString(R.string.main_voice_lang_en)
            else -> tag
        }
    }
