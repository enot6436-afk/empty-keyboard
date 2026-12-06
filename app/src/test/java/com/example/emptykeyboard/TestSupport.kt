package com.example.emptykeyboard

import android.content.SharedPreferences
import com.example.emptykeyboard.EmptyKeyboardService.Language
import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Общее для проверок на JVM: пустые настройки и клавиатура с настоящим
 * словарём из assets.
 *
 * Настройки пустые, как будто пользователь ничего не менял: так проверка идёт
 * по умолчанию, а пороги берутся те же, что и в приложении.
 */
internal class FakePreferences : SharedPreferences {

    private val values = HashMap<String, Any?>()
    private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    @Synchronized
    override fun getAll(): MutableMap<String, *> = HashMap(values)

    @Synchronized
    override fun getString(key: String?, defValue: String?): String? =
        values[key] as? String ?: defValue

    @Synchronized
    override fun getStringSet(
        key: String?,
        defValues: MutableSet<String>?
    ): MutableSet<String>? {
        @Suppress("UNCHECKED_CAST")
        val stored = values[key] as? Set<String> ?: return defValues
        return stored.toMutableSet()
    }

    @Synchronized
    override fun getInt(key: String?, defValue: Int): Int =
        values[key] as? Int ?: defValue

    @Synchronized
    override fun getLong(key: String?, defValue: Long): Long =
        values[key] as? Long ?: defValue

    @Synchronized
    override fun getFloat(key: String?, defValue: Float): Float =
        values[key] as? Float ?: defValue

    @Synchronized
    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        values[key] as? Boolean ?: defValue

    @Synchronized
    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Editor()

    @Synchronized
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
        listener?.let { listeners.add(it) }
    }

    @Synchronized
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
        listener?.let { listeners.remove(it) }
    }

    /** Редактор in-memory: изменения применяются сразу при commit/apply. */
    private inner class Editor : SharedPreferences.Editor {

        private val puts = LinkedHashMap<String, Any?>()
        private val removes = LinkedHashSet<String>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor =
            apply { if (value == null) removes.add(key) else puts[key] = value }

        override fun putStringSet(
            key: String,
            values: MutableSet<String>?
        ): SharedPreferences.Editor =
            apply {
                if (values == null) removes.add(key) else puts[key] = values.toMutableSet()
            }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor =
            apply { puts[key] = value }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor =
            apply { puts[key] = value }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
            apply { puts[key] = value }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
            apply { puts[key] = value }

        override fun remove(key: String): SharedPreferences.Editor =
            apply { removes.add(key) }

        override fun clear(): SharedPreferences.Editor =
            apply { clearRequested = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            val changed: List<String>
            synchronized(this@FakePreferences) {
                if (clearRequested) values.clear()
                for (key in removes) values.remove(key)
                for ((key, value) in puts) values[key] = value
                changed = (removes + puts.keys).toList()
                for (key in changed) {
                    for (listener in listeners.toList()) {
                        listener.onSharedPreferenceChanged(this@FakePreferences, key)
                    }
                }
            }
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

/**
 * AES/GCM на обычном JVM-ключе: тот же алгоритм и формат, что в Android
 * Keystore, но без устройства.
 */
internal class AesGcmTestCipher(
    private val key: SecretKey = newKey()
) : SecretCipher {

    override fun encrypt(plain: ByteArray): CipherPayload {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return CipherPayload(cipher.iv, cipher.doFinal(plain))
    }

    override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    companion object {
        /** Новый случайный ключ: другой экземпляр имитирует чужой Keystore. */
        fun newKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}

/** Шифр, который всегда отказывает: проверка сбоя миграции и сохранения. */
internal class FailingSecretCipher : SecretCipher {

    override fun encrypt(plain: ByteArray): CipherPayload =
        throw IllegalStateException("encrypt failed")

    override fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray =
        throw IllegalStateException("decrypt failed")
}
