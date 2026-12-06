package com.example.emptykeyboard

import android.content.Context
import android.content.SharedPreferences

/**
 * Настройки ответа: API-ключ, адрес сервиса и модель.
 *
 * Ключ вводит пользователь в приложении, и он же решает, куда уходит текст:
 * своего ключа у приложения нет. Ничего из этого не отправляется без
 * нажатия, а перед первым запросом спрашивается, что текст уходит на сервер.
 *
 * Сам ключ хранится только зашифрованным в отдельном файле `ek_secrets`
 * ([SecretStore]); в общих настройках остаются лишь адрес и модель. Старый
 * открытый ключ из общих настроек переносится при первом чтении и удаляется
 * только после успешной записи шифротекста.
 */
internal object ReplySettings {

    /** Действие: открыть приложение на настройке ключа. */
    const val ACTION_OPEN_SETTINGS = "com.example.emptykeyboard.action.OPEN_REPLY_SETTINGS"

    /** Адрес сервиса по умолчанию: API, совместимый с OpenAI. */
    const val DEFAULT_ENDPOINT = "https://api.openai.com/v1"

    /** Модель по умолчанию. */
    const val DEFAULT_MODEL = "gpt-4o-mini"

    /** Ключ старого формата: открытым текстом в общих настройках. */
    private const val PREF_API_KEY_LEGACY = "reply_api_key"
    private const val PREF_ENDPOINT = "reply_endpoint"
    private const val PREF_MODEL = "reply_model"
    private const val PREF_WARNING_ACCEPTED = "reply_warning_accepted"

    /** API-ключ пользователя: расшифрованный или перенесённый из старого места. */
    fun apiKey(context: Context): String =
        apiKey(SecretStore.forContext(context), Prefs.of(context))

    /** Адрес сервиса: свой или тот, что стоял изначально. */
    fun endpoint(context: Context): String = endpoint(Prefs.of(context))

    /** Модель сервиса: своя или та, что стояла изначально. */
    fun model(context: Context): String = model(Prefs.of(context))

    /** Задан ли ключ: без него кнопка ответа бесполезна. */
    fun hasKey(context: Context): Boolean = apiKey(context).isNotEmpty()

    /** Сохранённый ключ есть, но расшифровать его не удалось. */
    fun keyUnreadable(context: Context): Boolean =
        keyUnreadable(SecretStore.forContext(context), Prefs.of(context))

    /**
     * Сохраняет настройки: пустой ключ означает, что ключа нет.
     *
     * Возвращает `true`, если ключ сохранён (или его намеренно нет). При сбое
     * шифрования старый ключ не удаляется, а метод возвращает `false`.
     */
    fun save(context: Context, apiKey: String, endpoint: String, model: String): Boolean =
        save(SecretStore.forContext(context), Prefs.of(context), apiKey, endpoint, model)

    /** Убирает ключ и адрес сервиса. */
    fun clear(context: Context) {
        clear(SecretStore.forContext(context), Prefs.of(context))
    }

    /** Принимал ли пользователь предупреждение о передаче текста на сервер. */
    fun warningAccepted(context: Context): Boolean =
        Prefs.of(context).getBoolean(PREF_WARNING_ACCEPTED, false)

    /** Предупреждение принято: в следующий раз оно не показывается. */
    fun acceptWarning(context: Context) {
        Prefs.of(context).edit().putBoolean(PREF_WARNING_ACCEPTED, true).apply()
    }

    /**
     * Чтение ключа с миграцией старого открытого значения.
     *
     * Порядок важен: сначала пробуем зашифрованное хранилище; если там пусто,
     * берём старый ключ из общих настроек и только после успешной записи
     * шифротекста удаляем открытую копию. При сбое шифрования старый ключ
     * остаётся на месте и возвращается вызывающему.
     */
    internal fun apiKey(secrets: SecretStore, legacy: SharedPreferences): String {
        val stored = secrets.read()?.trim().orEmpty()
        if (stored.isNotEmpty()) {
            // Зашифрованная копия уже есть — открытый остаток больше не нужен.
            removeLegacyKey(legacy)
            return stored
        }
        val old = legacy.getString(PREF_API_KEY_LEGACY, null)?.trim().orEmpty()
        if (old.isEmpty()) return ""
        return if (secrets.write(old)) {
            removeLegacyKey(legacy)
            old
        } else {
            old
        }
    }

    /** Ключ был сохранён, но не расшифровывается и запасной копии нет. */
    internal fun keyUnreadable(secrets: SecretStore, legacy: SharedPreferences): Boolean {
        if (!secrets.isUnreadable()) return false
        return legacy.getString(PREF_API_KEY_LEGACY, null).isNullOrBlank()
    }

    internal fun save(
        secrets: SecretStore,
        legacy: SharedPreferences,
        apiKey: String,
        endpoint: String,
        model: String
    ): Boolean {
        val key = apiKey.trim()
        val stored = if (key.isEmpty()) {
            secrets.clear()
            true
        } else {
            secrets.write(key)
        }
        val editor = legacy.edit()
            .putString(PREF_ENDPOINT, endpoint.trim())
            .putString(PREF_MODEL, model.trim())
        // Открытую копию удаляем только когда зашифрованная запись состоялась.
        if (stored) editor.remove(PREF_API_KEY_LEGACY)
        editor.apply()
        return stored
    }

    internal fun clear(secrets: SecretStore, legacy: SharedPreferences) {
        secrets.clear()
        legacy.edit()
            .remove(PREF_API_KEY_LEGACY)
            .remove(PREF_ENDPOINT)
            .remove(PREF_MODEL)
            .apply()
    }

    private fun endpoint(prefs: SharedPreferences): String =
        prefs.getString(PREF_ENDPOINT, null)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_ENDPOINT

    private fun model(prefs: SharedPreferences): String =
        prefs.getString(PREF_MODEL, null)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_MODEL

    private fun removeLegacyKey(legacy: SharedPreferences) {
        if (legacy.contains(PREF_API_KEY_LEGACY)) {
            legacy.edit().remove(PREF_API_KEY_LEGACY).apply()
        }
    }
}
