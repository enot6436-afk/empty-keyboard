package com.example.emptykeyboard

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Распознавание речи: на устройстве или через сеть.
 *
 * Системный распознаватель работает через сеть, а начиная с Android 12
 * платформа умеет распознавать речь прямо на устройстве. Если такой движок
 * есть и язык для него установлен, клавиатура берёт его и работает без сети;
 * если нет — обычный системный распознаватель, которому нужна сеть.
 *
 * Ответ платформы приходит асинхронно, поэтому он запоминается здесь: и
 * клавиатура, и настройки приложения смотрят в одно и то же место.
 */
internal object VoiceRecognition {

    /** Режим распознавания речи. */
    enum class Mode {
        /** Распознавание на устройстве: сеть не нужна. */
        OFFLINE,

        /** Распознавание через системный сервис: нужна сеть. */
        ONLINE
    }

    /** Языки клавиатуры: русский и английский. */
    val KEYBOARD_LANGUAGES = listOf("ru-RU", "en-US")

    /** Как часто можно спрашивать платформу о языках, мс. */
    private const val REFRESH_INTERVAL_MS = 60_000L

    /** Языки с установленным офлайновым движком: основа кода языка. */
    private var installedLanguages: Set<String> = emptySet()

    /** Проверка прошла до конца: иначе про неизвестное и нельзя судить. */
    private var checked = false

    /** Когда в последний раз спрашивали платформу. */
    private var lastAttemptAt = 0L

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Язык раскладки в виде тега, который понимает распознаватель. */
    fun tag(ru: Boolean): String = if (ru) "ru-RU" else "en-US"

    /**
     * Есть ли на устройстве распознаватель, работающий без сети.
     *
     * Проверка появилась в Android 12; на старых версиях офлайна нет.
     */
    fun onDeviceAvailable(context: Context): Boolean = try {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    } catch (t: Throwable) {
        Log.e("KB", "on-device recognition check failed", t)
        false
    }

    /**
     * Режим распознавания для языка раскладки.
     *
     * Пока офлайновые языки не проверены, выбирается офлайн: если движка для
     * языка нет, распознаватель сообщит об ошибке, и клавиатура перейдёт на
     * системный сервис.
     */
    fun modeFor(context: Context, languageTag: String): Mode {
        if (!onDeviceAvailable(context)) return Mode.ONLINE
        if (!checked) return Mode.OFFLINE
        return if (base(languageTag) in installedLanguages) Mode.OFFLINE else Mode.ONLINE
    }

    /**
     * Языки клавиатуры, которые на устройстве распознаются без сети.
     *
     * Пустой список означает, что офлайн недоступен (или ещё проверяется).
     */
    fun offlineLanguages(context: Context): List<String> {
        if (!onDeviceAvailable(context)) return emptyList()
        return currentOfflineLanguages()
    }

    /** Те же языки, но без обращения к платформе. */
    private fun currentOfflineLanguages(): List<String> {
        if (!checked) return emptyList()
        return KEYBOARD_LANGUAGES.filter { base(it) in installedLanguages }
    }

    /** Удалось ли узнать, какие языки распознаются без сети. */
    fun isChecked(): Boolean = checked

    /**
     * Узнаёт у платформы, какие языки можно распознавать без сети.
     *
     * Ответ приходит асинхронно: пока его нет, работа идёт с тем решением,
     * что офлайн на устройстве есть, а ошибка разбирается на лету. Платформу
     * не дёргаем чаще раза в минуту.
     */
    fun refresh(context: Context, onResult: (List<String>) -> Unit = {}) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAttemptAt < REFRESH_INTERVAL_MS) {
            onResult(currentOfflineLanguages())
            return
        }
        lastAttemptAt = now
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            // Списка языков до Android 13 платформа не отдаёт: офлайн
            // показываем по самому признаку наличия офлайнового движка,
            // а незнание оставлено как есть.
            onResult(emptyList())
            return
        }

        val executor = ContextCompat.getMainExecutor(context)
        var recognizer: SpeechRecognizer? = null
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer.checkRecognitionSupport(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                },
                executor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        val languages = support.installedOnDeviceLanguages
                            ?.map { base(it) }
                            ?.filter { it.isNotEmpty() }
                            ?.toSet()
                            .orEmpty()
                        installedLanguages = languages
                        checked = true
                        release(recognizer)
                        onResult(KEYBOARD_LANGUAGES.filter { base(it) in languages })
                    }

                    override fun onError(error: Int) {
                        // Платформа не смогла ответить: это не значит, что
                        // офлайна нет, поэтому про ответ не знаем.
                        Log.e("KB", "recognition support check failed: " + error)
                        release(recognizer)
                        onResult(emptyList())
                    }
                }
            )
        } catch (t: Throwable) {
            Log.e("KB", "recognition support check unavailable", t)
            release(recognizer)
            onResult(emptyList())
        }
    }

    /** Освобождает распознаватель, которым сделан запрос поддержки. */
    private fun release(recognizer: SpeechRecognizer?) {
        val engine = recognizer ?: return
        mainHandler.post {
            try {
                engine.destroy()
            } catch (t: Throwable) {
                Log.e("KB", "speech recognizer destroy failed", t)
            }
        }
    }

    /** Основа кода языка: «ru-RU», «ru_ru» и «RU» — это всё «ru». */
    private fun base(tag: String): String =
        tag.trim().lowercase(Locale.US).substringBefore('-').substringBefore('_')
}
