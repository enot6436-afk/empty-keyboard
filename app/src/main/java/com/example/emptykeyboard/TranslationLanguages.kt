package com.example.emptykeyboard

/**
 * Язык перевода: код ISO 639-1 и название для интерфейса.
 */
internal data class TranslationLanguage(
    val code: String,
    val title: String,
    val englishTitle: String
)

/**
 * Языки, для которых приложение умеет качать языковые модели.
 *
 * Сами модели скачивает приложение (экран «Языки перевода»), а клавиатура
 * работает только с уже скачанными: сети в сервисе нет.
 */
internal object TranslationLanguages {

    /** Русский. */
    const val RUSSIAN = "ru"

    /** Английский. */
    const val ENGLISH = "en"

    /**
     * Действие, которым приложение открывает экран «Языки перевода».
     *
     * С клавиатуры сюда попадают, когда нужных моделей ещё нет.
     */
    const val ACTION_OPEN_LANGUAGES = "com.example.emptykeyboard.action.OPEN_TRANSLATION_LANGUAGES"

    /** Все языки: русский, английский и ещё шесть на выбор. */
    val ALL = listOf(
        TranslationLanguage(RUSSIAN, "Русский", "Russian"),
        TranslationLanguage(ENGLISH, "English", "English"),
        TranslationLanguage("de", "Немецкий", "German"),
        TranslationLanguage("fr", "Французский", "French"),
        TranslationLanguage("es", "Испанский", "Spanish"),
        TranslationLanguage("it", "Итальянский", "Italian"),
        TranslationLanguage("zh", "Китайский", "Chinese"),
        TranslationLanguage("ja", "Японский", "Japanese")
    )

    /**
     * Английский.
     *
     * Отдельной модели у английского в ML Kit нет: он входит в модель любого
     * другого языка, поэтому качать для него нечего.
     */
    fun isEnglish(code: String): Boolean = code == ENGLISH

    /**
     * Языки, у которых есть своя скачиваемая модель.
     *
     * Это все языки, кроме английского.
     */
    val WITH_OWN_MODEL = ALL.filter { !isEnglish(it.code) }

    /** Язык по коду. */
    fun byCode(code: String): TranslationLanguage? = ALL.firstOrNull { it.code == code }

    /** Название языка для интерфейса. */
    fun title(code: String): String = byCode(code)?.title ?: code

    /** Название языка на английском: им подписаны языки в списке. */
    fun englishTitle(code: String): String = byCode(code)?.englishTitle ?: code
}
