package com.example.emptykeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Запрос на генерацию фона.
 *
 * Описание уже собрано со стилем: провайдеру остаётся только отправить его
 * на сервер и вернуть картинку.
 */
internal data class ImageRequest(
    val prompt: String,
    val seed: Long,
    val width: Int,
    val height: Int,
    val apiKey: String? = null
)

/** Ошибка генерации с текстом, который можно показать пользователю. */
internal class ImageProviderException(
    val userMessage: String,
    cause: Throwable? = null
) : Exception(userMessage, cause)

/**
 * Один адаптер к сервису генерации картинок.
 *
 * Экран не знает, какой сервис под ним: он получает [ImageProvider] и
 * вызывает [generate]. Замена сервиса делается в одном месте — в
 * [ImageProviders.create]. Сеть есть только у этого адаптера; клавиатура
 * и остальные экраны её не касаются.
 */
internal interface ImageProvider {

    /** Идентификатор провайдера: по нему выбирается адаптер. */
    val id: String

    /** Нужен ли пользовательский API-ключ. */
    val requiresKey: Boolean

    /**
     * Генерирует одну картинку. Вызывается с фонового потока: внутри
     * допустимы блокирующие сетевые запросы.
     */
    fun generate(context: Context, request: ImageRequest): Bitmap
}

/**
 * Выбор адаптера: единственное место, где меняется сервис.
 *
 * Сейчас оба адаптера ведут в Pollinations: бесплатный старый URL работает
 * без ключа, а новый endpoint с ключом снимает ограничение «одна картинка
 * в 45 секунд» и даёт выбрать модель.
 */
internal object ImageProviders {

    const val FREE = "pollinations_free"
    const val CUSTOM_KEY = "pollinations_key"

    fun create(id: String): ImageProvider = when (id) {
        CUSTOM_KEY -> PollinationsKeyProvider
        else -> PollinationsFreeProvider
    }
}

/**
 * Бесплатный сервис без ключа.
 *
 * Использует Pollinations image endpoint. Запрашиваем качественную модель
 * (flux) с enhance=true; при лимите/занятости ждём и повторяем.
 */
private object PollinationsFreeProvider : ImageProvider {

    private const val BASE_URL = "https://image.pollinations.ai/prompt/"
    private const val MIN_INTERVAL_MS = 8_000L
    private const val READ_TIMEOUT_MS = 120_000

    /** Время последнего запроса: общее для всех экземпляров. */
    private var lastRequestAt = 0L

    override val id: String = ImageProviders.FREE
    override val requiresKey: Boolean = false

    override fun generate(context: Context, request: ImageRequest): Bitmap {
        var seed = request.seed
        var blankRetries = 0
        var limitRetries = 0
        var busyRetries = 0
        while (true) {
            checkInterrupted()
            val url = BASE_URL + Uri.encode(request.prompt) +
                "?model=flux&width=${request.width}&height=${request.height}" +
                "&seed=$seed&nologo=true&enhance=true&safe=false"
            waitForFreeSlot()
            val result = httpGet(url, bearer = null, READ_TIMEOUT_MS)
            if ((result.code == 402 || result.code == 429) && limitRetries < 3) {
                val retrySeconds = (result.retryAfterSeconds ?: 20L).coerceIn(2L, 120L)
                Diag.d("WALLPAPER_GEN", "free limit hit, waiting", "retry_s" to retrySeconds)
                sleepInterruptibly(retrySeconds * 1000L + 500L)
                synchronized(this) { lastRequestAt = SystemClock.elapsedRealtime() }
                limitRetries++
                continue
            }
            if ((result.code == 503 || result.code == 502 || result.code == 504) && busyRetries < 3) {
                Diag.d("WALLPAPER_GEN", "free service busy, retry", "retry" to (busyRetries + 1))
                sleepInterruptibly(8_000L)
                busyRetries++
                continue
            }
            if (result.code !in 200..299) {
                throw ImageProviderException(errorMessage(result.code, freeTier = true))
            }
            val bitmap = result.decodeImage()
            if (bitmap.looksBlank()) {
                bitmap.recycle()
                if (blankRetries < 1) {
                    Diag.w("WALLPAPER_GEN", "free service returned a blank frame, retrying")
                    blankRetries++
                    seed += 7919L
                    continue
                }
                throw ImageProviderException("Сервис вернул пустую картинку. Попробуйте другое описание.")
            }
            return bitmap
        }
    }

    /**
     * Небольшая пауза между запросами, чтобы не упираться в лимит.
     */
    private fun waitForFreeSlot() {
        synchronized(this) {
            val elapsed = SystemClock.elapsedRealtime() - lastRequestAt
            val wait = MIN_INTERVAL_MS - elapsed
            if (lastRequestAt != 0L && wait > 0) sleepInterruptibly(wait)
            lastRequestAt = SystemClock.elapsedRealtime()
        }
    }
}

/**
 * Второй провайдер: свой API-ключ Pollinations.
 *
 * Запрос идёт на новый endpoint с заголовком `Authorization: Bearer`.
 * Здесь лимита «одна картинка в 45 секунд» нет, поэтому четыре варианта
 * можно готовить подряд.
 */
private object PollinationsKeyProvider : ImageProvider {

    private const val BASE_URL = "https://gen.pollinations.ai/image/"
    private const val READ_TIMEOUT_MS = 90_000

    override val id: String = ImageProviders.CUSTOM_KEY
    override val requiresKey: Boolean = true

    override fun generate(context: Context, request: ImageRequest): Bitmap {
        val key = request.apiKey?.trim().orEmpty()
        if (key.isEmpty()) throw ImageProviderException("Введите API-ключ.")
        var seed = request.seed
        var blankRetries = 0
        while (true) {
            checkInterrupted()
            val url = BASE_URL + Uri.encode(request.prompt) +
                "?model=flux&width=${request.width}&height=${request.height}" +
                "&seed=$seed&nologo=true"
            val result = httpGet(url, bearer = key, READ_TIMEOUT_MS)
            if (result.code !in 200..299) {
                throw ImageProviderException(errorMessage(result.code, freeTier = false))
            }
            val bitmap = result.decodeImage()
            // Тем же сбоем страдает и платный endpoint: однотонный кадр
            // не показываем. Один раз пробуем другой seed, потом — ошибка.
            if (bitmap.looksBlank()) {
                bitmap.recycle()
                if (blankRetries < 1) {
                    Diag.w("WALLPAPER_GEN", "key service returned a blank frame, retrying")
                    blankRetries++
                    seed += 7919L
                    continue
                }
                throw ImageProviderException("Сервис вернул пустую картинку. Попробуйте другое описание.")
            }
            return bitmap
        }
    }
}

/** Ответ сервера: код, тело и подсказка, через сколько секунд повторить. */
private class HttpResult(
    val code: Int,
    val bytes: ByteArray,
    val retryAfterSeconds: Long?
) {

    /**
     * Декодирует картинку. Сервер может ответить ошибкой в JSON или
     * страницей вместо изображения — это понятная ошибка, а не падение.
     */
    fun decodeImage(): Bitmap {
        if (bytes.isEmpty()) {
            throw ImageProviderException("Сервис вернул пустой ответ.")
        }
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (t: Throwable) {
            Diag.e("WALLPAPER_GEN", "decode failed", t)
            null
        }
        if (bitmap == null) {
            throw ImageProviderException("Сервис вернул не изображение. Попробуйте ещё раз.")
        }
        return bitmap
    }
}

/**
 * Похож ли кадр на пустой: белый лист, заливка или почти однотонное пятно.
 *
 * Модели иногда отвечают «успешно», но пустой картинкой. Такой результат
 * нельзя показывать как вариант фона: его отбрасываем и пробуем другой seed.
 * Считаем по уменьшенной копии 32×32 — дёшево и достаточно.
 */
internal fun Bitmap.looksBlank(): Boolean {
    val sample = try {
        Bitmap.createScaledBitmap(this, 32, 32, false)
    } catch (t: Throwable) {
        return false
    }
    var sum = 0.0
    var sumSquares = 0.0
    var count = 0
    for (y in 0 until sample.height) {
        for (x in 0 until sample.width) {
            val color = sample.getPixel(x, y)
            val r = (color shr 16) and 0xFF
            val g = (color shr 8) and 0xFF
            val b = color and 0xFF
            val luminance = 0.299 * r + 0.587 * g + 0.114 * b
            sum += luminance
            sumSquares += luminance * luminance
            count++
        }
    }
    if (sample !== this) sample.recycle()
    if (count == 0) return false
    val mean = sum / count
    val variance = sumSquares / count - mean * mean
    // Почти однотонная картинка (в том числе сплошной белый или чёрный лист).
    return variance < 100.0 || (mean > 250.0 && variance < 400.0)
}

/**
 * GET-запрос с таймаутами и одним разбором ошибок на оба адаптера.
 *
 * `Retry-After` читается до `disconnect`: заголовки живут, пока открыто
 * соединение.
 */
private fun httpGet(url: String, bearer: String?, readTimeoutMs: Int): HttpResult {
    val connection = try {
        URL(url).openConnection() as HttpURLConnection
    } catch (t: Throwable) {
        throw ImageProviderException("Не удалось собрать адрес запроса.", t)
    }
    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 15_000
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = true
        connection.useCaches = false
        connection.setRequestProperty("Accept", "image/jpeg,image/png,image/*")
        connection.setRequestProperty("User-Agent", "EmptyKeyboard/1.0 (Android)")
        if (!bearer.isNullOrBlank()) {
            connection.setRequestProperty("Authorization", "Bearer $bearer")
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val bytes = try {
            stream?.use { it.readBytes() } ?: ByteArray(0)
        } catch (t: Throwable) {
            throw ImageProviderException("Не удалось прочитать ответ сервиса.", t)
        }
        val retryAfter = connection.getHeaderField("Retry-After")
            ?.trim()
            ?.toLongOrNull()
        return HttpResult(code, bytes, retryAfter)
    } catch (t: ImageProviderException) {
        throw t
    } catch (t: SocketTimeoutException) {
        throw ImageProviderException("Сервис не ответил вовремя. Попробуйте ещё раз.", t)
    } catch (t: UnknownHostException) {
        throw ImageProviderException("Нет подключения к интернету.", t)
    } catch (t: IOException) {
        throw ImageProviderException("Не удалось связаться с сервисом. Проверьте интернет.", t)
    } finally {
        connection.disconnect()
    }
}

/** Понятный текст ошибки по коду ответа. */
private fun errorMessage(code: Int, freeTier: Boolean): String = when (code) {
    401, 403 -> "API-ключ не подошёл. Проверьте ключ и попробуйте снова."
    402 -> if (freeTier) {
        "Бесплатный сервис исчерпал лимит: не больше одной картинки в 45 секунд. " +
            "Подождите или выберите «Свой API-ключ»."
    } else {
        "На этом API-ключе закончились средства или лимит запросов."
    }
    429 -> "Слишком много запросов. Подождите немного и повторите."
    in 500..599 -> "Сервис временно недоступен. Попробуйте позже."
    else -> "Сервис вернул ошибку $code."
}

private fun checkInterrupted() {
    if (Thread.currentThread().isInterrupted) {
        throw ImageProviderException("Генерация отменена.")
    }
}

private fun sleepInterruptibly(millis: Long) {
    try {
        Thread.sleep(millis)
    } catch (t: InterruptedException) {
        Thread.currentThread().interrupt()
        throw ImageProviderException("Генерация отменена.", t)
    }
}
