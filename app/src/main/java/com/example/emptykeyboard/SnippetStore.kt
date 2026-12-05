package com.example.emptykeyboard

import android.content.Context
import android.util.Log
import java.io.File
import java.util.UUID

/**
 * Хранилище сниппетов: приватная папка приложения.
 *
 * Весь список лежит в одном файле `snippets.json` рядом с другими
 * приватными файлами приложения. Сеть здесь не нужна: ни список, ни
 * выгруженный файл никуда не отправляются.
 */
internal object SnippetStore {

    /** Папка со сниппетами внутри файлов приложения. */
    const val DIR_NAME = "snippets"

    /** Прочитанный список: перечитывается, если файл изменился. */
    private var cached: List<Snippet>? = null
    private var cachedStamp: Long = -1L

    /** Папка со сниппетами. */
    fun dir(context: Context): File = File(context.filesDir, DIR_NAME)

    /** Все сниппеты: файл перечитывается, только если он изменился. */
    @Synchronized
    fun list(context: Context): List<Snippet> {
        val dir = dir(context)
        val file = File(dir, SnippetFiles.FILE_NAME)
        val stamp = if (file.isFile) file.lastModified() else -1L
        val current = cached
        if (current != null && stamp == cachedStamp) return current
        val read = SnippetFiles.read(dir)
        cached = read
        cachedStamp = stamp
        return read
    }

    /**
     * Сохраняет сниппет: новый добавляется в конец, существующий
     * обновляется по идентификатору.
     */
    @Synchronized
    fun save(context: Context, snippet: Snippet): Boolean {
        val current = list(context).toMutableList()
        val index = current.indexOfFirst { it.id == snippet.id }
        if (index >= 0) {
            current[index] = snippet
        } else {
            current.add(snippet)
        }
        return write(context, current)
    }

    /** Удаляет сниппет по идентификатору. */
    @Synchronized
    fun delete(context: Context, id: String): Boolean {
        val current = list(context)
        val rest = current.filterNot { it.id == id }
        if (rest.size == current.size) return true
        return write(context, rest)
    }

    /**
     * Добавляет список сниппетов из файла.
     *
     * Сниппет с тем же триггером обновляется, новый добавляется. Возвращает
     * число добавленных сниппетов.
     */
    @Synchronized
    fun importAll(context: Context, snippets: List<Snippet>): Int {
        val current = list(context).toMutableList()
        var added = 0
        for (snippet in snippets) {
            val index = current.indexOfFirst {
                it.trigger.equals(snippet.trigger, ignoreCase = true)
            }
            if (index >= 0) {
                current[index] = current[index].copy(text = snippet.text)
            } else {
                current.add(snippet.copy(id = newId()))
                added++
            }
        }
        write(context, current)
        return added
    }

    /** Новый идентификатор сниппета. */
    fun newId(): String = "sn_" + UUID.randomUUID().toString().replace("-", "").take(12)

    /** Записывает список на диск. */
    private fun write(context: Context, snippets: List<Snippet>): Boolean {
        val dir = dir(context)
        val ok = SnippetFiles.write(dir, snippets)
        if (!ok) {
            Log.e("SNIPPET", "не удалось записать список сниппетов")
            return false
        }
        val file = File(dir, SnippetFiles.FILE_NAME)
        cached = snippets
        cachedStamp = if (file.isFile) file.lastModified() else -1L
        return true
    }
}
