package com.example.emptykeyboard

import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Запрос на варианты ответа.
 *
 * Ключ, адрес и модель приходят от пользователя: он сам выбирает, куда
 * уходит текст. В тело запроса ключ не попадает — он уходит заголовком.
 */
internal data class ReplyRequest(
    val message: String,
    val apiKey: String,
    val endpoint: String,
    val model: String
)

/**
 * Три варианта ответа на сообщение.
 */
internal data class ReplyVariants(
    val short: String,
    val polite: String,
    val friendly: String
)

/**
 * Ошибка провайдера с текстом, который можно показать пользователю.
 */
internal class ReplyProviderException(
    val userMessage: String,
    cause: Throwable? = null
) : Exception(userMessage, cause)

/**
 * Один адаптер к сервису, который пишет варианты ответа.
 *
 * Панель не знает, какой сервис под ней: она получает [ReplyProvider] и
 * вызывает [generate]. Смена сервиса делается в одном месте — в
 * [ReplyProviders.create]. Сеть есть только у этого адаптера.
 */
internal interface ReplyProvider {

    /** Идентификатор провайдера: по нему выбирается адаптер. */
    val id: String

    /**
     * Просит три варианта ответа на сообщение.
     *
     * Вызывается с фонового потока: внутри допустимы блокирующие сетевые
     * запросы.
     */
    fun generate(request: ReplyRequest): ReplyVariants
}

/**
 * Выбор адаптера: единственное место, где меняется сервис.
 *
 * Сейчас адаптер один: сервис с API, совместимым с OpenAI. Подходит и сам
 * OpenAI, и другие сервисы с тем же форматом запроса.
 */
internal object ReplyProviders {

    /** Сервис с API, совместимым с OpenAI. */
    const val OPENAI_COMPATIBLE = "openai_compatible"

    /** Единственная точка выбора сервиса. */
    fun create(id: String = OPENAI_COMPATIBLE): ReplyProvider = when (id) {
        OPENAI_COMPATIBLE -> OpenAiCompatibleProvider
        // Других адаптеров пока нет: новый сервис добавляется здесь.
        else -> OpenAiCompatibleProvider
    }
}

/**
 * Адаптер сервиса с OpenAI-совместимым API.
 *
 * Запрос один: сервис возвращает сразу три варианта ответа объектом JSON.
 */
private object OpenAiCompatibleProvider : ReplyProvider {

    override val id: String = ReplyProviders.OPENAI_COMPATIBLE

    override fun generate(request: ReplyRequest): ReplyVariants {
        val key = request.apiKey.trim()
        if (key.isEmpty()) {
            throw ReplyProviderException("Введите API-ключ в настройках приложения.")
        }
        val model = request.model.trim()
        if (model.isEmpty()) {
            throw ReplyProviderException("В настройках не указана модель сервиса.")
        }
        val body = Json.write(
            linkedMapOf(
                "model" to model,
                "temperature" to 0.7,
                "messages" to listOf(
                    linkedMapOf("role" to "system", "content" to SYSTEM_PROMPT),
                    linkedMapOf("role" to "user", "content" to request.message)
                )
            )
        )
        val response = post(chatUrl(request.endpoint), key, body)
        return parseVariants(response)
    }

    /** Адрес запроса: к адресу сервиса добавляется путь метода. */
    private fun chatUrl(endpoint: String): String {
        val base = endpoint.trim().trimEnd('/')
        if (base.isEmpty()) {
            throw ReplyProviderException("В настройках не указан адрес сервиса.")
        }
        return if (base.endsWith(CHAT_PATH)) base else base + CHAT_PATH
    }

    /** POST-запрос с ключом в заголовке и одним разбором ошибок. */
    private fun post(url: String, apiKey: String, body: String): String {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            throw ReplyProviderException("Не удалось собрать адрес запроса.", t)
        }
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.useCaches = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = try {
                stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            } catch (t: Throwable) {
                throw ReplyProviderException("Не удалось прочитать ответ сервиса.", t)
            }
            if (code !in 200..299) {
                throw ReplyProviderException(errorMessage(code, text))
            }
            return text
        } catch (t: ReplyProviderException) {
            throw t
        } catch (t: SocketTimeoutException) {
            throw ReplyProviderException("Сервис не ответил вовремя. Попробуйте ещё раз.", t)
        } catch (t: UnknownHostException) {
            throw ReplyProviderException("Нет подключения к интернету.", t)
        } catch (t: IOException) {
            throw ReplyProviderException("Не удалось связаться с сервисом. Проверьте интернет.", t)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Ответ сервиса: три варианта ответа.
     *
     * Разбор терпимый: сервис мог обернуть объект в блок кода или добавить
     * свои слова — лишнее отбрасывается, а недостающие варианты заменяются
     * теми, что есть.
     */
    private fun parseVariants(raw: String): ReplyVariants = parseReplyVariants(raw)

    /** Понятный текст ошибки по коду ответа. */
    private fun errorMessage(code: Int, body: String): String = when (code) {
        401, 403 -> "API-ключ не подошёл. Проверьте ключ в настройках приложения."
        404 -> "Адрес сервиса не найден. Проверьте его в настройках приложения."
        429 -> "Слишком много запросов. Подождите немного и повторите."
        in 500..599 -> "Сервис временно недоступен. Попробуйте позже."
        else -> {
            val detail = errorDetail(body)
            if (detail.isNotEmpty()) detail else "Сервис вернул ошибку $code."
        }
    }

    /** Текст ошибки из тела ответа: сервисы кладут его в `error.message`. */
    private fun errorDetail(body: String): String {
        val root = Json.parseObject(body) ?: return ""
        val error = root["error"] as? Map<*, *> ?: return ""
        val message = error["message"] as? String ?: return ""
        return message.trim()
    }

    /** Путь метода в OpenAI-совместимом API. */
    private const val CHAT_PATH = "/chat/completions"

    /**
     * Запрос к модели: три варианта ответа объектом JSON.
     *
     * Язык ответа совпадает с языком сообщения.
     */
    private const val SYSTEM_PROMPT =
        "Ты помогаешь отвечать на сообщения. Напиши три варианта ответа на сообщение " +
            "пользователя: короткий (одно-два слова или короткая фраза), вежливый " +
            "(официальная, вежливая формулировка) и дружеский (тёплый, неформальный). " +
            "Отвечай на языке сообщения. Верни только объект JSON без других слов: " +
            "{\"short\": \"...\", \"polite\": \"...\", \"friendly\": \"...\"}"
}

/**
 * Разбор ответа сервиса: три варианта ответа.
 *
 * Разбор терпимый: сервис мог обернуть объект в блок кода или добавить свои
 * слова — лишнее отбрасывается, а недостающие варианты заменяются теми, что
 * есть. Функция без android-зависимостей: её проверяет юнит-тест на JVM.
 */
internal fun parseReplyVariants(raw: String): ReplyVariants {
    val text = stripReplyFences(raw)
    val obj = parseReplyObject(text) ?: parseReplyObject(sliceReplyObject(text))
    if (obj == null) {
        throw ReplyProviderException(
            "Сервис вернул ответ не в том виде, которого ждали. Попробуйте ещё раз."
        )
    }
    val short = replyField(obj, "short", "brief", "короче", "краткий")
    val polite = replyField(obj, "polite", "вежливый", "formal")
    val friendly = replyField(obj, "friendly", "дружеский", "casual")
    val any = listOf(short, polite, friendly).firstOrNull { it.isNotEmpty() }
    if (any == null) {
        throw ReplyProviderException("Сервис вернул пустой ответ. Попробуйте ещё раз.")
    }
    return ReplyVariants(
        short = short.ifEmpty { any },
        polite = polite.ifEmpty { any },
        friendly = friendly.ifEmpty { any }
    )
}

/**
 * Разбор объекта: битый документ даёт `null`, а не исключение.
 *
 * Сервис мог прислать не JSON, и это не повод ронять панель.
 */
private fun parseReplyObject(text: String): Map<String, Any?>? = try {
    Json.parseObject(text)
} catch (t: JsonException) {
    null
}

/** Убирает блок кода, если сервис обернул в него ответ. */private fun stripReplyFences(text: String): String {
    val trimmed = text.trim()
    if (!trimmed.startsWith("```")) return trimmed
    val firstLineEnd = trimmed.indexOf('\n')
    if (firstLineEnd < 0) return trimmed
    val body = trimmed.substring(firstLineEnd + 1)
    val end = body.lastIndexOf("```")
    return if (end >= 0) body.substring(0, end).trim() else body.trim()
}

/** Вырезает объект из текста: сервис мог добавить свои слова вокруг. */
private fun sliceReplyObject(text: String): String {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) return ""
    return text.substring(start, end + 1)
}

/** Первое непустое поле из списка названий. */
private fun replyField(obj: Map<String, Any?>, vararg keys: String): String {
    for (key in keys) {
        val value = obj[key]
        if (value is String && value.isNotBlank()) return value.trim()
    }
    return ""
}
