package com.example.emptykeyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel

/**
 * Скачивание и удаление языковых моделей перевода.
 *
 * Живёт только на стороне приложения: в клавиатуре сетевого кода нет.
 * Прогресс ML Kit не отдаёт, поэтому он считается по файлам на диске: пока
 * идёт загрузка, растёт временный файл модели.
 */
internal class TranslationModelDownloader(private val context: Context) {

    /** Ход загрузки модели. */
    interface Listener {
        /** Процент загрузки и число скачанных байт. */
        fun onProgress(percent: Int, downloadedBytes: Long)

        /** Модель скачана. */
        fun onSuccess(language: TranslationLanguage)

        /** Загрузка не удалась. */
        fun onFailure(language: TranslationLanguage, error: Exception)
    }

    /** Ход удаления модели. */
    interface DeleteListener {
        fun onDeleted(language: TranslationLanguage)
        fun onDeleteFailure(language: TranslationLanguage, error: Exception)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var progressTask: Runnable? = null

    /** Качает модель языка. */
    fun download(language: TranslationLanguage, listener: Listener) {
        if (!TranslationModels.hasOwnModel(language.code)) {
            // У английского отдельной модели нет: качать нечего.
            listener.onFailure(
                language,
                IllegalStateException("no separate model for " + language.code)
            )
            return
        }
        val model = TranslateRemoteModel.Builder(language.code).build()
        val conditions = DownloadConditions.Builder().build()
        startProgressWatch(language, listener)
        try {
            RemoteModelManager.getInstance()
                .download(model, conditions)
                .addOnSuccessListener {
                    stopProgressWatch()
                    TranslationModels.markDownloaded(context, language.code)
                    TranslationModels.rememberSize(
                        context,
                        language.code,
                        TranslationModels.modelSizeBytes(context, language.code)
                    )
                    listener.onSuccess(language)
                }
                .addOnFailureListener { error ->
                    stopProgressWatch()
                    listener.onFailure(language, error)
                }
        } catch (t: Throwable) {
            stopProgressWatch()
            Log.e("KB", "translation model download failed", t)
            listener.onFailure(language, t as? Exception ?: RuntimeException(t))
        }
    }

    /** Удаляет модель языка с устройства. */
    fun delete(language: TranslationLanguage, listener: DeleteListener) {
        if (!TranslationModels.hasOwnModel(language.code)) {
            // У английского отдельной модели нет: удалять нечего.
            listener.onDeleteFailure(
                language,
                IllegalStateException("no separate model for " + language.code)
            )
            return
        }
        val model = TranslateRemoteModel.Builder(language.code).build()
        try {
            RemoteModelManager.getInstance()
                .deleteDownloadedModel(model)
                .addOnSuccessListener {
                    TranslationModels.markRemoved(context, language.code)
                    listener.onDeleted(language)
                }
                .addOnFailureListener { error ->
                    listener.onDeleteFailure(language, error)
                }
        } catch (t: Throwable) {
            Log.e("KB", "translation model delete failed", t)
            listener.onDeleteFailure(language, t as? Exception ?: RuntimeException(t))
        }
    }

    /** Следит за размером растущего файла модели и сообщает прогресс. */
    private fun startProgressWatch(language: TranslationLanguage, listener: Listener) {
        stopProgressWatch()
        val task = object : Runnable {
            override fun run() {
                try {
                    val bytes = TranslationModels.downloadedBytes(context, language.code)
                    val expected = TranslationModels.expectedSizeBytes(context, language.code)
                    val percent = if (expected > 0L) {
                        ((bytes * 100L) / expected).toInt().coerceIn(0, 99)
                    } else {
                        0
                    }
                    listener.onProgress(percent, bytes)
                } catch (t: Throwable) {
                    Log.e("KB", "translation progress failed", t)
                }
                handler.postDelayed(this, PROGRESS_INTERVAL_MS)
            }
        }
        progressTask = task
        handler.post(task)
    }

    private fun stopProgressWatch() {
        progressTask?.let { handler.removeCallbacks(it) }
        progressTask = null
    }

    private companion object {
        /** Как часто опрашиваем размер файла модели, мс. */
        const val PROGRESS_INTERVAL_MS = 400L
    }
}
