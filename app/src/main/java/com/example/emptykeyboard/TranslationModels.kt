package com.example.emptykeyboard

import android.content.Context
import java.io.File

/**
 * Состояние скачанных языковых моделей перевода.
 *
 * Здесь только чтение состояния: скачиванием занимается отдельный класс на
 * стороне приложения, в клавиатуре сетевого кода нет вообще. Размер модели
 * считается по файлам, которые ML Kit держит в каталоге приложения.
 */
internal object TranslationModels {

    /** Каталог, в котором ML Kit держит скачанные модели перевода. */
    private const val MODEL_ROOT = "com.google.mlkit.translate.models"

    /** Подкаталог с недокачанными файлами. */
    private const val TEMP_ROOT = "temp"

    /** Настройка со списком языков, модели которых уже скачаны. */
    private const val PREF_DOWNLOADED = "translation_downloaded_languages"

    /** Примерный размер языковой модели, МБ: Google пишет, что модели около 30 МБ. */
    const val APPROXIMATE_SIZE_MB = 30

    /**
     * Есть ли у языка своя модель.
     *
     * У английского модели нет: ML Kit держит модели парами «язык с английским»,
     * поэтому английский входит в модель любого другого языка и доступен вместе
     * с ней. Скачивать для английского нечего, и удалять тоже.
     */
    fun hasOwnModel(code: String): Boolean = !TranslationLanguages.isEnglish(code)

    /**
     * Скачана ли модель языка.
     *
     * Английский доступен всегда: отдельной модели у него нет.
     */
    fun isDownloaded(context: Context, code: String): Boolean {
        if (!hasOwnModel(code)) return true
        return downloadedCodes(context).contains(code) || modelSizeBytes(context, code) > 0L
    }

    /** Коды языков, модели которых уже скачаны. */
    fun downloadedCodes(context: Context): Set<String> {
        val prefs = Prefs.of(context)
        val stored = prefs.getStringSet(PREF_DOWNLOADED, emptySet()) ?: emptySet()
        return stored.toSet()
    }

    /** Запоминает, что модель скачана. */
    fun markDownloaded(context: Context, code: String) {
        val prefs = Prefs.of(context)
        val stored = (prefs.getStringSet(PREF_DOWNLOADED, emptySet()) ?: emptySet()).toMutableSet()
        if (stored.add(code)) {
            prefs.edit().putStringSet(PREF_DOWNLOADED, stored).apply()
        }
    }

    /** Запоминает, что модель удалена с устройства. */
    fun markRemoved(context: Context, code: String) {
        val prefs = Prefs.of(context)
        val stored = (prefs.getStringSet(PREF_DOWNLOADED, emptySet()) ?: emptySet()).toMutableSet()
        if (stored.remove(code)) {
            prefs.edit().putStringSet(PREF_DOWNLOADED, stored).apply()
        }
        prefs.edit().remove(sizeKey(code)).apply()
    }

    /** Размер скачанной модели на диске, байты. */
    fun modelSizeBytes(context: Context, code: String): Long =
        dirSize(modelDir(context, code, temp = false))

    /** Сколько байт модели уже скачано: учитывается и недокачанный временный файл. */
    fun downloadedBytes(context: Context, code: String): Long {
        val ready = dirSize(modelDir(context, code, temp = false))
        val partial = dirSize(modelDir(context, code, temp = true))
        return maxOf(ready, partial)
    }

    /**
     * Ожидаемый размер модели, байты: выученный после прошлой загрузки,
     * а для языка без загрузок — примерный.
     */
    fun expectedSizeBytes(context: Context, code: String): Long {
        if (!hasOwnModel(code)) return 0L
        val prefs = Prefs.of(context)
        val learned = prefs.getLong(sizeKey(code), 0L)
        if (learned > 0L) return learned
        return APPROXIMATE_SIZE_MB * 1024L * 1024L
    }

    /** Запоминает реальный размер модели: он пригодится для следующей загрузки. */
    fun rememberSize(context: Context, code: String, bytes: Long) {
        if (bytes <= 0L) return
        Prefs.of(context)
            .edit()
            .putLong(sizeKey(code), bytes)
            .apply()
    }

    private fun sizeKey(code: String): String = "translation_model_size_$code"

    /**
     * Каталог с файлами модели языка.
     *
     * ML Kit называет модель парой «язык с английским» и держит её в подкаталоге
     * с таким именем, поэтому ищем по паре, а не по одному коду. Имя пары
     * записывается в алфавитном порядке: `en_ru`, но `de_en`.
     */
    private fun modelDir(context: Context, code: String, temp: Boolean): File? {
        if (!hasOwnModel(code)) return null
        val root = File(context.noBackupFilesDir, MODEL_ROOT)
        if (!root.isDirectory) return null
        val base = if (temp) File(root, TEMP_ROOT) else root
        if (!base.isDirectory) return null
        val children = base.listFiles() ?: return null
        val wanted = setOf("en_$code", "${code}_en")
        for (child in children) {
            if (!child.isDirectory) continue
            val name = child.name.substringAfterLast(':')
            if (name in wanted) return child
        }
        return null
    }

    /** Размер каталога вместе со вложенными файлами. */
    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        val children = dir.listFiles() ?: return 0L
        for (child in children) {
            total += dirSize(child)
        }
        return total
    }
}
