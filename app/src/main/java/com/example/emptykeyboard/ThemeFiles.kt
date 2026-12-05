package com.example.emptykeyboard

import java.io.File

/**
 * Темы пользователя на диске: файлы в приватной папке приложения.
 *
 * Отдельный файл без android-зависимостей: чтение и запись пакета
 * проверяются обычным юнит-тестом на JVM.
 */
internal object ThemeFiles {

    /** Имя файла темы по её идентификатору. */
    fun fileName(id: String): String = "${safeId(id)}.json"

    /** Идентификатор, пригодный для имени файла. */
    fun safeId(id: String): String {
        val safe = id.map { ch ->
            if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_'
        }.joinToString("")
        return if (safe.isEmpty()) "theme" else safe
    }

    /**
     * Читает все темы из папки и сразу вычищает дубликаты: темы с
     * одинаковым содержимым (имя, категория и все цвета) остаются в одном
     * экземпляре — самой свежей копии. Дубликаты копятся, когда тема
     * сохраняется повторно: из генератора фонов или повторным «Создать
     * тему». Битый файл пропускается: остальные темы остаются в списке.
     */
    fun readAll(dir: File): List<KeyboardTheme> {
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }.orEmpty()
        val loaded = ArrayList<Pair<File, KeyboardTheme>>(files.size)
        for (file in files) {
            val theme = read(file) ?: continue
            loaded.add(file to theme)
        }
        val kept = ArrayList<Pair<File, KeyboardTheme>>()
        val keys = ArrayList<String>()
        // Свежие первыми: у группы одинаковых выживает самая новая копия.
        for ((file, theme) in loaded.sortedByDescending { it.first.lastModified() }) {
            val key = ThemeJson.toJson(theme.copy(id = "", isCustom = false))
            val index = keys.indexOf(key)
            if (index >= 0) {
                file.delete()
                continue
            }
            kept.add(file to theme)
            keys.add(key)
        }
        return kept.sortedBy { it.first.name }.map { it.second }
    }

    /** Читает тему из файла. Битый файл даёт `null`. */
    fun read(file: File): KeyboardTheme? {
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (t: Throwable) {
            null
        } ?: return null
        val theme = ThemeJson.parse(text) ?: return null
        return theme.copy(isCustom = true)
    }

    /**
     * Пишет тему в папку.
     *
     * Возвращает `false`, если запись не удалась: тема при этом
     * остаётся в памяти и на экране видна.
     */
    fun write(dir: File, theme: KeyboardTheme): Boolean = try {
        if (!dir.exists()) dir.mkdirs()
        File(dir, fileName(theme.id)).writeText(ThemeJson.toJson(theme), Charsets.UTF_8)
        true
    } catch (t: Throwable) {
        false
    }

    /** Удаляет тему из папки. */
    fun delete(dir: File, id: String): Boolean = try {
        val file = File(dir, fileName(id))
        !file.exists() || file.delete()
    } catch (t: Throwable) {
        false
    }
}
