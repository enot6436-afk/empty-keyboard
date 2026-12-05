package com.example.emptykeyboard

import java.io.File

/**
 * Сниппет: короткий триггер и текст, который он раскрывает в.
 *
 * Триггер пишется в поле с «;» — «;адрес» — и раскрывается по пробелу
 * или кнопкой в строке подсказок.
 */
internal data class Snippet(
    val id: String,
    val trigger: String,
    val text: String
)

/**
 * Сниппеты на диске: один файл со всем списком.
 *
 * Отдельный файл без android-зависимостей: чтение и запись проверяются
 * обычным юнит-тестом на JVM.
 */
internal object SnippetFiles {

    /** Имя файла со сниппетами в приватной папке приложения. */
    const val FILE_NAME = "snippets.json"

    /** Знак, с которого начинается триггер в поле ввода. */
    const val PREFIX = ";"

    /** Версия формата файла. */
    private const val VERSION = 1

    /**
     * Разбирает файл со сниппетами.
     *
     * Битый файл даёт пустой список: список сниппетов не должен ломать
     * клавиатуру. Принимаются и объект с полем `snippets`, и простой
     * массив — файл, выгруженный вручную, тоже читается.
     */
    fun parse(text: String): List<Snippet> {
        val root = try {
            Json.parse(text)
        } catch (t: Throwable) {
            return emptyList()
        }
        val items: List<Any?> = when (root) {
            is List<*> -> root
            is Map<*, *> -> root["snippets"] as? List<*> ?: emptyList()
            else -> emptyList()
        }
        val result = ArrayList<Snippet>()
        for (item in items) {
            val map = item as? Map<*, *> ?: continue
            val trigger = normalizeTrigger(map["trigger"] as? String ?: "")
            if (trigger.isEmpty()) continue
            val body = map["text"] as? String ?: continue
            val id = (map["id"] as? String)?.takeIf { it.isNotBlank() }
                ?: "sn_${result.size}"
            result.add(Snippet(id = id, trigger = trigger, text = body))
        }
        return result
    }

    /** Пишет список сниппетов в JSON. */
    fun toJson(snippets: List<Snippet>): String {
        val items = snippets.map { snippet ->
            linkedMapOf<String, Any?>(
                "id" to snippet.id,
                "trigger" to snippet.trigger,
                "text" to snippet.text
            )
        }
        return Json.write(
            linkedMapOf<String, Any?>(
                "version" to VERSION,
                "snippets" to items
            )
        )
    }

    /** Читает сниппеты из папки. Битый файл даёт пустой список. */
    fun read(dir: File): List<Snippet> {
        val file = File(dir, FILE_NAME)
        if (!file.isFile) return emptyList()
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (t: Throwable) {
            return emptyList()
        }
        return parse(text)
    }

    /** Пишет сниппеты в папку. */
    fun write(dir: File, snippets: List<Snippet>): Boolean = try {
        if (!dir.exists()) dir.mkdirs()
        File(dir, FILE_NAME).writeText(toJson(snippets), Charsets.UTF_8)
        true
    } catch (t: Throwable) {
        false
    }

    /**
     * Нормализует триггер: без ведущей «;» и без пробелов вокруг.
     *
     * Так «;адрес» и «адрес» — один и тот же триггер.
     */
    fun normalizeTrigger(raw: String): String {
        var value = raw.trim()
        while (value.startsWith(PREFIX)) {
            value = value.substring(PREFIX.length).trimStart()
        }
        return value.trim()
    }
}
