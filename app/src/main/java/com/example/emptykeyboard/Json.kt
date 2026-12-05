package com.example.emptykeyboard

/**
 * Ошибка разбора JSON: документ не похож на JSON или оборван.
 */
internal class JsonException(message: String) : Exception(message)

/**
 * Минимальный разбор и запись JSON.
 *
 * Свой разбор вместо `org.json`: он доступен и в юнит-тестах на JVM,
 * где android-классы недоступны. Поддерживаются объекты, массивы,
 * строки, числа, `true`, `false` и `null`.
 */
internal object Json {

    /** Разбирает документ. Бросает [JsonException], если документ битый. */
    fun parse(text: String): Any? = JsonParser(text).parse()

    /**
     * Разбирает документ как объект.
     *
     * Если документ не объект или битый — `null`.
     */
    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String): Map<String, Any?>? = parse(text) as? Map<String, Any?>

    /** Пишет значение в JSON с отступами в два пробела. */
    fun write(value: Any?): String {
        val out = StringBuilder()
        writeValue(out, value, 0)
        return out.toString()
    }

    private fun writeValue(out: StringBuilder, value: Any?, level: Int) {
        when (value) {
            null -> out.append("null")
            is String -> writeString(out, value)
            is Boolean -> out.append(if (value) "true" else "false")
            is Number -> out.append(formatNumber(value))
            is Map<*, *> -> writeObject(out, value, level)
            is Iterable<*> -> writeArray(out, value, level)
            else -> writeString(out, value.toString())
        }
    }

    private fun writeObject(out: StringBuilder, map: Map<*, *>, level: Int) {
        if (map.isEmpty()) {
            out.append("{}")
            return
        }
        out.append("{\n")
        var first = true
        for ((key, item) in map) {
            if (!first) out.append(",\n")
            first = false
            indent(out, level + 1)
            writeString(out, key.toString())
            out.append(": ")
            writeValue(out, item, level + 1)
        }
        out.append('\n')
        indent(out, level)
        out.append('}')
    }

    private fun writeArray(out: StringBuilder, items: Iterable<*>, level: Int) {
        val list = items.toList()
        if (list.isEmpty()) {
            out.append("[]")
            return
        }
        out.append("[\n")
        list.forEachIndexed { index, item ->
            if (index > 0) out.append(",\n")
            indent(out, level + 1)
            writeValue(out, item, level + 1)
        }
        out.append('\n')
        indent(out, level)
        out.append(']')
    }

    private fun indent(out: StringBuilder, level: Int) {
        repeat(level) { out.append("  ") }
    }

    private fun writeString(out: StringBuilder, value: String) {
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (ch < ' ') out.append("\\u%04x".format(ch.code)) else out.append(ch)
            }
        }
        out.append('"')
    }

    private fun formatNumber(value: Number): String {
        val d = value.toDouble()
        if (!d.isFinite()) return "0"
        return if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()
    }
}

/**
 * Разбор JSON по символам.
 *
 * Любая неожиданность — [JsonException]. Вызывающий код ловит её
 * и берёт запасную тему, поэтому битый файл не роняет клавиатуру.
 */
private class JsonParser(private val src: String) {

    private var pos = 0

    fun parse(): Any? {
        skipWhitespace()
        if (pos >= src.length) throw JsonException("Пустой документ")
        val value = readValue()
        skipWhitespace()
        if (pos < src.length) throw JsonException("Лишние символы после значения")
        return value
    }

    private fun readValue(): Any? {
        skipWhitespace()
        if (pos >= src.length) throw JsonException("Неожиданный конец документа")
        return when (val ch = src[pos]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> readLiteral("true", true)
            'f' -> readLiteral("false", false)
            'n' -> readLiteral("null", null)
            else -> if (ch == '-' || ch in '0'..'9') readNumber()
            else throw JsonException("Неизвестный символ '$ch'")
        }
    }

    private fun readObject(): Map<String, Any?> {
        expect('{')
        val map = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (peek() == '}') {
            pos++
            return map
        }
        while (true) {
            skipWhitespace()
            if (peek() != '"') throw JsonException("Ожидался ключ")
            val key = readString()
            skipWhitespace()
            expect(':')
            map[key] = readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return map
                }
                else -> throw JsonException("Ожидалась запятая или закрывающая скобка")
            }
        }
    }

    private fun readArray(): List<Any?> {
        expect('[')
        val list = ArrayList<Any?>()
        skipWhitespace()
        if (peek() == ']') {
            pos++
            return list
        }
        while (true) {
            list.add(readValue())
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return list
                }
                else -> throw JsonException("Ожидалась запятая или закрывающая скобка")
            }
        }
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (true) {
            if (pos >= src.length) throw JsonException("Строка не закрыта")
            when (val ch = src[pos++]) {
                '"' -> return out.toString()
                '\\' -> out.append(readEscape())
                else -> {
                    if (ch < ' ') throw JsonException("Недопустимый символ в строке")
                    out.append(ch)
                }
            }
        }
    }

    private fun readEscape(): Char {
        if (pos >= src.length) throw JsonException("Оборванная escape-последовательность")
        return when (val ch = src[pos++]) {
            '"' -> '"'
            '\\' -> '\\'
            '/' -> '/'
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                if (pos + 4 > src.length) throw JsonException("Оборван \\u")
                val hex = src.substring(pos, pos + 4)
                pos += 4
                hex.toIntOrNull(16)?.toChar() ?: throw JsonException("Некорректный \\u")
            }
            else -> throw JsonException("Неизвестная escape-последовательность '\\$ch'")
        }
    }

    private fun readNumber(): Double {
        val start = pos
        if (peek() == '-') pos++
        while (pos < src.length && src[pos] in '0'..'9') pos++
        if (pos < src.length && src[pos] == '.') {
            pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
        }
        if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
            pos++
            if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
        }
        val text = src.substring(start, pos)
        return text.toDoubleOrNull() ?: throw JsonException("Некорректное число '$text'")
    }

    private fun readLiteral(word: String, value: Any?): Any? {
        if (!src.startsWith(word, pos)) throw JsonException("Ожидалось '$word'")
        pos += word.length
        return value
    }

    private fun expect(ch: Char) {
        if (pos >= src.length || src[pos] != ch) throw JsonException("Ожидался символ '$ch'")
        pos++
    }

    private fun peek(): Char =
        if (pos < src.length) src[pos] else '\u0000'

    private fun skipWhitespace() {
        while (pos < src.length && src[pos].isWhitespace()) pos++
    }
}
