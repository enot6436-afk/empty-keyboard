package com.example.emptykeyboard

import android.content.SharedPreferences
import com.example.emptykeyboard.EmptyKeyboardService.Language
import java.io.File

/**
 * Общее для проверок на JVM: пустые настройки и клавиатура с настоящим
 * словарём из assets.
 *
 * Настройки пустые, как будто пользователь ничего не менял: так проверка идёт
 * по умолчанию, а пороги берутся те же, что и в приложении.
 */
internal class FakePreferences : SharedPreferences {

    private val values = HashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values

    override fun getString(key: String?, defValue: String?): String? = defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        defValues

    override fun getInt(key: String?, defValue: Int): Int = defValue

    override fun getLong(key: String?, defValue: Long): Long = defValue

    override fun getFloat(key: String?, defValue: Float): Float = defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue

    override fun contains(key: String?): Boolean = false

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
    }

    /** Заглушка редактора: настройки в проверках не меняются. */
    private class Editor : SharedPreferences.Editor {
        override fun putString(key: String, value: String?): SharedPreferences.Editor = this
        override fun putStringSet(
            key: String,
            values: MutableSet<String>?
        ): SharedPreferences.Editor = this

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = this
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = this
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = this
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = this
        override fun remove(key: String): SharedPreferences.Editor = this
        override fun clear(): SharedPreferences.Editor = this
        override fun commit(): Boolean = true
        override fun apply() {
        }
    }
}

/**
 * Клавиатура для проверок на JVM: тот же движок и тот же словарь, что и в
 * приложении, только без телефона.
 */
internal class TestKeyboard(
    val language: Language = Language.RU
) {

    val service: EmptyKeyboardService = EmptyKeyboardService()
    val engine: SuggestionEngine

    init {
        service.prefs = FakePreferences()
        service.language = language
        service.currentInputContext = InputContext.EMPTY
        // Модель пользователя на проверке не нужна: файлы её лежат рядом с
        // исходниками, и слова из прошлой проверки не должны влиять на новую.
        clearUserModel()
        engine = SuggestionEngine(service)
    }

    /** Убрать выученное: на проверке оно не хранится. */
    fun clearUserModel() {
        for (code in listOf(Language.RU, Language.EN)) {
            try {
                UserModelStore.modelFile(service, code).delete()
            } catch (_: Throwable) {
            }
        }
    }

    /** Открыть настоящий словарь из assets. */
    fun openDictionary() {
        openDictionary(language)
    }

    /** Открыть настоящий словарь языка из assets. */
    fun openDictionary(language: Language) {
        val dictionary = engine.dictionaryFor(language)
        val name = if (language == Language.RU) {
            WordDictionary.ASSET_RU
        } else {
            WordDictionary.ASSET_EN
        }
        check(dictionary.openFile(File(lmDir(), name))) {
            "словарь $name не открылся"
        }
    }

    /** Собрать боры слов: они нужны поиску по шумовому каналу. */
    fun buildTries() {
        engine.buildTouchTries()
    }

    /**
     * Слоты строки подсказок для набранного слова: слева, в центре и справа.
     *
     * Считается тот же конвейер, что и в приложении: настоящий словарь,
     * настоящая оценка, настоящая раскладка слотов.
     */
    fun slots(typed: String, context: List<String> = emptyList()): List<String> {
        val request = PipelineRequest(
            before = (context + typed).joinToString(" "),
            context = context,
            prefix = typed,
            typed = typed,
            language = language,
            inputContext = InputContext.EMPTY
        )
        val result = engine.pipeline.compute(
            request,
            System.currentTimeMillis() + SuggestionConfig.TOTAL_BUDGET_MS
        )
        return result.slots.map { it.word }
    }

    /**
     * Слоты строки подсказок для набранного текста: как в приложении.
     *
     * Префикс и набранное слово берутся из текста так же, как берёт их
     * движок: в ссылке или почтовом адресе набранного слова нет вовсе.
     */
    fun slotsFor(before: String, context: List<String> = emptyList()): List<String> {
        val request = PipelineRequest(
            before = before,
            context = context,
            prefix = engine.currentWordPrefix(before),
            typed = engine.currentTypedWord(before),
            language = language,
            inputContext = InputContext.EMPTY
        )
        val result = engine.pipeline.compute(
            request,
            System.currentTimeMillis() + SuggestionConfig.TOTAL_BUDGET_MS
        )
        return result.slots.map { it.word }
    }

    /** Решение об автопоправке: какое слово поставит пробел. */
    fun autocorrect(typed: String): AutocorrectDecision? =
        engine.pipeline.autocorrectDecision(typed, language, InputContextType.OTHER)

    /** Каталог с бинарниками: тест запускается из корня модуля. */
    private fun lmDir(): File {
        val candidates = listOf(
            File("lm"),
            File("../lm"),
            File("app/lm"),
            File("src/main/assets"),
            File("app/src/main/assets"),
            File("../app/src/main/assets")
        )
        for (candidate in candidates) {
            if (File(candidate, WordDictionary.ASSET_RU).exists()) return candidate
        }
        throw AssertionError("не найден каталог с бинарниками словаря")
    }
}
