package com.example.emptykeyboard

import android.util.Log

/**
 * Единая точка диагностики.
 *
 * API намеренно не принимает пользовательский текст: только имя события,
 * числа, длительности и булевы флаги. Это исключает утечки паролей,
 * слов, префиксов и содержимого буфера в Logcat.
 *
 * Исключения логируются без текста исключения: сообщение может содержать
 * введённые данные (например, NumberFormatException на тексте пользователя).
 */
internal object Diag {

    /** Отладочное событие: только безопасные значения. */
    fun d(tag: String, event: String, vararg fields: Pair<String, Any?>) {
        Log.d(tag, format(event, fields))
    }

    /** Информационное событие: в release вырезается R8. */
    fun i(tag: String, event: String, vararg fields: Pair<String, Any?>) {
        Log.i(tag, format(event, fields))
    }

    /** Предупреждение: остаётся в release, без пользовательского текста. */
    fun w(tag: String, event: String, vararg fields: Pair<String, Any?>) {
        Log.w(tag, format(event, fields))
    }

    /** Ошибка без исключения. */
    fun e(tag: String, event: String, vararg fields: Pair<String, Any?>) {
        Log.e(tag, format(event, fields))
    }

    /**
     * Ошибка с исключением: логируется класс и стек, но не текст исключения.
     * Стек печатается вручную: стандартный Throwable.toString() включает
     * класс и message, а message может содержать пользовательские данные.
     */
    fun e(tag: String, event: String, t: Throwable, vararg fields: Pair<String, Any?>) {
        Log.e(tag, format(event, fields) + " cause=" + t.javaClass.name + "\n" + stackWithoutMessages(t))
    }

    private fun stackWithoutMessages(t: Throwable): String {
        val b = StringBuilder()
        appendStack(b, t)
        var cause = t.cause
        var depth = 0
        while (cause != null && depth < 4) {
            b.append("Caused by: ").append(cause.javaClass.name).append('\n')
            appendStack(b, cause)
            cause = cause.cause
            depth++
        }
        return b.toString()
    }

    private fun appendStack(b: StringBuilder, t: Throwable) {
        for (el in t.stackTrace.take(24)) {
            b.append("\tat ").append(el.className)
                .append('.').append(el.methodName)
                .append('(').append(el.fileName ?: "?")
                .append(':').append(el.lineNumber).append(")\n")
        }
    }

    private fun format(event: String, fields: Array<out Pair<String, Any?>>): String {
        if (fields.isEmpty()) return event
        val b = StringBuilder(event.length + 8 + fields.size * 16)
        b.append(event)
        for ((k, v) in fields) {
            b.append(' ').append(k).append('=').append(safeValue(v))
        }
        return b.toString()
    }

    private fun safeValue(value: Any?): String = when (value) {
        null -> "null"
        is Number, is Boolean, is Char, is Enum<*> -> value.toString()
        is CharSequence -> "len=" + value.length
        is Collection<*> -> "size=" + value.size
        is Map<*, *> -> "size=" + value.size
        else -> value.javaClass.simpleName
    }
}
