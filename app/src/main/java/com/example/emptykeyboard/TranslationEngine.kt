package com.example.emptykeyboard

import android.util.Log
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

/**
 * Перевод текста уже скачанной языковой моделью.
 *
 * Сети здесь нет: используются только модели, скачанные приложением.
 * Перед переводом модели проверяются по диску, поэтому переводчик не может
 * ничего скачать сам. Перевод запускается исключительно по нажатию кнопки,
 * автоматически он не срабатывает никогда.
 */
internal class TranslationEngine(private val service: EmptyKeyboardService) {

    /** Результат перевода. */
    interface Callback {
        fun onSuccess(text: String)
        fun onFailure(error: Throwable)
    }

    /**
     * Модель языка не скачана: перевести без сети нельзя.
     */
    class ModelMissingException(val languageCode: String) :
        IllegalStateException("model for " + languageCode + " is not downloaded")

    /**
     * Определяет язык исходного текста: кириллица — русский, латиница — английский.
     *
     * Клавиатура работает с двумя раскладками, поэтому других вариантов нет:
     * если в тексте нет букв, берётся язык текущей раскладки.
     */
    fun detectSourceLanguage(text: String): String {
        var cyrillic = 0
        var latin = 0
        for (symbol in text) {
            when {
                symbol in 'а'..'я' || symbol in 'А'..'Я' ||
                    symbol == 'ё' || symbol == 'Ё' -> cyrillic++
                symbol in 'a'..'z' || symbol in 'A'..'Z' -> latin++
            }
        }
        if (cyrillic == 0 && latin == 0) {
            return when (service.language) {
                EmptyKeyboardService.Language.RU -> TranslationLanguages.RUSSIAN
                EmptyKeyboardService.Language.EN -> TranslationLanguages.ENGLISH
            }
        }
        return if (cyrillic > latin) {
            TranslationLanguages.RUSSIAN
        } else {
            TranslationLanguages.ENGLISH
        }
    }

    /**
     * Переводит текст с исходного языка на целевой.
     *
     * Модель должна быть скачана заранее: скачивания здесь нет, обрыв связи
     * просто вернёт ошибку.
     */
    fun translate(text: String, source: String, target: String, callback: Callback) {
        if (text.isBlank()) {
            callback.onFailure(IllegalArgumentException("empty text"))
            return
        }
        // Сначала проверяем, что модели уже на устройстве: переводчик сам
        // ничего качать не должен, поэтому проверяем до его создания.
        checkModels(listOf(source, target), 0, callback) {
            translateWithModels(text, source, target, callback)
        }
    }

    /**
     * Проверяет, что модели нужных языков уже скачаны.
     *
     * Проверка идёт по файлам на диске: сети здесь нет. Английский
     * проверять нечего — отдельной модели у него нет, он входит в модель
     * любого другого языка.
     */
    private fun checkModels(
        codes: List<String>,
        index: Int,
        callback: Callback,
        ready: () -> Unit
    ) {
        if (index >= codes.size) {
            ready()
            return
        }
        val code = codes[index]
        if (!TranslationModels.hasOwnModel(code)) {
            checkModels(codes, index + 1, callback, ready)
            return
        }
        val model = try {
            TranslateRemoteModel.Builder(code).build()
        } catch (t: Throwable) {
            Log.e("KB", "translation model build failed", t)
            callback.onFailure(t)
            return
        }
        try {
            RemoteModelManager.getInstance()
                .isModelDownloaded(model)
                .addOnSuccessListener { downloaded ->
                    if (downloaded) {
                        checkModels(codes, index + 1, callback, ready)
                    } else {
                        callback.onFailure(ModelMissingException(code))
                    }
                }
                .addOnFailureListener { error ->
                    Log.e("KB", "translation model check failed", error)
                    callback.onFailure(error)
                }
        } catch (t: Throwable) {
            Log.e("KB", "translation model check failed", t)
            callback.onFailure(t)
        }
    }

    /** Перевод скачанными моделями: переводчик здесь только читает их с диска. */
    private fun translateWithModels(
        text: String,
        source: String,
        target: String,
        callback: Callback
    ) {
        val translator = try {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(source)
                .setTargetLanguage(target)
                .build()
            Translation.getClient(options)
        } catch (t: Throwable) {
            Log.e("KB", "translator create failed", t)
            callback.onFailure(t)
            return
        }
        try {
            translator.translate(text)
                .addOnSuccessListener { result ->
                    closeQuietly(translator)
                    callback.onSuccess(result)
                }
                .addOnFailureListener { error ->
                    closeQuietly(translator)
                    Log.e("KB", "translation failed", error)
                    callback.onFailure(error)
                }
        } catch (t: Throwable) {
            closeQuietly(translator)
            Log.e("KB", "translation call failed", t)
            callback.onFailure(t)
        }
    }

    private fun closeQuietly(translator: com.google.mlkit.nl.translate.Translator) {
        try {
            translator.close()
        } catch (t: Throwable) {
            Log.e("KB", "translator close failed", t)
        }
    }
}
