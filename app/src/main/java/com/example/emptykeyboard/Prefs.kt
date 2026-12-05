package com.example.emptykeyboard

import android.content.Context
import android.content.SharedPreferences

/**
 * Настройки приложения.
 *
 * Это обычный файл настроек Android, а не экран настроек: имя файла такое
 * же, как у PreferenceManager из androidx.preference, поэтому настройки,
 * сохранённые прежней версией, остаются на месте. Отдельная библиотека
 * ради одного обращения к настройкам не нужна — androidx.preference весит
 * заметно больше, чем эти несколько строк.
 */
internal object Prefs {

    /** Файл настроек приложения. */
    fun of(context: Context): SharedPreferences =
        context.getSharedPreferences(
            context.packageName + "_preferences",
            Context.MODE_PRIVATE
        )
}
