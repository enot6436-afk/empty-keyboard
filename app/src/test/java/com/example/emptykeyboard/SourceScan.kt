package com.example.emptykeyboard

import java.io.File

/**
 * Мини-разбор исходников для статических тестов приватности (P3).
 *
 * Тесты не запускают Android: они читают те же `.kt`, что собираются в APK,
 * и проверяют, что защитные гейты стоят на месте. Это не заменяет
 * инструментальные проверки (P5), но ловит случайное удаление гейта.
 */
internal object SourceScan {

    val root = File("src/main/java/com/example/emptykeyboard")

    fun source(name: String): String = File(root, name).readText()

    fun files(): List<File> = root.listFiles { file -> file.extension == "kt" }
        ?.sortedBy { it.name }
        ?: emptyList()

    /**
     * Тело функции по имени: от открывающей `{` после сигнатуры до парной.
     * Возвращает null, если функции нет или у неё выражение вместо блока.
     */
    fun functionBody(name: String, function: String): String? {
        val src = source(name)
        val regex = Regex("""\bfun\s+${Regex.escape(function)}\s*\(""")
        val match = regex.find(src) ?: return null
        val open = src.indexOf('{', match.range.last + 1)
        if (open < 0) return null
        return src.substring(open, matchingBrace(src, open) + 1)
    }

    /** Индекс парной `}` для `{` в позиции [open]. */
    fun matchingBrace(src: String, open: Int): Int {
        var depth = 0
        var i = open
        var mode = NORMAL
        while (i < src.length) {
            val c = src[i]
            when (mode) {
                NORMAL -> when {
                    c == '/' && i + 1 < src.length && src[i + 1] == '/' -> {
                        mode = LINE_COMMENT
                        i++
                    }
                    c == '/' && i + 1 < src.length && src[i + 1] == '*' -> {
                        mode = BLOCK_COMMENT
                        i++
                    }
                    c == '"' && i + 2 < src.length && src[i + 1] == '"' && src[i + 2] == '"' -> {
                        mode = RAW_STRING
                        i += 2
                    }
                    c == '"' -> mode = STRING
                    c == '\'' -> mode = CHAR
                    c == '{' -> depth++
                    c == '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
                LINE_COMMENT -> if (c == '\n') mode = NORMAL
                BLOCK_COMMENT -> if (c == '*' && i + 1 < src.length && src[i + 1] == '/') {
                    mode = NORMAL
                    i++
                }
                STRING -> when (c) {
                    '\\' -> i++
                    '"', '\n' -> mode = NORMAL
                }
                RAW_STRING ->
                    if (c == '"' && i + 2 < src.length && src[i + 1] == '"' && src[i + 2] == '"') {
                        mode = NORMAL
                        i += 2
                    }
                CHAR -> when (c) {
                    '\\' -> i++
                    '\'', '\n' -> mode = NORMAL
                }
            }
            i++
        }
        return src.length - 1
    }

    /** Имя функции, внутри которой находится позиция [index]. */
    fun enclosingFunction(src: String, index: Int): String? {
        if (index <= 0) return null
        val prefix = src.substring(0, index)
        return Regex("""\bfun\s+(\w+)\s*\(""")
            .findAll(prefix)
            .lastOrNull()
            ?.groupValues
            ?.get(1)
    }

    private const val NORMAL = 0
    private const val LINE_COMMENT = 1
    private const val BLOCK_COMMENT = 2
    private const val STRING = 3
    private const val RAW_STRING = 4
    private const val CHAR = 5
}
