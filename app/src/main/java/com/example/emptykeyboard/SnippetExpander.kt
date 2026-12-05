package com.example.emptykeyboard

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Подстановка переменных в текст сниппета.
 *
 * Переменные: `{дата}`, `{время}`, `{день недели}` и `{буфер}`. Значение
 * подставляется в момент раскрытия, поэтому дата и время в тексте всегда
 * свежие. Неизвестная переменная остаётся как есть: так видно, что имя
 * написано неверно.
 */
internal class SnippetExpander(
    private val clock: () -> Calendar = { Calendar.getInstance() },
    private val clipboard: () -> String? = { null }
) {

    companion object {
        /** Имена переменных: русские и английские. */
        private val VARIABLES = setOf(
            "дата", "время", "день недели", "буфер",
            "date", "time", "weekday", "clipboard"
        )

        /** Дни недели по-русски: индекс — `Calendar.DAY_OF_WEEK`. */
        private val WEEKDAYS = arrayOf(
            "воскресенье", "понедельник", "вторник", "среда",
            "четверг", "пятница", "суббота"
        )
    }

    /** Подставляет переменные в текст. */
    fun expand(text: String): String {
        if (text.isEmpty() || !text.contains('{')) return text
        val calendar = clock()
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            if (ch != '{') {
                out.append(ch)
                index++
                continue
            }
            val end = text.indexOf('}', index + 1)
            if (end < 0) {
                // Незакрытая скобка: дальше текст идёт как есть.
                out.append(text, index, text.length)
                break
            }
            val name = text.substring(index + 1, end).trim().lowercase()
            val value = if (VARIABLES.contains(name)) valueOf(name, calendar) else null
            if (value == null) {
                out.append(text, index, end + 1)
            } else {
                out.append(value)
            }
            index = end + 1
        }
        return out.toString()
    }

    /** Значение переменной по её имени. */
    private fun valueOf(name: String, calendar: Calendar): String? = when (name) {
        "дата", "date" -> SimpleDateFormat("dd.MM.yyyy", Locale.US).format(calendar.time)
        "время", "time" -> SimpleDateFormat("HH:mm", Locale.US).format(calendar.time)
        "день недели", "weekday" -> weekdayOf(calendar)
        "буфер", "clipboard" -> clipboard().orEmpty()
        else -> null
    }

    /** День недели по-русски с большой буквы. */
    private fun weekdayOf(calendar: Calendar): String {
        val index = calendar.get(Calendar.DAY_OF_WEEK) - 1
        val name = WEEKDAYS.getOrElse(index) { "" }
        return name.replaceFirstChar { it.uppercaseChar() }
    }
}
