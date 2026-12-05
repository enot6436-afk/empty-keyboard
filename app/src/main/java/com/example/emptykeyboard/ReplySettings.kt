package com.example.emptykeyboard

import android.content.Context

/**
 * Настройки ответа: API-ключ, адрес сервиса и модель.
 *
 * Ключ вводит пользователь в приложении, и он же решает, куда уходит текст:
 * своего ключа у приложения нет. Ничего из этого не отправляется без
 * нажатия, а перед первым запросом спрашивается, что текст уходит на сервер.
 */
internal object ReplySettings {

    /** Действие: открыть приложение на настройке ключа. */
    const val ACTION_OPEN_SETTINGS = "com.example.emptykeyboard.action.OPEN_REPLY_SETTINGS"

    /** Адрес сервиса по умолчанию: API, совместимый с OpenAI. */
    const val DEFAULT_ENDPOINT = "https://api.openai.com/v1"

    /** Модель по умолчанию. */
    const val DEFAULT_MODEL = "gpt-4o-mini"

    private const val PREF_API_KEY = "reply_api_key"
    private const val PREF_ENDPOINT = "reply_endpoint"
    private const val PREF_MODEL = "reply_model"
    private const val PREF_WARNING_ACCEPTED = "reply_warning_accepted"

    /** API-ключ пользователя. */
    fun apiKey(context: Context): String =
        prefs(context).getString(PREF_API_KEY, "").orEmpty().trim()

    /** Адрес сервиса: свой или тот, что стоял изначально. */
    fun endpoint(context: Context): String =
        prefs(context).getString(PREF_ENDPOINT, null)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_ENDPOINT

    /** Модель сервиса: своя или та, что стояла изначально. */
    fun model(context: Context): String =
        prefs(context).getString(PREF_MODEL, null)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_MODEL

    /** Задан ли ключ: без него кнопка ответа бесполезна. */
    fun hasKey(context: Context): Boolean = apiKey(context).isNotEmpty()

    /** Сохраняет настройки: пустой ключ означает, что ключа нет. */
    fun save(context: Context, apiKey: String, endpoint: String, model: String) {
        prefs(context).edit()
            .putString(PREF_API_KEY, apiKey.trim())
            .putString(PREF_ENDPOINT, endpoint.trim())
            .putString(PREF_MODEL, model.trim())
            .apply()
    }

    /** Убирает ключ и адрес сервиса. */
    fun clear(context: Context) {
        prefs(context).edit()
            .remove(PREF_API_KEY)
            .remove(PREF_ENDPOINT)
            .remove(PREF_MODEL)
            .apply()
    }

    /** Принимал ли пользователь предупреждение о передаче текста на сервер. */
    fun warningAccepted(context: Context): Boolean =
        prefs(context).getBoolean(PREF_WARNING_ACCEPTED, false)

    /** Предупреждение принято: в следующий раз оно не показывается. */
    fun acceptWarning(context: Context) {
        prefs(context).edit().putBoolean(PREF_WARNING_ACCEPTED, true).apply()
    }

    private fun prefs(context: Context) = Prefs.of(context)
}
