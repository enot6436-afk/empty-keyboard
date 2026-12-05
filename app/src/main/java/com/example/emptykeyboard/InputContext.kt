package com.example.emptykeyboard

import android.text.InputType

/**
 * Тип контекста ввода: что за поле открыто и в каком приложении.
 *
 * Тип определяется по полю (`inputType`), по подсказке поля (`hintText`,
 * `fieldName`), по действию клавиатуры (`imeOptions`) и — если включена
 * настройка «Учитывать приложение» — по имени пакета приложения.
 *
 * Тип решает три вещи:
 *  * какие подсказки вообще показывать (в числовом поле слов нет, в поле
 *    адреса — домены и расширения);
 *  * в какой срез пользовательской модели учиться (в чатах — неформальная
 *    лексика, в заметках — своя);
 *  * какой вес имеет пользовательская модель в итоговой оценке.
 */
internal enum class InputContextType {
    /** Переписка: чат, мессенджер. */
    MESSENGER,

    /** Поисковая строка: запросы пользователя. */
    BROWSER_SEARCH,

    /** Почта: письмо, ответ, черновик. */
    MAIL,

    /** Заметки: заметка, список дел, дневник. */
    NOTES,

    /** Адрес: URL, ссылка на сайт. */
    URL,

    /** Почтовый адрес: логин@домен. */
    EMAIL,

    /** Числовое поле: номер карты, телефон, PIN-код. */
    NUMBER,

    /** Пароль. */
    PASSWORD,

    /** Всё остальное: поле без понятного типа. */
    OTHER;

    /** Учится ли на этом типе пользовательская модель. */
    val learns: Boolean
        get() = this == MESSENGER || this == BROWSER_SEARCH ||
            this == MAIL || this == NOTES || this == OTHER

    companion object {
        /** Все типы, на которых модель учится: по ним и делаются срезы. */
        val LEARNING: List<InputContextType> = entries.filter { it.learns }
    }
}

/**
 * Правила по типам контекста: свой вес пользовательской модели и свои
 * подсказки.
 */
internal object InputContextRules {

    /** Предельная доля пользовательской модели в смеси с базовой. */
    const val MAX_BLEND = 0.75

    /**
     * Предельная доля пользовательской модели по типу контекста.
     *
     * В чатах голос пользователя слышен сильнее всего (неформальная
     * лексика), в поиске важны частые запросы, в почте и заметках — свои
     * словоупотребления.
     */
    fun maxBlend(type: InputContextType): Double = when (type) {
        InputContextType.MESSENGER -> 0.85
        InputContextType.BROWSER_SEARCH -> 0.80
        InputContextType.MAIL -> 0.65
        InputContextType.NOTES -> 0.80
        InputContextType.OTHER -> MAX_BLEND
        InputContextType.URL, InputContextType.EMAIL,
        InputContextType.NUMBER, InputContextType.PASSWORD -> 0.0
    }
}

/**
 * Контекст ввода: приложение, тип поля и его подсказка.
 *
 * Хранится в сервисе и обновляется при каждом `onStartInputView`.
 */
internal data class InputContext(
    val packageName: String,
    val type: InputContextType,
    val hintText: String,
    val fieldName: String,
    val imeOptions: Int
) {
    /** Показывать ли в поле словесные подсказки. */
    val showsWords: Boolean
        get() = type != InputContextType.NUMBER && type != InputContextType.PASSWORD

    /** Показывать ли домены и расширения вместо слов. */
    val showsDomains: Boolean
        get() = type == InputContextType.URL || type == InputContextType.EMAIL

    /**
     * Ставить ли заглавную букву в начале предложения.
     *
     * В адресах и почтовых адресах регистр не трогают, в поисковой строке
     * запрос обычно пишут с маленькой буквы.
     */
    val autoCapitalizes: Boolean
        get() = type == InputContextType.MESSENGER || type == InputContextType.MAIL ||
            type == InputContextType.NOTES || type == InputContextType.OTHER

    /** Показывать ли частые запросы пользователя первыми. */
    val prefersFrequentQueries: Boolean
        get() = type == InputContextType.BROWSER_SEARCH

    /** Учится ли на этом поле пользовательская модель. */
    val learns: Boolean
        get() = type.learns

    companion object {
        /** Пустой контекст: поле без понятного типа. */
        val EMPTY = InputContext("", InputContextType.OTHER, "", "", 0)
    }
}

/**
 * Классификатор контекста: по данным поля и приложения определяет тип.
 *
 * Порядок проверок: сначала сам тип поля (пароль, число, адрес, почтовый
 * адрес), потом подсказка поля, потом действие клавиатуры, потом — если
 * настройка «Учитывать приложение» включена — само приложение.
 */
internal object InputContextClassifier {

    /** Маска действия клавиатуры: [EditorInfo.IME_MASK_ACTION]. */
    private const val IME_MASK_ACTION = 0x000000ff

    /** Действие «поиск»: [EditorInfo.IME_ACTION_SEARCH]. */
    private const val IME_ACTION_SEARCH = 3

    /** Приложения-переписки: неформальная лексика, короткие фразы. */
    private val MESSENGER_PACKAGES = listOf(
        "telegram", "whatsapp", "signal", "discord", "slack", "viber", "skype",
        "messenger", "apps.messaging", "wechat", "tencent.mm", "twitter", "reddit",
        "instagram", "snapchat", "element", "mattermost", "ru.vk", "com.vk", "ok.ru",
        "com.ok", "line", "imo", "zen messenger"
    )

    /** Браузеры: адресная строка и поиск. */
    private val BROWSER_PACKAGES = listOf(
        "chrome", "firefox", "opera", "brave", "vivaldi", "yandex.browser",
        "browser", "edge", "kiwi", "ucbrowser", "fennec", "safari", "sbrowser",
        "duckduckgo", "tor", "midori"
    )

    /** Почтовые приложения. */
    private val MAIL_PACKAGES = listOf(
        "gmail", "android.gm", "mail.ru", "ru.mail", "yandexmail", "yandex.yandexmail",
        "outlook", "hotmail", "inbox", "superhuman", "zoho", "fastmail", "thunderbird",
        "apple.mail", "mail.google", "mailspring", "mailbird"
    )

    /** Заметки и списки дел. */
    private val NOTES_PACKAGES = listOf(
        "notion", "keep", "onenote", "todo", "obsidian", "journal", "evernote",
        "zettel", "simplenote", "reminder", "tasks", "notes", "craft", "bear"
    )

    /** Слова в подсказке поля: почтовый адрес. */
    private val EMAIL_HINTS = listOf(
        "email", "e-mail", "почтовый адрес", "адрес почты", "электронная почта",
        "эл. почта", "логин", "mail login"
    )

    /** Слова в подсказке поля: адрес сайта. */
    private val URL_HINTS = listOf(
        "url", "ссылка", "адрес сайта", "веб-адрес", "web-адрес", "домен",
        "http", "https", "сайт"
    )

    /** Слова в подсказке поля: почта. */
    private val MAIL_HINTS = listOf(
        "тема", "письмо", "почта", "отправитель", "получатель", "входящие",
        "черновик"
    )

    /** Слова в подсказке поля: поиск. */
    private val SEARCH_HINTS = listOf(
        "поиск", "search", "найти", "запрос", "найди"
    )

    /** Слова в подсказке поля: заметки. */
    private val NOTES_HINTS = listOf(
        "заметка", "заметки", "задача", "задачи", "конспект", "дневник",
        "note", "todo", "task"
    )

    /** Слова в подсказке поля: переписка. */
    private val MESSENGER_HINTS = listOf(
        "сообщение", "сообщения", "чат", "переписка", "message", "msg"
    )

    /**
     * Определяет контекст по данным поля.
     *
     * @param packageName пакет приложения, в котором открыто поле.
     * @param inputType тип поля ([InputType]).
     * @param imeOptions действия клавиатуры для поля.
     * @param hintText подсказка поля.
     * @param fieldName имя поля.
     * @param useApp учитывать ли приложение: выключено — пакет не смотрим.
     */
    fun context(
        packageName: String,
        inputType: Int,
        imeOptions: Int,
        hintText: String,
        fieldName: String,
        useApp: Boolean
    ): InputContext {
        val type = detectType(
            packageName = packageName,
            inputType = inputType,
            imeOptions = imeOptions,
            hintText = hintText,
            fieldName = fieldName,
            useApp = useApp
        )
        return InputContext(packageName, type, hintText, fieldName, imeOptions)
    }

    private fun detectType(
        packageName: String,
        inputType: Int,
        imeOptions: Int,
        hintText: String,
        fieldName: String,
        useApp: Boolean
    ): InputContextType {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        // Пароль: учиться и подсказывать нельзя ничего.
        if (inputClass == InputType.TYPE_CLASS_TEXT &&
            (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        ) {
            return InputContextType.PASSWORD
        }
        if (inputClass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) {
            return InputContextType.PASSWORD
        }

        // Число: номер карты, телефон, PIN-код. Слов здесь нет.
        if (inputClass == InputType.TYPE_CLASS_NUMBER ||
            inputClass == InputType.TYPE_CLASS_PHONE
        ) {
            return InputContextType.NUMBER
        }

        // Адрес сайта и почтовый адрес: по ним нужны домены, а не слова.
        if (inputClass == InputType.TYPE_CLASS_TEXT &&
            variation == InputType.TYPE_TEXT_VARIATION_URI
        ) {
            return InputContextType.URL
        }
        if (inputClass == InputType.TYPE_CLASS_TEXT &&
            (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        ) {
            return InputContextType.EMAIL
        }

        // Подсказка поля: она говорит о поле точнее, чем приложение.
        hintType(hintText, fieldName)?.let { return it }

        // Поле сообщения: так объявляют поле переписки.
        if (inputClass == InputType.TYPE_CLASS_TEXT &&
            (variation == InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE ||
                variation == InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE)
        ) {
            return InputContextType.MESSENGER
        }

        // Действие клавиатуры: поисковая строка.
        if (imeOptions and IME_MASK_ACTION == IME_ACTION_SEARCH) {
            return InputContextType.BROWSER_SEARCH
        }

        // Приложение: чат, браузер, почта, заметки.
        if (useApp) {
            packageType(packageName)?.let { return it }
        }

        return InputContextType.OTHER
    }

    /** Тип по подсказке поля и имени поля. */
    private fun hintType(hintText: String, fieldName: String): InputContextType? {
        val text = "$hintText $fieldName".lowercase()
        if (text.isBlank()) return null
        if (EMAIL_HINTS.any { text.contains(it) }) return InputContextType.EMAIL
        if (URL_HINTS.any { text.contains(it) }) return InputContextType.URL
        if (MAIL_HINTS.any { text.contains(it) }) return InputContextType.MAIL
        if (SEARCH_HINTS.any { text.contains(it) }) return InputContextType.BROWSER_SEARCH
        if (NOTES_HINTS.any { text.contains(it) }) return InputContextType.NOTES
        if (MESSENGER_HINTS.any { text.contains(it) }) return InputContextType.MESSENGER
        return null
    }

    /** Тип по имени пакета приложения. */
    private fun packageType(packageName: String): InputContextType? {
        if (packageName.isBlank()) return null
        val name = packageName.lowercase()
        if (MESSENGER_PACKAGES.any { name.contains(it) }) return InputContextType.MESSENGER
        if (BROWSER_PACKAGES.any { name.contains(it) }) return InputContextType.BROWSER_SEARCH
        if (MAIL_PACKAGES.any { name.contains(it) }) return InputContextType.MAIL
        if (NOTES_PACKAGES.any { name.contains(it) }) return InputContextType.NOTES
        return null
    }
}
